import { useCallback, useEffect, useState } from 'react';
import {
  Button,
  DataTable,
  DataTableBody,
  DataTableCell,
  DataTableColumnHeader,
  DataTableHead,
  DataTableRow,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type {
  DriftSnapshot,
  JournalWorkerHealth,
  SyncJobRun,
} from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../components/ScreenStates';

export interface SyncStatusProps {
  readonly api?: Pick<
    typeof edgeApi,
    'listSyncJobs' | 'latestDrift' | 'journalWorkerHealth'
  >;
}

type SyncTab = 'jobs' | 'worker' | 'drift';

function outcomeText(o: SyncJobRun['outcome']): JSX.Element {
  switch (o) {
    case 'SUCCESS':
      return <span className="der-pill der-pill--ok">Success</span>;
    case 'FAILED':
      return <span className="der-pill der-pill--danger">Failed</span>;
    case 'STARTED':
      return <span className="der-pill der-pill--info">Running</span>;
    case 'SKIPPED':
      return <span className="der-pill der-pill--neutral">Skipped</span>;
  }
}

function formatDuration(ms: number | null | undefined): string {
  if (ms == null) return '—';
  if (ms < 1000) return `${ms} ms`;
  return `${(ms / 1000).toFixed(1)} s`;
}

function backlogStateTone(state: string, count: number): string {
  if (count === 0) return 'der-pill--neutral';
  const upper = state.toUpperCase();
  if (upper.includes('FAIL') || upper.includes('ERROR') || upper.includes('DEAD')) {
    return 'der-pill--danger';
  }
  if (upper.includes('PENDING') || upper.includes('RETRY') || upper.includes('WAIT')) {
    return 'der-pill--warn';
  }
  return 'der-pill--ok';
}

function formatBacklogLabel(state: string): string {
  return state
    .toLowerCase()
    .replace(/_/g, ' ')
    .replace(/^\w/, (c) => c.toUpperCase());
}

export function SyncStatus({ api = edgeApi }: SyncStatusProps = {}): JSX.Element {
  const [jobs, setJobs] = useState<SyncJobRun[] | null>(null);
  const [drift, setDrift] = useState<DriftSnapshot | null>(null);
  const [worker, setWorker] = useState<JournalWorkerHealth | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [tab, setTab] = useState<SyncTab>('jobs');

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    try {
      const [j, d, w] = await Promise.all([
        api.listSyncJobs(20),
        api.latestDrift(),
        api.journalWorkerHealth(),
      ]);
      setJobs(j);
      setDrift(d);
      setWorker(w);
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      if (isRefresh) setRefreshing(false);
    }
  }, [api]);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const [j, d, w] = await Promise.all([
          api.listSyncJobs(20),
          api.latestDrift(),
          api.journalWorkerHealth(),
        ]);
        if (active) {
          setJobs(j);
          setDrift(d);
          setWorker(w);
        }
      } catch (err) {
        if (active) setError(err instanceof Error ? err.message : String(err));
      }
    })().catch(() => undefined);
    return () => { active = false; };
  }, [api]);

  if (error) {
    return (
      <div className="der-pro-page">
        <ErrorBlock title="Could not load sync status" testId="sync-status-error">
          {error}
        </ErrorBlock>
      </div>
    );
  }
  if (jobs === null || drift === null || worker === null) {
    return <LoadingBlock testId="sync-status-loading" />;
  }

  const backlogEntries = Object.entries(worker.backlog);

  return (
    <div className="der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="sync-status-heading">
              Synchronisation
            </h1>
            <span className={`der-pill ${worker.enabled ? 'der-pill--ok' : 'der-pill--danger'}`}>
              {worker.enabled ? 'Active' : 'Paused'}
            </span>
          </div>
        </div>
        <div className="der-pro-header__actions">
          <Button secondary small onClick={() => { void load(true); }} disabled={refreshing}>
            {refreshing ? 'Refreshing…' : 'Refresh'}
          </Button>
        </div>
      </header>

      <nav className="der-tabs" role="tablist" aria-label="Synchronisation sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'jobs'}
          data-test="sync-tab-jobs"
          className={`der-tab${tab === 'jobs' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('jobs')}
        >
          Recent jobs ({jobs.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'worker'}
          data-test="sync-tab-worker"
          className={`der-tab${tab === 'worker' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('worker')}
        >
          Journal worker
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'drift'}
          data-test="sync-tab-drift"
          className={`der-tab${tab === 'drift' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('drift')}
        >
          Metadata drift
        </button>
      </nav>

      {tab === 'jobs' && (
        <section className="der-panel" data-test="sync-status-jobs">
          {jobs.length === 0 ? (
            <EmptyBlock title="No runs" testId="sync-jobs-empty">
              No scheduled-job runs recorded yet.
            </EmptyBlock>
          ) : (
            <DataTable layout="fixed" width="100%">
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader width="28%">Job</DataTableColumnHeader>
                  <DataTableColumnHeader width="12%">Outcome</DataTableColumnHeader>
                  <DataTableColumnHeader width="28%">Started</DataTableColumnHeader>
                  <DataTableColumnHeader width="14%">Duration</DataTableColumnHeader>
                  <DataTableColumnHeader width="18%">Triggered by</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {jobs.map((j, i) => (
                  <DataTableRow key={j.runId ?? i} dataTest={`sync-job-${j.runId ?? i}`}>
                    <DataTableCell>
                      <span className="der-code-chip">{j.jobName}</span>
                    </DataTableCell>
                    <DataTableCell>{outcomeText(j.outcome)}</DataTableCell>
                    <DataTableCell>
                      <span className="der-code-chip">{j.startedAt}</span>
                    </DataTableCell>
                    <DataTableCell>{formatDuration(j.durationMs)}</DataTableCell>
                    <DataTableCell>{j.triggeredBy}</DataTableCell>
                  </DataTableRow>
                ))}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}

      {tab === 'worker' && (
        <section className="der-panel" data-test="sync-status-worker">
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Status</dt>
              <dd>
                {worker.enabled ? (
                  <span className="der-pill der-pill--ok" data-test="sync-worker-enabled">
                    Running
                  </span>
                ) : (
                  <span className="der-pill der-pill--danger" data-test="sync-worker-paused">
                    Paused
                  </span>
                )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Last tick</dt>
              <dd data-test="sync-worker-tick">
                <span className="der-code-chip">{worker.lastTick ?? '—'}</span>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Last batch size</dt>
              <dd>{worker.lastBatchSize}</dd>
            </div>
            {backlogEntries.length > 0 && (
              <div className="der-kv-row" data-test="sync-worker-backlog">
                <dt>Queue backlog</dt>
                <dd>
                  {backlogEntries.map(([state, count]) => (
                    <span
                      key={state}
                      className={`der-pill ${backlogStateTone(state, count)}`}
                      data-test={`sync-worker-backlog-${state}`}
                      style={{ marginRight: 14 }}
                    >
                      {formatBacklogLabel(state)}: {count}
                    </span>
                  ))}
                </dd>
              </div>
            )}
          </dl>
        </section>
      )}

      {tab === 'drift' && (
        <section className="der-panel" data-test="sync-status-drift">
          {drift.driftId == null ? (
            <p
              data-test="sync-drift-none"
              style={{ margin: 0, fontSize: 14, color: 'var(--der-ink-500)' }}
            >
              No metadata snapshots compared yet.
              {drift.message ? ` (${drift.message})` : ''}
            </p>
          ) : (
            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Captured</dt>
                <dd data-test="sync-drift-captured">
                  <span className="der-code-chip">{drift.capturedAt}</span>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Snapshots</dt>
                <dd data-test="sync-drift-snapshots">
                  #{drift.snapshotFrom} → #{drift.snapshotTo}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Fingerprint</dt>
                <dd data-test="sync-drift-fingerprint">
                  <span className="der-code-chip">
                    {(drift.fingerprintFrom ?? '').slice(0, 8)} →{' '}
                    {(drift.fingerprintTo ?? '').slice(0, 8)}
                  </span>
                </dd>
              </div>
            </dl>
          )}
        </section>
      )}
    </div>
  );
}
