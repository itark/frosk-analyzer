package nu.itark.frosk.repo;

import java.math.BigDecimal;

/** One closed trade, see {@link StrategyTradeRepository#findClosedReturns}. */
public interface ClosedReturn {
    Long getFeaturedStrategyId();

    String getStrategyName();

    BigDecimal getPnl();
}
