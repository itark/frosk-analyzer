package nu.itark.frosk.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestJPriceGuard {

    private static List<Double> trusted(Double... closes) {
        return PriceGuard.sinceLastBreak(List.of(closes), c -> c, PriceGuard.DEFAULT_MAX_RATIO);
    }

    @Test
    public void ordinaryMovesAreKept() {
        assertEquals(List.of(10.0, 25.0, 9.0, 3.0), trusted(10.0, 25.0, 9.0, 3.0));
    }

    @Test
    public void unadjustedSplitKeepsOnlyTheNewBasis() {
        assertEquals(List.of(7.14, 7.0), trusted(0.07, 0.0698, 7.14, 7.0));
        assertEquals(List.of(10.0, 11.0), trusted(100.0, 101.0, 10.0, 11.0));
    }

    @Test
    public void alternatingFeedKeepsTheRowsAfterTheLastBreak() {
        assertEquals(List.of(16.7, 17.0), trusted(0.003, 20.0, 0.003, 20.0, 0.002, 16.7, 17.0));
    }

    @Test
    public void shortListsAreReturnedAsTheyAre() {
        assertEquals(List.of(), trusted());
        assertEquals(List.of(5.0), trusted(5.0));
    }

    @Test
    public void breakIsSymmetricAndIgnoresMissingPrices() {
        assertTrue(PriceGuard.isBreak(1, 4.1, 4));
        assertTrue(PriceGuard.isBreak(4.1, 1, 4));
        assertFalse(PriceGuard.isBreak(1, 4, 4));
        assertFalse(PriceGuard.isBreak(4, 1, 4));
        assertFalse(PriceGuard.isBreak(0, 5, 4));
    }
}
