package ug.ac.mak.der.data.aggregate;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;

/**
 * JDBC repository for {@code aggregate_data_value}.
 *
 * <p>Writes come exclusively through {@link AggregateDataValueService} which
 * wraps both this call and the matching {@link OperationJournalRepository}
 * insert in a single transaction (FR-09-02 atomic outbox).</p>
 */
@Repository
public class AggregateDataValueRepository {

    private final JdbcTemplate jdbc;
    private AnalyticsWriteEpoch writeEpoch;

    public AggregateDataValueRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Autowired(required = false)
    public void setWriteEpoch(final AnalyticsWriteEpoch writeEpoch) {
        this.writeEpoch = writeEpoch;
    }

    /**
     * Insert a new row OR increment the existing version. Returns the stored
     * {@link AggregateDataValue} with its canonical valueVersion.
     *
     * <p>Uses Postgres {@code ON CONFLICT (compound_key)} so the DB enforces
     * the uniqueness invariant; concurrent commits deterministically produce
     * exactly one row.</p>
     */
    public AggregateDataValue upsert(final AggregateDataValue in) {
        // §2.3.83 — data_set_uid is persisted on both INSERT and
        // UPDATE paths so a re-capture via a different form keeps the
        // most recent originating dataset. When the envelope omits it
        // the column stays null (nothing clobbered).
        // §2.3.85 — workflow_run_id persisted alongside data_set_uid.
        // A null in the UPDATE envelope doesn't clobber a previously
        // set run id (same COALESCE guard as the dataset tag).
        final AggregateDataValue returned = jdbc.queryForObject(
                "INSERT INTO der.aggregate_data_value "
                        + "(value_id, data_element_uid, org_unit_uid, period_iso, "
                        + " category_option_combo_uid, attribute_option_combo_uid, "
                        + " value_text, comment, submitted_by, submitted_at, value_version, "
                        + " data_set_uid, workflow_run_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?) "
                        + "ON CONFLICT (data_element_uid, org_unit_uid, period_iso, "
                        + "              category_option_combo_uid, attribute_option_combo_uid) "
                        + "DO UPDATE SET value_text = EXCLUDED.value_text, "
                        + "              comment = EXCLUDED.comment, "
                        + "              submitted_by = EXCLUDED.submitted_by, "
                        + "              submitted_at = EXCLUDED.submitted_at, "
                        + "              value_version = der.aggregate_data_value.value_version + 1, "
                        + "              data_set_uid = COALESCE(EXCLUDED.data_set_uid, "
                        + "                                       der.aggregate_data_value.data_set_uid), "
                        + "              workflow_run_id = COALESCE(EXCLUDED.workflow_run_id, "
                        + "                                       der.aggregate_data_value.workflow_run_id) "
                        + "RETURNING value_id, data_element_uid, org_unit_uid, period_iso, "
                        + "          category_option_combo_uid, attribute_option_combo_uid, "
                        + "          value_text, comment, submitted_by, submitted_at, "
                        + "          value_version, data_set_uid, workflow_run_id",
                rowMapper(),
                in.valueId(),
                in.dataElementUid(),
                in.orgUnitUid(),
                in.periodIso(),
                in.categoryOptionComboUid(),
                in.attributeOptionComboUid(),
                in.valueText(),
                in.comment(),
                in.submittedBy(),
                Timestamp.from(in.submittedAt()),
                in.dataSetUid(),
                in.workflowRunId()
        );
        if (writeEpoch != null) {
            writeEpoch.bumpAggregate();
        }
        return Objects.requireNonNull(returned, "RETURNING must yield a row");
    }

    public Optional<AggregateDataValue> findById(final UUID valueId) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT value_id, data_element_uid, org_unit_uid, period_iso, "
                            + "category_option_combo_uid, attribute_option_combo_uid, "
                            + "value_text, comment, submitted_by, submitted_at, "
                            + "value_version, data_set_uid, workflow_run_id "
                            + "FROM der.aggregate_data_value WHERE value_id = ?",
                    rowMapper(),
                    valueId
            ));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public boolean existsById(final UUID valueId) {
        final Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM der.aggregate_data_value WHERE value_id = ?",
                Integer.class,
                valueId
        );
        return n != null && n > 0;
    }

    /**
     * Filter by orgUnit and/or period. Any {@code null} parameter is a wildcard.
     * Returns results stable-ordered by submitted-time desc.
     */
    public List<AggregateDataValue> findByFilter(final String orgUnitUid, final String periodIso,
                                                  final int limit) {
        final int capped = Math.max(1, Math.min(limit, 500));
        // §2.3.130 — SELECT must include data_set_uid + workflow_run_id
        // because rowMapper() reads them; earlier revisions omitted both
        // columns and findByFilter threw as soon as any row matched
        // (PSQLException: column data_set_uid not found).
        final StringBuilder sql = new StringBuilder(
                "SELECT value_id, data_element_uid, org_unit_uid, period_iso, "
                        + "category_option_combo_uid, attribute_option_combo_uid, "
                        + "value_text, comment, submitted_by, submitted_at, "
                        + "value_version, data_set_uid, workflow_run_id "
                        + "FROM der.aggregate_data_value WHERE 1=1");
        final List<Object> args = new java.util.ArrayList<>();
        if (orgUnitUid != null && !orgUnitUid.isBlank()) {
            sql.append(" AND org_unit_uid = ?");
            args.add(orgUnitUid);
        }
        if (periodIso != null && !periodIso.isBlank()) {
            sql.append(" AND period_iso = ?");
            args.add(periodIso);
        }
        sql.append(" ORDER BY submitted_at DESC LIMIT ?");
        args.add(capped);
        return jdbc.query(sql.toString(), rowMapper(), args.toArray());
    }

    /**
     * §2.3.125 — look up every row for a form key so the admin can
     * replay an entire aggregate form back into the journal. Uses the
     * full-row mapper so the envelope builder sees dataSetUid and
     * workflowRunId (findByFilter's lean mapper drops those).
     */
    public List<AggregateDataValue> findByForm(final String dataSetUid,
                                                 final String orgUnitUid,
                                                 final String periodIso,
                                                 final String attributeOptionComboUid) {
        return jdbc.query(
                "SELECT value_id, data_element_uid, org_unit_uid, period_iso, "
                        + "category_option_combo_uid, attribute_option_combo_uid, "
                        + "value_text, comment, submitted_by, submitted_at, "
                        + "value_version, data_set_uid, workflow_run_id "
                        + "FROM der.aggregate_data_value "
                        + "WHERE data_set_uid = ? AND org_unit_uid = ? "
                        + "  AND period_iso = ? "
                        + "  AND attribute_option_combo_uid = ? "
                        + "ORDER BY data_element_uid, category_option_combo_uid",
                rowMapper(),
                dataSetUid, orgUnitUid, periodIso, attributeOptionComboUid);
    }

    /**
     * ADR-0034 — look up a local row by its compound-key coordinates
     * so the inbound pull can tell "central's row collides with ours"
     * (merge path) from "central knows a row we don't have yet"
     * (insert path).
     */
    /**
     * Gap-#6 — delete the single row keyed by the DHIS2 dataValue
     * compound key. Returns the row that was deleted (so callers can
     * decide what to put on the journal) or empty when no row matched.
     * The deletion is a hard DELETE: the row disappears from future
     * GETs. Blank-value rows in a dataValueSets import route here per
     * DHIS2 2.44 semantics.
     */
    public Optional<AggregateDataValue> deleteByCompoundKey(
            final String dataElementUid, final String orgUnitUid,
            final String periodIso, final String categoryOptionComboUid,
            final String attributeOptionComboUid) {
        final Optional<AggregateDataValue> existing = findByCompoundKey(
                dataElementUid, orgUnitUid, periodIso,
                categoryOptionComboUid, attributeOptionComboUid);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        final int rows = jdbc.update(
                "DELETE FROM der.aggregate_data_value "
                        + "WHERE data_element_uid = ? AND org_unit_uid = ? "
                        + "  AND period_iso = ? "
                        + "  AND category_option_combo_uid = ? "
                        + "  AND attribute_option_combo_uid = ?",
                dataElementUid, orgUnitUid, periodIso,
                categoryOptionComboUid, attributeOptionComboUid);
        if (rows > 0 && writeEpoch != null) {
            writeEpoch.bumpAggregate();
        }
        return rows > 0 ? existing : Optional.empty();
    }

    public Optional<AggregateDataValue> findByCompoundKey(
            final String dataElementUid, final String orgUnitUid,
            final String periodIso, final String categoryOptionComboUid,
            final String attributeOptionComboUid) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT value_id, data_element_uid, org_unit_uid, period_iso, "
                            + "category_option_combo_uid, attribute_option_combo_uid, "
                            + "value_text, comment, submitted_by, submitted_at, "
                            + "value_version, data_set_uid, workflow_run_id "
                            + "FROM der.aggregate_data_value "
                            + "WHERE data_element_uid = ? AND org_unit_uid = ? "
                            + "  AND period_iso = ? "
                            + "  AND category_option_combo_uid = ? "
                            + "  AND attribute_option_combo_uid = ?",
                    rowMapper(),
                    dataElementUid, orgUnitUid, periodIso,
                    categoryOptionComboUid, attributeOptionComboUid));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public List<AggregateDataValue> findRecentByUser(final UUID userId, final int limit) {
        final int capped = Math.max(1, Math.min(limit, 100));
        return jdbc.query(
                "SELECT value_id, data_element_uid, org_unit_uid, period_iso, "
                        + "category_option_combo_uid, attribute_option_combo_uid, "
                        + "value_text, comment, submitted_by, submitted_at, value_version "
                        + "FROM der.aggregate_data_value "
                        + "WHERE submitted_by = ? ORDER BY submitted_at DESC LIMIT ?",
                rowMapper(),
                userId,
                capped
        );
    }

    private static RowMapper<AggregateDataValue> rowMapper() {
        return (ResultSet rs, int rowNum) -> new AggregateDataValue(
                rs.getObject("value_id", UUID.class),
                rs.getString("data_element_uid"),
                rs.getString("org_unit_uid"),
                rs.getString("period_iso"),
                rs.getString("category_option_combo_uid"),
                rs.getString("attribute_option_combo_uid"),
                rs.getString("value_text"),
                rs.getString("comment"),
                rs.getObject("submitted_by", UUID.class),
                rs.getTimestamp("submitted_at").toInstant(),
                rs.getInt("value_version"),
                rs.getString("data_set_uid"),
                rs.getObject("workflow_run_id", UUID.class)
        );
    }
}
