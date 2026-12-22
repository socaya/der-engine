package ug.ac.mak.der.workflow;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ug.ac.mak.der.management.devices.DeviceStatusChangedEvent;
import ug.ac.mak.der.management.devices.EdgeDevice;

class WorkflowAssignmentReconcilerTest {

    private final Instant NOW = Instant.parse("2026-12-16T00:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void revokedTransitionMarksOwnedRunsAsDeviceRevoked() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.markRunsBlockedForDevice(any(), any(), any())).thenReturn(3);
        final WorkflowAssignmentReconciler reconciler =
                new WorkflowAssignmentReconciler(repo, clock);
        final UUID deviceId = UUID.randomUUID();
        reconciler.onDeviceStatusChanged(new DeviceStatusChangedEvent(
                deviceId, EdgeDevice.Status.APPROVED, EdgeDevice.Status.REVOKED, null));
        verify(repo).markRunsBlockedForDevice(
                eq(deviceId),
                eq(WorkflowAssignmentReconciler.REASON_DEVICE_REVOKED),
                eq(NOW));
    }

    @Test
    void approvedTransitionClearsDeviceRevokedBlockingReason() {
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        when(repo.clearBlockingReasonForDevice(any(), any(), any())).thenReturn(1);
        final WorkflowAssignmentReconciler reconciler =
                new WorkflowAssignmentReconciler(repo, clock);
        final UUID deviceId = UUID.randomUUID();
        reconciler.onDeviceStatusChanged(new DeviceStatusChangedEvent(
                deviceId, EdgeDevice.Status.REVOKED, EdgeDevice.Status.APPROVED, null));
        verify(repo).clearBlockingReasonForDevice(
                eq(deviceId),
                eq(WorkflowAssignmentReconciler.REASON_DEVICE_REVOKED),
                eq(NOW));
    }

    @Test
    void suspendedTransitionDoesNotTouchRuns() {
        /* Suspension is informational only (per the workflow-UI plan §4
         * risks); only REVOKED actually blocks. */
        final CaptureWorkflowRepository repo = mock(CaptureWorkflowRepository.class);
        final WorkflowAssignmentReconciler reconciler =
                new WorkflowAssignmentReconciler(repo, clock);
        reconciler.onDeviceStatusChanged(new DeviceStatusChangedEvent(
                UUID.randomUUID(), EdgeDevice.Status.APPROVED,
                EdgeDevice.Status.SUSPENDED, null));
        verify(repo, never()).markRunsBlockedForDevice(any(), any(), any());
        verify(repo, never()).clearBlockingReasonForDevice(any(), any(), any());
    }
}
