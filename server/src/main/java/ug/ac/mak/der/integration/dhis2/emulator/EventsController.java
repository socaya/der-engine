package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.integration.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflow.SystemWorkflowService;
import ug.ac.mak.der.data.aggregate.OperationJournalEntry;
import ug.ac.mak.der.data.aggregate.OperationJournalRepository;
import ug.ac.mak.der.data.event.Event;
import ug.ac.mak.der.data.event.EventService;
import ug.ac.mak.der.data.tracker.TrackerEvent;
import ug.ac.mak.der.data.tracker.TrackerEventRepository;

/**
 * DER's emulation of the DHIS2 event write endpoints.
 *
 * <p>Accepts both the legacy flat {@code POST /api/events} envelope and the
 * modern {@code POST /api/tracker} envelope with an {@code events} array. The
 * compatibility engine's
 * {@link CapabilityFlags.ImportSummaryShape} decides which response shape to
 * emit; the write pipeline is the same for both.</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class EventsController {

    private final EventService service;
    private final Dhis2CompatibilityEngine engine;
    private final SystemWorkflowService systemWorkflows;
    private final TrackerEventRepository trackerEvents;
    private final OperationJournalRepository journal;
    private final ObjectMapper jsonMapper;
    private final Clock clock;
    private final ObjectProvider<TrackerJobRepository> trackerJobs;
    private final ObjectProvider<TrackerImportCoordinator> coordinator;

    public EventsController(final EventService service,
                             final Dhis2CompatibilityEngine engine,
                             final SystemWorkflowService systemWorkflows,
                             final TrackerEventRepository trackerEvents,
                             final OperationJournalRepository journal,
                             final ObjectMapper jsonMapper,
                             final Clock clock,
                             final ObjectProvider<TrackerJobRepository> trackerJobs,
                             final ObjectProvider<TrackerImportCoordinator> coordinator) {
        this.service = service;
        this.engine = engine;
        this.systemWorkflows = systemWorkflows;
        this.trackerEvents = trackerEvents;
        this.journal = journal;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.trackerJobs = trackerJobs;
        this.coordinator = coordinator;
    }

    @PostMapping(path = "/api/events", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postEvents(@RequestBody final EventsRequest body,
                                                           final Authentication authentication,
                                                           final HttpServletRequest http) {
        return handle(body == null ? List.of() : body.events(), authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC);
    }

    /** Legacy DHIS2 2.41–2.42 {@code POST /api/trackedEntityInstances} write alias. */
    @PostMapping(path = "/api/trackedEntityInstances", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postLegacyTei(
            @RequestBody final JsonNode body,
            @RequestParam(value = "strategy", required = false) final String strategy,
            final Authentication authentication,
            final HttpServletRequest http) {
        final ObjectNode bundle = wrapLegacyEntity("trackedEntities", "trackedEntityInstances", body, null);
        return handleCombined(bundle, authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC, false,
                TrackerImportCoordinator.Strategy.parse(strategy));
    }

    /* PUT and DELETE /api/trackedEntityInstances/{uid} are owned canonically by
     * EtagConcurrencyController (handles both optional If-Match and plain updates/deletes). */

    /** Legacy DHIS2 2.41–2.42 {@code POST /api/enrollments} write alias. */
    @PostMapping(path = "/api/enrollments", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postLegacyEnrollment(
            @RequestBody final JsonNode body,
            @RequestParam(value = "strategy", required = false) final String strategy,
            final Authentication authentication,
            final HttpServletRequest http) {
        final ObjectNode bundle = wrapLegacyEntity("enrollments", "enrollments", body, null);
        return handleCombined(bundle, authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC, false,
                TrackerImportCoordinator.Strategy.parse(strategy));
    }

    /** Legacy DHIS2 2.41–2.42 {@code PUT /api/enrollments/{uid}} update alias. */
    @org.springframework.web.bind.annotation.PutMapping(
            path = "/api/enrollments/{uid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> putLegacyEnrollment(
            @PathVariable("uid") final String uid,
            @RequestBody final JsonNode body,
            final Authentication authentication,
            final HttpServletRequest http) {
        final ObjectNode bundle = wrapLegacyEntity("enrollments", "enrollments", body, uid);
        return handleCombined(bundle, authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC, false,
                TrackerImportCoordinator.Strategy.CREATE_AND_UPDATE);
    }

    /** Legacy DHIS2 2.41–2.42 {@code DELETE /api/enrollments/{uid}} delete alias. */
    @DeleteMapping(path = "/api/enrollments/{uid}")
    public ResponseEntity<Map<String, Object>> deleteLegacyEnrollment(
            @PathVariable("uid") final String uid,
            final Authentication authentication,
            final HttpServletRequest http) {
        final ObjectNode item = jsonMapper.createObjectNode().put("enrollment", uid);
        final ObjectNode bundle = jsonMapper.createObjectNode();
        bundle.set("enrollments", jsonMapper.createArrayNode().add(item));
        return handleCombined(bundle, authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC, false,
                TrackerImportCoordinator.Strategy.DELETE);
    }

    private ObjectNode wrapLegacyEntity(final String modernKey,
                                        final String legacyArrayKey,
                                        final JsonNode body,
                                        final String forcedUid) {
        final ObjectNode bundle = jsonMapper.createObjectNode();
        final com.fasterxml.jackson.databind.node.ArrayNode arr = jsonMapper.createArrayNode();
        if (body != null && body.isObject()) {
            if (body.has(legacyArrayKey) && body.get(legacyArrayKey).isArray()) {
                for (final JsonNode item : body.get(legacyArrayKey)) {
                    arr.add(normalizeLegacyItem(modernKey, item, forcedUid));
                }
            } else {
                arr.add(normalizeLegacyItem(modernKey, body, forcedUid));
            }
        }
        bundle.set(modernKey, arr);
        return bundle;
    }

    private JsonNode normalizeLegacyItem(final String modernKey,
                                         final JsonNode item,
                                         final String forcedUid) {
        if (!(item instanceof ObjectNode)) {
            return item;
        }
        final ObjectNode copy = (ObjectNode) item.deepCopy();
        if ("trackedEntities".equals(modernKey)) {
            if (forcedUid != null) {
                copy.put("trackedEntity", forcedUid);
            } else if (!copy.hasNonNull("trackedEntity") && copy.hasNonNull("trackedEntityInstance")) {
                copy.set("trackedEntity", copy.get("trackedEntityInstance"));
            }
        } else if ("enrollments".equals(modernKey)) {
            if (forcedUid != null) {
                copy.put("enrollment", forcedUid);
            }
            if (!copy.hasNonNull("trackedEntity") && copy.hasNonNull("trackedEntityInstance")) {
                copy.set("trackedEntity", copy.get("trackedEntityInstance"));
            }
            if (!copy.hasNonNull("enrolledAt") && copy.hasNonNull("enrollmentDate")) {
                copy.set("enrolledAt", copy.get("enrollmentDate"));
            }
        }
        return copy;
    }

    /** DHIS2-parity {@code DELETE /api/events/{eventId}}. Removes
     *  the event row + its data values from the edge mirror AND
     *  enqueues a PROGRAM_STAGE_EVENT journal tombstone so the
     *  next drain pass POSTs the matching DELETE to central
     *  (/api/tracker?importStrategy=DELETE). Payload carries the
     *  event's identity fields so the drain can build the DHIS2
     *  envelope without re-reading the (now gone) row. */
    @DeleteMapping(path = "/api/events/{eventId}")
    public ResponseEntity<Map<String, Object>> deleteEvent(
            @PathVariable("eventId") final String eventId,
            final Authentication authentication) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        // DHIS2-canonical events live in edge_tracker_event (text PK);
        // legacy UUID events live in der.event. Try the canonical path
        // first — if the id is UUID-shaped we fall through to the
        // legacy service so pre-shift events still delete cleanly.
        final TrackerEvent existing = trackerEvents.findById(eventId).orElse(null);
        if (existing != null) {
            trackerEvents.delete(eventId);
            enqueueDeleteTombstone(existing, principal.userId());
            return ResponseEntity.ok(Map.of("deleted", true,
                    "eventId", eventId));
        }
        final UUID uid;
        try {
            uid = UUID.fromString(eventId);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
        final boolean deleted = service.deleteEvent(uid);
        return deleted
                ? ResponseEntity.ok(Map.of("deleted", true,
                        "eventId", eventId))
                : ResponseEntity.notFound().build();
    }

    private void enqueueDeleteTombstone(final TrackerEvent e,
                                         final UUID actor) {
        final ObjectNode payload = jsonMapper.createObjectNode();
        payload.put("eventUid", e.eventUid());
        payload.put("enrollmentUid", e.enrollmentUid());
        payload.put("program", e.programUid());
        payload.put("programStage", e.programStageUid());
        payload.put("orgUnit", e.orgUnitUid());
        payload.put("occurredDate", e.occurredDate().toString());
        payload.put("operation", "DELETE");
        final Instant now = Instant.now(clock);
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.PROGRAM_STAGE_EVENT,
                e.eventUid(),
                payload,
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, e.workflowRunId()));
    }

    @PostMapping(path = "/api/tracker", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postTracker(@RequestBody final JsonNode body,
                                                            @RequestParam(value = "async",
                                                                    required = false,
                                                                    defaultValue = "false")
                                                                final boolean async,
                                                            @RequestParam(value = "importStrategy",
                                                                    required = false)
                                                                final String importStrategy,
                                                            final Authentication authentication,
                                                            final HttpServletRequest http) {
        final CapabilityFlags.ImportSummaryShape shape = resolveShape();
        final TrackerImportCoordinator.Strategy strategy =
                TrackerImportCoordinator.Strategy.parse(importStrategy);
        /* Gap-#5 — a DELETE strategy ALWAYS routes through the
         * coordinator, even when the payload only names top-level
         * `events`, because the legacy EventService.submit path is
         * create-only. The combined-bundle detector handles everything
         * else per Gap-#1. */
        /* Gap-#4 — async requests short-circuit to the persistent
         * queue BEFORE the combined/flat split. The worker is
         * perfectly capable of flattening either shape, and running
         * import inline in the request thread defeats the point of
         * the async envelope. */
        if (async) {
            return enqueueAsync(body, authentication, http, strategy);
        }
        if (strategy == TrackerImportCoordinator.Strategy.DELETE || isCombinedBundle(body)) {
            return handleCombined(body, authentication, http, shape, false, strategy);
        }
        final List<EventRow> rows = extractEvents(body);
        return handle(rows, authentication, http, shape);
    }

    /**
     * Gap-#4 — enqueue the bundle on {@code der.tracker_job} and
     * return 202 with the job id. The actual import runs out of band
     * in {@link ug.ac.mak.der.management.scheduler.TrackerImportWorker} which
     * polls the queue on a short cron.
     */
    private ResponseEntity<Map<String, Object>> enqueueAsync(
            final JsonNode body, final Authentication authentication,
            final HttpServletRequest http,
            final TrackerImportCoordinator.Strategy strategy) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final TrackerJobRepository repo = trackerJobs == null
                ? null : trackerJobs.getIfAvailable();
        if (repo == null) {
            /* No queue repo — fall back to synchronous. Preserves
             * test-slice contracts that don't register the repo. */
            final CapabilityFlags.ImportSummaryShape shape = resolveShape();
            if (strategy == TrackerImportCoordinator.Strategy.DELETE || isCombinedBundle(body)) {
                return handleCombined(body, authentication, http, shape, false, strategy);
            }
            return handle(extractEvents(body), authentication, http, shape);
        }
        final String payloadJson;
        try {
            payloadJson = body == null ? "{}" : jsonMapper.writeValueAsString(body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERROR",
                    "message", "payload is not valid JSON"));
        }
        final UUID jobId = repo.enqueue(
                principal.userId(), payloadJson, strategy.name(),
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        final Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", jobId.toString());
        response.put("name", "trackerImport");
        response.put("created", Instant.now(clock).toString());
        response.put("location", "/api/tracker/jobs/" + jobId);
        final Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("httpStatus", "OK");
        envelope.put("httpStatusCode", 202);
        envelope.put("status", "OK");
        envelope.put("message", "Tracker import accepted");
        envelope.put("response", response);
        return ResponseEntity.accepted().body(envelope);
    }

    private static boolean isCombinedBundle(final JsonNode body) {
        if (body == null || body.isMissingNode() || !body.isObject()) {
            return false;
        }
        if (body.hasNonNull("trackedEntities") || body.hasNonNull("enrollments")
                || body.hasNonNull("relationships")) {
            return true;
        }
        /* An "events" array that references an enrollment, trackedEntity, or
         * uses 11-char DHIS2 event UIDs routes through TrackerImportCoordinator
         * so stage-event updates never duplicate into der.event with random UUIDs. */
        final JsonNode events = body.get("events");
        if (events != null && events.isArray()) {
            for (final JsonNode ev : events) {
                if (ev.hasNonNull("enrollment")) {
                    final JsonNode enr = ev.get("enrollment");
                    if (enr.isObject() || (enr.isTextual() && !enr.asText("").isBlank())) {
                        return true;
                    }
                }
                if (ev.hasNonNull("trackedEntity")) {
                    final JsonNode tei = ev.get("trackedEntity");
                    if (tei.isObject() || (tei.isTextual() && !tei.asText("").isBlank())) {
                        return true;
                    }
                }
                final String evUid = ev.path("event").asText("");
                if (evUid.length() == 11 && evUid.matches("^[A-Za-z][A-Za-z0-9]{10}$")) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<EventRow> extractEvents(final JsonNode body) {
        if (body == null || body.isMissingNode()) {
            return List.of();
        }
        try {
            final TrackerRequest req = jsonMapper.treeToValue(body, TrackerRequest.class);
            return req == null || req.events() == null ? List.of() : req.events();
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            return List.of();
        }
    }

    private ResponseEntity<Map<String, Object>> handleCombined(
            final JsonNode body, final Authentication authentication,
            final HttpServletRequest http,
            final CapabilityFlags.ImportSummaryShape shape,
            final boolean async,
            final TrackerImportCoordinator.Strategy strategy) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final TrackerImportCoordinator coord = coordinator == null
                ? null : coordinator.getIfAvailable();
        if (coord == null) {
            /* Coordinator bean missing (shouldn't happen in production
             * but keeps the test slice contracts honest). Fall through
             * to flat-events import. */
            return handle(extractEvents(body), authentication, http, shape);
        }
        final TrackerImportCoordinator.Result result = coord.importBundle(
                body, strategy, principal.userId(), http.getRemoteAddr(),
                http.getHeader(HttpHeaders.USER_AGENT));
        /* Also process any top-level event-type (WITHOUT_REGISTRATION)
         * rows through the existing EventService so programme events
         * continue to flow through the capture-run attribution that
         * handle() wires up. The coordinator already imported tracker
         * programme-stage events; subtract them from the combined
         * count so we don't double-count. */
        final Map<String, Object> envelope = summary(
                strategy == TrackerImportCoordinator.Strategy.DELETE
                        ? 0 : result.totalImported(),
                result.conflicts().size(),
                result.conflicts(), shape);
        final Map<String, Object> importCount = objectAt(envelope, "importCount");
        final int createdCount = strategy == TrackerImportCoordinator.Strategy.DELETE
                ? 0 : result.totalImported();
        final int deletedCount = strategy == TrackerImportCoordinator.Strategy.DELETE
                ? result.totalImported() : 0;
        if (importCount != null) {
            if (strategy == TrackerImportCoordinator.Strategy.DELETE) {
                importCount.put("deleted", deletedCount);
            }
            importCount.put("trackedEntities", result.trackedEntities());
            importCount.put("enrollments", result.enrollments());
            importCount.put("events", result.events());
            importCount.put("relationships", result.relationships());
        }
        final Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("created", createdCount);
        stats.put("updated", 0);
        stats.put("deleted", deletedCount);
        stats.put("ignored", result.conflicts().size());
        stats.put("total", result.totalImported() + result.conflicts().size());
        envelope.put("stats", stats);
        final Map<String, Object> typeReportMap = new LinkedHashMap<>();
        typeReportMap.put("TRACKED_ENTITY", typeReport("TRACKED_ENTITY", result.trackedEntities()));
        typeReportMap.put("ENROLLMENT", typeReport("ENROLLMENT", result.enrollments()));
        typeReportMap.put("EVENT", typeReport("EVENT", result.events()));
        typeReportMap.put("RELATIONSHIP", typeReport("RELATIONSHIP", result.relationships()));
        envelope.put("bundleReport", Map.of(
                "status", result.conflicts().isEmpty() ? "OK" : "WARNING",
                "stats", stats,
                "typeReportMap", typeReportMap));
        return ResponseEntity.ok(envelope);
    }

    private static Map<String, Object> typeReport(final String type, final int count) {
        return Map.of(
                "trackerType", type,
                "stats", Map.of("created", count, "updated", 0, "deleted", 0,
                        "ignored", 0, "total", count),
                "objectReports", List.of());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectAt(final Map<String, Object> envelope,
                                                  final String key) {
        final Object v = envelope.get(key);
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    private CapabilityFlags.ImportSummaryShape resolveShape() {
        try {
            return engine.capabilities().importSummaryShape();
        } catch (RuntimeException ex) {
            return CapabilityFlags.ImportSummaryShape.TRACKER_IMPORT_REPORT;
        }
    }

    private ResponseEntity<Map<String, Object>> handle(final List<EventRow> rows,
                                                        final Authentication authentication,
                                                        final HttpServletRequest http,
                                                        final CapabilityFlags.ImportSummaryShape shape) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (rows == null || rows.isEmpty()) {
            return ResponseEntity.badRequest().body(summary(0, 0,
                    List.of(Map.of("object", "root", "value", "events array is required")), shape));
        }
        // §2.3.87 R-C/2 — passthrough events get wrapped in a per
        // (program, programStage, orgUnit, submitter) EVENT_CAPTURE
        // system run so each input carries workflow lineage. We derive
        // the scope from the first well-formed row; mixed-scope batches
        // all share one run (operators rarely post across multiple
        // forms in one call).
        UUID eventRunId = null;
        for (final EventRow row : rows) {
            if (row != null
                    && row.program() != null && !row.program().isBlank()
                    && row.programStage() != null && !row.programStage().isBlank()
                    && row.orgUnit() != null && !row.orgUnit().isBlank()) {
                eventRunId = systemWorkflows.ensureEventCaptureRun(
                        row.program(), row.programStage(), row.orgUnit(),
                        principal.userId());
                break;
            }
        }
        final UUID runId = eventRunId;
        final List<EventService.EventInput> inputs = new ArrayList<>(rows.size());
        for (final EventRow row : rows) {
            inputs.add(toInputWithRun(row, runId));
        }
        final EventService.EventImportResult result = service.submit(inputs, principal.userId(),
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                http.getHeader("X-DER-Referral-Next-Hop"));
        final List<Map<String, Object>> conflicts = new ArrayList<>();
        for (final EventService.Conflict c : result.conflicts()) {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", c.reference());
            m.put("value", c.reason());
            conflicts.add(m);
        }
        return ResponseEntity.ok(summary(result.imported().size(), conflicts.size(), conflicts, shape));
    }

    private EventService.EventInput toInput(final EventRow row) {
        UUID eventId;
        try {
            eventId = row.event() == null ? UUID.randomUUID() : UUID.fromString(row.event());
        } catch (IllegalArgumentException ex) {
            eventId = UUID.randomUUID();
        }
        UUID enrollmentId = null;
        if (row.enrollment() != null && !row.enrollment().isBlank()) {
            try {
                enrollmentId = UUID.fromString(row.enrollment());
            } catch (IllegalArgumentException ex) {
                enrollmentId = null;
            }
        }
        final Instant occurred = parseOccurredInstant(row.occurredAt());
        final Event.Status status = row.status() == null
                ? Event.Status.ACTIVE : Event.Status.valueOf(row.status());
        final Map<String, String> values = new LinkedHashMap<>();
        if (row.dataValues() != null) {
            for (final DataValueRow dv : row.dataValues()) {
                if (dv.dataElement() == null) {
                    continue;
                }
                values.put(dv.dataElement(), dv.value() == null ? "" : dv.value());
            }
        }
        return new EventService.EventInput(eventId, enrollmentId, row.program(), row.programStage(),
                row.orgUnit(), occurred, status, row.attributeOptionCombo(), values);
    }

    private Instant parseOccurredInstant(final String raw) {
        if (raw == null || raw.isBlank()) {
            return Instant.now(clock);
        }
        final String trimmed = raw.trim();
        try {
            return Instant.parse(trimmed);
        } catch (final DateTimeParseException ex) {
            // Capture App and legacy clients frequently send yyyy-MM-dd
            // or LocalDateTime without zone offset (yyyy-MM-ddTHH:mm:ss.SSS).
            try {
                if (trimmed.length() == 10) {
                    return java.time.LocalDate.parse(trimmed)
                            .atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
                }
                return java.time.LocalDateTime.parse(trimmed)
                        .toInstant(java.time.ZoneOffset.UTC);
            } catch (final DateTimeParseException ex2) {
                throw new IllegalArgumentException("event.occurredAt must be an ISO instant", ex);
            }
        }
    }

    private EventService.EventInput toInputWithRun(final EventRow row,
                                                     final UUID workflowRunId) {
        final EventService.EventInput base = toInput(row);
        return new EventService.EventInput(
                base.eventId(), base.enrollmentId(),
                base.programUid(), base.programStageUid(),
                base.orgUnitUid(), base.occurredAt(), base.status(),
                base.attributeOptionComboUid(), base.dataValues(),
                base.expectedVersion(), workflowRunId);
    }

    private Map<String, Object> summary(final int imported, final int ignored,
                                         final List<Map<String, Object>> conflicts,
                                         final CapabilityFlags.ImportSummaryShape shape) {
        final Map<String, Object> importCount = new LinkedHashMap<>();
        importCount.put("imported", imported);
        importCount.put("updated", 0);
        importCount.put("ignored", ignored);
        importCount.put("deleted", 0);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", conflicts.isEmpty() ? "OK" : "WARNING");
        body.put("responseType", shape == CapabilityFlags.ImportSummaryShape.TRACKER_IMPORT_REPORT
                ? "TrackerImportReport" : "ImportSummary");
        body.put("importCount", importCount);
        body.put("conflicts", conflicts);
        body.put("validationReport", Map.of("errorReports", conflicts, "warningReports", List.of()));
        body.put("derServerDate", Instant.now(clock).toString());
        return body;
    }

    public record EventsRequest(@JsonProperty("events") List<EventRow> events) { }

    public record TrackerRequest(@JsonProperty("events") List<EventRow> events) { }

    public record EventRow(
            @JsonProperty("event") String event,
            @JsonProperty("enrollment") String enrollment,
            @JsonProperty("program") String program,
            @JsonProperty("programStage") String programStage,
            @JsonProperty("orgUnit") String orgUnit,
            @JsonProperty("occurredAt") String occurredAt,
            @JsonProperty("status") String status,
            @JsonProperty("attributeOptionCombo") String attributeOptionCombo,
            @JsonProperty("dataValues") List<DataValueRow> dataValues
    ) { }

    public record DataValueRow(
            @JsonProperty("dataElement") String dataElement,
            @JsonProperty("value") String value
    ) { }
}
