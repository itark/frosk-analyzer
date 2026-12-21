package nu.itark.frosk.strategies;

import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.service.TradingAccountService;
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
 * The stop level is the low of the three days before. With the day's own low included, no close
 * can be below it and the stop never fires.
 */
public class TestJDailyOversoldBounceStrategy {

    private final BarSeries series = new BaseBarSeriesBuilder().withName("1").withNumTypeOf(DoubleNum.class).build();

    @Test
    void stopsOutWhenTheCloseIsBelowTheLowOfTheThreeDaysBefore() {
        TradingAccountService accounts = Mockito.mock(TradingAccountService.class, Mockito.RETURNS_DEEP_STUBS);
        when(accounts.getActiveTradingAccount().getAccountType().getInherentExitRule()).thenReturn(true);
        DailyOversoldBounceStrategy strategy = new DailyOversoldBounceStrategy();
        ReflectionTestUtils.setField(strategy, "tradingAccountService", accounts);
        // Score 0 on every day: the HedgeIndex exit never fires.
        ReflectionTestUtils.setField(strategy, "hedgeIndexService", Mockito.mock(HedgeIndexService.class));

        // A pullback: below SMA(20) and with a low RSI, so neither profit exit fires.
        for (int i = 0; i < 40; i++) {
            addDay(100);
        }
        addDay(95);
        addDay(92);
        int entry = addDay(90);     // low 89
        int holding = addDay(89.5); // above the lowest low of the three days before
        int stopped = addDay(88);   // below the 88.5 low of the holding day

        Strategy built = strategy.buildStrategy(series);
        TradingRecord record = new BaseTradingRecord();
        record.enter(entry, series.numOf(90), series.numOf(1));
        assertFalse(built.shouldExit(holding, record));
        assertTrue(built.shouldExit(stopped, record));
    }

    /** One day with its high and low 1 above and below the close. */
    private int addDay(double close) {
        ZonedDateTime start = ZonedDateTime.parse("2026-01-01T00:00:00+01:00[Europe/Stockholm]");
        series.addBar(start.plusDays(series.getBarCount()), close, close + 1, close - 1, close, 1000);
        return series.getEndIndex();
    }
}
