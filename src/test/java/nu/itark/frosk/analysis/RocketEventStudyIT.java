package nu.itark.frosk.analysis;

import nu.itark.frosk.coinbase.BaseIntegrationTest;
import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.model.StrategyTrade;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.repo.StrategyTradeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Event study for "rockets": do liquid Swedish stocks that jump on unusual volume keep going,
 * net of cost and market-adjusted? Read-only; writes only target/rocket-event-study-report.txt.
 *
 * <p>All parameters are locked by docs/research/PREREG_rocket_event_study.md. Do not tune them after
 * seeing output; log any change in that file's section 9.
 *
 * <p>Written without having been run. Compile it and read the funnel at the top of the report
 * before trusting any number.
 */
public class RocketEventStudyIT extends BaseIntegrationTest {

    private static final ZoneId STHLM = ZoneId.of("Europe/Stockholm");

    // ---- Pre-registered parameters (PREREG section 2) ----
    private static final double MIN_RETURN = 0.08;
    private static final double MAX_RETURN = 0.50;
    private static final double MIN_VOL_RATIO = 2.0;
    private static final double MIN_PRIOR_CLOSE = 5.0;
    private static final double MIN_MED_TURNOVER = 5_000_000.0;
    private static final double GAP_SPLIT = 0.03;
    private static final double CLOSE_LOC_SPLIT = 0.75;
    private static final int[] HORIZONS = {1, 5, 10};
    private static final int PRIMARY_K = 1;               // index of H = 5 in HORIZONS
    private static final double COST_PP = 0.30;           // round trip, percentage points
    private static final double COST_PP_STRESS = 0.60;
    private static final int LOOKBACK = 20;
    private static final int MIN_BENCH_COUNT = 20;
    private static final int BOOTSTRAP = 4000;
    private static final long SEED = 20261212L;
    private static final int CAPTURE_DAYS = 5;

    private static final List<String> CAPTURE_STRATEGIES = List.of(
            "ShortTermMomentumLongTermStrengthStrategy",
            "HighLanderStrategy",
            "SwedishLongTermMomentumStrategy",
            "DailyOversoldBounceStrategy",
            "CANSLIMStrategy",
            "NewsBreakoutStrategy",
            "DailyBreakoutStrategy",
            "OMXS30SwingStrategy");

    @Autowired SecurityRepository securityRepository;
    @Autowired SecurityPriceRepository securityPriceRepository;
    @Autowired FeaturedStrategyRepository featuredStrategyRepository;
    @Autowired StrategyTradeRepository strategyTradeRepository;

    // ---- Small value types ----
    private static final class Series {
        final String name;
        final LocalDate[] d;
        final double[] o, h, l, c, v;

        Series(String name, List<SecurityPrice> rows) {
            this.name = name;
            List<LocalDate> dd = new ArrayList<>();
            List<double[]> vals = new ArrayList<>();
            for (SecurityPrice p : rows) {
                if (p.getTimestamp() == null || p.getOpen() == null || p.getHigh() == null
                        || p.getLow() == null || p.getClose() == null) continue;
                double o = p.getOpen().doubleValue(), h = p.getHigh().doubleValue();
                double l = p.getLow().doubleValue(), c = p.getClose().doubleValue();
                if (!(o > 0 && h > 0 && l > 0 && c > 0)) continue;
                Number vol = p.getVolume();
                LocalDate day = Instant.ofEpochMilli(p.getTimestamp().getTime()).atZone(STHLM).toLocalDate();
                if (!dd.isEmpty() && !day.isAfter(dd.get(dd.size() - 1))) continue; // keep strictly increasing
                dd.add(day);
                vals.add(new double[]{o, h, l, c, vol == null ? 0.0 : vol.doubleValue()});
            }
            int n = dd.size();
            d = dd.toArray(new LocalDate[0]);
            o = new double[n]; h = new double[n]; l = new double[n]; c = new double[n]; v = new double[n];
            for (int i = 0; i < n; i++) {
                double[] x = vals.get(i);
                o[i] = x[0]; h[i] = x[1]; l[i] = x[2]; c[i] = x[3]; v[i] = x[4];
            }
        }

        int n() { return d.length; }
    }

    private record Event(String name, LocalDate eventDate, LocalDate entryDate,
                         double ret, double gap, double volRatio, double closeLoc, double[] fwd) {}

    private record Obs(LocalDate date, String name, double val) {}

    private static final class Stat {
        int n;
        double mean = Double.NaN, median = Double.NaN, winRate = Double.NaN;
        double lo = Double.NaN, hi = Double.NaN, p = Double.NaN;
        double firstHalf = Double.NaN, secondHalf = Double.NaN, maxTickerShare = Double.NaN;
    }

    // ---- The study ----
    @Test
    public void rocketEventStudy() throws Exception {
        List<Security> securities = new ArrayList<>();
        securities.addAll(securityRepository.findByDatabaseAndActive("YAHOO", true));
        securities.addAll(securityRepository.findByDatabaseAndActive("YAHOO", false));

        Map<LocalDate, double[]> bench = new HashMap<>();
        List<Event> events = new ArrayList<>();
        long[] funnel = new long[5];
        int seriesUsed = 0;
        LocalDate firstDate = null, lastDate = null;

        for (Security s : securities) {
            String n = s.getName();
            if (n == null || n.startsWith("^") || n.endsWith("=X") || n.endsWith("=F")) continue;
            Series ser = new Series(n, securityPriceRepository.findBySecurityIdOrderByTimestamp(s.getId()));
            if (ser.n() < LOOKBACK + 3) continue;
            seriesUsed++;
            if (firstDate == null || ser.d[0].isBefore(firstDate)) firstDate = ser.d[0];
            if (lastDate == null || ser.d[ser.n() - 1].isAfter(lastDate)) lastDate = ser.d[ser.n() - 1];
            scan(ser, bench, events, funnel);
        }
        assertFalse(events.isEmpty(), "No events found - is the test database populated with prices?");

        StringBuilder out = new StringBuilder();
        out.append("=== ROCKET EVENT STUDY (PREREG_rocket_event_study.md) ===\n");
        out.append(String.format(Locale.ROOT, "Securities with data: %d | price dates %s .. %s | events: %d%n",
                seriesUsed, firstDate, lastDate, events.size()));
        out.append("\nFunnel (stock-days): ret>=8% -> <=50% -> prior close>=5 -> median turnover>=5M -> volume>=2x median\n");
        out.append(String.format(Locale.ROOT, "  %d -> %d -> %d -> %d -> %d%n",
                funnel[0], funnel[1], funnel[2], funnel[3], funnel[4]));

        Map<Integer, Integer> perYear = new TreeMap<>();
        for (Event e : events) perYear.merge(e.eventDate().getYear(), 1, Integer::sum);
        out.append("Events per year: ").append(perYear).append("\n");

        // ---- Primary and secondary results per horizon ----
        for (int k = 0; k < HORIZONS.length; k++) {
            List<Obs> net = observations(events, bench, k, e -> true, COST_PP, true);
            Stat st = stat(net);
            appendStat(out, "All events, H=" + HORIZONS[k] + (k == PRIMARY_K ? "  [PRIMARY]" : ""), st);
        }

        List<Obs> primary = observations(events, bench, PRIMARY_K, e -> true, COST_PP, true);
        Stat primaryStat = stat(primary);
        Stat gross = stat(observations(events, bench, PRIMARY_K, e -> true, 0.0, false));
        Stat stress = stat(observations(events, bench, PRIMARY_K, e -> true, COST_PP_STRESS, true));
        appendStat(out, "H=5 raw gross (no market adjustment, no cost)", gross);
        appendStat(out, "H=5 stress cost " + COST_PP_STRESS + " pp", stress);

        // ---- Sub-legs (H2, H3), Holm over the two ----
        Stat gapLeg = stat(observations(events, bench, PRIMARY_K, e -> e.gap() >= GAP_SPLIT, COST_PP, true));
        Stat gapRest = stat(observations(events, bench, PRIMARY_K, e -> e.gap() < GAP_SPLIT, COST_PP, true));
        Stat locLeg = stat(observations(events, bench, PRIMARY_K, e -> e.closeLoc() >= CLOSE_LOC_SPLIT, COST_PP, true));
        Stat locRest = stat(observations(events, bench, PRIMARY_K, e -> e.closeLoc() < CLOSE_LOC_SPLIT, COST_PP, true));
        double[] holm = holm2(gapLeg.p, locLeg.p);
        out.append("\n--- Sub-legs at H=5 ---\n");
        appendStat(out, String.format(Locale.ROOT, "H2 gap>=3%%  (Holm p=%.3f)", holm[0]), gapLeg);
        appendStat(out, "    gap<3% (descriptive)", gapRest);
        appendStat(out, String.format(Locale.ROOT, "H3 closeLoc>=0.75  (Holm p=%.3f)", holm[1]), locLeg);
        appendStat(out, "    closeLoc<0.75 (descriptive)", locRest);

        // ---- Decision rule (PREREG section 5), primary H1 ----
        out.append("\n--- Decision rule, H1 (all must pass) ---\n");
        boolean c1 = primaryStat.mean >= 0.50;
        boolean c2 = primaryStat.p < 0.10;
        boolean c3 = primaryStat.firstHalf > 0 && primaryStat.secondHalf > 0;
        boolean c4 = primaryStat.n >= 100;
        boolean c5 = primaryStat.maxTickerShare <= 0.15;
        boolean c6 = stress.mean > 0;
        out.append(String.format(Locale.ROOT, "1 mean >= +0.50pp         : %s (%.3f)%n", pf(c1), primaryStat.mean));
        out.append(String.format(Locale.ROOT, "2 bootstrap p < 0.10      : %s (%.3f)%n", pf(c2), primaryStat.p));
        out.append(String.format(Locale.ROOT, "3 both halves > 0          : %s (%.3f / %.3f)%n", pf(c3), primaryStat.firstHalf, primaryStat.secondHalf));
        out.append(String.format(Locale.ROOT, "4 n >= 100                 : %s (%d)%n", pf(c4), primaryStat.n));
        out.append(String.format(Locale.ROOT, "5 max ticker share <= 15%% : %s (%.1f%%)%n", pf(c5), primaryStat.maxTickerShare * 100));
        out.append(String.format(Locale.ROOT, "6 stress-cost mean > 0     : %s (%.3f)%n", pf(c6), stress.mean));
        out.append("H1 overall: ").append(c1 && c2 && c3 && c4 && c5 && c6 ? "PASS" : "FAIL").append("\n");

        // ---- Capture rate (descriptive) ----
        appendCapture(out, events);

        // ---- Most recent events, for sanity ----
        out.append("\n--- 15 most recent events ---\n");
        events.stream().sorted(Comparator.comparing(Event::eventDate).reversed()).limit(15).forEach(e ->
                out.append(String.format(Locale.ROOT, "%-12s %s ret=%+.1f%% gap=%+.1f%% vol=%.1fx closeLoc=%.2f%n",
                        e.name(), e.eventDate(), e.ret() * 100, e.gap() * 100, e.volRatio(), e.closeLoc())));

        String report = out.toString();
        System.out.println(report);
        Path target = Path.of("target");
        if (Files.isDirectory(target)) {
            Files.writeString(target.resolve("rocket-event-study-report.txt"), report);
        }
    }

    // ---- Scanning one security ----
    private void scan(Series s, Map<LocalDate, double[]> bench, List<Event> events, long[] funnel) {
        int n = s.n();
        for (int j = LOOKBACK; j < n; j++) {
            if (days(s.d[j - 1], s.d[j]) > 5) continue;
            double prevClose = s.c[j - 1];
            double ret = s.c[j] / prevClose - 1.0;
            double medTurn = medianTurnover(s, j);
            double medVol = medianVolume(s, j);
            double volRatio = medVol > 0 ? s.v[j] / medVol : 0.0;

            if (ret >= MIN_RETURN) {
                funnel[0]++;
                if (ret <= MAX_RETURN) {
                    funnel[1]++;
                    if (prevClose >= MIN_PRIOR_CLOSE) {
                        funnel[2]++;
                        if (medTurn >= MIN_MED_TURNOVER) {
                            funnel[3]++;
                            if (volRatio >= MIN_VOL_RATIO) funnel[4]++;
                        }
                    }
                }
            }

            boolean liquid = prevClose >= MIN_PRIOR_CLOSE && medTurn >= MIN_MED_TURNOVER;
            if (!liquid) continue;
            int e = j + 1;
            if (e >= n || days(s.d[j], s.d[e]) > 5) continue;

            double[] fwd = new double[HORIZONS.length];
            Arrays.fill(fwd, Double.NaN);
            double[] b = bench.computeIfAbsent(s.d[e], k -> new double[2 * HORIZONS.length]);
            for (int k = 0; k < HORIZONS.length; k++) {
                int h = HORIZONS[k];
                int x = e + h - 1;
                if (x < n && days(s.d[e], s.d[x]) <= 2L * h + 4) {
                    fwd[k] = s.c[x] / s.o[e] - 1.0;
                    b[2 * k] += fwd[k];
                    b[2 * k + 1] += 1;
                }
            }

            if (ret >= MIN_RETURN && ret <= MAX_RETURN && volRatio >= MIN_VOL_RATIO) {
                double range = s.h[j] - s.l[j];
                double closeLoc = range > 0 ? (s.c[j] - s.l[j]) / range : 0.5;
                double gap = s.o[j] / prevClose - 1.0;
                events.add(new Event(s.name, s.d[j], s.d[e], ret, gap, volRatio, closeLoc, fwd));
            }
        }
    }

    private static long days(LocalDate a, LocalDate b) {
        return ChronoUnit.DAYS.between(a, b);
    }

    private static double medianTurnover(Series s, int j) {
        double[] t = new double[LOOKBACK];
        for (int i = 0; i < LOOKBACK; i++) t[i] = s.c[j - LOOKBACK + i] * s.v[j - LOOKBACK + i];
        return median(t);
    }

    private static double medianVolume(Series s, int j) {
        double[] t = new double[LOOKBACK];
        for (int i = 0; i < LOOKBACK; i++) t[i] = s.v[j - LOOKBACK + i];
        return median(t);
    }

    private static double median(double[] a) {
        double[] c = a.clone();
        Arrays.sort(c);
        int m = c.length / 2;
        return c.length % 2 == 1 ? c[m] : (c[m - 1] + c[m]) / 2.0;
    }

    // ---- Observations: excess (or raw) return per event, in percentage points, net of cost ----
    private List<Obs> observations(List<Event> events, Map<LocalDate, double[]> bench, int k,
                                   java.util.function.Predicate<Event> filter, double costPp, boolean marketAdjust) {
        List<Obs> out = new ArrayList<>();
        for (Event e : events) {
            if (!filter.test(e)) continue;
            double f = e.fwd()[k];
            if (Double.isNaN(f)) continue;
            double adj = 0.0;
            if (marketAdjust) {
                double[] b = bench.get(e.entryDate());
                if (b == null || b[2 * k + 1] < MIN_BENCH_COUNT) continue;
                adj = b[2 * k] / b[2 * k + 1];
            }
            out.add(new Obs(e.eventDate(), e.name(), (f - adj) * 100.0 - costPp));
        }
        return out;
    }

    // ---- Statistics ----
    private Stat stat(List<Obs> obs) {
        Stat st = new Stat();
        st.n = obs.size();
        if (st.n == 0) return st;

        double sum = 0;
        int wins = 0;
        double[] vals = new double[st.n];
        Map<LocalDate, double[]> byDate = new TreeMap<>();
        Map<String, Integer> byTicker = new HashMap<>();
        for (int i = 0; i < st.n; i++) {
            Obs o = obs.get(i);
            sum += o.val();
            if (o.val() > 0) wins++;
            vals[i] = o.val();
            double[] a = byDate.computeIfAbsent(o.date(), x -> new double[2]);
            a[0] += o.val();
            a[1] += 1;
            byTicker.merge(o.name(), 1, Integer::sum);
        }
        st.mean = sum / st.n;
        st.median = median(vals);
        st.winRate = (double) wins / st.n;
        st.maxTickerShare = Collections.max(byTicker.values()) / (double) st.n;

        // Halves by event date (split at the median date)
        List<LocalDate> dates = new ArrayList<>();
        for (Obs o : obs) dates.add(o.date());
        Collections.sort(dates);
        LocalDate mid = dates.get(st.n / 2);
        double s1 = 0, s2 = 0;
        int n1 = 0, n2 = 0;
        for (Obs o : obs) {
            if (o.date().isBefore(mid)) { s1 += o.val(); n1++; } else { s2 += o.val(); n2++; }
        }
        st.firstHalf = n1 > 0 ? s1 / n1 : Double.NaN;
        st.secondHalf = n2 > 0 ? s2 / n2 : Double.NaN;

        // Day-block bootstrap: resample whole event dates with replacement
        double[][] g = byDate.values().toArray(new double[0][]);
        Random rnd = new Random(SEED);
        double[] means = new double[BOOTSTRAP];
        int notPositive = 0;
        for (int b = 0; b < BOOTSTRAP; b++) {
            double bs = 0, bc = 0;
            for (int i = 0; i < g.length; i++) {
                double[] pick = g[rnd.nextInt(g.length)];
                bs += pick[0];
                bc += pick[1];
            }
            means[b] = bc > 0 ? bs / bc : 0.0;
            if (means[b] <= 0) notPositive++;
        }
        Arrays.sort(means);
        st.lo = means[(int) Math.floor(0.05 * (BOOTSTRAP - 1))];
        st.hi = means[(int) Math.ceil(0.95 * (BOOTSTRAP - 1))];
        st.p = (double) notPositive / BOOTSTRAP;
        return st;
    }

    private static double[] holm2(double p1, double p2) {
        double[] adj = new double[2];
        if (p1 <= p2) {
            adj[0] = Math.min(1.0, 2 * p1);
            adj[1] = Math.min(1.0, Math.max(adj[0], p2));
        } else {
            adj[1] = Math.min(1.0, 2 * p2);
            adj[0] = Math.min(1.0, Math.max(adj[1], p1));
        }
        return adj;
    }

    private static String pf(boolean b) { return b ? "PASS" : "FAIL"; }

    private static void appendStat(StringBuilder out, String label, Stat s) {
        if (s.n == 0) {
            out.append(String.format(Locale.ROOT, "%-46s n=0%n", label));
            return;
        }
        out.append(String.format(Locale.ROOT,
                "%-46s n=%-5d mean=%+.3f median=%+.3f win=%.0f%% CI90=[%+.3f,%+.3f] p=%.3f halves=%+.3f/%+.3f maxTicker=%.1f%%%n",
                label, s.n, s.mean, s.median, s.winRate * 100, s.lo, s.hi, s.p, s.firstHalf, s.secondHalf,
                s.maxTickerShare * 100));
    }

    // ---- Capture rate: did any daily strategy already issue a BUY around the event? ----
    private void appendCapture(StringBuilder out, List<Event> events) {
        Set<String> names = new HashSet<>();
        for (Event e : events) names.add(e.name());

        Map<String, Map<String, List<LocalDate>>> buys = new HashMap<>();
        for (String strategy : CAPTURE_STRATEGIES) {
            Map<String, List<LocalDate>> perSecurity = new HashMap<>();
            for (FeaturedStrategy fs : featuredStrategyRepository.findByName(strategy)) {
                if (!names.contains(fs.getSecurityName())) continue;
                for (StrategyTrade t : strategyTradeRepository.findByFeaturedStrategyId(fs.getId())) {
                    if (t.getDate() == null || !"BUY".equals(t.getType())) continue;
                    LocalDate day = Instant.ofEpochMilli(t.getDate().getTime()).atZone(STHLM).toLocalDate();
                    perSecurity.computeIfAbsent(fs.getSecurityName(), x -> new ArrayList<>()).add(day);
                }
            }
            buys.put(strategy, perSecurity);
        }

        out.append("\n--- Capture rate (descriptive): BUY signal from day t to t+").append(CAPTURE_DAYS)
                .append(" calendar days; 'pre' = BUY in the 5 days before t ---\n");
        int total = events.size();
        int anyCaptured = 0, anyPre = 0;
        Map<String, int[]> perStrategy = new TreeMap<>();
        for (Event e : events) {
            boolean any = false, anyP = false;
            for (String strategy : CAPTURE_STRATEGIES) {
                List<LocalDate> dates = buys.get(strategy).getOrDefault(e.name(), List.of());
                boolean cap = false, pre = false;
                for (LocalDate b : dates) {
                    if (!b.isBefore(e.eventDate()) && !b.isAfter(e.eventDate().plusDays(CAPTURE_DAYS))) cap = true;
                    if (!b.isBefore(e.eventDate().minusDays(5)) && b.isBefore(e.eventDate())) pre = true;
                }
                int[] c = perStrategy.computeIfAbsent(strategy, x -> new int[2]);
                if (cap) { c[0]++; any = true; }
                if (pre) { c[1]++; anyP = true; }
            }
            if (any) anyCaptured++;
            if (anyP) anyPre++;
        }
        out.append(String.format(Locale.ROOT, "Any strategy: captured %d of %d (%.1f%%), pre-entered %d (%.1f%%)%n",
                anyCaptured, total, 100.0 * anyCaptured / total, anyPre, 100.0 * anyPre / total));
        perStrategy.forEach((name, c) -> out.append(String.format(Locale.ROOT,
                "  %-44s captured=%d  pre=%d%n", name, c[0], c[1])));
    }
}
