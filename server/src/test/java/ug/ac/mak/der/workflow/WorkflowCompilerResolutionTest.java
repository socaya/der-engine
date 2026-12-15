package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class WorkflowCompilerResolutionTest {

    private static final Instant NOW = Instant.parse("2026-10-31T10:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkflowCompiler compiler = new WorkflowCompiler(mapper);

    @Test
    void appliesManualResolutionOverrideInsteadOfStepOrdinalLwwForAggregateCell() throws Exception {
        final UUID wfId = UUID.randomUUID();
        final UUID step1Id = UUID.randomUUID();
        final UUID step2Id = UUID.randomUUID();

        final CaptureWorkflow workflow = new CaptureWorkflow(
                wfId, "OPD Monthly",
                CaptureWorkflow.BindingKind.DATA_SET, "ds123456789", true, 1, NOW, NOW, null,
                List.of(
                        step(step1Id, wfId, 0, CaptureWorkflowStep.SectionKind.DATASET_SECTION, "secA"),
                        step(step2Id, wfId, 1, CaptureWorkflowStep.SectionKind.DATASET_SECTION, "secB")
                ),
                List.of(), false, null);

        final CaptureWorkflowContribution c1 = contrib(step1Id,
                "{\"dataValues\":[{\"dataElement\":\"deMalaria\",\"categoryOptionCombo\":\"coc1\",\"value\":\"12\"}]}");
        final CaptureWorkflowContribution c2 = contrib(step2Id,
                "{\"dataValues\":[{\"dataElement\":\"deMalaria\",\"categoryOptionCombo\":\"coc1\",\"value\":\"99\"}]}");

        final ConflictDetector.ResolvedConflict resolved = new ConflictDetector.ResolvedConflict(
                mapper.readTree("""
                    {"kind":"AGGREGATE_CELL","dataElement":"deMalaria","categoryOptionCombo":"coc1"}
                    """),
                mapper.readTree("\"14\""));

        final Optional<WorkflowCompiler.CompileResult> compiled =
                compiler.compile(workflow, List.of(c1, c2), List.of(resolved));

        assertThat(compiled).isPresent();
        final String finalVal = compiled.get().payload()
                .path("dataValues").get(0).path("value").asText();
        assertThat(finalVal).isEqualTo("14");
    }

    @Test
    void appliesManualResolutionOverrideForEventAndTeiAttribute() throws Exception {
        final UUID wfId = UUID.randomUUID();
        final UUID step1Id = UUID.randomUUID();
        final UUID step2Id = UUID.randomUUID();

        final CaptureWorkflow workflow = new CaptureWorkflow(
                wfId, "ANC Tracker",
                CaptureWorkflow.BindingKind.PROGRAM, "prog1234567", true, 1, NOW, NOW, null,
                List.of(
                        step(step1Id, wfId, 0, CaptureWorkflowStep.SectionKind.PROGRAM_STAGE, "stg1"),
                        step(step2Id, wfId, 1, CaptureWorkflowStep.SectionKind.PROGRAM_STAGE, "stg2")
                ),
                List.of(), false, null);

        final CaptureWorkflowContribution c1 = contrib(step1Id, """
                {
                  "attributes":[{"attribute":"attrPhone","value":"0700111111"}],
                  "events":[{"event":"ev123456789","programStage":"stg1","dataValues":[{"dataElement":"deBp","value":"120/80"}]}]
                }
                """);
        final CaptureWorkflowContribution c2 = contrib(step2Id, """
                {
                  "attributes":[{"attribute":"attrPhone","value":"0700999999"}],
                  "events":[{"event":"ev123456789","programStage":"stg1","dataValues":[{"dataElement":"deBp","value":"140/90"}]}]
                }
                """);

        final List<ConflictDetector.ResolvedConflict> resolved = List.of(
                new ConflictDetector.ResolvedConflict(
                        mapper.readTree("""
                            {"kind":"TEI_ATTRIBUTE","attribute":"attrPhone"}
                            """),
                        mapper.readTree("\"0700111111\"")),
                new ConflictDetector.ResolvedConflict(
                        mapper.readTree("""
                            {"kind":"EVENT_DATA_VALUE","event":"ev123456789","dataElement":"deBp"}
                            """),
                        mapper.readTree("{\"value\":\"130/85\"}")));

        final Optional<WorkflowCompiler.CompileResult> compiled =
                compiler.compile(workflow, List.of(c1, c2), resolved);

        assertThat(compiled).isPresent();
        assertThat(compiled.get().payload().path("attributes").get(0).path("value").asText())
                .isEqualTo("0700111111");
        assertThat(compiled.get().payload().path("events").get(0).path("dataValues").get(0).path("value").asText())
                .isEqualTo("130/85");
    }

    private static CaptureWorkflowStep step(final UUID stepId, final UUID wfId,
                                              final int ordinal,
                                              final CaptureWorkflowStep.SectionKind sk,
                                              final String ref) {
        return new CaptureWorkflowStep(stepId, wfId, ordinal, "s" + ordinal,
                CaptureWorkflowStep.OwnerRole.OPERATOR, null,
                CaptureWorkflowStep.StepKind.CAPTURE, List.of(), sk, ref);
    }

    private static CaptureWorkflowContribution contrib(final UUID stepId, final String json) {
        return new CaptureWorkflowContribution(
                UUID.randomUUID(), UUID.randomUUID(), stepId, json,
                null, null, NOW);
    }
}
