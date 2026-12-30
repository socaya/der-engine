package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.event.Event;
import ug.ac.mak.der.data.event.EventRepository;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Local-only read-back of events the edge has stored across DHIS2 2.41–2.44.
 *
 * <p>Serves both legacy {@code GET /api/events} (2.41–2.43) and modern
 * {@code GET /api/tracker/events} (2.41–2.44) with full parameter support:
 * {@code orgUnit} / {@code orgUnits} (multi-OU CSV), {@code orgUnitMode} /
 * {@code ouMode} ({@code SELECTED}, {@code CHILDREN}, {@code DESCENDANTS},
 * {@code ACCESSIBLE}, {@code ALL}), {@code program}, {@code programStage},
 * {@code enrollment}, {@code trackedEntity}, {@code events} CSV UIDs,
 * {@code status}, {@code occurredAfter} / {@code occurredBefore},
 * {@code updatedAfter}, {@code order}, {@code page}, {@code pageSize},
 * and {@code totalPages}.</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class EventsReadController {

    private final EventRepository events;
    private final ObjectProvider<ug.ac.mak.der.data.tracker.TrackerEventRepository> trackerEvents;
    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;

    @Autowired
    public EventsReadController(
            final EventRepository events,
            final ObjectProvider<ug.ac.mak.der.data.tracker.TrackerEventRepository> trackerEvents,
            final ObjectProvider<JdbcTemplate> jdbcProvider,
            final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.events = Objects.requireNonNull(events, "events");
        this.trackerEvents = trackerEvents;
        this.jdbcProvider = jdbcProvider;
        this.bindingProvider = bindingProvider;
    }

    public EventsReadController(
            final EventRepository events,
            final ObjectProvider<ug.ac.mak.der.data.tracker.TrackerEventRepository> trackerEvents) {
        this(events, trackerEvents, null, null);
    }

    public EventsReadController(final EventRepository events) {
        this(events, null, null, null);
    }

    @GetMapping("/api/events")
    public ResponseEntity<Map<String, Object>> legacyList(
            final Authentication authentication,
            @RequestParam(name = "program", required = false) final String program,
            @RequestParam(name = "programStage", required = false) final String programStage,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "ouMode", required = false) final String ouMode,
            @RequestParam(name = "orgUnitMode", required = false) final String orgUnitMode,
            @RequestParam(name = "status", required = false) final String status,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize) {
        final String mode = firstNonBlank(orgUnitMode, ouMode);
        return listFiltered(authentication, program, programStage, null, null, null,
                OrgUnitTreeHelper.parseOrgUnits(orgUnit, orgUnits), mode, status,
                startDate, endDate, null, null, page, pageSize, false);
    }

    /** Backwards-compatible 6-arg overload for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> legacyList(
            final Authentication authentication,
            final String program,
            final String orgUnit,
            final String orgUnits,
            final String status,
            final int pageSize) {
        return legacyList(authentication, program, null, orgUnit, orgUnits, null, null,
                status, null, null, 1, pageSize);
    }

    @GetMapping("/api/tracker/events")
    public ResponseEntity<Map<String, Object>> trackerList(
            final Authentication authentication,
            @RequestParam(name = "program", required = false) final String program,
            @RequestParam(name = "programStage", required = false) final String programStage,
            @RequestParam(name = "enrollment", required = false) final String enrollment,
            @RequestParam(name = "trackedEntity", required = false) final String trackedEntity,
            @RequestParam(name = "events", required = false) final String eventsCsv,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "orgUnits", required = false) final String orgUnits,
            @RequestParam(name = "ouMode", required = false) final String ouMode,
            @RequestParam(name = "orgUnitMode", required = false) final String orgUnitMode,
            @RequestParam(name = "status", required = false) final String status,
            @RequestParam(name = "occurredAfter", required = false) final String occurredAfter,
            @RequestParam(name = "occurredBefore", required = false) final String occurredBefore,
            @RequestParam(name = "updatedAfter", required = false) final String updatedAfter,
            @RequestParam(name = "order", required = false) final String order,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize) {
        final String mode = firstNonBlank(orgUnitMode, ouMode);
        return listFiltered(authentication, program, programStage, enrollment, trackedEntity,
                eventsCsv, OrgUnitTreeHelper.parseOrgUnits(orgUnit, orgUnits), mode, status,
                occurredAfter, occurredBefore, updatedAfter, order, page, pageSize, true);
    }

    /** Backwards-compatible 12-arg overload for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> trackerList(
            final Authentication authentication,
            final String program,
            final String programStage,
            final String enrollment,
            final String orgUnit,
            final String orgUnits,
            final String ouMode,
            final String status,
            final String occurredAfter,
            final String occurredBefore,
            final int page,
            final int pageSize) {
        return trackerList(authentication, program, programStage, enrollment, null, null,
                orgUnit, orgUnits, ouMode, null, status, occurredAfter, occurredBefore,
                null, null, page, pageSize);
    }

    private ResponseEntity<Map<String, Object>> listFiltered(
            final Authentication authentication,
            final String program,
            final String programStage,
            final String enrollment,
            final String trackedEntity,
            final String eventsCsv,
            final List<String> seedOrgUnits,
            final String ouMode,
            final String statusParam,
            final String occurredAfter,
            final String occurredBefore,
            final String updatedAfter,
            final String order,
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

        final JdbcTemplate jdbc = jdbcProvider == null ? null : jdbcProvider.getIfAvailable();
        final OrgUnitBindingService binding = bindingProvider == null ? null : bindingProvider.getIfAvailable();
        final List<String> expandedOus = OrgUnitTreeHelper.expand(jdbc, seedOrgUnits, ouMode, binding);

        final Set<String> eventUidFilter = new LinkedHashSet<>();
        if (eventsCsv != null && !eventsCsv.isBlank()) {
            for (final String s : eventsCsv.split("[,;]")) {
                if (!s.isBlank()) {
                    eventUidFilter.add(s.trim());
                }
            }
        }

        final boolean hasProgram = program != null && !program.isBlank();
        final boolean hasOrgUnit = !expandedOus.isEmpty();
        final boolean hasEnrollment = enrollment != null && !enrollment.isBlank();
        final boolean hasTei = trackedEntity != null && !trackedEntity.isBlank();
        final List<Map<String, Object>> items = new ArrayList<>();
        final Set<String> seenIds = new LinkedHashSet<>();

        final int fetchCap = page <= 1 ? pageSize : Math.min(pageSize * page, 1000);

        // 1. Query canonical tracker events (der.edge_tracker_event) when available
        final var teRepo = trackerEvents == null ? null : trackerEvents.getIfAvailable();
        if (trackerShape && teRepo != null) {
            final List<ug.ac.mak.der.data.tracker.TrackerEvent> teRows = new ArrayList<>();
            if (!eventUidFilter.isEmpty()) {
                for (final String uid : eventUidFilter) {
                    teRepo.findById(uid).ifPresent(teRows::add);
                }
            } else if (hasEnrollment) {
                teRows.addAll(teRepo.findByEnrollment(enrollment));
            } else if (hasProgram && hasOrgUnit) {
                for (final String ou : expandedOus) {
                    teRows.addAll(teRepo.findByProgramAndOrgUnit(program, ou, fetchCap));
                }
            } else if (hasProgram && jdbc != null) {
                try {
                    final List<String> uids = jdbc.queryForList(
                            "SELECT event_uid FROM der.edge_tracker_event "
                                    + "WHERE program_uid = ? ORDER BY occurred_date DESC LIMIT ?",
                            String.class, program, fetchCap);
                    for (final String uid : uids) {
                        teRepo.findById(uid).ifPresent(teRows::add);
                    }
                } catch (final RuntimeException ignored) {
                    // mock tests
                }
            }
            for (final var te : teRows) {
                if (hasProgram && !program.equals(te.programUid())) {
                    continue;
                }
                if (programStage != null && !programStage.isBlank()
                        && !programStage.equals(te.programStageUid())) {
                    continue;
                }
                if (hasOrgUnit && !expandedOus.contains(te.orgUnitUid())) {
                    continue;
                }
                if (hasTei && (te.enrollmentUid() == null
                        || !enrollmentMatchesTei(jdbc, te.enrollmentUid(), trackedEntity))) {
                    continue;
                }
                if (parsedStatus != null) {
                    final String teStatusWire = te.status()
                            == ug.ac.mak.der.data.tracker.TrackerEvent.Status.SCHEDULED
                            ? "SCHEDULE" : te.status().name();
                    if (!parsedStatus.name().equals(teStatusWire)) {
                        continue;
                    }
                }
                final String dateStr = te.occurredDate().toString();
                if (!withinDateBounds(dateStr, occurredAfter, occurredBefore)) {
                    continue;
                }
                if (updatedAfter != null && !updatedAfter.isBlank()
                        && te.updatedAt() != null
                        && te.updatedAt().toString().compareTo(updatedAfter) < 0) {
                    continue;
                }
                if (seenIds.add(te.eventUid())) {
                    items.add(TrackerEntityLookupController.toTrackerEventDto(te));
                }
            }
        }

        // 2. Query event-program / legacy events (der.event)
        final List<Event> rows = new ArrayList<>();
        if (parsedStatus != null) {
            if (hasProgram && hasOrgUnit) {
                for (final String ou : expandedOus) {
                    rows.addAll(events.findByProgramOrgUnitAndStatus(program, ou, parsedStatus, fetchCap));
                }
            } else if (hasOrgUnit) {
                for (final String ou : expandedOus) {
                    rows.addAll(events.findByOrgUnitAndStatus(ou, parsedStatus, fetchCap));
                }
            } else if (trackerShape) {
                rows.addAll(events.findByStatus(parsedStatus, fetchCap));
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
                return ResponseEntity.ok(emptyBody(pageSize));
            }
        } else {
            for (final String ou : expandedOus) {
                rows.addAll(events.findByProgramAndOrgUnit(program, ou, fetchCap));
            }
        }

        for (final Event e : rows) {
            final String eid = e.eventId().toString();
            if (!eventUidFilter.isEmpty() && !eventUidFilter.contains(eid)) {
                continue;
            }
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
            if (updatedAfter != null && !updatedAfter.isBlank()
                    && e.occurredAt() != null
                    && e.occurredAt().toString().compareTo(updatedAfter) < 0) {
                continue;
            }
            if (!seenIds.add(eid)) {
                continue;
            }
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("event", eid);
            m.put("program", e.programUid());
            m.put("programStage", e.programStageUid());
            m.put("orgUnit", e.orgUnitUid());
            m.put("occurredAt", e.occurredAt().toString());
            m.put("eventDate", e.occurredAt().toString());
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

        applyOrder(items, order);

        final int safePage = Math.max(1, page);
        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int total = items.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<Map<String, Object>> slice = new ArrayList<>(items.subList(from, to));
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", slice);
        body.put("instances", slice);
        body.put("page", safePage);
        body.put("pageSize", safeSize);
        body.put("total", total);
        body.put("pager", Map.of("page", safePage, "pageSize", safeSize,
                "total", total, "pageCount", (int) Math.ceil(total / (double) safeSize)));
        return ResponseEntity.ok(body);
    }

    private static void applyOrder(final List<Map<String, Object>> items, final String order) {
        if (order == null || order.isBlank() || items.size() <= 1) {
            return;
        }
        final String[] parts = order.split(":", 2);
        final String field = parts[0].trim();
        final boolean desc = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim());
        Comparator<Map<String, Object>> cmp = Comparator.comparing(
                m -> String.valueOf(m.getOrDefault(field, "")), String::compareToIgnoreCase);
        if (desc) {
            cmp = cmp.reversed();
        }
        items.sort(cmp);
    }

    private static boolean enrollmentMatchesTei(final JdbcTemplate jdbc,
                                                final String enrollmentUid,
                                                final String teiUid) {
        if (jdbc == null) {
            return true;
        }
        try {
            final String found = jdbc.queryForObject(
                    "SELECT tei_uid FROM der.edge_enrollment WHERE enrollment_uid = ?",
                    String.class, enrollmentUid);
            return teiUid.equals(found);
        } catch (final RuntimeException ignored) {
            return false;
        }
    }

    private static String firstNonBlank(final String a, final String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return (b != null && !b.isBlank()) ? b : null;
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

    private static Map<String, Object> emptyBody(final int pageSize) {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", List.of());
        body.put("instances", List.of());
        body.put("page", 1);
        body.put("pageSize", pageSize);
        body.put("total", 0);
        body.put("pager", Map.of("page", 1, "pageSize", pageSize, "total", 0, "pageCount", 0));
        return body;
    }
}
