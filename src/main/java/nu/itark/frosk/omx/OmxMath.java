package nu.itark.frosk.omx;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure calculations behind the OMX pages: volatility forecast, portfolio value
 * curve and fundamental ranking. No Spring, no database, so it can be tested alone.
 */
public final class OmxMath {

    public static final int HORIZON = 21;
    private static final int MONTH = 22;
    private static final int MIN_TRAINING = 750;
    private static final double FLOOR = 1e-8;

    private OmxMath() {
    }

    public record Bar(LocalDate date, double open, double high, double low, double close,
                      double adjClose, long volume) {
    }

    // ── Volatility ──────────────────────────────────────────────────────

    /** Squared close-to-close log return, index i belongs to bar i+1. */
    static double[] squaredReturns(List<Bar> bars) {
        double[] r = new double[bars.size() - 1];
        for (int i = 1; i < bars.size(); i++) {
            double x = Math.log(bars.get(i).close() / bars.get(i - 1).close());
            r[i - 1] = x * x;
        }
        return r;
    }

    /**
     * Daily variance estimate: overnight gap squared plus Garman-Klass for the session.
     * Falls back to the squared close-to-close return when open/high/low are unusable.
     */
    static double[] rangeVariance(List<Bar> bars) {
        double[] v = new double[bars.size() - 1];
        double[] cc = squaredReturns(bars);
        for (int i = 1; i < bars.size(); i++) {
            Bar b = bars.get(i);
            double prevClose = bars.get(i - 1).close();
            if (!usableRange(b)) {
                v[i - 1] = Math.max(cc[i - 1], FLOOR);
                continue;
            }
            double gap = Math.log(b.open() / prevClose);
            double hl = Math.log(b.high() / b.low());
            double co = Math.log(b.close() / b.open());
            double gk = 0.5 * hl * hl - (2 * Math.log(2) - 1) * co * co;
            v[i - 1] = Math.max(gap * gap + Math.max(gk, 0), FLOOR);
        }
        return v;
    }

    public static boolean usableRange(Bar b) {
        return b.open() > 0 && b.low() > 0 && b.high() > b.low()
                && b.high() >= Math.max(b.open(), b.close()) * 0.999
                && b.low() <= Math.min(b.open(), b.close()) * 1.001;
    }

    private static double mean(double[] a, int from, int toInclusive) {
        double s = 0;
        for (int i = from; i <= toInclusive; i++) s += a[i];
        return s / (toInclusive - from + 1);
    }

    private static double[] features(double[] v, int t) {
        return new double[]{1.0,
                Math.log(v[t]),
                Math.log(mean(v, t - 4, t)),
                Math.log(mean(v, t - MONTH + 1, t))};
    }

    /**
     * HAR forecast of the mean daily variance over the next {@link #HORIZON} days, made at
     * index t using only information available at t. NaN when there is too little history.
     */
    static double harForecast(double[] v, double[] r2, int t) {
        int first = MONTH - 1;
        int last = t - HORIZON;
        if (last - first + 1 < MIN_TRAINING) return Double.NaN;
        double[][] xtx = new double[4][4];
        double[] xty = new double[4];
        double yy = 0;
        int n = 0;
        for (int s = first; s <= last; s++) {
            double[] x = features(v, s);
            double y = Math.log(Math.max(mean(r2, s + 1, s + HORIZON), FLOOR));
            for (int i = 0; i < 4; i++) {
                xty[i] += x[i] * y;
                for (int j = 0; j < 4; j++) xtx[i][j] += x[i] * x[j];
            }
            yy += y * y;
            n++;
        }
        double[] beta = solve(xtx, xty);
        if (beta == null) return Double.NaN;
        double sse = yy;
        for (int i = 0; i < 4; i++) sse -= beta[i] * xty[i];
        double resVar = Math.max(sse, 0) / (n - 4);
        double[] x = features(v, t);
        double p = 0;
        for (int i = 0; i < 4; i++) p += beta[i] * x[i];
        return Math.exp(p + resVar / 2);
    }

    /** Gaussian elimination with partial pivoting; null if singular. */
    static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }
        for (int c = 0; c < n; c++) {
            int p = c;
            for (int r = c + 1; r < n; r++) if (Math.abs(m[r][c]) > Math.abs(m[p][c])) p = r;
            if (Math.abs(m[p][c]) < 1e-12) return null;
            double[] tmp = m[c];
            m[c] = m[p];
            m[p] = tmp;
            for (int r = 0; r < n; r++) {
                if (r == c) continue;
                double f = m[r][c] / m[c][c];
                for (int k = c; k <= n; k++) m[r][k] -= f * m[c][k];
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = m[i][n] / m[i][i];
        return x;
    }

    /** The simple benchmark: exponentially weighted average of squared returns, lambda 0.94. */
    static double ewmaForecast(double[] r2, int t) {
        double h = mean(r2, 0, Math.min(MONTH, r2.length) - 1);
        for (int i = 0; i <= t; i++) h = 0.94 * h + 0.06 * r2[i];
        return h;
    }

    public static double annualVolPercent(double dailyVariance) {
        return Math.sqrt(252 * dailyVariance) * 100;
    }

    static double qlike(double realized, double forecast) {
        double q = Math.max(realized, FLOOR) / Math.max(forecast, FLOOR);
        return q - Math.log(q) - 1;
    }

    public record VolPoint(LocalDate madeOn, double har, double ewma, Double realized) {
    }

    public record VolReport(List<VolPoint> history, LocalDate asOf, Double latestRealized,
                            Double harNow, Double ewmaNow, int periods, Double qlikeHar,
                            Double qlikeEwma, Double pValue, boolean approved, int badRangeDays) {
    }

    /**
     * Walk-forward test on non-overlapping periods. Approval rule, fixed in advance:
     * at least 60 periods and a one-sided Diebold-Mariano p-value below 0.05 for HAR
     * having lower QLIKE than the EWMA benchmark.
     */
    public static VolReport volatility(List<Bar> bars) {
        if (bars.size() < 100) {
            return new VolReport(List.of(), null, null, null, null, 0, null, null, null, false, 0);
        }
        double[] v = rangeVariance(bars);
        double[] r2 = squaredReturns(bars);
        int n = r2.length;
        List<VolPoint> points = new ArrayList<>();
        List<Double> diff = new ArrayList<>();
        double sumHar = 0, sumEwma = 0;
        for (int t = MONTH - 1 + MIN_TRAINING + HORIZON - 1; t + HORIZON < n; t += HORIZON) {
            double har = harForecast(v, r2, t);
            if (Double.isNaN(har)) continue;
            double ewma = ewmaForecast(r2, t);
            double real = mean(r2, t + 1, t + HORIZON);
            double qh = qlike(real, har), qe = qlike(real, ewma);
            sumHar += qh;
            sumEwma += qe;
            diff.add(qe - qh);
            points.add(new VolPoint(bars.get(t + 1).date(), annualVolPercent(har),
                    annualVolPercent(ewma), annualVolPercent(real)));
        }
        int periods = diff.size();
        Double p = null;
        if (periods > 2) {
            double m = diff.stream().mapToDouble(d -> d).average().orElse(0);
            double ss = diff.stream().mapToDouble(d -> (d - m) * (d - m)).sum();
            double se = Math.sqrt(ss / (periods - 1) / periods);
            if (se > 0) p = 1 - normalCdf(m / se);
        }
        int bad = (int) bars.stream().filter(b -> !usableRange(b)).count();
        double now = harForecast(v, r2, n - 1);
        return new VolReport(points, bars.get(bars.size() - 1).date(),
                annualVolPercent(mean(r2, n - HORIZON, n - 1)),
                Double.isNaN(now) ? null : annualVolPercent(now),
                annualVolPercent(ewmaForecast(r2, n - 1)),
                periods,
                periods > 0 ? sumHar / periods : null,
                periods > 0 ? sumEwma / periods : null,
                p, periods >= 60 && p != null && p < 0.05, bad);
    }

    static double normalCdf(double z) {
        double t = 1 / (1 + 0.2316419 * Math.abs(z));
        double d = 0.3989422804014327 * Math.exp(-z * z / 2);
        double tail = d * t * (0.319381530 + t * (-0.356563782 + t * (1.781477937
                + t * (-1.821255978 + t * 1.330274429))));
        return z >= 0 ? 1 - tail : tail;
    }

    // ── Portfolio value curve ───────────────────────────────────────────

    public record CurvePoint(LocalDate date, double portfolio, double benchmark) {
    }

    public record Performance(List<CurvePoint> curve, double portfolioReturn, double benchmarkReturn,
                              double portfolioDrawdown, double benchmarkDrawdown, int entries,
                              double costPercent, int missingPrices) {
    }

    /**
     * Equal-weight value of the holdings recorded in each snapshot, against a benchmark.
     * A snapshot is taken after the close on day D, so it is first traded at the close of
     * the next trading day. Each holding gets 1/max(count, minSlots); the rest is cash.
     * Courtage is charged on every change of weight.
     */
    public static Performance performance(NavigableMap<LocalDate, Set<String>> snapshots,
                                          Map<String, NavigableMap<LocalDate, Double>> prices,
                                          NavigableMap<LocalDate, Double> benchmark,
                                          double courtagePercent, int minSlots) {
        List<CurvePoint> curve = new ArrayList<>();
        if (snapshots.isEmpty() || benchmark.isEmpty()) {
            return new Performance(curve, 0, 0, 0, 0, 0, 0, 0);
        }
        List<LocalDate> days = new ArrayList<>(benchmark.tailMap(snapshots.firstKey(), false).keySet());
        if (days.size() < 2) {
            return new Performance(curve, 0, 0, 0, 0, 0, 0, 0);
        }
        double value = 100, cost = 0;
        double base = benchmark.get(days.get(0));
        Map<String, Double> weights = new TreeMap<>();
        int entries = 0, missing = 0;
        double peakP = 100, peakB = 100, ddP = 0, ddB = 0;
        curve.add(new CurvePoint(days.get(0), 100, 100));
        for (int i = 1; i < days.size(); i++) {
            LocalDate prev = days.get(i - 1), day = days.get(i);
            Map.Entry<LocalDate, Set<String>> snap = snapshots.lowerEntry(prev);
            Set<String> held = snap == null ? Set.of() : snap.getValue();
            Map<String, Double> next = new TreeMap<>();
            double w = 1.0 / Math.max(held.size(), Math.max(minSlots, 1));
            for (String s : held) next.put(s, w);

            double turnover = 0;
            for (Map.Entry<String, Double> e : next.entrySet()) {
                if (!weights.containsKey(e.getKey())) entries++;
                turnover += Math.abs(e.getValue() - weights.getOrDefault(e.getKey(), 0.0));
            }
            for (Map.Entry<String, Double> e : weights.entrySet()) {
                if (!next.containsKey(e.getKey())) turnover += e.getValue();
            }
            weights = next;
            double fee = turnover * courtagePercent / 100;
            cost += fee * 100;

            double ret = 0;
            for (Map.Entry<String, Double> e : weights.entrySet()) {
                NavigableMap<LocalDate, Double> p = prices.get(e.getKey());
                Map.Entry<LocalDate, Double> from = p == null ? null : p.floorEntry(prev);
                Map.Entry<LocalDate, Double> to = p == null ? null : p.floorEntry(day);
                if (from == null || to == null || !to.getKey().equals(day)) {
                    missing++;
                    continue;
                }
                ret += e.getValue() * (to.getValue() / from.getValue() - 1);
            }
            value *= (1 - fee) * (1 + ret);
            double bench = 100 * benchmark.get(day) / base;
            peakP = Math.max(peakP, value);
            peakB = Math.max(peakB, bench);
            ddP = Math.min(ddP, value / peakP - 1);
            ddB = Math.min(ddB, bench / peakB - 1);
            curve.add(new CurvePoint(day, value, bench));
        }
        CurvePoint end = curve.get(curve.size() - 1);
        return new Performance(curve, end.portfolio() - 100, end.benchmark() - 100,
                ddP * 100, ddB * 100, entries, cost, missing);
    }

    // ── Ranking ─────────────────────────────────────────────────────────

    public record Factors(String symbol, Double earningsYield, Double roe, Double debtToEquity,
                          Double momentum, double turnover) {
    }

    public record Ranked(int position, String symbol, double score, Double earningsYield, Double roe,
                         Double debtToEquity, Double momentum) {
    }

    /** VOLV-A.ST and VOLV-B.ST are the same company; only the most traded share class is kept. */
    static String company(String symbol) {
        return symbol.replaceAll("\\.ST$", "").replaceAll("-(A|B|C|D|SDB|SEK)$", "");
    }

    /**
     * Percentile score per factor (low debt is good), weighted. A company needs momentum
     * and at least three of the four factors to be ranked.
     */
    public static List<Ranked> rank(List<Factors> input, double value, double quality,
                                    double debt, double momentum) {
        Map<String, Factors> unique = new LinkedHashMap<>();
        for (Factors f : input) {
            unique.merge(company(f.symbol()), f, (a, b) -> a.turnover() >= b.turnover() ? a : b);
        }
        List<Factors> eligible = unique.values().stream()
                .filter(f -> f.momentum() != null)
                .filter(f -> (f.earningsYield() != null ? 1 : 0) + (f.roe() != null ? 1 : 0)
                        + (f.debtToEquity() != null ? 1 : 0) >= 2)
                .toList();
        double[] ey = eligible.stream().mapToDouble(f -> nan(f.earningsYield())).toArray();
        double[] roe = eligible.stream().mapToDouble(f -> nan(f.roe())).toArray();
        double[] de = eligible.stream().mapToDouble(f -> -nan(f.debtToEquity())).toArray();
        double[] mom = eligible.stream().mapToDouble(f -> nan(f.momentum())).toArray();
        double[][] columns = {percentiles(ey), percentiles(roe), percentiles(de), percentiles(mom)};
        double[] weights = {value, quality, debt, momentum};

        List<Ranked> out = new ArrayList<>();
        for (int i = 0; i < eligible.size(); i++) {
            double sum = 0, total = 0;
            for (int k = 0; k < 4; k++) {
                if (Double.isNaN(columns[k][i])) continue;
                sum += weights[k] * columns[k][i];
                total += weights[k];
            }
            if (total <= 0) continue;
            Factors f = eligible.get(i);
            out.add(new Ranked(0, f.symbol(), sum / total, f.earningsYield(), f.roe(),
                    f.debtToEquity(), f.momentum()));
        }
        out.sort(Comparator.comparingDouble(Ranked::score).reversed().thenComparing(Ranked::symbol));
        List<Ranked> numbered = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            Ranked r = out.get(i);
            numbered.add(new Ranked(i + 1, r.symbol(), r.score(), r.earningsYield(), r.roe(),
                    r.debtToEquity(), r.momentum()));
        }
        return numbered;
    }

    private static double nan(Double d) {
        return d == null ? Double.NaN : d;
    }

    /** 0..100 per value; ties share their average; NaN stays NaN. */
    static double[] percentiles(double[] v) {
        double[] out = new double[v.length];
        long n = java.util.Arrays.stream(v).filter(x -> !Double.isNaN(x)).count();
        for (int i = 0; i < v.length; i++) {
            if (Double.isNaN(v[i])) {
                out[i] = Double.NaN;
                continue;
            }
            int below = 0, equal = 0;
            for (double x : v) {
                if (Double.isNaN(x)) continue;
                if (x < v[i]) below++;
                else if (x == v[i]) equal++;
            }
            out[i] = n <= 1 ? 50 : 100.0 * (below + (equal - 1) / 2.0) / (n - 1);
        }
        return out;
    }
}
