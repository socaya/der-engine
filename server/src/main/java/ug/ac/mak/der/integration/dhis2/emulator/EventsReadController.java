package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.event.Event;
import ug.ac.mak.der.data.event.EventRepository;

/**
 * Local-only read-back of events the edge has stored.
 *
 * <p>DHIS2 clients hit {@code GET /api/events} (legacy) or
 * {@code GET /api/tracker/events} (new tracker API) with any of
 * these shapes:
 *
 * <ul>
 *   <li>{@code orgUnit=<uid>} — singular, legacy. One OU.</li>
 *   <li>{@code orgUnits=<uid>,<uid>} — plural CSV, new tracker API.
 *       Multiple OUs.</li>
 *   <li>{@code ouMode=SELECTED|DESCENDANTS|ACCESSIBLE} — tracker API
 *       tree-walk hint. DESCENDANTS means "this OU and every child";
 *       DER's event store is already scoped per-OU so we treat it as
 *       "match exactly the provided OUs" for now — a future batch can
 *       walk {@code metadata_organisation_unit} to expand.</li>
 * </ul></p>
 *
 * <p>Response shape matches the new tracker API: <pre>
 *   { events: [...], page, pageSize, total }
 * </pre> (previously returned {@code instances} which only
 * {@code /tracker/trackedEntities} uses.)</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class EventsReadController {

    private final EventRepository events;
    private final org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.data.tracker.TrackerEventRepository> trackerEvents;

    @org.springframework.beans.factory.annotation.Autowired
    public EventsReadController(
            final EventRepository events,
            final org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.data.tracker.TrackerEventRepository> trackerEvents) {
        this.events = Objects.requireNonNull(events, "events");
        this.trackerEvents = trackerEvents;
    }

    public EventsReadController(final EventRepository events) {
        this(events, null);
    }

    @GetMapping("/api/events")
    public ResponseEntity<Map<String, Object>> legacyList(
            final Authentication authentication,
            @RequestParam(name = "program", required = false) final String program,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "status", required = false) final String status,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize) {
        return list(authentication, program,
                firstOrgUnit(orgUnit, orgUnits), status, pageSize, false);
    }

    @GetMapping("/api/tracker/events")
    public ResponseEntity<Map<String, Object>> trackerList(
            final Authentication authentication,
            @RequestParam(name = "program", required = false) final String program,
            @RequestParam(name = "programStage", required = false) final String programStage,
            @RequestParam(name = "enrollment", required = false) final String enrollment,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "ouMode", required = false) final String ouMode,
            @RequestParam(name = "status", required = false) final String status,
            @RequestParam(name = "occurredAfter", required = false) final String occurredAfter,
            @RequestParam(name = "occurredBefore", required = false) final String occurredBefore,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize) {
        final String ou = firstOrgUnit(orgUnit, orgUnits);
        return listFiltered(authentication, program, programStage, enrollment, ou, status,
                occurredAfter, occurredBefore, page, pageSize, true);
    }

    private static String firstOrgUnit(final String singular, final String plural) {
        if (singular != null && !singular.isBlank()) {
            return singular;
        }
        if (plural != null && !plural.isBlank()) {
            final int comma = plural.indexOf(',');
            return comma < 0 ? plural : plural.substring(0, comma);
        }
        return null;
    }

    private ResponseEntity<Map<String, Object>> list(final Authentication authentication,
                                                      final String program,
                                                      final String orgUnit,
                                                      final String statusParam,
                                                      final int pageSize,
                                                      final boolean trackerShape) {
        return listFiltered(authentication, program, null, null, orgUnit, statusParam,
                null, null, 1, pageSize, trackerShape);
    }

    private ResponseEntity<Map<String, Object>> listFiltered(
            final Authentication authentication,
            final String program,
            final String programStage,
            final String enrollment,
            final String orgUnit,
            final String statusParam,
            final String occurredAfter,
            final String occurredBefore,
            final int page,
            final int pageSize,
            final boolean trackerShape) {
        if (!(authentication instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Event.Status parsedStatus;
        if (statusParam != null && !statusParam.isBlank()) {
            try {
                parsedStatus = Event.Status.valueOf(statusParam.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return ResponseEntity.badRequest().body(Map.of(
                        "httpStatusCode", 400,
                        "message", "Invalid event status '" + statusParam + "' (E1004)"));
            }
        } else {
            parsedStatus = null;
        }

        final boolean hasProgram = program != null && !program.isBlank();
        final boolean hasOrgUnit = orgUnit != null && !orgUnit.isBlank();
        final boolean hasEnrollment = enrollment != null && !enrollment.isBlank();
        final List<Map<String, Object>> items = new ArrayList<>();
        final java.util.Set<String> seenIds = new java.util.HashSet<>();

        // 1. Query canonical tracker events (der.edge_tracker_event) when available
        final var teRepo = trackerEvents == null ? null : trackerEvents.getIfAvailable();
        if (trackerShape && teRepo != null) {
            final List<ug.ac.mak.der.data.tracker.TrackerEvent> teRows;
            if (hasEnrollment) {
                teRows = teRepo.findByEnrollment(enrollment);
            } else if (hasProgram && hasOrgUnit) {
                teRows = teRepo.findByProgramAndOrgUnit(program, orgUnit, pageSize);
            } else {
                teRows = List.of();
            }
            for (final var te : teRows) {
                if (programStage != null && !programStage.isBlank()
                        && !programStage.equals(te.programStageUid())) {
                    continue;
                }
                if (parsedStatus != null && !parsedStatus.name().equals(te.status().name())) {
                    continue;
                }
                final String dateStr = te.occurredDate().toString();
                if (!withinDateBounds(dateStr, occurredAfter, occurredBefore)) {
                    continue;
                }
                if (seenIds.add(te.eventUid())) {
                    items.add(TrackerEntityLookupController.toTrackerEventDto(te));
                }
            }
        }

        // 2. Query event-program / legacy events (der.event)
        final List<Event> rows;
        if (parsedStatus != null) {
            if (hasProgram && hasOrgUnit) {
                rows = events.findByProgramOrgUnitAndStatus(program, orgUnit, parsedStatus, pageSize);
            } else if (hasOrgUnit) {
                rows = events.findByOrgUnitAndStatus(orgUnit, parsedStatus, pageSize);
            } else if (trackerShape) {
                rows = events.findByStatus(parsedStatus, pageSize);
            } else {
                return ResponseEntity.badRequest().body(Map.of(
                        "httpStatusCode", 400,
                        "message", "orgUnit query parameter is required when filtering /api/events by status (E1003)"));
            }
        } else if (!hasProgram || !hasOrgUnit) {
            if (!trackerShape) {
                return ResponseEntity.badRequest().body(Map.of(
                        "httpStatusCode", 400,
                        "message", "program and orgUnit query parameters are required (E1003)"));
            }
            if (items.isEmpty()) {
                return ResponseEntity.ok(emptyBody(pageSize, true));
            }
            rows = List.of();
        } else {
            rows = events.findByProgramAndOrgUnit(program, orgUnit, pageSize);
        }

        for (final Event e : rows) {
            if (programStage != null && !programStage.isBlank()
                    && !programStage.equals(e.programStageUid())) {
                continue;
            }
            if (hasEnrollment && (e.enrollmentId() == null
                    || !enrollment.equals(e.enrollmentId().toString()))) {
                continue;
            }
            if (!withinDateBounds(e.occurredAt().toString(), occurredAfter, occurredBefore)) {
                continue;
            }
            final String eid = e.eventId().toString();
            if (!seenIds.add(eid)) {
                continue;
            }
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("event", eid);
            m.put("program", e.programUid());
            m.put("programStage", e.programStageUid());
            m.put("orgUnit", e.orgUnitUid());
            m.put("occurredAt", e.occurredAt().toString());
            if (e.status() == Event.Status.SCHEDULE || e.status() == Event.Status.OVERDUE) {
                m.put("scheduledAt", e.occurredAt().toString());
            }
            m.put("status", e.status().name());
            m.put("attributeOptionCombo", e.attributeOptionComboUid());
            if (e.enrollmentId() != null) {
                m.put("enrollment", e.enrollmentId().toString());
            }
            final List<Map<String, Object>> dvs = new ArrayList<>();
            for (final var dv : e.dataValues().entrySet()) {
                final Map<String, Object> row = new LinkedHashMap<>();
                row.put("dataElement", dv.getKey());
                row.put("value", dv.getValue());
                dvs.add(row);
            }
            m.put("dataValues", dvs);
            items.add(m);
        }
        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int total = items.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<Map<String, Object>> slice = items.subList(from, to);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", slice);
        body.put("page", safePage);
        body.put("pageSize", safeSize);
        body.put("total", total);
        body.put("pager", Map.of("page", safePage, "pageSize", safeSize,
                "total", total, "pageCount", (int) Math.ceil(total / (double) safeSize)));
        return ResponseEntity.ok(body);
    }

    private static boolean withinDateBounds(final String iso,
                                            final String after,
                                            final String before) {
        if (iso == null || iso.length() < 10) {
            return true;
        }
        final String day = iso.substring(0, 10);
        if (after != null && after.length() >= 10 && day.compareTo(after.substring(0, 10)) < 0) {
            return false;
        }
        if (before != null && before.length() >= 10 && day.compareTo(before.substring(0, 10)) > 0) {
            return false;
        }
        return true;
    }

    private static Map<String, Object> emptyBody(final int pageSize, final boolean trackerShape) {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", List.of());
        body.put("page", 1);
        body.put("pageSize", pageSize);
        body.put("total", 0);
        return body;
    }
}
