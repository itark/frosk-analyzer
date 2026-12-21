package nu.itark.frosk.strategies;

import nu.itark.frosk.model.StrategyIndicatorValue;
import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.service.TradingAccountService;
import nu.itark.frosk.strategies.hedge.GoldenCrossRelativeStrengthStrategy;
import nu.itark.frosk.strategies.hedge.HedgeIndexStrategy;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseBarSeriesBuilder;
import org.ta4j.core.num.DoubleNum;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The indicator names are a contract with frosk-dashboard (Container.js filters on
 * them), and the values must fit strat_indicator_value.value_, NUMERIC(12,6).
 */
public class TestJCANSLIMIndicatorValues {

    private static final int BARS = 300;

    @Test
    public void emitsTheSeriesTheDashboardDraws() {
        CANSLIMStrategy strategy = strategy();
        BarSeries series = risingSeries();

        strategy.buildStrategy(series);
        // A second build must replace the values, not append to them.
        strategy.buildStrategy(series);

        Map<String, List<StrategyIndicatorValue>> byName = strategy.getIndicatorValues().stream()
                .collect(Collectors.groupingBy(StrategyIndicatorValue::getIndicator));

        assertEquals(Set.of("sma50", "sma200", "high52wLimit", "relVolume", "hedgeScore"), byName.keySet());
        byName.forEach((name, values) -> assertEquals(BARS, values.size(), name));

        // Closes are 1..300 and every bar has the same volume except the last, 3x.
        assertEquals(275.5, last(byName, "sma50"), 1e-6);
        assertEquals(200.5, last(byName, "sma200"), 1e-6);
        assertEquals(0.95 * BARS, last(byName, "high52wLimit"), 1e-6);
        assertEquals(3.0 / (22.0 / 20.0), last(byName, "relVolume"), 1e-6);
        assertEquals(4.0, last(byName, "hedgeScore"), 1e-6);

        assertTrue(strategy.getIndicatorValues().stream()
                .allMatch(iv -> Math.abs(iv.getValue().doubleValue()) < 1_000_000), "value overflows NUMERIC(12,6)");
    }

    private static double last(Map<String, List<StrategyIndicatorValue>> byName, String name) {
        List<StrategyIndicatorValue> values = byName.get(name);
        return values.get(values.size() - 1).getValue().doubleValue();
    }

    private static CANSLIMStrategy strategy() {
        HedgeIndexService hedgeIndexService = Mockito.mock(HedgeIndexService.class);
        when(hedgeIndexService.getScoreForDay(any())).thenReturn(4);
        TradingAccountService accounts = Mockito.mock(TradingAccountService.class, Mockito.RETURNS_DEEP_STUBS);
        when(accounts.getActiveTradingAccount().getAccountType().getInherentExitRule()).thenReturn(true);

        CANSLIMStrategy strategy = new CANSLIMStrategy(new HedgeIndexStrategy(hedgeIndexService),
                new GoldenCrossRelativeStrengthStrategy(), null, hedgeIndexService);
        ReflectionTestUtils.setField(strategy, "tradingAccountService", accounts);
        ReflectionTestUtils.setField(strategy, "stopLossPercent", 15.0);
        ReflectionTestUtils.setField(strategy, "volumeMultiplier", 1.5);
        ReflectionTestUtils.setField(strategy, "fiftyTwoWeekThreshold", 0.95);
        return strategy;
    }

    private static BarSeries risingSeries() {
        BarSeries series = new BaseBarSeriesBuilder().withName("1").withNumTypeOf(DoubleNum.class).build();
        ZonedDateTime start = ZonedDateTime.parse("2026-01-01T00:00:00+01:00[Europe/Stockholm]");
        for (int i = 1; i <= BARS; i++) {
            // 5M shares: raw volume would overflow the column, the ratio must not.
            series.addBar(start.plusDays(i), i, i, i, i, i == BARS ? 15_000_000 : 5_000_000);
        }
        return series;
    }
}
