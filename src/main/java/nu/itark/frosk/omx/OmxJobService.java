package nu.itark.frosk.omx;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Runs one long job at a time in the background and remembers how it went. */
@Service
@Slf4j
public class OmxJobService {

    public record Status(String name, boolean running, int done, int total, int failed,
                         String current, String message, String startedAt, String finishedAt) {
    }

    /** Written by the worker thread, read by the web thread. */
    public static class Progress {
        private volatile int done, total, failed;
        private volatile String current;

        public void total(int t) {
            total = t;
            done = 0;
        }

        public void step(String what) {
            done++;
            current = what;
        }

        public void failed(String what) {
            failed++;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "omx-job");
        t.setDaemon(true);
        return t;
    });

    private volatile String name;
    private volatile boolean running;
    private volatile String message;
    private volatile Instant startedAt, finishedAt;
    private volatile Progress progress = new Progress();

    /** Returns false when another job is already running. */
    public synchronized boolean start(String jobName, Consumer<Progress> job) {
        if (running) return false;
        running = true;
        name = jobName;
        message = null;
        startedAt = Instant.now();
        finishedAt = null;
        Progress p = new Progress();
        progress = p;
        executor.submit(() -> {
            try {
                job.accept(p);
                message = "Klart";
            } catch (Throwable e) {
                log.error("OMX job {} failed", jobName, e);
                message = "Fel: " + e.getMessage();
            } finally {
                finishedAt = Instant.now();
                running = false;
            }
        });
        return true;
    }

    public Status status() {
        Progress p = progress;
        return new Status(name, running, p.done, p.total, p.failed, p.current, message,
                startedAt == null ? null : startedAt.toString(),
                finishedAt == null ? null : finishedAt.toString());
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
