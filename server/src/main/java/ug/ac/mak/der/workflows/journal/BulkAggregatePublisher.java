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
import org.springframework.stereotype.Service;

import ug.ac.mak.der.integration.dhis2.Dhis2Properties;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityEngine;
import ug.ac.mak.der.integration.dhis2.compatibility.Dhis2CompatibilityUnavailableException;
import ug.ac.mak.der.integration.dhis2.compatibility.EndpointId;
import ug.ac.mak.der.sync.policy.SyncBulkAtomicMode;
import ug.ac.mak.der.sync.policy.SyncPolicy;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.journal.JournalPublisher.PublishResult;
import ug.ac.mak.der.workflows.journal.JournalPublisher.TerminalState;

/**
 * Bulk dispatcher for Aggregate Datasets ({@code AGGREGATE_DATA_VALUE}) and
 * Dataset Completions ({@code AGGREGATE_DATASET_COMPLETION}).
 *
 * <p>Coalesces many individual journal rows into chunked
 * {@code POST /api/dataValueSets} and
 * {@code POST /api/completeDataSetRegistrations} requests, deduplicating
 * repeated edits to the same cell (last-write-wins within the batch) and
 * attributing DHIS2 per-item conflicts back to exact {@code operationId}s.</p>
 */
@Service
public class BulkAggregatePublisher {

    private static final Logger LOG = LoggerFactory.getLogger(BulkAggregatePublisher.class);

    private final HttpClient http;
    private final Dhis2Properties props;
    private final Dhis2CompatibilityEngine engine;
    private final ReferralPayloadEncoder referralEncoder;
    private final ObjectMapper jsonMapper;

    public BulkAggregatePublisher(
            final HttpClient http,
            final Dhis2Properties props,
            final Dhis2CompatibilityEngine engine,
            final ReferralPayloadEncoder referralEncoder,
            final ObjectMapper jsonMapper) {
        this.http = Objects.requireNonNull(http, "http");
        this.props = Objects.requireNonNull(props, "props");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.referralEncoder = Objects.requireNonNull(referralEncoder, "referralEncoder");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
    }

    /**
     * Publishes a batch of {@code AGGREGATE_DATA_VALUE} entries using bulk
     * {@code POST /api/dataValueSets} chunks.
     */
    public Map<UUID, PublishResult> publishAggregateValues(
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

        final String basePath;
        try {
            basePath = engine.capabilities().endpointPolicy(EndpointId.DATA_VALUE_SETS).path();
        } catch (Dhis2CompatibilityUnavailableException ex) {
            final PublishResult unavailable = new PublishResult(
                    -1, ex.getMessage(), TerminalState.RETRYABLE);
            for (final OperationJournalEntry e : entries) {
                outcomes.put(e.operationId(), unavailable);
            }
            return outcomes;
        }

        final int chunkSize = Math.max(SyncPolicy.MIN_BULK_MAX_ITEMS,
                Math.min(maxItems, SyncPolicy.MAX_BULK_MAX_ITEMS));

        // Group dataValues by cell key. Coalesce ONLY same-contributor edits or
        // identical values; competing divergent edits from different users or
        // devices are routed to CONFLICT_REVIEW (Proposal §3.3: no silent LWW).
        final Map<String, CoalescedCell> coalesced = new LinkedHashMap<>();
        final Set<String> conflictedCells = new HashSet<>();
        final List<OperationJournalEntry> unparseable = new ArrayList<>();

        for (final OperationJournalEntry entry : entries) {
            final List<ObjectNode> values = extractDataValues(entry);
            if (values.isEmpty()) {
                unparseable.add(entry);
                continue;
            }
            for (final ObjectNode dv : values) {
                final String cellKey = cellKeyOf(dv);
                final CoalescedCell existing = coalesced.get(cellKey);
                if (existing == null) {
                    final List<OperationJournalEntry> owners = new ArrayList<>();
                    owners.add(entry);
                    coalesced.put(cellKey, new CoalescedCell(dv, owners, contributorKey(entry, dv)));
                } else {
                    final String prevVal = existing.latestValue.path("value").asText("");
                    final String nextVal = dv.path("value").asText("");
                    final String nextContrib = contributorKey(entry, dv);
                    if (!prevVal.equals(nextVal) && !existing.contributorKey.equals(nextContrib)) {
                        conflictedCells.add(cellKey);
                    } else {
                        existing.latestValue = dv;
                    }
                    if (!existing.entries.contains(entry)) {
                        existing.entries.add(entry);
                    }
                }
            }
        }

        // Route competing cross-contributor edits to CONFLICT_REVIEW instead of silent LWW.
        for (final String cellKey : conflictedCells) {
            final CoalescedCell cell = coalesced.remove(cellKey);
            if (cell != null) {
                final String reason = "{\"code\":\"COMPETING_CONCURRENT_EDIT\","
                        + "\"cell\":\"" + cellKey + "\","
                        + "\"message\":\"Multiple contributors submitted divergent values for the same cell\"}";
                final PublishResult conflict = new PublishResult(409, reason, TerminalState.CONFLICT);
                for (final OperationJournalEntry e : cell.entries) {
                    outcomes.put(e.operationId(), conflict);
                }
            }
        }

        // Delegate any malformed/non-standard entries to single fallback so they classify cleanly.
        for (final OperationJournalEntry entry : unparseable) {
            outcomes.put(entry.operationId(), singleFallback.apply(entry));
        }

        final List<CoalescedCell> allCells = new ArrayList<>(coalesced.values());
        for (int start = 0; start < allCells.size(); start += chunkSize) {
            final List<CoalescedCell> chunk = allCells.subList(
                    start, Math.min(start + chunkSize, allCells.size()));
            publishAggregateChunk(basePath, chunk, atomicMode, singleFallback, outcomes);
        }
        return outcomes;
    }

    private void publishAggregateChunk(
            final String basePath,
            final List<CoalescedCell> chunk,
            final SyncBulkAtomicMode atomicMode,
            final Function<OperationJournalEntry, PublishResult> singleFallback,
            final Map<UUID, PublishResult> outcomes) {
        final ObjectNode envelope = jsonMapper.createObjectNode();
        final ArrayNode dataValues = envelope.putArray("dataValues");
        for (final CoalescedCell cell : chunk) {
            dataValues.add(cell.latestValue);
        }

        final String sep = basePath.contains("?") ? "&" : "?";
        final String path = basePath + sep + "importStrategy=CREATE_AND_UPDATE&dryRun=false";
        final HttpResponse<String> resp;
        try {
            resp = postJson(path, envelope.toString());
        } catch (IOException ex) {
            LOG.warn("bulk aggregate publish I/O failure ({} cells): {}", chunk.size(), ex.getMessage());
            final TerminalState state = JournalPublisher.isUncertainNetworkFailure(ex)
                    ? TerminalState.UNKNOWN_OUTCOME : TerminalState.RETRYABLE;
            final PublishResult res = new PublishResult(-1, ex.getMessage(), state);
            assignToChunk(chunk, res, outcomes);
            return;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            final PublishResult retry = new PublishResult(-1, "interrupted", TerminalState.RETRYABLE);
            assignToChunk(chunk, retry, outcomes);
            return;
        }

        final int status = resp.statusCode();
        final String respBody = resp.body() == null ? "" : resp.body();

        if (status / 100 != 2) {
            final TerminalState classified = ResponseClassifier.classify(status);
            if (classified == TerminalState.RETRYABLE || atomicMode == SyncBulkAtomicMode.ALL) {
                assignToChunk(chunk, new PublishResult(status, respBody, classified), outcomes);
                return;
            }
            // Partial isolation on 4xx/409: try attributing conflicts first, else bisect via single fallback.
            if (!attributeAggregateConflicts(status, respBody, chunk, outcomes)) {
                fallbackChunkIndividually(chunk, singleFallback, outcomes);
            }
            return;
        }

        // 2xx response — inspect importCount + conflicts[].
        try {
            final JsonNode root = jsonMapper.readTree(respBody);
            final JsonNode responseNode = root.path("response").isObject()
                    ? root.path("response") : root;
            final JsonNode counts = responseNode.path("importCount");
            final JsonNode conflictsNode = responseNode.path("conflicts");
            final boolean hasConflicts = conflictsNode.isArray() && conflictsNode.size() > 0;
            final int imported = counts.path("imported").asInt(0);
            final int updated = counts.path("updated").asInt(0);
            final int ignored = counts.path("ignored").asInt(0);

            if (!hasConflicts && (imported > 0 || updated > 0 || !counts.isObject())) {
                assignToChunk(chunk, new PublishResult(status, respBody, TerminalState.ACCEPTED), outcomes);
                return;
            }
            if (hasConflicts) {
                if (atomicMode == SyncBulkAtomicMode.ALL) {
                    assignToChunk(chunk, new PublishResult(409, respBody, TerminalState.CONFLICT), outcomes);
                    return;
                }
                if (attributeAggregateConflicts(status, respBody, chunk, outcomes)) {
                    return;
                }
            }
            if (ignored > 0 || (imported == 0 && updated == 0 && counts.isObject())) {
                // Opaque zero-import or unattributed ignore — bisect safely via single fallback.
                fallbackChunkIndividually(chunk, singleFallback, outcomes);
                return;
            }
            assignToChunk(chunk, new PublishResult(status, respBody, TerminalState.ACCEPTED), outcomes);
        } catch (IOException ex) {
            LOG.warn("bulk aggregate: could not parse 2xx response ({}); marking ACCEPTED", ex.getMessage());
            assignToChunk(chunk, new PublishResult(status, respBody, TerminalState.ACCEPTED), outcomes);
        }
    }

    /**
     * Maps DHIS2 {@code conflicts[]} back to exact chunk cells via {@code indexes[]}
     * (DHIS2 2.38–2.44) or {@code object} UID match.
     *
     * @return {@code true} if at least one conflict was attributed cleanly.
     */
    private boolean attributeAggregateConflicts(
            final int status,
            final String respBody,
            final List<CoalescedCell> chunk,
            final Map<UUID, PublishResult> outcomes) {
        try {
            final JsonNode root = jsonMapper.readTree(respBody);
            final JsonNode responseNode = root.path("response").isObject()
                    ? root.path("response") : root;
            final JsonNode conflicts = responseNode.path("conflicts");
            if (!conflicts.isArray() || conflicts.size() == 0) {
                return false;
            }
            final Map<Integer, List<String>> errorsByIndex = new HashMap<>();
            for (final JsonNode c : conflicts) {
                final String msg = c.toString();
                final JsonNode indexes = c.path("indexes");
                boolean matched = false;
                if (indexes.isArray() && indexes.size() > 0) {
                    for (final JsonNode idxNode : indexes) {
                        if (idxNode.isInt()) {
                            final int idx = idxNode.asInt();
                            if (idx >= 0 && idx < chunk.size()) {
                                errorsByIndex.computeIfAbsent(idx, k -> new ArrayList<>()).add(msg);
                                matched = true;
                            }
                        }
                    }
                }
                if (!matched) {
                    final String obj = c.path("object").asText("");
                    if (!obj.isBlank()) {
                        for (int i = 0; i < chunk.size(); i++) {
                            if (cellReferencesUid(chunk.get(i).latestValue, obj)) {
                                errorsByIndex.computeIfAbsent(i, k -> new ArrayList<>()).add(msg);
                                matched = true;
                            }
                        }
                    }
                }
            }
            if (errorsByIndex.isEmpty()) {
                return false;
            }
            for (int i = 0; i < chunk.size(); i++) {
                final CoalescedCell cell = chunk.get(i);
                final List<String> errs = errorsByIndex.get(i);
                final PublishResult cellRes = (errs != null && !errs.isEmpty())
                        ? new PublishResult(409, String.join("; ", errs), TerminalState.CONFLICT)
                        : new PublishResult(status, respBody, TerminalState.ACCEPTED);
                for (final OperationJournalEntry e : cell.entries) {
                    mergeEntryOutcome(e.operationId(), cellRes, outcomes);
                }
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * Publishes a batch of {@code AGGREGATE_DATASET_COMPLETION} entries into
     * chunked {@code POST /api/completeDataSetRegistrations} requests.
     */
    public Map<UUID, PublishResult> publishCompletions(
            final List<OperationJournalEntry> entries,
            final int maxItems,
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

        final int chunkSize = Math.max(SyncPolicy.MIN_BULK_MAX_ITEMS,
                Math.min(maxItems, SyncPolicy.MAX_BULK_MAX_ITEMS));

        for (int start = 0; start < entries.size(); start += chunkSize) {
            final List<OperationJournalEntry> chunk = entries.subList(
                    start, Math.min(start + chunkSize, entries.size()));
            final ObjectNode envelope = jsonMapper.createObjectNode();
            final ArrayNode regs = envelope.putArray("completeDataSetRegistrations");
            final List<OperationJournalEntry> included = new ArrayList<>();
            for (final OperationJournalEntry e : chunk) {
                final List<ObjectNode> items = extractCompletions(e);
                if (items.isEmpty()) {
                    outcomes.put(e.operationId(), singleFallback.apply(e));
                } else {
                    for (final ObjectNode item : items) {
                        regs.add(item);
                    }
                    included.add(e);
                }
            }
            if (included.isEmpty()) {
                continue;
            }
            try {
                final HttpResponse<String> resp = postJson(
                        "/api/completeDataSetRegistrations", envelope.toString());
                final int status = resp.statusCode();
                final String body = resp.body() == null ? "" : resp.body();
                final TerminalState term = ResponseClassifier.classify(status);
                if (term == TerminalState.ACCEPTED || term == TerminalState.RETRYABLE) {
                    final PublishResult res = new PublishResult(status, body, term);
                    for (final OperationJournalEntry e : included) {
                        outcomes.put(e.operationId(), res);
                    }
                } else {
                    for (final OperationJournalEntry e : included) {
                        outcomes.put(e.operationId(), singleFallback.apply(e));
                    }
                }
            } catch (IOException ex) {
                final PublishResult retry = new PublishResult(-1, ex.getMessage(), TerminalState.RETRYABLE);
                for (final OperationJournalEntry e : included) {
                    outcomes.put(e.operationId(), retry);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                final PublishResult retry = new PublishResult(-1, "interrupted", TerminalState.RETRYABLE);
                for (final OperationJournalEntry e : included) {
                    outcomes.put(e.operationId(), retry);
                }
            }
        }
        return outcomes;
    }

    private List<ObjectNode> extractDataValues(final OperationJournalEntry entry) {
        final List<ObjectNode> out = new ArrayList<>();
        try {
            final JsonNode root = jsonMapper.readTree(referralEncoder.body(entry));
            if (root == null || !root.isObject()) {
                return out;
            }
            final JsonNode arr = root.get("dataValues");
            if (arr != null && arr.isArray()) {
                final String topDs = textOrNull(root, "dataSet");
                final String topPeriod = textOrNull(root, "period");
                final String topOu = textOrNull(root, "orgUnit");
                final String topAoc = textOrNull(root, "attributeOptionCombo");
                for (final JsonNode item : arr) {
                    if (item instanceof ObjectNode obj) {
                        final ObjectNode copy = obj.deepCopy();
                        if (topDs != null && !copy.hasNonNull("dataSet")) {
                            copy.put("dataSet", topDs);
                        }
                        if (topPeriod != null && !copy.hasNonNull("period")) {
                            copy.put("period", topPeriod);
                        }
                        if (topOu != null && !copy.hasNonNull("orgUnit")) {
                            copy.put("orgUnit", topOu);
                        }
                        if (topAoc != null && !copy.hasNonNull("attributeOptionCombo")) {
                            copy.put("attributeOptionCombo", topAoc);
                        }
                        out.add(copy);
                    }
                }
            } else if (root.hasNonNull("dataElement") && root instanceof ObjectNode obj) {
                out.add(obj.deepCopy());
            }
        } catch (IOException ex) {
            LOG.warn("bulk aggregate: failed to parse payload for {}: {}",
                    entry.operationId(), ex.getMessage());
        }
        return out;
    }

    private List<ObjectNode> extractCompletions(final OperationJournalEntry entry) {
        final List<ObjectNode> out = new ArrayList<>();
        try {
            final JsonNode root = jsonMapper.readTree(referralEncoder.body(entry));
            if (root == null || !root.isObject()) {
                return out;
            }
            final JsonNode arr = root.get("completeDataSetRegistrations");
            if (arr != null && arr.isArray()) {
                for (final JsonNode item : arr) {
                    if (item instanceof ObjectNode obj) {
                        out.add(obj.deepCopy());
                    }
                }
            } else if (root.hasNonNull("dataSet") && root instanceof ObjectNode obj) {
                out.add(obj.deepCopy());
            }
        } catch (IOException ex) {
            LOG.warn("bulk completion: failed to parse payload for {}: {}",
                    entry.operationId(), ex.getMessage());
        }
        return out;
    }

    private HttpResponse<String> postJson(final String path, final String body)
            throws IOException, InterruptedException {
        final URI uri = URI.create(props.central().baseUrl() + path);
        final HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1_000, props.central().connectTimeoutMillis())))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (props.central().username() != null && !props.central().username().isBlank()) {
            final String token = props.central().username() + ":"
                    + (props.central().password() == null ? "" : props.central().password());
            req.header("Authorization", "Basic "
                    + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8)));
        }
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void fallbackChunkIndividually(
            final List<CoalescedCell> chunk,
            final Function<OperationJournalEntry, PublishResult> singleFallback,
            final Map<UUID, PublishResult> outcomes) {
        final Set<UUID> seen = new HashSet<>();
        for (final CoalescedCell cell : chunk) {
            for (final OperationJournalEntry e : cell.entries) {
                if (seen.add(e.operationId())) {
                    outcomes.put(e.operationId(), singleFallback.apply(e));
                }
            }
        }
    }

    private static void assignToChunk(
            final List<CoalescedCell> chunk,
            final PublishResult result,
            final Map<UUID, PublishResult> outcomes) {
        for (final CoalescedCell cell : chunk) {
            for (final OperationJournalEntry e : cell.entries) {
                mergeEntryOutcome(e.operationId(), result, outcomes);
            }
        }
    }

    private static void mergeEntryOutcome(
            final UUID opId,
            final PublishResult next,
            final Map<UUID, PublishResult> outcomes) {
        final PublishResult existing = outcomes.get(opId);
        if (existing == null || existing.terminal() == TerminalState.ACCEPTED) {
            outcomes.put(opId, next);
        }
    }

    private static String cellKeyOf(final ObjectNode dv) {
        return textOrEmpty(dv, "dataElement") + "|"
                + textOrEmpty(dv, "period") + "|"
                + textOrEmpty(dv, "orgUnit") + "|"
                + textOrEmpty(dv, "categoryOptionCombo") + "|"
                + textOrEmpty(dv, "attributeOptionCombo");
    }

    private static boolean cellReferencesUid(final ObjectNode dv, final String uid) {
        return uid.equals(textOrEmpty(dv, "dataElement"))
                || uid.equals(textOrEmpty(dv, "orgUnit"))
                || uid.equals(textOrEmpty(dv, "categoryOptionCombo"))
                || uid.equals(textOrEmpty(dv, "attributeOptionCombo"))
                || uid.equals(textOrEmpty(dv, "dataSet"));
    }

    private static String textOrNull(final JsonNode node, final String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText(null);
    }

    private static String textOrEmpty(final JsonNode node, final String field) {
        final String v = textOrNull(node, field);
        return v == null ? "" : v;
    }

    private static String contributorKey(final OperationJournalEntry entry, final ObjectNode dv) {
        final String user = entry.submittedBy() == null ? "anon" : entry.submittedBy().toString();
        final String device = textOrEmpty(dv, "deviceId");
        return device.isEmpty() ? user : user + ":" + device;
    }

    private static final class CoalescedCell {
        ObjectNode latestValue;
        final List<OperationJournalEntry> entries;
        final String contributorKey;

        CoalescedCell(final ObjectNode latestValue,
                      final List<OperationJournalEntry> entries,
                      final String contributorKey) {
            this.latestValue = latestValue;
            this.entries = entries;
            this.contributorKey = contributorKey;
        }
    }
}
