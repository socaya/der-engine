package ug.ac.mak.der.workflows.tracker;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** FR-08-06: typed-relationship persistence. Slice 2 (full emulation)
 *  adds the sync-tracking read/write helpers: {@link #findDirty},
 *  {@link #markSynced}, {@link #softDelete}, and the extended
 *  {@link #upsert} that preserves sync state on in-place updates. */
@Repository
public class TrackerRelationshipRepository {

    private final JdbcTemplate jdbc;

    public TrackerRelationshipRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Transactional
    public TrackerRelationship upsert(final TrackerRelationship r) {
        Objects.requireNonNull(r, "relationship");
        jdbc.update(
                "INSERT INTO der.edge_tracker_relationship "
                        + "(relationship_uid, relationship_type, "
                        + "from_entity_type, from_entity_uid, "
                        + "to_entity_type, to_entity_uid, bidirectional, "
                        + "created_by, created_at, updated_at, "
                        + "deleted_at, central_uid, relationship_version, "
                        + "sync_status, rel_class) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (relationship_uid) DO UPDATE SET "
                        + "bidirectional = EXCLUDED.bidirectional, "
                        + "updated_at = EXCLUDED.updated_at, "
                        + "deleted_at = EXCLUDED.deleted_at, "
                        + "central_uid = EXCLUDED.central_uid, "
                        + "relationship_version = EXCLUDED.relationship_version, "
                        + "sync_status = EXCLUDED.sync_status, "
                        + "rel_class = EXCLUDED.rel_class",
                r.relationshipUid(), r.relationshipType(),
                r.fromEntityType().name(), r.fromEntityUid(),
                r.toEntityType().name(), r.toEntityUid(),
                r.bidirectional(), r.createdBy(),
                Timestamp.from(r.createdAt()),
                Timestamp.from(r.updatedAt()),
                r.deletedAt() == null ? null : Timestamp.from(r.deletedAt()),
                r.centralUid(),
                r.version(),
                r.syncStatus().name(),
                r.relClass().name());
        return r;
    }

    /** Dedupe lookup (REL-S-010): is there already a live (not
     *  soft-deleted) row for this semantic combination? The
     *  V100 partial-unique index enforces this at the DB level,
     *  but the controller uses this read to produce a friendly
     *  409 instead of a raw duplicate-key error. */
    public Optional<TrackerRelationship> findBySemantic(
            final String type,
            final TrackerRelationship.EntityType fromType,
            final String fromUid,
            final TrackerRelationship.EntityType toType,
            final String toUid) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT * FROM der.edge_tracker_relationship "
                        + "WHERE deleted_at IS NULL "
                        + "  AND relationship_type = ? "
                        + "  AND from_entity_type = ? AND from_entity_uid = ? "
                        + "  AND to_entity_type = ? AND to_entity_uid = ? "
                        + "LIMIT 1",
                    mapper(), type, fromType.name(), fromUid,
                    toType.name(), toUid));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public Optional<TrackerRelationship> findById(final String uid) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT * FROM der.edge_tracker_relationship WHERE relationship_uid = ?",
                    mapper(), uid));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public List<TrackerRelationship> findForEntity(final TrackerRelationship.EntityType type,
                                                     final String uid) {
        return findForEntity(type, uid, Integer.MAX_VALUE, null);
    }

    /** Cursor-paginated variant (REL-S-013). Cursor is the
     *  createdAt timestamp of the last row the client already
     *  received; rows with strictly older createdAt are returned.
     *  Null cursor = start from the newest.
     *
     *  Why timestamp-cursor and not offset: an evolving list
     *  (operator deletes a row while scrolling) would skip rows
     *  with offset pagination; timestamp cursoring is stable so
     *  long as createdAt is monotonic (it is — each row is a
     *  fresh insert). Ties on identical createdAt are unlikely at
     *  this volume but the index secondary-orders by
     *  relationship_uid to make the cursor deterministic either
     *  way. */
    public List<TrackerRelationship> findForEntity(
            final TrackerRelationship.EntityType type,
            final String uid,
            final int limit,
            final Instant cursorBefore) {
        final int cap = Math.max(1, Math.min(limit, 500));
        if (cursorBefore == null) {
            return jdbc.query(
                    "SELECT * FROM der.edge_tracker_relationship "
                        + "WHERE deleted_at IS NULL "
                        + "  AND ((from_entity_type = ? AND from_entity_uid = ?) "
                        + "    OR (to_entity_type = ? AND to_entity_uid = ? "
                        + "          AND bidirectional = TRUE)) "
                        + "ORDER BY created_at DESC, relationship_uid DESC "
                        + "LIMIT ?",
                    mapper(), type.name(), uid, type.name(), uid, cap);
        }
        return jdbc.query(
                "SELECT * FROM der.edge_tracker_relationship "
                    + "WHERE deleted_at IS NULL "
                    + "  AND ((from_entity_type = ? AND from_entity_uid = ?) "
                    + "    OR (to_entity_type = ? AND to_entity_uid = ? "
                    + "          AND bidirectional = TRUE)) "
                    + "  AND created_at < ? "
                    + "ORDER BY created_at DESC, relationship_uid DESC "
                    + "LIMIT ?",
                mapper(), type.name(), uid, type.name(), uid,
                Timestamp.from(cursorBefore), cap);
    }

    /**
     * Gap-#3 — DHIS2 2.44 /api/tracker/relationships compatible
     * filter. Dynamic SQL from the non-null fields of {@link Filter}
     * plus an ORDER BY whitelisted to a handful of indexed columns.
     * DHIS2 requires one of {@code trackedEntity}, {@code enrollment}
     * or {@code event} to scope the query — enforced at the
     * controller layer so repository callers can pass any combination.
     */
    public List<TrackerRelationship> findBy(final Filter f,
                                              final int offset, final int limit) {
        final StringBuilder sql = new StringBuilder(
                "SELECT * FROM der.edge_tracker_relationship WHERE 1=1");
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
                "SELECT COUNT(*) FROM der.edge_tracker_relationship WHERE 1=1");
        final List<Object> args = new java.util.ArrayList<>();
        appendWhere(sql, args, f);
        final Integer n = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray());
        return n == null ? 0 : n;
    }

    private static void appendWhere(final StringBuilder sql, final List<Object> args,
                                      final Filter f) {
        if (!f.includeDeleted()) {
            sql.append(" AND deleted_at IS NULL");
        }
        if (f.trackedEntity() != null && !f.trackedEntity().isBlank()) {
            appendEntityFilter(sql, args,
                    TrackerRelationship.EntityType.TRACKED_ENTITY, f.trackedEntity().trim(),
                    f.direction());
        }
        if (f.enrollment() != null && !f.enrollment().isBlank()) {
            appendEntityFilter(sql, args,
                    TrackerRelationship.EntityType.ENROLLMENT, f.enrollment().trim(),
                    f.direction());
        }
        if (f.event() != null && !f.event().isBlank()) {
            appendEntityFilter(sql, args,
                    TrackerRelationship.EntityType.EVENT, f.event().trim(),
                    f.direction());
        }
        if (f.relationshipType() != null && !f.relationshipType().isBlank()) {
            sql.append(" AND relationship_type = ?");
            args.add(f.relationshipType().trim());
        }
    }

    /** Scope the query to rows where the given entity is on the
     *  requested side of the relationship. "from" / "to" / "both"
     *  mirror DHIS2's direction parameter. "both" also includes
     *  bidirectional rows regardless of side. */
    private static void appendEntityFilter(final StringBuilder sql, final List<Object> args,
                                             final TrackerRelationship.EntityType type,
                                             final String uid, final String direction) {
        final String dir = direction == null ? "both"
                : direction.trim().toLowerCase(java.util.Locale.ROOT);
        if ("from".equals(dir)) {
            sql.append(" AND from_entity_type = ? AND from_entity_uid = ?");
            args.add(type.name());
            args.add(uid);
        } else if ("to".equals(dir)) {
            sql.append(" AND to_entity_type = ? AND to_entity_uid = ?");
            args.add(type.name());
            args.add(uid);
        } else {
            sql.append(" AND ((from_entity_type = ? AND from_entity_uid = ?) "
                    + "       OR (to_entity_type = ? AND to_entity_uid = ?))");
            args.add(type.name());
            args.add(uid);
            args.add(type.name());
            args.add(uid);
        }
    }

    private static String orderBy(final String raw) {
        if (raw == null || raw.isBlank()) {
            return "created_at DESC, relationship_uid DESC";
        }
        final String[] parts = raw.trim().split(":", 2);
        final String col = switch (parts[0].trim().toLowerCase(java.util.Locale.ROOT)) {
            case "createdat" -> "created_at";
            case "updatedat" -> "updated_at";
            case "relationshiptype" -> "relationship_type";
            default -> "created_at";
        };
        final String dir = parts.length > 1
                && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        return col + " " + dir + ", relationship_uid DESC";
    }

    /** Gap-#3 — immutable filter payload for the DHIS2-shape list
     *  endpoint. Null / blank fields are ignored. */
    public record Filter(
            String trackedEntity,
            String enrollment,
            String event,
            String relationshipType,
            String direction,
            boolean includeDeleted,
            String order
    ) { }

    /** Dirty subset the drain worker pulls: rows that still need a
     *  central round-trip (centralUid NULL for creates, OR deleted
     *  rows that haven't been purged yet). Ordered by updatedAt so
     *  the drain preserves write ordering (a later soft-delete
     *  after a create goes out after the create). */
    public List<TrackerRelationship> findDirty(final int limit) {
        final int cap = Math.max(1, Math.min(limit, 500));
        return jdbc.query(
                "SELECT * FROM der.edge_tracker_relationship "
                        + "WHERE central_uid IS NULL "
                        + "   OR (deleted_at IS NOT NULL AND central_uid IS NOT NULL) "
                        + "ORDER BY updated_at ASC "
                        + "LIMIT ?",
                mapper(), cap);
    }

    /** Called by the drain on a successful central POST. Stamps the
     *  server-assigned UID (expected to match relationship_uid when
     *  central accepts client UIDs), bumps the version, flips
     *  sync_status to SYNCED. */
    public int markSynced(final String uid, final String centralUid,
                            final Instant at) {
        return jdbc.update(
                "UPDATE der.edge_tracker_relationship "
                        + "SET central_uid = ?, updated_at = ?, "
                        + "    sync_status = 'SYNCED', "
                        + "    relationship_version = relationship_version + 1 "
                        + "WHERE relationship_uid = ?",
                centralUid, Timestamp.from(at), uid);
    }

    /** Called by the drain / controller when the row needs to
     *  reflect a sync-attempt outcome other than SYNCED. The caller
     *  owns the state transition — e.g. PENDING when enqueuing a
     *  drain attempt, FAILED when central REJECTED, BLOCKED when
     *  local metadata is missing, CONFLICT when a central version
     *  mismatch needs operator review. */
    public int markSyncStatus(final String uid,
                                final TrackerRelationship.SyncStatus status,
                                final Instant at) {
        return jdbc.update(
                "UPDATE der.edge_tracker_relationship "
                        + "SET sync_status = ?, updated_at = ? "
                        + "WHERE relationship_uid = ?",
                status.name(), Timestamp.from(at), uid);
    }

    /** Soft-delete the row so the drain can POST a DELETE to central
     *  before the physical purge happens. Version bump so a replayed
     *  drain can't resurrect. Moves sync_status back to PENDING so
     *  the UI reflects the in-flight delete. */
    @Transactional
    public int softDelete(final String uid, final Instant at) {
        return jdbc.update(
                "UPDATE der.edge_tracker_relationship "
                        + "SET deleted_at = ?, updated_at = ?, "
                        + "    sync_status = 'PENDING', "
                        + "    relationship_version = relationship_version + 1 "
                        + "WHERE relationship_uid = ? "
                        + "  AND deleted_at IS NULL",
                Timestamp.from(at), Timestamp.from(at), uid);
    }

    /** Physical purge — the drain calls this once central has
     *  acknowledged the DELETE. Separate from {@link #softDelete}
     *  so a partial sync (soft-deleted but central round-trip
     *  failed) retains the row for the next drain attempt. */
    public int purge(final String uid) {
        return jdbc.update(
                "DELETE FROM der.edge_tracker_relationship "
                        + "WHERE relationship_uid = ? "
                        + "  AND deleted_at IS NOT NULL",
                uid);
    }

    /** Hard-delete — used only by the pre-slice-2 controller + tests
     *  that haven't been migrated to soft-delete+drain yet. Prefer
     *  {@link #softDelete} for new call sites. */
    public int delete(final String uid) {
        return jdbc.update(
                "DELETE FROM der.edge_tracker_relationship WHERE relationship_uid = ?", uid);
    }

    private static RowMapper<TrackerRelationship> mapper() {
        return (ResultSet rs, int n) -> {
            final Timestamp updated = rs.getTimestamp("updated_at");
            final Timestamp deleted = rs.getTimestamp("deleted_at");
            final Timestamp created = rs.getTimestamp("created_at");
            final String statusStr = rs.getString("sync_status");
            final TrackerRelationship.SyncStatus syncStatus =
                    statusStr == null ? TrackerRelationship.SyncStatus.LOCAL
                        : TrackerRelationship.SyncStatus.valueOf(statusStr);
            final String classStr = rs.getString("rel_class");
            final TrackerRelationship.RelClass relClass =
                    classStr == null ? TrackerRelationship.RelClass.DHIS2_NATIVE
                        : TrackerRelationship.RelClass.valueOf(classStr);
            return new TrackerRelationship(
                    rs.getString("relationship_uid"),
                    rs.getString("relationship_type"),
                    TrackerRelationship.EntityType.valueOf(rs.getString("from_entity_type")),
                    rs.getString("from_entity_uid"),
                    TrackerRelationship.EntityType.valueOf(rs.getString("to_entity_type")),
                    rs.getString("to_entity_uid"),
                    rs.getBoolean("bidirectional"),
                    rs.getObject("created_by", UUID.class),
                    created.toInstant(),
                    updated == null ? created.toInstant() : updated.toInstant(),
                    deleted == null ? null : deleted.toInstant(),
                    rs.getString("central_uid"),
                    rs.getInt("relationship_version"),
                    syncStatus,
                    relClass);
        };
    }
}
