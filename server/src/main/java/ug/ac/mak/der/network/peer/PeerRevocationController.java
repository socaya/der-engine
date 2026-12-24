package ug.ac.mak.der.network.peer;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;

/**
 * Post-Phase-6 P2P hardening -- admin revocation surface for peer
 * devices. Flipping a deviceId in here blocks the device from
 * carrying peer operations ({@link PeerOperationsController}) before
 * its 24h attestation naturally expires.
 *
 * <p>Admin-only. All transitions audit through
 * {@link SecurityAuditRepository}.</p>
 */
@RestController
@RequestMapping(path = "/edge-api/v1/peer-lifecycle/revoked",
                 produces = MediaType.APPLICATION_JSON_VALUE)
public class PeerRevocationController {

    private final RevokedDeviceRepository repo;
    private final SecurityAuditRepository audit;
    private final Clock clock;

    public PeerRevocationController(final RevokedDeviceRepository repo,
                                      final SecurityAuditRepository audit,
                                      final Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> list() {
        final List<Map<String, Object>> out = repo.listAll().stream()
                .map(r -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("deviceId", r.deviceId());
                    m.put("revokedAt", r.revokedAt().toString());
                    m.put("revokedBy", r.revokedBy() == null ? null : r.revokedBy().toString());
                    m.put("reason", r.reason());
                    return m;
                })
                .toList();
        return ResponseEntity.ok(out);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> revoke(
            @RequestBody final Map<String, Object> body,
            final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String deviceId = body == null ? null : stringOrNull(body.get("deviceId"));
        if (deviceId == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "DEVICE_ID_REQUIRED",
                    "message", "deviceId is required"));
        }
        final String reason = body == null ? null : stringOrNull(body.get("reason"));
        final boolean added = repo.revoke(deviceId, principal.userId(), reason);
        audit.append(new AuditEvent(
                "PEER_DEVICE_REVOKED",
                added ? AuditEvent.Outcome.SUCCESS : AuditEvent.Outcome.SUCCESS,
                principal.userId(), null, null, null,
                Map.of(
                        "deviceId", deviceId,
                        "reason", reason == null ? "" : reason,
                        "alreadyRevoked", String.valueOf(!added))),
                Instant.now(clock));
        return ResponseEntity.ok(Map.of(
                "status", added ? "REVOKED" : "ALREADY_REVOKED",
                "deviceId", deviceId));
    }

    @DeleteMapping(path = "/{deviceId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> unrevoke(
            @PathVariable("deviceId") final String deviceId,
            final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final boolean removed = repo.unrevoke(deviceId);
        if (!removed) {
            return ResponseEntity.notFound().build();
        }
        audit.append(new AuditEvent(
                "PEER_DEVICE_UNREVOKED",
                AuditEvent.Outcome.SUCCESS,
                principal.userId(), null, null, null,
                Map.of("deviceId", deviceId)),
                Instant.now(clock));
        return ResponseEntity.ok(Map.of(
                "status", "RESTORED",
                "deviceId", deviceId));
    }

    private static String stringOrNull(final Object o) {
        if (o == null) {
            return null;
        }
        final String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }
}
