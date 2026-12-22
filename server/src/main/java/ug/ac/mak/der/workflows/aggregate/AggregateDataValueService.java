package ug.ac.mak.der.workflows.aggregate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;

/**
 * Phase 03.5 write service for aggregate data values.
 *
 * <p>Per submission, {@link #submit} validates against the DER metadata
 * mirror then atomically ({@link Transactional}) writes:</p>
 *
 * <ol>
 *   <li>a row in {@code aggregate_data_value} (upsert, bumps version on conflict),</li>
 *   <li>a {@code PENDING} entry in {@code operation_journal} that Phase 04 drains.</li>
 * </ol>
 *
 * <p>Validation errors are returned to the caller row-by-row, not thrown —
 * DHIS2's dataValueSets endpoint accepts partial success; so does DER.</p>
 */
@Service
public class AggregateDataValueService {

    private static final Logger LOG = LoggerFactory.getLogger(AggregateDataValueService.class);

    private final AggregateDataValueRepository values;
    private final OperationJournalRepository journal;
    private final MetadataMirrorRepository metadata;
    private final SecurityAuditRepository audit;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final ApprovalRequirements approvals;
    private final org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.workflow.CaptureWorkflowRepository> workflows;

    public AggregateDataValueService(final AggregateDataValueRepository values,
                                      final OperationJournalRepository journal,
                                      final MetadataMirrorRepository metadata,
                                      final SecurityAuditRepository audit,
                                      final ObjectMapper mapper,
                                      final Clock clock,
                                      final ApprovalRequirements approvals,
                                      final org.springframework.beans.factory.ObjectProvider<
                                          ug.ac.mak.der.workflow.CaptureWorkflowRepository> workflows) {
        this.values = Objects.requireNonNull(values, "values");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.workflows = Objects.requireNonNull(workflows, "workflows");
    }

    /** §2.3.126 — a bucket requires approval if the workflow run that
     *  produced it was captured through a workflow marked
     *  {@code requires_approval=true}. For ad-hoc submits without a
     *  workflow run (DHIS2 Data Entry passthrough, imports, …) fall
     *  back to the global {@link ApprovalRequirements} toggle so
     *  admins can still gate those if they want to. */
    private boolean bucketRequiresApproval(final UUID runId) {
        if (runId == null) {
            return approvals.requiresApproval(
                    OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE);
        }
        final ug.ac.mak.der.workflow.CaptureWorkflowRepository repo
                = workflows.getIfAvailable();
        if (repo == null) {
            return approvals.requiresApproval(
                    OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE);
        }
        return repo.findRun(runId)
                .flatMap(run -> repo.findById(run.workflowId()))
                .map(wf -> wf.requiresApproval())
                .orElse(false);
    }

    @Transactional
    public ImportSummary submit(final List<DataValueInput> inputs, final UUID actingUser,
                                 final String clientIp, final String userAgent) {
        return submit(inputs, actingUser, clientIp, userAgent, null, null);
    }

    /**
     * ADR-0027 D-RHO-4: write-time referral tag. Passing a non-null
     * {@code nextHopOrgUnitUid} stamps every journal entry produced by
     * this call with the referral destination. Blank/null means "not a
     * referral", matching alpha.1 semantics.
     */
    @Transactional
    public ImportSummary submit(final List<DataValueInput> inputs, final UUID actingUser,
                                 final String clientIp, final String userAgent,
                                 final String nextHopOrgUnitUid) {
        return submit(inputs, actingUser, clientIp, userAgent, nextHopOrgUnitUid, null);
    }

    /**
     * §2.3.124 — same as {@link #submit(List, UUID, String, String, String)}
     * but also carries the submitting device UUID (from the client's
     * {@code X-DER-Device-Id} header on {@code POST /api/dataValueSets}).
     * The device UUID + per-row workflow-run id are stamped onto every
     * {@code dataValues[]} row in the outbound DHIS2 envelope so the
     * distributed-workflow lineage survives the hop to central.
     */
    @Transactional
    public ImportSummary submit(final List<DataValueInput> inputs, final UUID actingUser,
                                 final String clientIp, final String userAgent,
                                 final String nextHopOrgUnitUid,
                                 final UUID submittingDeviceId) {
        return submit(inputs, actingUser, clientIp, userAgent, nextHopOrgUnitUid,
                submittingDeviceId, null, null, null);
    }

    @Transactional
    public ImportSummary submit(final List<DataValueInput> inputs, final UUID actingUser,
                                 final String clientIp, final String userAgent,
                                 final String nextHopOrgUnitUid,
                                 final UUID submittingDeviceId,
                                 final UUID clientOperationId,
                                 final Integer baseRevision,
                                 final Long metadataSnapshotId) {
        if (clientOperationId != null) {
            final Optional<OperationJournalEntry> dup =
                    journal.findByClientOperationId(clientOperationId);
            if (dup.isPresent()) {
                LOG.info("idempotent aggregate replay suppressed for clientOpId={}",
                        clientOperationId);
                return new ImportSummary(0, 0, List.of());
            }
        }
        final Instant now = Instant.now(clock);
        int imported = 0;
        int ignored = 0;
        int deleted = 0;
        final List<Conflict> conflicts = new ArrayList<>();

        // §2.3.124 Bulk-per-form coalescing. Group every accepted row by
        // its form key (dataSet, orgUnit, period, attributeOptionCombo)
        // so the journal publisher drains one POST per submission rather
        // than one per cell. Payload shape matches DHIS2's
        // /api/dataValueSets envelope so central actually imports.
        final Map<FormKey, List<AggregateDataValue>> buckets = new LinkedHashMap<>();
        final Map<FormKey, UUID> runKey = new LinkedHashMap<>();

        for (final DataValueInput input : inputs) {
            final Optional<String> rejection = validate(input);
            if (rejection.isPresent()) {
                ignored++;
                final String key = input == null ? "(null row)" : input.compoundKey();
                conflicts.add(new Conflict(key, rejection.get()));
                audit.append(new AuditEvent(
                        "AGGREGATE_WRITE_REJECTED",
                        AuditEvent.Outcome.DENIED,
                        actingUser, null, clientIp, userAgent,
                        Map.of("key", key, "reason", rejection.get())
                ), now);
                continue;
            }

            // Gap-#6 — blank value signals deletion (DHIS2 2.44 parity).
            // Hard-delete the matching row and emit a dedicated journal
            // entry carrying a dataValues row with value="" so the drain
            // worker publishes a DELETE to central. The AggregateDataValue
            // domain invariant rejects blank value, so we build the
            // delete journal envelope directly instead of reusing the
            // bucket flow for imports.
            if (input.value() == null || input.value().isBlank()) {
                final Optional<AggregateDataValue> removed = values.deleteByCompoundKey(
                        input.dataElementUid(), input.orgUnitUid(),
                        input.periodIso(),
                        input.categoryOptionComboUid(),
                        input.attributeOptionComboUid());
                if (removed.isEmpty()) {
                    ignored++;
                    conflicts.add(new Conflict(input.compoundKey(),
                            "NOT_FOUND — delete requested for a non-existent cell"));
                    audit.append(new AuditEvent(
                            "AGGREGATE_DELETE_SKIPPED",
                            AuditEvent.Outcome.DENIED,
                            actingUser, null, clientIp, userAgent,
                            Map.of("key", input.compoundKey(), "reason", "NOT_FOUND")
                    ), now);
                    continue;
                }
                final OperationJournalEntry deleteEntry = buildAggregateDeleteEntry(
                        removed.get(), actingUser, now,
                        nextHopOrgUnitUid, submittingDeviceId);
                journal.insert(deleteEntry);
                if (clientOperationId != null || submittingDeviceId != null
                        || baseRevision != null || metadataSnapshotId != null) {
                    journal.stampProvenance(
                            deleteEntry.operationId(),
                            clientOperationId,
                            submittingDeviceId == null ? null : submittingDeviceId.toString(),
                            baseRevision,
                            metadataSnapshotId,
                            null);
                }
                audit.append(new AuditEvent(
                        "AGGREGATE_DELETE_SUCCESS",
                        AuditEvent.Outcome.SUCCESS,
                        actingUser, null, clientIp, userAgent,
                        Map.of("key", removed.get().compoundKey(),
                                "operationId", deleteEntry.operationId().toString())
                ), now);
                deleted++;
                continue;
            }

            // Proposal §3.3 — No silent LWW across distinct contributors.
            // If an existing local cell already holds a different value from
            // another user, preserve the accepted value and emit a CONFLICT_REVIEW
            // journal entry for operator review instead of silently overwriting.
            final Optional<AggregateDataValue> existing = values.findByCompoundKey(
                    input.dataElementUid(), input.orgUnitUid(), input.periodIso(),
                    input.categoryOptionComboUid(), input.attributeOptionComboUid());
            if (existing.isPresent()
                    && existing.get().submittedBy() != null
                    && !existing.get().submittedBy().equals(new UUID(0L, 0L))
                    && !existing.get().submittedBy().equals(actingUser)
                    && !Objects.equals(existing.get().valueText(), input.value())) {
                final AggregateDataValue prev = existing.get();
                final ObjectNode conflictPayload = mapper.createObjectNode();
                conflictPayload.put("code", "COMPETING_LOCAL_EDIT");
                conflictPayload.put("dataSet", input.dataSetUid());
                conflictPayload.put("dataElement", input.dataElementUid());
                conflictPayload.put("orgUnit", input.orgUnitUid());
                conflictPayload.put("period", input.periodIso());
                conflictPayload.put("categoryOptionCombo", input.categoryOptionComboUid());
                conflictPayload.put("attributeOptionCombo", input.attributeOptionComboUid());
                conflictPayload.put("existingValue", prev.valueText());
                conflictPayload.put("existingSubmittedBy", prev.submittedBy().toString());
                conflictPayload.put("incomingValue", input.value());
                conflictPayload.put("incomingSubmittedBy",
                        actingUser == null ? "" : actingUser.toString());
                journal.insert(new OperationJournalEntry(
                        UUID.randomUUID(),
                        OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                        prev.compoundKey(),
                        conflictPayload,
                        OperationJournalEntry.State.CONFLICT_REVIEW,
                        0,
                        "competing edit by another user — preserved existing value for review",
                        actingUser,
                        now, now, null, input.workflowRunId()));
                conflicts.add(new Conflict(prev.compoundKey(),
                        "CONFLICT_REVIEW: competing edit against value '" + prev.valueText() + "'"));
                ignored++;
                audit.append(new AuditEvent(
                        "AGGREGATE_COMPETING_EDIT_CONFLICT",
                        AuditEvent.Outcome.DENIED,
                        actingUser, null, clientIp, userAgent,
                        Map.of("key", prev.compoundKey(),
                                "existingValue", prev.valueText(),
                                "incomingValue", input.value())
                ), now);
                continue;
            }

            final AggregateDataValue toStore = new AggregateDataValue(
                    UUID.randomUUID(),
                    input.dataElementUid(),
                    input.orgUnitUid(),
                    input.periodIso(),
                    input.categoryOptionComboUid(),
                    input.attributeOptionComboUid(),
                    input.value(),
                    input.comment(),
                    actingUser,
                    now,
                    1,
                    input.dataSetUid(),
                    input.workflowRunId()
            );
            final AggregateDataValue stored = values.upsert(toStore);
            final FormKey fk = FormKey.of(stored);
            buckets.computeIfAbsent(fk, k -> new ArrayList<>()).add(stored);
            if (stored.workflowRunId() != null) {
                runKey.putIfAbsent(fk, stored.workflowRunId());
            }
            audit.append(new AuditEvent(
                    "AGGREGATE_WRITE_SUCCESS",
                    AuditEvent.Outcome.SUCCESS,
                    actingUser, null, clientIp, userAgent,
                    Map.of("key", stored.compoundKey(), "valueVersion", stored.valueVersion())
            ), now);
            imported++;
        }

        // Emit one journal entry per form bucket — DHIS2-shaped
        // dataValueSets envelope that central will actually import.
        boolean stampedClientOp = false;
        for (final Map.Entry<FormKey, List<AggregateDataValue>> bucket : buckets.entrySet()) {
            final UUID runId = runKey.get(bucket.getKey());
            final OperationJournalEntry entry = buildAggregateEnvelopeEntry(
                    bucket.getKey(), bucket.getValue(),
                    actingUser, now,
                    nextHopOrgUnitUid, submittingDeviceId,
                    runId);
            journal.insert(entry);
            if (clientOperationId != null || submittingDeviceId != null
                    || baseRevision != null || metadataSnapshotId != null) {
                journal.stampProvenance(
                        entry.operationId(),
                        !stampedClientOp ? clientOperationId : null,
                        submittingDeviceId == null ? null : submittingDeviceId.toString(),
                        baseRevision,
                        metadataSnapshotId,
                        null);
                stampedClientOp = true;
            }
            // §2.3.126 per-workflow approval gating — the bucket stays
            // in REQUIRES_APPROVAL (DRAFT) until an approver signs off
            // when it was produced by a workflow that opts in. Ad-hoc
            // submits (runId == null) fall back to the global toggle.
            if (bucketRequiresApproval(runId)) {
                journal.markRequiresApproval(entry.operationId());
            }
        }

        LOG.info("aggregate submission: imported={}, deleted={}, ignored={}, buckets={}",
                imported, deleted, ignored, buckets.size());
        return new ImportSummary(imported, ignored, deleted, List.copyOf(conflicts));
    }

    /**
     * §2.3.125 — administrative replay. Reads the current local rows
     * for (dataSet, orgUnit, period, aoc) and emits a brand-new
     * {@code PENDING} journal entry with the full DHIS2 envelope so
     * the drain worker publishes the form again. Used when an admin
     * notices a drain that reported SUCCESS but central importCount
     * was all zeros, or when a central-side rollback silently lost
     * the row set.
     *
     * @return the new journal operation id, or empty when the form
     *     has no local rows to replay.
     */
    @Transactional
    public Optional<UUID> replayForm(final String dataSetUid,
                                       final String orgUnitUid,
                                       final String periodIso,
                                       final String attributeOptionComboUid,
                                       final UUID actingUser,
                                       final String nextHopOrgUnitUid,
                                       final UUID submittingDeviceId) {
        Objects.requireNonNull(dataSetUid, "dataSetUid");
        Objects.requireNonNull(orgUnitUid, "orgUnitUid");
        Objects.requireNonNull(periodIso, "periodIso");
        final String aoc = attributeOptionComboUid == null
                || attributeOptionComboUid.isBlank()
                ? AggregateDataValue.DEFAULT_COC
                : attributeOptionComboUid;
        final List<AggregateDataValue> rows =
                values.findByForm(dataSetUid, orgUnitUid, periodIso, aoc);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        // §2.3.128 replay-overwrite semantics — if there's an existing
        // non-terminal journal op for the same form key, cancel it with
        // CONFLICT_REVIEW ("superseded") before inserting the new one.
        // This gives the admin a clean "re-sync this form" that
        // replaces a stale pending drain rather than racing it.
        final FormKey fk = FormKey.of(rows.get(0));
        final String compoundKey = fk.toCompoundKey();
        final Instant now = Instant.now(clock);
        final OperationJournalEntry entry = buildAggregateEnvelopeEntry(
                fk, rows, actingUser, now,
                nextHopOrgUnitUid, submittingDeviceId,
                rows.get(0).workflowRunId());
        journal.findLatestByEntityRef(
                OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                compoundKey)
            .filter(prev -> prev.state() == OperationJournalEntry.State.PENDING
                        || prev.state() == OperationJournalEntry.State.IN_FLIGHT
                        || prev.state() == OperationJournalEntry.State.RETRYABLE
                        || prev.state() == OperationJournalEntry.State.UNKNOWN_OUTCOME)
            .ifPresent(prev -> journal.quarantine(prev.operationId(),
                    "superseded by replay op " + entry.operationId()));
        journal.insert(entry);
        if (bucketRequiresApproval(rows.get(0).workflowRunId())) {
            journal.markRequiresApproval(entry.operationId());
        }
        audit.append(new AuditEvent(
                "AGGREGATE_REPLAY",
                AuditEvent.Outcome.SUCCESS,
                actingUser, null, null, null,
                Map.of(
                        "formKey", FormKey.of(rows.get(0)).toCompoundKey(),
                        "rowCount", rows.size(),
                        "operationId", entry.operationId().toString()
                )
        ), Instant.now(clock));
        return Optional.of(entry.operationId());
    }

    /** Gap-#6 — build the journal entry carrying a single
     *  deletion row. The envelope mirrors the DHIS2 dataValueSets
     *  POST shape with `value: ""` for the deleted cell; central
     *  interprets this as a DELETE. */
    private OperationJournalEntry buildAggregateDeleteEntry(
            final AggregateDataValue removed,
            final UUID actingUser,
            final Instant at,
            final String nextHopOrgUnitUid,
            final UUID submittingDeviceId) {
        final FormKey fk = FormKey.of(removed);
        final ObjectNode envelope = mapper.createObjectNode();
        envelope.put("dataSet", fk.dataSet);
        envelope.put("orgUnit", fk.orgUnit);
        envelope.put("period", fk.period);
        envelope.put("attributeOptionCombo", fk.attributeOptionCombo);
        envelope.put("importStrategy", "DELETE");
        final ArrayNode arr = envelope.putArray("dataValues");
        final ObjectNode dv = arr.addObject();
        dv.put("dataElement", removed.dataElementUid());
        dv.put("categoryOptionCombo", removed.categoryOptionComboUid());
        /* Empty string is DHIS2's delete marker on dataValueSets rows. */
        dv.put("value", "");
        if (removed.workflowRunId() != null) {
            dv.put("workflowRunId", removed.workflowRunId().toString());
        }
        if (submittingDeviceId != null) {
            dv.put("deviceId", submittingDeviceId.toString());
        }
        return new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                fk.toCompoundKey(),
                envelope,
                OperationJournalEntry.State.PENDING,
                0,
                null,
                actingUser,
                at,
                at,
                nextHopOrgUnitUid == null || nextHopOrgUnitUid.isBlank()
                        ? null : nextHopOrgUnitUid.trim(),
                removed.workflowRunId()
        );
    }

    /** Build the envelope payload + journal entry shared by submit() and replayForm(). */
    private OperationJournalEntry buildAggregateEnvelopeEntry(
            final FormKey fk,
            final List<AggregateDataValue> rows,
            final UUID actingUser,
            final Instant at,
            final String nextHopOrgUnitUid,
            final UUID submittingDeviceId,
            final UUID runId) {
        final ObjectNode envelope = mapper.createObjectNode();
        envelope.put("dataSet", fk.dataSet);
        envelope.put("orgUnit", fk.orgUnit);
        envelope.put("period", fk.period);
        envelope.put("attributeOptionCombo", fk.attributeOptionCombo);
        final ArrayNode arr = envelope.putArray("dataValues");
        for (final AggregateDataValue row : rows) {
            final ObjectNode dv = arr.addObject();
            dv.put("dataElement", row.dataElementUid());
            dv.put("categoryOptionCombo", row.categoryOptionComboUid());
            dv.put("value", row.valueText());
            if (row.comment() != null && !row.comment().isBlank()) {
                dv.put("comment", row.comment());
            }
            if (row.workflowRunId() != null) {
                dv.put("workflowRunId", row.workflowRunId().toString());
            }
            if (submittingDeviceId != null) {
                dv.put("deviceId", submittingDeviceId.toString());
            }
        }
        return new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE,
                fk.toCompoundKey(),
                envelope,
                OperationJournalEntry.State.PENDING,
                0,
                null,
                actingUser,
                at,
                at,
                nextHopOrgUnitUid == null || nextHopOrgUnitUid.isBlank()
                        ? null : nextHopOrgUnitUid.trim(),
                runId
        );
    }

    /** Form key for journal coalescing — DHIS2 dataValueSets groups on
     *  (dataSet, orgUnit, period, attributeOptionCombo). All four
     *  fields are non-null non-blank: {@link AggregateDataValue}'s
     *  constructor rejects blank dataSet/orgUnit/period and defaults
     *  a blank AOC to {@code DEFAULT_COC}. */
    private record FormKey(String dataSet, String orgUnit, String period,
                             String attributeOptionCombo) {
        static FormKey of(final AggregateDataValue row) {
            return new FormKey(row.dataSetUid(), row.orgUnitUid(),
                    row.periodIso(), row.attributeOptionComboUid());
        }
        String toCompoundKey() {
            return dataSet + ":" + orgUnit + ":" + period + ":" + attributeOptionCombo;
        }
    }

    private Optional<String> validate(final DataValueInput input) {
        if (input == null) {
            return Optional.of("row is null");
        }
        if (input.dataElementUid() == null || input.dataElementUid().isBlank()) {
            return Optional.of("dataElement is required");
        }
        if (input.orgUnitUid() == null || input.orgUnitUid().isBlank()) {
            return Optional.of("orgUnit is required");
        }
        if (input.periodIso() == null || input.periodIso().isBlank()) {
            return Optional.of("period is required");
        }
        // Gap-#6 — a blank value is NOT an error. DHIS2 2.44 semantics
        // treat a dataValueSets row with an empty value as a delete
        // request for the matching (dataElement, period, orgUnit, COC,
        // AOC) tuple. The deletion branch in submit() handles it.
        if (input.dataSetUid() == null || input.dataSetUid().isBlank()) {
            // §2.3.84 — DER policy: every aggregate value must declare
            // its originating dataSet so facility analytics can roll
            // up by dataset without re-deriving mirror metadata.
            return Optional.of("dataSet is required");
        }
        final Optional<MirroredDataElement> de = metadata.findDataElement(input.dataElementUid());
        if (de.isEmpty()) {
            return Optional.of("dataElement '" + input.dataElementUid()
                    + "' is not in the local mirror; run metadata sync");
        }
        final Optional<MirroredOrganisationUnit> ou = metadata.findOrganisationUnit(input.orgUnitUid());
        if (ou.isEmpty()) {
            return Optional.of("orgUnit '" + input.orgUnitUid()
                    + "' is not in the local mirror; run metadata sync");
        }
        // Value-type coercion is skipped for delete rows (blank value).
        if (input.value() != null && !input.value().isBlank()) {
            final String err = typeCheck(de.get().valueType(), input.value());
            if (err != null) {
                return Optional.of(err);
            }
        }
        return Optional.empty();
    }

    /** Minimal DHIS2 value-type coercion. Returns null when OK. */
    static String typeCheck(final String valueType, final String value) {
        if (valueType == null) {
            return null;
        }
        switch (valueType) {
            case "NUMBER":
            case "UNIT_INTERVAL":
            case "PERCENTAGE":
                try {
                    Double.parseDouble(value);
                    return null;
                } catch (NumberFormatException ex) {
                    return "value '" + value + "' is not numeric";
                }
            case "INTEGER":
            case "INTEGER_POSITIVE":
            case "INTEGER_ZERO_OR_POSITIVE":
            case "INTEGER_NEGATIVE":
                try {
                    final long n = Long.parseLong(value);
                    if ("INTEGER_POSITIVE".equals(valueType) && n <= 0) {
                        return "value must be a positive integer";
                    }
                    if ("INTEGER_ZERO_OR_POSITIVE".equals(valueType) && n < 0) {
                        return "value must be zero or positive";
                    }
                    if ("INTEGER_NEGATIVE".equals(valueType) && n >= 0) {
                        return "value must be a negative integer";
                    }
                    return null;
                } catch (NumberFormatException ex) {
                    return "value '" + value + "' is not an integer";
                }
            case "BOOLEAN":
                if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)
                        || "0".equals(value) || "1".equals(value)) {
                    return null;
                }
                return "value '" + value + "' is not a boolean";
            default:
                return null; // Phase 03.5 passes through unknown types
        }
    }

    /** Input shape — fields map directly to DHIS2 dataValueSets elements. */
    public record DataValueInput(
            String dataElementUid,
            String orgUnitUid,
            String periodIso,
            String categoryOptionComboUid,
            String attributeOptionComboUid,
            String value,
            String comment,
            /** §2.3.84 — dataSet UID from the dataValueSets envelope.
             *  Required: callers that don't name a dataset get a
             *  structured 400 at {@link #validate}. The DHIS2
             *  dataValueSets envelope always carries dataSet when
             *  posted by Capture apps; ad-hoc writes must name one. */
            String dataSetUid,
            /** §2.3.85 — Capture workflow run that produced this
             *  input, if any. Nullable: ad-hoc writes (direct
             *  dataValueSets POST without a run context) pass null.
             *  Set via {@link #submitForRun} to tag the lineage. */
            UUID workflowRunId
    ) {
        /** Convenience ctor — nulls {@link #workflowRunId}, used by
         *  the DHIS2-emulator write path which carries no workflow
         *  context today. */
        public DataValueInput(final String dataElementUid, final String orgUnitUid,
                               final String periodIso,
                               final String categoryOptionComboUid,
                               final String attributeOptionComboUid,
                               final String value, final String comment,
                               final String dataSetUid) {
            this(dataElementUid, orgUnitUid, periodIso,
                 categoryOptionComboUid, attributeOptionComboUid,
                 value, comment, dataSetUid, null);
        }
        public String compoundKey() {
            return dataElementUid + '|' + orgUnitUid + '|' + periodIso
                    + '|' + (categoryOptionComboUid == null ? AggregateDataValue.DEFAULT_COC : categoryOptionComboUid)
                    + '|' + (attributeOptionComboUid == null ? AggregateDataValue.DEFAULT_COC : attributeOptionComboUid);
        }
    }

    public record ImportSummary(int imported, int ignored, int deleted,
                                 List<Conflict> conflicts) {
        /** Back-compat ctor — pre-gap-#6 callers that don't track
         *  deletions. Sets deleted = 0. */
        public ImportSummary(final int imported, final int ignored,
                              final List<Conflict> conflicts) {
            this(imported, ignored, 0, conflicts);
        }
    }

    public record Conflict(String key, String reason) { }
}
