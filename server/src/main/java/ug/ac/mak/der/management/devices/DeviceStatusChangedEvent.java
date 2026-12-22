package ug.ac.mak.der.management.devices;

import java.util.Objects;
import java.util.UUID;

/** Fired by {@link DeviceService} after a status transition
 *  (approve/suspend/revoke) persists. Subscribers react to specific
 *  from→to pairs:
 *   • {@code *→REVOKED}: WorkflowAssignmentReconciler flags runs owned
 *     by the revoked device as blocked;
 *   • {@code REVOKED/SUSPENDED→APPROVED}: same reconciler clears any
 *     DEVICE_REVOKED blocking reason the device had caused. */
public record DeviceStatusChangedEvent(
        UUID deviceId,
        EdgeDevice.Status fromStatus,
        EdgeDevice.Status toStatus,
        UUID actor) {

    public DeviceStatusChangedEvent {
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(toStatus, "toStatus");
    }
}
