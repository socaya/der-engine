import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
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
  AccessPointStatus,
  NetworkInterface,
  NetworkMeshSnapshot,
  NetworkPeer,
  NetworkStatus as NetStatus,
} from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { formatRelativeTime, humanizeKey } from './screenFormatters';

export interface NetworkStatusProps {
  readonly api?: Pick<
    typeof edgeApi,
    'networkStatus' | 'listNetworkInterfaces' | 'networkAccessPoint'
  > & Partial<Pick<typeof edgeApi, 'listNetworkPeers' | 'networkMesh'>>;
}

type NetTab = 'summary' | 'ap' | 'peers' | 'devices' | 'interfaces';

function pickString(v: unknown): string {
  if (v === null || v === undefined) return '—';
  if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') {
    return String(v);
  }
  return '—';
}

function renderHumanValue(key: string, v: unknown): JSX.Element {
  if (typeof v === 'boolean') {
    const positiveLabel = key === 'running'
      ? 'Running'
      : key.toLowerCase().includes('online') || key.toLowerCase().includes('available')
        ? 'Online'
        : 'Yes';
    const negativeLabel = key === 'running'
      ? 'Stopped'
      : key.toLowerCase().includes('online') || key.toLowerCase().includes('available')
        ? 'Offline'
        : 'No';
    return (
      <span className={`der-pill ${v ? 'der-pill--ok' : 'der-pill--danger'}`}>
        {v ? positiveLabel : negativeLabel}
      </span>
    );
  }
  const text = pickString(v);
  if (key === 'ssid' || key === 'ipv4' || key === 'hostname' || key === 'mdnsName' || key === 'fingerprint') {
    return <code className="der-code-chip">{text}</code>;
  }
  return <span>{text}</span>;
}

function stateTone(stateText: string): 'ok' | 'warn' | 'danger' | 'neutral' {
  const low = stateText.toLowerCase();
  if (low === 'up' || low === 'connected' || low === 'running' || low === 'online' || low === 'active' || low === 'synced') {
    return 'ok';
  }
  if (low === 'handshaking' || low === 'degraded' || low === 'pending' || low === 'syncing') {
    return 'warn';
  }
  if (low === 'down' || low === 'disconnected' || low === 'error' || low === 'offline' || low === 'revoked') {
    return 'danger';
  }
  return 'neutral';
}

export function NetworkStatus(
  { api = edgeApi }: NetworkStatusProps = {},
): JSX.Element {
  const [status, setStatus] = useState<NetStatus | null>(null);
  const [ifaces, setIfaces] = useState<NetworkInterface[] | null>(null);
  const [ap, setAp] = useState<AccessPointStatus | null>(null);
  const [peers, setPeers] = useState<NetworkPeer[]>([]);
  const [mesh, setMesh] = useState<NetworkMeshSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [tab, setTab] = useState<NetTab>('summary');

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      const [s, iResp, a] = await Promise.all([
        api.networkStatus(),
        api.listNetworkInterfaces(),
        api.networkAccessPoint(),
      ]);
      setStatus(s);
      setIfaces(iResp.interfaces);
      setAp(a);

      const [peerRes, meshRes] = await Promise.allSettled([
        api.listNetworkPeers ? api.listNetworkPeers() : Promise.resolve({ peers: [] }),
        api.networkMesh ? api.networkMesh() : Promise.resolve(null),
      ]);
      if (peerRes.status === 'fulfilled' && peerRes.value) {
        setPeers(peerRes.value.peers ?? []);
      }
      if (meshRes.status === 'fulfilled') {
        setMesh(meshRes.value);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      if (isRefresh) setRefreshing(false);
    }
  }, [api]);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const [s, iResp, a] = await Promise.all([
          api.networkStatus(),
          api.listNetworkInterfaces(),
          api.networkAccessPoint(),
        ]);
        if (cancelled) return;
        setStatus(s);
        setIfaces(iResp.interfaces);
        setAp(a);

        const [peerRes, meshRes] = await Promise.allSettled([
          api.listNetworkPeers ? api.listNetworkPeers() : Promise.resolve({ peers: [] }),
          api.networkMesh ? api.networkMesh() : Promise.resolve(null),
        ]);
        if (cancelled) return;
        if (peerRes.status === 'fulfilled' && peerRes.value) {
          setPeers(peerRes.value.peers ?? []);
        }
        if (meshRes.status === 'fulfilled') {
          setMesh(meshRes.value);
        }
      } catch (err) {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [api]);

  if (error) {
    return (
      <div className="der-module-status der-pro-page">
        <ErrorBlock title="Could not load network status" testId="network-status-error">
          {error}
        </ErrorBlock>
        <div>
          <Button secondary onClick={() => { void load(true); }}>
            Retry
          </Button>
        </div>
      </div>
    );
  }
  if (status === null || ifaces === null || ap === null) {
    return <LoadingBlock testId="network-status-loading" />;
  }

  const statusEntries = Object.entries(status).filter(
    ([, v]) => v !== null && v !== undefined && typeof v !== 'object',
  );
  const apEntries = Object.entries(ap).filter(
    ([, v]) => v !== null && v !== undefined && typeof v !== 'object',
  );

  const upCount = ifaces.filter((i) => stateTone(pickString(i.state)) === 'ok').length;
  const meshDevices = mesh?.devices ?? [];
  const effectivePeers = peers.length > 0 ? peers : (mesh?.peers ?? []);

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="network-status-heading">Network</h1>
            <span className="der-pill der-pill--neutral">
              {upCount}/{ifaces.length} interfaces up
            </span>
          </div>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/peers" className="der-copy-btn">Device Peers</Link>
          <Button
            secondary
            small
            disabled={refreshing}
            onClick={() => { void load(true); }}
          >
            {refreshing ? 'Refreshing…' : 'Refresh'}
          </Button>
        </div>
      </header>

      <nav className="der-tabs" role="tablist" aria-label="Network sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'summary'}
          data-test="network-tab-summary"
          className={`der-tab${tab === 'summary' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('summary')}
        >
          Summary
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'ap'}
          data-test="network-tab-ap"
          className={`der-tab${tab === 'ap' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('ap')}
        >
          Wi-Fi AP
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'peers'}
          data-test="network-tab-peers"
          className={`der-tab${tab === 'peers' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('peers')}
        >
          Peer network ({effectivePeers.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'devices'}
          data-test="network-tab-devices"
          className={`der-tab${tab === 'devices' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('devices')}
        >
          Mesh devices ({meshDevices.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'interfaces'}
          data-test="network-tab-interfaces"
          className={`der-tab${tab === 'interfaces' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('interfaces')}
        >
          Interfaces ({ifaces.length})
        </button>
      </nav>

      {tab === 'summary' && (
        <section className="der-panel" data-test="network-status-summary">
          {statusEntries.length === 0 ? (
            <p data-test="network-status-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
              No network summary available.
            </p>
          ) : (
            <dl className="der-kv-list">
              {statusEntries.map(([k, v]) => (
                <div key={k} className="der-kv-row" data-test={`network-status-${k}`}>
                  <dt>{humanizeKey(k)}</dt>
                  <dd>{renderHumanValue(k, v)}</dd>
                </div>
              ))}
              {mesh?.der?.fingerprint && (
                <div className="der-kv-row">
                  <dt>Mesh CA fingerprint</dt>
                  <dd><code className="der-code-chip">{mesh.der.fingerprint}</code></dd>
                </div>
              )}
              {mesh?.der?.ipAddress && (
                <div className="der-kv-row">
                  <dt>Mesh gateway IP</dt>
                  <dd><code className="der-code-chip">{mesh.der.ipAddress}</code></dd>
                </div>
              )}
            </dl>
          )}
        </section>
      )}

      {tab === 'ap' && (
        <section className="der-panel" data-test="network-status-ap">
          {apEntries.length === 0 ? (
            <p data-test="network-ap-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
              Access-point not configured.
            </p>
          ) : (
            <dl className="der-kv-list">
              {apEntries.map(([k, v]) => (
                <div key={k} className="der-kv-row" data-test={`network-ap-${k}`}>
                  <dt>{humanizeKey(k)}</dt>
                  <dd>{renderHumanValue(k, v)}</dd>
                </div>
              ))}
            </dl>
          )}
        </section>
      )}

      {tab === 'peers' && (
        <section className="der-panel" data-test="network-status-peers">
          {effectivePeers.length === 0 ? (
            <p data-test="network-peers-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
              No peer appliances paired.
            </p>
          ) : (
            <DataTable layout="fixed" width="100%">
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader width="18%">Peer node</DataTableColumnHeader>
                  <DataTableColumnHeader width="12%">Site</DataTableColumnHeader>
                  <DataTableColumnHeader width="20%">Endpoint</DataTableColumnHeader>
                  <DataTableColumnHeader width="16%">Allowed IPs</DataTableColumnHeader>
                  <DataTableColumnHeader width="11%">State</DataTableColumnHeader>
                  <DataTableColumnHeader width="11%">Trust</DataTableColumnHeader>
                  <DataTableColumnHeader width="12%">Last handshake</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {effectivePeers.map((p) => {
                  const label = pickString(p.nodeId ?? (p as Record<string, unknown>).name ?? p.id);
                  const stateText = pickString(p.state ?? (p as Record<string, unknown>).status);
                  const trustText = pickString(p.trust);
                  const hs = p.lastHandshake ? (formatRelativeTime(p.lastHandshake) || p.lastHandshake) : '—';
                  return (
                    <DataTableRow key={p.id} dataTest={`network-peer-${p.id}`}>
                      <DataTableCell><strong>{label}</strong></DataTableCell>
                      <DataTableCell>{pickString(p.siteId)}</DataTableCell>
                      <DataTableCell><code className="der-code-chip">{pickString(p.endpoint)}</code></DataTableCell>
                      <DataTableCell><code className="der-code-chip">{pickString(p.allowedIps)}</code></DataTableCell>
                      <DataTableCell>
                        <span className={`der-pill der-pill--${stateTone(stateText)}`}>{stateText}</span>
                      </DataTableCell>
                      <DataTableCell>{trustText}</DataTableCell>
                      <DataTableCell>{hs}</DataTableCell>
                    </DataTableRow>
                  );
                })}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}

      {tab === 'devices' && (
        <section className="der-panel" data-test="network-status-mesh-devices">
          {meshDevices.length === 0 ? (
            <p data-test="network-mesh-devices-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
              No facility mesh devices online.
            </p>
          ) : (
            <DataTable layout="fixed" width="100%">
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader width="22%">Device</DataTableColumnHeader>
                  <DataTableColumnHeader width="12%">Link</DataTableColumnHeader>
                  <DataTableColumnHeader width="18%">IPv4</DataTableColumnHeader>
                  <DataTableColumnHeader width="14%">Status</DataTableColumnHeader>
                  <DataTableColumnHeader width="16%">Sync queue</DataTableColumnHeader>
                  <DataTableColumnHeader width="18%">Last seen</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {meshDevices.map((d) => {
                  const st = pickString(d.status);
                  const syncState = d.sync?.state ?? 'synced';
                  const pending = d.sync?.pending ?? 0;
                  const seen = d.lastSeen ? (formatRelativeTime(d.lastSeen) || d.lastSeen) : '—';
                  return (
                    <DataTableRow key={d.id} dataTest={`network-mesh-device-${d.id}`}>
                      <DataTableCell>
                        <strong>{pickString(d.name ?? d.id)}</strong>
                      </DataTableCell>
                      <DataTableCell>{pickString(d.link ?? d.formFactor)}</DataTableCell>
                      <DataTableCell><code className="der-code-chip">{pickString(d.ip)}</code></DataTableCell>
                      <DataTableCell>
                        <span className={`der-pill der-pill--${stateTone(st)}`}>{st}</span>
                      </DataTableCell>
                      <DataTableCell>
                        <span className={`der-pill der-pill--${stateTone(syncState)}`}>
                          {pending > 0 ? `${pending} pending` : syncState}
                        </span>
                      </DataTableCell>
                      <DataTableCell>{seen}</DataTableCell>
                    </DataTableRow>
                  );
                })}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}

      {tab === 'interfaces' && (
        <section className="der-panel" data-test="network-status-ifaces">
          {ifaces.length === 0 ? (
            <EmptyBlock title="No interfaces" testId="network-ifaces-empty">
              The edge reports no network interfaces.
            </EmptyBlock>
          ) : (
            <DataTable layout="fixed" width="100%">
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader width="14%">Name</DataTableColumnHeader>
                  <DataTableColumnHeader width="12%">State</DataTableColumnHeader>
                  <DataTableColumnHeader width="18%">Purpose</DataTableColumnHeader>
                  <DataTableColumnHeader width="26%">IPv4</DataTableColumnHeader>
                  <DataTableColumnHeader width="30%">MAC</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {ifaces.map((i) => {
                  const stateText = pickString(i.state);
                  const purposeText = pickString(i.purpose);
                  const ipv4Text = pickString(i.ipv4);
                  const macText = pickString(i.mac);
                  return (
                    <DataTableRow key={i.name} dataTest={`network-iface-${i.name}`}>
                      <DataTableCell>
                        <code className="der-code-chip">{i.name}</code>
                      </DataTableCell>
                      <DataTableCell>
                        {stateText === '—'
                          ? '—'
                          : <span className={`der-pill der-pill--${stateTone(stateText)}`}>{stateText}</span>}
                      </DataTableCell>
                      <DataTableCell>{purposeText}</DataTableCell>
                      <DataTableCell>
                        {ipv4Text === '—' ? '—' : <code className="der-code-chip">{ipv4Text}</code>}
                      </DataTableCell>
                      <DataTableCell>
                        {macText === '—' ? '—' : <code className="der-code-chip">{macText}</code>}
                      </DataTableCell>
                    </DataTableRow>
                  );
                })}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}
    </div>
  );
}
