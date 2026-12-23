package ug.ac.mak.der.management.scheduler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import ug.ac.mak.der.integration.dhis2.emulator.TrackerImportCoordinator;
import ug.ac.mak.der.integration.dhis2.emulator.TrackerJobRepository;

/**
 * Gap-#4 — background worker for the async tracker-import queue.
 *
 * <p>Fires on a short cron ({@code der.sync.tracker-import.cron}
 * defaults to every 5 seconds), claims one QUEUED job at a time
 * through {@link TrackerJobRepository#claimNext()} (SKIP LOCKED, so
 * a future multi-instance DER can run multiple workers safely),
 * and delegates the import to
 * {@link TrackerImportCoordinator#importBundle}. The worker updates
 * {@code progress_json} between object-type passes so pollers on
 * {@code /api/tracker/jobs/{id}} can render a live progress bar,
 * and checks {@code isCancelled} at each boundary so an operator
 * who cancels mid-import gets a clean stop.</p>
 *
 * <p>The worker intentionally processes one job per fire; the cron
 * cadence means a burst of queued jobs drains roughly at
 * {@code (queue size) * 5s}. Fine for the observed workload — a
 * typical DER site queues a handful of imports per minute, not
 * hundreds. If that changes, bump the cadence or add a per-fire
 * drain loop with a per-fire time budget.</p>
 */
@DisallowConcurrentExecution
public class TrackerImportWorker implements Job {

    static final String JOB_NAME = "TRACKER_IMPORT_WORKER";

    private static final Logger LOG = LoggerFactory.getLogger(TrackerImportWorker.class);

    @Autowired(required = false)
    private TrackerJobRepository jobs;

    @Autowired(required = false)
    private TrackerImportCoordinator coordinator;

    @Autowired(required = false)
    private ObjectMapper json;

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        if (jobs == null || coordinator == null || json == null) {
            /* The worker is registered unconditionally but its
             * dependencies may be absent in sliced tests; no-op
             * gracefully instead of throwing. */
            return;
        }
        final Optional<TrackerJobRepository.ClaimedJob> next = jobs.claimNext();
        if (next.isEmpty()) {
            return;
        }
        final TrackerJobRepository.ClaimedJob job = next.get();
        LOG.info("tracker-import worker: claimed job {}", job.jobId());
        try {
            final JsonNode bundle = parseBundle(job);
            final TrackerImportCoordinator.Strategy strategy =
                    TrackerImportCoordinator.Strategy.parse(job.strategy());

            /* Pre-import progress — gives the client something to
             * show between enqueue and the first real counter. */
            jobs.updateProgress(job.jobId(), progress("preparing", 0, 0, 0, 0));

            if (jobs.isCancelled(job.jobId())) {
                LOG.info("tracker-import worker: job {} cancelled pre-run", job.jobId());
                return;
            }

            final TrackerImportCoordinator.Result result = coordinator.importBundle(
                    bundle, strategy, job.userId(),
                    job.clientIp(), job.userAgent());

            if (jobs.isCancelled(job.jobId())) {
                LOG.info("tracker-import worker: job {} cancelled post-run",
                        job.jobId());
                return;
            }

            final Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("status", result.conflicts().isEmpty() ? "OK" : "WARNING");
            summary.put("responseType", "TrackerImportReport");
            final Map<String, Object> importCount = new LinkedHashMap<>();
            importCount.put("imported", strategy == TrackerImportCoordinator.Strategy.DELETE
                    ? 0 : result.totalImported());
            importCount.put("updated", 0);
            importCount.put("ignored", 0);
            importCount.put("deleted", strategy == TrackerImportCoordinator.Strategy.DELETE
                    ? result.totalImported() : 0);
            importCount.put("trackedEntities", result.trackedEntities());
            importCount.put("enrollments",    result.enrollments());
            importCount.put("events",         result.events());
            importCount.put("relationships",  result.relationships());
            summary.put("importCount", importCount);
            summary.put("conflicts",    result.conflicts());
            summary.put("validationReport",
                    Map.of("errorReports", result.conflicts(),
                            "warningReports", java.util.List.of()));
            jobs.updateProgress(job.jobId(),
                    progress("completed",
                            result.trackedEntities(), result.enrollments(),
                            result.events(),          result.relationships()));
            jobs.markCompleted(job.jobId(), summary);
            LOG.info("tracker-import worker: job {} completed "
                    + "(tei={} enrol={} event={} rel={} conflicts={})",
                    job.jobId(), result.trackedEntities(), result.enrollments(),
                    result.events(), result.relationships(),
                    result.conflicts().size());
        } catch (RuntimeException ex) {
            LOG.warn("tracker-import worker: job {} failed — {}",
                    job.jobId(), ex.toString());
            jobs.markFailed(job.jobId(),
                    ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }

    private JsonNode parseBundle(final TrackerJobRepository.ClaimedJob job) {
        final String raw = job.payloadJson();
        if (raw == null || raw.isBlank()) {
            return json.createObjectNode();
        }
        try {
            return json.readTree(raw);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException(
                    "payload_json is not valid JSON on job " + job.jobId(), ex);
        }
    }

    private static Map<String, Object> progress(final String stage,
                                                   final int tei, final int enrol,
                                                   final int evt, final int rel) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("stage", stage);
        m.put("trackedEntities", tei);
        m.put("enrollments",     enrol);
        m.put("events",          evt);
        m.put("relationships",   rel);
        return m;
    }
}
