package nu.itark.frosk.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.analysis.PortfolioDTO;
import nu.itark.frosk.analysis.PortfolioPositionDTO;
import nu.itark.frosk.model.*;
import nu.itark.frosk.repo.*;
import nu.itark.frosk.util.FroskUtil;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds and reads Portfolio snapshots based on open FeaturedStrategy positions.
 *
 * <p>Usage:
 * <ol>
 *   <li>Call {@link #build()} after each strategy run to persist a fresh snapshot.</li>
 *   <li>Call {@link #getCurrent()} to get the latest snapshot as a DTO.</li>
 *   <li>Call {@link #getHistory()} to see all historical snapshots.</li>
 * </ol>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioService {

    private static final String DATE_FORMAT = "yyyy-MM-dd HH:mm";
    private static final String SLMS = "SwedishLongTermMomentumStrategy";
    private static final double SLMS_MAX_SECTOR_RATIO = 0.30;
    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");

    @Value("${frosk.swedish.longterm.topN:20}")
    private int slmsTopN;

    /** Minimum score a new position must have, see {@link PortfolioSelector#score}. */
    @Value("${frosk.portfolio.min.sqn:0.0}")
    private double portfolioMinSqn;

    /** Closed trades in a stock needed to judge a position on them. */
    @Value("${frosk.portfolio.min.trades:2}")
    private int portfolioMinTrades;

    /** With fewer trades than that: true = judge on the strategy's trades over all stocks, false = leave out. */
    @Value("${frosk.portfolio.use.strategy.record:false}")
    private boolean useStrategyRecord;

    /** Maximum number of non-SLMS positions combined, ranked by score. */
    @Value("${frosk.portfolio.other.topN:12}")
    private int otherTopN;

    /**
     * When true, bypasses the same-day idempotency check and always rebuilds.
     * Default false. Set to true in application-test.properties so tests are never skipped.
     */
    @Value("${frosk.portfolio.force.rebuild:false}")
    private boolean forceRebuild;

    /** Resolves the per-trade fee by strategy — equity intraday vs Coinbase taker. */
    @Autowired
    private TransactionFeeService transactionFeeService;

    private static final String TYPE_DAILY = "DAILY";
    private static final String TYPE_INTRADAY = "INTRADAY";

    public static final List<String> DAILY_STRATEGIES = List.of(
            "ShortTermMomentumLongTermStrengthStrategy",
            "HighLanderStrategy",
            "SwedishLongTermMomentumStrategy",
            "DailyOversoldBounceStrategy",
            "CANSLIMStrategy"
            // "NewsBreakoutStrategy" — paused: negative SQN, see docs/strategies/newsbreakout watch notes
    );

    /**
     * Equity and crypto names both listed — the two processes have separate
     * databases, so each only ever finds its own strategies' positions.
     */
    private static final List<String> INTRADAY_STRATEGIES = List.of(
            "OpeningRangeBreakoutIntradayStrategy",
            "VWAPMeanReversionIntradayStrategy",
            "GapReversalIntradayStrategy",
            "CryptoVWAPReversionIntradayStrategy"
    );

    final FeaturedStrategyRepository featuredStrategyRepository;
    final StrategyTradeRepository strategyTradeRepository;
    final SecurityRepository securityRepository;
    final SecurityPriceRepository securityPriceRepository;
    final PortfolioRepository portfolioRepository;
    final PortfolioPositionRepository portfolioPositionRepository;
    final HedgeIndexService hedgeIndexService;
    final IntradayBarRepository intradayBarRepository;
    final IntradaySignalRepository intradaySignalRepository;

    /**
     * Builds a new Portfolio snapshot from all currently open FeaturedStrategy positions.
     * Each call creates a new persisted snapshot (history is preserved).
     */
    @Transactional
    public Portfolio build() {
        if (!forceRebuild && builtToday(TYPE_DAILY)) {
            log.info("[PortfolioService] Skipping build — daily portfolio already built today ({}). " +
                    "Set frosk.portfolio.force.rebuild=true to override.", LocalDate.now());
            return portfolioRepository.findTopByPortfolioTypeOrderBySnapshotDateDesc(TYPE_DAILY).orElse(null);
        }
        log.info("Building daily portfolio snapshot...");

        Map<Long, FeaturedStrategy> open = featuredStrategyRepository.findByOpen(true).stream()
                .filter(fs -> DAILY_STRATEGIES.contains(fs.getName()))
                .collect(Collectors.toMap(FeaturedStrategy::getId, fs -> fs));
        Map<Long, PortfolioSelector.Candidate> candidates = candidates(open.values());

        // Tiered HedgeIndex sizing, applied to BOTH sleeves (2026-10-05 review,
        // proposal #4): 0-3 full, 4-7 half, 8+ zero.
        int hedgeScore = hedgeIndexService.getScoreForDay(ZonedDateTime.now());
        int effectiveOtherTopN = tierTopN(otherTopN, hedgeScore);
        int effectiveTopN = tierTopN(slmsTopN, hedgeScore);

        List<PortfolioSelector.Candidate> admitted = PortfolioSelector.admitted(candidates.values(), portfolioMinSqn);
        List<PortfolioSelector.Candidate> unique = PortfolioSelector.onePerSecurity(admitted);
        Map<Boolean, List<PortfolioSelector.Candidate>> sleeves = unique.stream()
                .collect(Collectors.partitioningBy(c -> SLMS.equals(c.strategy())));
        List<PortfolioSelector.Candidate> selected = Stream.concat(
                PortfolioSelector.top(sleeves.get(false), effectiveOtherTopN).stream(),
                PortfolioSelector.topWithSectorCap(sleeves.get(true), effectiveTopN, SLMS_MAX_SECTOR_RATIO).stream())
                .toList();
        log.info("Portfolio: {} positions from {} open ({} admitted at score>={}, {} stocks; caps: SLMS {}, other {}; " +
                        "held since last snapshot: {}; hedgeScore={})",
                selected.size(), open.size(), admitted.size(), portfolioMinSqn, unique.size(), effectiveTopN,
                effectiveOtherTopN, selected.stream().filter(PortfolioSelector.Candidate::held).count(), hedgeScore);

        Portfolio portfolio = new Portfolio();
        portfolio.setSnapshotDate(new Date());
        portfolio.setPortfolioType(TYPE_DAILY);

        List<PortfolioPosition> positions = new ArrayList<>();
        List<BigDecimal> pnlValues = new ArrayList<>();

        for (PortfolioSelector.Candidate c : selected) {
            PortfolioPosition pos = buildPosition(open.get(c.id()), portfolio);
            if (pos != null) {
                pos.setSqn(c.score() == PortfolioSelector.UNKNOWN ? BigDecimal.ZERO
                        : BigDecimal.valueOf(c.score()).setScale(4, RoundingMode.HALF_UP));
                positions.add(pos);
                if (pos.getUnrealizedPnlPercent() != null) {
                    pnlValues.add(pos.getUnrealizedPnlPercent());
                }
            }
        }

        portfolio.setOpenPositionCount(positions.size());
        portfolio.setTotalPnlPercent(averagePnl(pnlValues));
        portfolio.getPositions().addAll(positions);

        Portfolio saved = portfolioRepository.save(portfolio);
        log.info("Daily portfolio snapshot saved: id={}, openPositions={}, avgPnl={}",
                saved.getId(), saved.getOpenPositionCount(), saved.getTotalPnlPercent());
        return saved;
    }

    /**
     * Builds an intraday portfolio snapshot from open intraday-strategy positions
     * plus today's realized round trips.
     * Rebuilds every Tier-0 cycle (no same-day idempotency — intraday positions change frequently).
     *
     * <p>Unlike the daily portfolio (average unrealized PnL of open positions),
     * the intraday {@code totalPnlPercent} is additive day-PnL: the sum of all
     * round trips closed today (net of 2× fee) plus the unrealized PnL of any
     * positions still open. Intraday round trips complete within hours, so an
     * open-positions-only snapshot read 0.0000 essentially always.
     */
    @Transactional
    public Portfolio buildIntraday() {
        log.info("Building intraday portfolio snapshot...");

        List<FeaturedStrategy> intradayOpen = featuredStrategyRepository.findByOpen(true).stream()
                .filter(fs -> INTRADAY_STRATEGIES.contains(fs.getName()))
                .collect(Collectors.toList());

        Portfolio portfolio = new Portfolio();
        portfolio.setSnapshotDate(new Date());
        portfolio.setPortfolioType(TYPE_INTRADAY);

        List<PortfolioPosition> positions = new ArrayList<>();
        BigDecimal unrealizedSum = BigDecimal.ZERO;

        for (FeaturedStrategy fs : intradayOpen) {
            PortfolioPosition pos = buildIntradayPosition(fs, portfolio);
            if (pos != null) {
                positions.add(pos);
                if (pos.getUnrealizedPnlPercent() != null) {
                    unrealizedSum = unrealizedSum.add(pos.getUnrealizedPnlPercent());
                }
            }
        }

        RealizedIntradayPnl realized = computeTodaysRealizedIntradayPnl();

        portfolio.setOpenPositionCount(positions.size());
        portfolio.setRealizedPnlPercent(realized.pnlPercent().setScale(4, RoundingMode.DOWN));
        portfolio.setClosedTradeCount(realized.roundTrips());
        portfolio.setTotalPnlPercent(realized.pnlPercent().add(unrealizedSum).setScale(4, RoundingMode.DOWN));
        portfolio.getPositions().addAll(positions);

        Portfolio saved = portfolioRepository.save(portfolio);
        log.info("Intraday portfolio snapshot saved: id={}, openPositions={}, realized={} ({} round trips), totalPnl={}",
                saved.getId(), saved.getOpenPositionCount(), saved.getRealizedPnlPercent(),
                saved.getClosedTradeCount(), saved.getTotalPnlPercent());
        return saved;
    }

    record RealizedIntradayPnl(BigDecimal pnlPercent, int roundTrips) {}

    /**
     * Pairs today's BUY→SELL signals per (ticker, strategy) and sums the
     * round-trip PnL, deducting the entry and exit fee.
     */
    private RealizedIntradayPnl computeTodaysRealizedIntradayPnl() {
        long startOfDayEpoch = LocalDate.now().atStartOfDay(ZoneId.of("Europe/Stockholm")).toEpochSecond();

        BigDecimal sum = BigDecimal.ZERO;
        int roundTrips = 0;
        for (String ticker : intradaySignalRepository.findDistinctTickers()) {
            for (String strategyName : INTRADAY_STRATEGIES) {
                // INTRADAY_STRATEGIES mixes equity and crypto strategies, which pay
                // very different fees — resolve per strategy, never one flat rate.
                BigDecimal roundTripFeePct =
                        BigDecimal.valueOf(transactionFeeService.resolveRoundTripPercent(strategyName));
                List<IntradaySignal> signals = intradaySignalRepository
                        .findByTickerAndStrategyNameAndSignalTimestampGreaterThanEqualOrderBySignalTimestampAsc(
                                ticker, strategyName, startOfDayEpoch);
                IntradaySignal pendingBuy = null;
                for (IntradaySignal s : signals) {
                    if ("BUY".equals(s.getSignalType())) {
                        pendingBuy = s;
                    } else if ("SELL".equals(s.getSignalType()) && pendingBuy != null
                            && pendingBuy.getClosePrice() != null && s.getClosePrice() != null
                            && pendingBuy.getClosePrice().compareTo(BigDecimal.ZERO) != 0) {
                        BigDecimal gross = s.getClosePrice().subtract(pendingBuy.getClosePrice())
                                .divide(pendingBuy.getClosePrice(), 6, RoundingMode.HALF_UP)
                                .multiply(BigDecimal.valueOf(100));
                        sum = sum.add(gross.subtract(roundTripFeePct));
                        roundTrips++;
                        pendingBuy = null;
                    }
                }
            }
        }
        return new RealizedIntradayPnl(sum, roundTrips);
    }

    /**
     * Returns the most recently built daily portfolio snapshot as a DTO.
     */
    @Transactional(readOnly = true)
    public PortfolioDTO getCurrent() {
        return getLatestByType(TYPE_DAILY);
    }

    /**
     * Returns the most recently built intraday portfolio snapshot as a DTO.
     */
    @Transactional(readOnly = true)
    public PortfolioDTO getCurrentIntraday() {
        return getLatestByType(TYPE_INTRADAY);
    }

    private PortfolioDTO getLatestByType(String type) {
        Optional<Portfolio> latest = portfolioRepository.findTopByPortfolioTypeOrderBySnapshotDateDesc(type);
        if (latest.isEmpty()) {
            log.warn("No {} portfolio snapshot found.", type);
            int hedgeScore = hedgeIndexService.getScore(ZonedDateTime.now(STOCKHOLM));
            return PortfolioDTO.builder()
                    .snapshotDate("none")
                    .openPositionCount(0)
                    .totalPnlPercent(BigDecimal.ZERO)
                    .realizedPnlPercent(BigDecimal.ZERO)
                    .closedTradeCount(0)
                    .hedgeIndexScore(hedgeScore)
                    .hedgeIndexRegime(HedgeIndexService.regimeLabel(hedgeScore))
                    .positions(Collections.emptyList())
                    .build();
        }
        return toDTO(latest.get());
    }

    /**
     * Default cap for the history endpoints. The intraday portfolio writes a snapshot
     * every 15 minutes, so an uncapped list is thousands of rows — enough to hang the
     * dashboard chart and snapshot picker. ~2000 covers roughly the last 3 weeks of
     * intraday snapshots, or 2000 days of the daily portfolio (i.e. all of it).
     */
    private static final int DEFAULT_HISTORY_LIMIT = 2000;

    /**
     * Returns historical daily portfolio snapshots ordered newest first (capped to
     * {@link #DEFAULT_HISTORY_LIMIT}). Positions are NOT loaded (header data only).
     */
    @Transactional(readOnly = true)
    public List<PortfolioDTO> getHistory() {
        return getHistoryByType(TYPE_DAILY, DEFAULT_HISTORY_LIMIT);
    }

    /** As {@link #getHistory()} with an explicit row cap ({@code <= 0} means uncapped). */
    @Transactional(readOnly = true)
    public List<PortfolioDTO> getHistory(int limit) {
        return getHistoryByType(TYPE_DAILY, limit);
    }

    /**
     * Returns historical intraday portfolio snapshots ordered newest first (capped to
     * {@link #DEFAULT_HISTORY_LIMIT}).
     */
    @Transactional(readOnly = true)
    public List<PortfolioDTO> getHistoryIntraday() {
        return getHistoryByType(TYPE_INTRADAY, DEFAULT_HISTORY_LIMIT);
    }

    /** As {@link #getHistoryIntraday()} with an explicit row cap ({@code <= 0} means uncapped). */
    @Transactional(readOnly = true)
    public List<PortfolioDTO> getHistoryIntraday(int limit) {
        return getHistoryByType(TYPE_INTRADAY, limit);
    }

    private List<PortfolioDTO> getHistoryByType(String type, int limit) {
        List<Portfolio> rows = limit > 0
                ? portfolioRepository.findByPortfolioTypeOrderBySnapshotDateDesc(
                        type, org.springframework.data.domain.PageRequest.of(0, limit))
                : portfolioRepository.findByPortfolioTypeOrderBySnapshotDateDesc(type);
        return rows.stream()
                .map(p -> {
                    int hedgeScore = hedgeIndexService.getScore(p.getSnapshotDate().toInstant().atZone(STOCKHOLM));
                    return PortfolioDTO.builder()
                            .id(p.getId())
                            .snapshotDate(DateFormatUtils.format(p.getSnapshotDate(), DATE_FORMAT))
                            .openPositionCount(p.getOpenPositionCount())
                            .totalPnlPercent(p.getTotalPnlPercent())
                            .realizedPnlPercent(p.getRealizedPnlPercent())
                            .closedTradeCount(p.getClosedTradeCount())
                            .hedgeIndexScore(hedgeScore)
                            .hedgeIndexRegime(HedgeIndexService.regimeLabel(hedgeScore))
                            .positions(Collections.emptyList())
                            .build();
                })
                .collect(Collectors.toList());
    }

    /**
     * Returns the full positions for a specific historical snapshot by id.
     */
    @Transactional(readOnly = true)
    public PortfolioDTO getById(Long portfolioId) {
        return portfolioRepository.findById(portfolioId)
                .map(this::toDTO)
                .orElseThrow(() -> new RuntimeException("Portfolio not found: " + portfolioId));
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private boolean builtToday(String portfolioType) {
        LocalDate today = LocalDate.now();
        Date startOfDay = Date.from(today.atStartOfDay(ZoneId.systemDefault()).toInstant());
        Date endOfDay   = Date.from(today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
        return portfolioRepository.existsByPortfolioTypeAndSnapshotDateBetween(portfolioType, startOfDay, endOfDay);
    }

    /**
     * Tiered HedgeIndex sizing, shared by the SLMS and "other" (CANSLIM +
     * ShortTermMomentum) sleeves:
     * Score 0-3 (Strong Risk-On) → full baseTopN
     * Score 4-7 (Cautious)       → baseTopN / 2
     * Score 8+  (Defensive)      → 0 (no positions in that sleeve)
     */
    private int tierTopN(int baseTopN, int score) {
        if (score <= 3) {
            return baseTopN;
        } else if (score <= 7) {
            return Math.max(1, baseTopN / 2);
        } else {
            return 0;
        }
    }

    /** Open positions with their score, sector and whether the last daily snapshot already held them. */
    private Map<Long, PortfolioSelector.Candidate> candidates(Collection<FeaturedStrategy> open) {
        Map<Long, List<Double>> byPosition = new HashMap<>();
        Map<String, List<Double>> byStrategy = new HashMap<>();
        for (ClosedReturn t : strategyTradeRepository.findClosedReturns(DAILY_STRATEGIES)) {
            double net = t.getPnl().doubleValue() - transactionFeeService.resolveFeeFraction(t.getStrategyName()) * 200;
            byPosition.computeIfAbsent(t.getFeaturedStrategyId(), k -> new ArrayList<>()).add(net);
            byStrategy.computeIfAbsent(t.getStrategyName(), k -> new ArrayList<>()).add(net);
        }
        Map<Long, LocalDate> heldEntries = heldEntries();

        Map<Long, PortfolioSelector.Candidate> out = new LinkedHashMap<>();
        for (FeaturedStrategy fs : open) {
            LocalDate heldEntry = heldEntries.get(fs.getId());
            out.put(fs.getId(), new PortfolioSelector.Candidate(fs.getId(), fs.getName(), fs.getSecurityName(),
                    sector(fs.getSecurityName()),
                    PortfolioSelector.score(byPosition.getOrDefault(fs.getId(), List.of()),
                            useStrategyRecord ? byStrategy.getOrDefault(fs.getName(), List.of()) : null,
                            portfolioMinTrades),
                    heldEntry != null && heldEntry.equals(openEntry(fs))));
        }
        return out;
    }

    /** Entry day per FeaturedStrategy id in the latest daily snapshot. */
    private Map<Long, LocalDate> heldEntries() {
        Map<Long, LocalDate> out = new HashMap<>();
        portfolioRepository.findTopByPortfolioTypeOrderBySnapshotDateDesc(TYPE_DAILY).ifPresent(last ->
                portfolioPositionRepository.findByPortfolioId(last.getId()).stream()
                        .filter(p -> p.getFeaturedStrategyId() != null && p.getEntryDate() != null)
                        .forEach(p -> out.put(p.getFeaturedStrategyId(), day(p.getEntryDate()))));
        return out;
    }

    /** Entry day of the open position: the latest trade. A new entry in the same stock is a new position. */
    private LocalDate openEntry(FeaturedStrategy fs) {
        return strategyTradeRepository.findByFeaturedStrategyId(fs.getId()).stream()
                .max(Comparator.comparing(StrategyTrade::getDate))
                .map(t -> day(t.getDate()))
                .orElse(null);
    }

    private static LocalDate day(Date date) {
        return new Date(date.getTime()).toInstant().atZone(STOCKHOLM).toLocalDate();
    }

    private String sector(String securityName) {
        nu.itark.frosk.model.Security sec = securityRepository.findByName(securityName);
        return sec != null && sec.getSector() != null && !sec.getSector().isBlank() ? sec.getSector() : "Unknown";
    }

    private PortfolioPosition buildPosition(FeaturedStrategy fs, Portfolio portfolio) {
        List<StrategyTrade> trades = strategyTradeRepository.findByFeaturedStrategyId(fs.getId());
        if (trades.isEmpty()) {
            log.warn("No trades found for FeaturedStrategy id={}, security={}", fs.getId(), fs.getSecurityName());
            return null;
        }

        // The open BUY trade is the most recent one (last entry, not yet closed)
        StrategyTrade entryTrade = trades.stream()
                .max(Comparator.comparing(StrategyTrade::getDate))
                .orElse(null);
        if (entryTrade == null || !"BUY".equals(entryTrade.getType())) {
            log.warn("Latest trade for {} is not a BUY — skipping", fs.getSecurityName());
            return null;
        }

        BigDecimal latestClose = getLatestClose(fs.getSecurityName());
        BigDecimal entryPrice = entryTrade.getPrice();
        BigDecimal pnl = null;
        if (latestClose != null && entryPrice != null && entryPrice.compareTo(BigDecimal.ZERO) != 0) {
            pnl = FroskUtil.getPercentage(entryPrice, latestClose);
        }

        PortfolioPosition pos = new PortfolioPosition();
        pos.setPortfolio(portfolio);
        pos.setFeaturedStrategyId(fs.getId());
        pos.setSecurityName(fs.getSecurityName());
        pos.setSecurityDesc(fs.getSecurityDesc());
        pos.setStrategyName(fs.getName());
        pos.setEntryDate(entryTrade.getDate());
        pos.setEntryPrice(entryPrice);
        pos.setLatestPrice(latestClose);
        pos.setUnrealizedPnlPercent(pnl != null ? pnl.setScale(4, RoundingMode.DOWN) : null);
        pos.setOpen(fs.isOpen());
        pos.setSqn(fs.getSqn());
        pos.setExpectency(fs.getExpectency());
        pos.setProfitableTradesRatio(fs.getProfitableTradesRatio());
        return pos;
    }

    private PortfolioPosition buildIntradayPosition(FeaturedStrategy fs, Portfolio portfolio) {
        List<StrategyTrade> trades = strategyTradeRepository.findByFeaturedStrategyId(fs.getId());
        if (trades.isEmpty()) {
            log.warn("No trades found for intraday FeaturedStrategy id={}, security={}", fs.getId(), fs.getSecurityName());
            return null;
        }

        StrategyTrade entryTrade = trades.stream()
                .max(Comparator.comparing(StrategyTrade::getDate))
                .orElse(null);
        if (entryTrade == null || !"BUY".equals(entryTrade.getType())) {
            return null;
        }

        BigDecimal latestClose = getLatestIntradayClose(fs.getSecurityName());
        BigDecimal entryPrice = entryTrade.getPrice();
        BigDecimal pnl = null;
        if (latestClose != null && entryPrice != null && entryPrice.compareTo(BigDecimal.ZERO) != 0) {
            pnl = FroskUtil.getPercentage(entryPrice, latestClose);
        }

        PortfolioPosition pos = new PortfolioPosition();
        pos.setPortfolio(portfolio);
        pos.setFeaturedStrategyId(fs.getId());
        pos.setSecurityName(fs.getSecurityName());
        pos.setSecurityDesc(fs.getSecurityDesc());
        pos.setStrategyName(fs.getName());
        pos.setEntryDate(entryTrade.getDate());
        pos.setEntryPrice(entryPrice);
        pos.setLatestPrice(latestClose);
        pos.setUnrealizedPnlPercent(pnl != null ? pnl.setScale(4, RoundingMode.DOWN) : null);
        pos.setOpen(fs.isOpen());
        pos.setSqn(fs.getSqn());
        pos.setExpectency(fs.getExpectency());
        pos.setProfitableTradesRatio(fs.getProfitableTradesRatio());
        return pos;
    }

    private BigDecimal getLatestIntradayClose(String securityName) {
        try {
            Security security = securityRepository.findByName(securityName);
            if (security == null) return null;
            IntradayBar bar = intradayBarRepository.findTopBySecurityIdOrderByBarTimestampDesc(security.getId());
            return bar != null ? bar.getClose() : null;
        } catch (Exception e) {
            log.error("Could not get latest intraday close for {}: {}", securityName, e.getMessage());
            return null;
        }
    }

    private BigDecimal getLatestClose(String securityName) {
        try {
            Security security = securityRepository.findByName(securityName);
            if (security == null) return null;
            SecurityPrice sp = securityPriceRepository.findTopBySecurityIdOrderByTimestampDesc(security.getId());
            return sp != null ? sp.getClose() : null;
        } catch (Exception e) {
            log.error("Could not get latest close for {}: {}", securityName, e.getMessage());
            return null;
        }
    }

    private BigDecimal averagePnl(List<BigDecimal> values) {
        if (values.isEmpty()) return BigDecimal.ZERO;
        BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(values.size()), 4, RoundingMode.DOWN);
    }

    private PortfolioDTO toDTO(Portfolio p) {
        ZonedDateTime snapshotZdt = p.getSnapshotDate().toInstant().atZone(STOCKHOLM);
        LocalDate snapshotLocalDate = snapshotZdt.toLocalDate();
        int hedgeScore = hedgeIndexService.getScore(snapshotZdt);

        List<PortfolioPositionDTO> positionDTOs = p.getPositions().stream()
                .map(pos -> PortfolioPositionDTO.builder()
                        .securityName(pos.getSecurityName())
                        .securityDesc(pos.getSecurityDesc())
                        .strategyName(pos.getStrategyName() != null
                                ? pos.getStrategyName().replace("Strategy", "") : null)
                        .entryDate(pos.getEntryDate() != null
                                ? DateFormatUtils.format(pos.getEntryDate(), "yyyy-MM-dd") : null)
                        .entryPrice(pos.getEntryPrice())
                        .latestPrice(pos.getLatestPrice())
                        .unrealizedPnlPercent(pos.getUnrealizedPnlPercent())
                        .open(pos.isOpen())
                        .newPosition(pos.getEntryDate() != null
                                && pos.getEntryDate().toInstant().atZone(STOCKHOLM).toLocalDate().equals(snapshotLocalDate))
                        .sqn(pos.getSqn())
                        .expectency(pos.getExpectency())
                        .profitableTradesRatio(pos.getProfitableTradesRatio())
                        .build())
                .collect(Collectors.toList());

        return PortfolioDTO.builder()
                .id(p.getId())
                .snapshotDate(DateFormatUtils.format(p.getSnapshotDate(), DATE_FORMAT))
                .openPositionCount(p.getOpenPositionCount())
                .totalPnlPercent(p.getTotalPnlPercent())
                .realizedPnlPercent(p.getRealizedPnlPercent())
                .closedTradeCount(p.getClosedTradeCount())
                .hedgeIndexScore(hedgeScore)
                .hedgeIndexRegime(HedgeIndexService.regimeLabel(hedgeScore))
                .positions(positionDTOs)
                .build();
    }
}
