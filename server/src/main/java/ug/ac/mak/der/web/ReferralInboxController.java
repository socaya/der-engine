package ug.ac.mak.der.web;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.beans.factory.ObjectProvider;

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.tracker.referral.ReferralInboxEntry;
import ug.ac.mak.der.data.tracker.referral.ReferralInboxRepository;
import ug.ac.mak.der.data.tracker.referral.ReferralIngestService;

/** ADR-0027 alpha.5 adds resolve actions; alpha.6 adds accept-ingest. */
@RestController
@RequestMapping(path = "/edge-api/v1/referral/inbox", produces = MediaType.APPLICATION_JSON_VALUE)
public class ReferralInboxController {

    private final ReferralInboxRepository repo;
    private final ObjectProvider<ReferralIngestService> ingest;
    private final Clock clock;

    public ReferralInboxController(final ReferralInboxRepository repo,
                                     final ObjectProvider<ReferralIngestService> ingest,
                                     final Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.ingest = Objects.requireNonNull(ingest, "ingest");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(name = "limit", defaultValue = "100") final int limit) {
        final List<Map<String, Object>> rows = repo.findPending(limit).stream()
                .map(ReferralInboxController::toJson).toList();
        return ResponseEntity.ok(Map.of("entries", rows));
    }

    @PostMapping("/{inboxId}/accept")
    public ResponseEntity<Map<String, Object>> accept(final Authentication authentication,
                                                        @PathVariable("inboxId") final UUID inboxId,
                                                        final jakarta.servlet.http.HttpServletRequest http) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final var entry = repo.findById(inboxId);
        if (entry.isEmpty() || entry.get().status() != ReferralInboxEntry.Status.PENDING) {
            return ResponseEntity.notFound().build();
        }
        final ReferralIngestService ing = ingest.getIfAvailable();
        // V045 — ingest is mandatory on accept. Previously a missing service
        // silently marked the inbox entry ACCEPTED without any data landing,
        // so operators believed the referral had been processed. Fail loud
        // instead so they can act (restart with the ingest bean, re-queue).
        if (ing == null) {
            return ResponseEntity.status(503).body(Map.of(
                    "code", "INGEST_UNAVAILABLE",
                    "message", "referral ingest service is not available on this edge; "
                        + "cannot accept — try again after the service bean is wired "
                        + "or dismiss instead"));
        }
        final boolean ingested;
        try {
            ingested = ing.ingest(entry.get(), principal.userId(),
                    http.getRemoteAddr(), http.getHeader("User-Agent"));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(502).body(Map.of(
                    "code", "INGEST_FAILED",
                    "message", "referral ingest threw: " + ex.getMessage()));
        }
        if (!ingested) {
            return ResponseEntity.status(502).body(Map.of(
                    "code", "INGEST_REJECTED",
                    "message", "ingest returned false — payload may be malformed; "
                        + "inbox entry left PENDING for retry"));
        }
        repo.markResolved(inboxId, ReferralInboxEntry.Status.ACCEPTED,
                principal.userId(), Instant.now(clock));
        return ResponseEntity.ok(Map.of("inboxId", inboxId.toString(),
                "status", "ACCEPTED", "ingested", true));
    }

    @PostMapping("/{inboxId}/dismiss")
    public ResponseEntity<Map<String, Object>> dismiss(final Authentication authentication,
                                                         @PathVariable("inboxId") final UUID inboxId) {
        return resolve(authentication, inboxId, ReferralInboxEntry.Status.DISMISSED);
    }

    private ResponseEntity<Map<String, Object>> resolve(final Authentication authentication,
                                                          final UUID inboxId,
                                                          final ReferralInboxEntry.Status status) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final int rows = repo.markResolved(inboxId, status, principal.userId(), Instant.now(clock));
        if (rows == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("inboxId", inboxId.toString(),
                "status", status.name()));
    }

    private static Map<String, Object> toJson(final ReferralInboxEntry e) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("inboxId", e.inboxId().toString());
        m.put("kind", e.kind().name());
        m.put("sourceRef", e.sourceRef());
        m.put("boundOrgUnit", e.boundOrgUnit());
        m.put("discoveredAt", e.discoveredAt().toString());
        m.put("status", e.status().name());
        // §2.3.110 R-AE — present when the referral has been ACCEPTED
        // on or after V081. Enables the "Workflows › View ingest run
        // ↗" affordance in MockupReferralDetail.
        m.put("ingestRunId", e.ingestRunId() == null ? null : e.ingestRunId().toString());
        return m;
    }
}
