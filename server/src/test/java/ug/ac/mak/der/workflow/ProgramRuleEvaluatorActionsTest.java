package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import ug.ac.mak.der.metadata.ExtendedMirrorRepository;
import ug.ac.mak.der.metadata.MirroredProgramRule;
import ug.ac.mak.der.metadata.MirroredProgramRuleAction;

/**
 * Phase 10.2 coverage for the two ADR-0007 action handlers upgraded
 * in this slice: CREATEEVENT + HIDESECTION. The full {@code evaluate}
 * pipeline requires a mirror + pinning + jdbc + workflow fixtures;
 * these tests exercise the two helpers directly through reflection
 * so the semantic change is isolated from unrelated moving parts.
 */
class ProgramRuleEvaluatorActionsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private ProgramRuleEvaluator build() {
        return new ProgramRuleEvaluator(mock(ExtendedMirrorRepository.class),
                mapper, mock(JdbcTemplate.class), mock(WorkflowPinningService.class),
                mock(ug.ac.mak.der.security.SecurityAuditRepository.class));
    }

    private MirroredProgramRule rule() {
        return new MirroredProgramRule("ruleUid", "progUid",
                "Example rule", 0, "true",
                java.util.List.of(),
                mapper.createObjectNode());
    }

    private MirroredProgramRuleAction action(final String type, final JsonNode payload) {
        return new MirroredProgramRuleAction("actUid", "ruleUid", type,
                null, null, null, "action content", payload);
    }

    private ProgressiveValidator.Issue invokeHideSection(final ProgramRuleEvaluator ev,
                                                          final MirroredProgramRule r,
                                                          final MirroredProgramRuleAction a) throws Exception {
        final Method m = ProgramRuleEvaluator.class.getDeclaredMethod(
                "hideSectionIssue", UUID.class, MirroredProgramRule.class,
                MirroredProgramRuleAction.class);
        m.setAccessible(true);
        return (ProgressiveValidator.Issue) m.invoke(ev, UUID.randomUUID(), r, a);
    }

    private ProgressiveValidator.Issue invokeCreateEvent(final ProgramRuleEvaluator ev,
                                                          final MirroredProgramRule r,
                                                          final MirroredProgramRuleAction a) throws Exception {
        /* Gap-#7 — the signature gained a merged-values map so the
         * auto-create path can read enrollment/program/orgUnit from
         * the run context. Pass an empty map here; without context
         * the method falls back to the pre-gap INFO cue path, which
         * is exactly what these tests want to exercise. */
        final Method m = ProgramRuleEvaluator.class.getDeclaredMethod(
                "createEventIssue", UUID.class, MirroredProgramRule.class,
                MirroredProgramRuleAction.class, java.util.Map.class);
        m.setAccessible(true);
        return (ProgressiveValidator.Issue) m.invoke(ev, UUID.randomUUID(), r, a,
                java.util.Map.<String, String>of());
    }

    @Test
    void hideSectionReadsBareStringPayloadRef() throws Exception {
        final JsonNode payload = mapper.readTree(
                "{\"programStageSection\":\"SECbare12345\"}");
        final var issue = invokeHideSection(build(), rule(), action("HIDESECTION", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_HIDESECTION");
        assertThat(issue.fieldRef()).isEqualTo("SECbare12345");
    }

    @Test
    void hideSectionReadsNestedObjectPayloadRef() throws Exception {
        final JsonNode payload = mapper.readTree(
                "{\"programStageSection\":{\"id\":\"SECnest12345\"}}");
        final var issue = invokeHideSection(build(), rule(), action("HIDESECTION", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.fieldRef()).isEqualTo("SECnest12345");
    }

    @Test
    void hideSectionWithoutRefFallsBackToSingleFieldSemantics() throws Exception {
        /* Defensive fallback — if central ships a HIDESECTION rule
         * without a programStageSection reference, we route it
         * through the HIDEFIELD helper so the operator still gets
         * SOMETHING instead of a silent drop. */
        final JsonNode payload = mapper.createObjectNode();
        final MirroredProgramRuleAction a = new MirroredProgramRuleAction(
                "actUid", "ruleUid", "HIDESECTION",
                "DEfallback12", null, null, "action content", payload);
        final var issue = invokeHideSection(build(), rule(), a);
        /* The fallback hideIssue returns a PROGRAM_RULE_HIDESECTION
         * typed issue keyed on the DE/TEA. */
        assertThat(issue).isNotNull();
        assertThat(issue.fieldRef()).isEqualTo("DEfallback12");
    }

    @Test
    void createEventReadsBareStringPayloadRef() throws Exception {
        final JsonNode payload = mapper.readTree(
                "{\"programStage\":\"STGbare12345\"}");
        final var issue = invokeCreateEvent(build(), rule(), action("CREATEEVENT", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_CREATEEVENT");
        assertThat(issue.fieldRef()).isEqualTo("STGbare12345");
        assertThat(issue.message()).contains("STGbare12345");
    }

    @Test
    void createEventReadsNestedObjectPayloadRef() throws Exception {
        final JsonNode payload = mapper.readTree(
                "{\"programStage\":{\"id\":\"STGnest12345\"}}");
        final var issue = invokeCreateEvent(build(), rule(), action("CREATEEVENT", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.fieldRef()).isEqualTo("STGnest12345");
    }

    private ProgressiveValidator.Issue invokeDisplay(final ProgramRuleEvaluator ev,
                                                       final MirroredProgramRule r,
                                                       final MirroredProgramRuleAction a) throws Exception {
        final Method m = ProgramRuleEvaluator.class.getDeclaredMethod(
                "displayIssue", UUID.class, MirroredProgramRule.class,
                MirroredProgramRuleAction.class);
        m.setAccessible(true);
        return (ProgressiveValidator.Issue) m.invoke(ev, UUID.randomUUID(), r, a);
    }

    @Test
    void displayTextEmitsInfoIssueWithContent() throws Exception {
        final JsonNode payload = mapper.createObjectNode();
        final var a = new MirroredProgramRuleAction("actUid", "ruleUid",
                "DISPLAYTEXT", null, null, null,
                "Report cases weekly even if zero", payload);
        final var issue = invokeDisplay(build(), rule(), a);
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_DISPLAYTEXT");
        assertThat(issue.severity()).isEqualTo(ProgressiveValidator.Severity.INFO);
        assertThat(issue.message()).contains("Report cases weekly");
    }

    @Test
    void displayKeyValuePairEmitsInfoIssue() throws Exception {
        final JsonNode payload = mapper.createObjectNode();
        final var a = new MirroredProgramRuleAction("actUid", "ruleUid",
                "DISPLAYKEYVALUEPAIR", "DE_target_12", null, null,
                "Last immunisation date", payload);
        final var issue = invokeDisplay(build(), rule(), a);
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_DISPLAYKEYVALUEPAIR");
        assertThat(issue.fieldRef()).isEqualTo("DE_target_12");
    }

    // -------- E8 — rule conflict detection ----------

    @Test
    void conflictingAssignsOnSameFieldEmitWarning() {
        final UUID runId = UUID.randomUUID();
        final var issues = java.util.List.of(
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_ASSIGN", ProgressiveValidator.Severity.INFO,
                "msg1", "DEabc123", "7"),
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_ASSIGN", ProgressiveValidator.Severity.INFO,
                "msg2", "DEabc123", "9"));
        final var out = build().detectRuleConflicts(runId, issues);
        assertThat(out).hasSize(1);
        assertThat(out.get(0).code()).isEqualTo("PROGRAM_RULE_CONFLICT");
        assertThat(out.get(0).severity()).isEqualTo(ProgressiveValidator.Severity.WARNING);
        assertThat(out.get(0).fieldRef()).isEqualTo("DEabc123");
        assertThat(out.get(0).message()).contains("7").contains("9");
    }

    @Test
    void redundantAssignsWithSameValueDoNotEmitConflict() {
        final UUID runId = UUID.randomUUID();
        final var issues = java.util.List.of(
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_ASSIGN", ProgressiveValidator.Severity.INFO,
                "msg1", "DEabc123", "7"),
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_ASSIGN", ProgressiveValidator.Severity.INFO,
                "msg2", "DEabc123", "7"));
        assertThat(build().detectRuleConflicts(runId, issues)).isEmpty();
    }

    @Test
    void hideSectionDuplicatesDoNotEmitConflict() {
        /* HIDEFIELD / HIDESECTION / SETMANDATORYFIELD are idempotent
         * so two rules targeting the same ref produce no operator
         * ambiguity — don't noise-raise. */
        final UUID runId = UUID.randomUUID();
        final var issues = java.util.List.of(
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_HIDESECTION", ProgressiveValidator.Severity.INFO,
                "msg1", "SECabc123"),
            new ProgressiveValidator.Issue(UUID.randomUUID(), runId, null,
                "PROGRAM_RULE_HIDESECTION", ProgressiveValidator.Severity.INFO,
                "msg2", "SECabc123"));
        assertThat(build().detectRuleConflicts(runId, issues)).isEmpty();
    }

    @Test
    void createEventWithoutRefLeavesSuggestedFieldNullButKeepsMessage() throws Exception {
        /* Central-side rule without a programStage ref — rare but
         * seen in older DHIS2 instances. Issue still emitted so the
         * operator knows the rule fired; suggestedField is null so
         * the client knows the stage is unresolved. */
        final JsonNode payload = mapper.createObjectNode();
        final var issue = invokeCreateEvent(build(), rule(), action("CREATEEVENT", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.fieldRef()).isNull();
        assertThat(issue.message()).contains("follow-up event");
    }

    /* ──────────────────────────────────────────────────────────────
     * Gap-#8 — extended program-rule action coverage.
     * Each new action type routes through toIssue (reflected below
     * because it's package-private) and must emit a structured cue
     * carrying the action's target UID so clients can react.
     * ────────────────────────────────────────────────────────────── */

    private ProgressiveValidator.Issue invokeToIssue(final ProgramRuleEvaluator ev,
                                                       final MirroredProgramRule r,
                                                       final MirroredProgramRuleAction a) throws Exception {
        final Method m = ProgramRuleEvaluator.class.getDeclaredMethod(
                "toIssue", UUID.class, MirroredProgramRule.class,
                MirroredProgramRuleAction.class, java.util.Map.class);
        m.setAccessible(true);
        return (ProgressiveValidator.Issue) m.invoke(ev, UUID.randomUUID(), r, a,
                java.util.Map.<String, String>of());
    }

    @Test
    void gap8_hideProgramStageEmitsCueWithStageUid() throws Exception {
        final com.fasterxml.jackson.databind.node.ObjectNode payload = mapper.createObjectNode();
        payload.put("programStage", "PST00000001");
        final var issue = invokeToIssue(build(), rule(),
                action("HIDEPROGRAMSTAGE", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_HIDE_PROGRAMSTAGE");
        assertThat(issue.severity()).isEqualTo(ProgressiveValidator.Severity.INFO);
        assertThat(issue.fieldRef()).isEqualTo("PST00000001");
    }

    @Test
    void gap8_hideOptionEmitsCueWithOptionUid() throws Exception {
        final com.fasterxml.jackson.databind.node.ObjectNode payload = mapper.createObjectNode();
        payload.put("option", "OPT00000001");
        final var issue = invokeToIssue(build(), rule(), action("HIDEOPTION", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_HIDE_OPTION");
        assertThat(issue.fieldRef()).isEqualTo("OPT00000001");
    }

    @Test
    void gap8_hideAndShowOptionGroupEmitDistinctCodes() throws Exception {
        final com.fasterxml.jackson.databind.node.ObjectNode payload = mapper.createObjectNode();
        payload.put("optionGroup", "OPG00000001");
        assertThat(invokeToIssue(build(), rule(), action("HIDEOPTIONGROUP", payload)).code())
                .isEqualTo("PROGRAM_RULE_HIDE_OPTIONGROUP");
        assertThat(invokeToIssue(build(), rule(), action("SHOWOPTIONGROUP", payload)).code())
                .isEqualTo("PROGRAM_RULE_SHOW_OPTIONGROUP");
    }

    @Test
    void gap8_sendAndScheduleMessageCarryMessageUid() throws Exception {
        final com.fasterxml.jackson.databind.node.ObjectNode payload = mapper.createObjectNode();
        payload.put("messageUid", "MSG00000001");
        final var send = invokeToIssue(build(), rule(), action("SENDMESSAGE", payload));
        assertThat(send.code()).isEqualTo("PROGRAM_RULE_SEND_MESSAGE");
        assertThat(send.fieldRef()).isEqualTo("MSG00000001");
        final var sched = invokeToIssue(build(), rule(), action("SCHEDULEMESSAGE", payload));
        assertThat(sched.code()).isEqualTo("PROGRAM_RULE_SCHEDULE_MESSAGE");
    }

    @Test
    void gap8_warnOnCompletionIsSeverityWarning() throws Exception {
        final com.fasterxml.jackson.databind.node.ObjectNode payload = mapper.createObjectNode();
        payload.put("dataElement", "DE000000001");
        final var issue = invokeToIssue(build(), rule(),
                action("WARNONCOMPLETION_ON_FIELD", payload));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_WARN_ON_COMPLETION");
        assertThat(issue.severity()).isEqualTo(ProgressiveValidator.Severity.WARNING);
        assertThat(issue.fieldRef()).isEqualTo("DE000000001");
    }

    @Test
    void gap8_unknownActionNoLongerSilentlyDropped() throws Exception {
        /* Pre-gap: unknown action types returned null and the operator
         * had no signal the rule fired with something DER doesn't
         * know about. Gap-#8 contract: emit a WARNING so operators
         * notice unimplemented rule shapes instead of losing them. */
        final var issue = invokeToIssue(build(), rule(),
                action("SOMEFUTUREACTION", mapper.createObjectNode()));
        assertThat(issue).isNotNull();
        assertThat(issue.code()).isEqualTo("PROGRAM_RULE_UNSUPPORTED_ACTION");
        assertThat(issue.severity()).isEqualTo(ProgressiveValidator.Severity.WARNING);
        assertThat(issue.message()).contains("SOMEFUTUREACTION");
    }
}
