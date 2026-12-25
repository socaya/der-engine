package ug.ac.mak.der.data.merge;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * ADR-0042 Phase C -- read/write over {@code der.commutative_head}.
 *
 * <p>One row per distinct logical key for COMMUTATIVE-classified
 * entity types. Tracks the running numeric total + how many
 * operations have contributed. Combined with {@code merge_provenance}
 * this gives the admin UI "merged from N devices" drawer.</p>
 */
@Repository
public class CommutativeHeadRepository {

    private final JdbcTemplate jdbc;

    public CommutativeHeadRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public Optional<Head> find(final String logicalKey) {
        if (logicalKey == null || logicalKey.isBlank()) {
            return Optional.empty();
        }
        final List<Head> rows = jdbc.query(
                "SELECT logical_key, entity_type, running_sum, "
                        + "contributor_count, last_operation_id, updated_at "
                        + "FROM der.commutative_head WHERE logical_key = ?",
                (rs, n) -> new Head(
                        rs.getString("logical_key"),
                        rs.getString("entity_type"),
                        rs.getBigDecimal("running_sum"),
                        rs.getInt("contributor_count"),
                        (UUID) rs.getObject("last_operation_id"),
                        rs.getTimestamp("updated_at").toInstant()),
                logicalKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Fold a contribution into the running total. Returns the new
     * running sum + the new contributor count for the audit event.
     */
    public FoldResult fold(final String logicalKey,
                             final String entityType,
                             final BigDecimal contribution,
                             final UUID contributingOperationId) {
        Objects.requireNonNull(logicalKey, "logicalKey");
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(contribution, "contribution");
        Objects.requireNonNull(contributingOperationId, "contributingOperationId");
        jdbc.update(
                "INSERT INTO der.commutative_head "
                        + "(logical_key, entity_type, running_sum, contributor_count, "
                        + " last_operation_id, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?, now()) "
                        + "ON CONFLICT (logical_key) DO UPDATE SET "
                        + "    running_sum       = der.commutative_head.running_sum + EXCLUDED.running_sum, "
                        + "    contributor_count = der.commutative_head.contributor_count + 1, "
                        + "    last_operation_id = EXCLUDED.last_operation_id, "
                        + "    updated_at        = now()",
                logicalKey, entityType, contribution, contributingOperationId);
        return find(logicalKey)
                .map((h) -> new FoldResult(h.runningSum(), h.contributorCount()))
                .orElseThrow(() ->
                        new IllegalStateException("folded row disappeared: " + logicalKey));
    }

    public record Head(
            String logicalKey,
            String entityType,
            BigDecimal runningSum,
            int contributorCount,
            UUID lastOperationId,
            Instant updatedAt) { }

    public record FoldResult(BigDecimal runningSum, int contributorCount) { }
}
