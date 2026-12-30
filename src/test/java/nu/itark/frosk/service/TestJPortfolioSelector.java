package nu.itark.frosk.service;

import nu.itark.frosk.service.PortfolioSelector.Candidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestJPortfolioSelector {

    private static final List<Double> WINNING = List.of(3.0, -1.0, 2.0, -1.0, 3.0);
    private static final List<Double> LOSING = List.of(-3.0, 1.0, -2.0, 1.0, -3.0);

    private static Candidate c(String strategy, String security, String sector, double score, boolean held) {
        return new Candidate((strategy + security).hashCode(), strategy, security, sector, score, held);
    }

    private static List<String> names(List<Candidate> positions) {
        return positions.stream().map(p -> p.strategy() + ":" + p.security()).toList();
    }

    @Test
    public void scoreIsSqnOnPercentReturns() {
        // mean 1.2, population standard deviation 1.8330, 5 trades
        assertTrue(Math.abs(PortfolioSelector.score(WINNING, LOSING, 5) - 1.4639) < 0.001);
    }

    @Test
    public void fewTradesFallBackToTheStrategysOwnRecord() {
        assertTrue(PortfolioSelector.score(List.of(), LOSING, 5) < 0);
        // Two nearly equal wins used to give a two-digit SQN
        assertTrue(PortfolioSelector.score(List.of(5.0, 5.1), LOSING, 5) < 0);
        assertTrue(PortfolioSelector.score(List.of(-5.0), WINNING, 5) > 0);
        // Same size whether the strategy has 5 or 10 trades
        List<Double> twice = new java.util.ArrayList<>(WINNING);
        twice.addAll(WINNING);
        assertTrue(Math.abs(PortfolioSelector.score(List.of(), twice, 5) - PortfolioSelector.score(WINNING, LOSING, 5)) < 1e-9);
    }

    @Test
    public void aShortRecordIsUnknownAndOnlyStaysIfHeld() {
        double score = PortfolioSelector.score(List.of(5.0), null, 2);
        List<Candidate> open = List.of(c("A", "NEW", "x", score, false), c("A", "HELD", "x", score, true));
        assertEquals(List.of("A:HELD"), names(PortfolioSelector.admitted(open, -1000)));
    }

    @Test
    public void onlyNewPositionsAreTested() {
        List<Candidate> open = List.of(c("A", "HELD", "x", -0.5, true), c("A", "NEW", "x", -0.5, false), c("A", "ZERO", "x", 0, false));
        assertEquals(List.of("A:HELD", "A:ZERO"), names(PortfolioSelector.admitted(open, 0)));
    }

    @Test
    public void aStockIsCountedOnceAndTheHeldPositionStays() {
        List<Candidate> open = List.of(c("A", "ACAD", "x", 0.9, false), c("B", "ACAD", "x", 0.8, true),
                c("C", "ACAD", "x", 1.5, false), c("A", "EVO", "x", 0.1, false), c("B", "EVO", "x", 0.2, false));
        assertEquals(List.of("B:ACAD", "B:EVO"), names(PortfolioSelector.onePerSecurity(open)));
    }

    @Test
    public void aBetterNewPositionDoesNotPushOutAHeldOne() {
        List<Candidate> open = List.of(c("A", "HELD", "x", 0.1, true), c("A", "BEST", "x", 3, false), c("A", "GOOD", "x", 2, false));
        assertEquals(List.of("A:HELD", "A:BEST"), names(PortfolioSelector.top(open, 2)));
    }

    @Test
    public void theSectorCapFollowsThePortfolioSizeNotTheNumberOfCandidates() {
        List<Candidate> open = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) open.add(c("A", "BANK" + i, "Bank", 10 - i * 0.1, false));
        for (int i = 0; i < 20; i++) open.add(c("A", "OTHER" + i, "Sector" + i, 1, false));
        List<Candidate> picked = PortfolioSelector.topWithSectorCap(open, 10, 0.30);
        assertEquals(10, picked.size());
        assertEquals(3, (int) picked.stream().filter(p -> p.sector().equals("Bank")).count());
        assertTrue(PortfolioSelector.topWithSectorCap(open, 0, 0.30).isEmpty());
    }
}
