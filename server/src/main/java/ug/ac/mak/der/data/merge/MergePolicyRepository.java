package ug.ac.mak.der.data.merge;

import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * ADR-0042 Phase A -- read/write over {@code der.merge_policy}.
 *
 * <p>Phase A behaviour: seeded in V139 with every known
 * {@link ug.ac.mak.der.data.aggregate.OperationJournalEntry.EntityType}
 * defaulting to {@link MergePolicyClass#MANUAL}. The repository
 * exposes list + find + upsert so the admin UI (future Phase E) can
 * render + mutate the table, and so Phase B's
 * {@link ug.ac.mak.der.network.peer.PeerOperationsController} merge
 * dispatch can look up the class for a given entity type.</p>
 */
@Repository
public class MergePolicyRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public MergePolicyRepository(final JdbcTemplate jdbc, final ObjectMapper mapper) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public List<MergePolicy> listAll() {
        return jdbc.query(
                "SELECT entity_type, merge_class, applies_filter, "
                        + "updated_at, updated_by "
                        + "FROM der.merge_policy ORDER BY entity_type",
                rowMapper());
    }

    public Optional<MergePolicy> find(final String entityType) {
        if (entityType == null || entityType.isBlank()) {
            return Optional.empty();
        }
        final List<MergePolicy> rows = jdbc.query(
                "SELECT entity_type, merge_class, applies_filter, "
                        + "updated_at, updated_by "
                        + "FROM der.merge_policy WHERE entity_type = ?",
                rowMapper(), entityType);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** Resolve the merge class for an entity type; falls back to
     *  {@link MergePolicyClass#MANUAL} when no row exists (safe
     *  default -- current behaviour before Phase B wires dispatch). */
    public MergePolicyClass classFor(final String entityType) {
        return find(entityType).map(MergePolicy::mergeClass).orElse(MergePolicyClass.MANUAL);
    }

    /**
     * Admin override path (Phase E will hit this). Upserts the row,
     * bumping {@code updated_at} + {@code updated_by}. Returns the
     * fresh snapshot.
     */
    public MergePolicy upsert(final String entityType,
                                final MergePolicyClass mergeClass,
                                final Map<String, Object> appliesFilter,
                                final UUID updatedBy) {
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(mergeClass, "mergeClass");
        final String filterJson = serialise(appliesFilter);
        jdbc.update(
                "INSERT INTO der.merge_policy "
                        + "(entity_type, merge_class, applies_filter, updated_at, updated_by) "
                        + "VALUES (?, ?, ?::jsonb, now(), ?) "
                        + "ON CONFLICT (entity_type) DO UPDATE SET "
                        + "    merge_class    = EXCLUDED.merge_class, "
                        + "    applies_filter = EXCLUDED.applies_filter, "
                        + "    updated_at     = now(), "
                        + "    updated_by     = EXCLUDED.updated_by",
                entityType, mergeClass.name(), filterJson, updatedBy);
        return find(entityType).orElseThrow(() ->
                new IllegalStateException("upserted row disappeared: " + entityType));
    }

    private RowMapper<MergePolicy> rowMapper() {
        return (rs, n) -> new MergePolicy(
                rs.getString("entity_type"),
                MergePolicyClass.valueOf(rs.getString("merge_class")),
                parse(rs.getString("applies_filter")),
                rs.getTimestamp("updated_at").toInstant(),
                readUuid(rs));
    }

    private static UUID readUuid(final ResultSet rs) throws java.sql.SQLException {
        final Object obj = rs.getObject("updated_by");
        return obj == null ? null : (UUID) obj;
    }

    private String serialise(final Map<String, Object> filter) {
        if (filter == null || filter.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(filter);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("merge_policy.applies_filter must serialise to JSON", ex);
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
}
