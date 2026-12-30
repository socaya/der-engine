package ug.ac.mak.der.workflow;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Policy-driven implicit workflow advancer.
 *
 * <p>Intercepts committed standard DHIS2 writes ({@code /api/tracker},
 * {@code /api/events}, {@code /api/tracker/events}, {@code /api/tracker/enrollments},
 * {@code /api/dataValueSets}) without requiring any custom headers or modifications
 * to DHIS2 apps. Matches the write against enabled {@link CaptureWorkflow}
 * policies by natural DHIS2 business key ({@code enrollmentUid} or
 * {@code dataSet:orgUnit:period}), records the step contribution, advances run
 * readiness, emits handover entries into {@code der.workflow_handover}, and pushes
 * live SSE notifications to downstream service points.</p>
 */
@Service
public class ImplicitWorkflowAdvancer {

    private static final Logger LOG = LoggerFactory.getLogger(ImplicitWorkflowAdvancer.class);

    private final CaptureWorkflowService workflows;
    private final CaptureWorkflowContributionRepository contributions;
    private final WorkflowPolicyRepository policyRepo;
    private final WorkflowQueueStream queueStream;
    private final WorkflowInboxStream inboxStream;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public ImplicitWorkflowAdvancer(
            final CaptureWorkflowService workflows,
            final CaptureWorkflowContributionRepository contributions,
            final WorkflowPolicyRepository policyRepo,
            final WorkflowQueueStream queueStream,
            final WorkflowInboxStream inboxStream,
            final JdbcTemplate jdbc,
            final Clock clock) {
        this.workflows = Objects.requireNonNull(workflows, "workflows");
        this.contributions = Objects.requireNonNull(contributions, "contributions");
        this.policyRepo = Objects.requireNonNull(policyRepo, "policyRepo");
        this.queueStream = queueStream;
        this.inboxStream = inboxStream;
        this.jdbc = jdbc;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /** Result of attempting implicit workflow advancement on a committed DHIS2 payload. */
    public record AdvanceOutcome(
            UUID workflowId,
            UUID runId,
            int stepsRecorded,
            int handoversCreated,
            boolean runCompleted) {

        public static final AdvanceOutcome NONE = new AdvanceOutcome(null, null, 0, 0, false);
    }

    /**
     * Inspects a committed DHIS2 write payload and advances any matching enabled
     * {@link CaptureWorkflow}. Best-effort — never breaks the underlying capture.
     */
    public AdvanceOutcome onCommittedWrite(final String path,
                                           final JsonNode root,
                                           final UUID actorUserId,
                                           final UUID actorDeviceId) {
        if (root == null || root.isMissingNode() || path == null) {
            return AdvanceOutcome.NONE;
        }
        try {
            if ("/api/dataValueSets".equals(path)) {
                return handleAggregateWrite(root, actorUserId, actorDeviceId);
            }
            return handleTrackerOrEventWrite(root, actorUserId, actorDeviceId);
        } catch (final RuntimeException ex) {
            LOG.warn("Implicit workflow advance skipped on {}: {}", path, ex.getMessage());
            return AdvanceOutcome.NONE;
        }
    }

    private AdvanceOutcome handleAggregateWrite(final JsonNode root,
                                                final UUID actorUserId,
                                                final UUID actorDeviceId) {
        final String dataSet = textOrNull(root, "dataSet");
        if (dataSet == null) {
            return AdvanceOutcome.NONE;
        }
        final Optional<CaptureWorkflow> wfOpt = workflows.resolveForDataSet(dataSet);
        if (wfOpt.isEmpty() || !wfOpt.get().enabled()) {
            return AdvanceOutcome.NONE;
        }
        final CaptureWorkflow wf = wfOpt.get();
        final String orgUnit = firstNonBlank(textOrNull(root, "orgUnit"),
                firstArrayField(root, "dataValues", "orgUnit"));
        final String period = firstNonBlank(textOrNull(root, "period"),
                firstArrayField(root, "dataValues", "period"));
        final String businessKey = dataSet
                + ":" + (orgUnit == null ? "ou" : orgUnit)
                + ":" + (period == null ? "pe" : period);

        final Set<String> writtenDes = new LinkedHashSet<>();
        final JsonNode dvs = root.get("dataValues");
        if (dvs != null && dvs.isArray()) {
            for (final JsonNode dv : dvs) {
                final String de = textOrNull(dv, "dataElement");
                if (de != null) {
                    writtenDes.add(de);
                }
            }
        }
        final List<CaptureWorkflowStep> matchedSteps = matchAggregateSteps(wf, writtenDes, actorDeviceId);
        if (matchedSteps.isEmpty()) {
            return AdvanceOutcome.NONE;
        }

        final String subjectLabel = resolveDataSetLabel(dataSet)
                + (period != null ? " · " + period : "");
        return advanceMatchedSteps(wf, businessKey, subjectLabel,
                null, null, dataSet, orgUnit, period,
                matchedSteps, root.toString(), actorUserId, actorDeviceId);
    }

    private AdvanceOutcome handleTrackerOrEventWrite(final JsonNode root,
                                                     final UUID actorUserId,
                                                     final UUID actorDeviceId) {
        final List<ExtractedEvent> extracted = extractEventsAndEnrollments(root);
        if (extracted.isEmpty()) {
            return AdvanceOutcome.NONE;
        }
        AdvanceOutcome last = AdvanceOutcome.NONE;
        for (final ExtractedEvent ev : extracted) {
            Optional<CaptureWorkflow> wfOpt = Optional.empty();
            if (ev.stageUid() != null) {
                wfOpt = workflows.resolveForProgramStage(ev.stageUid());
            }
            if (wfOpt.isEmpty() && ev.programUid() != null) {
                wfOpt = workflows.resolveForProgram(ev.programUid());
            }
            if (wfOpt.isEmpty() || !wfOpt.get().enabled()) {
                continue;
            }
            final CaptureWorkflow wf = wfOpt.get();
            final List<CaptureWorkflowStep> matchedSteps = matchTrackerSteps(wf, ev.stageUid(), ev.enrollmentOnly());
            if (matchedSteps.isEmpty()) {
                continue;
            }
            final String businessKey = firstNonBlank(
                    ev.enrollmentUid(),
                    ev.teiUid() != null && ev.programUid() != null
                            ? ev.teiUid() + ":" + ev.programUid() : null,
                    ev.eventUid());
            if (businessKey == null) {
                continue;
            }
            final String subjectLabel = resolveTrackerSubjectLabel(ev.teiUid(), ev.enrollmentUid(), ev.programUid());
            last = advanceMatchedSteps(wf, businessKey, subjectLabel,
                    ev.teiUid(), ev.enrollmentUid(), null, ev.orgUnitUid(), null,
                    matchedSteps, ev.rawJson(), actorUserId, actorDeviceId);
        }
        return last;
    }

    private AdvanceOutcome advanceMatchedSteps(final CaptureWorkflow wf,
                                               final String businessKey,
                                               final String subjectLabel,
                                               final String teiUid,
                                               final String enrollmentUid,
                                               final String dataSetUid,
                                               final String orgUnitUid,
                                               final String periodIso,
                                               final List<CaptureWorkflowStep> matchedSteps,
                                               final String payloadJson,
                                               final UUID actorUserId,
                                               final UUID actorDeviceId) {
        final CaptureWorkflowRun run = workflows.startRun(wf.workflowId(), businessKey, actorUserId);
        final Instant now = Instant.now(clock);
        final Set<UUID> completedStepIds = new LinkedHashSet<>();
        for (final CaptureWorkflowContribution c : contributions.findByRun(run.runId())) {
            completedStepIds.add(c.stepId());
        }
        for (final CaptureWorkflowStep step : matchedSteps) {
            contributions.upsert(new CaptureWorkflowContribution(
                    UUID.randomUUID(), run.runId(), step.stepId(),
                    payloadJson, actorUserId, actorDeviceId, now));
            completedStepIds.add(step.stepId());
            policyRepo.markStepCompleted(run.runId(), step.stepId());
        }

        final WorkflowPolicyRepository.WorkflowPolicy policy =
                policyRepo.findPolicy(wf.workflowId(), wf.requiresApproval());

        final String dataDomain = resolveDataDomain(wf, enrollmentUid, teiUid, dataSetUid);
        // Compute newly READY downstream steps and emit handovers
        int handoversCreated = 0;
        for (final CaptureWorkflowStep candidate : wf.steps()) {
            if (completedStepIds.contains(candidate.stepId())) {
                continue;
            }
            if (candidate.stepKind() == CaptureWorkflowStep.StepKind.APPROVE) {
                continue;
            }
            if (arePredecessorsCompleted(wf, candidate.stepId(), completedStepIds)) {
                final String targetApp = resolveTargetAppKey(wf, policy);
                final String deepLink = buildDeepLink(
                        targetApp, wf, candidate, teiUid, enrollmentUid,
                        dataSetUid, orgUnitUid, periodIso);
                policyRepo.upsertHandover(new WorkflowPolicyRepository.HandoverEntry(
                        UUID.randomUUID(),
                        wf.workflowId(),
                        run.runId(),
                        candidate.stepId(),
                        candidate.ordinal(),
                        candidate.displayName(),
                        wf.displayName(),
                        businessKey,
                        subjectLabel,
                        dataDomain,
                        targetApp,
                        deepLink,
                        actorUserId,
                        actorDeviceId,
                        candidate.ownerDeviceId() != null ? candidate.ownerDeviceId() : wf.defaultDeviceId(),
                        candidate.ownerRole().name(),
                        "LAN",
                        "PENDING",
                        null,
                        now,
                        now));
                handoversCreated++;
            }
        }

        final boolean allDone = wf.steps().stream()
                .filter(s -> s.stepKind() != CaptureWorkflowStep.StepKind.APPROVE)
                .allMatch(s -> completedStepIds.contains(s.stepId()));
        boolean runCompleted = false;
        if (allDone) {
            if (policy.syncPolicy() == WorkflowPolicyRepository.SyncPolicy.ON_APPROVAL
                    || wf.requiresApproval()) {
                markRunState(run.runId(), CaptureWorkflowRun.State.AWAITING.name());
            } else {
                workflows.advanceRunState(run.runId());
                policyRepo.releaseHeldJournalEntries(run.runId());
                runCompleted = true;
            }
        } else {
            workflows.advanceRunState(run.runId());
        }

        if (handoversCreated > 0 || allDone) {
            notifyStreams(allDone ? "workflow.run.completed" : "workflow.handover.ready");
        }
        return new AdvanceOutcome(wf.workflowId(), run.runId(),
                matchedSteps.size(), handoversCreated, runCompleted);
    }

    private void markRunState(final UUID runId, final String state) {
        if (jdbc == null) {
            return;
        }
        try {
            jdbc.update("UPDATE der.capture_workflow_run SET state = ?, updated_at = now() "
                    + "WHERE run_id = ?", state, runId);
        } catch (final RuntimeException ignored) { }
    }

    private void notifyStreams(final String cause) {
        if (queueStream != null) {
            try {
                queueStream.notifyChange(cause);
            } catch (final RuntimeException ignored) { }
        }
        if (inboxStream != null) {
            try {
                inboxStream.notifyUpdate(cause);
            } catch (final RuntimeException ignored) { }
        }
    }

    private static boolean arePredecessorsCompleted(final CaptureWorkflow wf,
                                                    final UUID stepId,
                                                    final Set<UUID> completed) {
        for (final CaptureWorkflowDependency dep : wf.dependencies()) {
            if (dep.stepId().equals(stepId)
                    && dep.kind() == CaptureWorkflowDependency.Kind.COMPLETES_BEFORE
                    && !completed.contains(dep.dependsOnStepId())) {
                return false;
            }
        }
        return true;
    }

    static List<CaptureWorkflowStep> matchTrackerSteps(final CaptureWorkflow wf,
                                                       final String stageUid,
                                                       final boolean enrollmentOnly) {
        final List<CaptureWorkflowStep> matched = new ArrayList<>();
        for (final CaptureWorkflowStep step : wf.steps()) {
            if (step.stepKind() == CaptureWorkflowStep.StepKind.APPROVE) {
                continue;
            }
            if (enrollmentOnly) {
                if (step.sectionKind() == CaptureWorkflowStep.SectionKind.ENROLLMENT_FORM
                        || step.sectionKind() == CaptureWorkflowStep.SectionKind.PROGRAM_SECTION
                        || step.sectionKind() == CaptureWorkflowStep.SectionKind.TEI_TYPE_ATTRIBUTES) {
                    matched.add(step);
                }
            } else if (stageUid != null && !stageUid.isBlank()) {
                if (stageUid.equals(step.sectionRef())
                        || step.sectionKind() == CaptureWorkflowStep.SectionKind.EVENT_INSTANCE
                        || step.sectionKind() == CaptureWorkflowStep.SectionKind.AD_HOC) {
                    matched.add(step);
                }
            }
        }
        if (matched.isEmpty() && !wf.steps().isEmpty() && !enrollmentOnly) {
            // Fall back to first capture step if workflow has no explicit stage refs
            wf.steps().stream()
                    .filter(s -> s.stepKind() == CaptureWorkflowStep.StepKind.CAPTURE)
                    .findFirst()
                    .ifPresent(matched::add);
        }
        return matched;
    }

    private List<CaptureWorkflowStep> matchAggregateSteps(final CaptureWorkflow wf,
                                                          final Set<String> writtenDes,
                                                          final UUID actorDeviceId) {
        final List<CaptureWorkflowStep> matched = new ArrayList<>();
        for (final CaptureWorkflowStep step : wf.steps()) {
            if (step.stepKind() == CaptureWorkflowStep.StepKind.APPROVE) {
                continue;
            }
            if (step.sectionKind() == CaptureWorkflowStep.SectionKind.DATASET_ELEMENT
                    && step.sectionRef() != null && writtenDes.contains(step.sectionRef())) {
                matched.add(step);
                continue;
            }
            final boolean fieldMatch = !step.fields().isEmpty()
                    && step.fields().stream().anyMatch(f -> writtenDes.contains(f.fieldRef()));
            if (fieldMatch) {
                matched.add(step);
                continue;
            }
            if (actorDeviceId != null && actorDeviceId.equals(step.ownerDeviceId())) {
                matched.add(step);
            }
        }
        if (matched.isEmpty() && !wf.steps().isEmpty()) {
            wf.steps().stream()
                    .filter(s -> s.stepKind() == CaptureWorkflowStep.StepKind.CAPTURE)
                    .findFirst()
                    .ifPresent(matched::add);
        }
        return matched;
    }

    private String resolveDataDomain(final CaptureWorkflow wf,
                                     final String enrollmentUid,
                                     final String teiUid,
                                     final String dataSetUid) {
        if (dataSetUid != null
                || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET
                || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET_SECTION
                || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_ELEMENT) {
            return "AGGREGATE";
        }
        if ((enrollmentUid != null && !enrollmentUid.isBlank())
                || (teiUid != null && !teiUid.isBlank())) {
            return "TRACKER";
        }
        if (jdbc != null && wf.boundMetadataId() != null) {
            try {
                final String pt = jdbc.queryForObject(
                        "SELECT program_type FROM der.metadata_program WHERE dhis2_uid = ?",
                        String.class, wf.boundMetadataId());
                if ("WITHOUT_REGISTRATION".equalsIgnoreCase(pt)) {
                    return "EVENT";
                }
            } catch (final RuntimeException ignored) { }
        }
        return "TRACKER";
    }

    static String resolveTargetAppKey(final CaptureWorkflow wf,
                                      final WorkflowPolicyRepository.WorkflowPolicy policy) {
        if (policy != null && policy.targetAppKey() != null && !policy.targetAppKey().isBlank()) {
            return policy.targetAppKey().trim();
        }
        return switch (wf.boundMetadataKind()) {
            case DATA_SET, DATA_SET_SECTION, DATA_ELEMENT -> "data-entry";
            default -> "capture";
        };
    }

    static String buildDeepLink(final String targetAppKey,
                                final CaptureWorkflow wf,
                                final CaptureWorkflowStep step,
                                final String teiUid,
                                final String enrollmentUid,
                                final String dataSetUid,
                                final String orgUnitUid,
                                final String periodIso) {
        if (wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET
                || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_SET_SECTION
                || wf.boundMetadataKind() == CaptureWorkflow.BindingKind.DATA_ELEMENT) {
            final String ds = dataSetUid != null ? dataSetUid : wf.boundMetadataId();
            final StringBuilder url = new StringBuilder("/aggregate/datasets?dataSet=").append(ds);
            if (orgUnitUid != null) {
                url.append("&ou=").append(orgUnitUid);
            }
            if (periodIso != null) {
                url.append("&pe=").append(periodIso);
            }
            return url.toString();
        }
        if ("capture".equals(targetAppKey)) {
            final StringBuilder url = new StringBuilder("/apps/capture?host=dhis2");
            if (enrollmentUid != null) {
                url.append("&enrollmentId=").append(enrollmentUid);
            }
            if (teiUid != null) {
                url.append("&teiId=").append(teiUid);
            }
            if (step.sectionRef() != null && !step.sectionRef().isBlank()) {
                url.append("&stageId=").append(step.sectionRef());
            }
            return url.toString();
        }
        return "/apps/" + targetAppKey;
    }

    private String resolveDataSetLabel(final String dataSetUid) {
        if (jdbc == null || dataSetUid == null) {
            return dataSetUid == null ? "Aggregate report" : dataSetUid;
        }
        try {
            final String name = jdbc.queryForObject(
                    "SELECT display_name FROM der.metadata_data_set WHERE dhis2_uid = ?",
                    String.class, dataSetUid);
            return name != null && !name.isBlank() ? name : dataSetUid;
        } catch (final RuntimeException ex) {
            return dataSetUid;
        }
    }

    private String resolveTrackerSubjectLabel(final String teiUid,
                                              final String enrollmentUid,
                                              final String programUid) {
        if (jdbc != null && programUid != null) {
            try {
                final String prog = jdbc.queryForObject(
                        "SELECT display_name FROM der.metadata_program WHERE dhis2_uid = ?",
                        String.class, programUid);
                final String ref = firstNonBlank(teiUid, enrollmentUid);
                if (prog != null && !prog.isBlank()) {
                    return ref != null ? prog + " · " + ref : prog;
                }
            } catch (final RuntimeException ignored) { }
        }
        return firstNonBlank(teiUid, enrollmentUid, programUid, "Patient record");
    }

    private record ExtractedEvent(
            String programUid,
            String stageUid,
            String eventUid,
            String enrollmentUid,
            String teiUid,
            String orgUnitUid,
            boolean enrollmentOnly,
            String rawJson) { }

    static List<ExtractedEvent> extractEventsAndEnrollments(final JsonNode root) {
        final List<ExtractedEvent> out = new ArrayList<>();
        // 1. Nested DHIS2 /api/tracker trackedEntities[] -> enrollments[] -> events[]
        final JsonNode teis = root.get("trackedEntities");
        if (teis != null && teis.isArray()) {
            for (final JsonNode tei : teis) {
                final String teiUid = firstNonBlank(textOrNull(tei, "trackedEntity"),
                        textOrNull(tei, "trackedEntityInstance"));
                final String teiOu = textOrNull(tei, "orgUnit");
                final JsonNode enrolls = tei.get("enrollments");
                if (enrolls != null && enrolls.isArray()) {
                    for (final JsonNode en : enrolls) {
                        collectEnrollment(out, en, teiUid, teiOu);
                    }
                }
            }
        }
        // 2. Top-level enrollments[]
        final JsonNode enrolls = root.get("enrollments");
        if (enrolls != null && enrolls.isArray()) {
            for (final JsonNode en : enrolls) {
                collectEnrollment(out, en, null, null);
            }
        }
        // 3. Top-level events[]
        final JsonNode events = root.get("events");
        if (events != null && events.isArray()) {
            for (final JsonNode ev : events) {
                collectEvent(out, ev, null, null, null, null);
            }
        }
        // 4. Flat single event or single enrollment body
        if (out.isEmpty()) {
            final String prog = textOrNull(root, "program");
            final String stage = textOrNull(root, "programStage");
            if (stage != null || textOrNull(root, "event") != null) {
                collectEvent(out, root, prog, null, null, null);
            } else if (prog != null || textOrNull(root, "enrollment") != null) {
                collectEnrollment(out, root, null, null);
            }
        }
        return out;
    }

    private static void collectEnrollment(final List<ExtractedEvent> out,
                                          final JsonNode en,
                                          final String fallbackTei,
                                          final String fallbackOu) {
        final String enUid = textOrNull(en, "enrollment");
        final String progUid = textOrNull(en, "program");
        final String teiUid = firstNonBlank(textOrNull(en, "trackedEntity"),
                textOrNull(en, "trackedEntityInstance"), fallbackTei);
        final String ou = firstNonBlank(textOrNull(en, "orgUnit"), fallbackOu);
        final JsonNode evs = en.get("events");
        if (evs != null && evs.isArray() && !evs.isEmpty()) {
            for (final JsonNode ev : evs) {
                collectEvent(out, ev, progUid, enUid, teiUid, ou);
            }
        } else if (progUid != null) {
            out.add(new ExtractedEvent(progUid, null, null, enUid, teiUid, ou, true, en.toString()));
        }
    }

    private static void collectEvent(final List<ExtractedEvent> out,
                                     final JsonNode ev,
                                     final String fallbackProg,
                                     final String fallbackEn,
                                     final String fallbackTei,
                                     final String fallbackOu) {
        final String prog = firstNonBlank(textOrNull(ev, "program"), fallbackProg);
        final String stage = textOrNull(ev, "programStage");
        final String evUid = textOrNull(ev, "event");
        final String enUid = firstNonBlank(textOrNull(ev, "enrollment"), fallbackEn);
        final String teiUid = firstNonBlank(textOrNull(ev, "trackedEntity"),
                textOrNull(ev, "trackedEntityInstance"), fallbackTei);
        final String ou = firstNonBlank(textOrNull(ev, "orgUnit"), fallbackOu);
        if (prog != null || stage != null) {
            out.add(new ExtractedEvent(prog, stage, evUid, enUid, teiUid, ou, false, ev.toString()));
        }
    }

    private static String textOrNull(final JsonNode n, final String field) {
        if (n == null) {
            return null;
        }
        final JsonNode v = n.get(field);
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText().trim() : null;
    }

    private static String firstArrayField(final JsonNode root, final String arrField, final String itemField) {
        final JsonNode arr = root.get(arrField);
        if (arr != null && arr.isArray()) {
            for (final JsonNode item : arr) {
                final String v = textOrNull(item, itemField);
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }

    private static String firstNonBlank(final String... vals) {
        for (final String v : vals) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
