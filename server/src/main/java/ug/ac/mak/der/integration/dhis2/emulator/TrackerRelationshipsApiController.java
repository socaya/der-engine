package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.tracker.TrackerRelationship;
import ug.ac.mak.der.data.tracker.TrackerRelationshipRepository;

/**
 * Gap-#3 — DHIS2 2.44 {@code GET /api/tracker/relationships}.
 *
 * <p>DHIS2's relationship list is always scoped to one entity (TEI,
 * enrolment or event) to prevent unbounded scans; the controller
 * enforces that and returns 400 when none is supplied. Supports
 * {@code relationshipType}, {@code direction=from | to | both}
 * (default {@code both}), {@code includeDeleted}, and the standard
 * pager ({@code page}, {@code pageSize}, {@code order}).
 *
 * <p>Response shape matches DHIS2:
 * {@code { pager: {...}, relationships: [...] }}. Each relationship
 * is projected with {@code relationship}, {@code relationshipType},
 * {@code bidirectional}, {@code from: { trackedEntity|enrollment|
 * event }}, {@code to: {...}}, {@code createdAt}, {@code updatedAt}.
 *
 * <p>The DER-native {@code /edge-api/v1/tracker/relationships} on
 * {@link ug.ac.mak.der.data.tracker.TrackerRelationshipController} is
 * untouched — admin UI still uses it for cursor-paginated per-entity
 * drilldown. Both routes share the repository.
 */
@RestController
@RequestMapping(path = "/api/tracker/relationships",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerRelationshipsApiController {

    private static final int MAX_PAGE_SIZE = 500;

    private final TrackerRelationshipRepository repo;

    public TrackerRelationshipsApiController(final TrackerRelationshipRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            final Authentication authentication,
            @RequestParam(value = "trackedEntity", required = false) final String trackedEntity,
            @RequestParam(value = "enrollment", required = false) final String enrollment,
            @RequestParam(value = "event", required = false) final String event,
            @RequestParam(value = "relationshipType", required = false) final String relationshipType,
            @RequestParam(value = "direction", defaultValue = "both") final String direction,
            @RequestParam(value = "includeDeleted", defaultValue = "false") final boolean includeDeleted,
            @RequestParam(value = "page", defaultValue = "1") final int page,
            @RequestParam(value = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(value = "order", defaultValue = "createdAt:desc") final String order) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final boolean hasAnyScope = (trackedEntity != null && !trackedEntity.isBlank())
                || (enrollment != null && !enrollment.isBlank())
                || (event != null && !event.isBlank());
        if (!hasAnyScope) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "SCOPE_REQUIRED",
                    "message",
                    "one of trackedEntity, enrollment or event is required"));
        }
        if (!List.of("from", "to", "both").contains(
                direction.toLowerCase(java.util.Locale.ROOT))) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_PARAM",
                    "message", "direction must be from, to or both"));
        }
        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        final int offset   = (safePage - 1) * safeSize;

        final TrackerRelationshipRepository.Filter filter =
                new TrackerRelationshipRepository.Filter(
                        trackedEntity, enrollment, event,
                        relationshipType, direction, includeDeleted, order);
        final int total = repo.countBy(filter);
        final List<TrackerRelationship> rows = repo.findBy(filter, offset, safeSize);

        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("pageCount", total == 0 ? 1 : (total + safeSize - 1) / safeSize);
        pager.put("total", total);

        final List<Map<String, Object>> serialized = rows.stream()
                .map(TrackerRelationshipsApiController::toJson)
                .toList();
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("pager", pager);
        body.put("relationships", serialized);
        body.put("instances", serialized);
        return ResponseEntity.ok(body);
    }

    private static Map<String, Object> toJson(final TrackerRelationship r) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("relationship", r.relationshipUid());
        out.put("relationshipType", r.relationshipType());
        out.put("bidirectional", r.bidirectional());
        out.put("from", entityRef(r.fromEntityType(), r.fromEntityUid()));
        out.put("to", entityRef(r.toEntityType(), r.toEntityUid()));
        out.put("createdAt", r.createdAt().toString());
        out.put("updatedAt", r.updatedAt().toString());
        if (r.deletedAt() != null) {
            out.put("deletedAt", r.deletedAt().toString());
        }
        return out;
    }

    /** DHIS2 wraps the entity reference in a one-key map keyed by the
     *  type: {@code { trackedEntity: "<uid>" }},
     *  {@code { enrollment: "<uid>" }}, {@code { event: "<uid>" }}. */
    private static Map<String, Object> entityRef(
            final TrackerRelationship.EntityType type, final String uid) {
        final String key = switch (type) {
            case TRACKED_ENTITY       -> "trackedEntity";
            case ENROLLMENT           -> "enrollment";
            case EVENT                -> "event";
        };
        return Map.of(key, uid);
    }
}
