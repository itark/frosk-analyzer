package nu.itark.frosk.omx;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Reads the stored data and applies {@link OmxMath}. */
@Service
@Slf4j
public class OmxAnalysisService {

    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");
    private static final long MIN_TURNOVER_SEK = 1_000_000;

    @Autowired
    private OmxStore store;

    // ── Performance ─────────────────────────────────────────────────────

    public record StrategyRow(String strategy, double portfolioReturn, double excessReturn,
                              int entries, double costPercent) {
    }

    /** {@code stop} is true when the stop rule in docs/research/FRAMAT_portfolj-v1.md is met. */
    public record PerformanceReport(OmxMath.Performance total, List<StrategyRow> strategies,
                                    double courtagePercent, int slots, String benchmark,
                                    LocalDate from, double excessReturn, boolean stop) {
    }

    /** First snapshot to count when the caller gives no date: the first one built with the locked rules. */
    @Value("${omx.performance.from:2026-12-30}")
    private String performanceFrom;

    /** Percentage points behind the benchmark, and percent below its own peak, at which the portfolio is paused. */
    @Value("${omx.performance.stop.behind:10}")
    private double stopBehind;
    @Value("${omx.performance.stop.drawdown:15}")
    private double stopDrawdown;

    public PerformanceReport performance(double courtagePercent, int slots, LocalDate requestedFrom) {
        LocalDate from = requestedFrom != null ? requestedFrom : LocalDate.parse(performanceFrom);
        NavigableMap<LocalDate, Set<String>> all = new TreeMap<>();
        Map<String, NavigableMap<LocalDate, Set<String>>> byStrategy = new TreeMap<>();
        List<OmxStore.Holding> holdings = store.holdings().stream().filter(h -> !h.date().isBefore(from)).toList();
        // A later snapshot on the same day replaces the earlier one. Rows come in time order.
        Map<LocalDate, Long> lastOfDay = new HashMap<>();
        for (OmxStore.Holding h : holdings) lastOfDay.put(h.date(), h.snapshotId());
        holdings = holdings.stream().filter(h -> h.snapshotId() == lastOfDay.get(h.date())).toList();
        for (OmxStore.Holding h : holdings) all.put(h.date(), new TreeSet<>());
        for (OmxStore.Holding h : holdings) {
            if (h.symbol() == null) continue;
            all.get(h.date()).add(h.symbol());
        }
        for (OmxStore.Holding h : holdings) {
            if (h.symbol() == null || h.strategy() == null) continue;
            byStrategy.computeIfAbsent(h.strategy(), k -> {
                NavigableMap<LocalDate, Set<String>> m = new TreeMap<>();
                all.keySet().forEach(d -> m.put(d, new TreeSet<>()));
                return m;
            }).get(h.date()).add(h.symbol());
        }
        Map<String, NavigableMap<LocalDate, Double>> prices = new HashMap<>();
        all.values().forEach(set -> set.forEach(s -> prices.computeIfAbsent(s, store::adjustedCloses)));
        NavigableMap<LocalDate, Double> bench = store.adjustedCloses(OmxDataService.BENCHMARK);

        logPriceGaps(prices, all.isEmpty() ? null : all.firstKey(), bench);
        OmxMath.Performance total = OmxMath.performance(all, prices, bench, courtagePercent, slots);
        List<StrategyRow> rows = new ArrayList<>();
        byStrategy.forEach((name, snaps) -> {
            OmxMath.Performance p = OmxMath.performance(snaps, prices, bench, courtagePercent, slots);
            rows.add(new StrategyRow(name, p.portfolioReturn(), p.portfolioReturn() - p.benchmarkReturn(),
                    p.entries(), p.costPercent()));
        });
        return new PerformanceReport(total, rows, courtagePercent, slots, OmxDataService.BENCHMARK, from,
                total.portfolioReturn() - total.benchmarkReturn(), shouldStop(total, stopBehind, stopDrawdown));
    }

    static boolean shouldStop(OmxMath.Performance p, double behind, double drawdown) {
        return p.portfolioReturn() - p.benchmarkReturn() <= -behind || p.portfolioDrawdown() <= -drawdown;
    }

    /** Names the held symbols that lack prices on days when the benchmark traded. */
    private void logPriceGaps(Map<String, NavigableMap<LocalDate, Double>> prices, LocalDate from,
                              NavigableMap<LocalDate, Double> bench) {
        if (from == null) return;
        Set<LocalDate> days = bench.tailMap(from, false).keySet();
        Map<String, Long> gaps = new TreeMap<>();
        prices.forEach((symbol, p) -> {
            long n = days.stream().filter(d -> !p.containsKey(d)).count();
            if (n > 0) gaps.put(symbol, n);
        });
        if (!gaps.isEmpty()) log.info("OMX price gaps (days without a price) since {}: {}", from, gaps);
    }

    // ── Volatility ──────────────────────────────────────────────────────

    public record LogRow(LocalDate madeOn, Double harVol, Double ewmaVol, Double realizedVol) {
    }

    public record ForecastReport(OmxMath.VolReport model, List<LogRow> log, double targetVol,
                                 Double exposurePercent) {
    }

    public ForecastReport forecast(double targetVol) {
        List<OmxMath.Bar> bars = store.bars(OmxDataService.INDEX);
        OmxMath.VolReport report = OmxMath.volatility(bars);
        Map<LocalDate, Integer> index = new HashMap<>();
        for (int i = 0; i < bars.size(); i++) index.put(bars.get(i).date(), i);
        List<LogRow> log = new ArrayList<>();
        for (OmxStore.Forecast f : store.forecasts()) {
            Double realized = null;
            Integer at = index.get(f.madeOn());
            if (at != null && at + OmxMath.HORIZON < bars.size()) {
                double sum = 0;
                for (int i = at + 1; i <= at + OmxMath.HORIZON; i++) {
                    double r = Math.log(bars.get(i).close() / bars.get(i - 1).close());
                    sum += r * r;
                }
                realized = OmxMath.annualVolPercent(sum / OmxMath.HORIZON);
            }
            log.add(new LogRow(f.madeOn(), f.harVol(), f.ewmaVol(), realized));
        }
        Double exposure = report.harNow() == null ? null : Math.min(100, targetVol / report.harNow() * 100);
        return new ForecastReport(report, log, targetVol, exposure);
    }

    public boolean logForecast() {
        OmxMath.VolReport r = OmxMath.volatility(store.bars(OmxDataService.INDEX));
        if (r.harNow() == null) return false;
        return store.logForecast(new OmxStore.Forecast(r.asOf(), r.harNow(), r.ewmaNow()));
    }

    // ── Ranking ─────────────────────────────────────────────────────────

    /** All factor inputs from the newest fundamentals and the price history. */
    private List<OmxMath.Factors> factors() {
        List<OmxMath.Factors> out = new ArrayList<>();
        LocalDate today = LocalDate.now(STOCKHOLM);
        for (OmxStore.Snapshot s : store.latestSnapshots(today.minusDays(10))) {
            List<OmxMath.Bar> bars = store.bars(s.symbol());
            int n = bars.size();
            if (n < 253 || bars.get(n - 1).date().isBefore(today.minusDays(10))) continue;
            double turnover = bars.subList(n - 63, n).stream().mapToDouble(b -> b.close() * b.volume())
                    .sorted().toArray()[31];
            if (turnover < MIN_TURNOVER_SEK) continue;
            Double momentum = bars.get(n - 22).adjClose() / bars.get(n - 253).adjClose() - 1;

            // Yahoo's P/E handles reporting currency; loss makers have none, so use EPS/price.
            Double earningsYield = null;
            if (s.trailingPe() != null && s.trailingPe() > 0) earningsYield = 1 / s.trailingPe();
            else if (s.trailingEps() != null && s.trailingEps() < 0 && s.price() != null && s.price() > 0)
                earningsYield = s.trailingEps() / s.price();
            // Income, equity and debt share one reporting currency, so the ratios are safe.
            Double roe = null, debt = null;
            if (s.equity() != null && s.equity() > 0) {
                if (s.netIncomeTtm() != null) roe = s.netIncomeTtm() / s.equity();
                if (s.totalDebt() != null) debt = s.totalDebt() / s.equity();
            }
            out.add(new OmxMath.Factors(s.symbol(), earningsYield, roe, debt, momentum, turnover));
        }
        return out;
    }

    public record Weights(double value, double quality, double debt, double momentum) {
        String text() {
            return value + "/" + quality + "/" + debt + "/" + momentum;
        }
    }

    public record ForwardMonth(LocalDate from, LocalDate to, double topReturn, double benchmarkReturn) {
    }

    public record RankingReport(List<OmxMath.Ranked> preview, int universe, LocalDate savedDate,
                                Map<String, Integer> previousPositions, List<ForwardMonth> forward) {
    }

    public RankingReport ranking(Weights w, int top) {
        List<OmxMath.Ranked> ranked = OmxMath.rank(factors(), w.value(), w.quality(), w.debt(), w.momentum());
        List<LocalDate> dates = store.rankDates();
        Map<String, Integer> previous = new HashMap<>();
        LocalDate saved = null;
        if (!dates.isEmpty()) {
            saved = dates.get(dates.size() - 1);
            store.ranking(saved).forEach(r -> previous.put(r.symbol(), r.position()));
        }
        return new RankingReport(ranked.stream().limit(top).toList(), ranked.size(), saved, previous,
                forward(dates, top));
    }

    /** How each saved ranking's top names did until the next one (or until today). */
    private List<ForwardMonth> forward(List<LocalDate> dates, int top) {
        NavigableMap<LocalDate, Double> bench = store.adjustedCloses(OmxDataService.BENCHMARK);
        List<ForwardMonth> out = new ArrayList<>();
        if (bench.isEmpty()) return out;
        for (int i = 0; i < dates.size(); i++) {
            // Bought at the first close after the ranking date.
            LocalDate from = bench.higherKey(dates.get(i));
            LocalDate to = i + 1 < dates.size() ? bench.higherKey(dates.get(i + 1)) : bench.lastKey();
            if (from == null || to == null || !to.isAfter(from)) continue;
            double sum = 0;
            int n = 0;
            for (OmxMath.Ranked r : store.ranking(dates.get(i)).stream().limit(top).toList()) {
                NavigableMap<LocalDate, Double> p = store.adjustedCloses(r.symbol());
                Map.Entry<LocalDate, Double> a = p.floorEntry(from), b = p.floorEntry(to);
                if (a == null || b == null) continue;
                sum += b.getValue() / a.getValue() - 1;
                n++;
            }
            if (n > 0) {
                out.add(new ForwardMonth(from, to, sum / n * 100,
                        (bench.get(to) / bench.get(from) - 1) * 100));
            }
        }
        return out;
    }

    /** Saves at most one ranking per calendar month. Returns false if there already is one. */
    public synchronized boolean saveRanking(Weights w) {
        LocalDate today = LocalDate.now(STOCKHOLM);
        boolean exists = store.rankDates().stream()
                .anyMatch(d -> d.getYear() == today.getYear() && d.getMonth() == today.getMonth());
        if (exists) return false;
        List<OmxMath.Ranked> ranked = OmxMath.rank(factors(), w.value(), w.quality(), w.debt(), w.momentum());
        if (ranked.isEmpty()) return false;
        store.saveRanking(today, ranked, w.text());
        return true;
    }
}
