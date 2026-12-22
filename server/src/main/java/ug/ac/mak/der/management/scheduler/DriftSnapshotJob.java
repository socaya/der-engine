package ug.ac.mak.der.management.scheduler;

import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ug.ac.mak.der.sync.policy.SyncPolicyService;
import org.springframework.beans.factory.annotation.Autowired;

import ug.ac.mak.der.sync.drift.DriftDetectionService;

@DisallowConcurrentExecution
public class DriftSnapshotJob implements Job {

    static final String JOB_NAME = "DRIFT_SNAPSHOT";

    private static final Logger LOG = LoggerFactory.getLogger(DriftSnapshotJob.class);

    @Autowired(required = false) private DriftDetectionService drift;
    @Autowired(required = false) private ScheduledJobRepository runs;
    @Autowired(required = false) private ObjectMapper mapper;
    @Autowired(required = false) private SyncPolicyService policy;

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        final long t0 = System.nanoTime();
        final String trigger = context.getMergedJobDataMap().getString("triggeredBy");
        final String triggeredBy = trigger == null || trigger.isBlank() ? "SCHEDULED" : trigger;
        if (!JobPolicyGate.shouldRun(policy, "DRIFT_SNAPSHOT", triggeredBy)) {
            return;
        }
        final Long runId = runs == null ? null : runs.insertStart(JOB_NAME, triggeredBy);
        try {
            final var report = drift.recordLatestDelta("SCHEDULED");
            final long duration = (System.nanoTime() - t0) / 1_000_000L;
            if (runs != null) {
                runs.markSuccess(runId, duration, write(Map.of(
                        "snapshotFrom", report.snapshotFrom(),
                        "snapshotTo", report.snapshotTo())));
            }
        } catch (Exception ex) {
            LOG.warn("DriftSnapshotJob failed: {}", ex.getMessage());
            final long duration = (System.nanoTime() - t0) / 1_000_000L;
            if (runs != null) {
                runs.markFailure(runId, duration, write(Map.of(
                        "error", ex.getClass().getSimpleName(),
                        "message", String.valueOf(ex.getMessage()))));
            }
            throw new JobExecutionException(ex);
        }
    }

    private String write(final Object o) {
        if (mapper == null) {
            return "{}";
        }
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
