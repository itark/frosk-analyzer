package nu.itark.frosk.dataset;

import nu.itark.frosk.model.SecurityPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestJPriceSyncPlan {

    private static final LocalDate FIRST = LocalDate.of(2026, 1, 1);

    /** A bar in December 2026. */
    private static SecurityPrice bar(int day, double close, long volume) {
        Date date = Date.from(LocalDate.of(2026, 12, day).atStartOfDay(ZoneId.systemDefault()).toInstant());
        BigDecimal price = BigDecimal.valueOf(close);
        return new SecurityPrice(1L, date, price, price, price, price, volume);
    }

    private static List<Integer> days(List<SecurityPrice> rows) {
        return rows.stream().map(r -> PriceSyncPlan.day(r.getTimestamp()).getDayOfMonth()).toList();
    }

    @Test
    public void theDayRightAfterTheLastStoredDayIsAdded() {
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(bar(28, 100, 10)), List.of(bar(28, 100, 10), bar(29, 101, 10)), FIRST);
        assertEquals(List.of(29), days(plan.added));
        assertEquals(1, plan.toSave().size());
    }

    @Test
    public void anUnfinishedLastBarIsCorrectedOnTheSameRow() {
        SecurityPrice stored = bar(28, 100, 10);
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(stored), List.of(bar(28, 104, 900)), FIRST);
        assertSame(stored, plan.corrected.get(0));
        assertEquals(0, stored.getClose().compareTo(BigDecimal.valueOf(104)));
        assertEquals(900L, stored.getVolume());
        assertTrue(plan.added.isEmpty());
    }

    @Test
    public void olderUnfinishedBarsAreCorrected() {
        PriceSyncPlan plan = PriceSyncPlan.of(
                List.of(bar(4, 100, 500), bar(7, 101, 3), bar(9, 103, 500)),
                List.of(bar(4, 100, 500), bar(7, 97, 480), bar(9, 103, 500)), FIRST);
        assertEquals(List.of(7), days(plan.corrected));
        assertEquals(480L, plan.corrected.get(0).getVolume());
    }

    @Test
    public void olderBarsOnAnotherPriceBasisAreLeftAlone() {
        // 2:1 split on the 9th
        SecurityPrice before = bar(7, 101, 3);
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(before, bar(9, 51, 5)), List.of(bar(7, 50.5, 6), bar(9, 51, 5)), FIRST);
        assertTrue(plan.toSave().isEmpty());
        assertEquals(3L, before.getVolume());
    }

    @Test
    public void everyOtherDayGapsAreFilled() {
        PriceSyncPlan plan = PriceSyncPlan.of(
                List.of(bar(14, 100, 1), bar(16, 102, 1), bar(18, 104, 1)),
                List.of(bar(11, 99, 1), bar(14, 100, 1), bar(15, 101, 1), bar(16, 102, 1), bar(17, 103, 1), bar(18, 104, 1)),
                FIRST);
        assertEquals(List.of(15, 17), days(plan.filled));
        assertTrue(plan.added.isEmpty());
        assertTrue(plan.corrected.isEmpty());
    }

    @Test
    public void gapsAreNotFilledAcrossASplit() {
        // 2:1 split on the 18th: the feed is adjusted back in time, the stored rows are not.
        PriceSyncPlan plan = PriceSyncPlan.of(
                List.of(bar(14, 100, 1), bar(16, 102, 1), bar(18, 52, 1), bar(22, 53, 1)),
                List.of(bar(14, 50, 1), bar(15, 50.5, 1), bar(16, 51, 1), bar(17, 51.5, 1), bar(18, 52, 1), bar(21, 52.5, 1), bar(22, 53, 1)),
                FIRST);
        assertEquals(List.of(21), days(plan.filled));
        assertEquals(2, plan.skippedGaps);
    }

    @Test
    public void nothingIsSavedWhenAllIsUpToDate() {
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(bar(28, 100, 10)), List.of(bar(28, 100.0000001, 10)), FIRST);
        assertTrue(plan.toSave().isEmpty());
    }

    @Test
    public void aNewSecurityStartsAtTheFirstDate() {
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(), List.of(bar(14, 1, 1), bar(15, 1, 1), bar(16, 1, 1)), LocalDate.of(2026, 12, 15));
        assertEquals(List.of(15, 16), days(plan.added));
    }

    @Test
    public void twoFeedBarsOnTheSameDayGiveOneRow() {
        PriceSyncPlan plan = PriceSyncPlan.of(List.of(bar(28, 100, 1)), List.of(bar(29, 101, 1), bar(29, 102, 2)), FIRST);
        assertEquals(1, plan.added.size());
        assertEquals(2L, plan.added.get(0).getVolume());
    }
}
