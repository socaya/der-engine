import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  DataTable,
  DataTableBody,
  DataTableCell,
  DataTableColumnHeader,
  DataTableHead,
  DataTableRow,
  NoticeBox,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type {
  CompatSnapshot,
  Dhis2DetailsSnapshot,
  Dhis2PingSnapshot,
} from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import {
  describeLatency,
  formatReadableDateTime,
  formatRelativeTime,
} from './screenFormatters';

export interface Dhis2StatusProps {
  readonly api?: Partial<Pick<typeof edgeApi, 'dhis2Details'>>
    & Pick<typeof edgeApi, 'dhis2Ping' | 'dhis2Compat'>;
}

type Dhis2Tab = 'connection' | 'instance' | 'compat' | 'metadata' | 'apis';

function statusText(s: string): JSX.Element {
  const upper = s.toUpperCase();
  if (upper === 'COMPATIBLE' || upper === 'OK' || upper === 'UP' || upper === 'ONLINE' || upper === 'REACHABLE') {
    return <span className="der-pill der-pill--ok">{s}</span>;
  }
  if (upper === 'DEGRADED' || upper === 'WARNING' || upper === 'MISMATCH_ALLOWED') {
    return <span className="der-pill der-pill--warn">{s}</span>;
  }
  return <span className="der-pill der-pill--danger">{s}</span>;
}

function buildFallbackDetails(
  ping: Dhis2PingSnapshot,
  compat: CompatSnapshot,
): Dhis2DetailsSnapshot {
  return {
    reachability: ping,
    instance: {
      systemName: null,
      systemId: null,
      version: ping.observedVersion ?? compat.observedVersion ?? null,
      revision: compat.revision ?? null,
      buildTime: compat.buildTime ?? null,
      contextPath: null,
      calendar: null,
      dateFormat: null,
      serverTimeZoneId: null,
      serverTimeZoneDisplayName: null,
      serverDate: null,
      lastAnalyticsTableSuccess: null,
      lastAnalyticsTableRuntime: null,
      databaseName: null,
      spatialSupport: null,
    },
    connection: {
      configuredUrl: null,
      authMode: null,
      serviceAccount: null,
      connectTimeoutMs: null,
      proxyEnabled: null,
      proxyAllowWrites: null,
      updatedAt: null,
      boundOrgUnit: { bound: false, orgUnitId: null, displayName: null, path: null },
    },
    compatibility: {
      ...compat,
      endpoints: [],
    },
    metadata: { available: false },
  };
}

export function Dhis2Status({ api = edgeApi }: Dhis2StatusProps = {}): JSX.Element {
  const [details, setDetails] = useState<Dhis2DetailsSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [tab, setTab] = useState<Dhis2Tab>('connection');
  const [apiSearch, setApiSearch] = useState('');
  const [apiDomain, setApiDomain] = useState('ALL');

  const fetchAll = useCallback(async (forceRefresh: boolean): Promise<Dhis2DetailsSnapshot> => {
    if (typeof api.dhis2Details === 'function') {
      return await api.dhis2Details(forceRefresh);
    }
    const [p, c] = await Promise.all([api.dhis2Ping(), api.dhis2Compat()]);
    return buildFallbackDetails(p, c);
  }, [api]);

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      setDetails(await fetchAll(isRefresh));
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      if (isRefresh) setRefreshing(false);
    }
  }, [fetchAll]);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const res = await fetchAll(false);
        if (!cancelled) setDetails(res);
      } catch (err) {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [fetchAll]);

  const apiEndpoints = useMemo(() => details?.supportedApis?.endpoints ?? [], [details]);
  const apiDomains = useMemo(() => details?.supportedApis?.domains ?? [], [details]);

  const filteredApis = useMemo(() => {
    const q = apiSearch.trim().toLowerCase();
    return apiEndpoints.filter((ep) => {
      if (apiDomain !== 'ALL' && ep.domain !== apiDomain) return false;
      if (!q) return true;
      return ep.path.toLowerCase().includes(q)
        || ep.domain.toLowerCase().includes(q)
        || ep.methods.some((m) => m.toLowerCase().includes(q))
        || (ep.controller?.toLowerCase().includes(q) ?? false);
    });
  }, [apiEndpoints, apiDomain, apiSearch]);

  if (error) {
    return (
      <div className="der-module-status der-pro-page">
        <ErrorBlock title="Could not load DHIS2 status" testId="dhis2-status-error">
          {error}
        </ErrorBlock>
        <div>
          <Button secondary onClick={() => { void load(true); }}>
            Retry probe
          </Button>
        </div>
      </div>
    );
  }
  if (!details) {
    return <LoadingBlock testId="dhis2-status-loading" />;
  }

  const { reachability: ping, instance, connection, compatibility: compat, metadata, supportedApis } = details;
  const compatOk = compat.status === 'COMPATIBLE' || compat.status === 'OK' || compat.status === 'UP';
  const compatWarn = compat.status === 'DEGRADED' || compat.status === 'WARNING' || compat.status === 'MISMATCH_ALLOWED';
  const latencyInfo = describeLatency(ping.latencyMs);
  const endpoints = compat.endpoints ?? [];
  const counts = metadata.counts;

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="dhis2-status-heading">
              {instance.systemName ? `DHIS2 — ${instance.systemName}` : 'Central DHIS2'}
            </h1>
            <span className={`der-pill ${ping.reachable ? 'der-pill--ok' : 'der-pill--danger'}`}>
              {ping.reachable ? `Online · ${ping.latencyMs} ms` : 'Offline'}
            </span>
          </div>
        </div>
        <div className="der-pro-header__actions">
          <Button
            secondary
            small
            disabled={refreshing}
            onClick={() => { void load(true); }}
          >
            {refreshing ? 'Checking…' : 'Check connection'}
          </Button>
        </div>
      </header>

      <nav className="der-tabs" role="tablist" aria-label="DHIS2 status sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'connection'}
          data-test="dhis2-tab-reachability"
          className={`der-tab${tab === 'connection' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('connection')}
        >
          Connection
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'instance'}
          data-test="dhis2-tab-instance"
          className={`der-tab${tab === 'instance' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('instance')}
        >
          Instance
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'compat'}
          data-test="dhis2-tab-compat"
          className={`der-tab${tab === 'compat' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('compat')}
        >
          Compatibility{endpoints.length > 0 ? ` (${endpoints.length})` : ''}
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'metadata'}
          data-test="dhis2-tab-metadata"
          className={`der-tab${tab === 'metadata' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('metadata')}
        >
          Metadata mirror
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'apis'}
          data-test="dhis2-tab-apis"
          className={`der-tab${tab === 'apis' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('apis')}
        >
          DHIS2 APIs{apiEndpoints.length > 0 ? ` (${apiEndpoints.length})` : ''}
        </button>
      </nav>

      {tab === 'connection' && (
        <section className="der-panel" data-test="dhis2-status-ping">
          {ping.message && (
            <NoticeBox
              warning={ping.reachable}
              error={!ping.reachable}
              title="Probe note"
            >
              <span data-test="dhis2-ping-message">{ping.message}</span>
            </NoticeBox>
          )}

          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Status</dt>
              <dd>
                {ping.reachable
                  ? <span className="der-pill der-pill--ok" data-test="dhis2-ping-ok">Reachable</span>
                  : <span className="der-pill der-pill--danger" data-test="dhis2-ping-fail">Unreachable</span>}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Central URL</dt>
              <dd data-test="dhis2-configured-url">
                {connection.configuredUrl ? (
                  <a href={connection.configuredUrl} target="_blank" rel="noreferrer" className="der-row-link">
                    <code className="der-code-chip">{connection.configuredUrl}</code>
                  </a>
                ) : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Observed version</dt>
              <dd data-test="dhis2-ping-version">
                <code className="der-code-chip">{ping.observedVersion ?? instance.version ?? '—'}</code>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Latency</dt>
              <dd data-test="dhis2-ping-latency">
                <span>{ping.latencyMs} ms</span>
                {ping.reachable && (
                  <span className={`der-pill der-pill--${latencyInfo.tone}`}>
                    {latencyInfo.label}
                  </span>
                )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Probed at</dt>
              <dd>
                <span>{formatReadableDateTime(ping.probedAt)}</span>
                {formatRelativeTime(ping.probedAt) && (
                  <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                    ({formatRelativeTime(ping.probedAt)})
                  </span>
                )}
              </dd>
            </div>
            {ping.gateState && (
              <div className="der-kv-row">
                <dt>Reachability gate</dt>
                <dd data-test="dhis2-gate-state">
                  {statusText(ping.gateState)}
                  {ping.gateSince && (
                    <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                      since {formatReadableDateTime(ping.gateSince)}
                    </span>
                  )}
                  {(ping.consecutiveSuccess != null || ping.consecutiveFailure != null) && (
                    <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                      · {ping.consecutiveSuccess ?? 0} ok / {ping.consecutiveFailure ?? 0} fail
                    </span>
                  )}
                </dd>
              </div>
            )}
            {ping.drainsAllowed != null && (
              <div className="der-kv-row">
                <dt>Outbound sync drain</dt>
                <dd>
                  <span className={`der-pill ${ping.drainsAllowed ? 'der-pill--ok' : 'der-pill--warn'}`}>
                    {ping.drainsAllowed ? 'Allowed' : 'Paused (offline)'}
                  </span>
                </dd>
              </div>
            )}
            <div className="der-kv-row">
              <dt>Authentication</dt>
              <dd data-test="dhis2-auth-mode">
                <span>{connection.authMode ?? '—'}</span>
                {connection.serviceAccount && (
                  <code className="der-code-chip">({connection.serviceAccount})</code>
                )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Connect timeout</dt>
              <dd>{connection.connectTimeoutMs != null ? `${connection.connectTimeoutMs} ms` : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>API read proxy</dt>
              <dd>
                {connection.proxyEnabled == null
                  ? '—'
                  : (
                    <span className={`der-pill ${connection.proxyEnabled ? 'der-pill--ok' : 'der-pill--neutral'}`}>
                      {connection.proxyEnabled
                        ? (connection.proxyAllowWrites ? 'Enabled (read & write)' : 'Enabled (read-only)')
                        : 'Disabled'}
                    </span>
                  )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Bound facility</dt>
              <dd data-test="dhis2-bound-ou">
                {connection.boundOrgUnit.bound ? (
                  <>
                    <strong>{connection.boundOrgUnit.displayName ?? connection.boundOrgUnit.orgUnitId}</strong>
                    {connection.boundOrgUnit.orgUnitId && (
                      <code className="der-code-chip">{connection.boundOrgUnit.orgUnitId}</code>
                    )}
                    {connection.boundOrgUnit.path && (
                      <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                        {connection.boundOrgUnit.path}
                      </span>
                    )}
                  </>
                ) : (
                  <span className="der-pill der-pill--warn">Not bound</span>
                )}
              </dd>
            </div>
          </dl>
        </section>
      )}

      {tab === 'instance' && (
        <section className="der-panel" data-test="dhis2-status-instance">
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>System name</dt>
              <dd data-test="dhis2-system-name">{instance.systemName ?? '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>System ID</dt>
              <dd data-test="dhis2-system-id">
                {instance.systemId ? <code className="der-code-chip">{instance.systemId}</code> : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Context path</dt>
              <dd>
                {instance.contextPath ? <code className="der-code-chip">{instance.contextPath}</code> : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Version</dt>
              <dd><code className="der-code-chip">{instance.version ?? '—'}</code></dd>
            </div>
            <div className="der-kv-row">
              <dt>Revision</dt>
              <dd>{instance.revision ? <code className="der-code-chip">{instance.revision}</code> : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Build time</dt>
              <dd>{instance.buildTime ? formatReadableDateTime(instance.buildTime) : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Calendar</dt>
              <dd data-test="dhis2-calendar">{instance.calendar ?? '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Date format</dt>
              <dd>{instance.dateFormat ? <code className="der-code-chip">{instance.dateFormat}</code> : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Server time zone</dt>
              <dd data-test="dhis2-timezone">
                {instance.serverTimeZoneId
                  ? `${instance.serverTimeZoneId}${instance.serverTimeZoneDisplayName ? ` (${instance.serverTimeZoneDisplayName})` : ''}`
                  : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Server clock</dt>
              <dd>{instance.serverDate ? formatReadableDateTime(instance.serverDate) : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Last analytics run</dt>
              <dd>
                {instance.lastAnalyticsTableSuccess
                  ? `${formatReadableDateTime(instance.lastAnalyticsTableSuccess)}${instance.lastAnalyticsTableRuntime ? ` (${instance.lastAnalyticsTableRuntime})` : ''}`
                  : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Database</dt>
              <dd data-test="dhis2-database">
                {instance.databaseName ? <code className="der-code-chip">{instance.databaseName}</code> : '—'}
                {instance.spatialSupport != null && (
                  <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                    · PostGIS {instance.spatialSupport ? 'enabled' : 'disabled'}
                  </span>
                )}
              </dd>
            </div>
          </dl>
        </section>
      )}

      {tab === 'compat' && (
        <section className="der-panel" data-test="dhis2-status-compat">
          {compat.message && (
            <NoticeBox
              warning={compatWarn}
              error={!compatOk && !compatWarn}
              title="Compatibility diagnostic"
            >
              <span data-test="dhis2-compat-message">{compat.message}</span>
            </NoticeBox>
          )}

          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Status</dt>
              <dd data-test="dhis2-compat-status">{statusText(compat.status)}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Active profile</dt>
              <dd>{compat.profileName ? <code className="der-code-chip">{compat.profileName}</code> : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Pinned version</dt>
              <dd data-test="dhis2-compat-pin">
                <code className="der-code-chip">{compat.pinnedVersion ?? '—'}</code>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Observed version</dt>
              <dd data-test="dhis2-compat-observed">
                <code className="der-code-chip">{compat.observedVersion ?? '—'}</code>
              </dd>
            </div>
            {(compat.minSupportedVersion || compat.maxTestedVersion) && (
              <div className="der-kv-row">
                <dt>Supported range</dt>
                <dd>
                  <code className="der-code-chip">
                    {compat.minSupportedVersion ?? '—'} – {compat.maxTestedVersion ?? '—'}
                  </code>
                  {compat.compatMode && (
                    <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                      ({compat.compatMode})
                    </span>
                  )}
                </dd>
              </div>
            )}
            <div className="der-kv-row">
              <dt>Revision</dt>
              <dd>{compat.revision ? <code className="der-code-chip">{compat.revision}</code> : '—'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Build time</dt>
              <dd>{compat.buildTime ? formatReadableDateTime(compat.buildTime) : '—'}</dd>
            </div>
            {compat.probeCapturedAt && (
              <div className="der-kv-row">
                <dt>Capability probe</dt>
                <dd>
                  <span>{formatReadableDateTime(compat.probeCapturedAt)}</span>
                  {compat.probeDurationMs != null && (
                    <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                      ({compat.probeDurationMs} ms)
                    </span>
                  )}
                </dd>
              </div>
            )}
          </dl>

          {endpoints.length > 0 && (
            <DataTable layout="fixed" width="100%">
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader width="36%">Endpoint</DataTableColumnHeader>
                  <DataTableColumnHeader width="80px">Method</DataTableColumnHeader>
                  <DataTableColumnHeader width="76px">HTTP</DataTableColumnHeader>
                  <DataTableColumnHeader width="90px">Duration</DataTableColumnHeader>
                  <DataTableColumnHeader width="96px">Result</DataTableColumnHeader>
                  <DataTableColumnHeader>Notes</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {endpoints.map((ep, i) => (
                  <DataTableRow key={`${ep.method}:${ep.endpoint}:${i}`}>
                    <DataTableCell>
                      <code className="der-code-chip">{ep.endpoint}</code>
                    </DataTableCell>
                    <DataTableCell>{ep.method}</DataTableCell>
                    <DataTableCell>{ep.status > 0 ? ep.status : '—'}</DataTableCell>
                    <DataTableCell>{ep.durationMs} ms</DataTableCell>
                    <DataTableCell>
                      <span className={`der-pill ${ep.reachable ? 'der-pill--ok' : 'der-pill--danger'}`}>
                        {ep.reachable ? 'OK' : 'Failed'}
                      </span>
                    </DataTableCell>
                    <DataTableCell>
                      <span className="der-cell-ellipsis" title={ep.notes ?? ''}>
                        {ep.notes ?? '—'}
                      </span>
                    </DataTableCell>
                  </DataTableRow>
                ))}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}

      {tab === 'metadata' && (
        <section className="der-panel" data-test="dhis2-status-metadata">
          {!metadata.available ? (
            <p style={{ margin: 0, fontSize: 14, color: 'var(--der-ink-500)' }} data-test="dhis2-metadata-empty">
              No metadata snapshot synced from Central DHIS2 yet.
            </p>
          ) : (
            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Snapshot ID</dt>
                <dd data-test="dhis2-metadata-snapshot">
                  <code className="der-code-chip">#{metadata.snapshotId}</code>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Imported at</dt>
                <dd>
                  {metadata.importedAt ? formatReadableDateTime(metadata.importedAt) : '—'}
                  {metadata.importedAt && formatRelativeTime(metadata.importedAt) && (
                    <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }}>
                      ({formatRelativeTime(metadata.importedAt)})
                    </span>
                  )}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Imported from</dt>
                <dd>
                  {metadata.importedFrom ? <code className="der-code-chip">{metadata.importedFrom}</code> : '—'}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Central version</dt>
                <dd>
                  <code className="der-code-chip">{metadata.centralVersion ?? '—'}</code>
                  {metadata.centralRevision && (
                    <code className="der-code-chip">({metadata.centralRevision.slice(0, 8)})</code>
                  )}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Fingerprint</dt>
                <dd>
                  {metadata.fingerprint ? <code className="der-code-chip">{metadata.fingerprint}</code> : '—'}
                </dd>
              </div>
              {counts && (
                <>
                  <div className="der-kv-row">
                    <dt>Organisation units</dt>
                    <dd data-test="dhis2-meta-ous">{counts.organisationUnits.toLocaleString()}</dd>
                  </div>
                  <div className="der-kv-row">
                    <dt>Data elements</dt>
                    <dd>{counts.dataElements.toLocaleString()}</dd>
                  </div>
                  <div className="der-kv-row">
                    <dt>Data sets</dt>
                    <dd>{counts.dataSets.toLocaleString()}</dd>
                  </div>
                  <div className="der-kv-row">
                    <dt>Programs</dt>
                    <dd>{counts.programs.toLocaleString()}</dd>
                  </div>
                  <div className="der-kv-row">
                    <dt>Tracked entity types</dt>
                    <dd>{counts.trackedEntityTypes.toLocaleString()}</dd>
                  </div>
                </>
              )}
            </dl>
          )}
        </section>
      )}

      {tab === 'apis' && (
        <section className="der-panel" data-test="dhis2-status-apis">
          <dl className="der-kv-list" style={{ marginBottom: 14 }}>
            <div className="der-kv-row">
              <dt>Supported DHIS2</dt>
              <dd data-test="dhis2-apis-versions">
                <code className="der-code-chip">
                  {supportedApis?.supportedDhis2Versions ?? '2.41 – 2.44'}
                </code>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>API version prefixes</dt>
              <dd>
                <code className="der-code-chip">
                  /api/{'{'}
                  {(supportedApis?.supportedApiVersions ?? ['40', '41', '42', '43', '44']).join(',')}
                  {'}'}/* &amp; /api/*
                </code>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Registered endpoints</dt>
              <dd data-test="dhis2-apis-count">
                {apiEndpoints.length.toLocaleString()} across {apiDomains.length} domains
              </dd>
            </div>
          </dl>

          {apiEndpoints.length === 0 ? (
            <p style={{ margin: 0, fontSize: 13.5, color: 'var(--der-ink-500)' }} data-test="dhis2-apis-empty">
              No DHIS2 emulator endpoints reported by this server.
            </p>
          ) : (
            <>
              <div
                style={{
                  display: 'flex',
                  flexWrap: 'wrap',
                  alignItems: 'center',
                  gap: 10,
                  marginBottom: 12,
                }}
              >
                <input
                  type="search"
                  data-test="dhis2-apis-search"
                  aria-label="Filter DHIS2 API endpoints"
                  placeholder="Filter by path, method, or domain…"
                  value={apiSearch}
                  onChange={(e) => setApiSearch(e.target.value)}
                  style={{
                    flex: '1 1 240px',
                    minWidth: 200,
                    padding: '6px 10px',
                    fontSize: 13,
                    border: '1px solid var(--der-border, #d5dde5)',
                    background: 'transparent',
                    color: 'inherit',
                  }}
                />
                <select
                  data-test="dhis2-apis-domain"
                  aria-label="Filter by API domain"
                  value={apiDomain}
                  onChange={(e) => setApiDomain(e.target.value)}
                  style={{
                    padding: '6px 10px',
                    fontSize: 13,
                    border: '1px solid var(--der-border, #d5dde5)',
                    background: 'transparent',
                    color: 'inherit',
                  }}
                >
                  <option value="ALL">All domains ({apiEndpoints.length})</option>
                  {apiDomains.map((d) => {
                    const count = apiEndpoints.filter((ep) => ep.domain === d).length;
                    return (
                      <option key={d} value={d}>
                        {d} ({count})
                      </option>
                    );
                  })}
                </select>
                <span style={{ fontSize: 12.5, color: 'var(--der-ink-500)' }} data-test="dhis2-apis-shown">
                  Showing {filteredApis.length} of {apiEndpoints.length}
                </span>
              </div>

              <DataTable layout="fixed" width="100%">
                <DataTableHead>
                  <DataTableRow>
                    <DataTableColumnHeader width="46%">Endpoint</DataTableColumnHeader>
                    <DataTableColumnHeader width="20%">Methods</DataTableColumnHeader>
                    <DataTableColumnHeader width="22%">Domain</DataTableColumnHeader>
                    <DataTableColumnHeader width="12%">API Prefix</DataTableColumnHeader>
                  </DataTableRow>
                </DataTableHead>
                <DataTableBody>
                  {filteredApis.map((ep) => (
                    <DataTableRow key={ep.path}>
                      <DataTableCell>
                        <code className="der-code-chip">{ep.path}</code>
                      </DataTableCell>
                      <DataTableCell>
                        <span style={{ fontFamily: 'monospace', fontSize: 12 }}>
                          {ep.methods.join(' · ')}
                        </span>
                      </DataTableCell>
                      <DataTableCell>{ep.domain}</DataTableCell>
                      <DataTableCell>
                        <span style={{ fontSize: 12, color: 'var(--der-ink-500)' }}>
                          {ep.versioned ? 'v40–v44' : 'App shell'}
                        </span>
                      </DataTableCell>
                    </DataTableRow>
                  ))}
                </DataTableBody>
              </DataTable>
            </>
          )}
        </section>
      )}
    </div>
  );
}
