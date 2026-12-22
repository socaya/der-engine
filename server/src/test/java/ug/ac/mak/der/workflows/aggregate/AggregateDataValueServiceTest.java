package ug.ac.mak.der.workflows.aggregate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;

class AggregateDataValueServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-22T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ObjectMapper mapper = new ObjectMapper();

    private MetadataMirrorRepository metadataWith(final String valueType) {
        final MetadataMirrorRepository m = mock(MetadataMirrorRepository.class);
        final ObjectNode payload = mapper.createObjectNode();
        when(m.findDataElement("de")).thenReturn(Optional.of(
                new MirroredDataElement("de", "DE", valueType, "AGGREGATE", payload)));
        when(m.findOrganisationUnit("ou")).thenReturn(Optional.of(
                new MirroredOrganisationUnit("ou", "OU", null, 1, null, payload)));
        return m;
    }

    private static final org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.workflow.CaptureWorkflowRepository> EMPTY_WORKFLOWS =
        emptyProvider();

    @SuppressWarnings("unchecked")
    private static org.springframework.beans.factory.ObjectProvider<
            ug.ac.mak.der.workflow.CaptureWorkflowRepository> emptyProvider() {
        final org.springframework.beans.factory.ObjectProvider<
                ug.ac.mak.der.workflow.CaptureWorkflowRepository> p =
            (org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.workflow.CaptureWorkflowRepository>)
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    private AggregateDataValueService service(final AggregateDataValueRepository values,
                                                final OperationJournalRepository journal,
                                                final MetadataMirrorRepository metadata,
                                                final SecurityAuditRepository audit) {
        return new AggregateDataValueService(values, journal, metadata, audit, mapper, CLOCK,
                new ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements(false, false, false),
                EMPTY_WORKFLOWS);
    }

    private AggregateDataValueService.DataValueInput validInput(final String value) {
        return new AggregateDataValueService.DataValueInput(
                "de", "ou", "2026Q1", "coc", "aoc", value, "note", "DS12345");
    }

    @Test
    void happyPathWritesValueAndJournal() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));

        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        final AggregateDataValueService.ImportSummary summary = svc.submit(
                List.of(validInput("42.0")), UUID.randomUUID(), "1.1.1.1", "ua");

        assertThat(summary.imported()).isEqualTo(1);
        assertThat(summary.ignored()).isZero();
        verify(values).upsert(any(AggregateDataValue.class));
        verify(journal).insert(any(OperationJournalEntry.class));
        verify(audit).append(any(AuditEvent.class), eq(NOW));
    }

    @Test
    void referralTagStoredOnJournalEntry() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        svc.submit(List.of(validInput("1")), UUID.randomUUID(), null, null, "  ou-dest  ");
        final org.mockito.ArgumentCaptor<OperationJournalEntry> cap =
                org.mockito.ArgumentCaptor.forClass(OperationJournalEntry.class);
        verify(journal).insert(cap.capture());
        assertThat(cap.getValue().nextHopOrgUnitUid()).isEqualTo("ou-dest");
    }

    @Test
    void referralTagNullWhenBlank() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        svc.submit(List.of(validInput("1")), UUID.randomUUID(), null, null, "   ");
        final org.mockito.ArgumentCaptor<OperationJournalEntry> cap =
                org.mockito.ArgumentCaptor.forClass(OperationJournalEntry.class);
        verify(journal).insert(cap.capture());
        assertThat(cap.getValue().nextHopOrgUnitUid()).isNull();
    }

    @Test
    void rejectsMissingFields() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);

        final List<AggregateDataValueService.DataValueInput> bad = java.util.Arrays.asList(
                null,
                new AggregateDataValueService.DataValueInput("", "ou", "2026Q1", "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput(null, "ou", "2026Q1", "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", "", "2026Q1", "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", null, "2026Q1", "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", "ou", "", "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", "ou", null, "c", "a", "1", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", "ou", "2026Q1", "c", "a", "", null, "DS12345"),
                new AggregateDataValueService.DataValueInput("de", "ou", "2026Q1", "c", "a", null, null, "DS12345"),
                // §2.3.84 — dataSet is required.
                new AggregateDataValueService.DataValueInput("de", "ou", "2026Q1", "c", "a", "1", null, null),
                new AggregateDataValueService.DataValueInput("de", "ou", "2026Q1", "c", "a", "1", null, "  ")
        );

        final var summary = svc.submit(bad, UUID.randomUUID(), null, null);
        assertThat(summary.imported()).isZero();
        assertThat(summary.ignored()).isEqualTo(bad.size());
        verify(values, never()).upsert(any());
    }

    @Test
    void happyPathWithNullComment() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        final var noComment = new AggregateDataValueService.DataValueInput(
                "de", "ou", "2026Q1", "coc", "aoc", "1", null, "DS12345");
        final var summary = svc.submit(java.util.List.of(noComment), UUID.randomUUID(), null, null);
        assertThat(summary.imported()).isEqualTo(1);
    }

    @Test
    void rejectsWhenDataElementIsNotMirrored() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        when(metadata.findDataElement("de")).thenReturn(Optional.empty());

        final var svc = service(values, journal, metadata, audit);
        final var summary = svc.submit(List.of(validInput("1")), UUID.randomUUID(), null, null);
        assertThat(summary.ignored()).isEqualTo(1);
        assertThat(summary.conflicts().get(0).reason()).contains("dataElement");
    }

    @Test
    void rejectsWhenOrgUnitIsNotMirrored() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        final ObjectNode payload = mapper.createObjectNode();
        when(metadata.findDataElement("de")).thenReturn(Optional.of(
                new MirroredDataElement("de", "DE", "NUMBER", "AGGREGATE", payload)));
        when(metadata.findOrganisationUnit("ou")).thenReturn(Optional.empty());

        final var svc = service(values, journal, metadata, audit);
        final var summary = svc.submit(List.of(validInput("1")), UUID.randomUUID(), null, null);
        assertThat(summary.ignored()).isEqualTo(1);
        assertThat(summary.conflicts().get(0).reason()).contains("orgUnit");
    }

    @Test
    void rejectsIncorrectValueType() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);

        final var svc = service(values, journal, metadataWith("NUMBER"), audit);
        final var summary = svc.submit(List.of(validInput("not-a-number")), UUID.randomUUID(), null, null);
        assertThat(summary.ignored()).isEqualTo(1);
        assertThat(summary.conflicts().get(0).reason()).contains("not numeric");
    }

    @Test
    void mixedBatchReportsPerRow() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);

        final var svc = service(values, journal, metadataWith("INTEGER"), audit);
        final var summary = svc.submit(List.of(
                validInput("1"),
                validInput("oops")
        ), UUID.randomUUID(), null, null);
        assertThat(summary.imported()).isEqualTo(1);
        assertThat(summary.ignored()).isEqualTo(1);
    }

    @Test
    void inputCompoundKeyUsesDefaultsWhenCombosNull() {
        final var input = new AggregateDataValueService.DataValueInput(
                "de", "ou", "2026Q1", null, null, "1", null, "DS12345");
        assertThat(input.compoundKey())
                .isEqualTo("de|ou|2026Q1|" + AggregateDataValue.DEFAULT_COC
                        + '|' + AggregateDataValue.DEFAULT_COC);
    }

    @Test
    void typeCheckCovers() {
        assertThat(AggregateDataValueService.typeCheck(null, "x")).isNull();
        assertThat(AggregateDataValueService.typeCheck("NUMBER", "3.14")).isNull();
        assertThat(AggregateDataValueService.typeCheck("NUMBER", "nope")).contains("not numeric");
        assertThat(AggregateDataValueService.typeCheck("INTEGER", "42")).isNull();
        assertThat(AggregateDataValueService.typeCheck("INTEGER", "nope")).contains("not an integer");
        assertThat(AggregateDataValueService.typeCheck("INTEGER_POSITIVE", "0")).contains("positive");
        assertThat(AggregateDataValueService.typeCheck("INTEGER_POSITIVE", "5")).isNull();
        assertThat(AggregateDataValueService.typeCheck("INTEGER_ZERO_OR_POSITIVE", "-1")).contains("zero or positive");
        assertThat(AggregateDataValueService.typeCheck("INTEGER_ZERO_OR_POSITIVE", "0")).isNull();
        assertThat(AggregateDataValueService.typeCheck("INTEGER_NEGATIVE", "0")).contains("negative");
        assertThat(AggregateDataValueService.typeCheck("INTEGER_NEGATIVE", "-1")).isNull();
        assertThat(AggregateDataValueService.typeCheck("UNIT_INTERVAL", "0.5")).isNull();
        assertThat(AggregateDataValueService.typeCheck("PERCENTAGE", "50")).isNull();
        assertThat(AggregateDataValueService.typeCheck("BOOLEAN", "true")).isNull();
        assertThat(AggregateDataValueService.typeCheck("BOOLEAN", "FALSE")).isNull();
        assertThat(AggregateDataValueService.typeCheck("BOOLEAN", "0")).isNull();
        assertThat(AggregateDataValueService.typeCheck("BOOLEAN", "1")).isNull();
        assertThat(AggregateDataValueService.typeCheck("BOOLEAN", "maybe")).contains("not a boolean");
        assertThat(AggregateDataValueService.typeCheck("WEIRD_UNKNOWN", "anything")).isNull();
    }

    @Test
    void rejectsNullDependencies() {
        final var v = mock(AggregateDataValueRepository.class);
        final var j = mock(OperationJournalRepository.class);
        final var m = mock(MetadataMirrorRepository.class);
        final var a = mock(SecurityAuditRepository.class);
        final var approvals = new ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements(false, false, false);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(null, j, m, a, mapper, CLOCK, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, null, m, a, mapper, CLOCK, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, j, null, a, mapper, CLOCK, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, j, m, null, mapper, CLOCK, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, j, m, a, null, CLOCK, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, j, m, a, mapper, null, approvals, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AggregateDataValueService(v, j, m, a, mapper, CLOCK, null, EMPTY_WORKFLOWS))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void coalescesMultipleRowsIntoOneDataValueSetsEnvelopePerForm() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        final ObjectNode payload = mapper.createObjectNode();
        when(metadata.findDataElement(any())).thenReturn(Optional.of(
                new MirroredDataElement("de", "DE", "NUMBER", "AGGREGATE", payload)));
        when(metadata.findOrganisationUnit("ou")).thenReturn(Optional.of(
                new MirroredOrganisationUnit("ou", "OU", null, 1, null, payload)));
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValueService svc = service(values, journal, metadata, audit);

        final AggregateDataValueService.DataValueInput r1 =
                new AggregateDataValueService.DataValueInput(
                        "de1", "ou", "202611", "coc1", "aoc", "10", null, "DS1");
        final AggregateDataValueService.DataValueInput r2 =
                new AggregateDataValueService.DataValueInput(
                        "de2", "ou", "202611", "coc2", "aoc", "20", "note", "DS1");

        svc.submit(List.of(r1, r2), UUID.randomUUID(), "ip", "ua", null,
                UUID.fromString("00000000-0000-0000-0000-00000000dead"));

        final org.mockito.ArgumentCaptor<OperationJournalEntry> cap =
                org.mockito.ArgumentCaptor.forClass(OperationJournalEntry.class);
        // Two rows, same (dataSet, orgUnit, period, aoc) → one journal entry.
        verify(journal).insert(cap.capture());
        final OperationJournalEntry entry = cap.getValue();
        final com.fasterxml.jackson.databind.JsonNode envelope = entry.payload();
        assertThat(envelope.path("dataSet").asText()).isEqualTo("DS1");
        assertThat(envelope.path("orgUnit").asText()).isEqualTo("ou");
        assertThat(envelope.path("period").asText()).isEqualTo("202611");
        assertThat(envelope.path("dataValues").isArray()).isTrue();
        assertThat(envelope.path("dataValues").size()).isEqualTo(2);
        final com.fasterxml.jackson.databind.JsonNode row0 =
                envelope.path("dataValues").get(0);
        assertThat(row0.path("dataElement").asText()).isEqualTo("de1");
        assertThat(row0.path("value").asText()).isEqualTo("10");
        assertThat(row0.path("deviceId").asText())
                .isEqualTo("00000000-0000-0000-0000-00000000dead");
    }

    @Test
    void splitsIntoTwoEnvelopesWhenFormKeysDiffer() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        final ObjectNode payload = mapper.createObjectNode();
        when(metadata.findDataElement(any())).thenReturn(Optional.of(
                new MirroredDataElement("de", "DE", "NUMBER", "AGGREGATE", payload)));
        when(metadata.findOrganisationUnit(any())).thenReturn(Optional.of(
                new MirroredOrganisationUnit("ou", "OU", null, 1, null, payload)));
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValueService svc = service(values, journal, metadata, audit);

        // Two rows for different periods → must produce two envelopes.
        final AggregateDataValueService.DataValueInput r1 =
                new AggregateDataValueService.DataValueInput(
                        "de1", "ou", "202611", "coc", "aoc", "1", null, "DS1");
        final AggregateDataValueService.DataValueInput r2 =
                new AggregateDataValueService.DataValueInput(
                        "de1", "ou", "202612", "coc", "aoc", "2", null, "DS1");

        svc.submit(List.of(r1, r2), UUID.randomUUID(), null, null);
        verify(journal, org.mockito.Mockito.times(2)).insert(any(OperationJournalEntry.class));
    }

    @Test
    void replayForm_withLocalRows_insertsNewPendingJournalEntry() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        final AggregateDataValue row = new AggregateDataValue(
                UUID.randomUUID(), "de1", "ou", "202611", "coc", "aoc",
                "42", null, UUID.randomUUID(),
                Instant.parse("2026-11-01T10:00:00Z"), 1, "DS1", null);
        when(values.findByForm("DS1", "ou", "202611", "aoc"))
                .thenReturn(java.util.List.of(row));
        final AggregateDataValueService svc = service(values, journal, metadata, audit);
        final Optional<UUID> opId = svc.replayForm(
                "DS1", "ou", "202611", "aoc",
                UUID.randomUUID(), null, null);
        assertThat(opId).isPresent();
        final org.mockito.ArgumentCaptor<OperationJournalEntry> cap =
                org.mockito.ArgumentCaptor.forClass(OperationJournalEntry.class);
        verify(journal).insert(cap.capture());
        final OperationJournalEntry inserted = cap.getValue();
        assertThat(inserted.operationId()).isEqualTo(opId.get());
        assertThat(inserted.state()).isEqualTo(OperationJournalEntry.State.PENDING);
        assertThat(inserted.payload().path("dataSet").asText()).isEqualTo("DS1");
        assertThat(inserted.payload().path("dataValues").size()).isEqualTo(1);
    }

    @Test
    void replayForm_defaultsAocWhenBlank() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        when(values.findByForm("DS1", "ou", "202611",
                AggregateDataValue.DEFAULT_COC))
                .thenReturn(java.util.List.of(new AggregateDataValue(
                        UUID.randomUUID(), "de1", "ou", "202611", null, null,
                        "1", null, UUID.randomUUID(),
                        Instant.parse("2026-11-01T10:00:00Z"), 1, "DS1", null)));
        final AggregateDataValueService svc = service(values, journal, metadata, audit);
        assertThat(svc.replayForm("DS1", "ou", "202611", "",
                UUID.randomUUID(), null, null)).isPresent();
        assertThat(svc.replayForm("DS1", "ou", "202611", null,
                UUID.randomUUID(), null, null)).isPresent();
    }

    @Test
    void replayForm_withNoRows_returnsEmptyAndDoesNotTouchJournal() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final MetadataMirrorRepository metadata = mock(MetadataMirrorRepository.class);
        when(values.findByForm(any(), any(), any(), any()))
                .thenReturn(java.util.List.of());
        final AggregateDataValueService svc = service(values, journal, metadata, audit);
        assertThat(svc.replayForm("DS1", "ou", "202611", "aoc",
                UUID.randomUUID(), null, null)).isEmpty();
        org.mockito.Mockito.verify(journal, org.mockito.Mockito.never())
                .insert(any(OperationJournalEntry.class));
    }

    @Test
    void perWorkflowApprovalGate_marksRequiresApprovalWhenWorkflowOptsIn() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));

        final UUID runId = UUID.randomUUID();
        final UUID workflowId = UUID.randomUUID();
        final ug.ac.mak.der.workflow.CaptureWorkflowRepository repo =
                mock(ug.ac.mak.der.workflow.CaptureWorkflowRepository.class);
        when(repo.findRun(runId)).thenReturn(Optional.of(
                new ug.ac.mak.der.workflow.CaptureWorkflowRun(
                        runId, workflowId, 1, "bk", null,
                        ug.ac.mak.der.workflow.CaptureWorkflowRun.State.OPEN,
                        NOW, NOW, UUID.randomUUID())));
        when(repo.findById(workflowId)).thenReturn(Optional.of(
                new ug.ac.mak.der.workflow.CaptureWorkflow(
                        workflowId, "wf",
                        ug.ac.mak.der.workflow.CaptureWorkflow.BindingKind.DATA_SET,
                        "DS1", true, 1, NOW, NOW, UUID.randomUUID(),
                        List.of(), List.of(),
                        /* requiresApproval */ true,
                        /* defaultDeviceId */ null)));
        @SuppressWarnings("unchecked")
        final org.springframework.beans.factory.ObjectProvider<
                ug.ac.mak.der.workflow.CaptureWorkflowRepository> wfProv =
            (org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.workflow.CaptureWorkflowRepository>)
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(wfProv.getIfAvailable()).thenReturn(repo);

        final AggregateDataValueService svc = new AggregateDataValueService(
                values, journal, metadataWith("NUMBER"), audit, mapper, CLOCK,
                new ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements(false, false, false),
                wfProv);
        svc.submit(List.of(new AggregateDataValueService.DataValueInput(
                "de", "ou", "2026Q1", "coc", "aoc", "1", null, "DS1", runId)),
                UUID.randomUUID(), "ip", "ua");
        verify(journal).markRequiresApproval(any(UUID.class));
    }

    @Test
    void perWorkflowApprovalGate_doesNotMarkWhenWorkflowDoesNotOptIn() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));

        final UUID runId = UUID.randomUUID();
        final UUID workflowId = UUID.randomUUID();
        final ug.ac.mak.der.workflow.CaptureWorkflowRepository repo =
                mock(ug.ac.mak.der.workflow.CaptureWorkflowRepository.class);
        when(repo.findRun(runId)).thenReturn(Optional.of(
                new ug.ac.mak.der.workflow.CaptureWorkflowRun(
                        runId, workflowId, 1, "bk", null,
                        ug.ac.mak.der.workflow.CaptureWorkflowRun.State.OPEN,
                        NOW, NOW, UUID.randomUUID())));
        when(repo.findById(workflowId)).thenReturn(Optional.of(
                new ug.ac.mak.der.workflow.CaptureWorkflow(
                        workflowId, "wf",
                        ug.ac.mak.der.workflow.CaptureWorkflow.BindingKind.DATA_SET,
                        "DS1", true, 1, NOW, NOW, UUID.randomUUID(),
                        List.of(), List.of(),
                        /* requiresApproval */ false,
                        /* defaultDeviceId */ null)));
        @SuppressWarnings("unchecked")
        final org.springframework.beans.factory.ObjectProvider<
                ug.ac.mak.der.workflow.CaptureWorkflowRepository> wfProv =
            (org.springframework.beans.factory.ObjectProvider<
                    ug.ac.mak.der.workflow.CaptureWorkflowRepository>)
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(wfProv.getIfAvailable()).thenReturn(repo);

        final AggregateDataValueService svc = new AggregateDataValueService(
                values, journal, metadataWith("NUMBER"), audit, mapper, CLOCK,
                /* global says true — must be ignored when workflow says false */
                new ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements(true, false, false),
                wfProv);
        svc.submit(List.of(new AggregateDataValueService.DataValueInput(
                "de", "ou", "2026Q1", "coc", "aoc", "1", null, "DS1", runId)),
                UUID.randomUUID(), "ip", "ua");
        verify(journal, never()).markRequiresApproval(any(UUID.class));
    }

    /* ──────────────────────────────────────────────────────────────
     *  Gap #6 — aggregate deletion via dataValueSet blank-value row.
     *  DHIS2 2.44 treats a row with an empty value as a delete
     *  request for the matching compound key. Tests below assert
     *  the deletion path hard-deletes the row, counts it in the
     *  summary, and emits a journal envelope that drains to central.
     * ────────────────────────────────────────────────────────────── */

    @Test
    void gap6_blankValueDeletesExistingRow() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        final AggregateDataValue existing = new AggregateDataValue(
                UUID.randomUUID(), "de", "ou", "2026Q1", "coc", "aoc",
                "42", null, UUID.randomUUID(), NOW, 3, "DS12345", null);
        when(values.deleteByCompoundKey("de", "ou", "2026Q1", "coc", "aoc"))
                .thenReturn(Optional.of(existing));

        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        final AggregateDataValueService.ImportSummary summary = svc.submit(
                List.of(new AggregateDataValueService.DataValueInput(
                        "de", "ou", "2026Q1", "coc", "aoc", "", null, "DS12345")),
                UUID.randomUUID(), "1.1.1.1", "ua");

        assertThat(summary.deleted()).isEqualTo(1);
        assertThat(summary.imported()).isZero();
        assertThat(summary.ignored()).isZero();
        verify(values).deleteByCompoundKey("de", "ou", "2026Q1", "coc", "aoc");
        verify(values, never()).upsert(any());
        // Tombstone goes on the journal with the same form key so the
        // drain worker publishes the delete to central.
        verify(journal).insert(any(OperationJournalEntry.class));
    }

    @Test
    void gap6_blankValueForNonExistentRowIsIgnoredNotError() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.deleteByCompoundKey(any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty());

        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        final AggregateDataValueService.ImportSummary summary = svc.submit(
                List.of(new AggregateDataValueService.DataValueInput(
                        "de", "ou", "2026Q1", "coc", "aoc", "", null, "DS12345")),
                UUID.randomUUID(), "1.1.1.1", "ua");

        assertThat(summary.deleted()).isZero();
        assertThat(summary.ignored()).isEqualTo(1);
        assertThat(summary.conflicts()).hasSize(1);
        assertThat(summary.conflicts().get(0).reason()).contains("NOT_FOUND");
        verify(journal, never()).insert(any());
    }

    @Test
    void gap6_mixedBatchCountsImportedAndDeletedSeparately() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValue existing = new AggregateDataValue(
                UUID.randomUUID(), "de", "ou", "2026Q1", "coc", "aoc",
                "10", null, UUID.randomUUID(), NOW, 1, "DS12345", null);
        when(values.deleteByCompoundKey(any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(existing));

        final AggregateDataValueService svc = service(values, journal, metadataWith("NUMBER"), audit);
        final AggregateDataValueService.ImportSummary summary = svc.submit(
                List.of(
                        validInput("1"),
                        new AggregateDataValueService.DataValueInput(
                                "de", "ou", "2026Q1", "coc", "aoc", "", null, "DS12345"),
                        validInput("3")),
                UUID.randomUUID(), "1.1.1.1", "ua");

        assertThat(summary.imported()).isEqualTo(2);
        assertThat(summary.deleted()).isEqualTo(1);
        assertThat(summary.ignored()).isZero();
    }

    @Test
    void marksRequiresApprovalWhenConfigured() {
        final AggregateDataValueRepository values = mock(AggregateDataValueRepository.class);
        final OperationJournalRepository journal = mock(OperationJournalRepository.class);
        final MetadataMirrorRepository metadata = metadataWith("INTEGER");
        final SecurityAuditRepository audit = mock(SecurityAuditRepository.class);
        when(values.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final AggregateDataValueService svc = new AggregateDataValueService(
                values, journal, metadata, audit, mapper, CLOCK,
                new ug.ac.mak.der.data.aggregate.approval.ApprovalRequirements(true, false, false),
                EMPTY_WORKFLOWS);
        svc.submit(java.util.List.of(validInput("1")), java.util.UUID.randomUUID(), "ip", "ua");
        verify(journal).markRequiresApproval(any(java.util.UUID.class));
    }
}
