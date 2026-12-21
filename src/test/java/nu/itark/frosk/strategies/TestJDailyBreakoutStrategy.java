package nu.itark.frosk.strategies;

import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.service.TradingAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeriesBuilder;
import org.ta4j.core.BaseTradingRecord;
import org.ta4j.core.Strategy;
import org.ta4j.core.TradingRecord;
import org.ta4j.core.num.DoubleNum;

import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * The breakout and stop levels come from the days before the signal. With the signal day's own
 * high and low included, no close can pass them and the strategy never buys nor stops out.
 */
public class TestJDailyBreakoutStrategy {

    private final BarSeries series = new BaseBarSeriesBuilder().withName("1").withNumTypeOf(DoubleNum.class).build();
    private final DailyBreakoutStrategy strategy = new DailyBreakoutStrategy();

    @BeforeEach
    void risingTrendThenTwentyFlatDays() {
        TradingAccountService accounts = Mockito.mock(TradingAccountService.class, Mockito.RETURNS_DEEP_STUBS);
        when(accounts.getActiveTradingAccount().getAccountType().getInherentExitRule()).thenReturn(true);
        ReflectionTestUtils.setField(strategy, "tradingAccountService", accounts);
        // Score 0 on every day: the HedgeIndex gate is open and its exit never fires.
        ReflectionTestUtils.setField(strategy, "hedgeIndexService", Mockito.mock(HedgeIndexService.class));

        for (int i = 0; i < 200; i++) {
            addDay(50 + i * 0.25, 1000);
        }
        for (int i = 0; i < 20; i++) {
            addDay(100, 1000); // high 101, low 99: breakout level 101.505
        }
    }

    @Test
    void buysWhenTheCloseIsHalfAPercentAboveTheHighOfTheTwentyDaysBefore() {
        int breakout = addDay(103, 3000);
        assertTrue(strategy.buildStrategy(series).shouldEnter(breakout));
    }

    @Test
    void doesNotBuyBelowTheBreakoutLevelOrWithoutVolume() {
        int tooLow = addDay(101.4, 3000);
        assertFalse(strategy.buildStrategy(series).shouldEnter(tooLow));

        int noVolume = addDay(110, 1000);
        assertFalse(strategy.buildStrategy(series).shouldEnter(noVolume));
    }

    @Test
    void stopsOutWhenTheCloseIsBelowTheLowOfTheFiveDaysBefore() {
        addDay(103, 3000);
        int entry = addDay(103.5, 1000);
        int holding = addDay(100, 1000);
        int stopped = addDay(98.5, 1000);

        Strategy built = strategy.buildStrategy(series);
        TradingRecord record = new BaseTradingRecord();
        record.enter(entry, series.numOf(103), series.numOf(1));
        assertFalse(built.shouldExit(holding, record));
        assertTrue(built.shouldExit(stopped, record));
    }

    /** One day with its high and low 1 above and below the close. */
    private int addDay(double close, double volume) {
        ZonedDateTime start = ZonedDateTime.parse("2026-01-01T00:00:00+01:00[Europe/Stockholm]");
        series.addBar(start.plusDays(series.getBarCount()), close, close + 1, close - 1, close, volume);
        return series.getEndIndex();
    }
}
