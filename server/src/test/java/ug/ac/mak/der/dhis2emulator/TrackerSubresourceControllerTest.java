package ug.ac.mak.der.dhis2emulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import ug.ac.mak.der.orgunit.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflows.tracker.Enrollment;
import ug.ac.mak.der.workflows.tracker.EnrollmentRepository;
import ug.ac.mak.der.workflows.tracker.TrackerRelationship;
import ug.ac.mak.der.workflows.tracker.TrackerRelationshipRepository;
import ug.ac.mak.der.workflows.tracker.TrackedEntityRepository;
import ug.ac.mak.der.workflows.tracker.TrackerEventRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrackerSubresourceControllerTest {
    private final EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
    private final TrackerRelationshipRepository relationships = mock(TrackerRelationshipRepository.class);
    private final OrgUnitBindingService scope = mock(OrgUnitBindingService.class);
    private final EdgeUserPrincipal principal = mock(EdgeUserPrincipal.class);
    private final UUID user = UUID.randomUUID();
    private final TrackerSubresourceController controller = new TrackerSubresourceController(
            enrollments, relationships, mock(TrackedEntityRepository.class),
            mock(TrackerEventRepository.class), scope);

    private void scoped() {
        when(principal.userId()).thenReturn(user);
        when(scope.effectiveScopeFor(user)).thenReturn(new OrgUnitBindingService.EffectiveScope(
                OrgUnitBindingService.EffectiveScope.State.SCOPE_ASSIGNED, null, "local",
                new OrgUnitBindingService.NarrowedOu("local", "Local", "/local")));
    }

    private Enrollment enrollment(final String uid, final String ou) {
        return new Enrollment(uid, "tei", "program", ou, Enrollment.Status.ACTIVE,
                LocalDate.of(2026, 1, 1), null, null, user, Instant.EPOCH, Instant.EPOCH, 1);
    }

    @Test
    void doesNotReturnEnrolmentOutsideEffectiveScope() {
        scoped();
        final Enrollment outside = enrollment("A1234567890", "foreign");
        final Enrollment inside = enrollment("B1234567890", "local");
        when(enrollments.findById(outside.enrollmentUid())).thenReturn(Optional.of(outside));
        when(enrollments.findById(inside.enrollmentUid())).thenReturn(Optional.of(inside));
        assertThat(controller.enrollment(principal, outside.enrollmentUid(), "*").getStatusCode().value()).isEqualTo(404);
        assertThat(controller.enrollment(principal, inside.enrollmentUid(), "*").getBody())
                .containsEntry("enrollment", inside.enrollmentUid()).containsEntry("orgUnit", "local");
    }

    @Test
    void doesNotExposeRelationshipToOutOfScopeEndpoint() {
        scoped();
        final Enrollment outside = enrollment("A1234567890", "foreign");
        final Enrollment inside = enrollment("B1234567890", "local");
        when(enrollments.findById(outside.enrollmentUid())).thenReturn(Optional.of(outside));
        when(enrollments.findById(inside.enrollmentUid())).thenReturn(Optional.of(inside));
        final var rel = new TrackerRelationship("R1234567890", "type",
                TrackerRelationship.EntityType.ENROLLMENT, inside.enrollmentUid(),
                TrackerRelationship.EntityType.ENROLLMENT, outside.enrollmentUid(),
                false, user, Instant.EPOCH);
        when(relationships.findById(rel.relationshipUid())).thenReturn(Optional.of(rel));
        assertThat(controller.relationship(principal, rel.relationshipUid(), "*").getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void projectsRequestedFieldsAndPaginatesWithRealTotals() {
        final List<Map<String,Object>> rows = List.of(Map.of("enrollment","a","status","ACTIVE"),
                Map.of("enrollment","b","status","COMPLETED"));
        final var result = TrackerSubresourceController.collection("enrollments", rows,
                Map.of("page","2","pageSize","1","fields","enrollment"));
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).containsEntry("enrollments",List.of(Map.of("enrollment","b")))
                .containsEntry("pager",Map.of("page",2,"pageSize",1,"total",2,"pageCount",2));
    }

    @Test
    void supportsRelationshipReferenceProjection() {
        final Map<String,Object> from = Map.of("trackedEntity",Map.of("trackedEntity","a"));
        assertThat(TrackerSubresourceController.project(Map.of("relationship","r","from",from),
                "from[trackedEntity[trackedEntity]]")).containsOnlyKeys("from").containsEntry("from",from);
    }

    @Test
    void rejectsInvalidPagination() {
        assertThat(TrackerSubresourceController.collection("relationships",List.of(),
                Map.of("pageSize","0")).getStatusCode().value()).isEqualTo(400);
    }
}
