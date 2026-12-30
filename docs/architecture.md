# System Architecture

```
HighLander (startup runner + scheduler target)
  ├─ syncTier0()  → IntradayStrategyRunner.run()
  │    ├─ IntradayDataService.syncAndBuildSeries()
  │    │    ├─ YahooFinanceDirectClient.getHistory(^OMX, 15m) — 1 API call
  │    │    ├─ upsert IntradayBar rows (idempotent)
  │    │    ├─ deleteOlderThan(now - retentionDays)
  │    │    └─ buildSeriesFromDb() → ta4j BarSeries
  │    ├─ OMX30IntradayMomentumStrategy.buildStrategy(series)
  │    ├─ BarSeriesManager.run(strategy) → TradingRecord
  │    └─ emit IntradaySignal (BUY/SELL) if last bar triggers entry/exit
  ├─ StrategyAnalysis.run(strategy, securityId)
  │    ├─ Case 1: null/null  → all strategies × all securities (batch)
  │    │    └─ HedgeIndexService.warmCache() called first
  │    ├─ Case 2: strategy + null  → one strategy × all securities
  │    └─ Case 3: strategy + securityId → one strategy × one security
  │         └─ StrategyExecutor.execute() [@Transactional(REQUIRES_NEW)]
  │              ├─ same-day idempotency check (lastRunDate == today → skip)
  │              ├─ builds BarSeries via BarSeriesService
  │              ├─ builds ta4j Strategy via StrategiesMap.getStrategyToRun()
  │              ├─ runs backtest via BarSeriesService.runConfiguredStrategy()
  │              ├─ upserts FeaturedStrategy (sets lastRunDate)
  │              └─ replaces StrategyTrade + StrategyIndicatorValue (saveAll)
  ├─ StrategyAnalysis.runHedgeIndexStrategies()  → syncs + runs 14 macro strategies → hedgeIndexService.update()
  ├─ StrategyAnalysis.runDagstrateginStrategies() → runs DailyBreakout + DailyOversoldBounce on OMX30
  └─ PortfolioService.build() → snapshots open positions with sector cap + tiered HedgeIndex sizing
```

## FeaturedStrategy — Central Result Entity

`FeaturedStrategy` is one row per **(strategy name × security name)**. Key fields:

- `open` — true if the last trade in the backtest is a BUY without a matching SELL (position currently open)
- `entryDate`, `entryPrice` — from the last open BUY trade
- `lastRunDate` — `LocalDate` of last `StrategyExecutor` run; used for same-day idempotency (nullable for pre-existing rows)
- `sqn`, `expectency`, `profitableTradesRatio`, `totalGrossReturn`, `totalProfit`
- `@OneToMany StrategyTrade` — individual BUY/SELL pairs with `pnl`, `grossProfit`, `price`, `amount`
- `@OneToMany StrategyIndicatorValue` — latest indicator snapshots for charting

`StrategyExecutor` skips execution if `lastRunDate` is today (unless `frosk.strategy.force.rerun=true`). On each run it deletes+re-inserts `StrategyTrade` and `StrategyIndicatorValue`, sets `lastRunDate`, and saves. A `FeaturedStrategy` row is created on first run and updated on subsequent runs.

## Portfolio System

`PortfolioService.build()` snapshots open `FeaturedStrategy` positions filtered to:
- `ShortTermMomentumLongTermStrengthStrategy`
- `HighLanderStrategy`
- `SwedishLongTermMomentumStrategy` — max 30% of the selected positions per sector, tiered HedgeIndex sizing (`tierTopN`: score 0-3 → topN, 4-7 → topN/2, 8+ → 0), and topN limit (default 25)

**Selection (`PortfolioSelector`, applied to ALL positions before sector cap / top-N):**
- A new position needs SQN ≥ `frosk.portfolio.min.sqn` (0) on at least `frosk.portfolio.min.trades` (2) closed trades. This SQN is measured on percent returns after fees and can differ from `FeaturedStrategy.sqn`, which is in kronor. There is no win-rate requirement.
- A position in the previous daily snapshot (same strategy, stock and entry day) is not tested again and goes before new ones. It leaves when its strategy sells, or when the HedgeIndex tier lowers the caps.
- One position per stock: the held one, otherwise the highest SQN.
- All other strategies share `frosk.portfolio.other.topN` (12) places, ranked by SQN.

Each call persists a new `Portfolio` + `PortfolioPosition` records. REST endpoints in `DataController`:
- `POST /portfolio/build`
- `GET /portfolio` — latest snapshot
- `GET /portfolio/history`
- `GET /portfolio/{id}`
- `GET /dagstrategin/watchlist` — open Dagstrategin signals ranked by SQN

## BarSeriesService

- `getDataSet(Database)` — batch-loads all prices in one query (`findBySecurityIdInOrderBySecurityIdAscTimestampAsc`), groups in memory; avoids N+1.
- `getDataSet(String, boolean, boolean)` — loads by security name; `api=true` fetches live from Coinbase.
- Trade execution model: `EngulfingStrategy` and `GoldStrategy` use `TradeOnCurrentCloseModel`; all others use `TradeOnNextOpenModel`.
