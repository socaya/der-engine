package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import ug.ac.mak.der.workflows.tracker.TrackerEvent;
import ug.ac.mak.der.workflows.tracker.TrackerService;

/**
 * Gap-#7 — dedupe + create contract for the auto-event service.
 */
class ProgramRuleCreatedEventServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final UUID actor = UUID.randomUUID();

    private ProgramRuleCreatedEventService svc(final JdbcTemplate jdbc,
                                                  final TrackerService trackers) {
        return new ProgramRuleCreatedEventService(jdbc, trackers, CLOCK);
    }

    @Test
    void firstFireCreatesEventAndStampsIdempotencyRow() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final TrackerService trackers = mock(TrackerService.class);
        when(jdbc.query(anyString(), any(ResultSetExtractor.class),
                any(), any(), any())).thenReturn(null);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        when(trackers.upsertEvent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));

        final Optional<String> uid = svc(jdbc, trackers).maybeCreate(
                "RULE0000001", "ENRL0000001", "PST00000001",
                "PRG00000001", "OU000000001", actor, "1.1.1.1", "ua");

        assertThat(uid).isPresent();
        assertThat(uid.get()).matches("^[A-Za-z][A-Za-z0-9]{10}$");
        verify(trackers).upsertEvent(any(TrackerEvent.class),
                eq(actor), eq("1.1.1.1"), eq("ua"));
        verify(jdbc).update(anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void secondFireReturnsExistingUidWithoutCreatingAgain() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final TrackerService trackers = mock(TrackerService.class);
        when(jdbc.query(anyString(), any(ResultSetExtractor.class),
                any(), any(), any())).thenReturn("EXST0000001");

        final Optional<String> uid = svc(jdbc, trackers).maybeCreate(
                "RULE0000001", "ENRL0000001", "PST00000001",
                "PRG00000001", "OU000000001", actor, "1.1.1.1", "ua");

        assertThat(uid).contains("EXST0000001");
        verify(trackers, never()).upsertEvent(any(), any(), any(), any());
        verify(jdbc, never()).update(anyString(), any(), any(), any(), any(), any());
    }

    @Test
    void missingContextReturnsEmptyWithoutSideEffects() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final TrackerService trackers = mock(TrackerService.class);
        /* enrollmentUid blank. */
        final Optional<String> uid = svc(jdbc, trackers).maybeCreate(
                "RULE0000001", "", "PST00000001",
                "PRG00000001", "OU000000001", actor, "1.1.1.1", "ua");
        assertThat(uid).isEmpty();
        verify(trackers, never()).upsertEvent(any(), any(), any(), any());
    }

    @Test
    void raceLoserReconcilesByReadingTheWinnersStamp() {
        final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        final TrackerService trackers = mock(TrackerService.class);
        /* First lookup → empty. INSERT → 0 (lost the race). Second
         * lookup → winner's uid. */
        when(jdbc.query(anyString(), any(ResultSetExtractor.class),
                any(), any(), any()))
                .thenReturn(null)
                .thenReturn("WINN0000001");
        when(jdbc.update(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        when(trackers.upsertEvent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));

        final Optional<String> uid = svc(jdbc, trackers).maybeCreate(
                "RULE0000001", "ENRL0000001", "PST00000001",
                "PRG00000001", "OU000000001", actor, "1.1.1.1", "ua");

        assertThat(uid).contains("WINN0000001");
        verify(trackers, times(1)).upsertEvent(any(), any(), any(), any());
    }
}
