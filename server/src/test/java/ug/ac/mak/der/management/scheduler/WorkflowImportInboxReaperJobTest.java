package ug.ac.mak.der.management.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.quartz.JobExecutionContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** Post-Phase-6 P2P hardening -- reaper marks PENDING inbox rows older
 *  than the configured cutoff as STALE. */
class WorkflowImportInboxReaperJobTest {

    @Test
    void marksAgedPendingRowsAsStale() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), anyString(), any())).thenReturn(3);

        final WorkflowImportInboxReaperJob job = new WorkflowImportInboxReaperJob();
        inject(job, "jdbc", jdbc);
        inject(job, "cutoffHours", 72);

        job.execute(mock(JobExecutionContext.class));

        final ArgumentCaptor<String> note = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(contains("UPDATE der.workflow_import_inbox"),
                note.capture(), any());
        assertThat(note.getValue()).contains("72h cutoff");
    }

    @Test
    void clampsCutoffFloorToOneHour() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), anyString(), any())).thenReturn(0);

        final WorkflowImportInboxReaperJob job = new WorkflowImportInboxReaperJob();
        inject(job, "jdbc", jdbc);
        inject(job, "cutoffHours", 0);

        job.execute(mock(JobExecutionContext.class));

        final ArgumentCaptor<String> note = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), note.capture(), any());
        assertThat(note.getValue()).contains("1h cutoff");
    }

    @Test
    void jdbcAbsentIsNoOp() throws Exception {
        final WorkflowImportInboxReaperJob job = new WorkflowImportInboxReaperJob();
        // jdbc remains null; execute must not throw
        job.execute(mock(JobExecutionContext.class));
    }

    @Test
    void jdbcExceptionDoesNotPropagate() throws Exception {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doThrow(new RuntimeException("db wedged"))
                .when(jdbc).update(anyString(), anyString(), any());

        final WorkflowImportInboxReaperJob job = new WorkflowImportInboxReaperJob();
        inject(job, "jdbc", jdbc);
        inject(job, "cutoffHours", 12);

        // Must not throw -- the job swallows + logs.
        job.execute(mock(JobExecutionContext.class));
    }

    private static void inject(final Object target, final String field, final Object value)
            throws Exception {
        final Field f = WorkflowImportInboxReaperJob.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }
}
