package nu.itark.frosk.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which open positions enter the daily portfolio. No I/O.
 *
 * <p>The rules follow the tests in {@code docs/research/strategier-mot-index-2026-12-30.md}: SQN measured before entry
 * said little about the next trade once it was above zero, so it screens out losers and is not a strict grade.
 */
final class PortfolioSelector {

    /** An open position. {@code id} is the FeaturedStrategy id, {@code score} comes from {@link #score}. */
    record Candidate(long id, String strategy, String security, String sector, double score, boolean held) {
    }

    /** Positions already in the portfolio first, so that a revised score cannot push them out. */
    private static final Comparator<Candidate> PRIORITY = Comparator.comparing(Candidate::held).reversed()
            .thenComparing(Comparator.comparingDouble(Candidate::score).reversed())
            .thenComparing(Candidate::strategy)
            .thenComparing(Candidate::security);

    /** Score of a position whose record is too short to judge. Never admitted, whatever the minimum is. */
    static final double UNKNOWN = Double.NEGATIVE_INFINITY;

    private PortfolioSelector() {
    }

    /**
     * SQN on percent returns. With fewer than {@code minTrades} closed trades in the stock the score is
     * {@link #UNKNOWN}, or, if {@code allStocks} is given, that of the strategy's trades over all stocks, scaled as if
     * there were {@code minTrades} of them so that the two are comparable.
     */
    static double score(List<Double> inStock, List<Double> allStocks, int minTrades) {
        if (inStock.size() >= minTrades) return quality(inStock) * Math.sqrt(inStock.size());
        return allStocks == null ? UNKNOWN : quality(allStocks) * Math.sqrt(minTrades);
    }

    /** Mean divided by standard deviation; 0 when there is nothing to measure. */
    private static double quality(List<Double> returns) {
        double mean = returns.stream().mapToDouble(r -> r).average().orElse(0);
        double variance = returns.stream().mapToDouble(r -> (r - mean) * (r - mean)).average().orElse(0);
        return variance < 1e-12 ? Math.signum(mean) : mean / Math.sqrt(variance);
    }

    /** The score is tested when a position is new. After that it stays until its strategy sells. */
    static List<Candidate> admitted(Collection<Candidate> open, double minScore) {
        return open.stream().filter(c -> c.held() || c.score() >= minScore).toList();
    }

    /** One position per stock, whichever strategies hold it. */
    static List<Candidate> onePerSecurity(Collection<Candidate> positions) {
        Map<String, Candidate> best = new HashMap<>();
        positions.stream().sorted(PRIORITY).forEach(c -> best.putIfAbsent(c.security(), c));
        return best.values().stream().sorted(PRIORITY).toList();
    }

    static List<Candidate> top(Collection<Candidate> positions, int limit) {
        return positions.stream().sorted(PRIORITY).limit(limit).toList();
    }

    /** The {@code limit} best, with at most {@code maxSectorRatio} of the resulting portfolio in one sector. */
    static List<Candidate> topWithSectorCap(Collection<Candidate> positions, int limit, double maxSectorRatio) {
        int maxPerSector = Math.max(1, (int) Math.ceil(Math.min(limit, positions.size()) * maxSectorRatio));
        Map<String, Integer> perSector = new HashMap<>();
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : positions.stream().sorted(PRIORITY).toList()) {
            if (out.size() == limit) break;
            if (perSector.merge(c.sector(), 1, Integer::sum) <= maxPerSector) out.add(c);
        }
        return out;
    }
}
