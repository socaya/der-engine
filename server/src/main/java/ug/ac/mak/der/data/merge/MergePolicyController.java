package ug.ac.mak.der.data.merge;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    public MergePolicyController(final MergePolicyRepository repo) {
        this.repo = Objects.requireNonNull(repo, "repo");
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
