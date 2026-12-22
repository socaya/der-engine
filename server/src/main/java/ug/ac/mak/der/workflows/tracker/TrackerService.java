package ug.ac.mak.der.workflows.tracker;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;

/**
 * §2.3.96 R-D/tracker-svc — single-transaction wrapper around the
 * tracker upsert → operation_journal.insert → audit pair.
 *
 * <p>Mirrors {@code AggregateDataValueService} + {@code EventService}
 * — both of which keep the local write and the outbox entry in one
 * {@code @Transactional} unit so a crash between the two can never
 * leave a row in the local store without a matching journal entry
 * (or vice-versa).</p>
 *
 * <p>Replaces direct calls to {@code TrackedEntityRepository.upsert},
 * {@code EnrollmentRepository.upsert}, {@code TrackerEventRepository.upsert}
 * from the three tracker controllers.</p>
 */
@Service
public class TrackerService {

    private static final Logger LOG = LoggerFactory.getLogger(TrackerService.class);

    private final TrackedEntityRepository teis;
    private final EnrollmentRepository enrolments;
    private final TrackerEventRepository trackerEvents;
    private final OperationJournalRepository journal;
    private final SecurityAuditRepository audit;
    private final ObjectMapper mapper;
    private final Clock clock;

    public TrackerService(final TrackedEntityRepository teis,
                            final EnrollmentRepository enrolments,
                            final TrackerEventRepository trackerEvents,
                            final OperationJournalRepository journal,
                            final SecurityAuditRepository audit,
                            final ObjectMapper mapper,
                            final Clock clock) {
        this.teis = Objects.requireNonNull(teis, "teis");
        this.enrolments = Objects.requireNonNull(enrolments, "enrolments");
        this.trackerEvents = Objects.requireNonNull(trackerEvents, "trackerEvents");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Persist a tracked entity + enqueue its outbox entry
     *  atomically. The record's {@code workflowRunId} is carried
     *  into the journal row so lineage round-trips.
     *
     *  <p>Additionally, if the TEI has any ACTIVE enrolments and the
     *  payload carries attribute values, an ENROLLMENT journal entry
     *  is enqueued per enrolment with those attributes attached.
     *  DHIS2 2.44 scopes most TEAs to the program (not the TET), so
     *  a plain TEI write accepts the import but the attribute values
     *  don't surface on reads. Threading them through the enrolment
     *  envelope lands them where DHIS2 reads expect them.</p> */
    @Transactional
    public TrackedEntityRepository.TrackedEntity upsertTei(
            final TrackedEntityRepository.TrackedEntity tei,
            final UUID actor,
            final String ip, final String userAgent) {
        Objects.requireNonNull(tei, "tei");
        Objects.requireNonNull(actor, "actor");
        final Instant now = Instant.now(clock);
        final TrackedEntityRepository.TrackedEntity stored = teis.upsert(tei);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("teiUid",            stored.teiUid());
        payload.put("trackedEntityType", stored.trackedEntityType());
        payload.put("orgUnit",           stored.orgUnitUid());
        payload.put("attributes",        stored.attributes());
        payload.put("teiVersion",        stored.teiVersion());
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.TRACKED_ENTITY,
                stored.teiUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, stored.workflowRunId()));
        enqueueEnrolmentAttrSyncs(stored, actor, now);
        audit.append(new AuditEvent(
                "TRACKED_ENTITY_WRITE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("teiUid", stored.teiUid())
        ), now);
        LOG.debug("tei upsert: uid={} runId={}", stored.teiUid(), stored.workflowRunId());
        return stored;
    }

    /** For each ACTIVE enrolment of {@code tei}, enqueue an
     *  ENROLLMENT journal entry whose payload mirrors the enrolment
     *  identity fields + the TEI's current attributes. The journal
     *  publisher drains these through /api/tracker so central sees
     *  the program-scoped TEA values on the enrolment context —
     *  without this, a Profile edit on the TEI dashboard writes
     *  only the TEI shell and central's GET reads attributes:[]. */
    private void enqueueEnrolmentAttrSyncs(
            final TrackedEntityRepository.TrackedEntity tei,
            final UUID actor, final Instant now) {
        if (tei.attributes() == null || tei.attributes().isEmpty()) {
            return;
        }
        final java.util.List<Enrollment> active;
        try {
            active = enrolments.findByTei(tei.teiUid()).stream()
                    .filter(e -> e.status() == Enrollment.Status.ACTIVE)
                    .toList();
        } catch (RuntimeException ex) {
            LOG.debug("enrol lookup for attr sync failed: {}",
                    ex.getMessage());
            return;
        }
        for (final Enrollment e : active) {
            final Map<String, Object> enrolPayload = new LinkedHashMap<>();
            enrolPayload.put("enrollmentUid", e.enrollmentUid());
            enrolPayload.put("teiUid",        e.teiUid());
            enrolPayload.put("program",       e.programUid());
            enrolPayload.put("orgUnit",       e.orgUnitUid());
            enrolPayload.put("status",        e.status().name());
            enrolPayload.put("enrollmentDate",
                    e.enrollmentDate().toString());
            if (e.incidentDate() != null) {
                enrolPayload.put("incidentDate",
                        e.incidentDate().toString());
            }
            enrolPayload.put("attributes",    tei.attributes());
            journal.insert(new OperationJournalEntry(
                    UUID.randomUUID(),
                    OperationJournalEntry.EntityType.ENROLLMENT,
                    e.enrollmentUid(),
                    mapper.valueToTree(enrolPayload),
                    OperationJournalEntry.State.PENDING,
                    0, null, actor, now, now, null,
                    e.workflowRunId()));
        }
    }

    /** Persist an enrolment + enqueue its outbox entry atomically.
     *
     *  <p>Enforces DHIS2 parity at the edge: at most one ACTIVE
     *  enrolment per (TEI, program). Throws {@link
     *  ActiveEnrollmentClashException} if the incoming row would
     *  land a second concurrent ACTIVE. Living here (vs. the
     *  controller) means every caller — EnrollmentController,
     *  DraftController drain, any future write-path — gets the
     *  same guarantee without duplicating the check.</p> */
    @Transactional
    public Enrollment upsertEnrollment(final Enrollment e,
                                         final UUID actor,
                                         final String ip, final String userAgent) {
        Objects.requireNonNull(e, "enrollment");
        Objects.requireNonNull(actor, "actor");
        if (e.status() == Enrollment.Status.ACTIVE) {
            final Enrollment clash = enrolments.findByTei(e.teiUid()).stream()
                    .filter(x -> x.status() == Enrollment.Status.ACTIVE)
                    .filter(x -> e.programUid().equals(x.programUid()))
                    .filter(x -> !x.enrollmentUid().equals(e.enrollmentUid()))
                    .findFirst().orElse(null);
            if (clash != null) {
                throw new ActiveEnrollmentClashException(e.teiUid(),
                        e.programUid(), clash.enrollmentUid());
            }
        }
        final Instant now = Instant.now(clock);
        final Enrollment stored = enrolments.upsert(e);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("enrollmentUid",  stored.enrollmentUid());
        payload.put("teiUid",         stored.teiUid());
        payload.put("program",        stored.programUid());
        payload.put("orgUnit",        stored.orgUnitUid());
        payload.put("status",         stored.status().name());
        payload.put("enrollmentDate", stored.enrollmentDate().toString());
        if (stored.incidentDate() != null) {
            payload.put("incidentDate", stored.incidentDate().toString());
        }
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.ENROLLMENT,
                stored.enrollmentUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, stored.workflowRunId()));
        audit.append(new AuditEvent(
                "ENROLLMENT_WRITE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("enrollmentUid", stored.enrollmentUid(),
                        "teiUid",        stored.teiUid())
        ), now);
        LOG.debug("enrol upsert: uid={} runId={}", stored.enrollmentUid(), stored.workflowRunId());
        return stored;
    }

    /** Persist a tracker stage event + enqueue its outbox entry atomically. */
    @Transactional
    public TrackerEvent upsertEvent(final TrackerEvent e,
                                      final UUID actor,
                                      final String ip, final String userAgent) {
        Objects.requireNonNull(e, "event");
        Objects.requireNonNull(actor, "actor");
        final Instant now = Instant.now(clock);
        final TrackerEvent stored = trackerEvents.upsert(e);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventUid",      stored.eventUid());
        payload.put("enrollmentUid", stored.enrollmentUid());
        payload.put("program",       stored.programUid());
        payload.put("programStage",  stored.programStageUid());
        payload.put("orgUnit",       stored.orgUnitUid());
        payload.put("status",        stored.status().name());
        payload.put("occurredDate",  stored.occurredDate().toString());
        payload.put("dataValues",    stored.dataValues());
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.PROGRAM_STAGE_EVENT,
                stored.eventUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, stored.workflowRunId()));
        audit.append(new AuditEvent(
                "TRACKER_EVENT_WRITE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("eventUid", stored.eventUid())
        ), now);
        LOG.debug("tracker evt upsert: uid={} runId={}", stored.eventUid(), stored.workflowRunId());
        return stored;
    }

    /* ────────────────────────────────────────────────────────────── */
    /* Gap-#5 — delete-by-import helpers. Each method soft-deletes
     * (or hard-deletes, for the TEI cascade) the matching row and
     * enqueues a tombstone journal entry so the drain worker posts
     * the matching DELETE to central. Return true iff a row was
     * removed; false when the uid was unknown so callers can report
     * NOT_FOUND per DHIS2 import-strategy semantics.               */
    /* ────────────────────────────────────────────────────────────── */

    @Transactional
    public boolean deleteTei(final String teiUid, final UUID actor,
                               final String ip, final String userAgent) {
        Objects.requireNonNull(teiUid, "teiUid");
        Objects.requireNonNull(actor, "actor");
        final Optional<TrackedEntityRepository.TrackedEntity> existing =
                teis.findById(teiUid);
        if (existing.isEmpty()) {
            return false;
        }
        final TrackedEntityRepository.TrackedEntity row = existing.get();
        teis.delete(teiUid);
        final Instant now = Instant.now(clock);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("teiUid",            row.teiUid());
        payload.put("trackedEntityType", row.trackedEntityType());
        payload.put("orgUnit",           row.orgUnitUid());
        payload.put("operation",         "DELETE");
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.TRACKED_ENTITY,
                row.teiUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, row.workflowRunId()));
        audit.append(new AuditEvent(
                "TRACKED_ENTITY_DELETE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("teiUid", row.teiUid())
        ), now);
        LOG.debug("tei delete: uid={}", row.teiUid());
        return true;
    }

    @Transactional
    public boolean deleteEnrolment(final String enrolmentUid, final UUID actor,
                                      final String ip, final String userAgent) {
        Objects.requireNonNull(enrolmentUid, "enrolmentUid");
        Objects.requireNonNull(actor, "actor");
        final Optional<Enrollment> existing = enrolments.findById(enrolmentUid);
        if (existing.isEmpty()) {
            return false;
        }
        final Enrollment row = existing.get();
        enrolments.delete(enrolmentUid);
        final Instant now = Instant.now(clock);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("enrollmentUid", row.enrollmentUid());
        payload.put("teiUid",        row.teiUid());
        payload.put("program",       row.programUid());
        payload.put("orgUnit",       row.orgUnitUid());
        payload.put("enrollmentDate", row.enrollmentDate().toString());
        payload.put("operation",     "DELETE");
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.ENROLLMENT,
                row.enrollmentUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, row.workflowRunId()));
        audit.append(new AuditEvent(
                "ENROLLMENT_DELETE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("enrollmentUid", row.enrollmentUid(),
                        "teiUid", row.teiUid())
        ), now);
        LOG.debug("enrolment delete: uid={}", row.enrollmentUid());
        return true;
    }

    @Transactional
    public boolean deleteTrackerEvent(final String eventUid, final UUID actor,
                                        final String ip, final String userAgent) {
        Objects.requireNonNull(eventUid, "eventUid");
        Objects.requireNonNull(actor, "actor");
        final Optional<TrackerEvent> existing = trackerEvents.findById(eventUid);
        if (existing.isEmpty()) {
            return false;
        }
        final TrackerEvent row = existing.get();
        trackerEvents.delete(eventUid);
        final Instant now = Instant.now(clock);
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventUid",      row.eventUid());
        payload.put("enrollmentUid", row.enrollmentUid());
        payload.put("program",       row.programUid());
        payload.put("programStage",  row.programStageUid());
        payload.put("orgUnit",       row.orgUnitUid());
        payload.put("occurredDate",  row.occurredDate().toString());
        payload.put("operation",     "DELETE");
        journal.insert(new OperationJournalEntry(
                UUID.randomUUID(),
                OperationJournalEntry.EntityType.PROGRAM_STAGE_EVENT,
                row.eventUid(),
                mapper.valueToTree(payload),
                OperationJournalEntry.State.PENDING,
                0, null, actor, now, now, null, row.workflowRunId()));
        audit.append(new AuditEvent(
                "TRACKER_EVENT_DELETE_SUCCESS", AuditEvent.Outcome.SUCCESS,
                actor, null, ip, userAgent,
                Map.of("eventUid", row.eventUid())
        ), now);
        LOG.debug("tracker evt delete: uid={}", row.eventUid());
        return true;
    }
}
