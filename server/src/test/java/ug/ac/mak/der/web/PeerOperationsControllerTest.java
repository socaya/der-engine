package ug.ac.mak.der.web;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeRole;
import ug.ac.mak.der.security.EdgeUser;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Phase 4 — verifies peer attestation issuance, verification, and idempotent peer ingestion. */
class PeerOperationsControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-25T12:00:00Z"), ZoneOffset.UTC);

    @Test
    @SuppressWarnings("unchecked")
    void issuesValidAttestationAndAcceptsVerifiedPeerOperation() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        final OrgUnitBindingService bindingSvc = mock(OrgUnitBindingService.class);
        final EdgeOrgUnitBinding binding = EdgeOrgUnitBinding.bound(
                "ouFacility1", "Facility 1", "/ouFacility1", UUID.randomUUID());
        when(bindingSvc.current()).thenReturn(binding);
        when(bindingProvider.getIfAvailable()).thenReturn(bindingSvc);
        when(journal.findByClientOperationId(any())).thenReturn(Optional.empty());

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock, "test-secret-key-32-chars-minimum!");

        final EdgeUserPrincipal origin = principal("nurseA");
        final EdgeUserPrincipal carrier = principal("nurseB");
        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-DER-Device-Id")).thenReturn("device-A");
        when(req.getRemoteAddr()).thenReturn("192.168.1.10");

        final ResponseEntity<Map<String, Object>> attResp = ctrl.issueAttestation(origin, req);
        assertEquals(200, attResp.getStatusCode().value());
        final Map<String, Object> att = attResp.getBody();
        assertNotNull(att);
        assertNotNull(att.get("signature"));

        final UUID clientOpId = UUID.randomUUID();
        final ResponseEntity<Map<String, Object>> ingestResp = ctrl.ingestPeerOperation(
                carrier, req,
                Map.of(
                        "operationId", clientOpId.toString(),
                        "entityType", "AGGREGATE_DATA_VALUE",
                        "entityRef", "ds1:ouFacility1:202611:default",
                        "payload", Map.of("value", "42"),
                        "attestation", att));
        assertEquals(202, ingestResp.getStatusCode().value());
        verify(journal).insert(any(OperationJournalEntry.class));
        verify(journal).stampProvenance(any(), any(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsTamperedPeerAttestation() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock, "test-secret-key-32-chars-minimum!");

        final EdgeUserPrincipal carrier = principal("nurseB");
        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("192.168.1.11");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                carrier, req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "EVENT",
                        "payload", Map.of("event", "ev1"),
                        "attestation", Map.of(
                                "deviceId", "rogue",
                                "userId", UUID.randomUUID().toString(),
                                "username", "spoof",
                                "issuedAt", "2026-11-25T11:00:00Z",
                                "expiresAt", "2026-11-26T11:00:00Z",
                                "signature", "forged-sig")));
        assertEquals(403, resp.getStatusCode().value());
    }

    private static EdgeUserPrincipal principal(final String username) {
        final UUID uid = UUID.randomUUID();
        final EdgeUser user = new EdgeUser(
                uid, username.toLowerCase(java.util.Locale.ROOT), username,
                EdgeUser.Origin.values()[0], "hash",
                true, Set.of(EdgeRole.OPERATOR), Instant.now(), Instant.now());
        final EdgeUserPrincipal p = mock(EdgeUserPrincipal.class);
        when(p.user()).thenReturn(user);
        when(p.userId()).thenReturn(uid);
        return p;
    }
}
