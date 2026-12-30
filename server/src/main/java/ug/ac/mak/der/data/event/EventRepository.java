package ug.ac.mak.der.data.event;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.analytics.engine.AnalyticsSourceEvent;
import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;

/** Postgres repository for {@code der.event} + {@code der.event_data_value}. */
@Repository
public class EventRepository {

    private final JdbcTemplate jdbc;
    private ApplicationEventPublisher events;
    private AnalyticsWriteEpoch writeEpoch;

    public EventRepository(final JdbcTemplate jdbc) {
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

    @Transactional
    public Event upsert(final Event in) {
        // §2.3.87 — workflow_run_id persisted alongside the event.
        // COALESCE on UPDATE keeps a previously-set run tag intact
        // when a re-capture comes in without one (same guard pattern
        // as data_set_uid on aggregate).
        final Integer version = jdbc.queryForObject(
                "INSERT INTO der.event (event_id, enrollment_id, program_uid, program_stage_uid, "
                        + "org_unit_uid, occurred_at, status, attribute_option_combo_uid, "
                        + "created_by, event_version, workflow_run_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?) "
                        + "ON CONFLICT (event_id) DO UPDATE SET "
                        + "occurred_at = EXCLUDED.occurred_at, status = EXCLUDED.status, "
                        + "attribute_option_combo_uid = EXCLUDED.attribute_option_combo_uid, "
                        + "event_version = der.event.event_version + 1, "
                        + "workflow_run_id = COALESCE(EXCLUDED.workflow_run_id, "
                        + "                            der.event.workflow_run_id) "
                        + "RETURNING event_version",
                Integer.class,
                in.eventId(), in.enrollmentId(), in.programUid(), in.programStageUid(),
                in.orgUnitUid(), Timestamp.from(in.occurredAt()), in.status().name(),
                in.attributeOptionComboUid(), in.createdBy(), in.workflowRunId());
        jdbc.update("DELETE FROM der.event_data_value WHERE event_id = ?", in.eventId());
        for (final Map.Entry<String, String> dv : in.dataValues().entrySet()) {
            jdbc.update(
                    "INSERT INTO der.event_data_value (event_id, data_element_uid, value_text) "
                            + "VALUES (?, ?, ?)",
                    in.eventId(), dv.getKey(), dv.getValue());
        }
        final int resolvedVersion = version == null ? 1 : version;
        if (writeEpoch != null) {
            writeEpoch.bumpEvent();
        }
        if (events != null) {
            try {
                events.publishEvent(new AnalyticsSourceEvent(
                        AnalyticsSourceEvent.SourceType.EVENT,
                        in.eventId().toString(),
                        resolvedVersion,
                        in.occurredAt().atZone(ZoneOffset.UTC).toLocalDate(),
                        in.orgUnitUid(),
                        in.status().name()));
            } catch (RuntimeException ignored) { }
        }
        return new Event(in.eventId(), in.enrollmentId(), in.programUid(), in.programStageUid(),
                in.orgUnitUid(), in.occurredAt(), in.status(), in.attributeOptionComboUid(),
                in.createdBy(), resolvedVersion, in.dataValues(),
                in.workflowRunId());
    }

    public Optional<Event> findById(final UUID eventId) {
        final Event base;
        try {
            base = jdbc.queryForObject(
                    "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                            + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                            + "FROM der.event WHERE event_id = ?",
                    rowMapper(Map.of()), eventId);
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
        return base == null ? Optional.empty() : Optional.of(withDataValues(base));
    }

    public List<Event> findByProgramAndOrgUnit(final String programUid, final String orgUnitUid,
                                                final int limit) {
        final List<Event> rows = jdbc.query(
                "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                        + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                        + "FROM der.event WHERE program_uid = ? AND org_unit_uid = ? "
                        + "ORDER BY occurred_at DESC LIMIT ?",
                rowMapper(Map.of()), programUid, orgUnitUid, Math.max(1, Math.min(500, limit)));
        return hydrateDataValues(rows);
    }

    public List<Event> findByProgramOrgUnitAndStatus(final String programUid,
                                                     final String orgUnitUid,
                                                     final Event.Status status,
                                                     final int limit) {
        final List<Event> rows = jdbc.query(
                "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                        + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                        + "FROM der.event WHERE program_uid = ? AND org_unit_uid = ? AND status = ? "
                        + "ORDER BY occurred_at ASC LIMIT ?",
                rowMapper(Map.of()), programUid, orgUnitUid, status.name(),
                Math.max(1, Math.min(500, limit)));
        return hydrateDataValues(rows);
    }

    public List<Event> findByOrgUnitAndStatus(final String orgUnitUid,
                                              final Event.Status status,
                                              final int limit) {
        final List<Event> rows = jdbc.query(
                "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                        + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                        + "FROM der.event WHERE org_unit_uid = ? AND status = ? "
                        + "ORDER BY occurred_at ASC LIMIT ?",
                rowMapper(Map.of()), orgUnitUid, status.name(),
                Math.max(1, Math.min(500, limit)));
        return hydrateDataValues(rows);
    }

    public List<Event> findByStatus(final Event.Status status, final int limit) {
        final List<Event> rows = jdbc.query(
                "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                        + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                        + "FROM der.event WHERE status = ? "
                        + "ORDER BY occurred_at ASC LIMIT ?",
                rowMapper(Map.of()), status.name(), Math.max(1, Math.min(500, limit)));
        return hydrateDataValues(rows);
    }

    private List<Event> hydrateDataValues(final List<Event> rows) {
        final List<Event> out = new ArrayList<>(rows.size());
        for (final Event e : rows) {
            out.add(withDataValues(e));
        }
        return out;
    }

    public List<Event> findForEnrollment(final UUID enrollmentId) {
        final List<Event> rows = jdbc.query(
                "SELECT event_id, enrollment_id, program_uid, program_stage_uid, org_unit_uid, "
                        + "occurred_at, status, attribute_option_combo_uid, created_by, event_version, "
                        + "workflow_run_id "
                        + "FROM der.event WHERE enrollment_id = ? ORDER BY occurred_at",
                rowMapper(Map.of()), enrollmentId);
        final List<Event> out = new ArrayList<>(rows.size());
        for (final Event e : rows) {
            out.add(withDataValues(e));
        }
        return out;
    }

    public boolean existsById(final UUID eventId) {
        final Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM der.event WHERE event_id = ?", Integer.class, eventId);
        return count != null && count > 0;
    }

    /** Hard-delete an event + its data values. Mirrors DHIS2's
     *  {@code DELETE /api/tracker?importStrategy=DELETE} behaviour
     *  (DHIS2 physically removes an event only when permitted; the
     *  DER edge delegates to central at drain time). Returns the
     *  number of event rows removed — 0 when the UID is unknown. */
    @Transactional
    public int delete(final UUID eventId) {
        if (eventId == null) {
            return 0;
        }
        jdbc.update("DELETE FROM der.event_data_value WHERE event_id = ?",
                eventId);
        final int removed = jdbc.update("DELETE FROM der.event WHERE event_id = ?",
                eventId);
        if (removed > 0) {
            if (writeEpoch != null) {
                writeEpoch.bumpEvent();
            }
            if (events != null) {
                try {
                    events.publishEvent(new AnalyticsSourceEvent(
                            AnalyticsSourceEvent.SourceType.EVENT,
                            eventId.toString(),
                            Integer.MAX_VALUE,
                            java.time.LocalDate.now(),
                            "",
                            AnalyticsSourceEvent.TOMBSTONE_STATUS));
                } catch (RuntimeException ignored) { }
            }
        }
        return removed;
    }

    private Event withDataValues(final Event base) {
        final Map<String, String> values = new LinkedHashMap<>();
        jdbc.query(
                "SELECT data_element_uid, value_text FROM der.event_data_value WHERE event_id = ?",
                rs -> {
                    values.put(rs.getString("data_element_uid"), rs.getString("value_text"));
                }, base.eventId());
        return new Event(base.eventId(), base.enrollmentId(), base.programUid(),
                base.programStageUid(), base.orgUnitUid(), base.occurredAt(), base.status(),
                base.attributeOptionComboUid(), base.createdBy(), base.eventVersion(), values,
                base.workflowRunId());
    }

    private RowMapper<Event> rowMapper(final Map<String, String> values) {
        return (ResultSet rs, int row) -> new Event(
                (UUID) rs.getObject("event_id"),
                (UUID) rs.getObject("enrollment_id"),
                rs.getString("program_uid"),
                rs.getString("program_stage_uid"),
                rs.getString("org_unit_uid"),
                rs.getTimestamp("occurred_at").toInstant(),
                Event.Status.valueOf(rs.getString("status")),
                rs.getString("attribute_option_combo_uid"),
                (UUID) rs.getObject("created_by"),
                rs.getInt("event_version"),
                values,
                (UUID) rs.getObject("workflow_run_id"));
    }
}
