package ug.ac.mak.der.integration.dhis2.emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import ug.ac.mak.der.workflows.tracker.ActiveEnrollmentClashException;
import ug.ac.mak.der.workflows.tracker.Enrollment;
import ug.ac.mak.der.workflows.tracker.TrackedEntityRepository;
import ug.ac.mak.der.workflows.tracker.TrackerEvent;
import ug.ac.mak.der.workflows.tracker.TrackerRelationship;
import ug.ac.mak.der.workflows.tracker.TrackerRelationshipRepository;
import ug.ac.mak.der.workflows.tracker.TrackerService;

/**
 * Gap-#1 — unit test for the combined-payload coordinator.
 * Verifies flattening, back-filling of references from nesting
 * context, routing to the right service, and per-object conflict
 * reporting for malformed rows.
 */
class TrackerImportCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID actor = UUID.randomUUID();

    private TrackerImportCoordinator coordinator(
            final TrackerService svc,
            final TrackerRelationshipRepository rels) {
        return new TrackerImportCoordinator(svc, rels, CLOCK);
    }

    @Test
    void acceptsNestedBundleAndBackFillsReferences() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        when(svc.upsertTei(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(svc.upsertEnrollment(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(svc.upsertEvent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            {
              "trackedEntities": [{
                "trackedEntity": "TEI00000001",
                "trackedEntityType": "TET00000001",
                "orgUnit": "OU000000001",
                "attributes": [{ "attribute": "ATTR0000001", "value": "Alice" }],
                "enrollments": [{
                  "enrollment": "ENRL0000001",
                  "program": "PRG00000001",
                  "orgUnit": "OU000000001",
                  "enrollmentDate": "2026-10-20",
                  "status": "ACTIVE",
                  "events": [{
                    "event": "EVT00000001",
                    "program": "PRG00000001",
                    "programStage": "PST00000001",
                    "orgUnit": "OU000000001",
                    "occurredAt": "2026-10-21",
                    "status": "ACTIVE",
                    "dataValues": [{ "dataElement": "DE000000001", "value": "42" }]
                  }]
                }]
              }]
            }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, actor, "1.1.1.1", "ua");

        assertThat(r.trackedEntities()).isEqualTo(1);
        assertThat(r.enrollments()).isEqualTo(1);
        assertThat(r.events()).isEqualTo(1);
        assertThat(r.conflicts()).isEmpty();

        final ArgumentCaptor<Enrollment> enrolCap = ArgumentCaptor.forClass(Enrollment.class);
        verify(svc).upsertEnrollment(enrolCap.capture(), any(), any(), any());
        /* trackedEntity on the nested enrolment back-fills from the
         * parent TEI id even though the JSON didn't declare it. */
        assertThat(enrolCap.getValue().teiUid()).isEqualTo("TEI00000001");

        final ArgumentCaptor<TrackerEvent> evCap = ArgumentCaptor.forClass(TrackerEvent.class);
        verify(svc).upsertEvent(evCap.capture(), any(), any(), any());
        assertThat(evCap.getValue().enrollmentUid()).isEqualTo("ENRL0000001");
    }

    @Test
    void mismatchedNestedTeiIsRejected() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        when(svc.upsertTei(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            {
              "trackedEntities": [{
                "trackedEntity": "TEI00000001",
                "trackedEntityType": "TET00000001",
                "orgUnit": "OU000000001",
                "enrollments": [{
                  "enrollment": "ENRL0000001",
                  "trackedEntity": "TEIOTHER001",
                  "program": "PRG00000001",
                  "orgUnit": "OU000000001",
                  "enrollmentDate": "2026-10-20",
                  "status": "ACTIVE"
                }]
              }]
            }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, actor, "1.1.1.1", "ua");

        assertThat(r.trackedEntities()).isEqualTo(1);
        assertThat(r.enrollments()).isEqualTo(0);
        assertThat(r.conflicts()).hasSize(1);
        assertThat(r.conflicts().get(0).get("value").toString())
                .contains("does not match parent TEI");
    }

    @Test
    void flatSectionsImportIndependentlyWithPerObjectConflicts() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        when(svc.upsertEnrollment(any(), any(), any(), any()))
                .thenThrow(new ActiveEnrollmentClashException("TEI00000001",
                        "PRG00000001", "ENRLEXISTING"));
        when(svc.upsertEvent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        when(rels.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            {
              "enrollments": [{
                "enrollment": "ENRL0000002",
                "trackedEntity": "TEI00000001",
                "program": "PRG00000001",
                "orgUnit": "OU000000001",
                "enrollmentDate": "2026-10-20",
                "status": "ACTIVE"
              }],
              "events": [{
                "event": "EVT00000002",
                "program": "PRG00000001",
                "programStage": "PST00000001",
                "orgUnit": "OU000000001",
                "occurredAt": "2026-10-22"
              }],
              "relationships": [{
                "relationship": "RELA0000002",
                "relationshipType": "RT_PARENT_OF",
                "from": { "trackedEntity": "TEI00000001" },
                "to":   { "trackedEntity": "TEI00000002" }
              }]
            }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, actor, "1.1.1.1", "ua");

        assertThat(r.enrollments()).isEqualTo(0);
        assertThat(r.events()).isEqualTo(1);
        assertThat(r.relationships()).isEqualTo(1);
        assertThat(r.conflicts()).hasSize(1);
        assertThat(r.conflicts().get(0).get("value").toString())
                .contains("ACTIVE enrolment clash");
    }

    @Test
    void emptyBundleReturnsEmptyResult() {
        final TrackerService svc = mock(TrackerService.class);
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                mapper.createObjectNode(), actor, "1.1.1.1", "ua");
        assertThat(r.totalImported()).isZero();
        assertThat(r.conflicts()).isEmpty();
        verify(svc, never()).upsertTei(any(), any(), any(), any());
    }

    /* ──────────────────────────────────────────────────────────────
     * Gap-#5 — DELETE strategy.
     * ────────────────────────────────────────────────────────────── */

    @Test
    void gap5_deleteBundleRoutesEachTypeToDeleteHelper() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        when(svc.deleteTrackerEvent(any(), any(), any(), any())).thenReturn(true);
        when(svc.deleteEnrolment(any(), any(), any(), any())).thenReturn(true);
        when(svc.deleteTei(any(), any(), any(), any())).thenReturn(true);
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        when(rels.softDelete(any(), any())).thenReturn(1);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            {
              "trackedEntities": [{ "trackedEntity": "TEI00000001" }],
              "enrollments":    [{ "enrollment":    "ENRL0000001" }],
              "events":         [{ "event":         "EVT00000001" }],
              "relationships":  [{ "relationship":  "RELA0000001" }]
            }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, TrackerImportCoordinator.Strategy.DELETE,
                actor, "1.1.1.1", "ua");

        assertThat(r.trackedEntities()).isEqualTo(1);
        assertThat(r.enrollments()).isEqualTo(1);
        assertThat(r.events()).isEqualTo(1);
        assertThat(r.relationships()).isEqualTo(1);
        assertThat(r.conflicts()).isEmpty();
        verify(svc).deleteTrackerEvent("EVT00000001", actor, "1.1.1.1", "ua");
        verify(svc).deleteEnrolment("ENRL0000001", actor, "1.1.1.1", "ua");
        verify(svc).deleteTei("TEI00000001", actor, "1.1.1.1", "ua");
        verify(rels).softDelete(org.mockito.ArgumentMatchers.eq("RELA0000001"),
                org.mockito.ArgumentMatchers.any());
        /* No upserts happen on a DELETE bundle. */
        verify(svc, never()).upsertTei(any(), any(), any(), any());
        verify(svc, never()).upsertEnrollment(any(), any(), any(), any());
        verify(svc, never()).upsertEvent(any(), any(), any(), any());
    }

    @Test
    void gap5_deleteForUnknownUidReportsNotFoundAsConflict() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        when(svc.deleteTrackerEvent(any(), any(), any(), any())).thenReturn(false);
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            { "events": [{ "event": "EVT0000MISS" }] }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, TrackerImportCoordinator.Strategy.DELETE,
                actor, "1.1.1.1", "ua");

        assertThat(r.events()).isZero();
        assertThat(r.conflicts()).hasSize(1);
        assertThat(r.conflicts().get(0).get("value").toString())
                .contains("NOT_FOUND");
    }

    @Test
    void gap5_deleteWithMissingUidIsConflict() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            { "enrollments": [{ "program": "PRG00000001" }] }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, TrackerImportCoordinator.Strategy.DELETE,
                actor, "1.1.1.1", "ua");

        assertThat(r.enrollments()).isZero();
        assertThat(r.conflicts()).hasSize(1);
        assertThat(r.conflicts().get(0).get("value").toString())
                .contains("enrollment uid is required");
        verify(svc, never()).deleteEnrolment(any(), any(), any(), any());
    }

    @Test
    void gap5_strategyParseIsLenient() {
        assertThat(TrackerImportCoordinator.Strategy.parse("delete"))
                .isEqualTo(TrackerImportCoordinator.Strategy.DELETE);
        assertThat(TrackerImportCoordinator.Strategy.parse("DELETE"))
                .isEqualTo(TrackerImportCoordinator.Strategy.DELETE);
        assertThat(TrackerImportCoordinator.Strategy.parse("CREATE_AND_UPDATE"))
                .isEqualTo(TrackerImportCoordinator.Strategy.CREATE_AND_UPDATE);
        assertThat(TrackerImportCoordinator.Strategy.parse(null))
                .isEqualTo(TrackerImportCoordinator.Strategy.CREATE_AND_UPDATE);
        /* Any unknown value falls back to the default upsert strategy. */
        assertThat(TrackerImportCoordinator.Strategy.parse("WOBBLE"))
                .isEqualTo(TrackerImportCoordinator.Strategy.CREATE_AND_UPDATE);
    }

    @Test
    void missingRequiredFieldsReportedAsConflict() throws Exception {
        final TrackerService svc = mock(TrackerService.class);
        final TrackerRelationshipRepository rels = mock(TrackerRelationshipRepository.class);
        final TrackerImportCoordinator coord = coordinator(svc, rels);

        final JsonNode bundle = mapper.readTree("""
            {
              "trackedEntities": [
                { "trackedEntity": "TEI00000001" }
              ]
            }
            """);
        final TrackerImportCoordinator.Result r = coord.importBundle(
                bundle, actor, "1.1.1.1", "ua");

        assertThat(r.trackedEntities()).isZero();
        assertThat(r.conflicts()).hasSize(1);
        assertThat(r.conflicts().get(0).get("object")).isEqualTo("trackedEntities[0]");
        verify(svc, never()).upsertTei(any(), any(), any(), any());
    }
}
