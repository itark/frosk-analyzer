package nu.itark.frosk.dataset;

import nu.itark.frosk.model.SecurityPrice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Decides which daily bars to write, given what is stored and what the feed returned. No I/O.
 *
 * <ul>
 *   <li>Bars after the last stored day are added, the day right after it included.</li>
 *   <li>Stored bars that differ from the feed are corrected: they may have been fetched while the market was open.
 *       The last one always, older ones only on the same price basis (see below).</li>
 *   <li>Days missing between stored days are filled in, but only where the feed and the stored rows on both sides
 *       share a price basis. After a split the feed is adjusted and the stored rows are not, so filling there would
 *       mix two price levels.</li>
 * </ul>
 */
final class PriceSyncPlan {

    /** Largest feed/stored ratio still taken as the same basis. Above intraday drift, below a 5:4 split. */
    static final double MAX_BASIS_RATIO = 1.2;

    final List<SecurityPrice> added = new ArrayList<>();
    final List<SecurityPrice> filled = new ArrayList<>();
    final List<SecurityPrice> corrected = new ArrayList<>();
    /** Missing days left alone because the price basis did not match. */
    int skippedGaps;

    private PriceSyncPlan() {
    }

    /**
     * @param stored    rows in the database for one security, in any order
     * @param feed      bars from the feed for the same security, in any order
     * @param firstDate earliest day to add when nothing is stored
     */
    static PriceSyncPlan of(List<SecurityPrice> stored, List<SecurityPrice> feed, LocalDate firstDate) {
        PriceSyncPlan plan = new PriceSyncPlan();
        NavigableMap<LocalDate, SecurityPrice> have = byDay(stored);
        NavigableMap<LocalDate, SecurityPrice> bars = byDay(feed);

        if (have.isEmpty()) {
            plan.added.addAll(bars.tailMap(firstDate, true).values());
            return plan;
        }

        LocalDate last = have.lastKey();
        plan.added.addAll(bars.tailMap(last, false).values());

        // Corrections go last: the gap check needs the closes as they were stored.
        List<LocalDate> toCorrect = new ArrayList<>();
        for (Map.Entry<LocalDate, SecurityPrice> bar : bars.subMap(have.firstKey(), true, last, false).entrySet()) {
            SecurityPrice existing = have.get(bar.getKey());
            if (existing != null) {
                if (sameBasis(existing, bar.getValue())) toCorrect.add(bar.getKey());
                continue;
            }
            LocalDate before = have.lowerKey(bar.getKey());
            LocalDate after = have.higherKey(bar.getKey());
            if (sameBasis(have.get(before), bars.get(before)) && sameBasis(have.get(after), bars.get(after))) {
                plan.filled.add(bar.getValue());
            } else {
                plan.skippedGaps++;
            }
        }
        if (bars.containsKey(last)) toCorrect.add(last);
        for (LocalDate day : toCorrect) {
            if (correct(have.get(day), bars.get(day))) plan.corrected.add(have.get(day));
        }
        return plan;
    }

    List<SecurityPrice> toSave() {
        List<SecurityPrice> all = new ArrayList<>(filled);
        all.addAll(corrected);
        all.addAll(added);
        return all;
    }

    static LocalDate day(Date date) {
        return new Date(date.getTime()).toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private static NavigableMap<LocalDate, SecurityPrice> byDay(List<SecurityPrice> rows) {
        NavigableMap<LocalDate, SecurityPrice> out = new TreeMap<>();
        rows.forEach(row -> out.put(day(row.getTimestamp()), row));
        return out;
    }

    private static boolean sameBasis(SecurityPrice stored, SecurityPrice feed) {
        if (feed == null || stored.getClose() == null || stored.getClose().signum() <= 0) return false;
        double ratio = feed.getClose().doubleValue() / stored.getClose().doubleValue();
        return ratio <= MAX_BASIS_RATIO && ratio >= 1 / MAX_BASIS_RATIO;
    }

    /** Copies the feed's values onto the stored row. Returns false if they were already the same. */
    private static boolean correct(SecurityPrice stored, SecurityPrice feed) {
        if (same(stored.getOpen(), feed.getOpen()) && same(stored.getHigh(), feed.getHigh())
                && same(stored.getLow(), feed.getLow()) && same(stored.getClose(), feed.getClose())
                && feed.getVolume().equals(stored.getVolume())) {
            return false;
        }
        stored.setOpen(feed.getOpen());
        stored.setHigh(feed.getHigh());
        stored.setLow(feed.getLow());
        stored.setClose(feed.getClose());
        stored.setVolume(feed.getVolume());
        return true;
    }

    /** Equal at the six decimals the database keeps. */
    private static boolean same(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == b;
        return a.setScale(6, RoundingMode.HALF_UP).compareTo(b.setScale(6, RoundingMode.HALF_UP)) == 0;
    }
}
