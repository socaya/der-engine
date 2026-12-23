package ug.ac.mak.der.integration.dhis2.emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class TrackerJobsControllerTest {

    @Test
    void returns404OnMalformedId() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final var res = new TrackerJobsController(repo).notifications("not-a-uuid");
        assertThat(res.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void returns404WhenJobUnknown() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        when(repo.findById(any())).thenReturn(Optional.empty());
        final var res = new TrackerJobsController(repo)
                .notifications(UUID.randomUUID().toString());
        assertThat(res.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void runningJobEmitsOneNotification() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(
                new TrackerJobRepository.Row(id, "RUNNING", UUID.randomUUID(),
                        Instant.parse("2026-11-15T10:00:00Z"),
                        null, Map.of(), null, Map.of())));
        final ResponseEntity<List<Map<String, Object>>> res =
                new TrackerJobsController(repo).notifications(id.toString());
        assertThat(res.getBody()).hasSize(1);
        assertThat(res.getBody().get(0)).containsEntry("completed", false);
        assertThat(res.getBody().get(0)).containsEntry("level", "INFO");
    }

    @Test
    void completedJobEmitsTerminalNotification() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(
                new TrackerJobRepository.Row(id, "COMPLETED", UUID.randomUUID(),
                        Instant.parse("2026-11-15T10:00:00Z"),
                        Instant.parse("2026-11-15T10:00:01Z"),
                        Map.of("imported", 3), null, Map.of())));
        final ResponseEntity<List<Map<String, Object>>> res =
                new TrackerJobsController(repo).notifications(id.toString());
        assertThat(res.getBody()).hasSize(2);
        assertThat(res.getBody().get(1)).containsEntry("completed", true);
        assertThat(res.getBody().get(1)).containsEntry("level", "INFO");
    }

    @Test
    void failedJobSurfacesErrorMessage() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(
                new TrackerJobRepository.Row(id, "FAILED", UUID.randomUUID(),
                        Instant.parse("2026-11-15T10:00:00Z"),
                        Instant.parse("2026-11-15T10:00:01Z"),
                        Map.of(), "SQL boom", Map.of())));
        final ResponseEntity<List<Map<String, Object>>> res =
                new TrackerJobsController(repo).notifications(id.toString());
        assertThat(res.getBody()).hasSize(2);
        assertThat((String) res.getBody().get(1).get("message")).contains("SQL boom");
        assertThat(res.getBody().get(1)).containsEntry("level", "ERROR");
    }

    @Test
    void queuedJobEmitsAcceptedNotificationOnly() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(
                new TrackerJobRepository.Row(id, "QUEUED", UUID.randomUUID(),
                        Instant.parse("2026-12-22T10:00:00Z"),
                        null, Map.of(), null,
                        Map.of("stage", "queued"))));
        final ResponseEntity<List<Map<String, Object>>> res =
                new TrackerJobsController(repo).notifications(id.toString());
        assertThat(res.getBody()).hasSize(1);
        assertThat(res.getBody().get(0)).containsEntry("completed", false);
        assertThat((String) res.getBody().get(0).get("message")).contains("queued");
    }

    @Test
    void cancelFlipsRowAndReturns200() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.markCancelled(id)).thenReturn(true);
        final var res = new TrackerJobsController(repo).cancel(id.toString());
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).containsEntry("status", "OK");
        assertThat(res.getBody()).containsEntry("id", id.toString());
    }

    @Test
    void cancelReturns404WhenTerminal() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.markCancelled(id)).thenReturn(false);
        final var res = new TrackerJobsController(repo).cancel(id.toString());
        assertThat(res.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void cancelReturns404OnMalformedId() {
        final var res = new TrackerJobsController(mock(TrackerJobRepository.class))
                .cancel("not-a-uuid");
        assertThat(res.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void reportReturnsPersistedSummary() {
        final TrackerJobRepository repo = mock(TrackerJobRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(
                new TrackerJobRepository.Row(id, "COMPLETED", UUID.randomUUID(),
                        Instant.parse("2026-11-15T10:00:00Z"),
                        Instant.parse("2026-11-15T10:00:01Z"),
                        Map.of("imported", 3, "status", "OK"), null, Map.of())));
        final ResponseEntity<Map<String, Object>> res =
                new TrackerJobsController(repo).report(id.toString());
        assertThat(res.getBody()).containsEntry("imported", 3);
    }
}
