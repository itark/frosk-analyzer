package nu.itark.frosk.omx;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/** Endpoints behind the OMX pages in frosk-dashboard. */
@RestController
@RequestMapping("/omx")
public class OmxController {

    @Autowired
    private OmxDataService data;
    @Autowired
    private OmxAnalysisService analysis;
    @Autowired
    private OmxJobService jobs;
    @Autowired
    private StrategyCoreService strategyCore;

    @GetMapping("/coverage")
    public Map<String, Object> coverage() {
        return data.coverage();
    }

    @GetMapping("/jobs")
    public OmxJobService.Status jobStatus() {
        return jobs.status();
    }

    /** job: backup, backfill, snapshot, resync or daily. */
    @PostMapping("/jobs/{job}")
    public ResponseEntity<Map<String, String>> start(@PathVariable("job") String job) {
        if ("backfill".equals(job) && !data.hasRecentBackup()) {
            return reply(HttpStatus.CONFLICT, "Säkerhetskopiera först (kopian får vara högst 7 dagar gammal).");
        }
        boolean started;
        switch (job) {
            case "backup" -> started = jobs.start(job, p -> {
                p.total(1);
                p.step(data.backup());
            });
            case "backfill" -> started = jobs.start(job, p -> {
                data.backfill(p);
                analysis.logForecast();
            });
            case "snapshot" -> started = jobs.start(job, data::snapshot);
            case "resync" -> started = jobs.start(job, data::resyncMissing);
            case "daily" -> started = jobs.start(job, p -> {
                data.syncRecent(p);
                data.snapshot(p);
                analysis.logForecast();
            });
            default -> {
                return reply(HttpStatus.NOT_FOUND, "Okänt jobb");
            }
        }
        return started ? reply(HttpStatus.ACCEPTED, "Startat")
                : reply(HttpStatus.CONFLICT, "Ett annat jobb körs redan.");
    }

    /** From the start of the locked rules, or from another day with {@code from=2026-05-21}. */
    @GetMapping("/performance")
    public OmxAnalysisService.PerformanceReport performance(
            @RequestParam(value = "courtage", defaultValue = "0.1") double courtage,
            @RequestParam(value = "slots", defaultValue = "10") int slots,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        return analysis.performance(courtage, slots, from);
    }

    /** Every daily strategy's trades against the core benchmark; courtage in percent per side. */
    @GetMapping("/strategies-vs-core")
    public StrategyCoreService.Report strategiesVsCore(
            @RequestParam(value = "courtage", defaultValue = "0.15") double courtage) {
        return strategyCore.compare(courtage);
    }

    @GetMapping("/forecast")
    public OmxAnalysisService.ForecastReport forecast(
            @RequestParam(value = "targetVol", defaultValue = "12") double targetVol) {
        return analysis.forecast(targetVol);
    }

    @GetMapping("/ranking")
    public OmxAnalysisService.RankingReport ranking(
            @RequestParam(value = "value", defaultValue = "25") double value,
            @RequestParam(value = "quality", defaultValue = "25") double quality,
            @RequestParam(value = "debt", defaultValue = "25") double debt,
            @RequestParam(value = "momentum", defaultValue = "25") double momentum,
            @RequestParam(value = "top", defaultValue = "20") int top) {
        return analysis.ranking(new OmxAnalysisService.Weights(value, quality, debt, momentum), top);
    }

    @PostMapping("/ranking")
    public ResponseEntity<Map<String, String>> saveRanking(
            @RequestParam("value") double value, @RequestParam("quality") double quality,
            @RequestParam("debt") double debt, @RequestParam("momentum") double momentum) {
        boolean saved = analysis.saveRanking(new OmxAnalysisService.Weights(value, quality, debt, momentum));
        return saved ? reply(HttpStatus.CREATED, "Sparad")
                : reply(HttpStatus.CONFLICT, "Månaden har redan en rankning, eller så saknas data.");
    }

    private static ResponseEntity<Map<String, String>> reply(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
