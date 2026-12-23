package nu.itark.frosk.util;

import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Detects price breaks no real trading day explains: an unadjusted (reverse) split, or a feed that alternates
 * between two price bases (seen on ATANA.ST, GOTL-B.ST and INTRUM.ST in 2026).
 *
 * <p>The test is symmetric, so it does not favour gains over losses.
 */
public final class PriceGuard {

    /** Default for {@code frosk.price.max.daily.ratio}. */
    public static final double DEFAULT_MAX_RATIO = 4.0;

    private PriceGuard() {
    }

    /** True if the close moved by more than {@code maxRatio} times, up or down, between two consecutive bars. */
    public static boolean isBreak(double previousClose, double close, double maxRatio) {
        if (previousClose <= 0 || close <= 0) return false;
        double ratio = close / previousClose;
        return ratio > maxRatio || ratio < 1 / maxRatio;
    }

    /**
     * The rows from the last break onwards, i.e. the part that shares one price basis with the newest row.
     * Returns the list itself when there is no break. Rows must be in time order.
     */
    public static <T> List<T> sinceLastBreak(List<T> rows, ToDoubleFunction<T> close, double maxRatio) {
        for (int i = rows.size() - 1; i > 0; i--) {
            if (isBreak(close.applyAsDouble(rows.get(i - 1)), close.applyAsDouble(rows.get(i)), maxRatio)) {
                return rows.subList(i, rows.size());
            }
        }
        return rows;
    }
}
