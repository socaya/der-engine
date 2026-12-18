import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import {
  Dot, fmtAgo, fmtBytes, humaniseJob, entityTypeLabel, SyncStatusBar, Status,
} from './shared';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { UiIcon, type UiIconId } from '../components/UiIcon';

/* Admin UI prefixes brand assets with __DER_ADMIN_BASE__ so the same
 * bundle serves cleanly from /admin/ in production and / in dev. */
const ADMIN_BASE: string =
  typeof __DER_ADMIN_BASE__ !== 'undefined' ? __DER_ADMIN_BASE__ : '/';
const DHIS2_ICON = ADMIN_BASE + 'assets/dhis2-icon.svg';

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

function isJobSuccess(outcome: string | null | undefined): boolean {
  return outcome === 'SUCCEEDED' || outcome === 'SUCCESS';
}

export function Workspace(): JSX.Element {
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
      } else if (k === 'TRACKED_ENTITY' || k === 'ENROLLMENT' || k === 'PROGRAM_STAGE_EVENT' || k === 'RELATIONSHIP' || k === 'ENROLMENT_NOTE') {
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
  const dhis2StatusLabel = !dhis2Known ? 'Checking…' : dhis2Up ? 'Reachable' : 'Unreachable';
  const dhis2Tone: Tone = !dhis2Known ? 'muted' : dhis2Up ? 'success' : 'warning';

  const dbUp = si ? Boolean(si.database.product || si.database.configured) : null;
  const schedStarted = si?.scheduler?.started === true;

  const totalConflicts = (conflicts ?? []).length;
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
  const storageOther = Math.max(0, storageTotal - storageUsed - storageFree);

  const heapUsed = si?.runtime?.heapUsedBytes ?? 0;
  const heapMax = si?.runtime?.heapMaxBytes ?? 0;
  const uptimeText = fmtUptime(si?.runtime?.uptimeMillis);

  const approvedDevices = (devices ?? []).filter((d) => d.status === 'APPROVED');
  const pendingDevices = (devices ?? []).filter((d) => d.status === 'PENDING');

  const allOps = derUp === true && dhis2Up && dbUp === true && schedStarted;
  const heroTone: Tone = allOps ? 'success'
    : derUp === false ? 'danger' : 'warning';
  const heroLabel = allOps ? 'All systems operational'
    : derUp === false ? (h?.status ?? 'Degraded')
    : dhis2Known && !dhis2Up ? 'Offline-first mode (Central unreachable)'
    : 'Partial outage';

  const recentJobs = (jobs ?? []).slice(0, 12);
  const topConflicts = (conflicts ?? []).slice(0, 4);
  const syncRatePct = captureMetrics.journalTotal > 0
    ? Math.round((100 * captureMetrics.synced) / captureMetrics.journalTotal)
    : null;

  return (
    <div className="ea-screen ea-overview" data-test="workspace-overview">

      {/* ── Block 1 — DER-standard SyncStatusBar operational header ── */}
      <SyncStatusBar
        tone={heroTone}
        title="DER Server"
        statusLabel={heroLabel}
        subtitle={
          <>
            {si && <span>Version <strong>{si.build.version}</strong></span>}
            {c?.centralVersion && (<><span>·</span><span>DHIS2 <strong>{c.centralVersion}</strong></span></>)}
            {uptimeText !== '—' && (<><span>·</span><span>Uptime <strong>{uptimeText}</strong></span></>)}
            {reliability != null && (
              <>
                <span>·</span>
                <span title={`${succeeded} of ${totalRuns} tracked job runs succeeded`}>
                  Recent sync success <strong>{reliability}%</strong> ({totalRuns} runs)
                </span>
              </>
            )}
            {t && (<><span>·</span><span>Updated {fmtAgo(t.toISOString())}</span></>)}
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    data-test="workspace-refresh"
                    onClick={() => { void loadAll(); }}>
              <UiIcon icon="refresh" size={14} /><span>Refresh</span>
            </button>
            <Link to="/data/queue" className="ea-btn ea-btn--primary ea-btn--sm">
              <UiIcon icon="data-queue" size={14} /><span>Sync queue</span>
            </Link>
          </>
        }
      />

      {err && (
        <ErrorBlock title="Partial load" testId="err-workspace">
          {err}
        </ErrorBlock>
      )}

      {/* ── Block 2 — 4 Real DER Pillar KPI Cells ── */}
      <div className="ea-overview-status" data-test="workspace-status-row">
        <StatusCell
          icon="aggregate"
          label="Captured records"
          value={captureMetrics.total > 0
            ? `${captureMetrics.total.toLocaleString()} local`
            : (derUp ? 'Ready for capture' : 'Unavailable')}
          tone={derUp ? 'success' : 'warning'}
          detail={captureMetrics.total > 0
            ? `${captureMetrics.aggregate.toLocaleString()} aggregate · ${captureMetrics.events.toLocaleString()} events · ${captureMetrics.tracker.toLocaleString()} tracker`
            : 'Local PostgreSQL store is ready to accept Aggregate, Event, and Tracker captures.'}
          to="/data"
        />
        <StatusCell
          icon="data-queue"
          label="Durable sync outbox"
          value={captureMetrics.waiting > 0
            ? `${captureMetrics.waiting.toLocaleString()} waiting`
            : 'All synced'}
          tone={captureMetrics.waiting > 0 ? 'primary' : 'success'}
          detail={
            `${captureMetrics.synced.toLocaleString()} accepted by Central`
            + (syncRatePct != null ? ` (${syncRatePct}%)` : '')
            + (worker ? ` · Worker ${worker.enabled ? 'running' : 'paused'}` : '')
          }
          to="/data/queue"
        />
        <StatusCell
          icon="attention"
          label="Conflicts & review"
          value={totalConflicts > 0
            ? `${totalConflicts} conflict${totalConflicts === 1 ? '' : 's'}`
            : 'All clear'}
          tone={totalConflicts > 0 ? 'warning' : 'success'}
          detail={totalConflicts > 0
            ? 'Competing edits or central rejections awaiting operator resolution.'
            : 'No unresolved conflicts. Local workflow assembly is consistent with Central.'}
          to="/conflicts"
        />
        <StatusCell
          brandImg={DHIS2_ICON}
          label="Central DHIS2"
          value={dhis2StatusLabel}
          tone={dhis2Tone}
          detail={!dhis2Known
            ? 'Checking Central DHIS2 connection…'
            : dhis2Up
              ? `Central DHIS2 ${c?.centralVersion ?? ''} connected over WAN.`
              : 'Central DHIS2 is unreachable. Local capture and peer handoff continue offline.'}
          to="/dhis2"
        />
      </div>

      {/* ── Block 3 — Two-Column Dashboard (Left: Chart + Recent Sync Activity; Right: Resources + Conflicts/Quick Access) ── */}
      <div className="ea-overview-dashboard">
        {/* Left column (2fr): 7-day Sync Activity Chart + Recent Sync Activity directly underneath */}
        <div className="ea-overview-col">
          <section className="ea-overview-panel ea-overview-panel--main"
                   data-test="chart-sync-activity">
            <header className="ea-overview-panel-head">
              <h2>Synchronisation activity · 7 days</h2>
              <div className="ea-overview-panel-meta">
                <LegendSwatch tone="success" label={`${succeeded} succeeded`} />
                <LegendSwatch tone="danger" label={`${failed} failed`} />
                <Link to="/sync/history" className="ea-overview-link">Full history →</Link>
              </div>
            </header>
            <SyncActivityChart days={sync7} max={maxDay} />
            {captureMetrics.journalTotal > 0 && (
              <div style={{ marginTop: 16, paddingTop: 14, borderTop: '1px solid var(--der-border-subtle)' }}>
                <SummaryRow
                  icon="data-queue"
                  label="Outbox reconciliation"
                  metric={`${syncRatePct ?? 0}% synced to Central`}
                  to="/data/queue"
                  caption={`${captureMetrics.synced.toLocaleString()} synced · ${captureMetrics.waiting.toLocaleString()} queued · ${captureMetrics.attention.toLocaleString()} needs review`}
                  segments={[
                    { label: `Synced · ${captureMetrics.synced}`, value: captureMetrics.synced, tone: 'success' },
                    { label: `Queued · ${captureMetrics.waiting}`, value: captureMetrics.waiting, tone: 'primary' },
                    { label: `Needs review · ${captureMetrics.attention}`, value: captureMetrics.attention, tone: 'warning' },
                  ]}
                />
              </div>
            )}
          </section>

          <section className="ea-overview-panel ea-overview-panel--main"
                   data-test="activity-feed">
            <header className="ea-overview-panel-head">
              <h2>Recent sync activity</h2>
              <Link to="/sync/history" className="ea-overview-link">Full history →</Link>
            </header>
            {recentJobs.length === 0 ? (
              <p className="ea-overview-list-empty">No sync runs recorded yet.</p>
            ) : (
              <table className="ea-overview-table">
                <thead>
                  <tr>
                    <th scope="col">Job</th>
                    <th scope="col">Outcome</th>
                    <th scope="col">Trigger</th>
                    <th scope="col">Started</th>
                  </tr>
                </thead>
                <tbody>
                  {recentJobs.map((j) => (
                    <tr key={j.runId}>
                      <td>{humaniseJob(j.jobName)}</td>
                      <td>
                        <Status tone={isJobSuccess(j.outcome) ? 'success'
                          : j.outcome === 'FAILED' ? 'danger' : 'muted'}>
                          {isJobSuccess(j.outcome) ? 'Succeeded' : j.outcome}
                        </Status>
                      </td>
                      <td className="ea-text-muted">{j.triggeredBy}</td>
                      <td className="ea-text-muted">{fmtAgo(j.startedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        </div>

        {/* Right column (1fr): Workflows & Site Resources + Conflicts / Quick Access */}
        <div className="ea-overview-col">
          <section className="ea-overview-panel ea-overview-panel--summary"
                   data-test="summary-resources">
            <header className="ea-overview-panel-head">
              <h2>Workflows &amp; site resources</h2>
            </header>

            {captureMetrics.total > 0 && (
              <SummaryRow
                icon="aggregate"
                label="DHIS2 capture mix"
                metric={`${captureMetrics.total.toLocaleString()} records`}
                to="/data"
                caption={`Aggregate ${captureMetrics.aggregate} · Events ${captureMetrics.events} · Tracker ${captureMetrics.tracker}`}
                segments={[
                  { label: `Aggregate · ${captureMetrics.aggregate}`, value: captureMetrics.aggregate, tone: 'primary' },
                  { label: `Events · ${captureMetrics.events}`, value: captureMetrics.events, tone: 'teal' },
                  { label: `Tracker · ${captureMetrics.tracker}`, value: captureMetrics.tracker, tone: 'success' },
                ]}
              />
            )}

            <SummaryRow
              icon="cog"
              label="Workflows"
              metric={`${activeWf} / ${totalWf} active`}
              to="/workflows"
              segments={[
                { label: 'Active', value: activeWf, tone: 'success' },
                { label: 'Disabled', value: Math.max(0, totalWf - activeWf), tone: 'muted' },
              ]}
            />
            <SummaryRow
              icon="tablet"
              label="Devices"
              metric={`${approvedDevices.length} approved`}
              to="/devices"
              caption={pendingDevices.length > 0
                ? `${pendingDevices.length} pending approval`
                : undefined}
              segments={[
                { label: 'Approved', value: approvedDevices.length, tone: 'success' },
                { label: 'Pending', value: pendingDevices.length, tone: 'warning' },
              ]}
            />
            <SummaryRow
              icon="storage"
              label="Storage"
              metric={si ? `${fmtBytes(storageUsed)} used` : 'Unknown'}
              to="/monitoring/storage"
              caption={si ? `${fmtBytes(storageFree)} free of ${fmtBytes(storageTotal)}` : undefined}
              segments={[
                { label: `DER files · ${fmtBytes(storageFiles)}`, value: storageFiles, tone: 'primary' },
                { label: `PostgreSQL · ${fmtBytes(storageDb)}`, value: storageDb, tone: 'teal' },
                { label: `Other · ${fmtBytes(storageOther)}`, value: storageOther, tone: 'warning' },
                { label: `Free · ${fmtBytes(storageFree)}`, value: storageFree, tone: 'muted' },
              ]}
            />
            {heapMax > 0 && (
              <SummaryRow
                icon="health"
                label="Server memory"
                metric={`${fmtBytes(heapUsed)} / ${fmtBytes(heapMax)}`}
                to="/monitoring/health"
                segments={[
                  { label: `Heap used · ${fmtBytes(heapUsed)}`, value: heapUsed, tone: 'teal' },
                  { label: `Available · ${fmtBytes(Math.max(0, heapMax - heapUsed))}`, value: Math.max(0, heapMax - heapUsed), tone: 'muted' },
                ]}
              />
            )}
          </section>

          <section className="ea-overview-panel ea-overview-panel--summary"
                   data-test="quick-actions">
            <header className="ea-overview-panel-head">
              <h2>{topConflicts.length > 0 ? `Conflicts needing review (${totalConflicts})` : 'Quick access'}</h2>
              {topConflicts.length > 0 && (
                <Link to="/conflicts" className="ea-overview-link">Review all →</Link>
              )}
            </header>
            {topConflicts.length > 0 && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginBottom: 12 }}>
                {topConflicts.map((cf) => (
                  <Link key={cf.operationId}
                        to={`/conflicts/${cf.operationId}`}
                        className="ea-overview-action">
                    <span className="ea-overview-action-glyph" aria-hidden="true">
                      <UiIcon icon="attention" size={16} />
                    </span>
                    <span className="ea-overview-action-body">
                      <span className="ea-overview-action-title">{entityTypeLabel(cf.entityType)}</span>
                      <span className="ea-overview-action-sub ea-mono">{cf.entityRef}</span>
                    </span>
                  </Link>
                ))}
              </div>
            )}
            <nav className="ea-overview-actions" data-test="workspace-quick-actions">
              <Link to="/workflows" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="cog" size={18} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Workflows &amp; handoff</span>
                  <span className="ea-overview-action-sub">Multi-user assembly and stage readiness</span>
                </span>
              </Link>
              <Link to="/data" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="aggregate" size={18} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Local data</span>
                  <span className="ea-overview-action-sub">Aggregate, events, tracker and drafts</span>
                </span>
              </Link>
              <Link to="/devices" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="tablet" size={18} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Devices &amp; peers</span>
                  <span className="ea-overview-action-sub">Enrolled clients, peer exchange and mesh</span>
                </span>
              </Link>
              <Link to="/backup" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="backup" size={18} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Backups &amp; restore</span>
                  <span className="ea-overview-action-sub">Snapshots, integrity checks and recovery</span>
                </span>
              </Link>
            </nav>
          </section>
        </div>
      </div>
    </div>
  );
}

// ───────────────────── helpers ─────────────────────────────────

type Tone = 'success' | 'warning' | 'danger' | 'muted' | 'primary' | 'teal';

function StatusCell(props: {
  /** DER icon id OR an explicit brand image path (e.g. DHIS2 tile). */
  icon?: UiIconId;
  brandImg?: string;
  label: string;
  value: string;
  tone: Tone;
  detail: string;
  to: string;
}): JSX.Element {
  return (
    <Link
      to={props.to}
      className={'ea-overview-status-cell ea-overview-status-cell--' + props.tone}
      title={props.detail}
      data-test={`status-cell-${props.label.toLowerCase().replace(/\s+/g, '-')}`}
    >
      <span className="ea-overview-status-glyph" aria-hidden="true">
        {props.brandImg
          ? <img src={props.brandImg} alt="" className="ea-overview-status-glyph-img" />
          : props.icon
            ? <UiIcon icon={props.icon} size={18} />
            : null}
      </span>
      <span className="ea-overview-status-label">{props.label}</span>
      <span className="ea-overview-status-value">
        <Dot tone={props.tone as 'success' | 'warning' | 'danger' | 'muted'} />
        {props.value}
      </span>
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

/** One row of the right-hand Resources summary: label, big metric,
 *  thin horizontal segmented bar, optional caption, link. All three
 *  secondary summaries (Workflows / Storage / Devices) share this
 *  component so they look like one summary rather than three panels. */
function SummaryRow(props: {
  icon?: UiIconId;
  label: string;
  metric: string;
  to: string;
  caption?: string;
  segments: ReadonlyArray<{ label: string; value: number; tone: Tone }>;
}): JSX.Element {
  const total = props.segments.reduce((a, s) => a + s.value, 0);
  return (
    <div className="ea-overview-summary-row">
      <div className="ea-overview-summary-head">
        {props.icon && (
          <span className="ea-overview-summary-icon" aria-hidden="true">
            <UiIcon icon={props.icon} size={14} />
          </span>
        )}
        <span className="ea-overview-summary-label">{props.label}</span>
        <Link to={props.to} className="ea-overview-summary-link">View →</Link>
      </div>
      <div className="ea-overview-summary-metric">{props.metric}</div>
      {total === 0 ? (
        <div className="ea-overview-segbar ea-overview-segbar--empty">No data</div>
      ) : (
        <div className="ea-overview-segbar" role="img"
             aria-label={props.segments.map((s) => `${s.label} ${s.value}`).join(', ')}>
          {props.segments.map((s, i) => {
            if (s.value === 0) return null;
            const pct = (s.value / total) * 100;
            return (
              <div
                key={i}
                className={'ea-overview-segbar-seg ea-overview-segbar-seg--' + s.tone}
                style={{ width: pct + '%' }}
                title={`${s.label}: ${s.value}`}
              />
            );
          })}
        </div>
      )}
      {props.caption && (
        <div className="ea-overview-summary-caption">{props.caption}</div>
      )}
    </div>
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
  /* Full-width responsive stacked-bar chart on the DER token palette.
   * Wide viewBox (840x210) prevents max-height letterboxing gaps on
   * desktop monitors while keeping axis text crisp and unstretched. */
  const safeMax = Math.max(1, max);
  const CHART_W = 840;
  const CHART_H = 220;
  const PAD_L = 36;
  const PAD_R = 6;
  const PAD_T = 10;
  const PAD_B = 28;
  const plotW = CHART_W - PAD_L - PAD_R;
  const plotH = CHART_H - PAD_T - PAD_B;
  const slotW = plotW / days.length;
  const barW = slotW * 0.66;
  const gap  = slotW * 0.34;

  /* Y-axis tick values — nice round numbers up to safeMax. */
  const tickValues = niceTicks(safeMax, 4);
  const yScale = (v: number): number => PAD_T + plotH - (v / safeMax) * plotH;

  return (
    <div className="ea-overview-chart">
      <svg
        role="img"
        aria-label="Synchronisation activity for the last 7 days, stacked bar chart"
        viewBox={`0 0 ${CHART_W} ${CHART_H}`}
        preserveAspectRatio="xMidYMid meet"
        style={{ width: '100%', height: 'auto', display: 'block' }}
      >
        {/* Y-axis gridlines + tick labels */}
        {tickValues.map((t) => {
          const y = yScale(t);
          return (
            <g key={t}>
              <line x1={PAD_L} x2={CHART_W - PAD_R} y1={y} y2={y}
                    stroke="var(--der-border-subtle, #eaeff5)"
                    strokeWidth="1"
                    shapeRendering="crispEdges" />
              <text x={PAD_L - 8} y={y + 4}
                    fontSize="12" textAnchor="end"
                    fill="var(--der-ink-500, #52627a)">
                {t}
              </text>
            </g>
          );
        })}

        {/* Bars — 3 segments per day (success / failed / conflict) */}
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
                    fill={fill} rx={3}>
                <title>{tooltip}</title>
              </rect>
            );
          };
          push(d.ok, 'var(--der-success)', `${d.dayLabel} · succeeded ${d.ok}`);
          push(d.fail, 'var(--der-danger)', `${d.dayLabel} · failed ${d.fail}`);
          push(d.conflict, 'var(--der-warning)', `${d.dayLabel} · conflict ${d.conflict}`);

          /* Day label underneath */
          return (
            <g key={i}>
              {segments.length > 0 ? segments : (
                <rect x={x} y={PAD_T + plotH - 2}
                      width={barW} height={2}
                      fill="var(--der-border-subtle, #eaeff5)" />
              )}
              <text x={x + barW / 2}
                    y={CHART_H - 6}
                    fontSize="12.5"
                    textAnchor="middle"
                    fill="var(--der-ink-500, #52627a)">
                {d.dayLabel}
              </text>
            </g>
          );
        })}

        {/* Baseline axis */}
        <line x1={PAD_L} x2={CHART_W - PAD_R}
              y1={PAD_T + plotH} y2={PAD_T + plotH}
              stroke="var(--der-border, #d8dee8)"
              strokeWidth="1"
              shapeRendering="crispEdges" />
      </svg>
    </div>
  );
}

/** Produce ~`steps` round tick values covering [0, max]. */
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
