import { Fragment, useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { useAlert } from '../components/AlertStack';
import { CronPicker } from '../components/CronPicker';
import { UiIcon } from '../components/UiIcon';
import { Panel, Status, SyncStatusBar, fmtAgo } from './shared';

/** `/admin/sync/policy` — DER-aligned Synchronisation Policy & Schedule screen.
 *
 *  Uses DER's soft institutional layout: SyncStatusBar header, 4-cell
 *  `.ea-overview-status` KPI strip, native `.ea-tabs`, and dense selectable
 *  `.ea-table` tables with inline expandable soft-tinted editors. */

const SCOPE_LABEL: Record<string, string> = {
  GLOBAL: 'Global default',
  // Outbound writes (Local DER -> Central DHIS2)
  AGGREGATE_DATA_VALUE:         'Aggregate values',
  AGGREGATE_DATASET_COMPLETION: 'Dataset completions',
  EVENT:                        'Single events',
  TRACKED_ENTITY:               'Tracked entities',
  ENROLLMENT:                   'Enrolments',
  PROGRAM_STAGE_EVENT:          'Tracker stage events',
  RELATIONSHIP:                 'Relationships',
  ENROLMENT_NOTE:               'Enrolment notes',
  // Inbound pulls & scheduled background jobs (Central DHIS2 -> Local DER)
  METADATA_SYNC:       'Metadata sync (pull)',
  DATA_PULL:           'Data pull (Central → Local)',
  COMPAT_REFRESH:      'Compatibility probe',
  DRIFT_SNAPSHOT:      'Metadata drift snapshot',
  ANALYTICS_REFRESH:   'Local analytics refresh',
  REFERRAL_INBOX:      'Referral inbox poll',
  REFERRAL_ESCALATION: 'Referral escalation',
  BACKUP_DRAIN:        'Backup / restore drain',
};

const SCOPE_HINT: Record<string, string> = {
  GLOBAL:              'Fallback policy inherited by all scopes unless overridden',
  AGGREGATE_DATA_VALUE:         'Data element values entered locally and pushed to Central',
  AGGREGATE_DATASET_COMPLETION: 'Dataset completion registrations pushed to Central',
  EVENT:                        'Single-event program captures pushed to Central',
  TRACKED_ENTITY:               'Tracked entity instances registered or updated locally',
  ENROLLMENT:                   'Tracker programme enrolments pushed to Central',
  PROGRAM_STAGE_EVENT:          'Tracker stage events pushed to Central',
  RELATIONSHIP:                 'Tracked entity relationships pushed to Central',
  ENROLMENT_NOTE:               'Clinical notes attached to enrolments',
  METADATA_SYNC:       'Pulls metadata catalogue from Central DHIS2',
  DATA_PULL:           'Pulls Central Aggregate, Events & Tracker data into DER (setup & refresh)',
  COMPAT_REFRESH:      'Probes Central DHIS2 version and API compatibility',
  DRIFT_SNAPSHOT:      'Captures a metadata snapshot for schema drift detection',
  REFERRAL_INBOX:      'Polls the peer referral inbox for incoming referrals',
  REFERRAL_ESCALATION: 'Escalates overdue referrals',
  BACKUP_DRAIN:        'Executes scheduled database backups and restore drains',
  ANALYTICS_REFRESH:   'Rebuilds local facility analytics tables',
};

const CRON_LABELS: Record<string, string> = {
  '0 * * * * ?':       'Every minute',
  '0 */5 * * * ?':     'Every 5 minutes (Controlled Sync default)',
  '0 */15 * * * ?':    'Every 15 minutes',
  '0 */30 * * * ?':    'Every 30 minutes',
  '0 0 * * * ?':       'Every hour',
  '0 0 */4 * * ?':     'Every 4 hours',
  '0 0 2 * * ?':       'Daily at 02:00',
  '0 15 2 * * ?':      'Daily at 02:15',
  '0 0 3 * * ?':       'Daily at 03:00',
  '0 0 0 * * ?':       'Daily at 00:00',
  '0 0 9 ? * MON-FRI': 'Weekdays at 09:00',
  '0 0 2 ? * SUN':     'Sundays at 02:00',
};

function describeSchedule(row: edgeApi.SyncPolicyRow): string {
  if (row.mode === 'INSTANT') return 'Immediate on capture';
  if (row.mode === 'MANUAL') return 'On-demand only (manual Push / Pull)';
  if (row.mode === 'PAUSED') {
    return row.pausedReason ? `Paused — ${row.pausedReason}` : 'Paused';
  }
  const c = (row.cron ?? '').trim();
  if (!c) return 'Scheduled';
  return CRON_LABELS[c] ?? c;
}

type PolicyTab = 'policies' | 'audit';

export function SyncPolicyScreen(
  { api = edgeApi }:
  { api?: Pick<typeof edgeApi, 'listSyncPolicies' | 'upsertSyncPolicy'
            | 'resetSyncPolicy' | 'syncPolicySummary' | 'syncPolicyAudit'> } = {},
): JSX.Element {
  const alert = useAlert();
  const [tab, setTab] = useState<PolicyTab>('policies');
  const [rows, setRows] = useState<edgeApi.SyncPolicyRow[] | null>(null);
  const [heldByScope, setHeldByScope] = useState<Map<string, number>>(new Map());
  const [auditEntries, setAuditEntries] =
    useState<edgeApi.SyncPolicyAuditEntry[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const [savingScope, setSavingScope] = useState<string | null>(null);
  const [openScope, setOpenScope] = useState<string | null>(null);

  const refetch = useCallback(async (): Promise<void> => {
    try {
      const [p, s, a] = await Promise.all([
        api.listSyncPolicies(),
        (api.syncPolicySummary ?? edgeApi.syncPolicySummary)(),
        (api.syncPolicyAudit ?? edgeApi.syncPolicyAudit)(50),
      ]);
      setRows(p.policies);
      const m = new Map<string, number>();
      s.scopes.forEach((x) => m.set(x.scope, x.held ?? 0));
      setHeldByScope(m);
      setAuditEntries(a.entries);
      setErr(null);
    } catch (e) {
      setErr((e as Error).message ?? 'Failed to load sync policies');
    }
  }, [api]);

  useEffect(() => { void refetch(); }, [refetch]);

  const byKind = useMemo(() => {
    const out: Record<edgeApi.SyncPolicyKind, edgeApi.SyncPolicyRow[]> = {
      GLOBAL: [], WRITE: [], SCHEDULED: [],
    };
    (rows ?? []).forEach((r) => {
      if (r.scope === 'GLOBAL') out.GLOBAL.push(r);
      else out[(r.kind ?? 'WRITE')].push(r);
    });
    return out;
  }, [rows]);

  async function save(
    scope: string,
    mode: edgeApi.SyncMode,
    cron?: string | null,
    reason?: string | null,
    bulk?: {
      dispatchMode: edgeApi.SyncDispatchMode;
      bulkMaxItems: number;
      bulkAtomicMode: edgeApi.SyncBulkAtomicMode;
    },
  ): Promise<void> {
    setSavingScope(scope);
    try {
      await api.upsertSyncPolicy(scope, {
        mode,
        cron,
        reason,
        ...(bulk ? {
          dispatchMode: bulk.dispatchMode,
          bulkMaxItems: bulk.bulkMaxItems,
          bulkAtomicMode: bulk.bulkAtomicMode,
        } : {}),
      });
      alert.show({ kind: 'success',
        message: `Saved ${SCOPE_LABEL[scope] ?? scope} → ${mode}` });
      await refetch();
      setOpenScope(null);
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Save failed',
        message: (e as Error).message });
    } finally {
      setSavingScope(null);
    }
  }

  async function reset(scope: string): Promise<void> {
    setSavingScope(scope);
    try {
      await api.resetSyncPolicy(scope);
      alert.show({ kind: 'success',
        message: `Reset ${SCOPE_LABEL[scope] ?? scope} to inherit Global` });
      await refetch();
      setOpenScope(null);
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Reset failed',
        message: (e as Error).message });
    } finally {
      setSavingScope(null);
    }
  }

  if (err && !rows) {
    return (
      <div className="ea-screen">
        <ErrorBlock title="Could not load sync policies" testId="sync-policy-error">
          {err}
        </ErrorBlock>
      </div>
    );
  }
  if (!rows) return <LoadingBlock testId="sync-policy-loading" />;

  const global = byKind.GLOBAL[0] ?? null;
  const writePaused = byKind.WRITE.filter((r) => r.mode === 'PAUSED').length;
  const schedPaused = byKind.SCHEDULED.filter((r) => r.mode === 'PAUSED').length;
  const totalHeld = Array.from(heldByScope.values()).reduce((a, b) => a + b, 0);
  const anyPaused = (global?.mode === 'PAUSED') || writePaused > 0 || schedPaused > 0;

  const statusTone = global?.mode === 'PAUSED' || totalHeld > 0
    ? 'warning'
    : anyPaused ? 'info' : 'success';
  const statusLabel = global?.mode === 'PAUSED'
    ? 'Global sync paused'
    : anyPaused
      ? `${writePaused + schedPaused} scope${writePaused + schedPaused === 1 ? '' : 's'} paused`
      : 'All policies active';

  return (
    <div className="ea-screen" data-test="sync-policy-screen">
      <SyncStatusBar
        tone={statusTone}
        title="Policy & schedule"
        statusLabel={statusLabel}
        subtitle={
          <>
            <span>Controls outbound pushes (Local DER → Central DHIS2) and inbound pulls (Central DHIS2 → Local DER).</span>
            {global && (
              <>
                <span>·</span>
                <span>Global default <strong>{formatMode(global.mode)}</strong></span>
              </>
            )}
            {totalHeld > 0 && (
              <>
                <span>·</span>
                <span><strong>{totalHeld.toLocaleString()}</strong> held by paused scopes</span>
              </>
            )}
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    onClick={() => { void refetch(); }}>
              <UiIcon icon="refresh" size={14} /><span>Refresh</span>
            </button>
            <Link to="/sync" className="ea-btn ea-btn--primary ea-btn--sm">
              <UiIcon icon="push" size={14} /><span>Sync overview</span>
            </Link>
          </>
        }
      />

      {/* ── Native DER Tab Bar ── */}
      <div className="ea-tabs" role="tablist" aria-label="Sync policy views" style={{ marginBottom: 16 }}>
        <button type="button" role="tab" aria-selected={tab === 'policies'}
                className={'ea-tab' + (tab === 'policies' ? ' ea-tab--active' : '')}
                onClick={() => setTab('policies')}>
          Sync policies
        </button>
        <button type="button" role="tab" aria-selected={tab === 'audit'}
                className={'ea-tab' + (tab === 'audit' ? ' ea-tab--active' : '')}
                onClick={() => setTab('audit')}>
          Change log ({auditEntries.length})
        </button>
      </div>

      {tab === 'policies' && (
        <>
          {global && (
            <Panel title="Global default"
                   action={<span className="ea-text-xs ea-text-muted">Inherited by every scope without an override</span>}>
              <PolicyTable
                rows={[global]}
                heldByScope={heldByScope}
                savingScope={savingScope}
                openScope={openScope}
                onToggle={(scope) => setOpenScope((v) => v === scope ? null : scope)}
                onSave={save}
                onReset={reset}
                isGlobalTable
              />
            </Panel>
          )}

          <Panel title="Outbound writes · Local DER → Central DHIS2"
                 action={<span className="ea-text-xs ea-text-muted">{byKind.WRITE.length} record types</span>}>
            <PolicyTable
              rows={byKind.WRITE}
              heldByScope={heldByScope}
              savingScope={savingScope}
              openScope={openScope}
              onToggle={(scope) => setOpenScope((v) => v === scope ? null : scope)}
              onSave={save}
              onReset={reset}
            />
          </Panel>

          <Panel title="Inbound pulls &amp; scheduled jobs · Central DHIS2 → Local DER"
                 action={<span className="ea-text-xs ea-text-muted">{byKind.SCHEDULED.length} background jobs</span>}>
            <PolicyTable
              rows={byKind.SCHEDULED}
              heldByScope={heldByScope}
              savingScope={savingScope}
              openScope={openScope}
              onToggle={(scope) => setOpenScope((v) => v === scope ? null : scope)}
              onSave={save}
              onReset={reset}
              scheduledOnly
            />
          </Panel>
        </>
      )}

      {tab === 'audit' && (
        <PolicyAuditPanel entries={auditEntries} />
      )}
    </div>
  );
}

function PolicyTable({
  rows,
  heldByScope,
  savingScope,
  openScope,
  onToggle,
  onSave,
  onReset,
  scheduledOnly = false,
  isGlobalTable = false,
}: {
  rows: edgeApi.SyncPolicyRow[];
  heldByScope: Map<string, number>;
  savingScope: string | null;
  openScope: string | null;
  onToggle: (scope: string) => void;
  onSave: (
    scope: string,
    mode: edgeApi.SyncMode,
    cron?: string | null,
    reason?: string | null,
    bulk?: {
      dispatchMode: edgeApi.SyncDispatchMode;
      bulkMaxItems: number;
      bulkAtomicMode: edgeApi.SyncBulkAtomicMode;
    },
  ) => void;
  onReset: (scope: string) => void;
  scheduledOnly?: boolean;
  isGlobalTable?: boolean;
}): JSX.Element {
  return (
    <div className="ea-table-wrap">
      <table className="ea-table ea-table--dense ea-table--selectable">
        <thead>
          <tr>
            <th scope="col">Scope</th>
            <th scope="col" className="ea-col-w-120">Mode</th>
            <th scope="col">Schedule / status</th>
            {!isGlobalTable && <th scope="col" className="ea-col-w-140">Source</th>}
            <th scope="col" className="ea-col-w-90 ea-text-right">Action</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => {
            const isOpen = openScope === row.scope;
            const held = heldByScope.get(row.scope) ?? 0;
            const inherited = row.inherited ?? false;
            const label = SCOPE_LABEL[row.scope] ?? row.scope;
            const hint = SCOPE_HINT[row.scope];
            return (
              <Fragment key={row.scope}>
                <tr data-test={`sync-policy-row-${row.scope}`}
                    onClick={() => onToggle(row.scope)}
                    style={isOpen ? { background: 'var(--der-surface-tinted)' } : undefined}>
                  <td>
                    <div className="ea-fw-medium">{label}</div>
                    {hint && (
                      <div className="ea-text-muted ea-text-xs" style={{ marginTop: 1 }}>
                        {hint}
                      </div>
                    )}
                  </td>
                  <td>
                    <ModeStatus mode={row.mode} />
                  </td>
                  <td className="ea-text-xs">
                    <span>{describeSchedule(row)}</span>
                    {!scheduledOnly && (
                      <span className="ea-text-muted ea-text-xs" style={{ marginLeft: 8 }}
                            data-test={`sync-policy-dispatch-${row.scope}`}>
                        · {(row.dispatchMode ?? 'BULK') === 'BULK'
                          ? `Bulk (max ${row.bulkMaxItems ?? 200})`
                          : 'Single'}
                      </span>
                    )}
                    {held > 0 && row.mode === 'PAUSED' && (
                      <span className="ea-chip ea-chip--warning ea-text-xs"
                            style={{ marginLeft: 8 }}
                            data-test={`sync-policy-held-${row.scope}`}
                            title={`${held} pending row${held === 1 ? '' : 's'} held by this paused scope`}>
                        {held} held
                      </span>
                    )}
                  </td>
                  {!isGlobalTable && (
                    <td className="ea-text-xs ea-text-muted">
                      {inherited ? 'Inherits Global' : (
                        <span style={{ color: 'var(--der-primary-ink)', fontWeight: 500 }}>
                          Custom override
                        </span>
                      )}
                    </td>
                  )}
                  <td className="ea-text-right" onClick={(e) => e.stopPropagation()}>
                    <button type="button"
                            className="ea-btn ea-btn--ghost ea-btn--xs"
                            data-test={`sync-policy-toggle-${row.scope}`}
                            onClick={() => onToggle(row.scope)}>
                      {isOpen ? 'Close' : 'Configure'}
                    </button>
                  </td>
                </tr>
                {isOpen && (
                  <tr data-test={`sync-policy-body-${row.scope}`}
                      style={{ background: 'var(--der-surface-tinted)' }}>
                    <td colSpan={isGlobalTable ? 4 : 5}
                        style={{ padding: '12px 16px', cursor: 'default' }}>
                      <PolicyInlineEditor
                        row={row}
                        saving={savingScope === row.scope}
                        allowReset={!isGlobalTable && !inherited}
                        scheduledOnly={scheduledOnly}
                        onSave={(mode, cron, reason, bulk) => onSave(row.scope, mode, cron, reason, bulk)}
                        onReset={() => onReset(row.scope)}
                        onCancel={() => onToggle(row.scope)}
                      />
                    </td>
                  </tr>
                )}
              </Fragment>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function PolicyInlineEditor({
  row,
  saving,
  allowReset,
  scheduledOnly,
  onSave,
  onReset,
  onCancel,
}: {
  row: edgeApi.SyncPolicyRow;
  saving: boolean;
  allowReset: boolean;
  scheduledOnly: boolean;
  onSave: (
    mode: edgeApi.SyncMode,
    cron?: string | null,
    reason?: string | null,
    bulk?: {
      dispatchMode: edgeApi.SyncDispatchMode;
      bulkMaxItems: number;
      bulkAtomicMode: edgeApi.SyncBulkAtomicMode;
    },
  ) => void;
  onReset: () => void;
  onCancel: () => void;
}): JSX.Element {
  const effective: edgeApi.SyncMode = row.mode;
  const effectiveDispatch: edgeApi.SyncDispatchMode = row.dispatchMode ?? 'BULK';
  const effectiveMaxItems: number = row.bulkMaxItems ?? 200;
  const effectiveAtomic: edgeApi.SyncBulkAtomicMode = row.bulkAtomicMode ?? 'PARTIAL';

  const [mode, setMode] = useState<edgeApi.SyncMode>(effective);
  const [cron, setCron] = useState<string>(row.cron ?? '0 */5 * * * ?');
  const [reason, setReason] = useState<string>(row.pausedReason ?? '');
  const [dispatchMode, setDispatchMode] = useState<edgeApi.SyncDispatchMode>(effectiveDispatch);
  const [bulkMaxItems, setBulkMaxItems] = useState<number>(effectiveMaxItems);
  const [bulkAtomicMode, setBulkAtomicMode] = useState<edgeApi.SyncBulkAtomicMode>(effectiveAtomic);

  useEffect(() => {
    setMode(effective);
    setCron(row.cron ?? '0 */5 * * * ?');
    setReason(row.pausedReason ?? '');
    setDispatchMode(effectiveDispatch);
    setBulkMaxItems(effectiveMaxItems);
    setBulkAtomicMode(effectiveAtomic);
  }, [effective, row.cron, row.pausedReason, effectiveDispatch, effectiveMaxItems, effectiveAtomic]);

  const label = SCOPE_LABEL[row.scope] ?? row.scope;
  const bulkDirty = !scheduledOnly && (
    dispatchMode !== effectiveDispatch
    || bulkMaxItems !== effectiveMaxItems
    || bulkAtomicMode !== effectiveAtomic
  );
  const dirty = mode !== effective
    || (mode === 'SCHEDULED' && cron !== (row.cron ?? '0 */5 * * * ?'))
    || (mode === 'PAUSED' && reason !== (row.pausedReason ?? ''))
    || bulkDirty;
  const validMax = !scheduledOnly && dispatchMode === 'BULK'
    ? Number.isFinite(bulkMaxItems) && bulkMaxItems >= 10 && bulkMaxItems <= 1000
    : true;
  const canSave = dirty
    && validMax
    && !(mode === 'SCHEDULED' && !cron.trim())
    && !(mode === 'PAUSED' && !reason.trim());
  const availableModes: edgeApi.SyncMode[] = scheduledOnly
    ? ['SCHEDULED', 'MANUAL', 'PAUSED']
    : ['SCHEDULED', 'MANUAL', 'INSTANT', 'PAUSED'];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <span className="ea-text-xs ea-fw-medium" style={{ minWidth: 96, color: 'var(--der-ink-600)' }}>
          Delivery mode
        </span>
        <div role="radiogroup" aria-label={`Mode for ${label}`}
             style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {availableModes.map((m) => (
            <button type="button"
                    key={m}
                    data-test={`sync-policy-tile-${row.scope}-${m}`}
                    onClick={() => setMode(m)}
                    className={'ea-btn ea-btn--sm'
                      + (mode === m ? ' ea-btn--primary' : ' ea-btn--ghost')}>
              {m === 'SCHEDULED' ? 'Scheduled (Default)' : formatMode(m)}
            </button>
          ))}
        </div>
      </div>

      {mode === 'SCHEDULED' && (
        <div style={{ display: 'flex', alignItems: 'flex-start', gap: 12, flexWrap: 'wrap' }}>
          <span className="ea-text-xs ea-fw-medium" style={{ minWidth: 96, paddingTop: 6, color: 'var(--der-ink-600)' }}>
            Schedule
          </span>
          <div style={{ flex: 1, minWidth: 240 }}>
            <CronPicker value={cron} onChange={setCron} />
          </div>
        </div>
      )}

      {mode === 'PAUSED' && (
        <label style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
          <span className="ea-text-xs ea-fw-medium" style={{ minWidth: 96, color: 'var(--der-ink-600)' }}>
            Pause reason
          </span>
          <input value={reason}
                 onChange={(e) => setReason(e.target.value)}
                 placeholder="Why is this scope paused? (recorded in audit log)"
                 data-test={`sync-policy-reason-${row.scope}`}
                 className="ea-input"
                 style={{ flex: 1, minWidth: 240 }} />
        </label>
      )}

      {!scheduledOnly && (
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
          <span className="ea-text-xs ea-fw-medium" style={{ minWidth: 96, color: 'var(--der-ink-600)' }}>
            Dispatch mode
          </span>
          <select
            className="ea-select"
            data-test={`sync-policy-dispatch-select-${row.scope}`}
            value={dispatchMode}
            onChange={(e) => setDispatchMode(e.target.value as edgeApi.SyncDispatchMode)}
            style={{ width: 210 }}
          >
            <option value="BULK">Bulk (batched payloads)</option>
            <option value="SINGLE">Single (one request per record)</option>
          </select>
          {dispatchMode === 'BULK' && (
            <>
              <label style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span className="ea-text-xs ea-text-muted">Max items</span>
                <input
                  type="number"
                  min={10}
                  max={1000}
                  step={10}
                  value={bulkMaxItems}
                  onChange={(e) => setBulkMaxItems(Number(e.target.value))}
                  data-test={`sync-policy-max-items-${row.scope}`}
                  className="ea-input"
                  style={{ width: 84 }}
                />
              </label>
              <label style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span className="ea-text-xs ea-text-muted">Conflicts</span>
                <select
                  className="ea-select"
                  value={bulkAtomicMode}
                  onChange={(e) => setBulkAtomicMode(e.target.value as edgeApi.SyncBulkAtomicMode)}
                  data-test={`sync-policy-atomic-${row.scope}`}
                  style={{ width: 220 }}
                >
                  <option value="PARTIAL">Partial (isolate invalid records)</option>
                  <option value="ALL">Atomic (all or nothing)</option>
                </select>
              </label>
            </>
          )}
        </div>
      )}

      <div style={{
        display: 'flex', gap: 8, justifyContent: 'flex-end',
        paddingTop: 8, borderTop: '1px solid var(--der-border-subtle)',
      }}>
        <button type="button"
                className="ea-btn ea-btn--ghost ea-btn--sm"
                disabled={saving}
                onClick={onCancel}>
          Cancel
        </button>
        {allowReset && (
          <button type="button"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-test={`sync-policy-reset-${row.scope}`}
                  disabled={saving}
                  onClick={onReset}>
            Reset to Global
          </button>
        )}
        <button type="button"
                className="ea-btn ea-btn--primary ea-btn--sm"
                data-test={`sync-policy-save-${row.scope}`}
                disabled={!canSave || saving}
                onClick={() => onSave(
                  mode,
                  mode === 'SCHEDULED' ? cron : null,
                  mode === 'PAUSED' ? reason : null,
                  scheduledOnly ? undefined : { dispatchMode, bulkMaxItems, bulkAtomicMode },
                )}>
          {saving ? 'Saving…' : 'Save policy'}
        </button>
      </div>
    </div>
  );
}

function formatMode(mode: edgeApi.SyncMode): string {
  return mode[0] + mode.slice(1).toLowerCase();
}

function ModeStatus({ mode }: { mode: edgeApi.SyncMode }): JSX.Element {
  const tone = mode === 'INSTANT' ? 'success'
    : mode === 'SCHEDULED' ? 'info'
      : mode === 'MANUAL' ? 'muted' : 'warning';
  return <Status tone={tone}>{formatMode(mode)}</Status>;
}

function PolicyAuditPanel(
  { entries }: { entries: edgeApi.SyncPolicyAuditEntry[] },
): JSX.Element {
  return (
    <Panel title="Policy change log"
           action={<span className="ea-text-xs ea-text-muted">Appended to the immutable audit trail</span>}>
      {entries.length === 0 ? (
        <p className="ea-text-muted ea-text-xs" style={{ margin: 0, padding: '8px 0' }}>
          No policy changes recorded yet.
        </p>
      ) : (
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="sync-policy-audit">
            <thead>
              <tr>
                <th scope="col" className="ea-col-w-140">When</th>
                <th scope="col" className="ea-col-w-110">Event</th>
                <th scope="col">Detail</th>
              </tr>
            </thead>
            <tbody>
              {entries.map((e) => (
                <tr key={e.at + e.eventType}
                    data-test={`sync-policy-audit-row-${e.at}`}>
                  <td className="ea-text-muted ea-text-xs" title={new Date(e.at).toLocaleString()}>
                    {fmtAgo(e.at)}
                  </td>
                  <td>
                    <Status tone={e.eventType === 'SYNC_POLICY_RESET' ? 'info' : 'warning'}>
                      {e.eventType === 'SYNC_POLICY_RESET' ? 'Reset' : 'Update'}
                    </Status>
                  </td>
                  <td className="ea-text-xs">
                    {renderAuditDetail(e.detailJson)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Panel>
  );
}

function renderAuditDetail(json: string): string {
  try {
    const d = JSON.parse(json) as Record<string, unknown>;
    const scope = String(d.scope ?? '?');
    const from = d.fromMode ? String(d.fromMode) : '—';
    const to = d.toMode ? String(d.toMode) : '(reset)';
    const reason = d.toReason ? ` · "${String(d.toReason)}"` : '';
    const label = SCOPE_LABEL[scope] ?? scope;
    return `${label}: ${from} → ${to}${reason}`;
  } catch {
    return json;
  }
}
