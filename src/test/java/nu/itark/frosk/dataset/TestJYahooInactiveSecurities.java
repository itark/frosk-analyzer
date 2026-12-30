package nu.itark.frosk.dataset;

import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.rapidapi.yhfinance.model.AssetProfileBody;
import nu.itark.frosk.rapidapi.yhfinance.model.Body;
import nu.itark.frosk.rapidapi.yhfinance.model.FinancialValue;
import nu.itark.frosk.rapidapi.yhfinance.model.RecommendationBody;
import nu.itark.frosk.rapidapi.yhfinance.model.StatisticsBody;
import nu.itark.frosk.rapidapi.yhfinance.model.StockHistoryDTO;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** How stocks leave and rejoin the active universe. No Spring context, no database, no network. */
public class TestJYahooInactiveSecurities {

    private final List<Security> securities = new ArrayList<>();
    private final Map<Long, LocalDate> lastPrice = new HashMap<>();
    private final Map<String, Long> enterpriseValues = new HashMap<>();
    private final List<FeaturedStrategy> open = new ArrayList<>();
    private final List<String> statisticsFetched = new ArrayList<>();
    private final List<String> pricesFetched = new ArrayList<>();
    private final YAHOODataManager manager = manager();

    @Test
    public void aFailedFetchDoesNotDeactivate() {
        Security s = security(1, "INDU-A.ST", true, null, 1);
        manager.updateSecurityMetaData(1, 0);
        assertTrue(s.isActive());
    }

    @Test
    public void aKnownSmallCompanyIsDeactivated() {
        Security s = security(1, "SMALL.ST", true, null, 1);
        enterpriseValues.put("SMALL.ST", 100_000_000L);
        manager.updateSecurityMetaData(1, 0);
        assertTrue(!s.isActive());
    }

    @Test
    public void aRecentlyDroppedStockRejoinsAndGetsPrices() {
        Security s = security(1, "VERT-B.ST", false, 0L, 135);
        enterpriseValues.put("VERT-B.ST", 2_000_000_000L);
        manager.updateSecurityMetaData(1, 0);
        assertTrue(s.isActive());
        assertEquals(List.of("VERT-B.ST"), pricesFetched);
    }

    @Test
    public void theFullSweepLeavesOtherInactiveStocksToTheDailySlices() {
        security(20, "OLD.ST", false, null, 300);
        security(40, "KNOWN.ST", false, 100_000_000L, 30);
        manager.updateSecurityMetaData(1, 0);
        assertEquals(List.of(), statisticsFetched);
        manager.updateSecurityMetaData(20, 0);
        assertEquals(List.of("OLD.ST", "KNOWN.ST"), statisticsFetched);
    }

    @Test
    public void inactiveStocksWithAnOpenPositionGetPrices() {
        security(1, "ABB.ST", true, 900_000_000L, 1);
        security(2, "KARNEL-B.ST", false, null, 135);
        security(3, "NOTHELD.ST", false, null, 135);
        FeaturedStrategy held = new FeaturedStrategy();
        held.setName("SwedishLongTermMomentumStrategy");
        held.setSecurityName("KARNEL-B.ST");
        open.add(held);
        manager.syncronizeActiveSwedish();
        assertEquals(List.of("ABB.ST", "KARNEL-B.ST"), pricesFetched);
    }

    // ── Fakes ───────────────────────────────────────────────────────────

    private Security security(long id, String name, boolean active, Long enterpriseValue, int daysSincePrice) {
        Security s = new Security(name, name, "YAHOO", null);
        s.setId(id);
        s.setActive(active);
        s.setEnterpriseValue(enterpriseValue);
        securities.add(s);
        lastPrice.put(id, LocalDate.now().minusDays(daysSincePrice));
        return s;
    }

    private YAHOODataManager manager() {
        YAHOODataManager m = new YAHOODataManager();
        m.enterpriseValueThreshold = 500_000_000;
        m.fetchDelayMs = 0;
        m.securityRepository = fake(SecurityRepository.class, (proxy, method, args) -> switch (method.getName()) {
            case "findByDatabaseAndActive" -> securities.stream().filter(s -> s.isActive() == (boolean) args[1]).toList();
            case "findByName" -> securities.stream().filter(s -> s.getName().equals(args[0])).findFirst().orElse(null);
            case "save" -> preUpdate((Security) args[0]);
            default -> throw new UnsupportedOperationException(method.getName());
        });
        m.securityPriceRepository = fake(SecurityPriceRepository.class, (proxy, method, args) -> {
            if (!"findTopBySecurityIdOrderByTimestampDesc".equals(method.getName())) {
                throw new UnsupportedOperationException(method.getName());
            }
            Date date = Date.from(lastPrice.get((Long) args[0]).atStartOfDay(ZoneId.systemDefault()).toInstant());
            return new SecurityPrice((Long) args[0], date, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 1L);
        });
        m.featuredStrategyRepository = fake(FeaturedStrategyRepository.class, (proxy, method, args) -> open);
        m.yahooFinanceClient = new YahooFinanceDirectClient() {
            @Override
            public StatisticsBody getModuleStatistics(String symbol) {
                statisticsFetched.add(symbol);
                Long value = enterpriseValues.get(symbol);
                if (value == null) return null;
                FinancialValue raw = new FinancialValue();
                raw.setRaw(value);
                StatisticsBody body = new StatisticsBody();
                body.setEnterpriseValue(raw);
                return body;
            }

            @Override
            public Map<String, StockHistoryDTO.StockData> getHistory(String symbol, Interval interval) {
                pricesFetched.add(symbol);
                return Map.of();
            }

            @Override
            public Body getModuleIncomeStatement(String symbol) {
                return null;
            }

            @Override
            public RecommendationBody getModuleRecommendationTrend(String symbol) {
                return null;
            }

            @Override
            public AssetProfileBody getModuleAssetProfile(String symbol) {
                return null;
            }
        };
        return m;
    }

    /** What JPA does on save: runs the entity's update hook. */
    private static Security preUpdate(Security s) throws Exception {
        Method hook = Security.class.getDeclaredMethod("syncActiveWithEnterpriseValue");
        hook.setAccessible(true);
        hook.invoke(s);
        return s;
    }

    private static <T> T fake(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
