package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.data.tracker.ActiveEnrollmentClashException;
import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository;
import ug.ac.mak.der.data.tracker.TrackerEvent;
import ug.ac.mak.der.data.tracker.TrackerRelationship;
import ug.ac.mak.der.data.tracker.TrackerRelationshipRepository;
import ug.ac.mak.der.data.tracker.TrackerService;

/**
 * Gap-#1 — DHIS2 2.44 combined-payload Tracker import.
 *
 * <p>Accepts the nested bundle shape stock DHIS2 apps POST to
 * {@code /api/tracker}:
 *
 * <pre>
 *   {
 *     "trackedEntities": [{
 *       "trackedEntity": "<uid>",
 *       "trackedEntityType": "<uid>",
 *       "orgUnit": "<uid>",
 *       "attributes": [{ "attribute": "<uid>", "value": "..." }],
 *       "enrollments": [{
 *         "enrollment": "<uid>", "program": "<uid>",
 *         "enrollmentDate": "...", "status": "ACTIVE",
 *         "events": [{ "event": "<uid>", "programStage": "<uid>",
 *                      "occurredAt": "...", "dataValues": [...] }]
 *       }]
 *     }],
 *     "events": [...], "enrollments": [...], "relationships": [...]
 *   }
 * </pre>
 *
 * <p>Flattens the nested payload into per-type lists, back-fills
 * cross-object references ({@code enrollment.trackedEntity} from the
 * parent TEI, {@code event.enrollment} from the parent enrolment)
 * and routes each row to the matching {@link TrackerService} upsert.
 * Returns an aggregated {@link Result} with per-type conflict
 * breakdowns so {@link EventsController} can surface the DHIS2
 * {@code ImportSummary} / {@code TrackerImportReport} unchanged.
 *
 * <p>Relationships are written directly through
 * {@link TrackerRelationshipRepository} because there is no service
 * wrapper for them today; adding one is a later refactor and does
 * not change the coordinator's public contract.
 */
@Service
public class TrackerImportCoordinator {

    private static final Logger LOG = LoggerFactory.getLogger(TrackerImportCoordinator.class);

    private final TrackerService trackerService;
    private final TrackerRelationshipRepository relationshipRepo;
    private final Clock clock;

    public TrackerImportCoordinator(final TrackerService trackerService,
                                     final TrackerRelationshipRepository relationshipRepo,
                                     final Clock clock) {
        this.trackerService = trackerService;
        this.relationshipRepo = relationshipRepo;
        this.clock = clock;
    }

    /**
     * Process a combined Tracker bundle with default
     * {@code CREATE_AND_UPDATE} strategy — equivalent to
     * {@code importBundle(bundle, Strategy.CREATE_AND_UPDATE, …)}.
     */
    public Result importBundle(final JsonNode bundle, final UUID actor,
                                 final String clientIp, final String userAgent) {
        return importBundle(bundle, Strategy.CREATE_AND_UPDATE,
                actor, clientIp, userAgent);
    }

    /**
     * Process a combined Tracker bundle. {@code bundle} is the raw
     * JSON tree so the coordinator can tolerate missing sections
     * (any top-level array is optional). Counts are per object type;
     * the controller aggregates them into the DHIS2 totals.
     *
     * <p>When {@code strategy == DELETE} the coordinator routes each
     * top-level row through the matching service's delete path
     * (soft-delete + tombstone journal entry) instead of upsert.
     * DHIS2 lets a bundle delete across all four tracker object
     * types in one call; we honour that here. Nested enrolments /
     * events under a trackedEntities row are silently ignored on
     * DELETE because deleting the parent TEI cascades at the DB
     * level (ON DELETE CASCADE on the FK).</p>
     */
    public Result importBundle(final JsonNode bundle, final Strategy strategy,
                                 final UUID actor, final String clientIp,
                                 final String userAgent) {
        if (strategy == Strategy.DELETE) {
            return deleteBundle(bundle, actor, clientIp, userAgent);
        }
        final List<Map<String, Object>> conflicts = new ArrayList<>();
        int teiCount = 0;
        int enrolCount = 0;
        int eventCount = 0;
        int relCount = 0;

        if (bundle == null || bundle.isMissingNode()) {
            return new Result(0, 0, 0, 0, conflicts);
        }

        final Instant now = Instant.now(clock);

        /* Top-level trackedEntities — may carry nested enrollments
         * which in turn may carry nested events. */
        final JsonNode teis = bundle.get("trackedEntities");
        if (teis != null && teis.isArray()) {
            for (int i = 0; i < teis.size(); i++) {
                final JsonNode node = teis.get(i);
                final String parentTeiUid = text(node, "trackedEntity");
                final TrackedEntityRepository.TrackedEntity tei =
                        buildTei(node, actor, now, conflicts, "trackedEntities[" + i + "]");
                if (tei != null) {
                    try {
                        trackerService.upsertTei(tei, actor, clientIp, userAgent);
                        teiCount++;
                    } catch (RuntimeException ex) {
                        conflicts.add(conflict(
                                "trackedEntities[" + i + "]", ex.getMessage()));
                        /* Don't process nested enrolments if the TEI
                         * itself failed — their parent reference would
                         * dangle. */
                        continue;
                    }
                }

                final JsonNode nestedEnrols = node.get("enrollments");
                if (nestedEnrols != null && nestedEnrols.isArray()) {
                    for (int j = 0; j < nestedEnrols.size(); j++) {
                        final JsonNode enNode = nestedEnrols.get(j);
                        final String path = "trackedEntities[" + i
                                + "].enrollments[" + j + "]";
                        final Enrollment enrol = buildEnrol(enNode, parentTeiUid,
                                actor, now, conflicts, path);
                        if (enrol == null) {
                            continue;
                        }
                        try {
                            trackerService.upsertEnrollment(enrol, actor, clientIp, userAgent);
                            enrolCount++;
                        } catch (ActiveEnrollmentClashException ex) {
                            conflicts.add(conflict(path,
                                    "ACTIVE enrolment clash: " + ex.getMessage()));
                            continue;
                        } catch (RuntimeException ex) {
                            conflicts.add(conflict(path, ex.getMessage()));
                            continue;
                        }
                        /* Events nested under the enrolment back-fill
                         * their enrollment UID from the parent. */
                        final JsonNode nestedEvents = enNode.get("events");
                        if (nestedEvents != null && nestedEvents.isArray()) {
                            for (int k = 0; k < nestedEvents.size(); k++) {
                                final JsonNode evNode = nestedEvents.get(k);
                                final String evPath = path + ".events[" + k + "]";
                                final TrackerEvent ev = buildEvent(evNode,
                                        enrol.enrollmentUid(), actor, now,
                                        conflicts, evPath);
                                if (ev == null) {
                                    continue;
                                }
                                try {
                                    trackerService.upsertEvent(ev, actor, clientIp, userAgent);
                                    eventCount++;
                                } catch (RuntimeException ex) {
                                    conflicts.add(conflict(evPath, ex.getMessage()));
                                }
                            }
                        }
                    }
                }
            }
        }

        /* Top-level enrollments (flat). */
        final JsonNode flatEnrols = bundle.get("enrollments");
        if (flatEnrols != null && flatEnrols.isArray()) {
            for (int i = 0; i < flatEnrols.size(); i++) {
                final JsonNode node = flatEnrols.get(i);
                final String path = "enrollments[" + i + "]";
                final Enrollment enrol = buildEnrol(node, null, actor, now,
                        conflicts, path);
                if (enrol == null) {
                    continue;
                }
                try {
                    trackerService.upsertEnrollment(enrol, actor, clientIp, userAgent);
                    enrolCount++;
                } catch (ActiveEnrollmentClashException ex) {
                    conflicts.add(conflict(path,
                            "ACTIVE enrolment clash: " + ex.getMessage()));
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        /* Top-level events (flat, tracker programme-stage events). */
        final JsonNode flatEvents = bundle.get("events");
        if (flatEvents != null && flatEvents.isArray()) {
            for (int i = 0; i < flatEvents.size(); i++) {
                final JsonNode node = flatEvents.get(i);
                final String path = "events[" + i + "]";
                final TrackerEvent ev = buildEvent(node, null, actor, now,
                        conflicts, path);
                if (ev == null) {
                    continue;
                }
                try {
                    trackerService.upsertEvent(ev, actor, clientIp, userAgent);
                    eventCount++;
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        /* Top-level relationships (no nesting under TEIs in DHIS2). */
        final JsonNode rels = bundle.get("relationships");
        if (rels != null && rels.isArray()) {
            for (int i = 0; i < rels.size(); i++) {
                final JsonNode node = rels.get(i);
                final String path = "relationships[" + i + "]";
                final TrackerRelationship rel = buildRelationship(node, actor,
                        now, conflicts, path);
                if (rel == null) {
                    continue;
                }
                try {
                    relationshipRepo.upsert(rel);
                    relCount++;
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        LOG.info("tracker bundle import: tei={} enrol={} event={} rel={} conflicts={}",
                teiCount, enrolCount, eventCount, relCount, conflicts.size());
        return new Result(teiCount, enrolCount, eventCount, relCount, conflicts);
    }

    /* ─── row builders — null return means the row was rejected and a
     *     conflict has already been appended. ─── */

    private TrackedEntityRepository.TrackedEntity buildTei(
            final JsonNode node, final UUID actor, final Instant now,
            final List<Map<String, Object>> conflicts, final String path) {
        final String rawUid = text(node, "trackedEntity");
        final String uid = rawUid != null ? rawUid : MetadataDiscoveryController.generateUid();
        final String tet = text(node, "trackedEntityType");
        final String ou  = text(node, "orgUnit");
        if (tet == null || ou == null) {
            conflicts.add(conflict(path,
                    "trackedEntityType and orgUnit are required"));
            return null;
        }
        final Map<String, String> attrs = new LinkedHashMap<>();
        final JsonNode attrNode = node.get("attributes");
        if (attrNode != null && attrNode.isArray()) {
            for (final JsonNode a : attrNode) {
                final String attr = text(a, "attribute");
                final String val = text(a, "value");
                if (attr != null) {
                    attrs.put(attr, val == null ? "" : val);
                }
            }
        }
        try {
            return new TrackedEntityRepository.TrackedEntity(
                    uid, tet, ou, attrs, actor, now, now, 1, null);
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path, ex.getMessage()));
            return null;
        }
    }

    private Enrollment buildEnrol(final JsonNode node, final String inheritedTei,
                                     final UUID actor, final Instant now,
                                     final List<Map<String, Object>> conflicts,
                                     final String path) {
        final String rawUid = text(node, "enrollment");
        final String uid = rawUid != null ? rawUid : MetadataDiscoveryController.generateUid();
        final String program = text(node, "program");
        final String ou = text(node, "orgUnit");
        /* Nested enrolment inherits trackedEntity from its parent TEI
         * unless explicitly overridden; top-level enrolment must name
         * one. A mismatched explicit teUid is a conflict. */
        final String explicitTei = text(node, "trackedEntity");
        final String teiUid;
        if (inheritedTei != null) {
            if (explicitTei != null && !explicitTei.equals(inheritedTei)) {
                conflicts.add(conflict(path,
                        "nested trackedEntity '" + explicitTei
                        + "' does not match parent TEI '" + inheritedTei + "'"));
                return null;
            }
            teiUid = inheritedTei;
        } else {
            teiUid = explicitTei;
        }
        if (teiUid == null || program == null || ou == null) {
            conflicts.add(conflict(path,
                    "trackedEntity, program and orgUnit are required"));
            return null;
        }
        final String rawEnrolDate = text(node, "enrolledAt") != null
                ? text(node, "enrolledAt") : text(node, "enrollmentDate");
        final LocalDate enrolDate = parseDate(rawEnrolDate);
        if (enrolDate == null) {
            conflicts.add(conflict(path,
                    "enrolledAt / enrollmentDate is required (ISO yyyy-MM-dd)"));
            return null;
        }
        final String rawIncDate = text(node, "occurredAt") != null
                ? text(node, "occurredAt") : text(node, "incidentDate");
        final LocalDate incidentDate = parseDate(rawIncDate);
        final Enrollment.Status status;
        try {
            final String raw = text(node, "status");
            status = raw == null ? Enrollment.Status.ACTIVE
                    : Enrollment.Status.valueOf(raw.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path,
                    "status must be ACTIVE, COMPLETED or CANCELLED"));
            return null;
        }
        try {
            return new Enrollment(uid, teiUid, program, ou, status,
                    enrolDate, incidentDate, null, actor, now, now, 1, null);
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path, ex.getMessage()));
            return null;
        }
    }

    private TrackerEvent buildEvent(final JsonNode node,
                                      final String inheritedEnrolment,
                                      final UUID actor, final Instant now,
                                      final List<Map<String, Object>> conflicts,
                                      final String path) {
        final String rawUid = text(node, "event");
        final String uid = rawUid != null ? rawUid : MetadataDiscoveryController.generateUid();
        final String program = text(node, "program");
        final String stage = text(node, "programStage");
        final String ou = text(node, "orgUnit");
        final String explicitEnrol = text(node, "enrollment");
        final String enrolUid;
        if (inheritedEnrolment != null) {
            if (explicitEnrol != null && !explicitEnrol.equals(inheritedEnrolment)) {
                conflicts.add(conflict(path,
                        "nested enrollment '" + explicitEnrol
                        + "' does not match parent enrolment '"
                        + inheritedEnrolment + "'"));
                return null;
            }
            enrolUid = inheritedEnrolment;
        } else {
            enrolUid = explicitEnrol;
        }
        if (program == null || stage == null || ou == null) {
            conflicts.add(conflict(path,
                    "program, programStage and orgUnit are required"));
            return null;
        }
        final TrackerEvent.Status status;
        try {
            final String raw = text(node, "status");
            if (raw == null) {
                status = TrackerEvent.Status.ACTIVE;
            } else {
                final String upper = raw.toUpperCase(java.util.Locale.ROOT);
                status = "SCHEDULE".equals(upper)
                        ? TrackerEvent.Status.SCHEDULED
                        : TrackerEvent.Status.valueOf(upper);
            }
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path,
                    "status must be a valid TrackerEvent.Status value"));
            return null;
        }
        LocalDate occurred = parseDate(text(node, "occurredAt"));
        if (occurred == null) {
            occurred = parseDate(text(node, "occurredDate"));
        }
        if (occurred == null) {
            occurred = parseDate(text(node, "eventDate"));
        }
        if (occurred == null) {
            occurred = parseDate(text(node, "scheduledAt"));
        }
        if (occurred == null) {
            occurred = parseDate(text(node, "dueDate"));
        }
        if (occurred == null && status == TrackerEvent.Status.SCHEDULED) {
            occurred = LocalDate.now();
        }
        if (occurred == null) {
            conflicts.add(conflict(path,
                    "occurredAt / occurredDate / scheduledAt is required (ISO yyyy-MM-dd)"));
            return null;
        }
        final Map<String, Object> dataValues = new LinkedHashMap<>();
        final JsonNode dvs = node.get("dataValues");
        if (dvs != null && dvs.isArray()) {
            for (final JsonNode dv : dvs) {
                final String de = text(dv, "dataElement");
                if (de != null) {
                    final JsonNode value = dv.get("value");
                    dataValues.put(de, value == null || value.isNull() ? ""
                            : value.asText(""));
                }
            }
        }
        try {
            return new TrackerEvent(uid, enrolUid, program, stage, ou, status,
                    occurred, dataValues, null, actor, now, now, 1, null);
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path, ex.getMessage()));
            return null;
        }
    }

    private TrackerRelationship buildRelationship(final JsonNode node,
                                                    final UUID actor, final Instant now,
                                                    final List<Map<String, Object>> conflicts,
                                                    final String path) {
        final String rawUid = text(node, "relationship");
        final String uid = rawUid != null ? rawUid : MetadataDiscoveryController.generateUid();
        final String type = text(node, "relationshipType");
        if (type == null) {
            conflicts.add(conflict(path,
                    "relationshipType is required"));
            return null;
        }
        final JsonNode from = node.get("from");
        final JsonNode to = node.get("to");
        if (from == null || to == null) {
            conflicts.add(conflict(path,
                    "from and to entity references are required"));
            return null;
        }
        final EntityRef fromRef = parseEntityRef(from);
        final EntityRef toRef = parseEntityRef(to);
        if (fromRef == null || toRef == null) {
            conflicts.add(conflict(path,
                    "from/to must carry one of trackedEntity, enrollment or event"));
            return null;
        }
        final boolean bidirectional = node.has("bidirectional")
                && node.get("bidirectional").asBoolean(false);
        try {
            return new TrackerRelationship(uid, type,
                    fromRef.type, fromRef.uid, toRef.type, toRef.uid,
                    bidirectional, actor, now, now, null, null, 1,
                    TrackerRelationship.SyncStatus.LOCAL,
                    TrackerRelationship.RelClass.DHIS2_NATIVE);
        } catch (IllegalArgumentException ex) {
            conflicts.add(conflict(path, ex.getMessage()));
            return null;
        }
    }

    private static EntityRef parseEntityRef(final JsonNode ref) {
        if (ref.has("trackedEntity")) {
            return new EntityRef(TrackerRelationship.EntityType.TRACKED_ENTITY,
                    ref.get("trackedEntity").asText());
        }
        if (ref.has("enrollment")) {
            return new EntityRef(TrackerRelationship.EntityType.ENROLLMENT,
                    ref.get("enrollment").asText());
        }
        if (ref.has("event")) {
            return new EntityRef(TrackerRelationship.EntityType.EVENT,
                    ref.get("event").asText());
        }
        return null;
    }

    private record EntityRef(TrackerRelationship.EntityType type, String uid) { }

    private static String text(final JsonNode node, final String field) {
        if (node == null) {
            return null;
        }
        final JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        final String s = v.asText();
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static LocalDate parseDate(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            /* Accept full ISO instants ("2026-10-22T10:00:00Z") by
             * taking the leading date component — DHIS2 writes both
             * shapes depending on the client. */
            final String lead = raw.length() >= 10 ? raw.substring(0, 10) : raw;
            return LocalDate.parse(lead);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Map<String, Object> conflict(final String path,
                                                  final String reason) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("object", path);
        m.put("value", reason);
        return m;
    }

    /* ──────────────────────────────────────────────────────────────
     * Gap-#5 — delete-by-import.
     * ────────────────────────────────────────────────────────────── */

    private Result deleteBundle(final JsonNode bundle, final UUID actor,
                                   final String clientIp, final String userAgent) {
        final List<Map<String, Object>> conflicts = new ArrayList<>();
        int teiCount = 0;
        int enrolCount = 0;
        int eventCount = 0;
        int relCount = 0;

        if (bundle == null || bundle.isMissingNode()) {
            return new Result(0, 0, 0, 0, conflicts);
        }

        /* Order matters: delete events first (they FK onto enrolments
         * which FK onto TEIs), then enrolments, then TEIs. The DB has
         * ON DELETE CASCADE on tei → enrolment, so an operator who
         * only lists TEIs still gets a correct cascade; listing events
         * or enrolments additionally just makes the intent explicit in
         * the audit trail. Relationships always clean up last because
         * they reference the other three. */

        final JsonNode events = bundle.get("events");
        if (events != null && events.isArray()) {
            for (int i = 0; i < events.size(); i++) {
                final String uid = text(events.get(i), "event");
                final String path = "events[" + i + "]";
                if (uid == null) {
                    conflicts.add(conflict(path,
                            "event uid is required for DELETE"));
                    continue;
                }
                try {
                    if (trackerService.deleteTrackerEvent(uid, actor, clientIp, userAgent)) {
                        eventCount++;
                    } else {
                        conflicts.add(conflict(path,
                                "NOT_FOUND — event " + uid + " not on this edge"));
                    }
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        final JsonNode enrols = bundle.get("enrollments");
        if (enrols != null && enrols.isArray()) {
            for (int i = 0; i < enrols.size(); i++) {
                final String uid = text(enrols.get(i), "enrollment");
                final String path = "enrollments[" + i + "]";
                if (uid == null) {
                    conflicts.add(conflict(path,
                            "enrollment uid is required for DELETE"));
                    continue;
                }
                try {
                    if (trackerService.deleteEnrolment(uid, actor, clientIp, userAgent)) {
                        enrolCount++;
                    } else {
                        conflicts.add(conflict(path,
                                "NOT_FOUND — enrollment " + uid + " not on this edge"));
                    }
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        final JsonNode teis = bundle.get("trackedEntities");
        if (teis != null && teis.isArray()) {
            for (int i = 0; i < teis.size(); i++) {
                final String uid = text(teis.get(i), "trackedEntity");
                final String path = "trackedEntities[" + i + "]";
                if (uid == null) {
                    conflicts.add(conflict(path,
                            "trackedEntity uid is required for DELETE"));
                    continue;
                }
                try {
                    if (trackerService.deleteTei(uid, actor, clientIp, userAgent)) {
                        teiCount++;
                    } else {
                        conflicts.add(conflict(path,
                                "NOT_FOUND — trackedEntity " + uid + " not on this edge"));
                    }
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        final JsonNode rels = bundle.get("relationships");
        if (rels != null && rels.isArray()) {
            for (int i = 0; i < rels.size(); i++) {
                final String uid = text(rels.get(i), "relationship");
                final String path = "relationships[" + i + "]";
                if (uid == null) {
                    conflicts.add(conflict(path,
                            "relationship uid is required for DELETE"));
                    continue;
                }
                try {
                    final int deleted = relationshipRepo.softDelete(uid, Instant.now(clock));
                    if (deleted > 0) {
                        relCount++;
                    } else {
                        conflicts.add(conflict(path,
                                "NOT_FOUND — relationship " + uid + " not on this edge"));
                    }
                } catch (RuntimeException ex) {
                    conflicts.add(conflict(path, ex.getMessage()));
                }
            }
        }

        LOG.info("tracker bundle DELETE: tei={} enrol={} event={} rel={} conflicts={}",
                teiCount, enrolCount, eventCount, relCount, conflicts.size());
        return new Result(teiCount, enrolCount, eventCount, relCount, conflicts);
    }

    /** DHIS2 2.44 import strategies — DER supports CREATE_AND_UPDATE
     *  (the default upsert path) and DELETE. CREATE / UPDATE on their
     *  own map to the same upsert; if a stricter distinction is ever
     *  needed it can land as a separate enum value without changing
     *  the coordinator's signature. */
    public enum Strategy { CREATE_AND_UPDATE, DELETE;

        public static Strategy parse(final String raw) {
            if (raw == null || raw.isBlank()) {
                return CREATE_AND_UPDATE;
            }
            final String up = raw.trim().toUpperCase(java.util.Locale.ROOT);
            return switch (up) {
                case "DELETE" -> DELETE;
                default        -> CREATE_AND_UPDATE;
            };
        }
    }

    /** Aggregated result the controller aggregates with event-only
     *  imports to populate the DHIS2 ImportSummary / TrackerImportReport. */
    public record Result(int trackedEntities, int enrollments, int events,
                           int relationships, List<Map<String, Object>> conflicts) {
        public int totalImported() {
            return trackedEntities + enrollments + events + relationships;
        }
    }
}
