package nu.itark.frosk.dataset;

import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.model.FeaturedStrategy;
import nu.itark.frosk.model.RecommendationTrend;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.SecurityPrice;
import nu.itark.frosk.rapidapi.yhfinance.model.*;
import nu.itark.frosk.repo.DataSetRepository;
import nu.itark.frosk.repo.FeaturedStrategyRepository;
import nu.itark.frosk.repo.RecommendationTrendRepository;
import nu.itark.frosk.repo.SecurityPriceRepository;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.service.PortfolioService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import java.io.IOException;
import java.math.BigDecimal;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;


/**
 * This class is responsible for retrieving and parsing data from yahoo finance.
 * <p>
 * And save to SecurityPricesRespsitory
 * <p>
 * Depended lib, see : https://financequotes-api.com
 *
 * @author fredrikmoller
 */

@Service
@Slf4j
public class YAHOODataManager {
    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");
    /** Stockholm closes 17:30 and Yahoo is about 15 minutes behind. */
    private static final LocalTime FINAL_CLOSE_AVAILABLE = LocalTime.of(17, 45);
    /** How recent an inactive stock's last price must be for a full metadata sweep to check it again. */
    private static final int RECENTLY_DROPPED_DAYS = 180;

    @Value("${frosk.download.years}")
    public int years;

    @Value("${enterprise.value.threshold:500000000}")
    int enterpriseValueThreshold;

    @Value("${yahoo.fetch.delay.ms:300}")
    int fetchDelayMs;

    @Autowired
    SecurityPriceRepository securityPriceRepository;

    @Autowired
    SecurityRepository securityRepository;

    @Autowired
    DataSetRepository dataSetRepository;

    @Autowired
    FeaturedStrategyRepository featuredStrategyRepository;

    @Autowired
    RecommendationTrendRepository recommendationTrendRepository;

    @Autowired
    YahooFinanceDirectClient yahooFinanceClient;

    SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd");


    /**
     * Download prices and insert into database.
     */
    public void syncronize() {
        log.info("sync=" + Database.YAHOO.toString());
        Iterable<Security> securities = securityRepository.findByDatabaseAndActive(Database.YAHOO.toString(), true);
  //    Iterable<Security> securities = securityRepository.findTop3ByDatabaseAndActive(Database.YAHOO.toString(), true);
        securities.forEach(sc -> log.info("NAME=" + sc.getName()));

        List<SecurityPrice> spList;
        try {
            spList = getDataSet(securities);
        } catch (IOException e) {
            log.error("Could not retrieve dataset");
            throw new RuntimeException(e);
        }

        log.info("Saving:{} days", spList.size());
        spList.forEach((sp) -> {
            try {
                saveSingle(sp);
            } catch (DataIntegrityViolationException e) {
                log.error("Delivered duplicates on sp.getSecurityId(): " + sp.getSecurityId() + ", continues....");
                //sort of ok, continue
            }
        });
        log.info("Updated:{} security_price", spList.size());

    }

    /**
     * Saves a single SecurityPrice in its own transaction and commits immediately.
     * Exceptions will rollback this single transaction only.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SecurityPrice saveSingle(SecurityPrice sp) {
        return securityPriceRepository.save(sp);
    }

    /**
     * Sync prices for all active securities belonging to the named dataset.
     */
    public void syncronizeByDataset(String datasetName) {
        nu.itark.frosk.model.DataSet dataSet = dataSetRepository.findByName(datasetName);
        if (dataSet == null) {
            log.warn("Dataset not found: {}", datasetName);
            return;
        }
        log.info("syncronizeByDataset={}, securities={}", datasetName, dataSet.getSecurities().size());
        dataSet.getSecurities().forEach(security -> syncronize(security.getName()));
    }

    /**
     * Sync prices for all active Swedish stocks, and for inactive ones a portfolio strategy still holds.
     * Without the latter, an open position in a deactivated stock keeps an old price as its latest.
     */
    public void syncronizeActiveSwedish() {
        List<String> names = securityRepository.findByDatabaseAndActive("YAHOO", true).stream()
                .map(Security::getName)
                .filter(YAHOODataManager::isSwedish)
                .collect(Collectors.toList());
        List<String> held = heldButInactive();
        log.info("syncronizeActiveSwedish: {} securities, plus {} inactive with an open position {}",
                names.size(), held.size(), held);
        names.addAll(held);
        names.forEach(this::syncronize);
    }

    private List<String> heldButInactive() {
        Set<String> held = featuredStrategyRepository.findByOpen(true).stream()
                .filter(fs -> PortfolioService.DAILY_STRATEGIES.contains(fs.getName()))
                .map(FeaturedStrategy::getSecurityName)
                .collect(Collectors.toSet());
        return securityRepository.findByDatabaseAndActive("YAHOO", false).stream()
                .map(Security::getName)
                .filter(name -> isSwedish(name) && held.contains(name))
                .collect(Collectors.toList());
    }

    private static boolean isSwedish(String name) {
        return name != null && name.endsWith(".ST");
    }

    /**
     * Download prices and insert into database for one security
     */
    public void syncronize(String sec) {
        log.info("sync=" + Database.YAHOO.toString());
        Security security = securityRepository.findByName(sec);

        Assert.notNull(security, "security can not be null");

        List<Security> securities = Arrays.asList(security);
        securities.forEach(sc -> log.info("NAME=" + sc.getName()));

        List<SecurityPrice> spList;
        try {
            spList = getDataSet(securities);
        } catch (IOException e) {
            log.error("Could not retrieve dataset");
            throw new RuntimeException(e);
        }

        log.info("Saving:{} days", spList.size());
        spList.forEach((sp) -> {
            try {
                saveSingle(sp);
            } catch (DataIntegrityViolationException e) {
                log.error("Duplicate ." + e);
                //continue
            }
        });

    }

    private List<SecurityPrice> getDataSet(Iterable<Security> securities) throws IOException {
        log.info("getDataSet(Iterable<Security> securities)");
        List<SecurityPrice> toSave = new ArrayList<>();
        ZonedDateTime now = ZonedDateTime.now(STOCKHOLM);

        for (Security security : securities) {
            SecurityPrice topSp = securityPriceRepository.findTopBySecurityIdOrderByTimestampDesc(security.getId());
            LocalDate lastDate = topSp == null ? null : PriceSyncPlan.day(topSp.getTimestamp());
            log.info("security={}, found lastDate={}", security.getName(), lastDate);
            // Before the close a second fetch today only gives another unfinished bar. After it, today's bar is
            // fetched again so the final close replaces whatever an earlier run stored.
            if (now.toLocalDate().equals(lastDate) && now.toLocalTime().isBefore(FINAL_CLOSE_AVAILABLE)) {
                log.info("Today, no action.");
                continue;
            }

            try {
                Map<String, StockHistoryDTO.StockData> history = yahooFinanceClient.getHistory(security.getName(), YahooFinanceDirectClient.Interval.ONE_DAY);
                if (history != null && !history.isEmpty()) {
                    PriceSyncPlan plan = PriceSyncPlan.of(
                            securityPriceRepository.findBySecurityIdOrderByTimestamp(security.getId()),
                            toPrices(security.getId(), history.values()),
                            now.toLocalDate().minusYears(years));
                    log.info("Adding:{} stockdata for :{} (filled gaps={}, corrected={}, gaps skipped on price basis={})",
                            plan.added.size(), security.getName(), plan.filled.size(), plan.corrected.size(), plan.skippedGaps);
                    toSave.addAll(plan.toSave());
                }
            } catch (Exception e) {
                log.error("Could not sync prices for {}", security.getName(), e);
            }
            sleepBetweenFetches();
        }
        return toSave;
    }

    private List<SecurityPrice> toPrices(long securityId, Collection<StockHistoryDTO.StockData> rows) throws ParseException {
        List<SecurityPrice> prices = new ArrayList<>();
        for (StockHistoryDTO.StockData row : rows) {
            if (row.getClose() <= 0.0) {
                log.warn("YAHOODataManager: skipping zero/negative close for sec_id={} date={}", securityId, row.getDate());
                continue;
            }
            prices.add(new SecurityPrice(securityId, formatter.parse(row.getDate()), BigDecimal.valueOf(row.getOpen()),
                    BigDecimal.valueOf(row.getHigh()), BigDecimal.valueOf(row.getLow()),
                    BigDecimal.valueOf(row.getClose()), row.getVolume()));
        }
        return prices;
    }

    /**
     * Politeness pause between consecutive Yahoo ticker fetches in the
     * full-universe loop. Yahoo's endpoints are free but unofficial and can
     * throttle/IP-block bursty traffic. Controlled by {@code yahoo.fetch.delay.ms}
     * (set to 0 to disable).
     */
    private void sleepBetweenFetches() {
        if (fetchDelayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(fetchDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Full sweep over every active security. Used by the install path, not by the scheduler. */
    public void updateSecurityMetaData() {
        updateSecurityMetaData(1, 0);
    }

    /**
     * Refreshes one deterministic slice of the universe: securities whose id falls in
     * {@code id % sliceCount == sliceIndex}.
     *
     * <p>Run daily with {@code sliceCount = 20}, every security is refreshed roughly
     * once a month — the same cadence the old monthly Tier 3 gave — but at ~140
     * requests a day instead of ~2,800 in a single burst. Coverage is unchanged; only
     * the traffic shape is. The burst was not a theoretical risk: it throttled the
     * account on 2026-06-01 and cost most of OMXS30.
     *
     * <p>Slicing on id rather than on a stored cursor keeps it stateless and idempotent:
     * a missed or repeated day costs nothing and needs no recovery logic.
     */
    public void updateSecurityMetaData(int sliceCount, int sliceIndex) {
        List<Security> securities = new ArrayList<>(securityRepository.findByDatabaseAndActive(Database.YAHOO.toString(), true));
        securities.addAll(inactiveToRecheck(sliceCount > 1));
        int done = 0, skipped = 0;
        for (Security security : securities) {
            if (security.getName().contains("^") || security.getName().contains("=")) continue;
            if (sliceCount > 1 && Math.floorMod(security.getId(), sliceCount) != sliceIndex) {
                skipped++;
                continue;
            }
            updateWithMetaData(security);
            done++;
        }
        log.info("updateSecurityMetaData: slice {}/{} — refreshed {}, skipped {}",
                sliceIndex, sliceCount, done, skipped);
    }

    /**
     * Inactive Swedish stocks to fetch again, so that a stock can rejoin the universe. The daily slices cover all of
     * them. A full sweep, which runs at startup, takes only those likely dropped by a failed fetch: no known
     * enterprise value, but prices until recently.
     */
    private List<Security> inactiveToRecheck(boolean all) {
        LocalDate recent = LocalDate.now(STOCKHOLM).minusDays(RECENTLY_DROPPED_DAYS);
        List<Security> out = securityRepository.findByDatabaseAndActive(Database.YAHOO.toString(), false).stream()
                .filter(s -> isSwedish(s.getName()))
                .filter(s -> all || (!s.hasEnterpriseValue() && hasPriceSince(s, recent)))
                .collect(Collectors.toList());
        log.info("updateSecurityMetaData: {} inactive securities eligible for a new check", out.size());
        return out;
    }

    private boolean hasPriceSince(Security security, LocalDate date) {
        SecurityPrice last = securityPriceRepository.findTopBySecurityIdOrderByTimestampDesc(security.getId());
        return last != null && !PriceSyncPlan.day(last.getTimestamp()).isBefore(date);
    }

    public void updateSecurityMetaData(Security security) {
        updateWithMetaData(security);
    }

    /**
     * Includes call to Yahoo Finance using YahooFinanceDirectClient
     *
     * @param security
     */
    void updateWithMetaData(Security security) {
        boolean wasActive = security.isActive();
        // One polite pause per MODULE, not per security: this method makes four
        // separate Yahoo calls, so sleeping once per security would still fire them
        // in bursts of four. Until 2026-08 this path had no delay at all — the price
        // loop was throttled but the metadata loop fired ~2,800 requests back to back,
        // which is the traffic profile that got the account throttled on 2026-06-01
        // and, via the then-destructive setActive(false), silently removed 25 of the
        // 30 OMXS30 companies from the universe.
        setIncomeStatementData(security);
        sleepBetweenFetches();
        setStatisticsData(security);
        sleepBetweenFetches();
        setRecommendationTrend(security);
        sleepBetweenFetches();
        setSectorData(security);
        sleepBetweenFetches();

        Security saved = securityRepository.save(security);
        if (!wasActive && saved.isActive()) {
            // Prices stopped when it was deactivated. Catch up before any strategy runs on it.
            log.info("{} is active again, syncing its prices", saved.getName());
            syncronize(saved.getName());
        }
    }

    private void setStatisticsData(Security security) {
        double pegRatio = 0.0;
        double beta = 0.0;
        double trailingEps = 0.0;
        double forwardEps = 0.0;
        double trailingPe = 0.0;
        double forwardPe = 0.0;

        double forwardPERaw = 0.0;
        double forwardEpsRaw = 0.0;
        double trailingEpsRaw = 0.0;

        long enterpriseValueRaw = 0;
        // Distinguishes "Yahoo actually reported a value" from "the fetch produced
        // nothing". Without this the two are indistinguishable, because a failed call
        // leaves enterpriseValueRaw at its 0 initialiser — see the deactivation guard
        // at the end of this method.
        boolean enterpriseValueKnown = false;

        StatisticsBody moduleStatistics = null;
        try {
            moduleStatistics = yahooFinanceClient.getModuleStatistics(security.getName());
            if (moduleStatistics != null) {
                double pegFromYahoo = extractRaw(moduleStatistics.getPegRatio());
                if (pegFromYahoo != 0.0) {
                    pegRatio = pegFromYahoo;
                } else if (moduleStatistics.getForwardPE() != null && moduleStatistics.getForwardEps() != null) {
                    forwardPERaw = extractRaw(moduleStatistics.getForwardPE());
                    forwardPe = forwardPERaw;
                    forwardEpsRaw = extractRaw(moduleStatistics.getForwardEps());
                    forwardEps = forwardEpsRaw;
                    trailingEpsRaw = extractRaw(moduleStatistics.getTrailingEps());
                    trailingEps = trailingEpsRaw;
                    if (trailingEpsRaw != 0.0) {
                        double oneYearGrowthRate = ((forwardEpsRaw - trailingEpsRaw) / trailingEpsRaw) * 100;
                        if (oneYearGrowthRate != 0.0) {
                            pegRatio = forwardPERaw / oneYearGrowthRate;
                        }
                    }
                }
            }
            // Guarded 2026-12-21: a failed/404 fetch left moduleStatistics null here,
            // throwing an NPE on every call (caught below, but logged as a spurious
            // ERROR on top of the "No statistics" WARN a few lines down).
            if (moduleStatistics != null) {
                beta = extractRaw(moduleStatistics.getBeta());
                trailingEps = extractRaw(moduleStatistics.getTrailingEps());
                trailingPe = extractRaw(moduleStatistics.getTrailingPE());
                if (moduleStatistics.getEnterpriseValue() != null) {
                    FinancialValue enterpriseValue = moduleStatistics.getEnterpriseValue();
                    enterpriseValueRaw  = enterpriseValue.getRaw();
                    enterpriseValueKnown = enterpriseValueRaw != 0;
                }
            }
        } catch (Exception e) {
            log.error("Error in Statistics for:{}, error:{}", security.getName(), e.getMessage());
        }
        // A failed fetch carries no information: keep the stored figures and active flag.
        // Saving zeros would also deactivate the security through its @PreUpdate hook.
        if (moduleStatistics == null) {
            log.warn("No statistics for {} — keeping stored figures", security.getName());
            return;
        }
        // Extract dividend yield from lastDividendValue and trailing price
        double dividendYield = 0.0;
        try {
            if (moduleStatistics != null && moduleStatistics.getLastDividendValue() != null) {
                double divRaw = extractRaw(moduleStatistics.getLastDividendValue());
                if (divRaw > 0 && trailingPe > 0 && trailingEps > 0) {
                    double price = trailingPe * trailingEps;
                    dividendYield = (divRaw / price) * 100.0;
                }
            }
        } catch (Exception e) {
            log.warn("Could not compute dividendYield for {}: {}", security.getName(), e.getMessage());
        }

        security.setPegRatio(pegRatio);
        security.setBeta(beta);
        security.setTrailingEps(trailingEps);
        security.setForwardEps(forwardEps);
        security.setTrailingPe(trailingPe);
        security.setForwardPe(forwardPe);
        if (enterpriseValueKnown) {
            security.setEnterpriseValue(enterpriseValueRaw);
        }
        security.setDividendYield(dividendYield);

        // S2 factor inputs — store only when Yahoo actually returned them (null otherwise,
        // so the multi-factor screen knows to fall back rather than treat 0 as a real value).
        double priceToBook = moduleStatistics != null ? extractRaw(moduleStatistics.getPriceToBook()) : 0.0;
        double debtToEquity = moduleStatistics != null ? extractRaw(moduleStatistics.getDebtToEquity()) : 0.0;
        security.setPriceToBook(priceToBook > 0 ? priceToBook : null);
        security.setDebtToEquity(debtToEquity > 0 ? debtToEquity : null);

        // Activation is decided ONLY on data we actually received.
        //
        // This guard previously ran unconditionally, and enterpriseValueRaw defaults
        // to 0 — so any transient Yahoo failure (rate limit, schema change, timeout)
        // produced 0 < threshold and deactivated the security. Nothing ever set it
        // back, and findByDatabaseAndActive("YAHOO", true) excludes inactive rows from
        // every subsequent sync, so one bad call removed a company permanently.
        // Measured damage before this fix: 311 of 645 inactive securities had
        // enterprise_value 0/NULL (never successfully assessed), 34 of them still had
        // price data from the current month. The universe fell 958 -> 441 in June 2026.
        //
        // Deactivation is now reversible in both directions, so a company that recovers
        // above the threshold rejoins the universe on the next metadata sync.
        if (!enterpriseValueKnown) {
            log.warn("No enterpriseValue returned for {} — leaving active flag unchanged (currently {})",
                    security.getName(), security.isActive());
            return;
        }
        boolean shouldBeActive = enterpriseValueRaw >= enterpriseValueThreshold;
        if (shouldBeActive != security.isActive()) {
            log.info("{}: active {} -> {} (enterpriseValue={}, threshold={})",
                    security.getName(), security.isActive(), shouldBeActive,
                    enterpriseValueRaw, enterpriseValueThreshold);
            security.setActive(shouldBeActive);
        }
    }

    private void setIncomeStatementData(Security security) {
        double yoyGrowth = 0;
        try {
            Body module = yahooFinanceClient.getModuleIncomeStatement(security.getName());
            if (module != null && module.getIncomeStatementHistory() != null) {
                if (module.getIncomeStatementHistory().getIncomeStatementHistory().size() >= 2) {
                    double totalRevenueThisYear = module.getIncomeStatementHistory().getIncomeStatementHistory().get(0).getTotalRevenue().getRaw();
                    double totalRevenueLastYear = module.getIncomeStatementHistory().getIncomeStatementHistory().get(1).getTotalRevenue().getRaw();
                    yoyGrowth = ((totalRevenueThisYear - totalRevenueLastYear) / totalRevenueLastYear) * 100.0;
                }
            };
        } catch (Exception e) {
            log.error("Error in IncomeStatement for:{}", security, e.getMessage());
        }
        security.setYoyGrowth(yoyGrowth);
    }

    private void setRecommendationTrend(Security security) {
        try {
            RecommendationBody moduleRecommendationTrend = yahooFinanceClient.getModuleRecommendationTrend(security.getName());
            if (moduleRecommendationTrend != null && !moduleRecommendationTrend.getTrend().isEmpty()){
                // Replace only once there is something to replace it with.
                recommendationTrendRepository.deleteBySecurity(security);
                moduleRecommendationTrend.getTrend().forEach(trend -> {
                    RecommendationTrend recommendationTrend = RecommendationTrend.builder()
                            .security(security)
                            .period(trend.getPeriod())
                            .strongBuy(trend.getStrongBuy())
                            .buy(trend.getBuy())
                            .hold(trend.getHold())
                            .sell(trend.getSell())
                            .strongSell(trend.getStrongSell())
                            .build();
                    recommendationTrendRepository.save(recommendationTrend);
                });
            }
        } catch (Exception e) {
            // A failed fetch must not abort the rest of the metadata sync.
            log.warn("Recommendation trend failed for {}: {}", security.getName(), e.toString());
        }
    }

    private void setSectorData(Security security) {
        try {
            nu.itark.frosk.rapidapi.yhfinance.model.AssetProfileBody profile =
                    yahooFinanceClient.getModuleAssetProfile(security.getName());
            if (profile != null && profile.getSector() != null && !profile.getSector().isBlank()) {
                security.setSector(profile.getSector());
            }
        } catch (Exception e) {
            log.error("Error in AssetProfile for:{}, error:{}", security.getName(), e.getMessage());
        }
    }

    private static double extractRaw(Object obj) {
        if (obj == null) return 0.0;
        if (obj instanceof Map) {
            Object raw = ((Map<?, ?>) obj).get("raw");
            return (raw instanceof Number) ? ((Number) raw).doubleValue() : 0.0;
        }
        if (obj instanceof Number) return ((Number) obj).doubleValue();
        return 0.0;
    }

    public static double getDoubleFromRaw(Object rawValue) {
        if (rawValue == null) {
            return 0.0; // or Double.NaN, or throw, depending on your needs
        }
        // If it's already a Number, cast and return
        if (rawValue instanceof Number) {
            return ((Number) rawValue).doubleValue();
        }
        // If it's a String, try to parse it
        if (rawValue instanceof String) {
            try {
                return Double.parseDouble((String) rawValue);
            } catch (NumberFormatException e) {
                return 0.0;
            }
        }
        // Handle other unexpected types
        log.warn("Unexpected type for 'raw': " + rawValue.getClass().getSimpleName() + " value: " + rawValue);
        return 0.0;
    }

}
