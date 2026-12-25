package ug.ac.mak.der.data.merge;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.security.SecurityAuditRepository;

/**
 * ADR-0042 Phase A -- read-only admin surface for {@code merge_policy}.
 *
 * <p>Phase A ships only the GET endpoints so the admin UI can render
 * the seeded classes. Phase E adds a PUT / POST override path +
 * audit event emission.</p>
 */
@RestController
@RequestMapping(path = "/edge-api/v1/sync/merge-policy",
                 produces = MediaType.APPLICATION_JSON_VALUE)
public class MergePolicyController {

    private final MergePolicyRepository repo;
    /** Phase E: audit + clock are optional in sliced tests. */
    private final ObjectProvider<SecurityAuditRepository> auditProvider;
    private final ObjectProvider<Clock> clockProvider;

    public MergePolicyController(final MergePolicyRepository repo,
                                   final ObjectProvider<SecurityAuditRepository> auditProvider,
                                   final ObjectProvider<Clock> clockProvider) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.auditProvider = Objects.requireNonNull(auditProvider, "auditProvider");
        this.clockProvider = Objects.requireNonNull(clockProvider, "clockProvider");
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<Map<String, Object>>> list() {
        return ResponseEntity.ok(repo.listAll().stream().map(this::shape).toList());
    }

    @GetMapping(path = "/{entityType}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> get(@PathVariable("entityType") final String entityType) {
        return repo.find(entityType)
                .map((p) -> ResponseEntity.ok(shape(p)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * ADR-0042 Phase E -- admin override.
     *
     * <p>Idempotent upsert of the merge class + optional filter for one
     * entity type. Emits a {@code MERGE_POLICY_CHANGED} audit event
     * carrying the old + new class so operators can scroll back
     * through the override history.</p>
     *
     * <p>Request body:
     * <pre>{@code
     *   { "mergeClass":    "LWW" | "COMMUTATIVE" | "MANUAL",
     *     "appliesFilter": { ... optional JSON filter ... } }
     * }</pre>
     * The filter is not interpreted by this endpoint -- it is persisted
     * verbatim and consulted by Phase C+ logic when the dispatcher
     * runs.</p>
     */
    @PutMapping(path = "/{entityType}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> upsert(
            @PathVariable("entityType") final String entityType,
            @RequestBody final Map<String, Object> body,
            final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String rawClass = body == null ? null : stringOrNull(body.get("mergeClass"));
        if (rawClass == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "MERGE_CLASS_REQUIRED",
                    "message", "body.mergeClass is required (LWW | COMMUTATIVE | MANUAL)"));
        }
        final MergePolicyClass newClass;
        try {
            newClass = MergePolicyClass.valueOf(rawClass.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_MERGE_CLASS",
                    "message", "mergeClass must be one of LWW / COMMUTATIVE / MANUAL"));
        }
        final MergePolicyClass previousClass = repo.find(entityType)
                .map(MergePolicy::mergeClass).orElse(null);
        final Map<String, Object> filter = body.get("appliesFilter") instanceof Map
                ? (Map<String, Object>) body.get("appliesFilter") : Map.of();
        final MergePolicy saved = repo.upsert(entityType, newClass, filter, principal.userId());

        final SecurityAuditRepository audit = auditProvider.getIfAvailable();
        if (audit != null) {
            final Clock clock = clockProvider.getIfAvailable();
            audit.append(new AuditEvent(
                    "MERGE_POLICY_CHANGED",
                    AuditEvent.Outcome.SUCCESS,
                    principal.userId(), null, null, null,
                    Map.of(
                            "entityType", entityType,
                            "previousClass", previousClass == null ? "" : previousClass.name(),
                            "newClass", newClass.name(),
                            "hasFilter", String.valueOf(!filter.isEmpty()))),
                    clock == null ? Instant.now() : Instant.now(clock));
        }
        return ResponseEntity.ok(shape(saved));
    }

    private static String stringOrNull(final Object o) {
        if (o == null) {
            return null;
        }
        final String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    private Map<String, Object> shape(final MergePolicy p) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("entityType", p.entityType());
        m.put("mergeClass", p.mergeClass().name());
        m.put("appliesFilter", p.appliesFilter());
        m.put("updatedAt", p.updatedAt().toString());
        m.put("updatedBy", p.updatedBy() == null ? null : p.updatedBy().toString());
        return m;
    }
}
