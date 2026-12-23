package nu.itark.frosk.omx;

import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.model.StrategyTrade;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.repo.StrategyTradeRepository;
import nu.itark.frosk.util.PriceGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Compares every daily equity strategy's closed trades with the core benchmark (plan-okad-avkastning-2026-12, fas 1).
 *
 * <p>Each closed trade (BUY → next SELL, filled at the open) is set against holding the benchmark over the same
 * window. The benchmark is measured on dividend-adjusted closes from the day before entry to the day before exit,
 * which approximates open-to-open. The trades are the strategies' stored backtests, so the numbers are in-sample
 * and on the optimistic side. A strategy is flagged for pausing when its trades over the last 12 months trail the
 * benchmark on average, with at least {@link #MIN_TRADES} trades. Trades held across an impossible price jump
 * ({@link PriceGuard}) are left out and counted: one of them can otherwise decide a strategy's whole average.
 */
@Service
@Slf4j
public class StrategyCoreService {

    /** The daily equity strategies (FeaturedStrategy names). */
    static final List<String> STRATEGIES = List.of(
            "CANSLIMStrategy", "DailyOversoldBounceStrategy", "EMATenTwentyStrategy", "EngulfingStrategy",
            "HaramiStrategy", "HighLanderStrategy", "NewsBreakoutStrategy", "RunawayGAPStrategy",
            "ShortTermMomentumLongTermStrengthStrategy", "SimpleMovingMomentumStrategy",
            "SwedishLongTermMomentumStrategy", "TrendFollowingStrategy");

    static final int MIN_TRADES = 20;
    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");

    @Autowired
    private OmxStore store;
    @Autowired
    private FeaturedStrategyRepository featuredStrategyRepository;
    @Autowired
    private StrategyTradeRepository strategyTradeRepository;
    @Autowired
    private SecurityRepository securityRepository;
    @Autowired
    private SecurityPriceRepository securityPriceRepository;

    @Value("${frosk.price.max.daily.ratio:4.0}")
    private double maxDailyPriceRatio = PriceGuard.DEFAULT_MAX_RATIO;

    /** The core you actually hold; must be a symbol in omx_daily_bar (adjusted closes). */
    @Value("${omx.core.benchmark:" + OmxDataService.BENCHMARK + "}")
    private String benchmark;

    public record Window(int trades, double meanNet, double meanExcess, double beatShare) {
    }

    public record Row(String strategy, Window last12m, Window all, String verdict) {
    }

    public record Report(String benchmark, LocalDate benchmarkFrom, LocalDate benchmarkTo, double courtagePercent,
                         List<Row> strategies, int tradesWithoutBenchmark,
                         int tradesWithPriceBreak) {
    }

    private record Trade(LocalDate buy, LocalDate sell, double net, double excess) {
    }

    public Report compare(double courtagePercent) {
        NavigableMap<LocalDate, Double> bench = store.adjustedCloses(benchmark);
        if (bench.isEmpty()) {
            return new Report(benchmark, null, null, courtagePercent, List.of(), 0, 0);
        }
        double roundTrip = 2 * courtagePercent;
        LocalDate cut = LocalDate.now(STOCKHOLM).minusYears(1);
        List<Row> rows = new ArrayList<>();
        int missing = 0, broken = 0;
        Map<String, NavigableSet<LocalDate>> breaks = new HashMap<>();
        for (String name : STRATEGIES) {
            List<Trade> trades = new ArrayList<>();
            for (FeaturedStrategy fs : featuredStrategyRepository.findByName(name)) {
                if (fs.getSecurityName() == null || !fs.getSecurityName().endsWith(".ST")) continue;
                List<StrategyTrade> list = new ArrayList<>(strategyTradeRepository.findByFeaturedStrategyId(fs.getId()));
                list.sort(Comparator.comparing(StrategyTrade::getDate)
                        .thenComparing(t -> "BUY".equals(t.getType()) ? 0 : 1));
                StrategyTrade open = null;
                for (StrategyTrade t : list) {
                    if ("BUY".equals(t.getType())) {
                        open = t;
                    } else if ("SELL".equals(t.getType()) && open != null) {
                        if (spansBreak(open, t, breaks.computeIfAbsent(fs.getSecurityName(), this::priceBreaks))) {
                            broken++;
                        } else {
                            Trade tr = toTrade(open, t, bench, roundTrip);
                            if (tr == null) missing++; else trades.add(tr);
                        }
                        open = null;
                    }
                }
            }
            Window all = window(trades);
            Window recent = window(trades.stream().filter(t -> !t.sell().isBefore(cut)).toList());
            String verdict = recent.trades() < MIN_TRADES ? "För få affärer"
                    : recent.meanExcess() > 0 ? "Slår riktmärket" : "Pausa (skuggläge)";
            rows.add(new Row(name.replace("Strategy", ""), recent, all, verdict));
        }
        rows.sort(Comparator.comparingDouble((Row r) -> r.last12m().trades() >= MIN_TRADES ? r.last12m().meanExcess() : -1e9)
                .reversed());
        log.info("Strategy vs core ({}): {} strategies, {} trades without benchmark data, {} left out for price breaks",
                benchmark, rows.size(), missing, broken);
        return new Report(benchmark, bench.firstKey(), bench.lastKey(), courtagePercent, rows, missing, broken);
    }

    /** Days on which the stored close jumped impossibly far from the previous one. */
    private NavigableSet<LocalDate> priceBreaks(String symbol) {
        NavigableSet<LocalDate> out = new TreeSet<>();
        Security security = securityRepository.findByName(symbol);
        if (security == null) return out;
        double previous = 0;
        for (SecurityPrice p : securityPriceRepository.findBySecurityIdOrderByTimestamp(security.getId())) {
            if (p.getClose() == null || p.getClose().signum() <= 0) continue;
            double close = p.getClose().doubleValue();
            if (PriceGuard.isBreak(previous, close, maxDailyPriceRatio)) out.add(day(p.getTimestamp()));
            previous = close;
        }
        return out;
    }

    /** Both fills are at the open, so a break on the entry or the exit day also counts. */
    static boolean spansBreak(StrategyTrade buy, StrategyTrade sell, NavigableSet<LocalDate> breaks) {
        return !breaks.subSet(day(buy.getDate()), true, day(sell.getDate()), true).isEmpty();
    }

    private static Trade toTrade(StrategyTrade buy, StrategyTrade sell, NavigableMap<LocalDate, Double> bench,
                                 double roundTrip) {
        if (buy.getPrice() == null || sell.getPrice() == null || buy.getPrice().signum() <= 0) return null;
        LocalDate b = day(buy.getDate()), s = day(sell.getDate());
        Map.Entry<LocalDate, Double> b0 = bench.lowerEntry(b), b1 = bench.lowerEntry(s);
        if (b0 == null || b1 == null || b0.getKey().isBefore(b.minusDays(7)) || !s.isAfter(b)) return null;
        double r = (sell.getPrice().doubleValue() / buy.getPrice().doubleValue() - 1) * 100 - roundTrip;
        double m = (b1.getValue() / b0.getValue() - 1) * 100;
        return new Trade(b, s, r, r - m);
    }

    private static Window window(List<Trade> t) {
        if (t.isEmpty()) return new Window(0, 0, 0, 0);
        double net = 0, ex = 0;
        int beat = 0;
        for (Trade x : t) {
            net += x.net();
            ex += x.excess();
            if (x.excess() > 0) beat++;
        }
        int n = t.size();
        return new Window(n, net / n, ex / n, (double) beat / n);
    }

    private static LocalDate day(Date d) {
        if (d instanceof java.sql.Date sd) return sd.toLocalDate();
        return d.toInstant().atZone(STOCKHOLM).toLocalDate();
    }
}
