import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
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

import { getStoredDeviceId } from '../device/DeviceEnrollment';
import type { EnrolledDevice } from '../api/edgeApi';
import { listDevices, listCaptureWorkflows, listOwnedStepIds } from '../api/edgeApi';
import { ContinuityCard } from '../dbe/ContinuityCard';
import { count as countQueue } from '../offline/queue';
import {
  DerPeerProtocol,
  JournalReplicator,
  MetadataSyncReplicator,
  PeerSignalingRelay,
  WorkflowReplicator,
  setActiveMesh,
  useP2PMesh,
  usePendingOffers,
  type DppCapabilities,
  type DppRouteTable,
  type MetadataSyncResult,
  type P2PConnectionStatus,
  type P2PSession,
  type PendingOffer,
  type PushWorkflowResult,
  type ReplicateOutcome,
} from '../p2p';

function p2pStatusClass(status: P2PConnectionStatus): string {
  switch (status) {
    case 'connected':
      return 'der-pill--ok';
    case 'connecting':
    case 'signaling-offer':
    case 'signaling-answer':
    case 'reconnecting':
      return 'der-pill--warn';
    case 'failed':
    case 'disconnected':
    case 'closed':
      return 'der-pill--danger';
    default:
      return 'der-pill--neutral';
  }
}

function formatP2PStatus(status: P2PConnectionStatus): string {
  switch (status) {
    case 'connected': return 'Connected';
    case 'connecting': return 'Connecting';
    case 'signaling-offer': return 'Sending offer';
    case 'signaling-answer': return 'Answering';
    case 'reconnecting': return 'Reconnecting';
    case 'failed': return 'Failed';
    case 'disconnected': return 'Disconnected';
    case 'closed': return 'Closed';
    default: return 'Idle';
  }
}

function deviceStatusClass(status: string): string {
  switch (status.toUpperCase()) {
    case 'APPROVED': return 'der-pill--ok';
    case 'PENDING': return 'der-pill--warn';
    case 'REVOKED':
    case 'SUSPENDED':
      return 'der-pill--danger';
    default: return 'der-pill--neutral';
  }
}

function formatDeviceStatus(status: string): string {
  const lower = status.toLowerCase();
  return lower.charAt(0).toUpperCase() + lower.slice(1);
}

/**
 * Device Peers screen (`/peers`) — multi-session P2P mesh edition.
 * Full-width, soft borderless editorial layout exposing:
 *   1. Incoming offers (pending WebRTC sessions waiting to be answered)
 *   2. Active sessions (live peer channels with Ping, Flush, Sync metadata,
 *      Push workflow, and Close controls)
 *   3. Offline continuity & zero-server manual pairing (offer/answer codes)
 *   4. Enrolled peer devices table with single-click Connect
 */
export function DevicePeers(): JSX.Element {
  const localDevice = useMemo(() => getStoredDeviceId(), []);
  const {
    sessions, lastMessage, lastError,
    connect, accept, send, close, closeAll, mesh,
  } = useP2PMesh(localDevice);
  const { offers, refresh: refreshOffers } = usePendingOffers(localDevice, 2000);

  const [devices, setDevices] = useState<EnrolledDevice[]>([]);
  const [loading, setLoading] = useState(true);
  const [actionError, setActionError] = useState<string | null>(null);
  const [queueCount, setQueueCount] = useState<number>(0);
  const [flushResults, setFlushResults] =
    useState<Record<string, ReplicateOutcome[]>>({});
  const [flushingIds, setFlushingIds] = useState<Set<string>>(new Set());

  // Zero-server offline pairing state (manual code exchange when DER Server is OFF).
  const [offlineMode, setOfflineMode] = useState<'closed' | 'initiate' | 'respond'>('closed');
  const [offlineSessionId, setOfflineSessionId] = useState<string | null>(null);
  const [offlineOfferCode, setOfflineOfferCode] = useState('');
  const [offlineAnswerCode, setOfflineAnswerCode] = useState('');
  const [offlineInput, setOfflineInput] = useState('');
  const [offlineBusy, setOfflineBusy] = useState(false);
  const [offlineMsg, setOfflineMsg] = useState<string | null>(null);

  const dppRef = useRef<Map<string, DerPeerProtocol>>(new Map());
  const journalRef = useRef<Map<string, JournalReplicator>>(new Map());
  const workflowRef = useRef<Map<string, WorkflowReplicator>>(new Map());
  const metadataRef = useRef<Map<string, MetadataSyncReplicator>>(new Map());
  const routeTableRef = useRef<DppRouteTable>(new Map());

  const [ownsSteps, setOwnsSteps] = useState<string[]>([]);
  useEffect(() => {
    if (!localDevice) return;
    listOwnedStepIds(localDevice)
      .then(setOwnsSteps)
      .catch(() => setOwnsSteps([]));
  }, [localDevice]);

  const signalRelayRef = useRef<PeerSignalingRelay | null>(null);
  useEffect(() => {
    if (!mesh || !localDevice) return;
    signalRelayRef.current = new PeerSignalingRelay(
      mesh, localDevice, () => dppRef.current);
  }, [mesh, localDevice]);

  useEffect(() => {
    if (!mesh || !localDevice) return;
    const local: DppCapabilities = {
      deviceId: localDevice,
      capabilities: ['journal', 'workflow', 'metadata', 'control'],
      ownsSteps,
      connectedPeers: sessions.map((s) => s.remoteDevice),
    };
    for (const s of sessions) {
      if (dppRef.current.has(s.sessionId)) continue;
      const m = mesh.manager(s.sessionId);
      if (!m) continue;
      const dpp = new DerPeerProtocol(m, local, routeTableRef.current);
      signalRelayRef.current?.attachTo(dpp);
      dpp.registerRelayDispatcher(async (frame, ttl) => {
        const targetMgr = mesh.sessionFor(frame.route!);
        if (!targetMgr) return false;
        const nextSessionId = targetMgr.session()?.sessionId;
        if (!nextSessionId) return false;
        const nextDpp = dppRef.current.get(nextSessionId);
        if (!nextDpp || nextDpp === dpp) return false;
        await nextDpp.relay(
          frame.resource!, frame.action!, frame.payload,
          frame.route!, ttl);
        return true;
      });
      dppRef.current.set(s.sessionId, dpp);
      journalRef.current.set(s.sessionId, new JournalReplicator(m, dpp));
      workflowRef.current.set(s.sessionId, new WorkflowReplicator(m, dpp));
      metadataRef.current.set(s.sessionId, new MetadataSyncReplicator(m, dpp));
    }
    for (const [id] of dppRef.current) {
      if (!sessions.some((s) => s.sessionId === id)) {
        dppRef.current.delete(id);
        journalRef.current.delete(id);
        workflowRef.current.delete(id);
        metadataRef.current.delete(id);
      }
    }

    setActiveMesh({
      mesh,
      localDeviceId: localDevice,
      protocolBySession: dppRef.current,
      routeTable: routeTableRef.current,
    });
  }, [sessions, mesh, localDevice, ownsSteps]);
  useEffect(() => () => setActiveMesh(null), []);

  const [metadataResults, setMetadataResults] =
    useState<Record<string, MetadataSyncResult>>({});
  const [syncingMeta, setSyncingMeta] = useState<Set<string>>(new Set());

  const handleSyncMetadata = async (sessionId: string): Promise<void> => {
    const replicator = metadataRef.current.get(sessionId);
    if (!replicator) {
      setActionError('Metadata sync not ready for this session');
      return;
    }
    setActionError(null);
    setSyncingMeta((prev) => {
      const next = new Set(prev); next.add(sessionId); return next;
    });
    try {
      const result = await replicator.push();
      setMetadataResults((prev) => ({ ...prev, [sessionId]: result }));
    } catch (ex) {
      setActionError(
        `Metadata sync ${sessionId.slice(0, 8)}… failed: ${(ex as Error).message}`);
    } finally {
      setSyncingMeta((prev) => {
        const next = new Set(prev); next.delete(sessionId); return next;
      });
    }
  };

  const [workflows, setWorkflows] = useState<
    { workflowId: string; displayName: string }[]
  >([]);
  useEffect(() => {
    listCaptureWorkflows()
      .then((r) => setWorkflows(r.workflows.map((w) => ({
        workflowId: w.workflowId,
        displayName: w.displayName ?? w.workflowId,
      }))))
      .catch(() => setWorkflows([]));
  }, []);
  const [pushResults, setPushResults] =
    useState<Record<string, PushWorkflowResult>>({});

  const loadDevices = useCallback(async () => {
    setLoading(true);
    try {
      setDevices(await listDevices());
    } catch (ex) {
      setActionError(`Failed to list devices: ${(ex as Error).message}`);
    } finally {
      setLoading(false);
    }
  }, []);
  useEffect(() => { void loadDevices(); }, [loadDevices]);

  const refreshQueue = useCallback(async () => {
    try {
      const n = await countQueue('aggregate')
        + await countQueue('event')
        + await countQueue('tracker');
      setQueueCount(n);
    } catch {
      setQueueCount(0);
    }
  }, []);
  useEffect(() => { void refreshQueue(); }, [refreshQueue]);

  const autoFlushedIds = useRef<Set<string>>(new Set());
  useEffect(() => {
    for (const s of sessions) {
      if (s.status !== 'connected') continue;
      if (autoFlushedIds.current.has(s.sessionId)) continue;
      autoFlushedIds.current.add(s.sessionId);
      runFlush(s.sessionId).catch(() => undefined);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sessions]);

  const runFlush = async (sessionId: string): Promise<void> => {
    const replicator = journalRef.current.get(sessionId);
    if (!replicator) return;
    setFlushingIds((prev) => {
      const next = new Set(prev);
      next.add(sessionId);
      return next;
    });
    try {
      const results = await replicator.flushAll();
      setFlushResults((prev) => ({ ...prev, [sessionId]: results }));
      await refreshQueue();
    } catch (ex) {
      setActionError(
        `Flush on session ${sessionId.slice(0, 8)}… failed: ${(ex as Error).message}`);
    } finally {
      setFlushingIds((prev) => {
        const next = new Set(prev);
        next.delete(sessionId);
        return next;
      });
    }
  };

  const activeByRemote = useMemo(() => {
    const m = new Map<string, P2PSession>();
    for (const s of sessions) m.set(s.remoteDevice, s);
    return m;
  }, [sessions]);

  const peers = useMemo(
    () => devices.filter((d) => d.deviceId !== localDevice),
    [devices, localDevice],
  );

  const handleConnect = async (peer: EnrolledDevice): Promise<void> => {
    setActionError(null);
    try {
      await connect(peer.deviceId, 'data');
      return;
    } catch (ex) {
      const relay = signalRelayRef.current;
      const intermediary = relay?.findIntermediaryFor(
        peer.deviceId, dppRef.current);
      if (!mesh || !relay || !intermediary) {
        setActionError(
          `Connect to ${peer.deviceId.slice(0, 8)}… failed: ${(ex as Error).message}`
          + ' (no mesh relay available)');
        return;
      }
      try {
        await mesh.connectToViaRelay(peer.deviceId, intermediary, relay, 'data');
      } catch (relayEx) {
        setActionError(
          `P-sig connect to ${peer.deviceId.slice(0, 8)}… failed: ${(relayEx as Error).message}`);
      }
    }
  };

  const handleAccept = async (offer: PendingOffer): Promise<void> => {
    setActionError(null);
    try {
      await accept(offer);
      refreshOffers();
    } catch (ex) {
      setActionError(
        `Accept ${offer.sessionId.slice(0, 8)}… failed: ${(ex as Error).message}`);
    }
  };

  const handlePing = (sessionId: string): void => {
    try {
      send(sessionId, {
        type: 'ping',
        payload: { at: new Date().toISOString() },
      });
    } catch (ex) {
      setActionError(`Ping failed: ${(ex as Error).message}`);
    }
  };

  const handlePushWorkflow = async (
    sessionId: string,
    workflowId: string,
  ): Promise<void> => {
    const replicator = workflowRef.current.get(sessionId);
    if (!replicator) {
      setActionError('Workflow replicator not ready for this session');
      return;
    }
    setActionError(null);
    try {
      const fromLabel = `device-${(localDevice ?? '').slice(0, 8)}`;
      const result = await replicator.push(workflowId, fromLabel);
      setPushResults((prev) => ({
        ...prev,
        [`${sessionId}:${workflowId}`]: result,
      }));
    } catch (ex) {
      setActionError(
        `Push workflow ${workflowId.slice(0, 8)}… failed: ${(ex as Error).message}`);
    }
  };

  if (!localDevice) {
    return (
      <div className="der-pro-page">
        <header className="der-pro-header">
          <div className="der-pro-header__text">
            <h1 className="der-pro-header__title">Device peers</h1>
            <p className="der-pro-header__sub">
              Direct device-to-device mesh for offline data exchange and workflow handoffs.
            </p>
          </div>
        </header>
        <NoticeBox warning title="No device enrolled">
          This browser isn&apos;t enrolled as a DER device yet, so it cannot
          open peer-to-peer sessions. Complete device enrolment first from
          Session details.
        </NoticeBox>
      </div>
    );
  }

  return (
    <div className="der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title">Device peers</h1>
            <span className={`der-pill ${sessions.length > 0 ? 'der-pill--ok' : 'der-pill--neutral'}`}>
              {sessions.length} live session{sessions.length === 1 ? '' : 's'} · {queueCount} queued
            </span>
          </div>
          <p className="der-pro-header__sub">
            Connect directly to nearby enrolled DER devices over local Wi-Fi or LAN to
            exchange offline submissions, cached metadata, and distributed workflow handoffs.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Button small secondary onClick={() => { void loadDevices(); }} loading={loading}>
            Refresh peers
          </Button>
          {sessions.length > 0 && (
            <Button small destructive onClick={closeAll}>
              Close all sessions
            </Button>
          )}
        </div>
      </header>

      {actionError && (
        <NoticeBox error title="Action failed">{actionError}</NoticeBox>
      )}

      {offers.length > 0 && (
        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Incoming connection offers</h2>
              <p className="der-panel__subtitle">
                Nearby enrolled devices requesting a direct peer channel.
              </p>
            </div>
          </div>
          <div className="der-kv-list">
            {offers.map((o) => (
              <div
                key={o.sessionId}
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 16,
                  padding: '10px 0',
                  borderBottom: '1px solid var(--der-border-subtle)',
                }}
              >
                <span style={{ fontSize: 14 }}>
                  <span className="der-code-chip">{o.initiatorDevice.slice(0, 8)}…</span>
                  {' wants to open a '}
                  <strong>{o.kind}</strong>
                  {' channel.'}
                </span>
                <Button small primary onClick={() => { void handleAccept(o); }}>
                  Accept
                </Button>
              </div>
            ))}
          </div>
        </section>
      )}

      {sessions.length > 0 && (
        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Active peer sessions</h2>
              <p className="der-panel__subtitle">
                Live WebRTC data channels. Queued captures auto-flush once connected.
              </p>
            </div>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column' }}>
            {sessions.map((s) => {
              const isFlushing = flushingIds.has(s.sessionId);
              const results = flushResults[s.sessionId];
              const wfResults = Object.entries(pushResults)
                .filter(([k]) => k.startsWith(`${s.sessionId}:`));
              const metaRes = metadataResults[s.sessionId];

              return (
                <div
                  key={s.sessionId}
                  style={{
                    padding: '14px 0',
                    borderBottom: '1px solid var(--der-border-subtle)',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 10,
                  }}
                >
                  <div style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 16,
                    flexWrap: 'wrap',
                  }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 14, flexWrap: 'wrap' }}>
                      <span className="der-code-chip" style={{ fontWeight: 600 }}>
                        {s.remoteDevice.slice(0, 8)}…
                      </span>
                      <span className={`der-pill ${p2pStatusClass(s.status)}`}>
                        {formatP2PStatus(s.status)}
                      </span>
                      <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
                        Role: {s.role} · Channel: {s.kind}
                      </span>
                    </div>

                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                      <Button
                        small
                        secondary
                        disabled={s.status !== 'connected'}
                        onClick={() => handlePing(s.sessionId)}
                      >
                        Ping
                      </Button>
                      <Button
                        small
                        primary
                        loading={isFlushing}
                        disabled={s.status !== 'connected' || queueCount === 0}
                        onClick={() => { void runFlush(s.sessionId); }}
                      >
                        Flush {queueCount}
                      </Button>
                      <Button
                        small
                        secondary
                        loading={syncingMeta.has(s.sessionId)}
                        disabled={s.status !== 'connected'}
                        onClick={() => { void handleSyncMetadata(s.sessionId); }}
                      >
                        Sync metadata
                      </Button>
                      {workflows.length > 0 && (
                        <select
                          className="der-peer-workflow-picker"
                          disabled={s.status !== 'connected'}
                          value=""
                          aria-label="Push workflow to peer"
                          onChange={(ev) => {
                            const workflowId = ev.target.value;
                            if (!workflowId) return;
                            void handlePushWorkflow(s.sessionId, workflowId);
                            ev.target.value = '';
                          }}
                        >
                          <option value="">Push workflow…</option>
                          {workflows.map((w) => (
                            <option key={w.workflowId} value={w.workflowId}>
                              {w.displayName}
                            </option>
                          ))}
                        </select>
                      )}
                      <Button small destructive onClick={() => close(s.sessionId)}>
                        Close
                      </Button>
                    </div>
                  </div>

                  {results && (
                    <div style={{ fontSize: 13, color: 'var(--der-ink-600)' }}>
                      Queue flush: sent {results.filter((r) => r.kind === 'sent').length},
                      {' '}failed {results.filter((r) => r.kind === 'failed').length}
                    </div>
                  )}

                  {wfResults.map(([k, r]) => (
                    <div key={k} style={{ fontSize: 13, color: 'var(--der-ink-600)' }}>
                      Workflow <span className="der-code-chip">{r.workflowId.slice(0, 8)}…</span> → {r.status}
                      {r.error && <span>: {r.error}</span>}
                    </div>
                  ))}

                  {metaRes && (
                    <div style={{ fontSize: 13, color: 'var(--der-ink-600)' }}>
                      Metadata sync → {metaRes.status} ({metaRes.resources} resources, {metaRes.items} items)
                      {metaRes.error && <span>: {metaRes.error}</span>}
                    </div>
                  )}
                </div>
              );
            })}
          </div>

          {lastMessage && (
            <p style={{ margin: '8px 0 0', fontSize: 13, color: 'var(--der-ink-500)' }}>
              Last message from <span className="der-code-chip">{lastMessage.sessionId.slice(0, 8)}…</span>:{' '}
              <span className="der-code-chip">{JSON.stringify(lastMessage.msg)}</span>
            </p>
          )}
          {lastError && (
            <NoticeBox warning title={`Error on ${lastError.sessionId.slice(0, 8)}… (${lastError.phase})`}>
              {lastError.error.message}
            </NoticeBox>
          )}
        </section>
      )}

      <div className="der-grid-2">
        <ContinuityCard />

        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Pair offline (no DER server)</h2>
              <p className="der-panel__subtitle">
                Exchange a short offer and answer code over local Wi-Fi when the DER Server is unreachable.
              </p>
            </div>
          </div>

          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <Button
              small
              secondary
              disabled={!mesh || offlineBusy}
              onClick={async () => {
                if (!mesh) return;
                setOfflineBusy(true);
                setOfflineMsg(null);
                setActionError(null);
                try {
                  const res = await mesh.createManualOffer();
                  setOfflineSessionId(res.sessionId);
                  setOfflineOfferCode(res.offerCode);
                  setOfflineAnswerCode('');
                  setOfflineInput('');
                  setOfflineMode('initiate');
                } catch (ex) {
                  setActionError(ex instanceof Error ? ex.message : 'Could not create pairing code');
                } finally {
                  setOfflineBusy(false);
                }
              }}
            >
              Create offer code
            </Button>
            <Button
              small
              secondary
              disabled={!mesh || offlineBusy}
              onClick={() => {
                setOfflineOfferCode('');
                setOfflineAnswerCode('');
                setOfflineInput('');
                setOfflineMsg(null);
                setOfflineMode(offlineMode === 'respond' ? 'closed' : 'respond');
              }}
            >
              Accept peer offer
            </Button>
          </div>

          {offlineMode === 'initiate' && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 14, marginTop: 4 }}>
              <div>
                <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--der-ink-800)' }}>
                  1. Share this offer code with the peer device
                </div>
                <textarea
                  readOnly
                  rows={3}
                  value={offlineOfferCode}
                  style={pairingTextarea}
                />
                <div style={{ marginTop: 6 }}>
                  <Button
                    small
                    secondary
                    onClick={() => {
                      navigator.clipboard?.writeText(offlineOfferCode).catch(() => undefined);
                    }}
                  >
                    Copy offer code
                  </Button>
                </div>
              </div>
              <div>
                <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--der-ink-800)' }}>
                  2. Paste the answer code returned by the peer device
                </div>
                <textarea
                  rows={3}
                  value={offlineInput}
                  placeholder="Paste DER1:... answer code here"
                  onChange={(e) => setOfflineInput(e.target.value)}
                  style={pairingTextarea}
                />
                <div style={{ marginTop: 8, display: 'flex', gap: 8 }}>
                  <Button
                    small
                    primary
                    disabled={!mesh || !offlineSessionId || !offlineInput.trim()}
                    onClick={() => {
                      if (!mesh || !offlineSessionId) return;
                      setActionError(null);
                      try {
                        mesh.completeManualOffer(offlineSessionId, offlineInput);
                        setOfflineMsg('Answer applied — connecting directly over LAN…');
                        setOfflineMode('closed');
                      } catch (ex) {
                        setActionError(ex instanceof Error ? ex.message : 'Invalid answer code');
                      }
                    }}
                  >
                    Complete pairing
                  </Button>
                  <Button small secondary onClick={() => setOfflineMode('closed')}>
                    Cancel
                  </Button>
                </div>
              </div>
            </div>
          )}

          {offlineMode === 'respond' && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 14, marginTop: 4 }}>
              <div>
                <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--der-ink-800)' }}>
                  1. Paste the offer code from the initiator device
                </div>
                <textarea
                  rows={3}
                  value={offlineInput}
                  placeholder="Paste DER1:... offer code here"
                  onChange={(e) => setOfflineInput(e.target.value)}
                  style={pairingTextarea}
                />
                <div style={{ marginTop: 8, display: 'flex', gap: 8 }}>
                  <Button
                    small
                    primary
                    loading={offlineBusy}
                    disabled={!mesh || !offlineInput.trim()}
                    onClick={async () => {
                      if (!mesh) return;
                      setOfflineBusy(true);
                      setActionError(null);
                      try {
                        const res = await mesh.acceptManualOffer(offlineInput);
                        setOfflineAnswerCode(res.answerCode);
                        setOfflineMsg('Answer code ready — share it back to the initiator device.');
                      } catch (ex) {
                        setActionError(ex instanceof Error ? ex.message : 'Invalid offer code');
                      } finally {
                        setOfflineBusy(false);
                      }
                    }}
                  >
                    Generate answer code
                  </Button>
                  <Button small secondary onClick={() => setOfflineMode('closed')}>
                    Cancel
                  </Button>
                </div>
              </div>
              {offlineAnswerCode && (
                <div>
                  <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--der-ink-800)' }}>
                    2. Send this answer code back to the initiator device
                  </div>
                  <textarea
                    readOnly
                    rows={3}
                    value={offlineAnswerCode}
                    style={pairingTextarea}
                  />
                  <div style={{ marginTop: 6 }}>
                    <Button
                      small
                      secondary
                      onClick={() => {
                        navigator.clipboard?.writeText(offlineAnswerCode).catch(() => undefined);
                      }}
                    >
                      Copy answer code
                    </Button>
                  </div>
                </div>
              )}
            </div>
          )}

          {offlineMsg && (
            <p style={{ margin: '4px 0 0', fontSize: 13.5, color: 'var(--der-success-ink)' }}>
              {offlineMsg}
            </p>
          )}
        </section>
      </div>

      <section className="der-panel">
        <div className="der-panel__head">
          <div>
            <h2 className="der-panel__title">Enrolled peer devices</h2>
            <p className="der-panel__subtitle">
              Other devices registered on this DER edge appliance (this device:{' '}
              <span className="der-code-chip">{localDevice.slice(0, 8)}…</span>).
            </p>
          </div>
        </div>

        {peers.length === 0 && !loading ? (
          <p style={{ margin: 0, fontSize: 14, color: 'var(--der-ink-500)' }}>
            No other devices enrolled on this appliance yet.
          </p>
        ) : (
          <DataTable>
            <DataTableHead>
              <DataTableRow>
                <DataTableColumnHeader>Device ID</DataTableColumnHeader>
                <DataTableColumnHeader>Enrolment</DataTableColumnHeader>
                <DataTableColumnHeader>Client / platform</DataTableColumnHeader>
                <DataTableColumnHeader>Connection</DataTableColumnHeader>
              </DataTableRow>
            </DataTableHead>
            <DataTableBody>
              {peers.map((p) => {
                const active = activeByRemote.get(p.deviceId);
                return (
                  <DataTableRow key={p.deviceId}>
                    <DataTableCell>
                      <span className="der-code-chip" title={p.deviceId}>
                        {p.deviceId.slice(0, 8)}…
                      </span>
                    </DataTableCell>
                    <DataTableCell>
                      <span className={`der-pill ${deviceStatusClass(p.status)}`}>
                        {formatDeviceStatus(p.status)}
                      </span>
                    </DataTableCell>
                    <DataTableCell>
                      <span className="der-cell-ellipsis" title={p.userAgent ?? ''}>
                        {p.userAgent || '—'}
                      </span>
                    </DataTableCell>
                    <DataTableCell>
                      {active ? (
                        <span className={`der-pill ${p2pStatusClass(active.status)}`}>
                          {formatP2PStatus(active.status)}
                        </span>
                      ) : (
                        <Button
                          small
                          secondary
                          disabled={p.status !== 'APPROVED'}
                          onClick={() => { void handleConnect(p); }}
                        >
                          Connect
                        </Button>
                      )}
                    </DataTableCell>
                  </DataTableRow>
                );
              })}
            </DataTableBody>
          </DataTable>
        )}
      </section>
    </div>
  );
}

const pairingTextarea = {
  width: '100%',
  fontFamily: 'var(--der-font-mono)',
  fontSize: 12.5,
  marginTop: 6,
  padding: '8px 10px',
  border: '1px solid var(--der-border-subtle)',
  borderRadius: 4,
  background: 'rgba(255, 255, 255, 0.72)',
  color: 'var(--der-ink-900)',
  resize: 'vertical' as const,
};
