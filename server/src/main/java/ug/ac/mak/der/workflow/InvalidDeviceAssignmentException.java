package ug.ac.mak.der.workflow;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Thrown by {@link CaptureWorkflowService#save} when a workflow has an
 *  owner device assignment that points at a non-APPROVED device
 *  (missing, PENDING, SUSPENDED or REVOKED).
 *
 *  <p>Carries the list of offending device ids so the HTTP layer can
 *  surface them back to the UI for inline reassignment. The web layer
 *  maps this to HTTP 422 with code {@code INVALID_DEVICE_ASSIGNMENT}. */
public final class InvalidDeviceAssignmentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final List<UUID> offendingDeviceIds;

    public InvalidDeviceAssignmentException(final String message,
                                              final List<UUID> offendingDeviceIds) {
        super(Objects.requireNonNull(message, "message"));
        this.offendingDeviceIds = List.copyOf(
                Objects.requireNonNull(offendingDeviceIds, "offendingDeviceIds"));
    }

    public List<UUID> offendingDeviceIds() {
        return offendingDeviceIds;
    }
}
