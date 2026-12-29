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

/**
 * Device-client Module → Network status.
 * Full-width soft editorial view of the edge appliance's WAN/LAN posture,
 * facility Wi-Fi access point, network interfaces, peer edge appliances,
 * connected facility devices, and active P2P links.
 */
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

      // Peer & mesh topology details are loaded alongside without blocking core status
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
  const apRunning = (ap as Record<string, unknown>).running;
  const meshDevices = mesh?.devices ?? [];
  const p2pConnections = (mesh?.connections ?? []).filter(
    (c) => (c.type ?? '').toLowerCase() === 'p2p',
  );
  const effectivePeers = peers.length > 0 ? peers : (mesh?.peers ?? []);

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="network-status-heading">Network</h1>
            <span className="der-pill der-pill--neutral">
              {upCount} / {ifaces.length} interfaces up
            </span>
            {mesh?.summary && (
              <span className="der-pill der-pill--neutral">
                {mesh.summary.devicesOnline ?? 0} / {mesh.summary.devices ?? 0} devices online
              </span>
            )}
          </div>
          <p className="der-pro-header__sub">
            Live view of the edge appliance&apos;s network posture — WAN/LAN uplinks, local
            facility Wi-Fi access point, physical interfaces, peer edge nodes, and facility
            mesh devices.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/peers" className="der-copy-btn">Open Device Peers →</Link>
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

      <div className="der-grid-2">
        <section className="der-panel" data-test="network-status-summary">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Network summary</h2>
              <p className="der-panel__subtitle">
                Current connectivity and routing indicators reported by the edge host.
              </p>
            </div>
          </div>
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

        <section className="der-panel" data-test="network-status-ap">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Facility Wi-Fi access point</h2>
              <p className="der-panel__subtitle">
                Local wireless hotspot used by clinic tablets and workstations.
              </p>
            </div>
            {typeof apRunning === 'boolean' && (
              <span className={`der-pill ${apRunning ? 'der-pill--ok' : 'der-pill--danger'}`}>
                {apRunning ? 'Running' : 'Stopped'}
              </span>
            )}
          </div>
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
      </div>

      <section className="der-panel" data-test="network-status-peers">
        <div className="der-panel__head">
          <div>
            <h2 className="der-panel__title">Peer edge network</h2>
            <p className="der-panel__subtitle">
              Paired DER peer appliances and encrypted WireGuard/mesh tunnels.
            </p>
          </div>
          <span className="der-pill der-pill--neutral">
            {effectivePeers.length} {effectivePeers.length === 1 ? 'peer' : 'peers'}
          </span>
        </div>
        {effectivePeers.length === 0 ? (
          <p data-test="network-peers-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
            No remote peer DER appliances paired yet. Configure site-to-site peers in the Admin
            Console or use <Link to="/peers">Device Peers</Link> for direct clinic device handoffs.
          </p>
        ) : (
          <DataTable>
            <DataTableHead>
              <DataTableRow>
                <DataTableColumnHeader>Peer node</DataTableColumnHeader>
                <DataTableColumnHeader>Site</DataTableColumnHeader>
                <DataTableColumnHeader>Endpoint</DataTableColumnHeader>
                <DataTableColumnHeader>Allowed IPs</DataTableColumnHeader>
                <DataTableColumnHeader>State</DataTableColumnHeader>
                <DataTableColumnHeader>Trust</DataTableColumnHeader>
                <DataTableColumnHeader>Last handshake</DataTableColumnHeader>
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

      <section className="der-panel" data-test="network-status-mesh-devices">
        <div className="der-panel__head">
          <div>
            <h2 className="der-panel__title">Facility mesh devices &amp; P2P links</h2>
            <p className="der-panel__subtitle">
              Approved tablets and workstations active on this facility&apos;s local DER network.
            </p>
          </div>
          <span className="der-pill der-pill--neutral">
            {meshDevices.length} {meshDevices.length === 1 ? 'device' : 'devices'}
            {p2pConnections.length > 0 ? ` · ${p2pConnections.length} P2P links` : ''}
          </span>
        </div>
        {meshDevices.length === 0 ? (
          <p data-test="network-mesh-devices-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
            No approved facility devices reported on the local mesh yet.
          </p>
        ) : (
          <DataTable>
            <DataTableHead>
              <DataTableRow>
                <DataTableColumnHeader>Device</DataTableColumnHeader>
                <DataTableColumnHeader>Link</DataTableColumnHeader>
                <DataTableColumnHeader>IPv4</DataTableColumnHeader>
                <DataTableColumnHeader>Status</DataTableColumnHeader>
                <DataTableColumnHeader>Sync queue</DataTableColumnHeader>
                <DataTableColumnHeader>Last seen</DataTableColumnHeader>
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

      <section className="der-panel" data-test="network-status-ifaces">
        <div className="der-panel__head">
          <div>
            <h2 className="der-panel__title">Network interfaces</h2>
            <p className="der-panel__subtitle">
              Physical Ethernet, Wi-Fi, and VPN adapters detected on the edge appliance.
            </p>
          </div>
          <span className="der-pill der-pill--neutral">
            {ifaces.length} {ifaces.length === 1 ? 'adapter' : 'adapters'}
          </span>
        </div>
        {ifaces.length === 0 ? (
          <EmptyBlock title="No interfaces" testId="network-ifaces-empty">
            The edge reports no network interfaces.
          </EmptyBlock>
        ) : (
          <DataTable>
            <DataTableHead>
              <DataTableRow>
                <DataTableColumnHeader>Name</DataTableColumnHeader>
                <DataTableColumnHeader>State</DataTableColumnHeader>
                <DataTableColumnHeader>Purpose</DataTableColumnHeader>
                <DataTableColumnHeader>IPv4</DataTableColumnHeader>
                <DataTableColumnHeader>MAC</DataTableColumnHeader>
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

      <p className="der-pro-note">
        <strong>Read-only operator view:</strong> Interface configuration, Wi-Fi passphrase
        rotation, firewall rules, and site-to-site peer mesh administration are managed in the
        Admin Console (<code>/admin</code>).
      </p>
    </div>
  );
}
