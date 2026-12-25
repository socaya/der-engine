package ug.ac.mak.der.network.peer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.data.aggregate.OperationJournalEntry;
import ug.ac.mak.der.data.aggregate.OperationJournalRepository;

/**
 * Proposal §2.3 & §3.3 — Authenticated peer attestation & dedicated peer
 * operation ingestion endpoint.
 *
 * <p>Separates transport discovery from authorisation:
 * <ul>
 *   <li>{@code GET /edge-api/v1/auth/peer-attestation} issues a short-lived
 *       HMAC-SHA256 signed attestation binding {@code (deviceId, userId,
 *       username, roles, boundOrgUnitId)} for offline peer handshakes.</li>
 *   <li>{@code POST /edge-api/v1/peer/operations} receives peer-carried
 *       operations after DER Server recovery, authenticates the carrier,
 *       verifies the originator's attestation &amp; OU binding, deduplicates
 *       by {@code operationId}, and records separate originator vs. carrier
 *       provenance in {@code der.operation_journal}.</li>
 * </ul>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class PeerOperationsController {

    private static final Duration ATTESTATION_TTL = Duration.ofHours(24);

    private final OperationJournalRepository journal;
    private final SecurityAuditRepository audit;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final byte[] hmacKey;
    /** Post-Phase-6 P2P hardening -- optional revocation list. When
     *  present, a revoked carrier or originator deviceId fails the
     *  ingest with HTTP 403 before the journal is touched. */
    private final ObjectProvider<RevokedDeviceRepository> revocationProvider;
    /** ADR-0042 Phase B -- optional merge dispatcher. When present +
     *  the merge policy for the entity type is LWW + body carries a
     *  mergeHint, the controller takes the LWW branch (either
     *  displaces the current head or discards the incoming op).
     *  Absent -> pre-ADR-0042 MANUAL fallback path (unchanged). */
    private final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> mergeProvider;

    public PeerOperationsController(
            final OperationJournalRepository journal,
            final SecurityAuditRepository audit,
            final ObjectProvider<OrgUnitBindingService> bindingProvider,
            final ObjectMapper mapper,
            final Clock clock,
            @Value("${der.peer.secret-key:der-peer-attestation-ephemeral}") final String secretKey,
            final ObjectProvider<RevokedDeviceRepository> revocationProvider,
            final ObjectProvider<ug.ac.mak.der.data.merge.MergeDispatcher> mergeProvider) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.bindingProvider = Objects.requireNonNull(bindingProvider, "bindingProvider");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.hmacKey = deriveKey(secretKey);
        this.revocationProvider = Objects.requireNonNull(revocationProvider, "revocationProvider");
        this.mergeProvider = Objects.requireNonNull(mergeProvider, "mergeProvider");
    }

    @GetMapping("/edge-api/v1/auth/peer-attestation")
    public ResponseEntity<Map<String, Object>> issueAttestation(
            final Authentication auth,
            final HttpServletRequest http) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Instant now = Instant.now(clock);
        final Instant exp = now.plus(ATTESTATION_TTL);
        final String deviceId = Optional.ofNullable(http.getHeader("X-DER-Device-Id"))
                .filter(s -> !s.isBlank())
                .orElse("browser-" + principal.userId().toString().substring(0, 8));
        final String boundOu = resolveBoundOrgUnit();
        final List<String> roles = principal.user().roles().stream()
                .map(Enum::name).sorted().toList();

        final String canonical = canonicalPayload(
                deviceId, principal.userId().toString(), principal.user().username(),
                String.join(",", roles), boundOu, now.toString(), exp.toString());
        final String sig = sign(canonical);

        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceId", deviceId);
        body.put("userId", principal.userId().toString());
        body.put("username", principal.user().username());
        body.put("roles", roles);
        body.put("boundOrgUnitId", boundOu);
        body.put("issuedAt", now.toString());
        body.put("expiresAt", exp.toString());
        body.put("signature", sig);
        return ResponseEntity.ok(body);
    }

    @PostMapping(path = "/edge-api/v1/peer/operations",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> ingestPeerOperation(
            final Authentication auth,
            final HttpServletRequest http,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal carrier)) {
            return ResponseEntity.status(401).build();
        }
        if (body == null || body.get("operationId") == null || body.get("entityType") == null
                || body.get("payload") == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PEER_OPERATION",
                    "message", "operationId, entityType, and payload are required"));
        }

        final UUID clientOpId;
        try {
            clientOpId = UUID.fromString(String.valueOf(body.get("operationId")));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_OPERATION_ID",
                    "message", "operationId must be a valid UUID"));
        }

        // Revocation check -- consult the optional device-revocation
        // list. The carrier's deviceId comes from the HTTP header; the
        // originator's comes from either the attestation payload or
        // the flat body.originDeviceId. Either one being revoked fails
        // the ingest with 403 before touching the journal.
        final String carrierDeviceIdHeader = Optional.ofNullable(http.getHeader("X-DER-Device-Id"))
                .filter(s -> !s.isBlank()).orElse(null);
        final String originDeviceIdHeader = stringOrNull(body.get("originDeviceId"));
        final String preCheckOrigin = body.get("attestation") instanceof Map<?, ?> att
                ? stringOrNull(att.get("deviceId")) : originDeviceIdHeader;
        final RevokedDeviceRepository revocations = revocationProvider.getIfAvailable();
        if (revocations != null) {
            final String revoked =
                    revocations.isRevoked(carrierDeviceIdHeader) ? carrierDeviceIdHeader
                    : revocations.isRevoked(preCheckOrigin)       ? preCheckOrigin
                    : null;
            if (revoked != null) {
                audit.append(new AuditEvent(
                        "PEER_OPERATION_REJECTED",
                        AuditEvent.Outcome.DENIED,
                        carrier.userId(), null, http.getRemoteAddr(), null,
                        Map.of(
                                "operationId", clientOpId.toString(),
                                "reason", "device revoked",
                                "revokedDeviceId", revoked)),
                        Instant.now(clock));
                return ResponseEntity.status(403).body(Map.of(
                        "code", "PEER_DEVICE_REVOKED",
                        "message", "device is revoked",
                        "deviceId", revoked));
            }
        }

        // Verify optional signed peer attestation when supplied.
        UUID originUserId = carrier.userId();
        String originDeviceId = originDeviceIdHeader;
        if (body.get("attestation") instanceof Map<?, ?> att) {
            final String verifiedErr = verifyAttestation(att);
            if (verifiedErr != null) {
                audit.append(new AuditEvent(
                        "PEER_OPERATION_REJECTED",
                        AuditEvent.Outcome.DENIED,
                        carrier.userId(), null, http.getRemoteAddr(), null,
                        Map.of("operationId", clientOpId.toString(), "reason", verifiedErr)),
                        Instant.now(clock));
                return ResponseEntity.status(403).body(Map.of(
                        "code", "PEER_ATTESTATION_INVALID",
                        "message", verifiedErr));
            }
            originUserId = UUID.fromString(String.valueOf(att.get("userId")));
            originDeviceId = String.valueOf(att.get("deviceId"));
        }

        // Idempotency check — duplicate peer delivery is a clean no-op.
        final Optional<OperationJournalEntry> existing =
                journal.findByClientOperationId(clientOpId);
        if (existing.isPresent()) {
            return ResponseEntity.ok(Map.of(
                    "status", "DUPLICATE_IGNORED",
                    "operationId", existing.get().operationId().toString(),
                    "clientOperationId", clientOpId.toString()));
        }

        final OperationJournalEntry.EntityType entityType;
        try {
            entityType = OperationJournalEntry.EntityType.valueOf(
                    String.valueOf(body.get("entityType")).toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "UNKNOWN_ENTITY_TYPE",
                    "message", "unsupported entityType"));
        }

        final String entityRef = Optional.ofNullable(stringOrNull(body.get("entityRef")))
                .orElse(clientOpId.toString());
        final JsonNode payloadNode = mapper.valueToTree(body.get("payload"));
        final Instant now = Instant.now(clock);
        final UUID journalOpId = UUID.randomUUID();
        final String carrierDeviceId = Optional.ofNullable(http.getHeader("X-DER-Device-Id"))
                .orElse("carrier-" + carrier.userId().toString().substring(0, 8));

        // ADR-0042 Phase B -- consult the merge dispatcher BEFORE inserting.
        // When the policy for this entity type is LWW + the body carries a
        // parseable mergeHint, the dispatcher may discard the operation
        // (incoming older than head) or record a displacement.
        final ug.ac.mak.der.data.merge.MergeDispatcher merge =
                mergeProvider == null ? null : mergeProvider.getIfAvailable();
        ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome mergeOutcome = null;
        if (merge != null) {
            final ug.ac.mak.der.data.merge.MergeDispatcher.MergeHint hint =
                    (body.get("mergeHint") instanceof Map<?, ?> rawHint)
                            ? ug.ac.mak.der.data.merge.MergeDispatcher.MergeHint.parse(rawHint)
                            : null;
            mergeOutcome = merge.classify(entityType.name(), hint, journalOpId);
            if (mergeOutcome.kind()
                    == ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.DISCARDED) {
                audit.append(new AuditEvent(
                        "PEER_OPERATION_LWW_DISCARDED",
                        AuditEvent.Outcome.SUCCESS,
                        originUserId, null, http.getRemoteAddr(), null,
                        Map.of(
                                "clientOperationId", clientOpId.toString(),
                                "entityType", entityType.name(),
                                "reason", mergeOutcome.reason() == null ? "" : mergeOutcome.reason())),
                        now);
                return ResponseEntity.ok(Map.of(
                        "status", "LWW_DISCARDED",
                        "clientOperationId", clientOpId.toString(),
                        "reason", mergeOutcome.reason() == null ? "" : mergeOutcome.reason()));
            }
        }

        journal.insert(new OperationJournalEntry(
                journalOpId, entityType, entityRef, payloadNode,
                OperationJournalEntry.State.PENDING, 0, null,
                originUserId, now, now, null, null));
        journal.stampProvenance(
                journalOpId,
                clientOpId,
                originDeviceId,
                body.get("baseRevision") instanceof Number n ? n.intValue() : null,
                body.get("metadataSnapshotId") instanceof Number n ? n.longValue() : null,
                carrierDeviceId);

        // Audit the LWW displacement AFTER the journal insert succeeds so
        // the displaced + displacing operation ids are both referentially
        // valid. INSERT_AND_SET_HEAD (first writer) needs no extra audit;
        // the standard PEER_OPERATION_ACCEPTED event below covers it.
        if (mergeOutcome != null
                && mergeOutcome.kind()
                == ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.INSERT_AND_DISPLACED) {
            audit.append(new AuditEvent(
                    "PEER_OPERATION_LWW_DISPLACED_HEAD",
                    AuditEvent.Outcome.SUCCESS,
                    originUserId, null, http.getRemoteAddr(), null,
                    Map.of(
                            "clientOperationId", clientOpId.toString(),
                            "displacingOperationId", journalOpId.toString(),
                            "displacedOperationId",
                                    mergeOutcome.displacedOperationId() == null
                                            ? "" : mergeOutcome.displacedOperationId().toString(),
                            "entityType", entityType.name())),
                    now);
        }
        // ADR-0042 Phase C -- audit COMMUTATIVE folds. The dispatcher has
        // already updated commutative_head + written a merge_provenance
        // row keyed by this journalOpId; the audit event captures the
        // running total so operators have a scroll-back of "what did this
        // merge look like at the time".
        if (mergeOutcome != null
                && mergeOutcome.kind()
                == ug.ac.mak.der.data.merge.MergeDispatcher.LwwOutcome.Kind.INSERT_AND_SUMMED) {
            audit.append(new AuditEvent(
                    "PEER_OPERATION_COMMUTATIVE_MERGED",
                    AuditEvent.Outcome.SUCCESS,
                    originUserId, null, http.getRemoteAddr(), null,
                    Map.of(
                            "clientOperationId", clientOpId.toString(),
                            "mergedOperationId", journalOpId.toString(),
                            "runningSum",
                                    mergeOutcome.runningSum() == null
                                            ? "" : mergeOutcome.runningSum().toPlainString(),
                            "contributorCount",
                                    mergeOutcome.contributorCount() == null
                                            ? "" : mergeOutcome.contributorCount().toString(),
                            "entityType", entityType.name())),
                    now);
        }

        audit.append(new AuditEvent(
                "PEER_OPERATION_ACCEPTED",
                AuditEvent.Outcome.SUCCESS,
                originUserId, null, http.getRemoteAddr(), null,
                Map.of(
                        "operationId", journalOpId.toString(),
                        "clientOperationId", clientOpId.toString(),
                        "originDeviceId", originDeviceId == null ? "" : originDeviceId,
                        "carrierDeviceId", carrierDeviceId,
                        "entityType", entityType.name())),
                now);

        return ResponseEntity.accepted().body(Map.of(
                "status", "ACCEPTED",
                "operationId", journalOpId.toString(),
                "clientOperationId", clientOpId.toString()));
    }

    private String verifyAttestation(final Map<?, ?> att) {
        final String deviceId = stringOrNull(att.get("deviceId"));
        final String userId = stringOrNull(att.get("userId"));
        final String username = stringOrNull(att.get("username"));
        final String boundOu = stringOrNull(att.get("boundOrgUnitId"));
        final String issuedAt = stringOrNull(att.get("issuedAt"));
        final String expiresAt = stringOrNull(att.get("expiresAt"));
        final String sig = stringOrNull(att.get("signature"));
        if (deviceId == null || userId == null || username == null
                || issuedAt == null || expiresAt == null || sig == null) {
            return "incomplete attestation fields";
        }
        try {
            if (Instant.parse(expiresAt).isBefore(Instant.now(clock))) {
                return "attestation expired";
            }
        } catch (Exception ex) {
            return "invalid expiresAt";
        }
        final String localOu = resolveBoundOrgUnit();
        if (!localOu.isEmpty() && boundOu != null && !boundOu.isEmpty() && !localOu.equals(boundOu)) {
            return "organisation unit mismatch";
        }
        final String rolesCsv = att.get("roles") instanceof List<?> list
                ? list.stream().map(String::valueOf).sorted().reduce((a, b) -> a + "," + b).orElse("")
                : "";
        final String expected = sign(canonicalPayload(
                deviceId, userId, username, rolesCsv,
                boundOu == null ? "" : boundOu, issuedAt, expiresAt));
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sig.getBytes(StandardCharsets.UTF_8))) {
            return "invalid attestation signature";
        }
        return null;
    }

    private String resolveBoundOrgUnit() {
        final OrgUnitBindingService svc = bindingProvider.getIfAvailable();
        if (svc == null) {
            return "";
        }
        try {
            final EdgeOrgUnitBinding b = svc.current();
            return b != null && b.orgUnitId() != null ? b.orgUnitId() : "";
        } catch (Exception ex) {
            return "";
        }
    }

    private static String canonicalPayload(final String deviceId, final String userId,
                                           final String username, final String rolesCsv,
                                           final String boundOu, final String issuedAt,
                                           final String expiresAt) {
        return String.join("|", deviceId, userId, username, rolesCsv, boundOu, issuedAt, expiresAt);
    }

    private String sign(final String data) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("peer attestation sign failed", ex);
        }
    }

    private static byte[] deriveKey(final String secret) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("key derivation failed", ex);
        }
    }

    private static String stringOrNull(final Object o) {
        if (o == null) {
            return null;
        }
        final String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }
}
