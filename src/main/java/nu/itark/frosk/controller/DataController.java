package nu.itark.frosk.controller;

import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.HighLander;
import nu.itark.frosk.analysis.*;
import nu.itark.frosk.service.HedgeIndexService;
import nu.itark.frosk.service.PortfolioService;
import nu.itark.frosk.dataset.Database;
import nu.itark.frosk.model.DataSet;
import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.IntradayBar;
import nu.itark.frosk.model.IntradaySignal;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.StrategyTrade;
import nu.itark.frosk.repo.DataSetRepository;
import nu.itark.frosk.repo.IntradayBarRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.HedgeIndexRepository;
import nu.itark.frosk.repo.IntradaySignalRepository;
import nu.itark.frosk.service.BarSeriesService;
import nu.itark.frosk.service.TradingAccountService;
import nu.itark.frosk.service.TransactionFeeService;
import nu.itark.frosk.strategies.filter.StrategyFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.ta4j.core.Bar;
import org.ta4j.core.BarSeries;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@Slf4j
public class DataController {

    @Value("${frosk.database.only:YAHOO}")
    private String databaseOnly;

    /**
     * Strategies still accumulating forward data for a pre-registered test (see
     * {@code ~/itark/PREREG_*.md} and
     * {@code docs/research/VALIDATION_crypto_intraday_strategies.md}) and not yet
     * validated. Shown on
     * /intraday/pnl, /intradayTodaySignals and /intradayOpenPositions with
     * {@code preRegistrationPending=true} rather than hidden — an explicit,
     * owner-acknowledged choice to accept the peeking risk the pre-registration
     * warns against, in exchange for visibility. The frontend is responsible for
     * flagging these rows; this list is not a filter. Public so the Coinbase and
     * Kraken strategy lifecycles can refuse to promote these to real money.
     */
    public static final Set<String> PRE_REGISTRATION_PENDING_STRATEGIES = Set.of(
            "CryptoLiquiditySweepIntradayStrategy",
            "OrderFlowImbalanceStrategy",
            // The 8 under VALIDATION_crypto_intraday_strategies.md — remove only after a logged pass
            "CryptoEmaAdxTrendIntradayStrategy",
            "CryptoTimeOfDayIntradayStrategy",
            "CryptoBollingerSqueezeIntradayStrategy",
            "CryptoBtcEthStatArbIntradayStrategy",
            "CryptoVolRegimeMomentumIntradayStrategy",
            "CryptoNightReversionIntradayStrategy",
            "CryptoMomentumSpilloverIntradayStrategy",
            "CryptoEnsembleIntradayStrategy"
    );

    /** Resolves the per-trade fee by strategy — equity intraday vs Coinbase taker. */
    @Autowired
    TransactionFeeService transactionFeeService;

    @Autowired
    FeaturedStrategyRepository featuredStrategyRepository;

    @Autowired
    HedgeIndexRepository hedgeIndexRepository;

    @Autowired
    DataSetRepository datasetRepository;

    @Autowired
    BarSeriesService barSeriesService;

    @Autowired
    TradingAccountService tradingAccountService;

    @Autowired
    StrategyAnalysis strategyAnalysis;

    @Autowired
    StrategyFilter strategyFilter;

    @Autowired
    SecurityMetaDataManager securityMetaDataManager;

    @Autowired
    StrategiesMap strategiesMap;

    @Autowired
    HighLander highLander;

    @Autowired
    PortfolioService portfolioService;

    @Autowired
    IntradayBarRepository intradayBarRepository;

    @Autowired
    IntradaySignalRepository intradaySignalRepository;

    @Autowired
    SecurityRepository securityRepository;

    @Autowired
    nu.itark.frosk.repo.SecurityPriceRepository securityPriceRepository;

    @Autowired
    HedgeIndexService hedgeIndexService;

    @Autowired
    nu.itark.frosk.service.BundleScreeningService bundleScreeningService;

    @Autowired
    nu.itark.frosk.service.EquityFactorScreeningService equityFactorScreeningService;

    @Autowired
    nu.itark.frosk.service.MarketTimingService marketTimingService;

    @Autowired
    nu.itark.frosk.service.SectorRotationService sectorRotationService;

    @Autowired
    nu.itark.frosk.service.TailRiskHedgeService tailRiskHedgeService;

    @Autowired
    nu.itark.frosk.service.InsiderConvictionService insiderConvictionService;

    @Autowired
    nu.itark.frosk.repo.InsiderTradeRepository insiderTradeRepository;

    @Autowired
    nu.itark.frosk.service.IntradayStrategyRunner intradayStrategyRunner;


    /**
     * @return
     * @Example curl -XGET http://localhost:8080/frosk-analyzer/featuredStrategies
     * <p>
     * curl -XGET http://localhost:8080/frosk-analyzer/featuredStrategies
     */
    @RequestMapping(path = "/featuredStrategies", method = RequestMethod.GET)
    public List<FeaturedStrategyDTO> getFeaturedStrategies() {
        log.info("/featuredStrategies...");
        List<FeaturedStrategyDTO> featuredStrategies = strategyFilter.getFeaturedStrategies();
        log.info("/featuredStrategies, found:{}",featuredStrategies.size());
        return featuredStrategies;
    }

    @RequestMapping(path = "/topFeaturedStrategies", method = RequestMethod.GET)
    public List<FeaturedStrategyDTO> getTopFeaturedStrategies() {
        return strategyFilter.getTopFeaturedStrategies();
    }

    /**
     * @return
     * @Example curl -XGET http://localhost:8080/frosk-analyzer/featuredStrategies/MovingMomentumStrategy/COINBASE
     * <p>
     * curl -XGET http://localhost:8080/frosk-analyzer/featuredStrategies/RSI2Strategy/CB
     */
    @RequestMapping(path = "/featuredStrategies/{strategy}/{dataset}", method = RequestMethod.GET)
    public List<FeaturedStrategyDTO> getFeaturedStrategies(@PathVariable("strategy") String strategy, @PathVariable("dataset") String dataset) {
        log.info("strategy=" + strategy + ", dataset=" + dataset);
        List<FeaturedStrategyDTO> returnList = new ArrayList<>();
        DataSet datasetet = datasetRepository.findByName(dataset);
        if (Objects.isNull(datasetet)) {
            log.error("Kunde inte hitta Dataset för :" + dataset + " kolla ditt data.");
            throw new RuntimeException("Kunde inte hitta Dataset för :" + dataset + " kolla ditt data.");
        }

        if ("ALL".equals(strategy)) {
            List<String> strategies = strategiesMap.buildStrategiesMap();
            strategies.forEach(strategyName -> {
                datasetet.getSecurities().forEach(security -> {
                    FeaturedStrategy fs = featuredStrategyRepository.findByNameAndSecurityName(strategyName, security.getName());
                    returnList.add(securityMetaDataManager.getDTO(fs, false));
                });
            });
        } else {
            datasetet.getSecurities().forEach(security -> {
                FeaturedStrategy fs = featuredStrategyRepository.findByNameAndSecurityName(strategy, security.getName());
                if (Objects.isNull(fs)) {
                    log.info("Kunde inte hitta FeaturedStrategy för " + strategy + " och " + security.getName() + ". Kolla ditt data. Kanske inte kört runStrategy");
                    return;
                }
                returnList.add(securityMetaDataManager.getDTO(fs, false));
            });
        }

        return returnList.stream().sorted(Comparator.comparing(FeaturedStrategyDTO::getName)).collect(Collectors.toList());
        //	return returnList;
    }


    @RequestMapping(path = "/strategies", method = RequestMethod.GET)
    public List<String> getStrategies() {
        log.info("/strategies");
        return strategiesMap.buildStrategiesMap();
    }


    @RequestMapping(path = "/actions", method = RequestMethod.GET)
    public List<String> getActions() {
        log.info("/actions");
        return Arrays.stream(HighLander.ACTION.values())
                .map(Enum::toString) // or .map(Object::toString)
                .collect(Collectors.toList());
    }

    @RequestMapping(path = "/runAction", method = RequestMethod.GET)
    public void runAction(@RequestParam("action") String action, @RequestParam("security") String securityId, @RequestParam("strategy") String strategy) {
        log.info("/runAction, action:{}, securityId:{}",action,securityId);
        if (action.equals("undefined")) return;

        if (HighLander.ACTION.valueOf(action) == HighLander.ACTION.LOAD_DATA) {
            log.info("action:{}",action);
            highLander.addSecurityPriceFromDatabase(Long.valueOf(securityId));
            highLander.updateSecurityMetaData(Long.valueOf(securityId));
        }
        if (HighLander.ACTION.valueOf(action) == HighLander.ACTION.RUN_STRATEGY) {
            log.info("action:{}",action);
            highLander.runStrategy(strategy,Long.valueOf(securityId));
        }
    }

    /**
     * @return
     * @Example http://localhost:8080/frosk-analyzer/prices?security=BTC-EUR
     */
    @RequestMapping(path = "/prices", method = RequestMethod.GET)
    public List<DailyPriceDTO> getPrices(@RequestParam("security") String security) {
        log.info("/prices for security:{}",security);
        DailyPriceDTO dailyPrices = null;
        List<DailyPriceDTO> dpList = new ArrayList<DailyPriceDTO>();

        BarSeries timeSeries = barSeriesService.getDataSet(security, false, false);
        for (int i = 0; i < timeSeries.getBarCount(); i++) {
            Bar bar = timeSeries.getBar(i);
            dailyPrices = new DailyPriceDTO(bar);
            dpList.add(dailyPrices);
        }

        return dpList;
    }

    /**
     * @Example http://localhost:8080/intradayPrices?security=VOLV-B.ST
     */
    @GetMapping(path = "/intradayPrices")
    public List<DailyPriceDTO> getIntradayPrices(@RequestParam("security") String security) {
        log.info("/intradayPrices for security:{}", security);
        Security sec = securityRepository.findByName(security);
        if (sec == null) {
            log.warn("Security not found: {}", security);
            return Collections.emptyList();
        }
        List<IntradayBar> bars = intradayBarRepository.findBySecurityIdOrderByBarTimestampAsc(sec.getId());
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        return bars.stream()
                .map(ib -> {
                    DailyPriceDTO dto = new DailyPriceDTO();
                    dto.setTime(Instant.ofEpochSecond(ib.getBarTimestamp())
                            .atZone(ZoneId.of("Europe/Stockholm")).format(fmt));
                    dto.setOpen(ib.getOpen().doubleValue());
                    dto.setHigh(ib.getHigh().doubleValue());
                    dto.setLow(ib.getLow().doubleValue());
                    dto.setClose(ib.getClose().doubleValue());
                    dto.setValue(ib.getVolume() != null ? ib.getVolume().longValue() : 0L);
                    return dto;
                })
                .collect(Collectors.toList());
    }

    /**
     * @return
     * @Example http://localhost:8080/frosk-analyzer/metadata
     */
    @RequestMapping(path = "/metadata", method = RequestMethod.GET)
    public List<SecurityDTO> getMetaData() {
        log.info("/metadata (db={})", databaseOnly);
        return securityMetaDataManager.getSecurityMetaData(databaseOnly);
    }

    /**
     * @return
     * @Example http://localhost:8080/frosk-analyzer/security?name=ABB.ST
     */
    @RequestMapping(path = "/security", method = RequestMethod.GET)
    public SecurityDTO getSecurity(@RequestParam("name") String name) {
        return securityMetaDataManager.getSecurity(name);
    }

    /**
     *
     * @Example http://localhost:8080/frosk-analyzer/topStrategies
     */
    @RequestMapping(path = "/topStrategies", method = RequestMethod.GET)
    public List<TopStrategyDTO> getTopStrategies() {
        log.info("/topStrategies");
        return strategyFilter.findBestPerformingStrategies().stream()
                .map(dto -> TopStrategyDTO.builder()
                        .name(dto.getName().replace("Strategy",""))
                        .totalProfit(dto.getTotalProfit())
                        .sqn(dto.getSqn())
                        .sqnRaw(dto.getSqnRaw())
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * Top movers for the most recent session: securities with the largest positive
     * percentage change from their previous daily close. Scoped to the active
     * database (YAHOO for equity, COINBASE for crypto). Non-tradeable instruments
     * (indices, FX, futures) are excluded.
     *
     * @Example http://localhost:8080/frosk-analyzer/topWinnersToday?limit=10
     */
    @RequestMapping(path = "/topWinnersToday", method = RequestMethod.GET)
    public List<TopWinnerDTO> getTopWinnersToday(@RequestParam(value = "limit", defaultValue = "10") int limit) {
        log.info("/topWinnersToday?limit={} (db={})", limit, databaseOnly);

        List<Security> securities = new ArrayList<>();
        securityRepository.findByDatabaseAndActive(databaseOnly, true).forEach(s -> {
            String n = s.getName();
            if (n == null || n.startsWith("^") || n.endsWith("=X") || n.endsWith("=F")) {
                return;
            }
            securities.add(s);
        });

        Map<Long, Security> securityById = securities.stream()
                .collect(Collectors.toMap(Security::getId, s -> s));
        List<Long> ids = new ArrayList<>(securityById.keySet());
        if (ids.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Long, List<nu.itark.frosk.model.SecurityPrice>> pricesBySecurityId =
                securityPriceRepository.findBySecurityIdInOrderBySecurityIdAscTimestampAsc(ids).stream()
                        .filter(p -> p.getClose() != null && p.getClose().compareTo(BigDecimal.ZERO) > 0)
                        .collect(Collectors.groupingBy(nu.itark.frosk.model.SecurityPrice::getSecurityId));

        List<TopWinnerDTO> winners = new ArrayList<>();
        for (Map.Entry<Long, List<nu.itark.frosk.model.SecurityPrice>> entry : pricesBySecurityId.entrySet()) {
            List<nu.itark.frosk.model.SecurityPrice> prices = entry.getValue();
            if (prices.size() < 2) {
                continue;
            }
            nu.itark.frosk.model.SecurityPrice last = prices.get(prices.size() - 1);
            nu.itark.frosk.model.SecurityPrice prev = prices.get(prices.size() - 2);
            double close = last.getClose().doubleValue();
            double previousClose = prev.getClose().doubleValue();
            double change = close - previousClose;
            double changePercent = (change / previousClose) * 100.0;
            Security sec = securityById.get(entry.getKey());
            winners.add(TopWinnerDTO.builder()
                    .name(sec.getName())
                    .description(sec.getDescription())
                    .close(close)
                    .previousClose(previousClose)
                    .change(change)
                    .changePercent(changePercent)
                    .date(LocalDate.ofInstant(last.getTimestamp().toInstant(), ZoneId.systemDefault())
                            .format(DateTimeFormatter.ISO_LOCAL_DATE))
                    .build());
        }

        return winners.stream()
                .sorted(Comparator.comparingDouble(TopWinnerDTO::getChangePercent).reversed())
                .limit(Math.max(1, limit))
                .collect(Collectors.toList());
    }

    /**
     *
     * @Example http://localhost:8080/frosk-analyzer/riskCumulative
     */
    @RequestMapping(path = "/riskCumulative", method = RequestMethod.GET)
    public List<RiskCumulativeDTO> getRiskCumulative() {
        log.info("/riskCumulative");
        return hedgeIndexRepository.summarizeCumulativeRiskPerDate().stream()
                .map(dto -> RiskCumulativeDTO.builder()
                        .dayDate(dto.getDayDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")))
                        .riskyCount(dto.getRiskyCount())
                        .nonRiskyCount(dto.getNonRiskyCount())
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * @return
     * @Example http://localhost:8080/frosk-analyzer/dailyPrices?security=BTC-EUR&strategy=MovingMomentumStrategy
     */
    @Deprecated
    @RequestMapping(path = "/dailyPrices", method = RequestMethod.GET)
    public List<DailyPriceDTO> getDailyPrices(@RequestParam("security") String security, @RequestParam("strategy") String strategy) {
        log.info("/dailyPrices for security=" + security);
        DailyPriceDTO dailyPrices = null;
        List<DailyPriceDTO> dpList = new ArrayList<DailyPriceDTO>();

        BarSeries timeSeries = barSeriesService.getDataSet(security, false, false);
        for (int i = 0; i < timeSeries.getBarCount(); i++) {
            Bar bar = timeSeries.getBar(i);
            dailyPrices = new DailyPriceDTO(bar);
            dpList.add(dailyPrices);
        }
        return dpList;
    }

    /**

     * @Example http://localhost:8080/frosk-analyzer/featuredStrategy?security=BTC-EUR&strategy=RSI2Strategy
     */
    @RequestMapping(path = "/featuredStrategy", method = RequestMethod.GET)
    public FeaturedStrategyDTO getFeaturedStrategy(@RequestParam("security") String security, @RequestParam("strategy") String strategy) {
        log.info("/featuredStrategy?security=" + security + "&strategy=" + strategy);
        final FeaturedStrategy featuredStrategy = featuredStrategyRepository.findByNameAndSecurityName(strategy, security);
        return securityMetaDataManager.getDTO(featuredStrategy, true);
    }

    /**
     * @Example http://localhost:8080/frosk-analyzer/indicatorValues?security=VOLV-B.ST&strategy=RSI2Strategy
     */
    @Deprecated
    @RequestMapping(path = "/indicatorValues", method = RequestMethod.GET)
    public List<IndicatorValueDTO> getIndicatorValues(@RequestParam("security") String security, @RequestParam("strategy") String strategy) {
        log.info("/indicatorValues?security=" + security + "&strategy=" + strategy);
        List<IndicatorValueDTO> indicatorValues = new ArrayList<>();
        strategyAnalysis.run(strategy, barSeriesService.getSecurityId(security));
        final FeaturedStrategy featuredStrategy = featuredStrategyRepository.findByNameAndSecurityName(strategy, security);
        featuredStrategy.getIndicatorValues().forEach(siv -> {
            indicatorValues.add(new IndicatorValueDTO(siv.getDate(),siv.getValue(), siv.getIndicator()));
        });
        return indicatorValues;
    }

    /**
     * @param security
     * @param strategy
     * @return
     * @Example http://localhost:8080/frosk-analyzer/trades?security=SAND.ST&strategy=RSI2Strategy
     */
    @RequestMapping(path = "/trades", method = RequestMethod.GET)
    public List<TradeDTO> getTradees(@RequestParam("security") String security, @RequestParam("strategy") String strategy) {
        log.info("/trades?security=" + security + "&strategy=" + strategy);
        return getTrades(security, strategy);
    }

    /**
     * @Example http://localhost:8080/frosk-analyzer/longtrades
     */
    @GetMapping(value = "/longtrades")
    public List<TradeDTO> longTrades() {
        log.info("/longtrades");
        return getLongTrades();
    }

    /**
     * @Example http://localhost:8080/frosk-analyzer/shorttrades
     */
    @GetMapping(value = "/shorttrades")
    public List<TradeDTO> shortTrades() {
        log.info("/shorttrades");
        return getShortTrades();
    }

    @GetMapping(value = "/smartSignals")
    public List<OpenFeaturedStrategyDTO> openSmartSignals(@RequestParam("open") String open) {
        log.info("/smartSignals?open={}",open);
        return getSmartSignals(Boolean.valueOf(open));
    }

    @GetMapping(value = "/openSignals")
    public List<OpenFeaturedStrategyDTO> openSignals() {
        log.info("/openSignals");
        return getOpenSignals();
    }

    /**
     * Build a new portfolio snapshot from currently open FeaturedStrategy positions.
     * @Example POST http://localhost:8080/portfolio/build
     */
    @PostMapping(value = "/portfolio/build")
    public PortfolioDTO buildPortfolio() {
        log.info("POST /portfolio/build");
        portfolioService.build();
        return portfolioService.getCurrent();
    }

    /**
     * Get the most recent portfolio snapshot with all positions.
     * @Example GET http://localhost:8080/portfolio
     */
    @GetMapping(value = "/portfolio")
    public PortfolioDTO getPortfolio() {
        log.info("GET /portfolio");
        return portfolioService.getCurrent();
    }

    /**
     * Get historical portfolio snapshots (header only, no positions), newest first.
     * Capped server-side by default; pass {@code ?limit=0} for the full history.
     * @Example GET http://localhost:8080/portfolio/history?limit=500
     */
    @GetMapping(value = "/portfolio/history")
    public List<PortfolioDTO> getPortfolioHistory(@RequestParam(value = "limit", required = false) Integer limit) {
        log.info("GET /portfolio/history (limit={})", limit);
        return limit != null ? portfolioService.getHistory(limit) : portfolioService.getHistory();
    }

    /**
     * Get a specific historical portfolio snapshot with full positions.
     * @Example GET http://localhost:8080/portfolio/42
     */
    @GetMapping(value = "/portfolio/{id}")
    public PortfolioDTO getPortfolioById(@PathVariable("id") Long id) {
        log.info("GET /portfolio/{}", id);
        return portfolioService.getById(id);
    }

    /**
     * @Example POST http://localhost:8080/portfolio/intraday/build
     */
    @PostMapping(value = "/portfolio/intraday/build")
    public PortfolioDTO buildIntradayPortfolio() {
        log.info("POST /portfolio/intraday/build");
        portfolioService.buildIntraday();
        return portfolioService.getCurrentIntraday();
    }

    /**
     * @Example GET http://localhost:8080/portfolio/intraday
     */
    @GetMapping(value = "/portfolio/intraday")
    public PortfolioDTO getIntradayPortfolio() {
        log.info("GET /portfolio/intraday");
        return portfolioService.getCurrentIntraday();
    }

    /**
     * Intraday portfolio snapshots (one per 15m cycle), newest first. Capped
     * server-side by default; pass {@code ?limit=0} for the full history.
     * @Example GET http://localhost:8080/portfolio/intraday/history?limit=500
     */
    @GetMapping(value = "/portfolio/intraday/history")
    public List<PortfolioDTO> getIntradayPortfolioHistory(@RequestParam(value = "limit", required = false) Integer limit) {
        log.info("GET /portfolio/intraday/history (limit={})", limit);
        return limit != null ? portfolioService.getHistoryIntraday(limit) : portfolioService.getHistoryIntraday();
    }

    /**
     * Full positions for one historical intraday snapshot by id. Mirrors
     * {@code /portfolio/{id}} — {@code getById} is portfolio-type agnostic — so the
     * dashboard's intraday snapshot picker can load past snapshots.
     * @Example GET http://localhost:8080/portfolio/intraday/56602
     */
    @GetMapping(value = "/portfolio/intraday/{id}")
    public PortfolioDTO getIntradayPortfolioById(@PathVariable("id") Long id) {
        log.info("GET /portfolio/intraday/{}", id);
        return portfolioService.getById(id);
    }

    /**
     * Dagstrategin next-morning watchlist.
     * Returns OMXS30 stocks with an open DailyBreakout or DailyOversoldBounce signal,
     * ranked by SQN descending (highest quality signal first).
     *
     * @Example GET http://localhost:8080/dagstrategin/watchlist
     */
    @GetMapping(value = "/dagstrategin/watchlist")
    public List<FeaturedStrategyDTO> getDagstrateginWatchlist() {
        log.info("GET /dagstrategin/watchlist");
        List<nu.itark.frosk.model.FeaturedStrategy> candidates =
                featuredStrategyRepository.findByNameInAndOpenOrderBySqnDesc(
                        List.of("DailyBreakoutStrategy", "DailyOversoldBounceStrategy"),
                        Boolean.TRUE);
        log.info("Dagstrategin watchlist: {} open signals", candidates.size());
        return candidates.stream()
                .map(fs -> securityMetaDataManager.getDTO(fs, false))
                .collect(Collectors.toList());
    }

    /**
     * @Example GET http://localhost:8080/intraday/signals
     */
    @GetMapping(value = "/intraday/signals")
    public List<IntradaySignalDTO> getIntradaySignals() {
        log.info("GET /intraday/signals");
        return intradaySignalRepository.findTop20ByOrderBySignalTimestampDesc().stream()
                .map(this::toSignalDTO)
                .collect(Collectors.toList());
    }

    /**
     * @Example GET http://localhost:8080/intraday/signals/today
     */
    @GetMapping(value = "/intraday/signals/today")
    public List<IntradaySignalDTO> getIntradaySignalsToday() {
        log.info("GET /intraday/signals/today");
        long startOfDay = LocalDate.now(ZoneId.of("Europe/Stockholm"))
                .atStartOfDay(ZoneId.of("Europe/Stockholm"))
                .toEpochSecond();
        return intradaySignalRepository.findTop20ByOrderBySignalTimestampDesc().stream()
                .filter(s -> s.getSignalTimestamp() >= startOfDay)
                .map(this::toSignalDTO)
                .collect(Collectors.toList());
    }

    private IntradaySignalDTO toSignalDTO(IntradaySignal s) {
        return IntradaySignalDTO.builder()
                .strategyName(s.getStrategyName())
                .ticker(s.getTicker())
                .signalTime(Instant.ofEpochSecond(s.getSignalTimestamp())
                        .atZone(ZoneId.of("Europe/Stockholm"))
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                .signalType(s.getSignalType())
                .closePrice(s.getClosePrice())
                .build();
    }

    /**
     * @Example GET http://localhost:8080/hedgeindex/score
     */
    @GetMapping(value = "/hedgeindex/score")
    public HedgeIndexScoreDTO getHedgeIndexScore() {
        log.info("GET /hedgeindex/score");
        int score = hedgeIndexService.getScore(ZonedDateTime.now());
        return HedgeIndexScoreDTO.builder()
                .date(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                .score(score)
                .regime(HedgeIndexService.regimeLabel(score))
                .build();
    }

    /**
     * @Example GET http://localhost:8080/hedgeindex/history?days=30
     */
    @GetMapping(value = "/hedgeindex/history")
    public List<HedgeIndexScoreDTO> getHedgeIndexHistory(@RequestParam(value = "days", defaultValue = "30") int days) {
        log.info("GET /hedgeindex/history?days={}", days);
        // Uses the authoritative carried-forward + volatility-cluster score model
        // (same as /hedgeindex/score), so the regime timeline and the current-score
        // badge never disagree.
        return hedgeIndexService.getScoreHistory(days).stream()
                .map(p -> HedgeIndexScoreDTO.builder()
                        .date(p.date().format(DateTimeFormatter.ISO_LOCAL_DATE))
                        .score(p.score())
                        .regime(HedgeIndexService.regimeLabel(p.score()))
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * S12 clustered-insider-buying conviction (FI register). @Example GET /insider/conviction
     */
    @GetMapping(value = "/insider/conviction")
    public java.util.List<nu.itark.frosk.analysis.InsiderConvictionDTO> getInsiderConviction() {
        log.info("GET /insider/conviction");
        return insiderConvictionService.conviction();
    }

    /**
     * S12 pull Finansinspektionen's insider register and persist new rows. @Example POST /insider/sync
     */
    @PostMapping(value = "/insider/sync")
    public String syncInsiderTrades() {
        log.info("POST /insider/sync");
        return "saved " + insiderConvictionService.sync() + " insider trades";
    }

    /**
     * Read-only list of insider trades by publication date (consumer: PREREG_insider_buys event study).
     * @Example GET /insider/trades?from=2023-03-01&to=2026-12-11&type=BUY
     */
    @GetMapping(value = "/insider/trades")
    public java.util.List<java.util.Map<String, Object>> getInsiderTrades(@RequestParam String from, @RequestParam String to,
                                                                       @RequestParam(defaultValue = "BUY") String type) {
        java.time.ZoneId z = java.time.ZoneId.systemDefault();
        java.util.Date f = java.util.Date.from(java.time.LocalDate.parse(from).atStartOfDay(z).toInstant());
        java.util.Date t = java.util.Date.from(java.time.LocalDate.parse(to).plusDays(1).atStartOfDay(z).toInstant());
        java.util.List<nu.itark.frosk.model.InsiderTrade> rows =
                insiderTradeRepository.findByTransactionTypeAndPublicationDateBetweenOrderByPublicationDate(type, f, t);
        log.info("GET /insider/trades {}..{} type={}: {} rows", from, to, type, rows.size());
        java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>(rows.size());
        for (nu.itark.frosk.model.InsiderTrade r : rows) {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("pub", isoDay(r.getPublicationDate()));
            m.put("tx", isoDay(r.getTransactionDate()));
            m.put("issuer", r.getIssuer());
            m.put("person", r.getPdmrName());
            m.put("title", r.getPositionTitle());
            m.put("related", r.getCloselyAssociated());
            m.put("instrument", r.getInstrumentName());
            m.put("isin", r.getIsin());
            m.put("volume", r.getVolume());
            m.put("price", r.getPrice());
            m.put("currency", r.getCurrency());
            out.add(m);
        }
        return out;
    }

    private static String isoDay(java.util.Date d) {
        if (d == null) return null;
        if (d instanceof java.sql.Date sd) return sd.toLocalDate().toString();
        return d.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
    }

    /**
     * Backfill FI's insider register by publication date. @Example POST /insider/backfill?from=2023-01-01&to=2026-12-12
     */
    @PostMapping(value = "/insider/backfill")
    public String backfillInsiderTrades(@RequestParam String from, @RequestParam String to) {
        log.info("POST /insider/backfill from={} to={}", from, to);
        int saved = insiderConvictionService.backfill(java.time.LocalDate.parse(from), java.time.LocalDate.parse(to));
        java.util.List<String> failed = insiderConvictionService.lastFailedWindows();
        return "saved " + saved + " insider trades"
                + (failed.isEmpty() ? ", all windows fetched" : "; " + failed.size() + " windows failed (FI unreachable) — run again: " + failed);
    }

    /**
     * S9 sector rotation: HedgeIndex-driven cyclical/defensive/cash allocation. @Example GET /rotation/sector
     */
    @GetMapping(value = "/rotation/sector")
    public nu.itark.frosk.analysis.SectorRotationDTO getSectorRotation() {
        log.info("GET /rotation/sector");
        return sectorRotationService.rotate();
    }

    /**
     * S11 tail-risk hedge: HedgeIndex tier -> graded XACT Bear hedge ratio. @Example GET /hedge/tailrisk
     */
    @GetMapping(value = "/hedge/tailrisk")
    public nu.itark.frosk.analysis.TailRiskHedgeDTO getTailRiskHedge() {
        log.info("GET /hedge/tailrisk");
        return tailRiskHedgeService.hedge();
    }

    /**
     * S3 Halloween seasonal overlay + OMX momentum confirmation. @Example GET /timing/seasonal
     */
    @GetMapping(value = "/timing/seasonal")
    public nu.itark.frosk.analysis.SeasonalTimingDTO getSeasonalTiming() {
        log.info("GET /timing/seasonal");
        return marketTimingService.seasonal();
    }

    /**
     * S4 TSMOM + SMA-200 market regime filter on OMXS30. @Example GET /timing/market-regime
     */
    @GetMapping(value = "/timing/market-regime")
    public nu.itark.frosk.analysis.MarketRegimeDTO getMarketRegime() {
        log.info("GET /timing/market-regime");
        return marketTimingService.marketRegime();
    }

    /**
     * S5 turn-of-month timing window. @Example GET /timing/turn-of-month
     */
    @GetMapping(value = "/timing/turn-of-month")
    public nu.itark.frosk.analysis.TurnOfMonthDTO getTurnOfMonth() {
        log.info("GET /timing/turn-of-month");
        return marketTimingService.turnOfMonth();
    }

    /**
     * S8 Nordic calendar anomalies (payday-shifted ToM + reporting months). @Example GET /timing/nordic-calendar
     */
    @GetMapping(value = "/timing/nordic-calendar")
    public nu.itark.frosk.analysis.NordicCalendarDTO getNordicCalendar() {
        log.info("GET /timing/nordic-calendar");
        return marketTimingService.nordicCalendar();
    }

    /**
     * S1 momentum-first low-vol double screen: top momentum tertile of the active YAHOO
     * universe filtered to below-median volatility. Read-only; not a live portfolio.
     * @Example GET http://localhost:8080/screening/momentum-lowvol
     */
    @GetMapping(value = "/screening/momentum-lowvol")
    public nu.itark.frosk.analysis.MomentumLowVolScreeningDTO getMomentumLowVolScreening() {
        log.info("GET /screening/momentum-lowvol");
        return equityFactorScreeningService.screenMomentumLowVol();
    }

    /**
     * S2 integrated multi-factor composite z-score screen (momentum + value + quality).
     * Read-only; not a live portfolio.
     * @Example GET http://localhost:8080/screening/multifactor
     */
    @GetMapping(value = "/screening/multifactor")
    public nu.itark.frosk.analysis.MultiFactorScreeningDTO getMultiFactorScreening() {
        log.info("GET /screening/multifactor");
        return equityFactorScreeningService.screenMultiFactorComposite();
    }

    /**
     * S6 BundleKöp ensemble: 4-factor composite (momentum/value/quality/low-vol) gated by the
     * S4 market regime. Read-only; not a live portfolio. @Example GET /screening/bundlekop
     */
    @GetMapping(value = "/screening/bundlekop")
    public nu.itark.frosk.analysis.BundleKopScreeningDTO getBundleKopScreening() {
        log.info("GET /screening/bundlekop");
        return equityFactorScreeningService.screenBundleKop();
    }

    /**
     * S7 bundle-screening ensemble: securities that >= frosk.bundle.min.votes of the
     * independent bundle strategies (STLT / HighLander / Månadsportföljen) currently agree on,
     * with the HedgeIndex veto state. Read-only; not a live portfolio.
     * @Example GET http://localhost:8080/bundle/screening
     */
    @GetMapping(value = "/bundle/screening")
    public nu.itark.frosk.analysis.BundleScreeningDTO getBundleScreening() {
        log.info("GET /bundle/screening");
        return bundleScreeningService.screen();
    }

    /**
     * @Example POST http://localhost:8080/intraday/run
     */
    @PostMapping(value = "/intraday/run")
    public String triggerIntradayRun() {
        log.info("POST /intraday/run — manual trigger (bypasses market hours check)");
        highLander.syncTier0(true);
        return "IntradayStrategyRunner completed";
    }

    /**
     * Manual trigger for crypto sync — syncs Coinbase prices and runs strategies.
     * @Example POST http://localhost:8080/crypto/run
     */
    @PostMapping(value = "/crypto/run")
    public String triggerCryptoRun() {
        log.info("POST /crypto/run — manual crypto sync trigger");
        highLander.syncCrypto();
        return "Crypto sync completed";
    }

    /**
     * Returns all currently open intraday positions across all intraday strategies
     * (OpeningRangeBreakoutIntradayStrategy, VWAPMeanReversionIntradayStrategy, GapReversalIntradayStrategy).
     * Each position includes entry price/time, latest intraday price, and unrealized P&L.
     *
     * @return open intraday positions sorted by SQN descending per strategy
     * @Example GET http://localhost:8080/intradayOpenPositions
     */
    @GetMapping(value = "/intradayOpenPositions")
    public List<IntradayOpenPositionDTO> getIntradayOpenPositions() {
        log.info("GET /intradayOpenPositions");
        List<FeaturedStrategy> openPositions = new ArrayList<>();
        for (String name : intradayStrategyRunner.getStrategyNames()) {
            openPositions.addAll(featuredStrategyRepository
                    .findByNameAndOpenOrderBySqnDesc(name, true));
        }

        List<IntradayOpenPositionDTO> results = openPositions.stream().map(fs -> {
            Security security = securityRepository.findByName(fs.getSecurityName());
            BigDecimal entryPrice = null;
            String entryTime = "";
            if (fs.getStrategyTrades() != null && !fs.getStrategyTrades().isEmpty()) {
                StrategyTrade lastBuy = fs.getStrategyTrades().stream()
                        .filter(t -> "BUY".equals(t.getType()))
                        .max(Comparator.comparing(t -> t.getDate().getTime()))
                        .orElse(null);
                if (lastBuy != null) {
                    entryPrice = lastBuy.getPrice();
                    entryTime = lastBuy.getDate().toInstant()
                            .atZone(ZoneId.of("Europe/Stockholm"))
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                }
            }
            BigDecimal currentPrice = null;
            if (security != null) {
                IntradayBar latestBar = intradayBarRepository
                        .findTopBySecurityIdOrderByBarTimestampDesc(security.getId());
                if (latestBar != null) {
                    currentPrice = latestBar.getClose();
                }
            }
            BigDecimal unrealizedPnl = null;
            if (entryPrice != null && currentPrice != null && entryPrice.compareTo(BigDecimal.ZERO) != 0) {
                unrealizedPnl = currentPrice.subtract(entryPrice)
                        .divide(entryPrice, 4, java.math.RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100));
            }
            return IntradayOpenPositionDTO.builder()
                    .strategyName(fs.getName())
                    .securityName(fs.getSecurityName())
                    .entryPrice(entryPrice)
                    .entryTime(entryTime)
                    .currentPrice(currentPrice)
                    .unrealizedPnl(unrealizedPnl)
                    .historicalWinRate(fs.getProfitableTradesRatio())
                    .historicalSqn(fs.getSqn())
                    .historicalTrades(fs.getNumberofTrades())
                    .build();
        }).collect(Collectors.toList());

        // Augment with open positions from INTRADAY_SIGNAL (crypto strategies use this table,
        // not FeaturedStrategy — so the equity block above returns nothing on the crypto instance).
        DateTimeFormatter openFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        ZoneId sthlm = ZoneId.of("Europe/Stockholm");
        for (String ticker : intradaySignalRepository.findDistinctTickers()) {
            for (String strategy : intradaySignalRepository.findDistinctStrategyNames()) {
                Optional<IntradaySignal> latestBuy  = intradaySignalRepository
                        .findTopByStrategyNameAndTickerAndSignalTypeOrderBySignalTimestampDesc(strategy, ticker, "BUY");
                Optional<IntradaySignal> latestShrt = intradaySignalRepository
                        .findTopByStrategyNameAndTickerAndSignalTypeOrderBySignalTimestampDesc(strategy, ticker, "SHRT");
                // Pick the more recent of BUY/SHRT as the entry signal
                IntradaySignal entry;
                if (latestBuy.isPresent() && (latestShrt.isEmpty()
                        || latestBuy.get().getSignalTimestamp() >= latestShrt.get().getSignalTimestamp())) {
                    entry = latestBuy.get();
                } else if (latestShrt.isPresent()) {
                    entry = latestShrt.get();
                } else {
                    continue;
                }
                boolean isShort = "SHRT".equals(entry.getSignalType());
                String exitType = isShort ? "COVR" : "SELL";
                Optional<IntradaySignal> latestExit = intradaySignalRepository
                        .findTopByStrategyNameAndTickerAndSignalTypeOrderBySignalTimestampDesc(strategy, ticker, exitType);
                // Closed when exit exists and its timestamp >= entry timestamp
                if (latestExit.isPresent() && latestExit.get().getSignalTimestamp() >= entry.getSignalTimestamp()) {
                    continue;
                }
                BigDecimal entryPrice = entry.getClosePrice();
                String entryTime = Instant.ofEpochSecond(entry.getSignalTimestamp()).atZone(sthlm).format(openFmt);
                BigDecimal currentPrice = null;
                Security sec = securityRepository.findByName(ticker);
                if (sec != null) {
                    IntradayBar bar = intradayBarRepository.findTopBySecurityIdOrderByBarTimestampDesc(sec.getId());
                    if (bar != null) currentPrice = bar.getClose();
                }
                BigDecimal unrealizedPnl = null;
                if (entryPrice != null && currentPrice != null && entryPrice.compareTo(BigDecimal.ZERO) != 0) {
                    BigDecimal raw = isShort
                            ? entryPrice.subtract(currentPrice).divide(entryPrice, 4, java.math.RoundingMode.HALF_UP)
                            : currentPrice.subtract(entryPrice).divide(entryPrice, 4, java.math.RoundingMode.HALF_UP);
                    unrealizedPnl = raw.multiply(BigDecimal.valueOf(100));
                }
                FeaturedStrategy cryptoFs = featuredStrategyRepository.findByNameAndSecurityName(strategy, ticker);
                results.add(IntradayOpenPositionDTO.builder()
                        .strategyName(strategy)
                        .securityName(ticker)
                        .entryPrice(entryPrice)
                        .entryTime(entryTime)
                        .currentPrice(currentPrice)
                        .unrealizedPnl(unrealizedPnl)
                        .preRegistrationPending(PRE_REGISTRATION_PENDING_STRATEGIES.contains(strategy))
                        .signalStrength(entry.getSignalStrength())
                        .historicalWinRate(cryptoFs != null ? cryptoFs.getProfitableTradesRatio() : null)
                        .historicalSqn(cryptoFs != null ? cryptoFs.getSqn() : null)
                        .historicalTrades(cryptoFs != null ? cryptoFs.getNumberofTrades() : null)
                        .build());
            }
        }

        return results;
    }

    /**
     * Returns all BUY/SELL signals generated today (Stockholm time) across all
     * registered intraday strategies. Sorted by time descending.
     *
     * @Example GET http://localhost:8080/intradayTodaySignals
     */
    @GetMapping(value = "/intradayTodaySignals")
    public List<IntradayTodaySignalDTO> getIntradayTodaySignals() {
        log.info("GET /intradayTodaySignals");
        long startOfDay = LocalDate.now(ZoneId.of("Europe/Stockholm"))
                .atStartOfDay(ZoneId.of("Europe/Stockholm"))
                .toEpochSecond();

        List<FeaturedStrategy> allIntraday = new ArrayList<>();
        for (String name : intradayStrategyRunner.getStrategyNames()) {
            allIntraday.addAll(featuredStrategyRepository.findByName(name));
        }

        List<IntradayTodaySignalDTO> signals = new ArrayList<>();
        Date startOfDayDate = Date.from(Instant.ofEpochSecond(startOfDay));
        for (FeaturedStrategy fs : allIntraday) {
            if (fs.getStrategyTrades() == null) continue;
            fs.getStrategyTrades().stream()
                    .filter(t -> t.getDate().after(startOfDayDate) || t.getDate().equals(startOfDayDate))
                    .forEach(t -> signals.add(IntradayTodaySignalDTO.builder()
                            .strategyName(fs.getName())
                            .securityName(fs.getSecurityName())
                            .type(t.getType())
                            .price(t.getPrice())
                            .currentPrice(getLatestIntradayPrice(fs.getSecurityName()))
                            .date(t.getDate().toInstant()
                                    .atZone(ZoneId.of("Europe/Stockholm"))
                                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                            .historicalWinRate(fs.getProfitableTradesRatio())
                            .historicalSqn(fs.getSqn())
                            .historicalTrades(fs.getNumberofTrades())
                            .build()));
        }
        // Augment with INTRADAY_SIGNAL entries for today (crypto strategies)
        intradaySignalRepository.findTop20ByOrderBySignalTimestampDesc().stream()
                .filter(s -> s.getSignalTimestamp() >= startOfDay)
                .forEach(s -> {
                    FeaturedStrategy cryptoFs = featuredStrategyRepository
                            .findByNameAndSecurityName(s.getStrategyName(), s.getTicker());
                    signals.add(IntradayTodaySignalDTO.builder()
                        .strategyName(s.getStrategyName())
                        .securityName(s.getTicker())
                        .type(s.getSignalType())
                        .price(s.getClosePrice())
                        .currentPrice(getLatestIntradayPrice(s.getTicker()))
                        .date(Instant.ofEpochSecond(s.getSignalTimestamp())
                                .atZone(ZoneId.of("Europe/Stockholm"))
                                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                        .preRegistrationPending(PRE_REGISTRATION_PENDING_STRATEGIES.contains(s.getStrategyName()))
                        .historicalWinRate(cryptoFs != null ? cryptoFs.getProfitableTradesRatio() : null)
                        .historicalSqn(cryptoFs != null ? cryptoFs.getSqn() : null)
                        .historicalTrades(cryptoFs != null ? cryptoFs.getNumberofTrades() : null)
                        .signalStrength(s.getSignalStrength())
                        .build());
                });

        signals.sort(Comparator.comparing(IntradayTodaySignalDTO::getDate).reversed());
        return signals;
    }

    /** Latest intraday bar close for a security — the "current price" shown alongside today's signals. */
    private BigDecimal getLatestIntradayPrice(String securityName) {
        Security security = securityRepository.findByName(securityName);
        if (security == null) return null;
        IntradayBar latestBar = intradayBarRepository.findTopBySecurityIdOrderByBarTimestampDesc(security.getId());
        return latestBar != null ? latestBar.getClose() : null;
    }

    /**
     * @Example GET http://localhost:8080/intraday/pnl
     * @Example GET http://localhost:8080/intraday/pnl?ticker=^OMX
     */
    @GetMapping(value = "/intraday/pnl")
    public List<IntradayPnlDTO> getIntradayPnl(@RequestParam(value = "ticker", required = false) String ticker) {
        log.info("GET /intraday/pnl ticker={}", ticker);
        List<String> tickers = ticker != null ? List.of(ticker) : intradaySignalRepository.findDistinctTickers();
        List<String> strategies = intradaySignalRepository.findDistinctStrategyNames();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        ZoneId sthlm = ZoneId.of("Europe/Stockholm");

        List<IntradayPnlDTO> results = new ArrayList<>();
        for (String t : tickers) {
            for (String strategyName : strategies) {
                List<IntradaySignal> signals = intradaySignalRepository
                        .findByTickerAndStrategyNameOrderBySignalTimestampAsc(t, strategyName);
                if (signals.isEmpty()) continue;

                List<IntradayPnlDTO.IntradayRoundTripDTO> roundTrips = new ArrayList<>();
                IntradaySignal pendingEntry = null; // BUY (long) or SHRT (short)

                // Net PnL: deduct the fee on both the entry and the exit trade.
                // Resolved per strategy — crypto pays the Coinbase taker fee (1.2%
                // round trip), twenty times the equity intraday fee.
                BigDecimal roundTripFeePct =
                        BigDecimal.valueOf(transactionFeeService.resolveRoundTripPercent(strategyName));
                for (IntradaySignal s : signals) {
                    String type = s.getSignalType();
                    if ("BUY".equals(type) || "SHRT".equals(type)) {
                        pendingEntry = s;
                    } else if (("SELL".equals(type) || "COVR".equals(type)) && pendingEntry != null) {
                        boolean isShort = "SHRT".equals(pendingEntry.getSignalType());
                        BigDecimal entryPrice = pendingEntry.getClosePrice();
                        BigDecimal exitPrice  = s.getClosePrice();
                        // Long:  (exit - entry) / entry; Short: (entry - exit) / entry
                        BigDecimal raw = isShort
                                ? entryPrice.subtract(exitPrice).divide(entryPrice, 4, java.math.RoundingMode.HALF_UP)
                                : exitPrice.subtract(entryPrice).divide(entryPrice, 4, java.math.RoundingMode.HALF_UP);
                        BigDecimal pnl = raw.multiply(BigDecimal.valueOf(100)).subtract(roundTripFeePct);
                        roundTrips.add(IntradayPnlDTO.IntradayRoundTripDTO.builder()
                                .buyTime(Instant.ofEpochSecond(pendingEntry.getSignalTimestamp()).atZone(sthlm).format(fmt))
                                .buyPrice(entryPrice)
                                .sellTime(Instant.ofEpochSecond(s.getSignalTimestamp()).atZone(sthlm).format(fmt))
                                .sellPrice(exitPrice)
                                .pnlPercent(pnl)
                                .live(pendingEntry.isLive() && s.isLive())
                                .build());
                        pendingEntry = null;
                    }
                }

                if (roundTrips.isEmpty()) continue;

                BigDecimal totalPnl = roundTrips.stream()
                        .map(IntradayPnlDTO.IntradayRoundTripDTO::getPnlPercent)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                int wins = (int) roundTrips.stream().filter(rt -> rt.getPnlPercent().compareTo(BigDecimal.ZERO) > 0).count();
                int losses = (int) roundTrips.stream().filter(rt -> rt.getPnlPercent().compareTo(BigDecimal.ZERO) < 0).count();
                BigDecimal avg = totalPnl.divide(BigDecimal.valueOf(roundTrips.size()), 4, java.math.RoundingMode.HALF_UP);
                BigDecimal best = roundTrips.stream()
                        .map(IntradayPnlDTO.IntradayRoundTripDTO::getPnlPercent)
                        .max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
                BigDecimal worst = roundTrips.stream()
                        .map(IntradayPnlDTO.IntradayRoundTripDTO::getPnlPercent)
                        .min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);

                results.add(IntradayPnlDTO.builder()
                        .strategyName(strategyName)
                        .ticker(t)
                        .totalTrades(roundTrips.size())
                        .winningTrades(wins)
                        .losingTrades(losses)
                        .totalPnlPercent(totalPnl)
                        .avgPnlPercent(avg)
                        .bestTradePercent(best)
                        .worstTradePercent(worst)
                        .preRegistrationPending(PRE_REGISTRATION_PENDING_STRATEGIES.contains(strategyName))
                        .trades(roundTrips)
                        .build());
            }
        }
        return results;
    }

    @GetMapping(value = "/tradingAccounts")
    public List<TotalTradingDTO> tradingAccounts() {
        log.info("/tradingAccounts");
        return getTradingAccounts();
    }

    private List<TotalTradingDTO> getTradingAccounts() {
       return tradingAccountService.getTradingAccounts();
    }

    private List<TradeDTO> getLongTrades() {
        return strategyFilter.getLongTradesAllStrategies();
    }

    private List<TradeDTO> getShortTrades() {
        return strategyFilter.getShortTradesAllStrategies();
    }

    private List<OpenFeaturedStrategyDTO> getSmartSignals(Boolean open) {
        return strategyFilter.getSmartSignals(open);
    }

    private List<OpenFeaturedStrategyDTO> getOpenSignals() {
        return strategyFilter.getOpenSignals();
    }

    private List<TradeDTO> getTrades(String security, String strategy) {
        return strategyFilter.getTrades(security, strategy);
    }

}