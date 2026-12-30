package ug.ac.mak.der.integration.dhis2.emulator;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.event.Event;
import ug.ac.mak.der.data.event.EventRepository;
import ug.ac.mak.der.data.tracker.Enrollment;
import ug.ac.mak.der.data.tracker.EnrollmentRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository;
import ug.ac.mak.der.data.tracker.TrackedEntityRepository.TrackedEntity;
import ug.ac.mak.der.data.tracker.TrackerEvent;
import ug.ac.mak.der.data.tracker.TrackerEventRepository;
import ug.ac.mak.der.data.tracker.TrackerRelationship;
import ug.ac.mak.der.data.tracker.TrackerRelationshipRepository;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Single-entity New Tracker API lookups + Tracked Entity Attribute ID
 * generation required by the official DHIS2 Capture App:
 *
 * <ul>
 *   <li>{@code GET /api/tracker/trackedEntities/{uid}} — TEI + nested enrollments + events + relationships</li>
 *   <li>{@code GET /api/tracker/enrollments/{uid}} — enrollment + nested events + notes</li>
 *   <li>{@code GET /api/tracker/events/{uid}} — checks both {@code edge_tracker_event} and {@code event}</li>
 *   <li>{@code GET /api/tracker/relationships/{uid}} — single relationship</li>
 *   <li>{@code GET /api/trackedEntityAttributes/{uid}/generate} &amp; {@code generateAndReserve}</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class TrackerEntityLookupController {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RNG = new SecureRandom();
    private static final Pattern RANDOM_TOKEN = Pattern.compile("RANDOM\\(([^)]+)\\)");
    private static final Pattern SEQUENTIAL_TOKEN = Pattern.compile("SEQUENTIAL\\(([^)]+)\\)");
    private static final Pattern DATE_TOKEN = Pattern.compile("CURRENT_DATE\\(([^)]+)\\)");

    private final TrackedEntityRepository teiRepo;
    private final EnrollmentRepository enrollmentRepo;
    private final TrackerEventRepository trackerEventRepo;
    private final EventRepository eventRepo;
    private final ObjectProvider<TrackerRelationshipRepository> relationshipRepo;
    private final JdbcTemplate jdbc;

    public TrackerEntityLookupController(
            final TrackedEntityRepository teiRepo,
            final EnrollmentRepository enrollmentRepo,
            final TrackerEventRepository trackerEventRepo,
            final EventRepository eventRepo,
            final ObjectProvider<TrackerRelationshipRepository> relationshipRepo,
            final JdbcTemplate jdbc) {
        this.teiRepo = Objects.requireNonNull(teiRepo, "teiRepo");
        this.enrollmentRepo = Objects.requireNonNull(enrollmentRepo, "enrollmentRepo");
        this.trackerEventRepo = Objects.requireNonNull(trackerEventRepo, "trackerEventRepo");
        this.eventRepo = Objects.requireNonNull(eventRepo, "eventRepo");
        this.relationshipRepo = relationshipRepo;
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @GetMapping("/tracker/trackedEntities/{uid}")
    public ResponseEntity<Map<String, Object>> getTrackedEntity(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "program", required = false) final String program) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Optional<TrackedEntity> found = teiRepo.findById(uid);
        if (found.isEmpty()) {
            return notFound("TrackedEntity", uid);
        }
        final TrackedEntity tei = found.get();
        final List<Enrollment> enrols = enrollmentRepo.findByTei(uid);
        final List<Map<String, Object>> enrolDtos = new ArrayList<>();
        for (final Enrollment en : enrols) {
            if (program != null && !program.isBlank() && !program.equals(en.programUid())) {
                continue;
            }
            enrolDtos.add(toEnrollmentDto(en, true));
        }
        final Map<String, Object> body = toTeiDto(tei, enrolDtos);
        body.put("relationships", loadRelationshipsFor(uid, null, null));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/tracker/enrollments/{uid}")
    public ResponseEntity<Map<String, Object>> getEnrollment(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Optional<Enrollment> found = enrollmentRepo.findById(uid);
        if (found.isEmpty()) {
            return notFound("Enrollment", uid);
        }
        final Map<String, Object> dto = toEnrollmentDto(found.get(), true);
        dto.put("relationships", loadRelationshipsFor(null, uid, null));
        return ResponseEntity.ok(dto);
    }

    @GetMapping("/tracker/events/{uid}")
    public ResponseEntity<Map<String, Object>> getTrackerEvent(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Optional<TrackerEvent> te = trackerEventRepo.findById(uid);
        if (te.isPresent()) {
            final Map<String, Object> dto = toTrackerEventDto(te.get());
            dto.put("relationships", loadRelationshipsFor(null, null, uid));
            return ResponseEntity.ok(dto);
        }
        try {
            final UUID uuid = UUID.fromString(uid);
            final Optional<Event> ev = eventRepo.findById(uuid);
            if (ev.isPresent()) {
                return ResponseEntity.ok(toEventDto(ev.get()));
            }
        } catch (final IllegalArgumentException ignored) {
            // not a UUID
        }
        return notFound("Event", uid);
    }

    @GetMapping("/tracker/relationships/{uid}")
    public ResponseEntity<Map<String, Object>> getRelationship(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final TrackerRelationshipRepository repo = relationshipRepo == null
                ? null : relationshipRepo.getIfAvailable();
        if (repo == null) {
            return notFound("Relationship", uid);
        }
        final Optional<TrackerRelationship> found = repo.findById(uid);
        if (found.isEmpty()) {
            return notFound("Relationship", uid);
        }
        return ResponseEntity.ok(toRelationshipDto(found.get()));
    }

    // ---- Tracked Entity Attribute ID generation (Capture registration forms) ----

    @GetMapping("/trackedEntityAttributes/{uid}/generate")
    public ResponseEntity<Map<String, Object>> generateAttributeValue(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam final Map<String, String> params) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String pattern = loadTeaPattern(uid);
        return ResponseEntity.ok(buildReservedValue(uid, pattern, params));
    }

    @GetMapping("/trackedEntityAttributes/{uid}/generateAndReserve")
    public ResponseEntity<List<Map<String, Object>>> generateAndReserve(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "numberToReserve", defaultValue = "1") final int numberToReserve,
            @RequestParam final Map<String, String> params) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int count = Math.max(1, Math.min(numberToReserve, 100));
        final String pattern = loadTeaPattern(uid);
        final List<Map<String, Object>> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(buildReservedValue(uid, pattern, params));
        }
        return ResponseEntity.ok(out);
    }

    /**
     * DHIS2 {@code GET /api/trackedEntityAttributes/{uid}/requiredValues} —
     * called by Capture before {@code /generate} to learn which runtime
     * variables (e.g. {@code ORG_UNIT_CODE}) the attribute's text pattern requires.
     */
    @GetMapping("/trackedEntityAttributes/{uid}/requiredValues")
    public ResponseEntity<Map<String, Object>> requiredValues(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String pattern = loadTeaPattern(uid);
        final List<String> required = new ArrayList<>();
        if (pattern != null && pattern.contains("ORG_UNIT_CODE(")) {
            required.add("ORG_UNIT_CODE");
        }
        if (pattern != null && pattern.contains("ATTRIBUTE(")) {
            final Matcher m = Pattern.compile("ATTRIBUTE\\(([^)]+)\\)").matcher(pattern);
            while (m.find()) {
                final String attrRef = m.group(1).trim();
                if (!attrRef.isEmpty() && !required.contains(attrRef)) {
                    required.add(attrRef);
                }
            }
        }
        return ResponseEntity.ok(Map.of("REQUIRED", required));
    }

    // ---- helpers ----

    private String loadTeaPattern(final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_tracked_entity_attribute "
                            + "WHERE dhis2_uid = ?",
                    String.class, uid);
            if (raw != null) {
                final JsonNode node = MAPPER.readTree(raw);
                final String p = node.path("pattern").asText("");
                if (!p.isBlank()) {
                    return p;
                }
            }
        } catch (final Exception ignored) {
            // fallback to default numeric pattern
        }
        return "RANDOM(########)";
    }

    static Map<String, Object> buildReservedValue(final String teaUid,
                                                  final String pattern,
                                                  final Map<String, String> params) {
        final String value = evaluatePattern(pattern, params);
        final Instant now = Instant.now();
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("ownerObject", "TRACKEDENTITYATTRIBUTE");
        m.put("ownerUid", teaUid);
        m.put("key", pattern);
        m.put("value", value);
        m.put("created", now.toString());
        m.put("expiryDate", now.plus(7, ChronoUnit.DAYS).toString());
        return m;
    }

    static String evaluatePattern(final String pattern, final Map<String, String> params) {
        if (pattern == null || pattern.isBlank()) {
            return randomFromMask("########");
        }
        String out = pattern.replaceAll("\\s*\\+\\s*", "").replace("\"", "").trim();
        // Substitute ORG_UNIT_CODE(...) if caller supplied ORG_UNIT_CODE
        final String ouCode = params == null ? null : params.get("ORG_UNIT_CODE");
        out = out.replaceAll("ORG_UNIT_CODE\\([^)]*\\)", ouCode != null ? ouCode : "DER");

        final Matcher dateM = DATE_TOKEN.matcher(out);
        final StringBuffer dateSb = new StringBuffer();
        while (dateM.find()) {
            final String fmt = dateM.group(1);
            String formatted;
            try {
                formatted = LocalDate.now().format(DateTimeFormatter.ofPattern(fmt));
            } catch (final IllegalArgumentException ex) {
                formatted = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
            }
            dateM.appendReplacement(dateSb, Matcher.quoteReplacement(formatted));
        }
        dateM.appendTail(dateSb);
        out = dateSb.toString();

        out = replaceMaskToken(out, RANDOM_TOKEN);
        out = replaceMaskToken(out, SEQUENTIAL_TOKEN);
        return out.isBlank() ? randomFromMask("########") : out;
    }

    private static String replaceMaskToken(final String input, final Pattern tok) {
        final Matcher m = tok.matcher(input);
        final StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(randomFromMask(m.group(1))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String randomFromMask(final String mask) {
        final StringBuilder sb = new StringBuilder(mask.length());
        for (int i = 0; i < mask.length(); i++) {
            final char c = mask.charAt(i);
            switch (c) {
                case '#' -> sb.append((char) ('0' + RNG.nextInt(10)));
                case 'X' -> sb.append((char) ('A' + RNG.nextInt(26)));
                case 'x' -> sb.append((char) ('a' + RNG.nextInt(26)));
                case '*' -> {
                    final String pool = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
                    sb.append(pool.charAt(RNG.nextInt(pool.length())));
                }
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private Map<String, Object> toTeiDto(final TrackedEntity tei,
                                         final List<Map<String, Object>> enrollments) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("trackedEntity", tei.teiUid());
        m.put("trackedEntityType", tei.trackedEntityType());
        m.put("orgUnit", tei.orgUnitUid());
        m.put("createdAt", tei.createdAt() == null ? null : tei.createdAt().toString());
        m.put("updatedAt", tei.updatedAt() == null ? null : tei.updatedAt().toString());
        m.put("deleted", false);
        m.put("inactive", false);
        final List<Map<String, Object>> attrs = new ArrayList<>();
        if (tei.attributes() != null) {
            tei.attributes().forEach((k, v) -> {
                final Map<String, Object> a = new LinkedHashMap<>();
                a.put("attribute", k);
                a.put("value", v);
                attrs.add(a);
            });
        }
        m.put("attributes", attrs);
        m.put("enrollments", enrollments);
        final List<Map<String, Object>> programOwners = new ArrayList<>();
        final java.util.Set<String> ownedPrograms = new java.util.LinkedHashSet<>();
        for (final Map<String, Object> en : enrollments) {
            final Object prog = en.get("program");
            if (prog instanceof String p && !p.isBlank() && ownedPrograms.add(p)) {
                final Map<String, Object> po = new LinkedHashMap<>();
                final Object ou = en.get("orgUnit");
                po.put("orgUnit", ou instanceof String s && !s.isBlank() ? s : tei.orgUnitUid());
                po.put("trackedEntity", tei.teiUid());
                po.put("program", p);
                programOwners.add(po);
            }
        }
        m.put("programOwners", programOwners);
        m.put("relationships", List.of());
        return m;
    }

    private Map<String, Object> toEnrollmentDto(final Enrollment e, final boolean includeEvents) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("enrollment", e.enrollmentUid());
        out.put("trackedEntity", e.teiUid());
        out.put("program", e.programUid());
        out.put("orgUnit", e.orgUnitUid());
        out.put("status", e.status().name());
        out.put("enrolledAt", e.enrollmentDate().toString());
        out.put("enrollmentDate", e.enrollmentDate().toString());
        if (e.incidentDate() != null) {
            out.put("occurredAt", e.incidentDate().toString());
            out.put("incidentDate", e.incidentDate().toString());
        }
        out.put("createdAt", e.createdAt().toString());
        out.put("updatedAt", e.updatedAt().toString());
        out.put("deleted", false);
        if (includeEvents) {
            final List<Map<String, Object>> evs = trackerEventRepo.findByEnrollment(e.enrollmentUid())
                    .stream().map(TrackerEntityLookupController::toTrackerEventDto).toList();
            out.put("events", evs);
        }
        out.put("notes", loadEnrollmentNotes(e.enrollmentUid()));
        return out;
    }

    private List<Map<String, Object>> loadEnrollmentNotes(final String enrollmentUid) {
        try {
            return jdbc.query(
                    "SELECT note_id, body, author_name, created_at FROM der.edge_enrollment_note "
                            + "WHERE enrollment_uid = ? ORDER BY created_at DESC",
                    (rs, i) -> {
                        final Map<String, Object> n = new LinkedHashMap<>();
                        n.put("note", rs.getString("note_id"));
                        n.put("value", rs.getString("body"));
                        n.put("storedBy", rs.getString("author_name"));
                        n.put("storedAt", rs.getTimestamp("created_at").toInstant().toString());
                        return n;
                    }, enrollmentUid);
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    private List<Map<String, Object>> loadRelationshipsFor(final String tei,
                                                           final String enrollment,
                                                           final String event) {
        final TrackerRelationshipRepository repo = relationshipRepo == null
                ? null : relationshipRepo.getIfAvailable();
        if (repo == null) {
            return List.of();
        }
        try {
            final var filter = new TrackerRelationshipRepository.Filter(
                    tei, enrollment, event, null, "both", false, "createdAt:desc");
            return repo.findBy(filter, 0, 100).stream()
                    .map(TrackerEntityLookupController::toRelationshipDto)
                    .toList();
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    static Map<String, Object> toTrackerEventDto(final TrackerEvent e) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("event", e.eventUid());
        m.put("program", e.programUid());
        m.put("programStage", e.programStageUid());
        m.put("orgUnit", e.orgUnitUid());
        if (e.enrollmentUid() != null) {
            m.put("enrollment", e.enrollmentUid());
        }
        final String isoDate = e.occurredDate().toString() + "T00:00:00Z";
        m.put("occurredAt", isoDate);
        if (e.status() == TrackerEvent.Status.SCHEDULED || e.status() == TrackerEvent.Status.OVERDUE) {
            m.put("scheduledAt", isoDate);
        }
        final String wireStatus = e.status() == TrackerEvent.Status.SCHEDULED
                ? "SCHEDULE" : e.status().name();
        m.put("status", wireStatus);
        m.put("createdAt", e.createdAt().toString());
        m.put("updatedAt", e.updatedAt().toString());
        m.put("deleted", false);
        final List<Map<String, Object>> dvs = new ArrayList<>();
        if (e.dataValues() != null) {
            e.dataValues().forEach((k, v) -> {
                final Map<String, Object> row = new LinkedHashMap<>();
                row.put("dataElement", k);
                row.put("value", v == null ? "" : v.toString());
                dvs.add(row);
            });
        }
        m.put("dataValues", dvs);
        m.put("notes", List.of());
        return m;
    }

    private static Map<String, Object> toEventDto(final Event e) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("event", e.eventId().toString());
        m.put("program", e.programUid());
        m.put("programStage", e.programStageUid());
        m.put("orgUnit", e.orgUnitUid());
        m.put("occurredAt", e.occurredAt().toString());
        m.put("status", e.status().name());
        m.put("attributeOptionCombo", e.attributeOptionComboUid());
        if (e.enrollmentId() != null) {
            m.put("enrollment", e.enrollmentId().toString());
        }
        m.put("deleted", false);
        final List<Map<String, Object>> dvs = new ArrayList<>();
        e.dataValues().forEach((k, v) -> {
            final Map<String, Object> row = new LinkedHashMap<>();
            row.put("dataElement", k);
            row.put("value", v);
            dvs.add(row);
        });
        m.put("dataValues", dvs);
        m.put("notes", List.of());
        return m;
    }

    private static Map<String, Object> toRelationshipDto(final TrackerRelationship r) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("relationship", r.relationshipUid());
        out.put("relationshipType", r.relationshipType());
        out.put("bidirectional", r.bidirectional());
        out.put("from", entityRef(r.fromEntityType(), r.fromEntityUid()));
        out.put("to", entityRef(r.toEntityType(), r.toEntityUid()));
        out.put("createdAt", r.createdAt().toString());
        out.put("updatedAt", r.updatedAt().toString());
        return out;
    }

    private static Map<String, Object> entityRef(final TrackerRelationship.EntityType type, final String uid) {
        final String key = switch (type) {
            case TRACKED_ENTITY -> "trackedEntity";
            case ENROLLMENT -> "enrollment";
            case EVENT -> "event";
        };
        return Map.of(key, uid);
    }

    private static ResponseEntity<Map<String, Object>> notFound(final String type, final String uid) {
        return ResponseEntity.status(404).body(Map.of(
                "httpStatus", "NotFound",
                "httpStatusCode", 404,
                "status", "ERROR",
                "message", type + " with id " + uid + " could not be found."));
    }
}
