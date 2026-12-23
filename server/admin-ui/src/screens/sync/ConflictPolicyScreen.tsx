import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { Panel, Status, SyncStatusBar } from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { useAlert } from '../../components/AlertStack';
import { UiIcon } from '../../components/UiIcon';

interface DomainMeta {
  key: string;
  label: string;
  description: string;
  strategies: ReadonlyArray<{ value: string; label: string }>;
}

const DOMAINS: ReadonlyArray<DomainMeta> = [
  {
    key: 'AGGREGATE_DATA_VALUE',
    label: 'Aggregate data values',
    description: 'Competing edits on the same data element, period, and category option combo.',
    strategies: [
      { value: 'MANUAL_REVIEW', label: 'Manual review (recommended)' },
      { value: 'LOCAL_WINS', label: 'Local edge wins' },
      { value: 'CENTRAL_WINS', label: 'Central DHIS2 wins' },
      { value: 'LATEST_WINS', label: 'Latest timestamp wins' },
    ],
  },
  {
    key: 'EVENT',
    label: 'Single events',
    description: 'Competing edits on program event data values captured offline.',
    strategies: [
      { value: 'MANUAL_REVIEW', label: 'Manual review (recommended)' },
      { value: 'FIELD_LEVEL_MERGE', label: 'Field-level merge (escalate overlaps)' },
      { value: 'LOCAL_WINS', label: 'Local edge wins' },
      { value: 'CENTRAL_WINS', label: 'Central DHIS2 wins' },
    ],
  },
  {
    key: 'TRACKED_ENTITY',
    label: 'Tracked entities (TEI)',
    description: 'Concurrent updates to tracked entity attributes across devices or Central.',
    strategies: [
      { value: 'FIELD_LEVEL_MERGE', label: 'Field-level merge (escalate overlaps)' },
      { value: 'MANUAL_REVIEW', label: 'Manual review' },
      { value: 'LOCAL_WINS', label: 'Local edge wins' },
      { value: 'CENTRAL_WINS', label: 'Central DHIS2 wins' },
    ],
  },
  {
    key: 'ENROLLMENT',
    label: 'Tracker enrolments',
    description: 'Duplicate active enrolments or status divergences in the same program.',
    strategies: [
      { value: 'MANUAL_REVIEW', label: 'Manual review (recommended)' },
      { value: 'CENTRAL_WINS', label: 'Central DHIS2 wins' },
      { value: 'LOCAL_WINS', label: 'Local edge wins' },
    ],
  },
  {
    key: 'WORKFLOW_CONTRIBUTION',
    label: 'Distributed workflow contributions',
    description: 'Divergent field values submitted by different devices on the same workflow run.',
    strategies: [
      { value: 'MANUAL_REVIEW', label: 'Manual review before compilation' },
      { value: 'LATEST_WINS', label: 'Latest step wins' },
      { value: 'EARLIEST_WINS', label: 'Earliest step wins' },
    ],
  },
];

/** `/admin/conflicts/policy` — Conflict resolution configuration screen. */
export function ConflictPolicyScreen(): JSX.Element {
  const alert = useAlert();
  const [config, setConfig] = useState<edgeApi.ConflictPolicyConfig | null>(null);
  const [savedSnapshot, setSavedSnapshot] = useState<string>('');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  async function reload(): Promise<void> {
    try {
      const c = await edgeApi.getConflictPolicies();
      setConfig(c);
      setSavedSnapshot(JSON.stringify(c));
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }

  useEffect(() => { reload().catch(() => undefined); }, []);

  async function save(): Promise<void> {
    if (!config) return;
    setSaving(true);
    try {
      const updated = await edgeApi.saveConflictPolicies(config);
      setConfig(updated);
      setSavedSnapshot(JSON.stringify(updated));
      alert.show({ kind: 'success', message: 'Conflict resolution policies saved' });
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Save failed', message: (e as Error).message });
    } finally {
      setSaving(false);
    }
  }

  if (err && !config) {
    return <ErrorBlock title="Could not load conflict policies" testId="err-conflict-policy">{err}</ErrorBlock>;
  }
  if (!config) return <LoadingBlock testId="loading" />;

  const dirty = JSON.stringify(config) !== savedSnapshot;
  const manualCount = DOMAINS.filter((d) => (config.domains[d.key] ?? 'MANUAL_REVIEW') === 'MANUAL_REVIEW').length;

  return (
    <div className="ea-screen" data-test="conflict-policy-screen">
      <SyncStatusBar
        tone="success"
        title="Resolution policy"
        statusLabel={`${manualCount} manual · ${DOMAINS.length - manualCount} automated`}
        subtitle={
          <span>Configure how DER resolves detected conflicts per DHIS2 data domain and re-synchronises resolved records</span>
        }
        actions={
          <>
            <Link to="/conflicts" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="attention" size={14} />
              <span>Needs review</span>
            </Link>
            <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                    data-test="conflict-policy-save"
                    disabled={!dirty || saving}
                    onClick={() => { save().catch(() => undefined); }}>
              <span>{saving ? 'Saving…' : 'Save configuration'}</span>
            </button>
          </>
        }
      />

      <Panel title="Per-domain resolution strategy">
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense" style={{ width: '100%' }}>
            <thead>
              <tr>
                <th scope="col" style={{ width: 210 }}>DHIS2 domain</th>
                <th scope="col">Conflict behaviour</th>
                <th scope="col" style={{ width: 290, minWidth: 270 }}>Configured strategy</th>
                <th scope="col" style={{ width: 120 }}>Mode</th>
              </tr>
            </thead>
            <tbody>
              {DOMAINS.map((d) => {
                const value = config.domains[d.key] ?? 'MANUAL_REVIEW';
                const isManual = value === 'MANUAL_REVIEW';
                return (
                  <tr key={d.key}>
                    <td className="ea-fw-medium">{d.label}</td>
                    <td className="ea-text-xs ea-text-muted">{d.description}</td>
                    <td style={{ minWidth: 270 }}>
                      <select className="ea-input"
                              style={{
                                width: '100%',
                                minWidth: 250,
                                maxWidth: 'none',
                                padding: '6px 10px',
                                height: 'auto',
                                fontSize: 13,
                                background: '#fff',
                                border: '1px solid var(--der-border, #cbd5e1)',
                              }}
                              aria-label={`Strategy for ${d.label}`}
                              value={value}
                              onChange={(e) => {
                                const next = e.target.value;
                                setConfig((prev) => prev ? {
                                  ...prev,
                                  domains: { ...prev.domains, [d.key]: next },
                                } : prev);
                              }}>
                        {d.strategies.map((s) => (
                          <option key={s.value} value={s.value}>{s.label}</option>
                        ))}
                      </select>
                    </td>
                    <td style={{ whiteSpace: 'nowrap' }}>
                      <Status tone={isManual ? 'warning' : 'success'}>
                        {isManual ? 'Human review' : 'Automated'}
                      </Status>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </Panel>

      <Panel title="Post-resolution &amp; escalation rules">
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense">
            <tbody>
              <tr>
                <td className="ea-fw-medium" style={{ width: 280 }}>
                  Auto-requeue resolved local records
                </td>
                <td className="ea-text-xs ea-text-muted">
                  Automatically re-journal accepted local resolutions into the Sync Outbox so they synchronise to Central DHIS2.
                </td>
                <td className="ea-text-right" style={{ width: 160 }}>
                  <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, cursor: 'pointer', fontSize: 13 }}>
                    <input type="checkbox"
                           checked={config.autoRejournalOnResolve}
                           onChange={(e) => setConfig((prev) => prev
                             ? { ...prev, autoRejournalOnResolve: e.target.checked } : prev)} />
                    <span>{config.autoRejournalOnResolve ? 'Enabled' : 'Disabled'}</span>
                  </label>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Require operator rationale</td>
                <td className="ea-text-xs ea-text-muted">
                  Require a written reason on manual conflict resolutions for the immutable audit trail.
                </td>
                <td className="ea-text-right">
                  <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, cursor: 'pointer', fontSize: 13 }}>
                    <input type="checkbox"
                           checked={config.requireRationale}
                           onChange={(e) => setConfig((prev) => prev
                             ? { ...prev, requireRationale: e.target.checked } : prev)} />
                    <span>{config.requireRationale ? 'Required' : 'Optional'}</span>
                  </label>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Max retries before conflict escalation</td>
                <td className="ea-text-xs ea-text-muted">
                  Escalate repeatedly failing sync operations into Needs review after this many attempts.
                </td>
                <td className="ea-text-right">
                  <input type="number"
                         min={1}
                         max={20}
                         className="ea-input ea-input--compact"
                         style={{ width: 80, textAlign: 'right' }}
                         value={config.maxRetriesBeforeReview}
                         onChange={(e) => {
                           const n = Math.max(1, Math.min(20, Number(e.target.value) || 5));
                           setConfig((prev) => prev ? { ...prev, maxRetriesBeforeReview: n } : prev);
                         }} />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </Panel>
    </div>
  );
}
