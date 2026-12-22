package ug.ac.mak.der.management.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;

import ug.ac.mak.der.integration.dhis2.emulator.TrackerImportCoordinator;
import ug.ac.mak.der.integration.dhis2.emulator.TrackerJobRepository;

/**
 * Gap-#4 — unit tests for the Quartz worker that drains
 * {@code der.tracker_job} QUEUED rows.
 */
class TrackerImportWorkerTest {

    private TrackerJobRepository jobs;
    private TrackerImportCoordinator coord;
    private ObjectMapper mapper;
    private TrackerImportWorker worker;

    @BeforeEach
    void setUp() throws Exception {
        jobs = mock(TrackerJobRepository.class);
        coord = mock(TrackerImportCoordinator.class);
        mapper = new ObjectMapper();
        worker = new TrackerImportWorker();
        set(worker, "jobs", jobs);
        set(worker, "coordinator", coord);
        set(worker, "json", mapper);
    }

    private void set(final Object target, final String name, final Object value)
            throws Exception {
        final Field f = TrackerImportWorker.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    void noOpsWhenQueueEmpty() throws Exception {
        when(jobs.claimNext()).thenReturn(Optional.empty());
        worker.execute(mock(JobExecutionContext.class));
        verify(jobs, never()).markCompleted(any(), any());
        verify(jobs, never()).markFailed(any(), anyString());
    }

    @Test
    void importsClaimedJobAndMarksCompleted() throws Exception {
        final UUID id = UUID.randomUUID();
        final UUID user = UUID.randomUUID();
        when(jobs.claimNext()).thenReturn(Optional.of(new TrackerJobRepository.ClaimedJob(
                id, user, "{\"events\":[]}", "CREATE_AND_UPDATE",
                "10.0.0.1", "ua/1.0")));
        when(jobs.isCancelled(id)).thenReturn(false);
        when(coord.importBundle(any(), any(), eq(user), eq("10.0.0.1"), eq("ua/1.0")))
                .thenReturn(new TrackerImportCoordinator.Result(1, 2, 3, 4, List.of()));

        worker.execute(mock(JobExecutionContext.class));

        verify(coord).importBundle(any(), eq(TrackerImportCoordinator.Strategy.CREATE_AND_UPDATE),
                eq(user), eq("10.0.0.1"), eq("ua/1.0"));
        verify(jobs).markCompleted(eq(id), any());
        verify(jobs, never()).markFailed(any(), anyString());
    }

    @Test
    void stopsBeforeImportWhenCancelled() throws Exception {
        final UUID id = UUID.randomUUID();
        when(jobs.claimNext()).thenReturn(Optional.of(new TrackerJobRepository.ClaimedJob(
                id, UUID.randomUUID(), "{}", "CREATE_AND_UPDATE", null, null)));
        when(jobs.isCancelled(id)).thenReturn(true);

        worker.execute(mock(JobExecutionContext.class));

        verify(coord, never()).importBundle(any(), any(), any(), any(), any());
        verify(jobs, never()).markCompleted(any(), any());
        verify(jobs, never()).markFailed(any(), anyString());
    }

    @Test
    void skipsMarkCompleteWhenCancelledAfterImport() throws Exception {
        final UUID id = UUID.randomUUID();
        when(jobs.claimNext()).thenReturn(Optional.of(new TrackerJobRepository.ClaimedJob(
                id, UUID.randomUUID(), "{}", "CREATE_AND_UPDATE", null, null)));
        /* Not cancelled pre-run, cancelled by the time the import
         * returns — mid-flight operator cancel. */
        when(jobs.isCancelled(id)).thenReturn(false, true);
        when(coord.importBundle(any(), any(), any(), any(), any()))
                .thenReturn(new TrackerImportCoordinator.Result(0, 0, 0, 0, List.of()));

        worker.execute(mock(JobExecutionContext.class));

        verify(coord).importBundle(any(), any(), any(), any(), any());
        verify(jobs, never()).markCompleted(any(), any());
    }

    @Test
    void markFailedOnException() throws Exception {
        final UUID id = UUID.randomUUID();
        when(jobs.claimNext()).thenReturn(Optional.of(new TrackerJobRepository.ClaimedJob(
                id, UUID.randomUUID(), "{}", "CREATE_AND_UPDATE", null, null)));
        when(jobs.isCancelled(id)).thenReturn(false);
        doThrow(new IllegalStateException("boom"))
                .when(coord).importBundle(any(), any(), any(), any(), any());

        worker.execute(mock(JobExecutionContext.class));

        verify(jobs).markFailed(eq(id),
                org.mockito.ArgumentMatchers.contains("boom"));
        verify(jobs, never()).markCompleted(any(), any());
    }

    @Test
    void invalidPayloadJsonMarksFailed() throws Exception {
        final UUID id = UUID.randomUUID();
        when(jobs.claimNext()).thenReturn(Optional.of(new TrackerJobRepository.ClaimedJob(
                id, UUID.randomUUID(), "not-json", "CREATE_AND_UPDATE", null, null)));

        worker.execute(mock(JobExecutionContext.class));

        verify(jobs).markFailed(eq(id), anyString());
        verify(coord, never()).importBundle(any(), any(), any(), any(), any());
    }

    @Test
    void noOpWhenDependenciesAbsent() throws Exception {
        final TrackerImportWorker stripped = new TrackerImportWorker();
        stripped.execute(mock(JobExecutionContext.class));
        // Should not throw.
        verify(jobs, never()).claimNext();
    }
}
