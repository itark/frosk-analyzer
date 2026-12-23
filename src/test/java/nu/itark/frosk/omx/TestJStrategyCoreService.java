package nu.itark.frosk.omx;

import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.model.StrategyTrade;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.repo.StrategyTradeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** One trade across a broken price must not decide a strategy's average or its verdict. */
public class TestJStrategyCoreService {

    private static final LocalDate START = LocalDate.now().minusDays(100);

    private static Date date(int day) {
        return Date.from(START.plusDays(day).atStartOfDay(ZoneId.of("Europe/Stockholm")).toInstant());
    }

    private static StrategyTrade trade(String type, int day, double price) {
        StrategyTrade t = new StrategyTrade();
        t.setType(type);
        t.setDate(date(day));
        t.setPrice(BigDecimal.valueOf(price));
        return t;
    }

    private static SecurityPrice price(int day, double close) {
        BigDecimal p = BigDecimal.valueOf(close);
        return new SecurityPrice(1L, date(day), p, p, p, p, 100L);
    }

    @Test
    public void tradeAcrossPriceBreakIsLeftOutAndCounted() {
        List<StrategyTrade> trades = new ArrayList<>();
        List<SecurityPrice> prices = new ArrayList<>();
        // 20 ordinary trades that each lose 1 %, then one from 0.002 to 30 on a broken feed.
        for (int i = 0; i < 20; i++) {
            trades.add(trade("BUY", 2 * i, 100));
            trades.add(trade("SELL", 2 * i + 1, 99));
        }
        for (int i = 0; i < 40; i++) prices.add(price(i, i % 2 == 0 ? 100 : 99));
        prices.add(price(50, 0.002));
        prices.add(price(51, 30));
        trades.add(trade("BUY", 50, 0.002));
        trades.add(trade("SELL", 51, 30));

        NavigableMap<LocalDate, Double> flat = new TreeMap<>();
        for (int i = -5; i < 100; i++) flat.put(START.plusDays(i), 100.0);

        FeaturedStrategy fs = mock(FeaturedStrategy.class);
        when(fs.getId()).thenReturn(7L);
        when(fs.getSecurityName()).thenReturn("ATANA.ST");
        Security security = mock(Security.class);
        when(security.getId()).thenReturn(1L);
        OmxStore store = mock(OmxStore.class);
        when(store.adjustedCloses(anyString())).thenReturn(flat);
        FeaturedStrategyRepository strategies = mock(FeaturedStrategyRepository.class);
        when(strategies.findByName(anyString())).thenReturn(List.of());
        when(strategies.findByName("SimpleMovingMomentumStrategy")).thenReturn(List.of(fs));
        StrategyTradeRepository tradeRepository = mock(StrategyTradeRepository.class);
        when(tradeRepository.findByFeaturedStrategyId(anyLong())).thenReturn(trades);
        SecurityRepository securities = mock(SecurityRepository.class);
        when(securities.findByName("ATANA.ST")).thenReturn(security);
        SecurityPriceRepository priceRepository = mock(SecurityPriceRepository.class);
        when(priceRepository.findBySecurityIdOrderByTimestamp(1L)).thenReturn(prices);

        StrategyCoreService service = new StrategyCoreService();
        ReflectionTestUtils.setField(service, "store", store);
        ReflectionTestUtils.setField(service, "featuredStrategyRepository", strategies);
        ReflectionTestUtils.setField(service, "strategyTradeRepository", tradeRepository);
        ReflectionTestUtils.setField(service, "securityRepository", securities);
        ReflectionTestUtils.setField(service, "securityPriceRepository", priceRepository);
        ReflectionTestUtils.setField(service, "benchmark", "XACT-SVERIGE.ST");

        StrategyCoreService.Report report = service.compare(0);

        StrategyCoreService.Row row = report.strategies().stream()
                .filter(r -> r.strategy().equals("SimpleMovingMomentum")).findFirst().orElseThrow();
        assertEquals(1, report.tradesWithPriceBreak());
        assertEquals(20, row.last12m().trades());
        assertEquals(-1.0, row.last12m().meanExcess(), 1e-9);
        assertEquals("Pausa (skuggläge)", row.verdict());
    }
}
