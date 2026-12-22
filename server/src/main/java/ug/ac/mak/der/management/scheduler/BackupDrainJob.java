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

import ug.ac.mak.der.workflows.backup.BackupWorker;
import ug.ac.mak.der.workflows.backup.RestoreWorker;

/** Phase 07 (ADR-0012): drains backup + restore worklists. */
@DisallowConcurrentExecution
public class BackupDrainJob implements Job {

    public static final String JOB_NAME = "BACKUP_RESTORE_DRAIN";

    private static final Logger LOG = LoggerFactory.getLogger(BackupDrainJob.class);

    @Autowired(required = false) private BackupWorker backup;
    @Autowired(required = false) private RestoreWorker restore;
    @Autowired(required = false) private ScheduledJobRepository runs;
    @Autowired(required = false) private ObjectMapper mapper;
    @Autowired(required = false) private SyncPolicyService policy;

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        final long t0 = System.nanoTime();
        /* context is non-null in production (Quartz always supplies one),
         * but a few tests invoke execute(null) or supply a mock whose
         * data map is null to assert the null-worker branches without
         * a Quartz fixture. */
        final org.quartz.JobDataMap data = context == null
                ? null : context.getMergedJobDataMap();
        final String trigger = data == null ? null : data.getString("triggeredBy");
        final String triggeredBy = trigger == null || trigger.isBlank() ? "SCHEDULED" : trigger;
        if (!JobPolicyGate.shouldRun(policy, "BACKUP_DRAIN", triggeredBy)) {
            return;
        }
        final Long runId = runs == null ? null : runs.insertStart(JOB_NAME, triggeredBy);
        try {
            final int b = backup == null ? 0 : backup.drain();
            final int r = restore == null ? 0 : restore.drain();
            if (runs != null) {
                final long duration = (System.nanoTime() - t0) / 1_000_000L;
                runs.markSuccess(runId, duration, write(Map.of(
                        "backupsProcessed", b,
                        "restoresProcessed", r)));
            }
        } catch (Exception ex) {
            LOG.warn("BackupDrainJob failed: {}", ex.getMessage());
            if (runs != null) {
                final long duration = (System.nanoTime() - t0) / 1_000_000L;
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
