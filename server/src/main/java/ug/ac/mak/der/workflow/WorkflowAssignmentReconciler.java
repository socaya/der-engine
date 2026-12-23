package ug.ac.mak.der.workflow;

import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import ug.ac.mak.der.management.devices.DeviceStatusChangedEvent;
import ug.ac.mak.der.management.devices.EdgeDevice;

/** Workflow-UI step 6: keeps capture_workflow_run in sync with device
 *  approval state. On a {@code *→REVOKED} transition the reconciler
 *  flags every in-flight run whose current step is owned by the revoked
 *  device with {@code blocking_reason = 'DEVICE_REVOKED'}. The admin
 *  UI surfaces a banner + reassign modal on the run-detail screen
 *  (step 7). A matching {@code REVOKED/SUSPENDED → APPROVED} transition
 *  clears the flag so a re-approved device picks up its work again.
 *
 *  <p>Runs are not auto-reassigned — that's a deliberate admin action.
 *  See the workflow-UI plan §4 (revocation side-effects). */
@Component
@ConditionalOnBean(CaptureWorkflowRepository.class)
public class WorkflowAssignmentReconciler {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowAssignmentReconciler.class);
    public static final String REASON_DEVICE_REVOKED = "DEVICE_REVOKED";

    private final CaptureWorkflowRepository repo;
    private final Clock clock;

    @Autowired
    public WorkflowAssignmentReconciler(final CaptureWorkflowRepository repo,
                                          final Clock clock) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public WorkflowAssignmentReconciler(final CaptureWorkflowRepository repo) {
        this(repo, Clock.systemUTC());
    }

    @EventListener
    public void onDeviceStatusChanged(final DeviceStatusChangedEvent ev) {
        if (ev.toStatus() == EdgeDevice.Status.REVOKED) {
            final int marked = repo.markRunsBlockedForDevice(
                    ev.deviceId(), REASON_DEVICE_REVOKED, clock.instant());
            if (marked > 0) {
                LOG.info("reconciler: device {} revoked — {} run(s) flagged DEVICE_REVOKED",
                        ev.deviceId(), marked);
            }
        } else if (ev.toStatus() == EdgeDevice.Status.APPROVED) {
            final int cleared = repo.clearBlockingReasonForDevice(
                    ev.deviceId(), REASON_DEVICE_REVOKED, clock.instant());
            if (cleared > 0) {
                LOG.info("reconciler: device {} re-approved — {} run(s) unblocked",
                        ev.deviceId(), cleared);
            }
        }
    }
}
