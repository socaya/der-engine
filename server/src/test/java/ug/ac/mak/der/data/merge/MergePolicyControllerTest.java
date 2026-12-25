package ug.ac.mak.der.data.merge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

class MergePolicyControllerTest {

    @Test
    void listExposesEveryPolicyWithTheExpectedShape() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        when(repo.listAll()).thenReturn(List.of(
                new MergePolicy("AGGREGATE_DATA_VALUE", MergePolicyClass.MANUAL,
                        Map.of(), Instant.parse("2026-12-25T10:00:00Z"), null),
                new MergePolicy("EVENT", MergePolicyClass.LWW,
                        Map.of("programStage", List.of("abc")),
                        Instant.parse("2026-12-25T10:05:00Z"),
                        UUID.fromString("00000000-0000-0000-0000-000000000001"))));

        final ResponseEntity<List<Map<String, Object>>> resp =
                new MergePolicyController(repo, nullAuditProvider(), nullClockProvider()).list();
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        final List<Map<String, Object>> body = resp.getBody();
        assertThat(body).hasSize(2);
        assertThat(body.get(0))
                .containsEntry("entityType", "AGGREGATE_DATA_VALUE")
                .containsEntry("mergeClass", "MANUAL")
                .containsEntry("updatedBy", null);
        assertThat(body.get(1))
                .containsEntry("mergeClass", "LWW")
                .containsEntry("updatedBy", "00000000-0000-0000-0000-000000000001");
    }

    @Test
    void getReturnsSinglePolicyWhenFound() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        when(repo.find("EVENT")).thenReturn(Optional.of(
                new MergePolicy("EVENT", MergePolicyClass.LWW, Map.of(),
                        Instant.parse("2026-12-25T10:05:00Z"), null)));
        final ResponseEntity<Map<String, Object>> resp =
                new MergePolicyController(repo, nullAuditProvider(), nullClockProvider()).get("EVENT");
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("mergeClass", "LWW");
    }

    @Test
    void getReturns404WhenMissing() {
        final MergePolicyRepository repo = mock(MergePolicyRepository.class);
        when(repo.find("NOT_REAL")).thenReturn(Optional.empty());
        final ResponseEntity<Map<String, Object>> resp =
                new MergePolicyController(repo, nullAuditProvider(), nullClockProvider()).get("NOT_REAL");
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ug.ac.mak.der.security.SecurityAuditRepository> nullAuditProvider() {
        final ObjectProvider<ug.ac.mak.der.security.SecurityAuditRepository> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(null);
        return op;
    }
    @SuppressWarnings("unchecked")
    private static ObjectProvider<java.time.Clock> nullClockProvider() {
        final ObjectProvider<java.time.Clock> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(null);
        return op;
    }
}
