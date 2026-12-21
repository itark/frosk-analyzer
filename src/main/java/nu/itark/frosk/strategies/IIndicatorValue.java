package nu.itark.frosk.strategies;

import java.time.ZonedDateTime;
import org.ta4j.core.BarSeries;
import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.model.StrategyIndicatorValue;
import org.ta4j.core.indicators.*;
import org.ta4j.core.indicators.adx.ADXIndicator;
import org.ta4j.core.indicators.adx.MinusDIIndicator;
import org.ta4j.core.indicators.adx.PlusDIIndicator;
import org.ta4j.core.indicators.helpers.ClosePriceIndicator;
import org.ta4j.core.num.Num;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

public interface IIndicatorValue {
	List<StrategyIndicatorValue> getIndicatorValues();

	default void setIndicatorValues(MACDIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(StochasticOscillatorKIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(EMAIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(SMAIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(ClosePriceIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(CCIIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(RSIIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(ParabolicSarIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}
	default void setIndicatorValues(ADXIndicator indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			if (indicator.getValue(i).isNaN()) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	default void setIndicatorValues(CachedIndicator<Num> indicator, String name) {
		StrategyIndicatorValue iv = null;
		for (int i = 0; i < indicator.getBarSeries().getBarCount(); i++) {
			Date date = Date.from(indicator.getBarSeries().getBar(i).getEndTime().toInstant());
			// Not just NaN: BigDecimal.valueOf throws on an infinite value, which would abort the strategy run.
			if (!Double.isFinite(indicator.getValue(i).doubleValue())) continue;
			BigDecimal value = BigDecimal.valueOf(indicator.getValue(i).doubleValue());
			iv = new StrategyIndicatorValue(date,value, name);
			getIndicatorValues().add(iv);
		}
	}

	/** HedgeIndex score per bar (0 = full risk-on), the value the HedgeIndex entry and exit rules compare. */
	default void setHedgeScoreValues(BarSeries series, HedgeIndexService hedgeIndexService) {
		for (int i = series.getBeginIndex(); i <= series.getEndIndex(); i++) {
			ZonedDateTime endTime = series.getBar(i).getEndTime();
			getIndicatorValues().add(new StrategyIndicatorValue(Date.from(endTime.toInstant()),
					BigDecimal.valueOf(hedgeIndexService.getScoreForDay(endTime)), "hedgeScore"));
		}
	}

}
