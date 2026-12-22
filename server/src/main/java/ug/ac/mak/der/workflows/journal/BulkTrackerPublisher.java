package ug.ac.mak.der.workflows.journal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.compatibility.CapabilityFlags;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityUnavailableException;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointId;
import ug.ac.mak.der.sync.policy.SyncBulkAtomicMode;
import ug.ac.mak.der.sync.policy.SyncPolicy;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry.EntityType;
import ug.ac.mak.der.workflows.journal.JournalPublisher.PublishResult;
import ug.ac.mak.der.workflows.journal.JournalPublisher.TerminalState;
import ug.ac.mak.der.workflows.tracker.EnrolmentNoteRepository;
import ug.ac.mak.der.workflows.tracker.TrackerRelationshipRepository;

/**
 * Bulk dispatcher for Single Events ({@code EVENT}) and unified Tracker graphs
 * ({@code TRACKED_ENTITY}, {@code ENROLLMENT}, {@code PROGRAM_STAGE_EVENT},
 * {@code ENROLMENT_NOTE}, {@code RELATIONSHIP}).
 *
 * <p>Sends unified DHIS2 {@code /api/tracker?async=false} bundles so TEIs,
 * enrollments, stage events, notes, and relationships travel together in
 * topological dependency order, eliminating orphan-parent conflicts while
 * attributing per-UID validation errors back to exact {@code operationId}s.</p>
 */
@Service
public class BulkTrackerPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(BulkTrackerPublisher.class);
    private static final int TRACKER_POLL_MAX_ATTEMPTS = 60;
    private static final long TRACKER_POLL_INTERVAL_MS = 500L;

    private final HttpClient http;
    private final Dhis2Properties props;
    private final Dhis2CompatibilityEngine engine;
    private final ReferralPayloadEncoder referralEncoder;
    private final ObjectMapper jsonMapper;
    private final TrackerRelationshipRepository relationshipRepo;
    private final EnrolmentNoteRepository noteRepo;

    @Autowired
    public BulkTrackerPublisher(
            final HttpClient http,
            final Dhis2Properties props,
            final Dhis2CompatibilityEngine engine,
            final ReferralPayloadEncoder referralEncoder,
            final ObjectMapper jsonMapper,
            @Autowired(required = false) final TrackerRelationshipRepository relationshipRepo,
            @Autowired(required = false) final EnrolmentNoteRepository noteRepo) {
        this.http = Objects.requireNonNull(http, "http");
        this.props = Objects.requireNonNull(props, "props");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.referralEncoder = Objects.requireNonNull(referralEncoder, "referralEncoder");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
        this.relationshipRepo = relationshipRepo;
        this.noteRepo = noteRepo;
    }

    /**
     * Publishes a batch of event and/or tracker entries in bulk.
     * Upserts travel in topological order; deletes travel in reverse dependency order.
     */
    public Map<UUID, PublishResult> publishBulk(
            final List<OperationJournalEntry> entries,
            final int maxItems,
            final SyncBulkAtomicMode atomicMode,
            final Function<OperationJournalEntry, PublishResult> singleFallback) {
        final Map<UUID, PublishResult> outcomes = new LinkedHashMap<>();
        if (entries == null || entries.isEmpty()) {
            return outcomes;
        }
        if (props.central().baseUrl() == null || props.central().baseUrl().isBlank()) {
            final PublishResult notConfigured = new PublishResult(
                    -1, "central not configured", TerminalState.RETRYABLE);
            for (final OperationJournalEntry e : entries) {
                outcomes.put(e.operationId(), notConfigured);
            }
            return outcomes;
        }

        final CapabilityFlags caps;
        try {
            caps = engine.capabilities();
        } catch (Dhis2CompatibilityUnavailableException ex) {
            final PublishResult unavailable = new PublishResult(
                    -1, ex.getMessage(), TerminalState.RETRYABLE);
            for (final OperationJournalEntry e : entries) {
                outcomes.put(e.operationId(), unavailable);
            }
            return outcomes;
        }

        // Legacy DHIS2 (<2.38) lacks /api/tracker unified import — delegate cleanly to single fallback.
        if (caps.trackerApi() == CapabilityFlags.TrackerApi.LEGACY_ONLY) {
            for (final OperationJournalEntry e : entries) {
                outcomes.put(e.operationId(), singleFallback.apply(e));
            }
            return outcomes;
        }

        final String trackerPath = caps.endpointPolicy(EndpointId.TRACKER_IMPORT).path();
        final int chunkSize = Math.max(SyncPolicy.MIN_BULK_MAX_ITEMS,
                Math.min(maxItems, SyncPolicy.MAX_BULK_MAX_ITEMS));

        final List<TrackerItem> upserts = new ArrayList<>();
        final List<TrackerItem> deletes = new ArrayList<>();

        for (final OperationJournalEntry entry : entries) {
            // Skip DER-only relationships (REL-S-011) immediately as ACCEPTED.
            if (entry.entityType() == EntityType.RELATIONSHIP && isDerOnlyRelationship(entry)) {
                outcomes.put(entry.operationId(),
                        new PublishResult(200, "{\"skipped\":\"DER_ONLY_RELATIONSHIP\"}",
                                TerminalState.ACCEPTED));
                continue;
            }
            final boolean isDelete = isDeleteOperation(entry);
            final List<TrackerItem> extracted = extractItems(entry, isDelete);
            if (extracted.isEmpty()) {
                outcomes.put(entry.operationId(), singleFallback.apply(entry));
                continue;
            }
            if (isDelete) {
                deletes.addAll(extracted);
            } else {
                upserts.addAll(extracted);
            }
        }

        // 1. Upserts in topological order: trackedEntities -> enrollments -> events -> relationships.
        for (int start = 0; start < upserts.size(); start += chunkSize) {
            final List<TrackerItem> chunk = upserts.subList(
                    start, Math.min(start + chunkSize, upserts.size()));
            publishChunk(trackerPath, chunk, false, atomicMode, singleFallback, outcomes);
        }

        // 2. Deletes in reverse dependency order: relationships -> events -> enrollments -> trackedEntities.
        if (!deletes.isEmpty()) {
            deletes.sort((a, b) -> Integer.compare(deleteOrder(a.section), deleteOrder(b.section)));
            for (int start = 0; start < deletes.size(); start += chunkSize) {
                final List<TrackerItem> chunk = deletes.subList(
                        start, Math.min(start + chunkSize, deletes.size()));
                publishChunk(trackerPath, chunk, true, atomicMode, singleFallback, outcomes);
            }
        }

        return outcomes;
    }

    private void publishChunk(
            final String trackerPath,
            final List<TrackerItem> chunk,
            final boolean isDelete,
            final SyncBulkAtomicMode atomicMode,
            final Function<OperationJournalEntry, PublishResult> singleFallback,
            final Map<UUID, PublishResult> outcomes) {
        final ObjectNode envelope = jsonMapper.createObjectNode();
        final ArrayNode teis = jsonMapper.createArrayNode();
        final ArrayNode enrollments = jsonMapper.createArrayNode();
        final ArrayNode events = jsonMapper.createArrayNode();
        final ArrayNode relationships = jsonMapper.createArrayNode();

        for (final TrackerItem item : chunk) {
            switch (item.section) {
                case TRACKED_ENTITY -> teis.add(item.body);
                case ENROLLMENT -> enrollments.add(item.body);
                case EVENT -> events.add(item.body);
                case RELATIONSHIP -> relationships.add(item.body);
            }
        }
        if (teis.size() > 0) {
            envelope.set("trackedEntities", teis);
        }
        if (enrollments.size() > 0) {
            envelope.set("enrollments", enrollments);
        }
        if (events.size() > 0) {
            envelope.set("events", events);
        }
        if (relationships.size() > 0) {
            envelope.set("relationships", relationships);
        }

        final String sep = trackerPath.contains("?") ? "&" : "?";
        final String strategy = isDelete ? "DELETE" : "CREATE_AND_UPDATE";
        final String dhisAtomic = atomicMode == SyncBulkAtomicMode.ALL ? "ALL" : "OBJECT";
        final String path = trackerPath + sep
                + "async=false&importStrategy=" + strategy + "&atomicMode=" + dhisAtomic;

        final HttpResponse<String> resp;
        try {
            resp = postJson(path, envelope.toString());
        } catch (IOException ex) {
            LOG.warn("bulk tracker publish I/O failure ({} items): {}", chunk.size(), ex.getMessage());
            final TerminalState state = JournalPublisher.isUncertainNetworkFailure(ex)
                    ? TerminalState.UNKNOWN_OUTCOME : TerminalState.RETRYABLE;
            assignToChunk(chunk, new PublishResult(-1, ex.getMessage(), state), outcomes);
            return;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            assignToChunk(chunk, new PublishResult(-1, "interrupted", TerminalState.RETRYABLE), outcomes);
            return;
        }

        int status = resp.statusCode();
        String respBody = resp.body() == null ? "" : resp.body();

        // If Central queued an async tracker job despite async=false, follow it to completion.
        if (status / 100 == 2) {
            final String polledReport = maybePollTrackerJob(respBody);
            if (polledReport != null) {
                respBody = polledReport;
            }
        }

        if (status / 100 != 2) {
            final TerminalState classified = ResponseClassifier.classify(status);
            if (classified == TerminalState.RETRYABLE || atomicMode == SyncBulkAtomicMode.ALL) {
                assignToChunk(chunk, new PublishResult(status, respBody, classified), outcomes);
                return;
            }
            if (!attributeTrackerErrors(status, respBody, chunk, isDelete, outcomes)) {
                fallbackChunkIndividually(chunk, singleFallback, outcomes);
            }
            return;
        }

        // 2xx response — inspect top-level status and per-UID validationReport.errorReports[].
        try {
            final JsonNode root = jsonMapper.readTree(respBody);
            final String topStatus = textOrNull(root, "status");
            final Map<String, List<String>> errorsByUid = collectErrorsByUid(root);
            if (errorsByUid.isEmpty() && !"ERROR".equalsIgnoreCase(topStatus)) {
                final PublishResult accepted = new PublishResult(status, respBody, TerminalState.ACCEPTED);
                for (final TrackerItem item : chunk) {
                    mergeOutcome(item.entry.operationId(), accepted, outcomes);
                    applyLocalSideEffect(item, isDelete);
                }
                return;
            }
            if (atomicMode == SyncBulkAtomicMode.ALL) {
                assignToChunk(chunk, new PublishResult(409, respBody, TerminalState.CONFLICT), outcomes);
                return;
            }
            if (!errorsByUid.isEmpty() && applyUidAttribution(status, respBody, chunk, isDelete, errorsByUid, outcomes)) {
                return;
            }
            // Opaque ERROR without UID attribution — isolate safely via single-item fallback.
            fallbackChunkIndividually(chunk, singleFallback, outcomes);
        } catch (IOException ex) {
            final PublishResult accepted = new PublishResult(status, respBody, TerminalState.ACCEPTED);
            for (final TrackerItem item : chunk) {
                mergeOutcome(item.entry.operationId(), accepted, outcomes);
                applyLocalSideEffect(item, isDelete);
            }
        }
    }

    private boolean attributeTrackerErrors(
            final int status,
            final String respBody,
            final List<TrackerItem> chunk,
            final boolean isDelete,
            final Map<UUID, PublishResult> outcomes) {
        try {
            final JsonNode root = jsonMapper.readTree(respBody);
            final Map<String, List<String>> errorsByUid = collectErrorsByUid(root);
            if (errorsByUid.isEmpty()) {
                return false;
            }
            return applyUidAttribution(status, respBody, chunk, isDelete, errorsByUid, outcomes);
        } catch (IOException ex) {
            return false;
        }
    }

    private boolean applyUidAttribution(
            final int status,
            final String respBody,
            final List<TrackerItem> chunk,
            final boolean isDelete,
            final Map<String, List<String>> errorsByUid,
            final Map<UUID, PublishResult> outcomes) {
        boolean matchedAny = false;
        for (final TrackerItem item : chunk) {
            if (item.uid != null && errorsByUid.containsKey(item.uid)) {
                matchedAny = true;
                break;
            }
        }
        if (!matchedAny) {
            return false;
        }
        for (final TrackerItem item : chunk) {
            final List<String> errs = item.uid == null ? null : errorsByUid.get(item.uid);
            if (errs != null && !errs.isEmpty()) {
                mergeOutcome(item.entry.operationId(),
                        new PublishResult(409, String.join("; ", errs), TerminalState.CONFLICT),
                        outcomes);
            } else {
                mergeOutcome(item.entry.operationId(),
                        new PublishResult(status, respBody, TerminalState.ACCEPTED),
                        outcomes);
                applyLocalSideEffect(item, isDelete);
            }
        }
        return true;
    }

    private Map<String, List<String>> collectErrorsByUid(final JsonNode root) {
        final Map<String, List<String>> out = new HashMap<>();
        final JsonNode validation = root.path("validationReport");
        final JsonNode errorReports = validation.path("errorReports");
        if (errorReports.isArray()) {
            for (final JsonNode err : errorReports) {
                final String uid = textOrNull(err, "uid");
                if (uid != null && !uid.isBlank()) {
                    out.computeIfAbsent(uid, k -> new ArrayList<>()).add(err.toString());
                }
            }
        }
        final JsonNode typeMap = root.path("bundleReport").path("typeReportMap");
        if (typeMap.isObject()) {
            typeMap.fields().forEachRemaining(e -> {
                final JsonNode objectReports = e.getValue().path("objectReports");
                if (objectReports.isArray()) {
                    for (final JsonNode or : objectReports) {
                        final JsonNode errs = or.path("errorReports");
                        if (errs.isArray() && errs.size() > 0) {
                            final String uid = textOrNull(or, "uid");
                            if (uid != null && !uid.isBlank()) {
                                out.computeIfAbsent(uid, k -> new ArrayList<>()).add(errs.toString());
                            }
                        }
                    }
                }
            });
        }
        return out;
    }

    private void applyLocalSideEffect(final TrackerItem item, final boolean isDelete) {
        if (item.entry.entityType() == EntityType.RELATIONSHIP && relationshipRepo != null && item.uid != null) {
            try {
                if (isDelete) {
                    relationshipRepo.purge(item.uid);
                } else {
                    relationshipRepo.markSynced(item.uid, item.uid, java.time.Instant.now());
                }
            } catch (RuntimeException ex) {
                LOG.warn("bulk tracker: relationship repo side-effect failed for {}: {}", item.uid, ex.getMessage());
            }
        } else if (item.entry.entityType() == EntityType.ENROLMENT_NOTE && noteRepo != null && item.noteUid != null) {
            try {
                noteRepo.markSynced(item.noteUid, item.noteUid);
            } catch (RuntimeException ex) {
                LOG.warn("bulk tracker: note repo side-effect failed for {}: {}", item.noteUid, ex.getMessage());
            }
        }
    }

    private List<TrackerItem> extractItems(final OperationJournalEntry entry, final boolean isDelete) {
        final List<TrackerItem> out = new ArrayList<>();
        try {
            if (entry.entityType() == EntityType.ENROLMENT_NOTE) {
                final JsonNode payload = entry.payload();
                final String enrollmentUid = textOrNull(payload, "enrollmentUid");
                final String noteUid = textOrNull(payload, "noteUid");
                final String noteText = textOrNull(payload, "value");
                if (enrollmentUid == null || noteUid == null || noteText == null) {
                    return out;
                }
                final ObjectNode enr = jsonMapper.createObjectNode();
                enr.put("enrollment", enrollmentUid);
                final ObjectNode note = jsonMapper.createObjectNode();
                note.put("note", noteUid);
                note.put("value", noteText);
                enr.putArray("notes").add(note);
                out.add(new TrackerItem(Section.ENROLLMENT, enrollmentUid, noteUid, enr, entry));
                return out;
            }
            if (entry.entityType() == EntityType.RELATIONSHIP) {
                final JsonNode payload = entry.payload();
                final String relUid = textOrNull(payload, "relationshipUid");
                if (relUid == null || relUid.isBlank()) {
                    return out;
                }
                final ObjectNode rel = jsonMapper.createObjectNode();
                rel.put("relationship", relUid);
                if (!isDelete) {
                    final String relType = textOrNull(payload, "relationshipTypeUid");
                    final String fromKind = textOrNull(payload, "fromKind");
                    final String fromUid = textOrNull(payload, "fromUid");
                    final String toKind = textOrNull(payload, "toKind");
                    final String toUid = textOrNull(payload, "toUid");
                    if (relType == null || fromUid == null || toUid == null) {
                        return out;
                    }
                    rel.put("relationshipType", relType);
                    final ObjectNode fromObj = rel.putObject("from");
                    fromObj.putObject(sideFieldName(fromKind)).put(sideFieldName(fromKind), fromUid);
                    final ObjectNode toObj = rel.putObject("to");
                    toObj.putObject(sideFieldName(toKind)).put(sideFieldName(toKind), toUid);
                }
                out.add(new TrackerItem(Section.RELATIONSHIP, relUid, null, rel, entry));
                return out;
            }

            final JsonNode shaped = jsonMapper.readTree(referralEncoder.body(entry));
            if (shaped == null || !shaped.isObject()) {
                return out;
            }
            collectSection(shaped, "trackedEntities", "trackedEntity", Section.TRACKED_ENTITY, entry, out);
            collectSection(shaped, "enrollments", "enrollment", Section.ENROLLMENT, entry, out);
            collectSection(shaped, "events", "event", Section.EVENT, entry, out);
            collectSection(shaped, "relationships", "relationship", Section.RELATIONSHIP, entry, out);

            // Handle bare single-event payload ({ "event": "...", "program": ... })
            if (out.isEmpty() && entry.entityType() == EntityType.EVENT && shaped instanceof ObjectNode obj) {
                final String uid = textOrNull(obj, "event");
                out.add(new TrackerItem(Section.EVENT, uid != null ? uid : entry.entityRef(), null, obj.deepCopy(), entry));
            }
        } catch (IOException ex) {
            LOG.warn("bulk tracker: failed to parse payload for {}: {}", entry.operationId(), ex.getMessage());
        }
        return out;
    }

    private static void collectSection(
            final JsonNode shaped,
            final String arrayField,
            final String uidField,
            final Section section,
            final OperationJournalEntry entry,
            final List<TrackerItem> out) {
        final JsonNode arr = shaped.get(arrayField);
        if (arr != null && arr.isArray()) {
            for (final JsonNode item : arr) {
                if (item instanceof ObjectNode obj) {
                    final String uid = textOrNull(obj, uidField);
                    out.add(new TrackerItem(section, uid != null ? uid : entry.entityRef(), null, obj.deepCopy(), entry));
                }
            }
        }
    }

    private String maybePollTrackerJob(final String initialBody) {
        if (initialBody == null || initialBody.isBlank()) {
            return null;
        }
        final String jobId;
        try {
            final JsonNode root = jsonMapper.readTree(initialBody);
            final JsonNode idNode = root.path("response").path("id");
            if (!idNode.isTextual() || idNode.asText().isBlank()) {
                return null;
            }
            jobId = idNode.asText();
        } catch (IOException ex) {
            return null;
        }
        final String jobsBase = props.central().baseUrl() + "/api/tracker/jobs/" + jobId;
        for (int attempt = 0; attempt < TRACKER_POLL_MAX_ATTEMPTS; attempt++) {
            try {
                Thread.sleep(TRACKER_POLL_INTERVAL_MS);
                final HttpResponse<String> poll = http.send(
                        buildAuthenticatedGet(URI.create(jobsBase)),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (poll.statusCode() / 100 != 2) {
                    continue;
                }
                final JsonNode logs = jsonMapper.readTree(poll.body());
                if (!logs.isArray() || logs.size() == 0) {
                    continue;
                }
                if (logs.get(0).path("completed").asBoolean(false)) {
                    final HttpResponse<String> report = http.send(
                            buildAuthenticatedGet(URI.create(jobsBase + "/report")),
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    return report.body() == null ? "" : report.body();
                }
            } catch (IOException ex) {
                return null;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    private HttpResponse<String> postJson(final String path, final String body)
            throws IOException, InterruptedException {
        final URI uri = URI.create(props.central().baseUrl() + path);
        final HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1_000, props.central().connectTimeoutMillis())))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        applyAuth(req);
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpRequest buildAuthenticatedGet(final URI uri) {
        final HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1_000, props.central().connectTimeoutMillis())))
                .header("Accept", "application/json")
                .GET();
        applyAuth(req);
        return req.build();
    }

    private void applyAuth(final HttpRequest.Builder req) {
        if (props.central().username() != null && !props.central().username().isBlank()) {
            final String token = props.central().username() + ":"
                    + (props.central().password() == null ? "" : props.central().password());
            req.header("Authorization", "Basic "
                    + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private boolean isDerOnlyRelationship(final OperationJournalEntry entry) {
        if (relationshipRepo == null || entry.payload() == null) {
            return false;
        }
        final String uid = textOrNull(entry.payload(), "relationshipUid");
        if (uid == null || uid.isBlank()) {
            return false;
        }
        try {
            final var row = relationshipRepo.findById(uid);
            if (row.isPresent() && row.get().relClass() != null && !row.get().relClass().syncsToCentral()) {
                relationshipRepo.markSyncStatus(uid,
                        ug.ac.mak.der.workflows.tracker.TrackerRelationship.SyncStatus.SYNCED,
                        java.time.Instant.now());
                return true;
            }
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean isDeleteOperation(final OperationJournalEntry entry) {
        if (entry.payload() == null) {
            return false;
        }
        final String op = textOrNull(entry.payload(), "operation");
        return "DELETE".equalsIgnoreCase(op);
    }

    private static int deleteOrder(final Section section) {
        return switch (section) {
            case RELATIONSHIP -> 0;
            case EVENT -> 1;
            case ENROLLMENT -> 2;
            case TRACKED_ENTITY -> 3;
        };
    }

    private static String sideFieldName(final String kind) {
        if (kind == null) {
            return "trackedEntity";
        }
        return switch (kind) {
            case "ENROLLMENT" -> "enrollment";
            case "EVENT" -> "event";
            default -> "trackedEntity";
        };
    }

    private static void fallbackChunkIndividually(
            final List<TrackerItem> chunk,
            final Function<OperationJournalEntry, PublishResult> singleFallback,
            final Map<UUID, PublishResult> outcomes) {
        final Set<UUID> seen = new HashSet<>();
        for (final TrackerItem item : chunk) {
            if (seen.add(item.entry.operationId())) {
                outcomes.put(item.entry.operationId(), singleFallback.apply(item.entry));
            }
        }
    }

    private static void assignToChunk(
            final List<TrackerItem> chunk,
            final PublishResult result,
            final Map<UUID, PublishResult> outcomes) {
        for (final TrackerItem item : chunk) {
            mergeOutcome(item.entry.operationId(), result, outcomes);
        }
    }

    private static void mergeOutcome(
            final UUID opId,
            final PublishResult next,
            final Map<UUID, PublishResult> outcomes) {
        final PublishResult existing = outcomes.get(opId);
        if (existing == null || existing.terminal() == TerminalState.ACCEPTED) {
            outcomes.put(opId, next);
        }
    }

    private static String textOrNull(final JsonNode node, final String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText(null);
    }

    private enum Section {
        TRACKED_ENTITY, ENROLLMENT, EVENT, RELATIONSHIP
    }

    private record TrackerItem(
            Section section,
            String uid,
            String noteUid,
            ObjectNode body,
            OperationJournalEntry entry) { }
}
