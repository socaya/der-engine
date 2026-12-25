package ug.ac.mak.der.data.merge;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * ADR-0042 Phase C -- read/write over {@code der.merge_provenance}.
 *
 * <p>One row per source operation that contributed to a merged
 * logical key. Lets the admin UI "merged from" drawer render the
 * full contributor list (device, carrier, timestamp, value) for a
 * given summed aggregate, so operators can still trace a flagged
 * total back to individual peer deliveries.</p>
 */
@Repository
public class MergeProvenanceRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public MergeProvenanceRepository(final JdbcTemplate jdbc, final ObjectMapper mapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public void record(final UUID mergedOperationId,
                         final UUID sourceOperationId,
                         final Map<String, Object> contribution,
                         final Instant mergedAt) {
        Objects.requireNonNull(mergedOperationId, "mergedOperationId");
        Objects.requireNonNull(sourceOperationId, "sourceOperationId");
        jdbc.update(
                "INSERT INTO der.merge_provenance "
                        + "(merged_operation_id, source_operation_id, contribution_json, merged_at) "
                        + "VALUES (?, ?, ?::jsonb, ?) "
                        + "ON CONFLICT (merged_operation_id, source_operation_id) DO NOTHING",
                mergedOperationId, sourceOperationId,
                serialise(contribution),
                Timestamp.from(mergedAt == null ? Instant.now() : mergedAt));
    }

    public List<Row> contributors(final UUID mergedOperationId) {
        if (mergedOperationId == null) {
            return List.of();
        }
        return jdbc.query(
                "SELECT merged_operation_id, source_operation_id, "
                        + "contribution_json::text AS contribution_json, merged_at "
                        + "FROM der.merge_provenance "
                        + "WHERE merged_operation_id = ? "
                        + "ORDER BY merged_at ASC",
                (rs, n) -> new Row(
                        (UUID) rs.getObject("merged_operation_id"),
                        (UUID) rs.getObject("source_operation_id"),
                        parse(rs.getString("contribution_json")),
                        rs.getTimestamp("merged_at").toInstant()),
                mergedOperationId);
    }

    private String serialise(final Map<String, Object> contribution) {
        if (contribution == null || contribution.isEmpty()) {
            return "{}";
        }
        try {
            return mapper.writeValueAsString(contribution);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(final String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(raw, Map.class);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    public record Row(
            UUID mergedOperationId,
            UUID sourceOperationId,
            Map<String, Object> contribution,
            Instant mergedAt) { }
}
