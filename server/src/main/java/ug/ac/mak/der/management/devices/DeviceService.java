package ug.ac.mak.der.management.devices;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.security.PasswordHasher;

/** Enrol / approve / heartbeat / revoke for the device fleet. ADR-0019. */
@Service
@ConditionalOnBean(EdgeDeviceRepository.class)
public class DeviceService {

    private final EdgeDeviceRepository repo;
    private final PasswordHasher hasher;
    /** Nullable: when Spring wires it, status transitions fire
     *  {@link DeviceStatusChangedEvent}; tests that construct the
     *  service directly leave this null to stay offline. */
    private final ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired
    public DeviceService(final EdgeDeviceRepository repo, final PasswordHasher hasher,
                          final ApplicationEventPublisher events) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.events = events;
    }

    /** Legacy ctor for tests that predate the event stream. */
    public DeviceService(final EdgeDeviceRepository repo, final PasswordHasher hasher) {
        this(repo, hasher, null);
    }

    public List<EdgeDevice> list() {
        return repo.findAll();
    }

    public Optional<EdgeDevice> get(final UUID deviceId) {
        return repo.findById(deviceId);
    }

    /**
     * Enrols or re-registers a device. Returns {@link EnrolResult} with
     * the row + a one-shot enrolment token the caller stores locally.
     * The server only persists the Argon2id hash of the token.
     */
    public EnrolResult enrol(final UUID deviceId, final UUID actingUser,
                               final String userAgent) {
        Objects.requireNonNull(deviceId, "deviceId");
        final String token = UUID.randomUUID().toString() + "-"
                + UUID.randomUUID().toString();
        final String tokenHash = hasher.hash(token);
        final EdgeDevice row = repo.upsertEnrol(deviceId, actingUser, userAgent, tokenHash);
        return new EnrolResult(row, token);
    }

    public Outcome approve(final UUID deviceId, final UUID actor) {
        return transition(deviceId, EdgeDevice.Status.APPROVED, actor,
                EnumAllowed.ANY_EXCEPT_REVOKED);
    }

    public Outcome suspend(final UUID deviceId, final UUID actor) {
        return transition(deviceId, EdgeDevice.Status.SUSPENDED, actor,
                EnumAllowed.ANY_EXCEPT_REVOKED);
    }

    public Outcome revoke(final UUID deviceId, final UUID actor) {
        return transition(deviceId, EdgeDevice.Status.REVOKED, actor,
                EnumAllowed.ANY);
    }

    public HeartbeatOutcome heartbeat(final UUID deviceId) {
        return heartbeat(deviceId, null, null);
    }

    public HeartbeatOutcome heartbeat(final UUID deviceId, final String clientIp) {
        return heartbeat(deviceId, clientIp, null);
    }

    public HeartbeatOutcome heartbeat(final UUID deviceId, final String clientIp,
                                         final String autoLabel) {
        final Optional<EdgeDevice> d = repo.findById(deviceId);
        if (d.isEmpty()) {
            return HeartbeatOutcome.NOT_FOUND;
        }
        if (d.get().status() == EdgeDevice.Status.REVOKED) {
            return HeartbeatOutcome.REVOKED;
        }
        repo.heartbeat(deviceId, clientIp, autoLabel);
        return HeartbeatOutcome.OK;
    }

    public int delete(final UUID deviceId) {
        return repo.delete(deviceId);
    }

    /** PR-D2: admin-initiated unlock reset. Stamps
     *  {@code unlock_reset_at = now()} so the handheld's next poll
     *  picks up the fresh timestamp and clears its local PIN
     *  lockout. Does not change device status. */
    public Outcome resetUnlock(final UUID deviceId, final UUID actor) {
        if (repo.findById(deviceId).isEmpty()) {
            return Outcome.NOT_FOUND;
        }
        repo.resetUnlock(deviceId);
        return Outcome.OK;
    }

    /** V043 — operator renames the device + updates its form factor. */
    public Outcome renameProfile(final UUID deviceId, final String displayName,
                                  final EdgeDevice.FormFactor formFactor) {
        if (repo.findById(deviceId).isEmpty()) {
            return Outcome.NOT_FOUND;
        }
        final String trimmed = displayName == null ? null : displayName.trim();
        repo.updateProfile(deviceId,
                (trimmed == null || trimmed.isEmpty()) ? null : trimmed,
                formFactor);
        return Outcome.OK;
    }

    private Outcome transition(final UUID deviceId, final EdgeDevice.Status next,
                                 final UUID actor, final EnumAllowed allowed) {
        final Optional<EdgeDevice> d = repo.findById(deviceId);
        if (d.isEmpty()) {
            return Outcome.NOT_FOUND;
        }
        final EdgeDevice.Status prev = d.get().status();
        if (allowed == EnumAllowed.ANY_EXCEPT_REVOKED
                && prev == EdgeDevice.Status.REVOKED) {
            return Outcome.REVOKED_IS_TERMINAL;
        }
        final int rows = repo.updateStatus(deviceId, next, actor);
        if (rows == 0) {
            return Outcome.NOT_FOUND;
        }
        if (events != null && prev != next) {
            events.publishEvent(new DeviceStatusChangedEvent(deviceId, prev, next, actor));
        }
        return Outcome.OK;
    }

    public record EnrolResult(EdgeDevice device, String enrolmentToken) { }

    public enum Outcome { OK, NOT_FOUND, REVOKED_IS_TERMINAL }

    public enum HeartbeatOutcome { OK, NOT_FOUND, REVOKED }

    private enum EnumAllowed { ANY, ANY_EXCEPT_REVOKED }
}
