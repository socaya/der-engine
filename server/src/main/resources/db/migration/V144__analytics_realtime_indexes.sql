-- V144 — Real-time on-edge analytics performance indexes & PI source_uid backfill.
--
-- Supports sub-second real-time aggregate, event, tracker, and Program Indicator
-- evaluation on edge hardware without table scans, and fixes any previously
-- imported DHIS2 program indicators whose source_uid was stored as NULL.

-- 1. Tracker events: fast (program, ou, date) range scan + JSONB data_values GIN lookup
CREATE INDEX IF NOT EXISTS ix_edge_tracker_event_prog_ou_date
    ON der.edge_tracker_event (program_uid, org_unit_uid, occurred_date DESC);

CREATE INDEX IF NOT EXISTS ix_edge_tracker_event_dv_gin
    ON der.edge_tracker_event USING GIN (data_values);

-- 2. Enrollments & Tracked Entity attributes: fast (program, ou, date) + JSONB GIN
CREATE INDEX IF NOT EXISTS ix_edge_enrollment_prog_ou_date
    ON der.edge_enrollment (program_uid, org_unit_uid, enrollment_date DESC);

CREATE INDEX IF NOT EXISTS ix_tracked_entity_attrs_gin
    ON der.tracked_entity USING GIN (attributes);

-- 3. Single-event tables: fast (program, ou, occurred_at) + batch event_data_value lookup
CREATE INDEX IF NOT EXISTS ix_event_prog_ou_occurred
    ON der.event (program_uid, org_unit_uid, occurred_at DESC);

CREATE INDEX IF NOT EXISTS ix_event_data_value_event_de
    ON der.event_data_value (event_id, data_element_uid);

-- 4. Aggregate data values: fast analytics (dx, pe, ou) scan
CREATE INDEX IF NOT EXISTS ix_aggregate_dv_de_pe_ou
    ON der.aggregate_data_value (data_element_uid, period_iso, org_unit_uid);

-- 5. Contribution ledger: fast single-cell re-materialisation index for eligible committed rows
CREATE INDEX IF NOT EXISTS ix_analytics_contrib_cell_eligible
    ON der.analytics_contribution (metric_id, definition_version, period_key, org_unit_uid, dimension_key)
    WHERE eligibility = TRUE AND source_state = 'COMMITTED';

-- 6. Backfill source_uid for any DHIS2 program indicators imported before source_uid wiring
UPDATE der.analytics_definition d
   SET source_uid = m.dhis2_uid,
       updated_at = now()
  FROM der.metadata_catalog_item m
 WHERE m.resource = 'programIndicators'
   AND (d.source_uid IS NULL OR d.source_uid = '')
   AND (
        d.code = 'DHIS2_PI_' || m.dhis2_uid
        OR (m.payload->>'code' IS NOT NULL
            AND m.payload->>'code' <> ''
            AND d.code = 'DHIS2_PI_' || (m.payload->>'code'))
   );
