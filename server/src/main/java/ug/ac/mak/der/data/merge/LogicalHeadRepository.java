package ug.ac.mak.der.data.merge;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * ADR-0042 Phase B -- read/write over {@code der.logical_head}.
 *
 * <p>One row per distinct logical key. Tracks the current LWW winner
 * so {@link MergeDispatcher} can decide whether an incoming operation
 * displaces the existing head or gets discarded.</p>
 */
@Repository
public class LogicalHeadRepository {

    private final JdbcTemplate jdbc;

    public LogicalHeadRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public Optional<Head> find(final String logicalKey) {
        if (logicalKey == null || logicalKey.isBlank()) {
            return Optional.empty();
        }
        final List<Head> rows = jdbc.query(
                "SELECT logical_key, operation_id, entity_type, "
                        + "client_timestamp, updated_at "
                        + "FROM der.logical_head WHERE logical_key = ?",
                (rs, n) -> new Head(
                        rs.getString("logical_key"),
                        (UUID) rs.getObject("operation_id"),
                        rs.getString("entity_type"),
                        rs.getTimestamp("client_timestamp").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                logicalKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Upsert the head for a logical key. Used when an incoming LWW
     * operation displaces an existing head OR establishes the first
     * head. Caller is expected to have already compared timestamps
     * and decided this operation wins; no additional check here.
     */
    public void upsert(final String logicalKey,
                         final UUID operationId,
                         final String entityType,
                         final Instant clientTimestamp) {
        Objects.requireNonNull(logicalKey, "logicalKey");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(clientTimestamp, "clientTimestamp");
        jdbc.update(
                "INSERT INTO der.logical_head "
                        + "(logical_key, operation_id, entity_type, client_timestamp, updated_at) "
                        + "VALUES (?, ?, ?, ?, now()) "
                        + "ON CONFLICT (logical_key) DO UPDATE SET "
                        + "    operation_id     = EXCLUDED.operation_id, "
                        + "    entity_type      = EXCLUDED.entity_type, "
                        + "    client_timestamp = EXCLUDED.client_timestamp, "
                        + "    updated_at       = now()",
                logicalKey, operationId, entityType, Timestamp.from(clientTimestamp));
    }

    public record Head(
            String logicalKey,
            UUID operationId,
            String entityType,
            Instant clientTimestamp,
            Instant updatedAt) { }
}
