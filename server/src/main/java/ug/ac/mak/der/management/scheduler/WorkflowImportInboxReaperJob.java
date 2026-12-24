package ug.ac.mak.der.management.scheduler;

import java.time.Duration;
import java.time.Instant;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Post-Phase-6 P2P hardening -- stale-drain for the workflow-import
 * inbox.
 *
 * <p>P2P handoff lands incoming workflow docs in
 * {@code workflow_import_inbox} with status {@code PENDING}, awaiting
 * operator review. If the originator device goes dark (revoked,
 * redeployed, battery dead) the entry would sit PENDING indefinitely
 * and clutter the operator's inbox forever. This job scans the index
 * {@code ix_workflow_import_inbox_pending_age} on a slow cadence and
 * flips PENDING rows older than {@code der.sync.inbox-reaper.cutoff-hours}
 * (default 72h) to {@code STALE} so the UI can show them in a separate
 * "aged out" bucket.</p>
 */
@DisallowConcurrentExecution
public class WorkflowImportInboxReaperJob implements Job {

    public static final String JOB_NAME = "WORKFLOW_IMPORT_INBOX_REAPER";

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowImportInboxReaperJob.class);

    @Autowired(required = false)
    private JdbcTemplate jdbc;

    @Value("${der.sync.inbox-reaper.cutoff-hours:72}")
    private int cutoffHours;

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        if (jdbc == null) {
            return;
        }
        final int hours = Math.max(1, cutoffHours);
        final Instant cutoff = Instant.now().minus(Duration.ofHours(hours));
        try {
            final int marked = jdbc.update(
                    "UPDATE der.workflow_import_inbox "
                            + "SET status = 'STALE', "
                            + "    decided_at = now(), "
                            + "    decision_note = ? "
                            + "WHERE status = 'PENDING' "
                            + "  AND received_at < ?",
                    "aged past " + hours + "h cutoff; originator device did not reclaim",
                    java.sql.Timestamp.from(cutoff));
            if (marked > 0) {
                LOG.info("workflow-import-inbox reaper: aged {} PENDING row(s) to STALE "
                        + "(cutoff = {}h / {})", marked, hours, cutoff);
            }
        } catch (RuntimeException ex) {
            LOG.warn("workflow-import-inbox reaper failed: {}", ex.toString());
        }
    }
}
