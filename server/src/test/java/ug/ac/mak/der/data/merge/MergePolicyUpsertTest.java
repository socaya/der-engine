package ug.ac.mak.der.data.merge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;

/** ADR-0042 Phase E -- admin override PUT endpoint + audit emission. */
class MergePolicyUpsertTest {

    @Test
    void putUpsertsReturns200AndEmitsAuditEventWithPreviousAndNewClass() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final UUID actor = UUID.randomUUID();

        when(repo.find("EVENT")).thenReturn(Optional.of(
                new MergePolicy("EVENT", MergePolicyClass.MANUAL, Map.of(),
                        Instant.parse("2026-12-25T10:00:00Z"), null)));
        when(repo.upsert(eq("EVENT"), eq(MergePolicyClass.LWW), any(), eq(actor)))
                .thenReturn(new MergePolicy("EVENT", MergePolicyClass.LWW, Map.of(),
                        Instant.parse("2026-12-25T11:00:00Z"), actor));

        final MergePolicyController ctrl = new MergePolicyController(
                repo, provider(audit), provider(Clock.systemUTC()));

        final ResponseEntity<Map<String, Object>> resp = ctrl.upsert(
                "EVENT",
                Map.of("mergeClass", "LWW"),
                mockPrincipal(actor));

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("mergeClass", "LWW");

        final ArgumentCaptor<AuditEvent> cap = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, times(1)).append(cap.capture(), any());
        assertThat(cap.getValue().eventType()).isEqualTo("MERGE_POLICY_CHANGED");
        assertThat(cap.getValue().detail()).containsEntry("entityType", "EVENT");
        assertThat(cap.getValue().detail()).containsEntry("previousClass", "MANUAL");
        assertThat(cap.getValue().detail()).containsEntry("newClass", "LWW");
    }

    @Test
    void putWithUnknownClassReturns400() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        final MergePolicyController ctrl = new MergePolicyController(
                repo, provider(mock(SecurityAuditRepository.class)), provider(Clock.systemUTC()));

        final ResponseEntity<Map<String, Object>> resp = ctrl.upsert(
                "EVENT",
                Map.of("mergeClass", "NOT_A_CLASS"),
                mockPrincipal(UUID.randomUUID()));
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        assertThat(resp.getBody()).containsEntry("code", "INVALID_MERGE_CLASS");
        verify(repo, never()).upsert(any(), any(), any(), any());
    }

    @Test
    void putWithMissingClassReturns400() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        final MergePolicyController ctrl = new MergePolicyController(
                repo, provider(mock(SecurityAuditRepository.class)), provider(Clock.systemUTC()));

        final ResponseEntity<Map<String, Object>> resp = ctrl.upsert(
                "EVENT", Map.of(), mockPrincipal(UUID.randomUUID()));
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        assertThat(resp.getBody()).containsEntry("code", "MERGE_CLASS_REQUIRED");
    }

    @Test
    void putPersistsAppliesFilterWhenProvided() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        final UUID actor = UUID.randomUUID();
        when(repo.find("AGGREGATE_DATA_VALUE")).thenReturn(Optional.empty());
        when(repo.upsert(eq("AGGREGATE_DATA_VALUE"), eq(MergePolicyClass.COMMUTATIVE), any(), eq(actor)))
                .thenReturn(new MergePolicy("AGGREGATE_DATA_VALUE", MergePolicyClass.COMMUTATIVE,
                        Map.of("valueType", java.util.List.of("INTEGER")),
                        Instant.parse("2026-12-25T11:00:00Z"), actor));

        final MergePolicyController ctrl = new MergePolicyController(
                repo, provider(mock(SecurityAuditRepository.class)), provider(Clock.systemUTC()));
        final ResponseEntity<Map<String, Object>> resp = ctrl.upsert(
                "AGGREGATE_DATA_VALUE",
                Map.of(
                        "mergeClass", "COMMUTATIVE",
                        "appliesFilter", Map.of("valueType", java.util.List.of("INTEGER"))),
                mockPrincipal(actor));
        assertThat(resp.getStatusCode().value()).isEqualTo(200);

        final ArgumentCaptor<Map<String, Object>> filterCap = ArgumentCaptor.forClass(Map.class);
        verify(repo).upsert(eq("AGGREGATE_DATA_VALUE"), eq(MergePolicyClass.COMMUTATIVE),
                filterCap.capture(), eq(actor));
        assertThat(filterCap.getValue()).containsEntry("valueType", java.util.List.of("INTEGER"));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(final T instance) {
        final ObjectProvider<T> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(instance);
        return op;
    }

    private static EdgeUserPrincipal mockPrincipal(final UUID userId) {
        final EdgeUser user = new EdgeUser(
                userId, "admin", "Admin", EdgeUser.Origin.values()[0], "hash",
                true, java.util.Set.of(EdgeRole.ADMIN), Instant.now(), Instant.now());
        final EdgeUserPrincipal p = mock(EdgeUserPrincipal.class);
        when(p.user()).thenReturn(user);
        when(p.userId()).thenReturn(userId);
        return p;
    }
}
