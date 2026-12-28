package nu.itark.frosk.service;

import nu.itark.frosk.dataset.Database;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.ta4j.core.BarSeries;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Swedish series start after the last impossible price jump; other instruments are left alone. */
public class TestJBarSeriesPriceBreak {

    private static final double[] CLOSES = {0.003, 20, 0.002, 16.7, 17, 18};

    private static BarSeriesService serviceFor(String name) {
        Security security = mock(Security.class);
        when(security.getId()).thenReturn(1L);
        when(security.getName()).thenReturn(name);
        List<SecurityPrice> rows = new ArrayList<>();
        Instant start = Instant.parse("2026-11-16T08:00:00Z");
        for (int i = 0; i < CLOSES.length; i++) {
            BigDecimal p = BigDecimal.valueOf(CLOSES[i]);
            rows.add(new SecurityPrice(1L, Date.from(start.plus(i, ChronoUnit.DAYS)), p, p, p, p, 100L));
        }
        SecurityRepository securities = mock(SecurityRepository.class);
        when(securities.findById(1L)).thenReturn(Optional.of(security));
        when(securities.findByDatabaseAndActive("YAHOO", true)).thenReturn(List.of(security));
        SecurityPriceRepository prices = mock(SecurityPriceRepository.class);
        when(prices.findBySecurityIdOrderByTimestamp(1L)).thenReturn(rows);
        when(prices.findBySecurityIdInOrderBySecurityIdAscTimestampAsc(any())).thenReturn(rows);
        BarSeriesService service = new BarSeriesService();
        ReflectionTestUtils.setField(service, "securityRepository", securities);
        ReflectionTestUtils.setField(service, "securityPriceRepository", prices);
        return service;
    }

    @Test
    public void swedishStockStartsAfterTheLastBreak() {
        BarSeriesService service = serviceFor("ATANA.ST");
        for (BarSeries series : List.of(service.getDataSet(1L), service.getDataSet(Database.YAHOO).get(0))) {
            assertEquals(3, series.getBarCount());
            assertEquals(16.7, series.getFirstBar().getClosePrice().doubleValue(), 1e-9);
        }
    }

    @Test
    public void cryptoIsNotTouched() {
        assertEquals(CLOSES.length, serviceFor("PEPE-EUR").getDataSet(1L).getBarCount());
    }
}
