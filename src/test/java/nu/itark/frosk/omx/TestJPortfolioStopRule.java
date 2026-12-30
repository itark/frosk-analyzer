package nu.itark.frosk.omx;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestJPortfolioStopRule {

    private static boolean stop(double portfolio, double benchmark, double drawdown) {
        return OmxAnalysisService.shouldStop(
                new OmxMath.Performance(List.of(), portfolio, benchmark, drawdown, 0, 0, 0, 0), 10, 15);
    }

    @Test
    public void stopsTenPointsBehindTheIndexEvenWithAGain() {
        assertTrue(stop(5, 15, -3));
        assertFalse(stop(5, 14.9, -3));
    }

    @Test
    public void stopsFifteenPercentBelowThePeakEvenAheadOfTheIndex() {
        assertTrue(stop(-10, -30, -15));
        assertFalse(stop(-10, -30, -14.9));
    }
}
