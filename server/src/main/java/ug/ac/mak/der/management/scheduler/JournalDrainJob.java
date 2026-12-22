package ug.ac.mak.der.management.scheduler;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import ug.ac.mak.der.workflows.journal.JournalWorker;

/** Phase 04: Quartz job that drives the journal worker (ADR-0010). */
@DisallowConcurrentExecution
public class JournalDrainJob implements Job {

    public static final String JOB_NAME = "JOURNAL_WORKER_DRAIN";

    private static final Logger LOG = LoggerFactory.getLogger(JournalDrainJob.class);

    @Autowired(required = false) private JournalWorker worker;
    @Autowired(required = false) private ScheduledJobRepository runs;
    @Autowired(required = false) private ObjectMapper mapper;

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        final long t0 = System.nanoTime();
        final String trigger = context.getMergedJobDataMap().getString("triggeredBy");
        final String triggeredBy = trigger == null || trigger.isBlank() ? "SCHEDULED" : trigger;
        final boolean manualTrigger = !"SCHEDULED".equalsIgnoreCase(triggeredBy);
        final Long runId = (runs == null || !manualTrigger) ? null : runs.insertStart(JOB_NAME, triggeredBy);
        try {
            final JournalWorker.DrainOutcome out = worker.drainBatch(manualTrigger);
            final long duration = (System.nanoTime() - t0) / 1_000_000L;
            // Controlled Synchronisation: avoid cluttering sync history with
            // empty 0-picked scheduled ticks; always record manual runs or
            // scheduled runs that actually processed work.
            if (runs != null && (manualTrigger || out.picked() > 0)) {
                final Long effectiveRunId = runId != null ? runId : runs.insertStart(JOB_NAME, triggeredBy);
                final Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("picked", out.picked());
                detail.put("accepted", out.accepted());
                detail.put("rejected", out.rejected());
                detail.put("retryable", out.retryable());
                detail.put("conflicts", out.conflicts());
                if (out.byType() != null && !out.byType().isEmpty()) {
                    detail.put("byType", out.byType());
                }
                if (out.operationIds() != null && !out.operationIds().isEmpty()) {
                    detail.put("operationIds", out.operationIds());
                }
                runs.markSuccess(effectiveRunId, duration, write(detail));
            }
        } catch (Exception ex) {
            LOG.warn("JournalDrainJob failed: {}", ex.getMessage());
            final long duration = (System.nanoTime() - t0) / 1_000_000L;
            if (runs != null) {
                final Long effectiveRunId = runId != null ? runId : runs.insertStart(JOB_NAME, triggeredBy);
                runs.markFailure(effectiveRunId, duration, write(Map.of(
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
