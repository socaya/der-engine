package ug.ac.mak.der.dhis2emulator;

import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import ug.ac.mak.der.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserRepository;

class TrackerImportWorkerTest {
    @Test
    void processesPersistedRequestAndCommitsReport() {
        final var jobs = mock(TrackerJobRepository.class);
        final var users = mock(EdgeUserRepository.class);
        final var controller = mock(EventsController.class);
        final var manager = mock(PlatformTransactionManager.class);
        final var status = new SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        final UUID user = UUID.randomUUID();
        final UUID id = UUID.randomUUID();
        final var pending = new TrackerJobRepository.Pending(id, user, "{}");
        final var request = new EventsController.PendingImport(List.of(), "ip", "agent", null,
                CapabilityFlags.ImportSummaryShape.TRACKER_IMPORT_REPORT);
        when(jobs.lockNext()).thenReturn(Optional.of(pending));
        when(jobs.decode(pending)).thenReturn(request);
        when(users.findById(user)).thenReturn(Optional.of(new EdgeUser(user,"operator","Operator",
                EdgeUser.Origin.BOOTSTRAP,null,false,java.util.Set.of(),Instant.EPOCH,Instant.EPOCH)));
        final Map<String,Object> report = Map.of("status","OK");
        when(controller.executeImport(request.events(), user, "ip", "agent", null,
                request.shape())).thenReturn(ResponseEntity.ok(report));
        new TrackerImportWorker(jobs, users, controller, manager).processNext();
        verify(jobs).markCompleted(id, report);
        verify(manager).commit(status);
        verify(jobs, never()).failPending(any(), anyString());
    }

    @Test
    void doesNotRunForMissingUser() {
        final var jobs = mock(TrackerJobRepository.class);
        final var users = mock(EdgeUserRepository.class);
        final var controller = mock(EventsController.class);
        final var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        final UUID id = UUID.randomUUID();
        final UUID user = UUID.randomUUID();
        when(jobs.lockNext()).thenReturn(Optional.of(new TrackerJobRepository.Pending(id,user,"{}")));
        when(users.findById(user)).thenReturn(Optional.empty());
        new TrackerImportWorker(jobs,users,controller,manager).processNext();
        verify(jobs).markFailed(id, "Submitting user unavailable");
        verifyNoInteractions(controller);
    }

    @Test
    void jobReportsAreVisibleOnlyToOwner() {
        final var jobs = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        final UUID user = UUID.randomUUID();
        when(jobs.findById(id)).thenReturn(Optional.of(new TrackerJobRepository.Row(id,
                "COMPLETED", user, Instant.EPOCH, Instant.EPOCH, Map.of(), null)));
        final var controller = new TrackerJobsController(jobs);
        assertThat(controller.report(id.toString(), null).getStatusCode().value()).isEqualTo(404);
    }
}
