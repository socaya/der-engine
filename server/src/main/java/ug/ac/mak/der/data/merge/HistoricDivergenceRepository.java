package ug.ac.mak.der.data.merge;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * ADR-0042 Phase B -- read/write over {@code der.historic_divergence}.
 *
 * <p>One row per LWW loser. Written when a newer operation displaces
 * an existing head so the audit chain can still answer "where did
 * this earlier edit go?" even when the UI no longer surfaces it as
 * the current value.</p>
 */
@Repository
public class HistoricDivergenceRepository {

    private final JdbcTemplate jdbc;

    public HistoricDivergenceRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public void recordDisplacement(final String logicalKey,
                                     final UUID displacedOperationId,
                                     final UUID displacedByOperationId,
                                     final Instant displacedAt) {
        Objects.requireNonNull(logicalKey, "logicalKey");
        Objects.requireNonNull(displacedOperationId, "displacedOperationId");
        Objects.requireNonNull(displacedByOperationId, "displacedByOperationId");
        jdbc.update(
                "INSERT INTO der.historic_divergence "
                        + "(logical_key, operation_id, displaced_at, displaced_by_operation_id) "
                        + "VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT (logical_key, operation_id) DO NOTHING",
                logicalKey,
                displacedOperationId,
                Timestamp.from(displacedAt == null ? Instant.now() : displacedAt),
                displacedByOperationId);
    }

    public List<Row> history(final String logicalKey) {
        if (logicalKey == null || logicalKey.isBlank()) {
            return List.of();
        }
        return jdbc.query(
                "SELECT logical_key, operation_id, displaced_at, displaced_by_operation_id "
                        + "FROM der.historic_divergence "
                        + "WHERE logical_key = ? ORDER BY displaced_at DESC",
                (rs, n) -> new Row(
                        rs.getString("logical_key"),
                        (UUID) rs.getObject("operation_id"),
                        rs.getTimestamp("displaced_at").toInstant(),
                        (UUID) rs.getObject("displaced_by_operation_id")),
                logicalKey);
    }

    public record Row(
            String logicalKey,
            UUID operationId,
            Instant displacedAt,
            UUID displacedByOperationId) { }
}
