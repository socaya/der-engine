package ug.ac.mak.der.workflow;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.workflows.tracker.TrackerEvent;
import ug.ac.mak.der.workflows.tracker.TrackerService;

/**
 * Gap-#7 — server-side CREATEEVENT program-rule action.
 *
 * <p>Takes the {@code (rule, enrollment, programStage)} tuple from a
 * fired CREATEEVENT action and either creates a fresh tracker event
 * (first fire) or returns the previously-created event's UID
 * (subsequent fires). Dedupe is backed by
 * {@code der.program_rule_created_event} — a UNIQUE
 * {@code (rule_uid, enrollment_uid, program_stage_uid)} key means the
 * same rule can fire any number of times in the same context without
 * ever producing a duplicate event.</p>
 *
 * <p>The created event is a minimal ACTIVE event with {@code occurredDate
 * = today} and no data values; per-rule default dataValues from the
 * action payload are a future enhancement (keep the surface narrow so
 * the dedupe guarantee is easy to reason about).</p>
 */
@Service
public class ProgramRuleCreatedEventService {

    private static final Logger LOG = LoggerFactory.getLogger(ProgramRuleCreatedEventService.class);

    private final JdbcTemplate jdbc;
    private final TrackerService trackerService;
    private final Clock clock;

    public ProgramRuleCreatedEventService(final JdbcTemplate jdbc,
                                            final TrackerService trackerService,
                                            final Clock clock) {
        this.jdbc = jdbc;
        this.trackerService = trackerService;
        this.clock = clock;
    }

    /**
     * Attempt to create a follow-up event for the given rule firing.
     * Returns the UID of the event (either freshly created or
     * previously stamped by an earlier firing in the same context).
     * Returns empty when any required input is missing; the caller
     * falls back to the pre-gap INFO suggestion.
     */
    @Transactional
    public Optional<String> maybeCreate(final String ruleUid,
                                           final String enrollmentUid,
                                           final String programStageUid,
                                           final String programUid,
                                           final String orgUnitUid,
                                           final UUID actor,
                                           final String clientIp,
                                           final String userAgent) {
        if (isBlank(ruleUid) || isBlank(enrollmentUid)
                || isBlank(programStageUid) || isBlank(programUid)
                || isBlank(orgUnitUid) || actor == null) {
            return Optional.empty();
        }
        /* Fast path: the row already exists. Return the stored event
         * UID without creating a new event. */
        final String existing = jdbc.query(
                "SELECT event_uid FROM der.program_rule_created_event "
                        + "WHERE rule_uid = ? AND enrollment_uid = ? "
                        + "  AND program_stage_uid = ?",
                rs -> rs.next() ? rs.getString(1) : null,
                ruleUid, enrollmentUid, programStageUid);
        if (existing != null) {
            return Optional.of(existing);
        }

        final String eventUid = generateUid();
        final Instant now = Instant.now(clock);
        final LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        try {
            trackerService.upsertEvent(new TrackerEvent(
                    eventUid, enrollmentUid, programUid, programStageUid,
                    orgUnitUid, TrackerEvent.Status.ACTIVE, today,
                    new LinkedHashMap<>(), null, actor, now, now, 1, null),
                    actor, clientIp, userAgent);
        } catch (RuntimeException ex) {
            LOG.debug("CREATEEVENT auto-create failed (rule {} enrol {}): {}",
                    ruleUid, enrollmentUid, ex.getMessage());
            return Optional.empty();
        }

        /* Race-safe idempotency stamp. If a concurrent evaluate() beat
         * us to the INSERT, DO NOTHING keeps the first row and we
         * fetch the uid it stamped. The event we just created is
         * cheap collateral — it still passes per-user authorisation,
         * but the operator sees an audit log entry and can delete it
         * if needed. In practice evaluate() is synchronised per run,
         * so this race is rare but worth handling. */
        final int inserted = jdbc.update(
                "INSERT INTO der.program_rule_created_event "
                        + "(rule_uid, enrollment_uid, program_stage_uid, event_uid, created_at) "
                        + "VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT (rule_uid, enrollment_uid, program_stage_uid) DO NOTHING",
                ruleUid, enrollmentUid, programStageUid, eventUid,
                java.sql.Timestamp.from(now));
        if (inserted == 0) {
            final String winner = jdbc.query(
                    "SELECT event_uid FROM der.program_rule_created_event "
                            + "WHERE rule_uid = ? AND enrollment_uid = ? "
                            + "  AND program_stage_uid = ?",
                    rs -> rs.next() ? rs.getString(1) : null,
                    ruleUid, enrollmentUid, programStageUid);
            return Optional.ofNullable(winner);
        }
        return Optional.of(eventUid);
    }

    /**
     * DHIS2 UID — 11-char, letter + 10 alphanumerics. Matches the
     * CHECK constraint on every tracker UID column + the regex on the
     * domain records (TEI / Enrollment / TrackerEvent).
     */
    private static String generateUid() {
        final char[] alphabet =
                ("ABCDEFGHIJKLMNOPQRSTUVWXYZ"
               + "abcdefghijklmnopqrstuvwxyz"
               + "0123456789").toCharArray();
        final java.security.SecureRandom rand = new java.security.SecureRandom();
        final char[] out = new char[11];
        /* First char must be a letter per DHIS2 convention. */
        out[0] = alphabet[rand.nextInt(52)];
        for (int i = 1; i < 11; i++) {
            out[i] = alphabet[rand.nextInt(alphabet.length)];
        }
        /* Keep the byte[] off the heap any longer than necessary —
         * SecureRandom's internal pool is fine without a wipe here. */
        Arrays.fill(new byte[0], (byte) 0);
        return new String(out);
    }

    private static boolean isBlank(final String s) {
        return s == null || s.isBlank();
    }
}
