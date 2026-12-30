package ug.ac.mak.der.data.tracker;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import ug.ac.mak.der.analytics.engine.AnalyticsSourceEvent;
import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;

/** JDBC access over {@code der.edge_enrollment} (V027, FR-08). */
@Repository
public class EnrollmentRepository {

    private final JdbcTemplate jdbc;
    private ApplicationEventPublisher events;
    private AnalyticsWriteEpoch writeEpoch;

    public EnrollmentRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Autowired(required = false)
    public void setEvents(final ApplicationEventPublisher events) {
        this.events = events;
    }

    @Autowired(required = false)
    public void setWriteEpoch(final AnalyticsWriteEpoch writeEpoch) {
        this.writeEpoch = writeEpoch;
    }

    public Enrollment upsert(final Enrollment e) {
        Objects.requireNonNull(e, "enrollment");
        jdbc.update(
                "INSERT INTO der.edge_enrollment "
                        + "(enrollment_uid, tei_uid, program_uid, org_unit_uid, status, "
                        + "enrollment_date, incident_date, stored_by_dhis2_uid, "
                        + "created_by, created_at, updated_at, version, workflow_run_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (enrollment_uid) DO UPDATE SET "
                        + "status = EXCLUDED.status, incident_date = EXCLUDED.incident_date, "
                        + "stored_by_dhis2_uid = EXCLUDED.stored_by_dhis2_uid, "
                        + "updated_at = EXCLUDED.updated_at, "
                        + "version = der.edge_enrollment.version + 1, "
                        + "workflow_run_id = COALESCE(EXCLUDED.workflow_run_id, "
                        + "                            der.edge_enrollment.workflow_run_id)",
                e.enrollmentUid(), e.teiUid(), e.programUid(), e.orgUnitUid(),
                e.status().name(), java.sql.Date.valueOf(e.enrollmentDate()),
                e.incidentDate() == null ? null : java.sql.Date.valueOf(e.incidentDate()),
                e.storedByDhis2Uid(), e.createdBy(),
                Timestamp.from(e.createdAt()), Timestamp.from(e.updatedAt()),
                e.version(), e.workflowRunId());
        // Analytics Phase 2b — publish for the live ingester.
        if (events != null) {
            try {
                events.publishEvent(new AnalyticsSourceEvent(
                        AnalyticsSourceEvent.SourceType.ENROLLMENT,
                        e.enrollmentUid(), e.version(), e.enrollmentDate(),
                        e.orgUnitUid(), e.status().name()));
            } catch (RuntimeException ignored) {
                // intentionally swallowed; see Analytics Phase 2b note
            }
        }
        if (writeEpoch != null) {
            writeEpoch.bumpEvent();
        }
        return e;
    }

    public Optional<Enrollment> findById(final String uid) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT * FROM der.edge_enrollment WHERE enrollment_uid = ?",
                    mapper(), uid));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public List<Enrollment> findByTei(final String teiUid) {
        return jdbc.query(
                "SELECT * FROM der.edge_enrollment WHERE tei_uid = ? ORDER BY enrollment_date DESC",
                mapper(), teiUid);
    }

    public List<Enrollment> findByProgram(final String programUid, final int limit) {
        return jdbc.query(
                "SELECT * FROM der.edge_enrollment WHERE program_uid = ? "
                        + "ORDER BY enrollment_date DESC LIMIT ?",
                mapper(), programUid, limit);
    }

    /**
     * Gap-#2 — DHIS2 2.44 /api/tracker/enrollments compatible filter.
     * Builds dynamic SQL from the non-null fields of {@link Filter}
     * plus an ORDER BY whitelisted to a handful of indexed columns.
     * Callers that need a total for the pager envelope use
     * {@link #countBy}.
     */
    public List<Enrollment> findBy(final Filter f, final int offset, final int limit) {
        final StringBuilder sql = new StringBuilder("SELECT * FROM der.edge_enrollment WHERE 1=1");
        final List<Object> args = new java.util.ArrayList<>();
        appendWhere(sql, args, f);
        sql.append(" ORDER BY ").append(orderBy(f.order()))
           .append(" LIMIT ? OFFSET ?");
        args.add(Math.max(1, Math.min(limit, 500)));
        args.add(Math.max(0, offset));
        return jdbc.query(sql.toString(), mapper(), args.toArray());
    }

    public int countBy(final Filter f) {
        final StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM der.edge_enrollment WHERE 1=1");
        final List<Object> args = new java.util.ArrayList<>();
        appendWhere(sql, args, f);
        final Integer n = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray());
        return n == null ? 0 : n;
    }

    private static void appendWhere(final StringBuilder sql, final List<Object> args,
                                      final Filter f) {
        if (f.program() != null && !f.program().isBlank()) {
            sql.append(" AND program_uid = ?");
            args.add(f.program().trim());
        }
        if (f.programStatus() != null && !f.programStatus().isBlank()) {
            sql.append(" AND status = ?");
            args.add(f.programStatus().trim());
        }
        if (f.trackedEntity() != null && !f.trackedEntity().isBlank()) {
            sql.append(" AND tei_uid = ?");
            args.add(f.trackedEntity().trim());
        }
        if (f.orgUnit() != null && !f.orgUnit().isBlank()) {
            sql.append(" AND org_unit_uid = ?");
            args.add(f.orgUnit().trim());
        }
        if (f.enrollmentDateFrom() != null) {
            sql.append(" AND enrollment_date >= ?");
            args.add(java.sql.Date.valueOf(f.enrollmentDateFrom()));
        }
        if (f.enrollmentDateTo() != null) {
            sql.append(" AND enrollment_date <= ?");
            args.add(java.sql.Date.valueOf(f.enrollmentDateTo()));
        }
        if (f.incidentDateFrom() != null) {
            sql.append(" AND incident_date >= ?");
            args.add(java.sql.Date.valueOf(f.incidentDateFrom()));
        }
        if (f.incidentDateTo() != null) {
            sql.append(" AND incident_date <= ?");
            args.add(java.sql.Date.valueOf(f.incidentDateTo()));
        }
    }

    private static String orderBy(final String raw) {
        /* Whitelist — guard against SQL injection by only accepting
         * known columns + direction. */
        if (raw == null || raw.isBlank()) {
            return "enrollment_date DESC";
        }
        final String[] parts = raw.trim().split(":", 2);
        final String col = switch (parts[0].trim().toLowerCase(java.util.Locale.ROOT)) {
            case "enrollmentdate", "enrolledat" -> "enrollment_date";
            case "incidentdate", "occurredat"   -> "incident_date";
            case "createdat"                    -> "created_at";
            case "updatedat"                    -> "updated_at";
            case "status"                       -> "status";
            default                             -> "enrollment_date";
        };
        final String dir = parts.length > 1
                && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        return col + " " + dir;
    }

    /** Gap-#2 — immutable filter payload for the DHIS2-shape list
     *  endpoint. Any null / blank field is ignored. */
    public record Filter(
            String program,
            String programStatus,
            String trackedEntity,
            String orgUnit,
            java.time.LocalDate enrollmentDateFrom,
            java.time.LocalDate enrollmentDateTo,
            java.time.LocalDate incidentDateFrom,
            java.time.LocalDate incidentDateTo,
            String order
    ) { }

    public int delete(final String uid) {
        final int removed = jdbc.update(
                "DELETE FROM der.edge_enrollment WHERE enrollment_uid = ?", uid);
        if (removed > 0) {
            if (writeEpoch != null) {
                writeEpoch.bumpEvent();
            }
            if (events != null) {
                try {
                    events.publishEvent(new AnalyticsSourceEvent(
                            AnalyticsSourceEvent.SourceType.ENROLLMENT,
                            uid, Integer.MAX_VALUE, java.time.LocalDate.now(),
                            "", AnalyticsSourceEvent.TOMBSTONE_STATUS));
                } catch (RuntimeException ignored) { }
            }
        }
        return removed;
    }

    /**
     * Phase 10.1 — enrollments whose {@code tei_uid} does not match
     * any row in {@code tracked_entity}. Produced by inbound pulls
     * that landed an enrolment before its parent TEI (central may
     * split them across two /api/tracker ticks), or by a central
     * cascade delete DER hasn't picked up yet.
     */
    public List<Enrollment> findOrphans(final int limit) {
        return jdbc.query(
                "SELECT en.* FROM der.edge_enrollment en "
                        + "LEFT JOIN der.tracked_entity te "
                        + "       ON te.tei_uid = en.tei_uid "
                        + "WHERE te.tei_uid IS NULL "
                        + "ORDER BY en.updated_at DESC LIMIT ?",
                mapper(), Math.max(1, Math.min(limit, 500)));
    }

    private static RowMapper<Enrollment> mapper() {
        return (ResultSet rs, int n) -> new Enrollment(
                rs.getString("enrollment_uid"),
                rs.getString("tei_uid"),
                rs.getString("program_uid"),
                rs.getString("org_unit_uid"),
                Enrollment.Status.valueOf(rs.getString("status")),
                rs.getDate("enrollment_date").toLocalDate(),
                rs.getDate("incident_date") == null ? null
                        : rs.getDate("incident_date").toLocalDate(),
                rs.getString("stored_by_dhis2_uid"),
                rs.getObject("created_by", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getInt("version"),
                rs.getObject("workflow_run_id", UUID.class));
    }
}
