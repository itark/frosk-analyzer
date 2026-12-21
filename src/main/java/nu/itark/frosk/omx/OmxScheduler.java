package nu.itark.frosk.omx;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Weekday evening run: new prices, today's fundamentals, the volatility forecast and,
 * once a month, the ranking. Does nothing until the history has been backfilled.
 */
@Component
@Slf4j
public class OmxScheduler {

    @Autowired
    private OmxStore store;
    @Autowired
    private OmxDataService data;
    @Autowired
    private OmxAnalysisService analysis;
    @Autowired
    private OmxJobService jobs;

    @Value("${omx.daily.enabled:false}")
    private boolean enabled;

    @Scheduled(cron = "${omx.daily.cron:0 15 19 * * MON-FRI}")
    public void daily() {
        if (!enabled || store.barSymbols().isEmpty()) return;
        boolean started = jobs.start("daily", p -> {
            data.syncRecent(p);
            data.snapshot(p);
            analysis.logForecast();
            analysis.saveRanking(new OmxAnalysisService.Weights(25, 25, 25, 25));
        });
        if (!started) log.warn("OMX daily run skipped: another job is running");
    }
}
