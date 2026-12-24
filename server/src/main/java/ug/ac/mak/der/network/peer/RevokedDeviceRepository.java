package ug.ac.mak.der.network.peer;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Post-Phase-6 P2P hardening -- explicit device-revocation list.
 *
 * <p>Any peer operation whose carrier or originator deviceId appears in
 * this table is rejected by {@link PeerOperationsController} before the
 * operation touches the journal. Separate table (rather than a column
 * on {@code network_peer}) because peer operations identify devices by
 * opaque deviceId strings that may not have a matching network_peer
 * row (mobile clients, browser-shell sessions).</p>
 */
@Repository
public class RevokedDeviceRepository {

    private final JdbcTemplate jdbc;

    public RevokedDeviceRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public boolean revoke(final String deviceId, final UUID revokedBy, final String reason) {
        if (deviceId == null || deviceId.isBlank()) {
            return false;
        }
        final int n = jdbc.update(
                "INSERT INTO der.revoked_device (device_id, revoked_by, reason) "
                        + "VALUES (?, ?, ?) "
                        + "ON CONFLICT (device_id) DO NOTHING",
                deviceId, revokedBy, reason);
        return n > 0;
    }

    public boolean isRevoked(final String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return false;
        }
        final Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM der.revoked_device WHERE device_id = ?",
                Integer.class, deviceId);
        return n != null && n > 0;
    }

    /** Lift a revocation. Returns {@code true} when a row was removed. */
    public boolean unrevoke(final String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return false;
        }
        final int n = jdbc.update(
                "DELETE FROM der.revoked_device WHERE device_id = ?",
                deviceId);
        return n > 0;
    }

    public List<Row> listAll() {
        return jdbc.query(
                "SELECT device_id, revoked_at, revoked_by, reason "
                        + "FROM der.revoked_device ORDER BY revoked_at DESC",
                (rs, n) -> new Row(
                        rs.getString(1),
                        rs.getTimestamp(2).toInstant(),
                        (UUID) rs.getObject(3),
                        rs.getString(4)));
    }

    public Optional<Row> find(final String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return Optional.empty();
        }
        final var rows = jdbc.query(
                "SELECT device_id, revoked_at, revoked_by, reason "
                        + "FROM der.revoked_device WHERE device_id = ?",
                (rs, n) -> new Row(
                        rs.getString(1),
                        rs.getTimestamp(2).toInstant(),
                        (UUID) rs.getObject(3),
                        rs.getString(4)),
                deviceId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public record Row(String deviceId, Instant revokedAt, UUID revokedBy, String reason) { }
}
