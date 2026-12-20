package ug.ac.mak.der.dhis2emulator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.orgunit.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflows.tracker.Enrollment;
import ug.ac.mak.der.workflows.tracker.EnrollmentRepository;
import ug.ac.mak.der.workflows.tracker.TrackedEntityRepository;
import ug.ac.mak.der.workflows.tracker.TrackerEventRepository;
import ug.ac.mak.der.workflows.tracker.TrackerRelationship;
import ug.ac.mak.der.workflows.tracker.TrackerRelationshipRepository;

/** Scoped local Tracker exports. Supports the single-OU DER model.
 * Explicitly rejects unknown filters rather than broadening queries. */
@RestController
public class TrackerSubresourceController {
    private final EnrollmentRepository enrollments;
    private final TrackerRelationshipRepository relationships;
    private final TrackedEntityRepository entities;
    private final TrackerEventRepository events;
    private final OrgUnitBindingService scope;

    public TrackerSubresourceController(final EnrollmentRepository enrollments,
            final TrackerRelationshipRepository relationships, final TrackedEntityRepository entities,
            final TrackerEventRepository events, final OrgUnitBindingService scope) {
        this.enrollments = enrollments;
        this.relationships = relationships;
        this.entities = entities;
        this.events = events;
        this.scope = scope;
    }

    @GetMapping("/api/tracker/enrollments")
    public ResponseEntity<Map<String, Object>> enrollments(final Authentication auth,
            @RequestParam final Map<String,String> params) {
        final String ou = orgUnit(auth);
        if (ou == null) {
            return ResponseEntity.status(403).build();
        }
        if (!Set.of("orgUnits", "orgUnit", "orgUnitMode", "program", "trackedEntity",
                "status", "page", "pageSize", "paging", "totalPages", "fields").containsAll(params.keySet())
                || !Set.of("SELECTED", "ACCESSIBLE", "CAPTURE").contains(params.getOrDefault("orgUnitMode", "SELECTED"))) {
            return bad("Unsupported enrollment filter or organisation unit mode");
        }
        final String requested = params.getOrDefault("orgUnits", params.get("orgUnit"));
        final var rows = enrollments.findInOrgUnit(ou).stream()
                .filter(e -> requested == null || Arrays.asList(requested.split(",")).contains(ou))
                .filter(e -> match(params.get("trackedEntity"), e.teiUid())
                        && match(params.get("program"), e.programUid()) && match(params.get("status"), e.status().name()))
                .map(TrackerSubresourceController::enrollmentShape).toList();
        return collection("enrollments", rows, params);
    }

    @GetMapping("/api/tracker/enrollments/{uid}")
    public ResponseEntity<Map<String, Object>> enrollment(final Authentication auth,
            @PathVariable final String uid, @RequestParam(required=false) final String fields) {
        final String ou = orgUnit(auth);
        if (ou == null) {
            return ResponseEntity.status(403).build();
        }
        return enrollments.findById(uid).filter(e -> ou.equals(e.orgUnitUid()))
                .map(e -> ResponseEntity.ok(project(enrollmentShape(e), fields)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/api/tracker/relationships")
    public ResponseEntity<Map<String, Object>> relationships(final Authentication auth,
            @RequestParam final Map<String,String> params) {
        final String ou = orgUnit(auth);
        if (ou == null) {
            return ResponseEntity.status(403).build();
        }
        if (!Set.of("trackedEntity", "enrollment", "event", "relationshipType",
                "page", "pageSize", "paging", "totalPages", "fields").containsAll(params.keySet())) {
            return bad("Unsupported relationship filter");
        }
        final var keys = List.of("trackedEntity","enrollment","event").stream().filter(params::containsKey).toList();
        if (keys.size() != 1) {
            return bad("Exactly one relationship endpoint is required");
        }
        final String key = keys.getFirst();
        final var type = switch (key) {
            case "trackedEntity" -> TrackerRelationship.EntityType.TRACKED_ENTITY;
            case "enrollment" -> TrackerRelationship.EntityType.ENROLLMENT;
            default -> TrackerRelationship.EntityType.EVENT;
        };
        final String uid = params.get(key);
        if (!visible(type, uid, ou)) {
            return ResponseEntity.notFound().build();
        }
        final var rows = relationships.findNativeForEntity(type, uid).stream()
                .filter(r -> match(params.get("relationshipType"),r.relationshipType()) && visible(r,ou))
                .map(TrackerSubresourceController::relationshipShape).toList();
        return collection("relationships", rows, params);
    }

    @GetMapping("/api/tracker/relationships/{uid}")
    public ResponseEntity<Map<String, Object>> relationship(final Authentication auth,
            @PathVariable final String uid, @RequestParam(required=false) final String fields) {
        final String ou = orgUnit(auth);
        if (ou == null) {
            return ResponseEntity.status(403).build();
        }
        return relationships.findById(uid).filter(r -> !r.isDeleted() && r.relClass().syncsToCentral() && visible(r,ou))
                .map(r -> ResponseEntity.ok(project(relationshipShape(r),fields)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private String orgUnit(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return null;
        }
        final var effective = scope.effectiveScopeFor(principal.userId());
        return switch (effective.state()) {
            case SCOPE_ASSIGNED -> effective.narrowedOu() == null ? null : effective.narrowedOu().orgUnitId();
            case NO_ASSIGNMENT -> effective.binding().orgUnitId();
            default -> null;
        };
    }

    private boolean visible(final TrackerRelationship r, final String ou) {
        return visible(r.fromEntityType(),r.fromEntityUid(),ou) && visible(r.toEntityType(),r.toEntityUid(),ou);
    }

    private boolean visible(final TrackerRelationship.EntityType type, final String uid, final String ou) {
        final Optional<String> owner = switch (type) {
            case TRACKED_ENTITY -> entities.findById(uid).map(TrackedEntityRepository.TrackedEntity::orgUnitUid);
            case ENROLLMENT -> enrollments.findById(uid).map(Enrollment::orgUnitUid);
            case EVENT -> events.findById(uid).map(e -> e.orgUnitUid());
        };
        return owner.filter(ou::equals).isPresent();
    }

    private static boolean match(final String filter, final String value) {
        return filter == null || filter.equals(value);
    }

    static Map<String,Object> enrollmentShape(final Enrollment e) {
        final Map<String,Object> m = new LinkedHashMap<>();
        m.put("enrollment",e.enrollmentUid());
        m.put("trackedEntity",e.teiUid());
        m.put("program",e.programUid());
        m.put("orgUnit",e.orgUnitUid());
        m.put("status",e.status().name());
        m.put("enrolledAt",e.enrollmentDate().toString());
        m.put("occurredAt",e.incidentDate() == null ? null : e.incidentDate().toString());
        m.put("createdAt",e.createdAt().toString());
        m.put("updatedAt",e.updatedAt().toString());
        return m;
    }

    static Map<String,Object> relationshipShape(final TrackerRelationship r) {
        return Map.of("relationship",r.relationshipUid(),"relationshipType",r.relationshipType(),
                "bidirectional",r.bidirectional(),"createdAt",r.createdAt().toString(),
                "updatedAt",r.updatedAt().toString(),
                "from",endpoint(r.fromEntityType(),r.fromEntityUid()),
                "to",endpoint(r.toEntityType(),r.toEntityUid()));
    }

    private static Map<String,Object> endpoint(final TrackerRelationship.EntityType type, final String uid) {
        final String key = switch (type) {
            case TRACKED_ENTITY -> "trackedEntity";
            case ENROLLMENT -> "enrollment";
            case EVENT -> "event";
        };
        return Map.of(key,Map.of(key,uid));
    }

    // Top-level fields plus nested endpoint references. Nested expansion
    // never fetches a second record or exposes clinical attributes.
    static Map<String,Object> project(final Map<String,Object> row, final String fields) {
        if (fields == null || fields.isBlank() || fields.equals("*")) {
            return row;
        }
        final List<String> selectors = new ArrayList<>();
        int depth=0, start=0;
        for (int i=0;i<fields.length();i++) {
            final char ch=fields.charAt(i);
            if (ch=='[') {
                depth++;
            }
            if (ch==']') {
                depth--;
            }
            if (ch==',' && depth==0) {
                selectors.add(fields.substring(start,i));
                start=i+1;
            }
        }
        selectors.add(fields.substring(start));
        final Map<String,Object> out = new LinkedHashMap<>();
        if (selectors.contains("*")) {
            out.putAll(row);
        }
        for (String field : selectors) {
            final String name=field.split("\\[",2)[0].trim();
            if (name.startsWith("!")) {
                out.remove(name.substring(1));
            } else if (row.containsKey(name)) {
                out.put(name,row.get(name));
            }
        }
        return out;
    }

    static ResponseEntity<Map<String,Object>> collection(final String key, final List<Map<String,Object>> rows,
                                                          final Map<String,String> params) {
        final int page, size;
        try {
            page=Integer.parseInt(params.getOrDefault("page","1"));
            size=Integer.parseInt(params.getOrDefault("pageSize","50"));
        } catch (NumberFormatException ex) {
            return bad("Invalid pagination");
        }
        if (page<1 || size<1 || size>500) {
            return bad("Invalid pagination");
        }
        final boolean paging=!"false".equals(params.get("paging"));
        final int start=paging ? (int)Math.min((long)(page-1)*size,rows.size()) : 0;
        final int end=paging ? Math.min(start+size,rows.size()) : rows.size();
        final var records=rows.subList(start,end).stream().map(r -> project(r,params.get("fields"))).toList();
        final Map<String,Object> body=new LinkedHashMap<>();
        body.put(key,records);
        body.put("instances",records);
        if (paging) {
            body.put("pager",Map.of("page",page,"pageSize",size,"total",rows.size(),
                "pageCount",(rows.size()+size-1)/size));
        }
        return ResponseEntity.ok(body);
    }

    private static ResponseEntity<Map<String,Object>> bad(final String message) {
        return ResponseEntity.badRequest().body(Map.of("message",message));
    }
}
