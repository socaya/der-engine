package ug.ac.mak.der.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CaptureWorkflowServiceTest {

    private final Instant NOW = Instant.parse("2026-10-22T00:00:00Z");

    private CaptureWorkflow sample(final UUID id, final int version, final int stepCount) {
        final java.util.List<CaptureWorkflowStep> steps = new java.util.ArrayList<>();
        for (int i = 0; i < stepCount; i++) {
            steps.add(new CaptureWorkflowStep(UUID.randomUUID(), id, i, "s" + i,
                    CaptureWorkflowStep.OwnerRole.OPERATOR, null,
                    CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                    CaptureWorkflowStep.SectionKind.AD_HOC, null));
        }
        return new CaptureWorkflow(id, "wf", CaptureWorkflow.BindingKind.DATA_SET, "ds1",
                true, version, NOW, NOW, null, steps, List.of(),
                false, null);
    }

    @Test
    void listDelegates() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findAll()).thenReturn(List.of());
        assertThat(new CaptureWorkflowService(repo).list()).isEmpty();
    }

    @Test
    void getDelegates() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(sample(id, 1, 0)));
        assertThat(new CaptureWorkflowService(repo).get(id)).isPresent();
    }

    @Test
    void saveFreshCreatesVersion1() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findById(any())).thenReturn(Optional.empty());
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflow w = sample(UUID.randomUUID(), 99, 1);
        final CaptureWorkflow saved = new CaptureWorkflowService(repo).save(w, UUID.randomUUID());
        assertThat(saved.version()).isEqualTo(1);
    }

    @Test
    void saveKeepsVersionWhenShapeIdentical() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        final CaptureWorkflow existing = sample(id, 3, 2);
        when(repo.findById(id)).thenReturn(Optional.of(existing));
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflow saved = new CaptureWorkflowService(repo)
                .save(existing, UUID.randomUUID());
        assertThat(saved.version()).isEqualTo(3);
    }

    @Test
    void saveBumpsVersionWhenStepCountChanges() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(sample(id, 5, 2)));
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflow saved = new CaptureWorkflowService(repo)
                .save(sample(id, 5, 3), UUID.randomUUID());
        assertThat(saved.version()).isEqualTo(6);
    }

    @Test
    void saveBumpsVersionWhenStepKindChanges() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        final CaptureWorkflow a = sample(id, 2, 1);
        final CaptureWorkflow b = new CaptureWorkflow(id, "wf",
                CaptureWorkflow.BindingKind.DATA_SET, "ds1", true, 2, NOW, NOW, null,
                List.of(new CaptureWorkflowStep(a.steps().get(0).stepId(), id, 0, "s0",
                        CaptureWorkflowStep.OwnerRole.OPERATOR, null,
                        CaptureWorkflowStep.StepKind.APPROVE, List.of(),
                        CaptureWorkflowStep.SectionKind.AD_HOC, null)),
                List.of(),
                false, null);
        when(repo.findById(id)).thenReturn(Optional.of(a));
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(new CaptureWorkflowService(repo).save(b, UUID.randomUUID()).version())
                .isEqualTo(3);
    }

    @Test
    void deleteDelegates() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.delete(id)).thenReturn(1);
        assertThat(new CaptureWorkflowService(repo).delete(id)).isEqualTo(1);
    }

    @Test
    void resolveForDataSetDelegates() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findEnabledForBinding(CaptureWorkflow.BindingKind.DATA_SET, "ds1"))
                .thenReturn(Optional.empty());
        assertThat(new CaptureWorkflowService(repo).resolveForDataSet("ds1")).isEmpty();
    }

    @Test
    void startRunRejectsMissingWorkflow() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findById(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> new CaptureWorkflowService(repo)
                .startRun(UUID.randomUUID(), "key", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void startRunReturnsExistingRun() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        final CaptureWorkflow w = sample(id, 1, 1);
        when(repo.findById(id)).thenReturn(Optional.of(w));
        final CaptureWorkflowRun existing = new CaptureWorkflowRun(UUID.randomUUID(),
                id, 1, "key", w.steps().get(0).stepId(),
                CaptureWorkflowRun.State.OPEN, NOW, NOW, null);
        when(repo.findRunByKey(id, 1, "key")).thenReturn(Optional.of(existing));
        assertThat(new CaptureWorkflowService(repo).startRun(id, "key", UUID.randomUUID()))
                .isSameAs(existing);
    }

    @Test
    void startRunCreatesFreshRun() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        final CaptureWorkflow w = sample(id, 1, 2);
        when(repo.findById(id)).thenReturn(Optional.of(w));
        when(repo.findRunByKey(any(), any(Integer.class), any())).thenReturn(Optional.empty());
        when(repo.insertRun(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflowRun run = new CaptureWorkflowService(repo)
                .startRun(id, "ou-1/202604", UUID.randomUUID());
        assertThat(run.state()).isEqualTo(CaptureWorkflowRun.State.OPEN);
        assertThat(run.currentStepId()).isEqualTo(w.steps().get(0).stepId());
        verify(repo).insertRun(any(CaptureWorkflowRun.class));
    }

    @Test
    void startRunHandlesEmptyStepList() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(sample(id, 1, 0)));
        when(repo.findRunByKey(any(), any(Integer.class), any())).thenReturn(Optional.empty());
        when(repo.insertRun(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflowRun run = new CaptureWorkflowService(repo)
                .startRun(id, "key", UUID.randomUUID());
        assertThat(run.currentStepId()).isNull();
    }

    @Test
    void advanceRunStateCompletesWhenAllStepsContributed() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID wfId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, wfId, 1, "k", null, CaptureWorkflowRun.State.AWAITING,
                NOW, NOW, null)));
        when(repo.findById(wfId)).thenReturn(Optional.of(sample(wfId, 1, 2)));
        when(repo.countContributions(runId)).thenReturn(2);
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isTrue();
        verify(repo).updateRunState(eq(runId),
                eq(CaptureWorkflowRun.State.COMPLETED), any());
    }

    @Test
    void advanceRunStateMovesOpenToAwaitingOnFirstContribution() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID wfId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, wfId, 1, "k", null, CaptureWorkflowRun.State.OPEN,
                NOW, NOW, null)));
        when(repo.findById(wfId)).thenReturn(Optional.of(sample(wfId, 1, 2)));
        when(repo.countContributions(runId)).thenReturn(1);
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isFalse();
        verify(repo).updateRunState(eq(runId),
                eq(CaptureWorkflowRun.State.AWAITING), any());
    }

    @Test
    void advanceRunStateIsIdempotentOnCompleted() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, UUID.randomUUID(), 1, "k", null,
                CaptureWorkflowRun.State.COMPLETED, NOW, NOW, null)));
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isFalse();
        verify(repo, org.mockito.Mockito.never()).updateRunState(any(), any(), any());
    }

    @Test
    void advanceRunStateIsIdempotentOnRejected() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, UUID.randomUUID(), 1, "k", null,
                CaptureWorkflowRun.State.REJECTED, NOW, NOW, null)));
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isFalse();
        verify(repo, org.mockito.Mockito.never()).updateRunState(any(), any(), any());
    }

    @Test
    void advanceRunStateMissingRunReturnsFalse() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findRun(any())).thenReturn(Optional.empty());
        assertThat(new CaptureWorkflowService(repo).advanceRunState(UUID.randomUUID()))
                .isFalse();
    }

    @Test
    void advanceRunStateMissingWorkflowReturnsFalse() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, UUID.randomUUID(), 1, "k", null, CaptureWorkflowRun.State.OPEN,
                NOW, NOW, null)));
        when(repo.findById(any())).thenReturn(Optional.empty());
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isFalse();
    }

    @Test
    void advanceRunStateNoOpWhenNoContributions() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final UUID wfId = UUID.randomUUID();
        final UUID runId = UUID.randomUUID();
        when(repo.findRun(runId)).thenReturn(Optional.of(new CaptureWorkflowRun(
                runId, wfId, 1, "k", null, CaptureWorkflowRun.State.OPEN,
                NOW, NOW, null)));
        when(repo.findById(wfId)).thenReturn(Optional.of(sample(wfId, 1, 2)));
        when(repo.countContributions(runId)).thenReturn(0);
        assertThat(new CaptureWorkflowService(repo).advanceRunState(runId)).isFalse();
        verify(repo, org.mockito.Mockito.never()).updateRunState(any(), any(), any());
    }

    @Test
    void runsDelegates() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findRuns(any(UUID.class))).thenReturn(List.of());
        assertThat(new CaptureWorkflowService(repo).runs(UUID.randomUUID())).isEmpty();
    }

    @Test
    void saveRejectsNonApprovedOwnerDeviceWhenDeviceRepoWired() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final ug.ac.mak.der.management.devices.EdgeDeviceRepository deviceRepo =
                mock(ug.ac.mak.der.management.devices.EdgeDeviceRepository.class);
        final UUID pendingId = UUID.randomUUID();
        when(deviceRepo.findById(pendingId)).thenReturn(Optional.of(
                new ug.ac.mak.der.management.devices.EdgeDevice(pendingId, null, "h", NOW, null, null, null,
                        "ua", null,
                        ug.ac.mak.der.management.devices.EdgeDevice.Status.PENDING,
                        "Kiosk P",
                        ug.ac.mak.der.management.devices.EdgeDevice.FormFactor.MOBILE, null)));
        final UUID wfId = UUID.randomUUID();
        final CaptureWorkflow incoming = new CaptureWorkflow(wfId, "wf",
                CaptureWorkflow.BindingKind.DATA_SET, "ds1", true, 1, NOW, NOW, null,
                List.of(new CaptureWorkflowStep(UUID.randomUUID(), wfId, 0, "s0",
                        CaptureWorkflowStep.OwnerRole.OPERATOR, pendingId,
                        CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                        CaptureWorkflowStep.SectionKind.AD_HOC, null)),
                List.of(),
                false, null);
        final CaptureWorkflowService svc = new CaptureWorkflowService(repo, null, deviceRepo);
        assertThatThrownBy(() -> svc.save(incoming, UUID.randomUUID()))
                .isInstanceOf(InvalidDeviceAssignmentException.class)
                .satisfies(ex -> assertThat(
                        ((InvalidDeviceAssignmentException) ex).offendingDeviceIds())
                        .containsExactly(pendingId));
        verify(repo, org.mockito.Mockito.never()).upsert(any());
    }

    @Test
    void saveAcceptsApprovedOwnerDeviceAndDefaultDevice() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final ug.ac.mak.der.management.devices.EdgeDeviceRepository deviceRepo =
                mock(ug.ac.mak.der.management.devices.EdgeDeviceRepository.class);
        final UUID approvedId = UUID.randomUUID();
        when(deviceRepo.findById(approvedId)).thenReturn(Optional.of(
                new ug.ac.mak.der.management.devices.EdgeDevice(approvedId, null, "h", NOW, null, NOW, NOW,
                        "ua", null,
                        ug.ac.mak.der.management.devices.EdgeDevice.Status.APPROVED,
                        "Kiosk A",
                        ug.ac.mak.der.management.devices.EdgeDevice.FormFactor.TABLET, null)));
        when(repo.findById(any())).thenReturn(Optional.empty());
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final UUID wfId = UUID.randomUUID();
        final CaptureWorkflow incoming = new CaptureWorkflow(wfId, "wf",
                CaptureWorkflow.BindingKind.DATA_SET, "ds1", true, 1, NOW, NOW, null,
                List.of(new CaptureWorkflowStep(UUID.randomUUID(), wfId, 0, "s0",
                        CaptureWorkflowStep.OwnerRole.OPERATOR, approvedId,
                        CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                        CaptureWorkflowStep.SectionKind.AD_HOC, null)),
                List.of(),
                false, approvedId);
        new CaptureWorkflowService(repo, null, deviceRepo).save(incoming, UUID.randomUUID());
        verify(repo).upsert(any());
    }

    @Test
    void saveRejectsNonApprovedPerFieldOwnerDevice() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final ug.ac.mak.der.management.devices.EdgeDeviceRepository deviceRepo =
                mock(ug.ac.mak.der.management.devices.EdgeDeviceRepository.class);
        final UUID revokedId = UUID.randomUUID();
        when(deviceRepo.findById(revokedId)).thenReturn(Optional.of(
                new ug.ac.mak.der.management.devices.EdgeDevice(revokedId, null, "h", NOW, null, null, null,
                        "ua", null,
                        ug.ac.mak.der.management.devices.EdgeDevice.Status.REVOKED,
                        "Kiosk R",
                        ug.ac.mak.der.management.devices.EdgeDevice.FormFactor.MOBILE, null)));
        final UUID wfId = UUID.randomUUID();
        final UUID stepId = UUID.randomUUID();
        final CaptureWorkflow incoming = new CaptureWorkflow(wfId, "wf",
                CaptureWorkflow.BindingKind.DATA_SET, "ds1", true, 1, NOW, NOW, null,
                List.of(new CaptureWorkflowStep(stepId, wfId, 0, "s0",
                        CaptureWorkflowStep.OwnerRole.OPERATOR, null,
                        CaptureWorkflowStep.StepKind.CAPTURE,
                        List.of(new CaptureWorkflowField(stepId, "de-1",
                                CaptureWorkflowField.Requirement.REQUIRED,
                                null, revokedId)),
                        CaptureWorkflowStep.SectionKind.AD_HOC, null)),
                List.of(),
                false, null);
        assertThatThrownBy(() -> new CaptureWorkflowService(repo, null, deviceRepo)
                .save(incoming, UUID.randomUUID()))
                .isInstanceOf(InvalidDeviceAssignmentException.class);
    }

    @Test
    void saveSkipsDeviceInvariantWhenRepoNotWired() {
        /* Legacy ctor keeps working so service tests that don't care about
         * device state don't have to grow a mock. */
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findById(any())).thenReturn(Optional.empty());
        when(repo.upsert(any())).thenAnswer(inv -> inv.getArgument(0));
        final CaptureWorkflow w = sample(UUID.randomUUID(), 1, 1);
        new CaptureWorkflowService(repo).save(w, UUID.randomUUID());
        verify(repo).upsert(any());
    }

    @Test
    void reassignRunOwnerSwapsStepOwnerAndClearsBlocking() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final ug.ac.mak.der.management.devices.EdgeDeviceRepository deviceRepo =
                mock(ug.ac.mak.der.management.devices.EdgeDeviceRepository.class);
        final UUID approvedId = UUID.randomUUID();
        when(deviceRepo.findById(approvedId)).thenReturn(Optional.of(
                new ug.ac.mak.der.management.devices.EdgeDevice(approvedId, null, "h", NOW, null, NOW, NOW,
                        "ua", null,
                        ug.ac.mak.der.management.devices.EdgeDevice.Status.APPROVED,
                        "Backup kiosk",
                        ug.ac.mak.der.management.devices.EdgeDevice.FormFactor.TABLET, null)));
        final UUID runId = UUID.randomUUID();
        final UUID stepId = UUID.randomUUID();
        final CaptureWorkflowRun run = new CaptureWorkflowRun(runId, UUID.randomUUID(),
                1, "bk", stepId, CaptureWorkflowRun.State.AWAITING,
                NOW, NOW, null, null, null, "DEVICE_REVOKED");
        when(repo.findRun(runId)).thenReturn(Optional.of(run));
        new CaptureWorkflowService(repo, null, deviceRepo)
                .reassignRunOwner(runId, approvedId);
        verify(repo).updateStepOwnerDevice(eq(stepId), eq(approvedId));
        verify(repo).clearRunBlockingReason(eq(runId), any());
    }

    @Test
    void reassignRunOwnerRejectsNonApprovedDevice() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final ug.ac.mak.der.management.devices.EdgeDeviceRepository deviceRepo =
                mock(ug.ac.mak.der.management.devices.EdgeDeviceRepository.class);
        final UUID pendingId = UUID.randomUUID();
        when(deviceRepo.findById(pendingId)).thenReturn(Optional.of(
                new ug.ac.mak.der.management.devices.EdgeDevice(pendingId, null, "h", NOW, null, null, null,
                        "ua", null,
                        ug.ac.mak.der.management.devices.EdgeDevice.Status.PENDING,
                        "Kiosk P",
                        ug.ac.mak.der.management.devices.EdgeDevice.FormFactor.MOBILE, null)));
        final UUID runId = UUID.randomUUID();
        final CaptureWorkflowRun run = new CaptureWorkflowRun(runId, UUID.randomUUID(),
                1, "bk", UUID.randomUUID(), CaptureWorkflowRun.State.AWAITING,
                NOW, NOW, null);
        when(repo.findRun(runId)).thenReturn(Optional.of(run));
        assertThatThrownBy(() -> new CaptureWorkflowService(repo, null, deviceRepo)
                .reassignRunOwner(runId, pendingId))
                .isInstanceOf(InvalidDeviceAssignmentException.class);
        verify(repo, org.mockito.Mockito.never()).updateStepOwnerDevice(any(), any());
    }

    @Test
    void reassignRunOwnerThrowsWhenRunMissing() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.findRun(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> new CaptureWorkflowService(repo)
                .reassignRunOwner(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shapeChangedDetectsOwnerRoleAndFieldCount() {
        final UUID id = UUID.randomUUID();
        final CaptureWorkflow a = sample(id, 1, 1);
        final CaptureWorkflow b = new CaptureWorkflow(id, "wf",
                CaptureWorkflow.BindingKind.DATA_SET, "ds1", true, 1, NOW, NOW, null,
                List.of(new CaptureWorkflowStep(a.steps().get(0).stepId(), id, 0, "s0",
                        CaptureWorkflowStep.OwnerRole.REVIEWER, null,
                        CaptureWorkflowStep.StepKind.CAPTURE, List.of(),
                        CaptureWorkflowStep.SectionKind.AD_HOC, null)),
                List.of(),
                false, null);
        assertThat(CaptureWorkflowService.shapeChanged(a, b)).isTrue();
    }
}
