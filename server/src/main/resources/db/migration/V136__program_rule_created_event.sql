-- Gap-#7 — idempotency table for the CREATEEVENT program-rule action.
--
-- Pre-gap, the evaluator emitted an INFO cue suggesting an event be
-- created; clients were expected to react. Now the server creates the
-- event itself, and this table guarantees it only does so once per
-- (rule, enrollment, programStage) tuple. A re-evaluation of the same
-- rule in the same context (e.g. the operator re-opens the enrolment
-- and the engine runs again) returns the previously-created event's
-- UID instead of silently creating a duplicate.
--
-- rule_uid              DHIS2 UID of the program rule that fired.
-- enrollment_uid        DHIS2 UID of the enrolment the rule fired in.
-- program_stage_uid     DHIS2 UID of the stage the created event belongs to.
-- event_uid             DHIS2 UID of the event that was created.
-- created_at            when the auto-creation happened (wall-clock).
--
-- PRIMARY KEY on (rule_uid, enrollment_uid, program_stage_uid) is the
-- idempotency key; INSERT ... ON CONFLICT DO NOTHING keeps the first
-- write and lets concurrent re-evaluations resolve harmlessly.

CREATE TABLE IF NOT EXISTS der.program_rule_created_event (
    rule_uid           VARCHAR(11) NOT NULL,
    enrollment_uid     VARCHAR(11) NOT NULL,
    program_stage_uid  VARCHAR(11) NOT NULL,
    event_uid          VARCHAR(11) NOT NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (rule_uid, enrollment_uid, program_stage_uid),
    CONSTRAINT program_rule_created_event_rule_fmt
        CHECK (rule_uid ~ '^[A-Za-z][A-Za-z0-9]{10}$'),
    CONSTRAINT program_rule_created_event_enrol_fmt
        CHECK (enrollment_uid ~ '^[A-Za-z][A-Za-z0-9]{10}$'),
    CONSTRAINT program_rule_created_event_stage_fmt
        CHECK (program_stage_uid ~ '^[A-Za-z][A-Za-z0-9]{10}$'),
    CONSTRAINT program_rule_created_event_event_fmt
        CHECK (event_uid ~ '^[A-Za-z][A-Za-z0-9]{10}$')
);

CREATE INDEX IF NOT EXISTS idx_prce_event ON der.program_rule_created_event(event_uid);
