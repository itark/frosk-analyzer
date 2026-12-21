package nu.itark.frosk.service;

import nu.itark.frosk.HighLander;
import nu.itark.frosk.analysis.StrategyAnalysis;
import nu.itark.frosk.dataset.DataManager;
import nu.itark.frosk.dataset.Database;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Plain unit test, no Spring context. The nightly crypto sync must make
 * {@link CryptoRegimeService} pick up the new BTC close — the regime is cached per
 * process and was previously frozen at its value from startup.
 */
public class TestJCryptoRegimeCacheRefresh {

    private static final ZonedDateTime DAY_0 = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private final List<SecurityPrice> btcCloses = new ArrayList<>();

    @Test
    void nightlySyncRefreshesTheRegime() {
        SecurityRepository securityRepository = mock(SecurityRepository.class);
        SecurityPriceRepository priceRepository = mock(SecurityPriceRepository.class);
        Security btc = mock(Security.class);
        when(btc.getId()).thenReturn(1L);
        when(securityRepository.findByName("BTC-EUR")).thenReturn(btc);
        when(priceRepository.findBySecurityIdOrderByTimestamp(1L)).thenAnswer(i -> List.copyOf(btcCloses));

        CryptoRegimeService regime = new CryptoRegimeService(securityRepository, priceRepository);
        ReflectionTestUtils.setField(regime, "regimeProduct", "BTC-EUR");
        ReflectionTestUtils.setField(regime, "smaPeriod", 3);
        ReflectionTestUtils.setField(regime, "adxPeriod", 2);
        ReflectionTestUtils.setField(regime, "adxThreshold", 25.0);

        addClose(100);
        addClose(100);
        addClose(90);
        ZonedDateTime nextDay = DAY_0.plusDays(3).plusHours(12);
        assertFalse(regime.isRiskOn(nextDay), "BTC below its SMA is risk-off");

        DataManager dataManager = mock(DataManager.class);
        doAnswer(i -> {
            addClose(130);
            return null;
        }).when(dataManager).addSecurityPricesIntoDatabase(any(Database.class));
        HighLander highLander = new HighLander();
        ReflectionTestUtils.setField(highLander, "runCrypto", true);
        ReflectionTestUtils.setField(highLander, "dataManager", dataManager);
        ReflectionTestUtils.setField(highLander, "strategyAnalysis", mock(StrategyAnalysis.class));
        ReflectionTestUtils.setField(highLander, "cryptoRegimeService", regime);

        highLander.syncCrypto();

        assertTrue(regime.isRiskOn(nextDay), "the close synced overnight must flip the regime to risk-on");
    }

    private void addClose(double close) {
        BigDecimal price = BigDecimal.valueOf(close);
        Date timestamp = Date.from(DAY_0.plusDays(btcCloses.size()).toInstant());
        btcCloses.add(new SecurityPrice(1L, timestamp, price, price, price, price, 1L));
    }
}
