import { useEffect, useState } from 'react';
import { Panel, SyncStatusBar, Status, fmtAgo } from './shared';
import { UiIcon } from '../components/UiIcon';

interface EdgeRow {
  edgeId: string;
  displayName: string | null;
  siteId: string | null;
  role: 'self' | 'peer';
  firstSeenAt: string;
  lastSeenAt: string;
  announcedVersion: string | null;
  tags: string | null;
}

interface PeerHealth {
  peerId: string;
  nodeId: string | null;
  endpoint: string;
  state: string;
  trust: string;
  lastOutcome: string | null;
  lastLatencyMs: number | null;
  remoteVersion: string | null;
  samples24h: number;
  up24h: number;
  uptime24h: number | null;
}

interface FleetResponse {
  summary: {
    edgeCount?: number; peerCount?: number; peersUp24h?: number;
    latestHealthProbeAt?: string | null;
    self: { edgeId: string };
  };
  edges: EdgeRow[];
  peers: PeerHealth[];
}

async function fetchJson<T>(path: string): Promise<T> {
  const r = await fetch(path, { credentials: 'include' });
  const t = await r.text();
  return (t ? JSON.parse(t) : undefined) as T;
}

export function Fleet(): JSX.Element {
  const [data, setData] = useState<FleetResponse | null>(null);

  async function reload(): Promise<void> {
    try { setData(await fetchJson<FleetResponse>('/edge-api/v1/fleet')); }
    catch { /* ignore */ }
  }
  useEffect(() => {
    reload().catch(() => undefined);
    const t = setInterval(() => reload().catch(() => undefined), 30000);
    return () => clearInterval(t);
  }, []);

  const edgeCount  = data?.summary.edgeCount ?? 0;
  const peerCount  = data?.summary.peerCount ?? 0;
  const peersUp24h = data?.summary.peersUp24h ?? 0;

  return (
    <div className="ea-screen" data-test="fleet">
      <SyncStatusBar
        tone={peerCount === 0 ? 'muted' : peersUp24h > 0 ? 'success' : 'warning'}
        title="Fleet"
        statusLabel={`${edgeCount} edges · ${peersUp24h}/${peerCount} peers up 24 h`}
        actions={
          <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                  aria-label="Refresh fleet"
                  onClick={() => { reload().catch(() => undefined); }}>
            <UiIcon icon="refresh" size={14} /><span>Refresh</span>
          </button>
        }
      />

      <Panel title={`Fleet roster · ${edgeCount}`}>
        {!data?.edges.length ? (
          <p className="ea-text-muted" style={{ margin: 0, padding: 10 }}>
            No edges discovered yet. This edge and any peers will appear
            on the next refresh (every 5 minutes), or{' '}
            <button type="button"
                     className="ea-link"
                     data-test="fleet-roster-refresh-now"
                     onClick={() => { reload().catch(() => undefined); }}
                     style={{ background: 'transparent', border: 0, padding: 0,
                               font: 'inherit', color: 'var(--der-primary-ink)',
                               cursor: 'pointer', textDecoration: 'underline' }}>
              refresh now
            </button>.
          </p>
        ) : (
          <div className="ea-table-wrap">
            {/* Audit §2.3: trimmed from 7 cols → 4. Secondary fields
                (Edge ID, Site, Version, First seen) collapse into the
                row cells via title tooltips + muted sub-text so the
                table scans cleanly at a glance. */}
            <table className="ea-table ea-table--dense ea-table--nowrap" aria-label="Fleet roster">
              <thead><tr>
                <th scope="col">Role</th>
                <th scope="col">Display name</th>
                <th scope="col">Version</th>
                <th scope="col">Last seen</th>
              </tr></thead>
              <tbody>
                {data.edges.map((e) => (
                  <tr key={e.edgeId}>
                    <td>
                      <Status tone={e.role === 'self' ? 'info' : 'muted'}>
                        {e.role === 'self' ? 'Self' : 'Peer'}
                      </Status>
                    </td>
                    <td>
                      <div>{e.displayName ?? '—'}</div>
                      <div className="ea-mono ea-text-xs ea-text-muted"
                           title={e.edgeId}>
                        {e.edgeId.length > 20 ? e.edgeId.slice(0, 20) + '…' : e.edgeId}
                        {e.siteId && ` · ${e.siteId}`}
                      </div>
                    </td>
                    <td className="ea-mono ea-text-xs">{e.announcedVersion ?? '—'}</td>
                    <td className="ea-text-muted"
                        title={`First seen: ${fmtAgo(e.firstSeenAt)}`}>
                      {fmtAgo(e.lastSeenAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>

      <Panel title={`Peer health · ${data?.peers.length ?? 0}`}>
        {!data?.peers.length ? (
          <p className="ea-text-muted" style={{ margin: 0, padding: 10 }}>
            No peers configured. Add one at <strong>/network/peers</strong>.
          </p>
        ) : (
          <div className="ea-table-wrap">
            {/* Audit §2.3: trimmed from 8 cols → 5. Endpoint sits under
                Node as a muted mono sub-line; Remote version +
                Samples 24h fold into the Uptime cell's title tooltip.
                Daily scan surface is Node / Trust / Status / Latency /
                Uptime. */}
            <table className="ea-table ea-table--dense ea-table--nowrap" aria-label="Peer health">
              <thead><tr>
                <th scope="col">Node</th>
                <th scope="col">Trust</th>
                <th scope="col">Last outcome</th>
                <th scope="col">Latency</th>
                <th scope="col">24-h uptime</th>
              </tr></thead>
              <tbody>
                {data.peers.map((p) => (
                  <tr key={p.peerId}>
                    <td>
                      <div className="ea-mono">{p.nodeId ?? '—'}</div>
                      <div className="ea-mono ea-text-xs ea-text-muted">{p.endpoint}</div>
                    </td>
                    <td>
                      <Status tone={p.trust === 'TRUSTED' ? 'success' : 'warning'}>
                        {p.trust === 'TRUSTED' ? 'Trusted' : p.trust.charAt(0) + p.trust.slice(1).toLowerCase()}
                      </Status>
                    </td>
                    <td>
                      <Status tone={p.lastOutcome === 'UP' ? 'success'
                                     : p.lastOutcome === 'DEGRADED' ? 'warning'
                                     : p.lastOutcome ? 'danger' : 'muted'}>
                        {p.lastOutcome === 'UP' ? 'Up'
                          : p.lastOutcome === 'DEGRADED' ? 'Degraded'
                            : p.lastOutcome ? p.lastOutcome.charAt(0) + p.lastOutcome.slice(1).toLowerCase() : '—'}
                      </Status>
                    </td>
                    <td className="ea-mono">{p.lastLatencyMs != null ? p.lastLatencyMs + ' ms' : '—'}</td>
                    <td className="ea-mono"
                        title={`Remote version: ${p.remoteVersion ?? '—'}`
                               + ` · Samples 24 h: ${p.samples24h}`}>
                      {p.uptime24h == null ? '—' : p.uptime24h + ' %'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}
