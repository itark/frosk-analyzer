package nu.itark.frosk.analysis;

import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.StrategyIndicatorValue;
import nu.itark.frosk.repo.NewsRepository;
import nu.itark.frosk.repo.RecommendationTrendRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.service.BarSeriesService;
import nu.itark.frosk.service.CryptoRegimeService;
import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.service.IntradayDataService;
import nu.itark.frosk.service.LstmSignalFilterService;
import nu.itark.frosk.service.RegimeForecastService;
import nu.itark.frosk.service.TradingAccountService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeriesBuilder;
import org.ta4j.core.num.DoubleNum;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * What each active strategy shows on its chart. The names are a contract with frosk-dashboard
 * (indicatorConfig.js decides pane, colour and title from them). Runs on the real strategies and
 * the real property files, with services and data mocked: no database needed.
 */
public class TestJChartIndicatorService {

    private static final Map<String, Set<String>> EQUITY = new TreeMap<>(Map.ofEntries(
            Map.entry("RunawayGAPStrategy", Set.of("close", "pSar", "hedgeScore")),
            Map.entry("EngulfingStrategy", Set.of("chop", "pSar")),
            Map.entry("HaramiStrategy", Set.of("chop", "cel")),
            Map.entry("SimpleMovingMomentumStrategy", Set.of("shortEma", "longEma", "cel")),
            Map.entry("HighLanderStrategy", Set.of("ema20", "ema50", "sma200", "hedgeScore")),
            Map.entry("ShortTermMomentumLongTermStrengthStrategy",
                    Set.of("sma10", "sma20", "sma50", "sma100", "adx14", "hedgeScore")),
            Map.entry("CANSLIMStrategy", Set.of("sma50", "sma200", "high52wLimit", "relVolume", "hedgeScore")),
            Map.entry("NewsBreakoutStrategy", Set.of("close", "shortSma10", "ema9", "ema21", "gapPct")),
            Map.entry("OMXS30SwingStrategy", Set.of("ema20", "ema50", "rsi14")),
            Map.entry("DailyBreakoutStrategy",
                    Set.of("sma200", "breakoutLimit", "stopLevel", "relVolume", "hedgeScore")),
            Map.entry("DailyOversoldBounceStrategy",
                    Set.of("sma20", "sma200", "rsi14", "bbLower", "low52wLimit", "stopLevel", "relVolume", "hedgeScore")),
            Map.entry("SwedishLongTermMomentumStrategy",
                    Set.of("sma50", "sma200", "roc6m", "roc3m", "omxRoc3m", "annualizedVol", "hedgeScore")),
            Map.entry("TrendFollowingStrategy", Set.of("close", "close252dAgo")),
            Map.entry("VVIXStrategy", Set.of("roc5")),
            Map.entry("CrudeOilStrategy", Set.of("roc5")),
            Map.entry("SP500Strategy", Set.of("sma200")),
            Map.entry("EURUSDStrategy", Set.of("roc10")),
            Map.entry("USDJPYStrategy", Set.of("roc5")),
            Map.entry("AUDUSDStrategy", Set.of("roc5")),
            Map.entry("OMXvsSTOXX50Strategy", Set.of("omxSpread")),
            Map.entry("TreasuryYieldStrategy", Set.of("roc5")),
            Map.entry("YieldCurveSpreadStrategy", Set.of("yieldSpread")),
            // Their rules compare the price itself with a fixed level: nothing to add.
            Map.entry("VIXStrategy", Set.of()),
            Map.entry("DXYStrategy", Set.of())));

    private static final Map<String, Set<String>> CRYPTO = new TreeMap<>(Map.ofEntries(
            Map.entry("BTCTrendFollower", Set.of("ema10", "ema20", "adx14")),
            Map.entry("CryptoBollingerSqueezeIntradayStrategy",
                    Set.of("close", "bbUpper", "bbMiddle", "bbLower", "bbwPct", "relVolume")),
            Map.entry("CryptoBtcEthStatArbIntradayStrategy", Set.of("close", "spreadZ")),
            Map.entry("CryptoEMACrossShortIntradayStrategy", Set.of("close", "ema9", "ema21", "rsi7", "barImbalance")),
            Map.entry("CryptoEmaAdxTrendIntradayStrategy", Set.of("close", "ema9", "ema21", "adx14", "atrPct")),
            Map.entry("CryptoEnsembleIntradayStrategy",
                    Set.of("close", "utcDayVwap", "vwapLimit", "trendSma", "rsi7", "relVol", "pdh", "pdl")),
            Map.entry("CryptoLiquiditySweepIntradayStrategy", Set.of("close", "pdh", "pdl")),
            Map.entry("CryptoMomentumSpilloverIntradayStrategy",
                    Set.of("close", "masterBrokeUp", "targetAbsChangePct")),
            Map.entry("CryptoNightReversionIntradayStrategy",
                    Set.of("close", "utcDayVwap", "vwapLimit", "rsi7", "relVol")),
            Map.entry("CryptoShortIntradayStrategy", Set.of("close", "rangeHigh", "rangeLow", "trendEma")),
            Map.entry("CryptoTimeOfDayIntradayStrategy", Set.of("close")),
            Map.entry("CryptoVWAPReversionIntradayStrategy",
                    Set.of("close", "utcDayVwap", "vwapLimit", "trendSma", "rsi7")),
            Map.entry("CryptoVolRegimeMomentumIntradayStrategy", Set.of("close", "ema9", "ema21", "adx14", "volRegime"))));

    private static AnnotationConfigApplicationContext equity;
    private static AnnotationConfigApplicationContext crypto;

    @BeforeAll
    static void startContexts() throws Exception {
        equity = context("equity");
        crypto = context("crypto");
    }

    @AfterAll
    static void closeContexts() {
        equity.close();
        crypto.close();
    }

    static Set<String> equityStrategies() {
        return EQUITY.keySet();
    }

    static Set<String> cryptoStrategies() {
        return CRYPTO.keySet();
    }

    @ParameterizedTest
    @MethodSource("equityStrategies")
    void equityStrategyShowsItsIndicators(String strategy) {
        assertIndicators(EQUITY.get(strategy), equity, strategy, "VOLV-B.ST");
    }

    @ParameterizedTest
    @MethodSource("cryptoStrategies")
    void cryptoStrategyShowsItsIndicators(String strategy) {
        // Stat-arb only trades BTC; the spillover strategy trades everything but BTC and ETH.
        String product = strategy.contains("Spillover") ? "SOL-EUR" : "BTC-EUR";
        assertIndicators(CRYPTO.get(strategy), crypto, strategy, product);
    }

    /** The scheduler trades on the singletons, so opening a chart must leave them alone, nested ones included. */
    @Test
    void leavesTheApplicationsStrategiesUntouched() {
        for (AnnotationConfigApplicationContext context : List.of(equity, crypto)) {
            Map<String, Set<String>> expected = context == equity ? EQUITY : CRYPTO;
            expected.keySet().forEach(s -> context.getBean(ChartIndicatorService.class)
                    .compute(s, context == equity ? "VOLV-B.ST" : "BTC-EUR"));
            StrategiesMap applicationStrategies = context.getBean(StrategiesMap.class);
            expected.keySet().forEach(s -> assertTrue(applicationStrategies.getIndicatorValues(s, null).isEmpty(),
                    s + " was built by the chart"));
        }
    }

    @Test
    void unknownStrategyOrSecurityGivesNoValuesInsteadOfAnError() {
        ChartIndicatorService service = equity.getBean(ChartIndicatorService.class);
        assertEquals(List.of(), service.compute("NoSuchStrategy", "VOLV-B.ST"));
        assertEquals(List.of(), service.compute("CANSLIMStrategy", "NO-SUCH.ST"));
    }

    private static void assertIndicators(Set<String> expected, AnnotationConfigApplicationContext context,
                                         String strategy, String security) {
        List<StrategyIndicatorValue> values = context.getBean(ChartIndicatorService.class).compute(strategy, security);
        assertEquals(new TreeSet<>(expected), values.stream()
                .map(StrategyIndicatorValue::getIndicator).collect(Collectors.toCollection(TreeSet::new)));
        for (int i = 1; i < values.size(); i++) {
            assertTrue(!values.get(i).getDate().before(values.get(i - 1).getDate()), "values must be in date order");
        }
    }

    private static AnnotationConfigApplicationContext context(String profile) throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        var sources = context.getEnvironment().getPropertySources();
        sources.addLast(new ResourcePropertySource("file:src/main/resources/application-" + profile + ".properties"));
        sources.addLast(new ResourcePropertySource("file:src/main/resources/application.properties"));
        sources.addFirst(new MapPropertySource("test", Map.of("forecast.lstm.enabled", "false")));

        mock(context, HedgeIndexService.class);
        mock(context, RecommendationTrendRepository.class);
        mock(context, NewsRepository.class);
        mock(context, RegimeForecastService.class);
        mock(context, CryptoRegimeService.class);
        mock(context, LstmSignalFilterService.class);
        TradingAccountService accounts = Mockito.mock(TradingAccountService.class, Mockito.RETURNS_DEEP_STUBS);
        when(accounts.getActiveTradingAccount().getAccountType().getInherentExitRule()).thenReturn(true);
        context.getBeanFactory().registerSingleton("tradingAccountService", accounts);

        List<String> names = profile.equals("crypto") ? List.of("BTC-EUR", "ETH-EUR", "SOL-EUR") : List.of("VOLV-B.ST");
        SecurityRepository securities = mock(context, SecurityRepository.class);
        BarSeriesService barSeries = mock(context, BarSeriesService.class);
        Map<Security, BarSeries> intraday = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            long id = i + 1;
            Security security = new Security(names.get(i), null, null, null);
            security.setId(id);
            when(securities.findByName(names.get(i))).thenReturn(security);
            when(securities.findById(id)).thenReturn(Optional.of(security));
            intraday.put(security, series(id, 1500, Duration.ofMinutes(15)));
        }
        when(barSeries.getDataSet(anyLong())).thenAnswer(call -> series(call.getArgument(0), 800, Duration.ofDays(1)));
        when(barSeries.getDataSet(anyString(), anyBoolean(), anyBoolean()))
                .thenAnswer(call -> series(99, 800, Duration.ofDays(1)));
        if (profile.equals("crypto")) {
            when(mock(context, IntradayDataService.class).buildAllSeriesFromDb()).thenReturn(intraday);
        }

        ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(context);
        scanner.addExcludeFilter(new RegexPatternTypeFilter(Pattern.compile(".*\\.strategies\\.filter\\..*")));
        scanner.scan("nu.itark.frosk.strategies");
        context.register(StrategiesMap.class, ChartIndicatorService.class);
        context.refresh();
        return context;
    }

    private static <T> T mock(AnnotationConfigApplicationContext context, Class<T> type) {
        T mock = Mockito.mock(type);
        // As a finished singleton: a bean definition would have the mock's own fields autowired.
        context.getBeanFactory().registerSingleton(type.getSimpleName(), mock);
        return mock;
    }

    /** Random walk ending now, so the retention window keeps its last part. */
    private static BarSeries series(long id, int bars, Duration bar) {
        BarSeries series = new BaseBarSeriesBuilder().withName(String.valueOf(id)).withNumTypeOf(DoubleNum.class).build();
        Random random = new Random(id);
        ZonedDateTime start = ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS).minus(bar.multipliedBy(bars));
        double close = 100;
        for (int i = 1; i <= bars; i++) {
            double open = close;
            close = Math.max(10, open * (1 + random.nextGaussian() * 0.015));
            series.addBar(start.plus(bar.multipliedBy(i)), open, Math.max(open, close) * 1.005,
                    Math.min(open, close) * 0.995, close, 1_000_000 * (0.5 + random.nextDouble()));
        }
        return series;
    }
}
