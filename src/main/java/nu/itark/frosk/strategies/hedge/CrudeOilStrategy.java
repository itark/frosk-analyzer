package nu.itark.frosk.strategies.hedge;

import org.ta4j.core.indicators.helpers.ClosePriceIndicator;
import org.ta4j.core.indicators.ROCIndicator;
import lombok.RequiredArgsConstructor;
import nu.itark.frosk.model.StrategyIndicatorValue;
import nu.itark.frosk.service.BarSeriesService;
import nu.itark.frosk.strategies.AbstractStrategy;
import nu.itark.frosk.strategies.IIndicatorValue;
import nu.itark.frosk.strategies.indicators.CrudeOilRiskOffIndicator;
import nu.itark.frosk.strategies.indicators.CrudeOilRiskOnIndicator;
import org.springframework.stereotype.Component;
import org.ta4j.core.BarSeries;
import org.ta4j.core.BaseStrategy;
import org.ta4j.core.Rule;
import org.ta4j.core.Strategy;
import org.ta4j.core.rules.BooleanIndicatorRule;

import java.util.List;

@Component
@RequiredArgsConstructor
public class CrudeOilStrategy implements IIndicatorValue {
    private final List<StrategyIndicatorValue> indicatorValues = new java.util.ArrayList<>();
    final BarSeriesService barSeriesService;
    final String securityName = "CL=F";

    /**
     * Drops >5% in last 5 days
     * @return
     */
    public Strategy buildStrategy() {
        final BarSeries barSeries = barSeriesService.getDataSet(securityName, false, false);
        indicatorValues.clear();
        // The 5-bar change behind the risk-on/risk-off indicators below, positive when the price rises.
        setIndicatorValues(new ROCIndicator(new ClosePriceIndicator(barSeries), 5), "roc5");
        CrudeOilRiskOnIndicator crudeOilRiskOnIndicator = new CrudeOilRiskOnIndicator(barSeries);
        Rule onRule = new BooleanIndicatorRule(crudeOilRiskOnIndicator);
        CrudeOilRiskOffIndicator crudeOilRiskOffIndicator = new CrudeOilRiskOffIndicator(barSeries);
        Rule offRule =  new BooleanIndicatorRule(crudeOilRiskOffIndicator);
        return new BaseStrategy(this.getClass().getSimpleName(), onRule, offRule);
    }

    @Override
    public List<StrategyIndicatorValue> getIndicatorValues() {
        return indicatorValues;
    }

}
