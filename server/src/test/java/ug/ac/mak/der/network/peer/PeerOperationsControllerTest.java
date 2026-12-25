package ug.ac.mak.der.network.peer;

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
import ug.ac.mak.der.data.aggregate.OperationJournalEntry;
import ug.ac.mak.der.data.aggregate.OperationJournalRepository;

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
                journal, audit, bindingProvider, mapper, clock, "test-secret-key-32-chars-minimum!",
                nullProvider(),
                nullMergeProvider());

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
                journal, audit, bindingProvider, mapper, clock, "test-secret-key-32-chars-minimum!",
                nullProvider(),
                nullMergeProvider());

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

    /** Post-Phase-6 P2P hardening -- a revoked carrier deviceId fails
     *  with HTTP 403 before the journal is touched. */
    @Test
    @SuppressWarnings("unchecked")
    void rejectsRevokedCarrierDevice() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);

        final RevokedDeviceRepository revoked = mock(RevokedDeviceRepository.class);
        when(revoked.isRevoked("device-carrier-X")).thenReturn(true);
        final ObjectProvider<RevokedDeviceRepository> revProv = mock(ObjectProvider.class);
        when(revProv.getIfAvailable()).thenReturn(revoked);

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock,
                "test-secret-key-32-chars-minimum!", revProv,
                nullMergeProvider());

        final EdgeUserPrincipal carrier = principal("nurseB");
        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-DER-Device-Id")).thenReturn("device-carrier-X");
        when(req.getRemoteAddr()).thenReturn("10.0.0.1");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                carrier, req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "AGGREGATE_DATA_VALUE",
                        "payload", Map.of("value", "1")));
        assertEquals(403, resp.getStatusCode().value());
        assertEquals("PEER_DEVICE_REVOKED", resp.getBody().get("code"));
        verify(journal, org.mockito.Mockito.never()).insert(any());
    }

    /** Revoked originator also fails -- even if the carrier is OK and
     *  the attestation signature is valid. */
    @Test
    @SuppressWarnings("unchecked")
    void rejectsRevokedOriginatorDevice() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);

        final RevokedDeviceRepository revoked = mock(RevokedDeviceRepository.class);
        when(revoked.isRevoked("device-origin-Y")).thenReturn(true);
        final ObjectProvider<RevokedDeviceRepository> revProv = mock(ObjectProvider.class);
        when(revProv.getIfAvailable()).thenReturn(revoked);

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock,
                "test-secret-key-32-chars-minimum!", revProv,
                nullMergeProvider());

        final EdgeUserPrincipal carrier = principal("nurseB");
        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-DER-Device-Id")).thenReturn("device-carrier-Z");
        when(req.getRemoteAddr()).thenReturn("10.0.0.2");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                carrier, req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "EVENT",
                        "payload", Map.of("event", "ev1"),
                        "originDeviceId", "device-origin-Y"));
        assertEquals(403, resp.getStatusCode().value());
        assertEquals("PEER_DEVICE_REVOKED", resp.getBody().get("code"));
        assertEquals("device-origin-Y", resp.getBody().get("deviceId"));
        verify(journal, org.mockito.Mockito.never()).insert(any());
    }

    /** ADR-0042 Phase B -- when the MergeDispatcher returns DISCARDED
     *  (older incoming vs existing head) the controller MUST return
     *  200 with status=LWW_DISCARDED and MUST NOT insert into the journal. */
    @Test
    @SuppressWarnings("unchecked")
    void returnsLwwDiscardedWhenDispatcherRejectsIncoming() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);
        when(journal.findByClientOperationId(any())).thenReturn(Optional.empty());

        final ug.ac.mak.der.data.merge.MergeDispatcher merge =
                mock(ug.ac.mak.der.data.merge.MergeDispatcher.class);
        final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> mergeProv =
                mock(ObjectProvider.class);
        when(mergeProv.getIfAvailable()).thenReturn(merge);
        when(merge.classify(any(), any(), any())).thenReturn(
                new ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome(
                        ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.DISCARDED,
                        "incoming older than head", null, null, null));

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock,
                "test-secret-key-32-chars-minimum!",
                nullProvider(), mergeProv);

        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.5");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                principal("nurseC"), req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "EVENT",
                        "entityRef", "event-1",
                        "payload", Map.of("status", "completed"),
                        "mergeHint", Map.of(
                                "logicalKey", "EVENT:event-1",
                                "clientTimestamp", "2026-12-25T09:00:00Z")));
        assertEquals(200, resp.getStatusCode().value());
        assertEquals("LWW_DISCARDED", resp.getBody().get("status"));
        verify(journal, org.mockito.Mockito.never()).insert(any());
    }

    /** ADR-0042 Phase B -- when the MergeDispatcher returns
     *  INSERT_AND_DISPLACED the controller inserts + emits a
     *  PEER_OPERATION_LWW_DISPLACED_HEAD audit event with both opIds. */
    @Test
    @SuppressWarnings("unchecked")
    void insertsAndAuditsDisplacementOnLwwWinner() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);
        when(journal.findByClientOperationId(any())).thenReturn(Optional.empty());

        final UUID displacedOp = UUID.randomUUID();
        final ug.ac.mak.der.data.merge.MergeDispatcher merge =
                mock(ug.ac.mak.der.data.merge.MergeDispatcher.class);
        final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> mergeProv =
                mock(ObjectProvider.class);
        when(mergeProv.getIfAvailable()).thenReturn(merge);
        when(merge.classify(any(), any(), any())).thenReturn(
                new ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome(
                        ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.INSERT_AND_DISPLACED,
                        null, displacedOp, null, null));

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock,
                "test-secret-key-32-chars-minimum!",
                nullProvider(), mergeProv);

        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.6");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                principal("nurseD"), req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "EVENT",
                        "entityRef", "event-1",
                        "payload", Map.of("status", "completed"),
                        "mergeHint", Map.of(
                                "logicalKey", "EVENT:event-1",
                                "clientTimestamp", "2026-12-25T13:00:00Z")));
        assertEquals(202, resp.getStatusCode().value());
        verify(journal).insert(any());
        // Expect two audit events: LWW_DISPLACED_HEAD + the standard ACCEPTED.
        org.mockito.Mockito.verify(audit, org.mockito.Mockito.times(2)).append(any(), any());
    }

    /** ADR-0042 Phase C -- when the MergeDispatcher returns INSERT_AND_SUMMED
     *  the controller MUST journal-insert + emit PEER_OPERATION_COMMUTATIVE_MERGED
     *  audit event with runningSum + contributorCount. */
    @Test
    @SuppressWarnings("unchecked")
    void insertsAndAuditsCommutativeFold() {
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final ObjectProvider<OrgUnitBindingService> bindingProvider = mock(ObjectProvider.class);
        when(bindingProvider.getIfAvailable()).thenReturn(null);
        when(journal.findByClientOperationId(any())).thenReturn(Optional.empty());

        final ug.ac.mak.der.data.merge.MergeDispatcher merge =
                mock(ug.ac.mak.der.data.merge.MergeDispatcher.class);
        final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> mergeProv =
                mock(ObjectProvider.class);
        when(mergeProv.getIfAvailable()).thenReturn(merge);
        when(merge.classify(any(), any(), any())).thenReturn(
                new ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome(
                        ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.INSERT_AND_SUMMED,
                        null, null, new java.math.BigDecimal("28"), 3));

        final PeerOperationsController ctrl = new PeerOperationsController(
                journal, audit, bindingProvider, mapper, clock,
                "test-secret-key-32-chars-minimum!",
                nullProvider(), mergeProv);

        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.7");

        final ResponseEntity<Map<String, Object>> resp = ctrl.ingestPeerOperation(
                principal("nurseE"), req,
                Map.of(
                        "operationId", UUID.randomUUID().toString(),
                        "entityType", "AGGREGATE_DATA_VALUE",
                        "entityRef", "ds1:ouFac1:202612:dePatients:default",
                        "payload", Map.of("value", "14"),
                        "mergeHint", Map.of(
                                "logicalKey", "AGG:ds1:ouFac1:202612:dePatients:cocDefault",
                                "clientTimestamp", "2026-12-25T13:00:00Z",
                                "numericValue", 14)));
        assertEquals(202, resp.getStatusCode().value());
        verify(journal).insert(any());
        // Expect two audit events: COMMUTATIVE_MERGED + the standard ACCEPTED.
        org.mockito.Mockito.verify(audit, org.mockito.Mockito.times(2)).append(any(), any());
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

    @SuppressWarnings("unchecked")
    private static ObjectProvider<RevokedDeviceRepository> nullProvider() {
        final ObjectProvider<RevokedDeviceRepository> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(null);
        return op;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> nullMergeProvider() {
        final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(null);
        return op;
    }
}
