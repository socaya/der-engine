import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import {
  Dot, fmtAgo, fmtBytes, entityTypeLabel, SyncStatusBar,
} from './shared';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { UiIcon } from '../components/UiIcon';
import { useOrgUnit } from '../components/OrgUnitContext';
import { SetupChecklist } from '../components/SetupChecklist';

type Tone = 'success' | 'warning' | 'danger' | 'muted' | 'primary';
type OverviewTab = 'activity' | 'actions' | 'health';

function fmtUptime(ms: number | null | undefined): string {
  if (ms == null || ms <= 0) return '—';
  const totalSec = Math.floor(ms / 1000);
  const days = Math.floor(totalSec / 86400);
  const hours = Math.floor((totalSec % 86400) / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  if (days > 0) return `${days}d ${hours}h`;
  if (hours > 0) return `${hours}h ${mins}m`;
  return `${mins}m`;
}

function fmtDuration(ms: number | null | undefined): string {
  if (ms == null) return '—';
  if (ms < 1000) return `${ms} ms`;
  return `${(ms / 1000).toFixed(1)} s`;
}

function isJobSuccess(outcome: string | null | undefined): boolean {
  return outcome === 'SUCCEEDED' || outcome === 'SUCCESS';
}

function jobOutcomeTone(outcome: string | null | undefined): Tone {
  if (isJobSuccess(outcome)) return 'success';
  if (outcome === 'FAILED') return 'danger';
  if (outcome === 'CONFLICT' || outcome === 'DEFERRED' || outcome === 'STARTED') return 'warning';
  return 'muted';
}

function jobOutcomeLabel(outcome: string | null | undefined): string {
  if (isJobSuccess(outcome)) return 'Success';
  if (outcome === 'FAILED') return 'Failed';
  if (outcome === 'STARTED') return 'Running';
  if (outcome === 'SKIPPED') return 'Skipped';
  if (outcome === 'CONFLICT') return 'Conflict';
  if (outcome === 'DEFERRED') return 'Deferred';
  return outcome ?? '—';
}

/**
 * `/` — Professional DER Edge Operations Dashboard.
 *
 * Compact 3-band structure:
 *   1. Single-row command header with live telemetry & quick actions
 *   2. Balanced 3 × 2 equal-width DER KPI grid (6 operational metrics)
 *   3. Single-focus full-width tabbed operations band (Sync activity |
 *      Action queue | Edge health)
 */
export function Workspace(): JSX.Element {
  const { binding: ou } = useOrgUnit();
  const [h, setH] = useState<edgeApi.HealthResponse | null>(null);
  const [si, setSi] = useState<edgeApi.SystemInfo | null>(null);
  const [c, setC] = useState<edgeApi.CompatSnapshot | null>(null);
  const [jobs, setJobs] = useState<edgeApi.JobRun[] | null>(null);
  const [conflicts, setConflicts] = useState<edgeApi.ConflictRow[] | null>(null);
  const [devices, setDevices] = useState<edgeApi.EdgeDeviceRow[] | null>(null);
  const [wfs, setWfs] = useState<edgeApi.CaptureWorkflowSummary[] | null>(null);
  const [stats, setStats] = useState<edgeApi.JournalStatsByType | null>(null);
  const [worker, setWorker] = useState<edgeApi.WorkerHealth | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [t, setT] = useState<Date | null>(null);
  const [settled, setSettled] = useState(false);
  const [tab, setTab] = useState<OverviewTab>('activity');

  const loadAll = useCallback(async (): Promise<void> => {
    const core = await Promise.allSettled([
      edgeApi.health(),
      edgeApi.systemInfo(),
      edgeApi.compat(),
      edgeApi.listJobs(200),
      edgeApi.listConflicts(50),
      edgeApi.listDevices(),
      edgeApi.listWorkflows(),
    ]);
    if (core[0].status === 'fulfilled') setH(core[0].value);
    if (core[1].status === 'fulfilled') setSi(core[1].value);
    if (core[2].status === 'fulfilled') setC(core[2].value);
    if (core[3].status === 'fulfilled') setJobs(core[3].value);
    if (core[4].status === 'fulfilled') setConflicts(core[4].value);
    if (core[5].status === 'fulfilled') setDevices(core[5].value.devices);
    if (core[6].status === 'fulfilled') setWfs(core[6].value.workflows);

    const extra = await Promise.allSettled([
      edgeApi.journalStatsByType(),
      edgeApi.workerHealth(),
    ]);
    if (extra[0].status === 'fulfilled' && extra[0].value) setStats(extra[0].value);
    if (extra[1].status === 'fulfilled' && extra[1].value) setWorker(extra[1].value);

    setT(new Date());
    setSettled(true);
    const first = core.find((x) => x.status === 'rejected');
    if (first && first.status === 'rejected') {
      setErr(first.reason instanceof Error ? first.reason.message : String(first.reason));
    } else {
      setErr(null);
    }
  }, []);

  useEffect(() => { void loadAll(); }, [loadAll]);

  const sync7 = useMemo(() => bucketJobsByDay(jobs ?? [], 7), [jobs]);
  const maxDay = sync7.reduce((m, d) => Math.max(m, d.ok + d.fail + d.conflict), 0);

  const captureMetrics = useMemo(() => {
    const byType = stats ?? {};
    let aggregate = 0;
    let events = 0;
    let tracker = 0;
    let synced = 0;
    let waiting = 0;
    let attention = 0;
    for (const [k, states] of Object.entries(byType)) {
      const s = states ?? {};
      const rowTotal = Object.values(s).reduce((a, b) => a + b, 0);
      if (k === 'AGGREGATE_DATA_VALUE' || k === 'AGGREGATE_DATASET_COMPLETION') {
        aggregate += rowTotal;
      } else if (k === 'EVENT') {
        events += rowTotal;
      } else if (
        k === 'TRACKED_ENTITY' || k === 'ENROLLMENT' || k === 'PROGRAM_STAGE_EVENT'
        || k === 'RELATIONSHIP' || k === 'ENROLMENT_NOTE'
      ) {
        tracker += rowTotal;
      }
      synced += (s.CENTRAL_ACCEPTED ?? 0);
      waiting += (s.PENDING ?? 0) + (s.IN_FLIGHT ?? 0) + (s.RETRYABLE ?? 0) + (s.UNKNOWN_OUTCOME ?? 0);
      attention += (s.CONFLICT_REVIEW ?? 0) + (s.CENTRAL_REJECTED ?? 0);
    }
    const total = aggregate + events + tracker;
    const journalTotal = synced + waiting + attention;
    return { aggregate, events, tracker, total, synced, waiting, attention, journalTotal };
  }, [stats]);

  if (!settled) return <LoadingBlock testId="loading" />;

  const derUp = h ? (h.status === 'UP' || h.status === 'starter-ready' || h.status === 'ready') : null;
  const dhis2Known = c != null;
  const dhis2Up = c?.probeReachable === true;
  const dhis2Configured = Boolean(si?.dhis2?.centralBaseUrl || dhis2Up);
  const dhis2StatusLabel = !dhis2Known ? 'Checking…' : dhis2Up ? 'Online' : 'Offline';
  const dhis2Tone: Tone = !dhis2Known ? 'muted' : dhis2Up ? 'success' : 'warning';

  const dbUp = si ? Boolean(si.database.product || si.database.configured) : null;
  const schedStarted = si?.scheduler?.started === true;

  const conflictList = conflicts ?? [];
  const totalConflicts = conflictList.length;
  const recentJobs = (jobs ?? []).slice(0, 6);
  const totalRuns = (jobs ?? []).length;
  const succeeded = (jobs ?? []).filter((j) => isJobSuccess(j.outcome)).length;
  const failed = (jobs ?? []).filter((j) => j.outcome === 'FAILED').length;
  const reliability = totalRuns ? Math.round((100 * succeeded) / totalRuns) : null;

  const activeWf = (wfs ?? []).filter((x) => x.enabled).length;
  const totalWf = (wfs ?? []).length;

  const storageTotal = si?.storage.totalBytes ?? 0;
  const storageFiles = si?.storage.derDataRootBytes ?? 0;
  const storageDb = si?.storage.derDbSchemaBytes ?? 0;
  const storageFree = si?.storage.usableBytes ?? 0;
  const storageUsed = storageFiles + storageDb;
  const storageUsedPct = storageTotal > 0 ? Math.round((100 * (storageTotal - storageFree)) / storageTotal) : null;

  const uptimeText = fmtUptime(si?.runtime?.uptimeMillis);
  const approvedDevices = (devices ?? []).filter((d) => d.status === 'APPROVED');
  const pendingDevices = (devices ?? []).filter((d) => d.status === 'PENDING');

  const allOps = derUp === true && dhis2Up && dbUp === true && schedStarted;
  const heroTone: Tone = allOps ? 'success' : derUp === false ? 'danger' : 'warning';
  const heroLabel = allOps
    ? 'Connected to Central DHIS2'
    : derUp === false
      ? (h?.status ?? 'Service degraded')
      : dhis2Known && !dhis2Up
        ? 'Offline (Central DHIS2 unreachable)'
        : 'Attention needed';

  const syncRatePct = captureMetrics.journalTotal > 0
    ? Math.round((100 * captureMetrics.synced) / captureMetrics.journalTotal)
    : null;

  // Build unified action queue rows
  const actionRows: Array<{
    key: string;
    category: string;
    title: string;
    detail: string;
    tone: Tone;
    to: string;
    cta: string;
  }> = [];

  if (worker != null && !worker.enabled) {
    actionRows.push({
      key: 'worker-paused',
      category: 'Sync worker',
      title: 'Automatic push paused',
      detail: 'Resume worker to drain queued records',
      tone: 'warning',
      to: '/sync/worker',
      cta: 'Open worker →',
    });
  }
  for (const d of pendingDevices) {
    actionRows.push({
      key: `device-${d.deviceId}`,
      category: 'Device approval',
      title: d.displayName || `${d.deviceId.slice(0, 8)}…`,
      detail: `${d.formFactor ?? 'Device'} awaiting approval`,
      tone: 'warning',
      to: '/devices?filter=PENDING',
      cta: 'Review →',
    });
  }
  for (const cf of conflictList) {
    actionRows.push({
      key: `conflict-${cf.operationId}`,
      category: 'Sync conflict',
      title: entityTypeLabel(cf.entityType),
      detail: cf.entityRef,
      tone: 'danger',
      to: `/conflicts/${cf.operationId}`,
      cta: 'Resolve →',
    });
  }

  const probeMs = si?.dhis2?.probeDurationMs;
  const storageTone: Tone = storageUsedPct != null && storageUsedPct >= 85
    ? 'danger'
    : storageUsedPct != null && storageUsedPct >= 70
      ? 'warning'
      : 'success';

  const healthRows: Array<{
    key: string;
    component: string;
    status: string;
    tone: Tone;
    summary: string;
    to: string;
  }> = [
    {
      key: 'der',
      component: 'DER Server',
      status: derUp ? 'Running' : (h?.status ?? 'Unavailable'),
      tone: derUp ? 'success' : 'danger',
      summary: `${si ? `v${si.build.version}` : '—'}${uptimeText !== '—' ? ` · Uptime ${uptimeText}` : ''}`,
      to: '/system/information',
    },
    {
      key: 'dhis2',
      component: 'Central DHIS2',
      status: dhis2StatusLabel,
      tone: dhis2Tone,
      summary: `${c?.centralVersion ? `v${c.centralVersion}` : 'Version unknown'}${probeMs != null ? ` · ${probeMs} ms` : ''}`,
      to: '/dhis2',
    },
    {
      key: 'db',
      component: 'PostgreSQL',
      status: dbUp ? 'Operational' : 'Unavailable',
      tone: dbUp ? 'success' : 'danger',
      summary: `${si?.database.product ?? 'Local database'}${si?.database.migrationCount != null ? ` · ${si.database.migrationCount} migrations` : ''}`,
      to: '/monitoring/health',
    },
    {
      key: 'scheduler',
      component: 'Scheduler',
      status: schedStarted ? 'Running' : 'Stopped',
      tone: schedStarted ? 'success' : 'warning',
      summary: `${si?.scheduler.totalJobs ?? 0} scheduled jobs · ${reliability != null ? `${reliability}% reliability` : 'No runs'}`,
      to: '/sync/history',
    },
    {
      key: 'worker',
      component: 'Sync worker',
      status: worker ? (worker.enabled ? 'Active' : 'Paused') : 'Unknown',
      tone: worker ? (worker.enabled ? 'success' : 'warning') : 'muted',
      summary: `${captureMetrics.waiting.toLocaleString()} queued · ${captureMetrics.synced.toLocaleString()} accepted`,
      to: '/sync/worker',
    },
    {
      key: 'devices',
      component: 'Client devices',
      status: `${approvedDevices.length} approved`,
      tone: pendingDevices.length > 0 ? 'warning' : 'success',
      summary: pendingDevices.length > 0 ? `${pendingDevices.length} pending approval` : 'No pending enrolments',
      to: '/devices',
    },
    {
      key: 'workflows',
      component: 'Workflows',
      status: `${activeWf} / ${totalWf} active`,
      tone: activeWf > 0 ? 'success' : 'muted',
      summary: `${totalWf} configured templates`,
      to: '/workflows',
    },
    {
      key: 'storage',
      component: 'Edge storage',
      status: storageUsedPct != null ? `${storageUsedPct}% used` : 'Unknown',
      tone: storageTone,
      summary: si
        ? `${fmtBytes(storageFree)} free of ${fmtBytes(storageTotal)} · DB ${fmtBytes(storageDb)} · Files ${fmtBytes(storageFiles)}`
        : '—',
      to: '/monitoring/storage',
    },
  ];

  return (
    <div className="ea-screen ea-overview" data-test="workspace-overview">
      {/* ── Band 1: Compact Command Header ── */}
      <SyncStatusBar
        tone={heroTone}
        title={ou?.bound ? (ou.orgUnitDisplayName ?? 'DER Server') : 'DER Server'}
        statusLabel={heroLabel}
        subtitle={
          <>
            {si && <span>DER <strong>{si.build.version}</strong></span>}
            {c?.centralVersion && (<><span>·</span><span>DHIS2 <strong>{c.centralVersion}</strong></span></>)}
            {uptimeText !== '—' && (<><span>·</span><span>Uptime <strong>{uptimeText}</strong></span></>)}
            {reliability != null && (
              <>
                <span>·</span>
                <span>Reliability <strong>{reliability}%</strong> ({totalRuns})</span>
              </>
            )}
            {t && (<><span>·</span><span>Updated {fmtAgo(t.toISOString())}</span></>)}
          </>
        }
        actions={
          <>
            <button
              type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              data-test="workspace-refresh"
              onClick={() => { void loadAll(); }}
            >
              <UiIcon icon="refresh" size={14} /><span>Refresh</span>
            </button>
            <Link to="/data/queue" className="ea-btn ea-btn--primary ea-btn--sm">
              <UiIcon icon="data-queue" size={14} /><span>Sync queue</span>
            </Link>
          </>
        }
      />

      {ou != null && (
        <SetupChecklist
          dhis2Configured={dhis2Configured}
          dhis2Reachable={dhis2Up}
          facilityBound={Boolean(ou.bound)}
          facilityName={ou.orgUnitDisplayName}
          hasSyncedJobs={totalRuns > 0}
          approvedDeviceCount={approvedDevices.length}
        />
      )}

      {err && (
        <ErrorBlock title="Some status checks failed" testId="err-workspace">
          {err}
        </ErrorBlock>
      )}

      {/* ── Band 2: Balanced 3 × 2 DER KPI Grid ── */}
      <div className="ea-dash-kpis" data-test="workspace-status-row">
        <KpiCell
          testId="status-cell-local-records"
          label="Local records"
          value={captureMetrics.total.toLocaleString()}
          tone={derUp ? 'success' : 'warning'}
          meta={`${captureMetrics.aggregate.toLocaleString()} agg · ${captureMetrics.events.toLocaleString()} evt · ${captureMetrics.tracker.toLocaleString()} trk`}
          to="/data"
        />
        <KpiCell
          testId="status-cell-sync-delivery"
          label="Sync delivery"
          value={syncRatePct != null ? `${syncRatePct}%` : (captureMetrics.waiting > 0 ? `${captureMetrics.waiting} queued` : 'All synced')}
          tone={captureMetrics.waiting > 0 ? 'primary' : 'success'}
          meta={`${captureMetrics.synced.toLocaleString()} accepted · ${captureMetrics.waiting.toLocaleString()} queued${worker ? ` · ${worker.enabled ? 'Active' : 'Paused'}` : ''}`}
          to="/data/queue"
        />
        <KpiCell
          testId="status-cell-needs-review"
          label="Needs review"
          value={totalConflicts > 0 ? `${totalConflicts}` : '0'}
          tone={totalConflicts > 0 ? 'danger' : 'success'}
          meta={totalConflicts > 0
            ? `${totalConflicts} conflict${totalConflicts === 1 ? '' : 's'} awaiting decision`
            : 'No unresolved conflicts'}
          to="/conflicts"
        />
        <KpiCell
          testId="status-cell-central-dhis2"
          label="Central DHIS2"
          value={dhis2StatusLabel}
          tone={dhis2Tone}
          meta={!dhis2Known
            ? 'Checking connection…'
            : dhis2Up
              ? `${c?.centralVersion ?? 'Connected'}${probeMs != null ? ` · ${probeMs} ms` : ''}`
              : 'Unreachable · operating offline'}
          to="/dhis2"
        />
        <KpiCell
          testId="status-cell-devices-workflows"
          label="Devices & workflows"
          value={`${approvedDevices.length} approved`}
          tone={pendingDevices.length > 0 ? 'warning' : 'success'}
          meta={`${pendingDevices.length > 0 ? `${pendingDevices.length} pending approval` : '0 pending'} · ${activeWf} / ${totalWf} active`}
          to="/devices"
        />
        <KpiCell
          testId="status-cell-edge-storage"
          label="Edge storage"
          value={storageUsedPct != null ? `${storageUsedPct}% used` : (si ? fmtBytes(storageUsed) : '—')}
          tone={storageTone}
          meta={si
            ? `${fmtBytes(storageFree)} free of ${fmtBytes(storageTotal)} · DB ${fmtBytes(storageDb)}`
            : 'Storage metrics unavailable'}
          to="/monitoring/storage"
        />
      </div>

      {/* ── Band 3: Single-Focus Full-Width Tabbed Operations Band ── */}
      <nav className="ea-dash-tabs" role="tablist" aria-label="Overview sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'activity'}
          data-test="overview-tab-activity"
          className={`ea-dash-tab${tab === 'activity' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('activity')}
        >
          Sync activity
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'actions'}
          data-test="overview-tab-actions"
          className={`ea-dash-tab${tab === 'actions' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('actions')}
        >
          Action queue ({actionRows.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'health'}
          data-test="overview-tab-health"
          className={`ea-dash-tab${tab === 'health' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('health')}
        >
          Edge health
        </button>
      </nav>

      {tab === 'activity' && (
        <section className="ea-dash-section" data-test="chart-sync-activity">
          <div className="ea-dash-section-bar">
            <div className="ea-overview-panel-meta">
              <LegendSwatch tone="success" label={`${succeeded} succeeded`} />
              <LegendSwatch tone="danger" label={`${failed} failed`} />
              {reliability != null && <span>· {reliability}% reliability (7d)</span>}
            </div>
            <Link to="/sync/history" className="ea-overview-link">Full history →</Link>
          </div>

          <SyncActivityChart days={sync7} max={maxDay} />

          {recentJobs.length > 0 && (
            <table className="ea-dash-table" data-test="overview-recent-jobs">
              <thead>
                <tr>
                  <th style={{ width: '28%' }}>Job</th>
                  <th style={{ width: '14%' }}>Outcome</th>
                  <th style={{ width: '26%' }}>Started</th>
                  <th style={{ width: '14%' }}>Duration</th>
                  <th style={{ width: '18%' }}>Trigger</th>
                </tr>
              </thead>
              <tbody>
                {recentJobs.map((j, i) => (
                  <tr key={j.runId ?? i}>
                    <td className="ea-mono">{j.jobName}</td>
                    <td>
                      <span className={`ea-dash-tone ea-dash-tone--${jobOutcomeTone(j.outcome)}`}>
                        {jobOutcomeLabel(j.outcome)}
                      </span>
                    </td>
                    <td>{fmtAgo(j.startedAt)}</td>
                    <td>{fmtDuration(j.durationMs)}</td>
                    <td>{j.triggeredBy}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}

      {tab === 'actions' && (
        <section className="ea-dash-section" data-test="action-center">
          {actionRows.length === 0 ? (
            <p className="ea-dash-empty" data-test="action-center-empty">
              No pending actions.
            </p>
          ) : (
            <table className="ea-dash-table">
              <thead>
                <tr>
                  <th style={{ width: '16%' }}>Type</th>
                  <th style={{ width: '26%' }}>Item</th>
                  <th>Reference</th>
                  <th style={{ width: '120px', textAlign: 'right' }} />
                </tr>
              </thead>
              <tbody>
                {actionRows.map((row) => (
                  <tr key={row.key}>
                    <td>
                      <span className={`ea-dash-tone ea-dash-tone--${row.tone}`}>
                        {row.category}
                      </span>
                    </td>
                    <td><strong>{row.title}</strong></td>
                    <td className="ea-mono">{row.detail}</td>
                    <td style={{ textAlign: 'right' }}>
                      <Link to={row.to} className="ea-overview-link">{row.cta}</Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}

      {tab === 'health' && (
        <section className="ea-dash-section" data-test="summary-resources">
          <table className="ea-dash-table">
            <thead>
              <tr>
                <th style={{ width: '20%' }}>Component</th>
                <th style={{ width: '18%' }}>Status</th>
                <th>Details</th>
                <th style={{ width: '80px', textAlign: 'right' }} />
              </tr>
            </thead>
            <tbody>
              {healthRows.map((row) => (
                <tr key={row.key}>
                  <td><strong>{row.component}</strong></td>
                  <td>
                    <span className={`ea-dash-tone ea-dash-tone--${row.tone}`}>
                      <Dot tone={row.tone === 'primary' ? 'muted' : row.tone} />
                      {row.status}
                    </span>
                  </td>
                  <td>{row.summary}</td>
                  <td style={{ textAlign: 'right' }}>
                    <Link to={row.to} className="ea-overview-link">Open →</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </div>
  );
}

// ───────────────────── helpers ─────────────────────────────────

function KpiCell(props: {
  testId: string;
  label: string;
  value: string;
  tone: Tone;
  meta: string;
  to: string;
}): JSX.Element {
  return (
    <Link to={props.to} className="ea-dash-kpi" data-test={props.testId}>
      <span className="ea-dash-kpi-label">{props.label}</span>
      <span className="ea-dash-kpi-value">
        <Dot tone={props.tone === 'primary' ? 'muted' : props.tone} />
        {props.value}
      </span>
      <span className="ea-dash-kpi-meta" title={props.meta}>{props.meta}</span>
    </Link>
  );
}

function LegendSwatch({ tone, label }: { tone: Tone; label: string }): JSX.Element {
  return (
    <span className="ea-overview-legend">
      <span className={'ea-overview-legend-swatch ea-overview-legend-swatch--' + tone} aria-hidden="true" />
      {label}
    </span>
  );
}

interface DayBucket { readonly dayLabel: string; readonly ok: number; readonly fail: number; readonly conflict: number }

function bucketJobsByDay(jobs: ReadonlyArray<edgeApi.JobRun>, days: number): ReadonlyArray<DayBucket> {
  const now = new Date();
  const buckets: DayBucket[] = [];
  for (let i = days - 1; i >= 0; i--) {
    const d = new Date(now.getFullYear(), now.getMonth(), now.getDate() - i);
    buckets.push({
      dayLabel: d.toLocaleDateString(undefined, { weekday: 'short' }),
      ok: 0, fail: 0, conflict: 0,
    });
  }
  const midnight = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const DAY = 86_400_000;
  for (const j of jobs) {
    const t = Date.parse(j.startedAt);
    if (!Number.isFinite(t)) continue;
    const diffDays = Math.floor((midnight - new Date(t).setHours(0, 0, 0, 0)) / DAY);
    const idx = days - 1 - diffDays;
    if (idx < 0 || idx >= days) continue;
    if (isJobSuccess(j.outcome)) (buckets[idx] as { ok: number }).ok += 1;
    else if (j.outcome === 'FAILED') (buckets[idx] as { fail: number }).fail += 1;
    else if (j.outcome === 'CONFLICT' || j.outcome === 'DEFERRED') (buckets[idx] as { conflict: number }).conflict += 1;
    else (buckets[idx] as { fail: number }).fail += 1;
  }
  return buckets;
}

function SyncActivityChart({ days, max }: { days: ReadonlyArray<DayBucket>; max: number }): JSX.Element {
  const safeMax = Math.max(1, max);
  const CHART_W = 920;
  const CHART_H = 152;
  const PAD_L = 32;
  const PAD_R = 6;
  const PAD_T = 8;
  const PAD_B = 24;
  const plotW = CHART_W - PAD_L - PAD_R;
  const plotH = CHART_H - PAD_T - PAD_B;
  const slotW = plotW / days.length;
  const barW = slotW * 0.52;
  const gap = slotW * 0.48;

  const tickValues = niceTicks(safeMax, 3);
  const yScale = (v: number): number => PAD_T + plotH - (v / safeMax) * plotH;

  return (
    <div className="ea-overview-chart">
      <svg
        role="img"
        aria-label="Synchronisation activity for the last 7 days, stacked bar chart"
        viewBox={`0 0 ${CHART_W} ${CHART_H}`}
        preserveAspectRatio="xMidYMid meet"
        style={{ width: '100%', height: 'auto', maxHeight: 165, display: 'block' }}
      >
        {tickValues.map((t) => {
          const y = yScale(t);
          return (
            <g key={t}>
              <line x1={PAD_L} x2={CHART_W - PAD_R} y1={y} y2={y}
                    stroke="var(--der-border-subtle, #eaeff5)"
                    strokeWidth="1"
                    shapeRendering="crispEdges" />
              <text x={PAD_L - 8} y={y + 4}
                    fontSize="11" textAnchor="end"
                    fill="var(--der-ink-500, #52627a)">
                {t}
              </text>
            </g>
          );
        })}

        {days.map((d, i) => {
          const x = PAD_L + i * (barW + gap) + gap / 2;
          let yCursor = PAD_T + plotH;
          const segments: JSX.Element[] = [];
          const push = (value: number, fill: string, tooltip: string): void => {
            if (value <= 0) return;
            const hSeg = (value / safeMax) * plotH;
            yCursor -= hSeg;
            segments.push(
              <rect key={fill + value} x={x} y={yCursor}
                    width={barW} height={hSeg}
                    fill={fill} rx={2}>
                <title>{tooltip}</title>
              </rect>
            );
          };
          push(d.ok, 'var(--der-success)', `${d.dayLabel} · succeeded ${d.ok}`);
          push(d.fail, 'var(--der-danger)', `${d.dayLabel} · failed ${d.fail}`);
          push(d.conflict, 'var(--der-warning)', `${d.dayLabel} · conflict ${d.conflict}`);

          return (
            <g key={i}>
              {segments.length > 0 ? segments : (
                <rect x={x} y={PAD_T + plotH - 2}
                      width={barW} height={2}
                      fill="var(--der-border-subtle, #eaeff5)" />
              )}
              <text x={x + barW / 2}
                    y={CHART_H - 5}
                    fontSize="11.5"
                    textAnchor="middle"
                    fill="var(--der-ink-500, #52627a)">
                {d.dayLabel}
              </text>
            </g>
          );
        })}

        <line x1={PAD_L} x2={CHART_W - PAD_R}
              y1={PAD_T + plotH} y2={PAD_T + plotH}
              stroke="var(--der-border, #d8dee8)"
              strokeWidth="1"
              shapeRendering="crispEdges" />
      </svg>
    </div>
  );
}

function niceTicks(max: number, steps: number): number[] {
  if (max <= 0) return [0];
  const roughStep = max / steps;
  const magnitude = Math.pow(10, Math.floor(Math.log10(roughStep)));
  const normalised = roughStep / magnitude;
  const niceStep = (normalised <= 1 ? 1
    : normalised <= 2 ? 2
    : normalised <= 5 ? 5 : 10) * magnitude;
  const out: number[] = [];
  for (let v = 0; v <= max + 0.0001; v += niceStep) {
    out.push(Math.round(v * 1e6) / 1e6);
  }
  return out;
}
