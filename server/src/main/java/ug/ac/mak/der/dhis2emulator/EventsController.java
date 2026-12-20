package ug.ac.mak.der.dhis2emulator;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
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

import ug.ac.mak.der.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflow.SystemWorkflowService;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;
import ug.ac.mak.der.workflows.events.Event;
import ug.ac.mak.der.workflows.events.EventService;
import ug.ac.mak.der.workflows.tracker.TrackerEvent;
import ug.ac.mak.der.workflows.tracker.TrackerEventRepository;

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

    public EventsController(final EventService service,
                             final Dhis2CompatibilityEngine engine,
                             final SystemWorkflowService systemWorkflows,
                             final TrackerEventRepository trackerEvents,
                             final OperationJournalRepository journal,
                             final ObjectMapper jsonMapper,
                             final Clock clock,
                             final ObjectProvider<TrackerJobRepository> trackerJobs) {
        this.service = service;
        this.engine = engine;
        this.systemWorkflows = systemWorkflows;
        this.trackerEvents = trackerEvents;
        this.journal = journal;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.trackerJobs = trackerJobs;
    }

    @PostMapping(path = "/api/events", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> postEvents(@RequestBody final EventsRequest body,
                                                           final Authentication authentication,
                                                           final HttpServletRequest http) {
        return handle(body == null ? List.of() : body.events(), authentication, http,
                CapabilityFlags.ImportSummaryShape.CLASSIC);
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
    public ResponseEntity<Map<String, Object>> postTracker(@RequestBody final TrackerRequest body,
                                                            @RequestParam(value = "async",
                                                                    required = false,
                                                                    defaultValue = "false")
                                                                final boolean async,
                                                            final Authentication authentication,
                                                            final HttpServletRequest http) {
        final CapabilityFlags.ImportSummaryShape shape = resolveShape();
        if (body != null && body.hasUnsupportedObjects()) {
            return ResponseEntity.badRequest().body(summary(0, 0,
                    List.of(Map.of("object", "root", "value", "Only event imports are supported")), shape));
        }
        final List<EventRow> rows = body == null ? List.of() : body.events();
        if (!async) {
            return handle(rows, authentication, http, shape);
        }
        return handleAsync(rows, authentication, http, shape);
    }

    /** Persist the request before acknowledging. The worker consumes it later. */
    private ResponseEntity<Map<String, Object>> handleAsync(final List<EventRow> rows,
                                                              final Authentication authentication,
                                                              final HttpServletRequest http,
                                                              final CapabilityFlags.ImportSummaryShape shape) {
        if (!(authentication instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final TrackerJobRepository repo = trackerJobs == null ? null : trackerJobs.getIfAvailable();
        if (repo == null) {
            return ResponseEntity.status(503).body(Map.of("message", "Tracker job queue unavailable"));
        }
        if (rows == null || rows.isEmpty()) {
            return ResponseEntity.badRequest().body(summary(0, 0,
                    List.of(Map.of("object", "root", "value", "events array is required")), shape));
        }
        final UUID jobId = repo.enqueue(principal.userId(), new PendingImport(rows,
                http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT),
                http.getHeader("X-DER-Referral-Next-Hop"), shape));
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
        return executeImport(rows, principal.userId(), http.getRemoteAddr(),
                http.getHeader(HttpHeaders.USER_AGENT), http.getHeader("X-DER-Referral-Next-Hop"), shape);
    }

    ResponseEntity<Map<String, Object>> executeImport(final List<EventRow> rows,
            final UUID userId, final String ip, final String userAgent, final String nextHop,
            final CapabilityFlags.ImportSummaryShape shape) {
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
                        userId);
                break;
            }
        }
        final UUID runId = eventRunId;
        final List<EventService.EventInput> inputs = new ArrayList<>(rows.size());
        for (final EventRow row : rows) {
            inputs.add(toInputWithRun(row, runId));
        }
        final EventService.EventImportResult result = service.submit(inputs, userId,
                ip, userAgent, nextHop);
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
        final Instant occurred;
        try {
            occurred = row.occurredAt() == null
                    ? Instant.now(clock) : Instant.parse(row.occurredAt());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("event.occurredAt must be an ISO instant", ex);
        }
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

    public record PendingImport(List<EventRow> events, String ip, String userAgent, String nextHop,
                                CapabilityFlags.ImportSummaryShape shape) { }

    public record EventsRequest(@JsonProperty("events") List<EventRow> events) { }

    public record TrackerRequest(@JsonProperty("events") List<EventRow> events,
            @JsonProperty("trackedEntities") List<Map<String, Object>> trackedEntities,
            @JsonProperty("enrollments") List<Map<String, Object>> enrollments,
            @JsonProperty("relationships") List<Map<String, Object>> relationships) {
        boolean hasUnsupportedObjects() {
            return (trackedEntities != null && !trackedEntities.isEmpty())
                    || (enrollments != null && !enrollments.isEmpty())
                    || (relationships != null && !relationships.isEmpty());
        }
    }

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
