package nu.itark.frosk.omx;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.dataset.YAHOODataManager;
import nu.itark.frosk.dataset.YahooFinanceDirectClient;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.repo.SecurityRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Fetches what the OMX pages need from Yahoo into their own tables. */
@Service
@Slf4j
public class OmxDataService {

    public static final String INDEX = "^OMX";
    public static final String BENCHMARK = "XACT-SVERIGE.ST";
    private static final List<String> REFERENCE = List.of(INDEX, BENCHMARK, "XACT-OMXS30.ST");
    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");

    @Autowired
    private OmxStore store;
    @Autowired
    private YahooFinanceDirectClient yahoo;
    @Autowired
    private YAHOODataManager yahooDataManager;
    @Autowired
    private SecurityRepository securityRepository;

    @Value("${omx.history.from:2015-01-01}")
    private String stockHistoryFrom;

    @Value("${omx.backup.dir:${user.home}/itark/backup}")
    private String backupDir;

    @Value("${yahoo.fetch.delay.ms:300}")
    private long delayMs;

    // ── Backup ──────────────────────────────────────────────────────────

    public String backup() {
        File dir = new File(backupDir);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("Cannot create " + dir);
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        File target = new File(dir, "frosk-" + stamp + ".zip");
        // Written under another name, so an unfinished copy never counts as a backup.
        File part = new File(dir, target.getName() + ".part");
        store.backupTo(part.getAbsolutePath());
        if (!part.renameTo(target)) {
            throw new IllegalStateException("Cannot rename " + part.getName());
        }
        return target.getName();
    }

    /** Time of the newest backup, or null if there is none. */
    public Instant latestBackup() {
        File[] files = new File(backupDir).listFiles((d, n) -> n.startsWith("frosk-") && n.endsWith(".zip"));
        if (files == null) return null;
        return Arrays.stream(files).map(f -> Instant.ofEpochMilli(f.lastModified()))
                .max(Comparator.naturalOrder()).orElse(null);
    }

    public boolean hasRecentBackup() {
        Instant latest = latestBackup();
        return latest != null && latest.isAfter(Instant.now().minus(Duration.ofDays(7)));
    }

    // ── Price history ───────────────────────────────────────────────────

    /** Full history for the reference series and every active Swedish stock. */
    public void backfill(OmxJobService.Progress progress) {
        Set<String> wanted = new LinkedHashSet<>(REFERENCE);
        wanted.addAll(store.universe());
        // Performance needs prices for everything ever held, also companies no longer active.
        wanted.addAll(store.heldSymbols());
        List<String> symbols = new ArrayList<>(wanted);
        progress.total(symbols.size());
        LocalDate stocksFrom = LocalDate.parse(stockHistoryFrom);
        for (String symbol : symbols) {
            LocalDate from = REFERENCE.contains(symbol) ? LocalDate.of(2000, 1, 1) : stocksFrom;
            List<OmxMath.Bar> bars = yahoo.getDailyHistory(symbol, from);
            if (bars.isEmpty()) {
                progress.failed(symbol);
            } else {
                store.replaceBars(symbol, bars);
            }
            progress.step(symbol);
            pause();
        }
    }

    /** Adds the latest days; refetches a symbol in full when its adjusted history has been rescaled. */
    public void syncRecent(OmxJobService.Progress progress) {
        Set<String> stored = new LinkedHashSet<>(store.barSymbols());
        if (stored.isEmpty()) return;
        Set<String> wanted = new LinkedHashSet<>(stored);
        wanted.addAll(store.universe());
        wanted.addAll(store.heldSymbols());
        List<String> symbols = new ArrayList<>(wanted);
        progress.total(symbols.size());
        for (String symbol : symbols) {
            NavigableMap<LocalDate, Double> known = store.adjustedCloses(symbol);
            LocalDate fullFrom = REFERENCE.contains(symbol) ? LocalDate.of(2000, 1, 1)
                    : LocalDate.parse(stockHistoryFrom);
            LocalDate from = known.isEmpty() ? fullFrom : known.lastKey().minusDays(14);
            List<OmxMath.Bar> bars = yahoo.getDailyHistory(symbol, from);
            if (bars.isEmpty()) {
                progress.failed(symbol);
            } else if (known.isEmpty()) {
                store.replaceBars(symbol, bars);
            } else if (rescaled(known, bars)) {
                pause();
                List<OmxMath.Bar> full = yahoo.getDailyHistory(symbol, fullFrom);
                if (!full.isEmpty()) store.replaceBars(symbol, full);
            } else {
                store.mergeBars(symbol, bars);
            }
            progress.step(symbol);
            pause();
        }
    }

    private boolean rescaled(NavigableMap<LocalDate, Double> known, List<OmxMath.Bar> fresh) {
        for (OmxMath.Bar b : fresh) {
            Double old = known.get(b.date());
            if (old != null && !b.date().equals(known.lastKey()) && old > 0) {
                return Math.abs(b.adjClose() / old - 1) > 0.001;
            }
        }
        return false;
    }

    // ── Fundamentals ────────────────────────────────────────────────────

    public void snapshot(OmxJobService.Progress progress) {
        List<String> symbols = store.universe();
        progress.total(symbols.size());
        LocalDate today = LocalDate.now(STOCKHOLM);
        for (String symbol : symbols) {
            try {
                OmxStore.Snapshot s = fetchSnapshot(symbol, today);
                if (s == null) progress.failed(symbol);
                else store.saveSnapshot(s);
            } catch (Exception e) {
                log.warn("Fundamental snapshot failed for {}: {}", symbol, e.toString());
                progress.failed(symbol);
            }
            progress.step(symbol);
            pause();
        }
    }

    private OmxStore.Snapshot fetchSnapshot(String symbol, LocalDate today) {
        JsonNode q = yahoo.getQuoteSummary(symbol,
                "price,summaryDetail,defaultKeyStatistics,recommendationTrend");
        pause();
        JsonNode series = yahoo.getFundamentalsTimeseries(symbol,
                "trailingNetIncome,quarterlyStockholdersEquity,quarterlyTotalDebt");
        if (q == null && series == null) return null;

        Reported income = latest(series, "trailingNetIncome");
        Reported equity = latest(series, "quarterlyStockholdersEquity");
        Reported debt = latest(series, "quarterlyTotalDebt");

        JsonNode summary = q == null ? null : q.path("summaryDetail");
        JsonNode stats = q == null ? null : q.path("defaultKeyStatistics");
        JsonNode price = q == null ? null : q.path("price");
        JsonNode rec = q == null ? null : q.path("recommendationTrend").path("trend").path(0);

        return new OmxStore.Snapshot(symbol, today,
                raw(price, "regularMarketPrice"),
                raw(summary, "trailingPE"),
                raw(stats, "trailingEps"),
                raw(stats, "priceToBook"),
                income.value, equity.value, debt.value,
                equity.periodEnd,
                count(rec, "strongBuy"), count(rec, "buy"), count(rec, "hold"),
                count(rec, "sell"), count(rec, "strongSell"));
    }

    private record Reported(Double value, LocalDate periodEnd) {
    }

    private static Reported latest(JsonNode series, String type) {
        Reported best = new Reported(null, null);
        if (series == null) return best;
        for (JsonNode result : series.path("timeseries").path("result")) {
            for (JsonNode row : result.path(type)) {
                String date = row.path("asOfDate").asText(null);
                JsonNode value = row.path("reportedValue").path("raw");
                if (date == null || !value.isNumber()) continue;
                LocalDate end = LocalDate.parse(date);
                if (best.periodEnd == null || end.isAfter(best.periodEnd)) {
                    best = new Reported(value.asDouble(), end);
                }
            }
        }
        return best;
    }

    private static Double raw(JsonNode module, String field) {
        if (module == null) return null;
        JsonNode v = module.path(field);
        if (v.isNumber()) return v.asDouble();
        JsonNode r = v.path("raw");
        return r.isNumber() ? r.asDouble() : null;
    }

    private static Integer count(JsonNode trend, String field) {
        return trend != null && trend.path(field).isNumber() ? trend.path(field).asInt() : null;
    }

    // ── Repair ──────────────────────────────────────────────────────────

    /** Runs the ordinary metadata sync again for companies whose figures are missing. */
    public void resyncMissing(OmxJobService.Progress progress) {
        List<Security> missing = new ArrayList<>();
        for (String name : store.universe()) {
            Security s = securityRepository.findByName(name);
            if (s != null && isBlank(s)) missing.add(s);
        }
        progress.total(missing.size());
        for (Security s : missing) {
            try {
                yahooDataManager.updateSecurityMetaData(s);
            } catch (Exception e) {
                log.warn("Metadata resync failed for {}: {}", s.getName(), e.toString());
                progress.failed(s.getName());
            }
            progress.step(s.getName());
        }
    }

    private static boolean isBlank(Security s) {
        return isZero(s.getTrailingPe()) || (isZero(s.getBeta()) && isZero(s.getTrailingEps()));
    }

    private static boolean isZero(Double d) {
        return d == null || d == 0.0;
    }

    // ── Coverage ────────────────────────────────────────────────────────

    public Map<String, Object> coverage() {
        String st = "database = 'YAHOO' AND active = TRUE AND name LIKE '%.ST'";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("securities", store.one("SELECT COUNT(*) AS total, COUNT(CASE WHEN active THEN 1 END) AS active "
                + "FROM security WHERE database = 'YAHOO' AND name LIKE '%.ST'"));
        out.put("fundamentals", store.one("SELECT COUNT(*) AS active, "
                + "COUNT(CASE WHEN trailing_pe <> 0 THEN 1 END) AS trailing_pe, "
                + "COUNT(CASE WHEN trailing_eps <> 0 THEN 1 END) AS trailing_eps, "
                + "COUNT(CASE WHEN beta <> 0 THEN 1 END) AS beta, "
                + "COUNT(price_to_book) AS price_to_book, COUNT(debt_to_equity) AS debt_to_equity "
                + "FROM security WHERE " + st));
        out.put("strategyPrices", store.one("SELECT MIN(p.timestamp) AS first_bar, MAX(p.timestamp) AS last_bar "
                + "FROM security_price p JOIN security s ON s.id = p.security_id WHERE s.name LIKE '%.ST'"));
        out.put("history", store.one("SELECT COUNT(DISTINCT symbol) AS symbols, COUNT(*) AS bar_rows, "
                + "MIN(bar_date) AS first_bar, MAX(bar_date) AS last_bar FROM omx_daily_bar"));
        out.put("snapshots", store.one("SELECT COUNT(DISTINCT symbol) AS symbols, "
                + "COUNT(DISTINCT captured_on) AS days, MAX(captured_on) AS last_day FROM omx_fundamental_snapshot"));
        Instant backup = latestBackup();
        out.put("latestBackup", backup == null ? null : backup.toString());
        out.put("backupRecent", hasRecentBackup());
        return out;
    }

    private void pause() {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
