import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import {
  OuPicker, useOuContext, Panel, fmtDate, fmtAgo,
  SyncStatusBar, entityTypeIcon, entityTypeLabel, RowMenu,
  JOURNAL_ENTITY_TYPES,
  type RowMenuItem,
} from './shared';
import { LoadingBlock } from '../components/ScreenStates';
import { UiIcon } from '../components/UiIcon';

interface DataRow {
  id: string;
  type: string;
  typeKey: string;
  values: number;
  pending: number;
  updated: string;
}

/** `/admin/data` — Local data overview.
 *
 * Shows what's captured on this edge grouped by data type with counts.
 * Links to the capture surfaces (DHIS2 Core apps) + the Sync module's
 * data table where the per-record view lives. No fake tabs, no overlap
 * with /data/queue. */
export function DataManagement(): JSX.Element {
  const navigate = useNavigate();
  const [ctx] = useOuContext();
  const [si, setSi] = useState<edgeApi.SystemInfo | null>(null);
  const [stats, setStats] = useState<edgeApi.JournalStatsByType | null>(null);
  const [jobs, setJobs] = useState<edgeApi.JobRun[] | null>(null);
  const [drafts, setDrafts] = useState<number | null>(null);

  useEffect(() => {
    Promise.allSettled([
      edgeApi.systemInfo(),
      edgeApi.journalStatsByType(),
      edgeApi.listJobs(50),
      edgeApi.listDrafts(),
    ]).then((r) => {
      if (r[0].status === 'fulfilled') setSi(r[0].value);
      if (r[1].status === 'fulfilled') setStats(r[1].value);
      if (r[2].status === 'fulfilled') setJobs(r[2].value);
      if (r[3].status === 'fulfilled') setDrafts(r[3].value.drafts.length);
    });
  }, []);

  const rows = useMemo((): DataRow[] => {
    if (!stats) return [];
    const lastSuccess = jobs?.find((j) => j.outcome === 'SUCCEEDED' || j.outcome === 'SUCCESS');
    const updated = lastSuccess?.startedAt ?? si?.timestamp ?? new Date().toISOString();
    // §2.3.111 R-AG — iterate the canonical type list rather than
    // Object.entries(stats), so every DER-supported data type is
    // present on the overview even when zero local rows exist.
    // Keep any extra types observed in stats (future compatibility).
    const observed = new Set(Object.keys(stats));
    const all = Array.from(new Set([
      ...JOURNAL_ENTITY_TYPES,
      ...observed,
    ]));
    return all.map((typeKey) => {
      const states = stats[typeKey] ?? {};
      const total = Object.values(states).reduce((a, b) => a + b, 0);
      const pending = (states.PENDING ?? 0) + (states.IN_FLIGHT ?? 0) + (states.RETRYABLE ?? 0);
      return {
        id: typeKey,
        typeKey,
        type: entityTypeLabel(typeKey),
        values: total,
        pending,
        updated,
      };
    });
  }, [stats, jobs, si]);

  if (!si || !stats) return <LoadingBlock testId="loading" />;

  const totalRecords = rows.reduce((a, r) => a + r.values, 0);
  const totalPending = rows.reduce((a, r) => a + r.pending, 0);

  const aggregateCount = rows
    .filter((r) => r.typeKey === 'AGGREGATE_DATA_VALUE' || r.typeKey === 'AGGREGATE_DATASET_COMPLETION')
    .reduce((a, r) => a + r.values, 0);
  const eventCount = rows
    .filter((r) => r.typeKey === 'EVENT')
    .reduce((a, r) => a + r.values, 0);
  const trackerCount = rows
    .filter((r) => r.typeKey === 'TRACKED_ENTITY' || r.typeKey === 'ENROLLMENT'
      || r.typeKey === 'PROGRAM_STAGE_EVENT' || r.typeKey === 'RELATIONSHIP'
      || r.typeKey === 'ENROLMENT_NOTE')
    .reduce((a, r) => a + r.values, 0);
  const syncedCount = Math.max(0, totalRecords - totalPending);

  return (
    <div className="ea-screen">
      <SyncStatusBar
        tone={totalRecords === 0 ? 'muted' : totalPending > 0 ? 'info' : 'success'}
        title="Captured records"
        statusLabel={totalRecords === 0 ? 'No records yet'
          : `${totalRecords.toLocaleString()} captured`}
        subtitle={
          <>
            <span>Data captured locally and tracked by DER.</span>
            {totalPending > 0 && (<>
              <span>·</span>
              <span>Waiting to synchronise <strong>{totalPending.toLocaleString()}</strong></span>
            </>)}
            {drafts !== null && drafts > 0 && (<>
              <span>·</span>
              <span>Drafts <Link to="/data/drafts">{drafts.toLocaleString()}</Link></span>
            </>)}
          </>
        }
      />

      {/* ── Local Data KPI Strip (4 DER-aligned cells) ── */}
      <div className="ea-overview-status" data-test="data-kpi-row">
        <Link to="/data/aggregate"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="Aggregate data values and dataset completions captured locally">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="aggregate" size={16} />
          </span>
          <span className="ea-overview-status-label">Aggregate</span>
          <span className="ea-overview-status-value">{aggregateCount.toLocaleString()}</span>
          <span className="ea-overview-status-sub">Data values &amp; completions</span>
        </Link>

        <Link to="/data/events"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="Single-event program records stored on this edge">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="event" size={16} />
          </span>
          <span className="ea-overview-status-label">Events</span>
          <span className="ea-overview-status-value">{eventCount.toLocaleString()}</span>
          <span className="ea-overview-status-sub">Single-event captures</span>
        </Link>

        <Link to="/data/tracker"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="Tracked entities, enrolments, stage events and relationships">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="tei" size={16} />
          </span>
          <span className="ea-overview-status-label">Tracker</span>
          <span className="ea-overview-status-value">{trackerCount.toLocaleString()}</span>
          <span className="ea-overview-status-sub">Individuals, enrolments &amp; visits</span>
        </Link>

        <Link to={totalPending > 0 ? '/data/queue' : '/data/drafts'}
              className={'ea-overview-status-cell ea-overview-status-cell--' + (totalPending > 0 ? 'warning' : 'success')}
              title="Sync queue and saved drafts">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="edit" size={16} />
          </span>
          <span className="ea-overview-status-label">Sync queue &amp; drafts</span>
          <span className="ea-overview-status-value">
            {totalPending > 0
              ? `${totalPending.toLocaleString()} queued`
              : `${syncedCount.toLocaleString()} synced`}
          </span>
          <span className="ea-overview-status-sub">
            {(drafts ?? 0).toLocaleString()} in-progress draft{(drafts ?? 0) === 1 ? '' : 's'}
          </span>
        </Link>
      </div>

      <OuPicker ctx={ctx} />

      <Panel title="Captured data by type"
             action={
               <Link to="/data/queue?status=ALL" className="ea-link-btn ea-text-xs">
                 View sync queue →
               </Link>
             }>
        {totalRecords > 0 && (
          <div style={{ marginBottom: 12 }}>
            <div className="ea-overview-segbar" role="img"
                 aria-label={`Aggregate ${aggregateCount}, Events ${eventCount}, Tracker ${trackerCount}`}>
              {aggregateCount > 0 && (
                <div className="ea-overview-segbar-seg ea-overview-segbar-seg--primary"
                     style={{ width: `${(aggregateCount / totalRecords) * 100}%` }}
                     title={`Aggregate: ${aggregateCount}`} />
              )}
              {eventCount > 0 && (
                <div className="ea-overview-segbar-seg ea-overview-segbar-seg--teal"
                     style={{ width: `${(eventCount / totalRecords) * 100}%` }}
                     title={`Events: ${eventCount}`} />
              )}
              {trackerCount > 0 && (
                <div className="ea-overview-segbar-seg ea-overview-segbar-seg--success"
                     style={{ width: `${(trackerCount / totalRecords) * 100}%` }}
                     title={`Tracker: ${trackerCount}`} />
              )}
            </div>
            <div className="ea-overview-summary-caption" style={{ marginTop: 6 }}>
              Aggregate {aggregateCount.toLocaleString()} · Events {eventCount.toLocaleString()} · Tracker {trackerCount.toLocaleString()}
            </div>
          </div>
        )}
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--selectable ea-table--nowrap">
            <thead><tr>
              <th scope="col" className="ea-col-w-32"></th>
              <th scope="col">Record type</th>
              <th scope="col" className="ea-col-w-110">Records</th>
              <th scope="col" className="ea-col-w-140">Waiting to synchronise</th>
              <th scope="col" className="ea-col-w-140">Last activity</th>
              <th scope="col" className="ea-col-w-48" aria-label="Actions"></th>
            </tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}
                    onClick={() => navigate(localRouteForType(r.typeKey))}
                    data-test={`data-type-row-${r.typeKey}`}>
                  <td style={{ textAlign: 'center', color: 'var(--der-ink-500)' }} aria-hidden="true"
                      title={r.type}>
                    <UiIcon icon={entityTypeIcon(r.typeKey)} size={18} />
                  </td>
                  <td className="ea-fw-medium">{r.type}</td>
                  <td className="ea-mono">{r.values.toLocaleString()}</td>
                  <td>
                    {r.pending === 0 ? (
                      <span className="ea-text-muted">—</span>
                    ) : (
                      <span className="ea-chip ea-chip--warning">{r.pending.toLocaleString()}</span>
                    )}
                  </td>
                  <td className="ea-text-muted"
                      title={fmtDate(r.updated)}>{fmtAgo(r.updated)}</td>
                  <td className="ea-text-right" onClick={(e) => e.stopPropagation()}>
                    <RowMenu items={rowMenuForType(r.typeKey)} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
    </div>
  );
}

function localRouteForType(typeKey: string): string {
  if (typeKey === 'AGGREGATE_DATA_VALUE' || typeKey === 'AGGREGATE_DATASET_COMPLETION') {
    return '/data/aggregate';
  }
  if (typeKey === 'EVENT' || typeKey === 'SINGLE_EVENT') {
    return '/data/events';
  }
  return '/data/tracker';
}

function rowMenuForType(typeKey: string): ReadonlyArray<RowMenuItem> {
  const localRoute = localRouteForType(typeKey);
  const localLabel = localRoute === '/data/aggregate'
    ? 'Open aggregate capture'
    : localRoute === '/data/events'
      ? 'Open event capture'
      : 'Open tracker capture';
  return [
    { label: localLabel, to: localRoute },
    { label: 'View in sync queue', to: `/data/queue?type=${encodeURIComponent(typeKey)}&status=ALL` },
  ];
}
