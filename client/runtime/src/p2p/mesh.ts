import { PeerConnectionManager, type P2POptions } from './peerConnection';
import { fetchIceServers } from './iceServers';
import { RelaySignalingBackend } from './relaySignalingBackend';
import { ManualSignalingBackend, decodePairingToken } from './manualPairing';
import type { DerPeerProtocol } from './derPeerProtocol';
import type { PeerSignalingRelay } from './peerSignaling';
import type {
  P2PMessage,
  P2PSession,
  PeerChannelKind,
  PendingOffer,
} from './types';

/**
 * Composition layer over N {@link PeerConnectionManager} instances —
 * one per active peer. Unlocks the "clinic with three devices all
 * concurrently connected" shape that the single-manager model
 * couldn't express.
 *
 * <p>Keyed by sessionId (not remoteDevice) because the WebRTC
 * broker assigns a fresh sessionId per handshake — a later
 * reconnect to the same peer creates a new session with new ICE
 * candidates, and the old session should hang around momentarily
 * for graceful drain. The UI dedups by remoteDevice when deciding
 * whether to offer Connect vs Reconnect.</p>
 *
 * <p>Message fan-out: a single onMessage listener receives every
 * incoming envelope + the sessionId it came in on, so one
 * JournalReplicator instance can service every connected peer
 * through the same handler without the mesh having to track
 * per-peer subscriptions.</p>
 */

export type MeshMessageListener =
  (sessionId: string, msg: P2PMessage) => void;
export type MeshStatusListener =
  (sessionId: string, session: P2PSession) => void;
export type MeshErrorListener =
  (sessionId: string, err: Error, phase: string) => void;

export class PeerMeshManager {
  private readonly localDevice: string;
  private opts: P2POptions;
  private icePrimed = false;

  private readonly byId = new Map<string, PeerConnectionManager>();
  /** Reverse index: remoteDevice → sessionId. Lets the UI decide
   *  Connect vs Reconnect without walking the byId map. */
  private readonly byRemote = new Map<string, string>();
  /** Active zero-server manual pairing backends keyed by sessionId. */
  private readonly manualBackends = new Map<string, ManualSignalingBackend>();

  private messageListeners = new Set<MeshMessageListener>();
  private statusListeners = new Set<MeshStatusListener>();
  private errorListeners = new Set<MeshErrorListener>();

  constructor(localDevice: string, opts: P2POptions = {}) {
    this.localDevice = localDevice;
    this.opts = opts;
  }

  /**
   * One-shot ICE-server fetch from the DER server. Call before the
   * first {@link #connectTo} so TURN credentials land in every new
   * PeerConnectionManager. Idempotent -- repeat calls short-circuit.
   * Safe to skip entirely when {@code opts.iceServers} was passed in
   * the constructor (e.g. test harnesses).
   */
  async primeIceServers(): Promise<void> {
    if (this.icePrimed || this.opts.iceServers) {
      this.icePrimed = true;
      return;
    }
    try {
      const cfg = await fetchIceServers({ deviceId: this.localDevice });
      this.opts = { ...this.opts, iceServers: cfg.iceServers };
    } catch {
      // fetchIceServers already falls back internally.
    } finally {
      this.icePrimed = true;
    }
  }

  /** Initiator: open a channel to {@code remoteDevice}. Returns the
   *  sessionId once the SDP offer lands on the broker. */
  async connectTo(
    remoteDevice: string,
    kind: PeerChannelKind = 'data',
  ): Promise<string> {
    // If a session for this peer is already live, hand back its id
    // — connect is idempotent from the UI's point of view.
    const existing = this.byRemote.get(remoteDevice);
    if (existing) {
      const mgr = this.byId.get(existing);
      if (mgr && mgr.session()?.status !== 'closed') {
        return existing;
      }
    }
    const mgr = new PeerConnectionManager(this.localDevice, this.opts);
    await mgr.connectTo(remoteDevice, kind);
    const sessionId = mgr.session()!.sessionId;
    this.register(sessionId, remoteDevice, mgr);
    return sessionId;
  }

  /** DBE.3b — initiator path when the HTTP broker is unreachable.
   *  Opens a new WebRTC session to {@code remoteDevice} using a
   *  DPP mesh intermediary for signaling (via
   *  {@link RelaySignalingBackend}). Returns the sessionId.
   *
   *  Caller picks the intermediary: walk {@link #sessions} for one
   *  whose DPP {@link DerPeerProtocol#peerCanReach} the target
   *  then pass the matching protocol here. */
  async connectToViaRelay(
    remoteDevice: string,
    intermediary: DerPeerProtocol,
    relay: PeerSignalingRelay,
    kind: PeerChannelKind = 'data',
  ): Promise<string> {
    const existing = this.byRemote.get(remoteDevice);
    if (existing) {
      const mgr = this.byId.get(existing);
      if (mgr && mgr.session()?.status !== 'closed') {
        return existing;
      }
    }
    const backend = new RelaySignalingBackend(
      this.localDevice, remoteDevice, intermediary, relay);
    const mgr = new PeerConnectionManager(this.localDevice, {
      ...this.opts,
      signaling: backend,
    });
    await mgr.connectTo(remoteDevice, kind);
    const sessionId = mgr.session()!.sessionId;
    this.register(sessionId, remoteDevice, mgr);
    return sessionId;
  }

  /** Responder: accept a specific pending offer. Returns the
   *  sessionId that was accepted. */
  async acceptOffer(offer: PendingOffer): Promise<string> {
    const mgr = new PeerConnectionManager(this.localDevice, this.opts);
    await mgr.acceptOffer(
      offer.sessionId,
      offer.initiatorDevice,
      offer.sdpOffer,
      offer.kind,
    );
    this.register(offer.sessionId, offer.initiatorDevice, mgr);
    return offer.sessionId;
  }

  /** Zero-server offline pairing (Initiator): creates a local WebRTC
   *  offer with embedded LAN ICE candidates and returns a compact
   *  `DER1:...` offer code to share with the peer device. */
  async createManualOffer(
    remoteLabel = 'offline-peer',
  ): Promise<{ sessionId: string; offerCode: string }> {
    const backend = new ManualSignalingBackend(this.localDevice, remoteLabel);
    const mgr = new PeerConnectionManager(this.localDevice, {
      ...this.opts,
      iceServers: [], // Pure LAN host candidates — never blocks on unreachable STUN
      signaling: backend,
    });
    await mgr.connectTo(remoteLabel, 'data');
    const sessionId = backend.getSessionId();
    this.manualBackends.set(sessionId, backend);
    this.register(sessionId, remoteLabel, mgr);
    return { sessionId, offerCode: backend.getOfferCode() };
  }

  /** Zero-server offline pairing (Initiator): supplies the responder's
   *  `DER1:...` answer code so the direct RTCDataChannel opens. */
  completeManualOffer(sessionId: string, answerCode: string): void {
    const backend = this.manualBackends.get(sessionId);
    if (!backend) {
      throw new Error('No pending offline pairing session found');
    }
    const token = decodePairingToken(answerCode);
    backend.supplyRemoteAnswer(token);
  }

  /** Zero-server offline pairing (Responder): accepts an initiator's
   *  `DER1:...` offer code and returns a compact answer code to send
   *  back to the initiator. */
  async acceptManualOffer(
    offerCode: string,
  ): Promise<{ sessionId: string; answerCode: string }> {
    const token = decodePairingToken(offerCode);
    if (token.kind !== 'offer') {
      throw new Error('Expected an Offer code from the initiator device');
    }
    const backend = new ManualSignalingBackend(
      this.localDevice, token.deviceId, token.sessionId);
    const mgr = new PeerConnectionManager(this.localDevice, {
      ...this.opts,
      iceServers: [], // Pure LAN host candidates
      signaling: backend,
    });
    await mgr.acceptOffer(token.sessionId, token.deviceId, token.sdp, 'data');
    this.register(token.sessionId, token.deviceId, mgr);
    return { sessionId: token.sessionId, answerCode: backend.getAnswerCode() };
  }

  /** Reliable-ish send on a specific channel. Throws when the
   *  session isn't known or its channel isn't open. */
  send(sessionId: string, msg: P2PMessage): void {
    const mgr = this.require(sessionId);
    mgr.send(msg);
  }

  close(sessionId: string): void {
    const mgr = this.byId.get(sessionId);
    if (!mgr) return;
    const remote = mgr.session()?.remoteDevice;
    mgr.close();
    this.byId.delete(sessionId);
    if (remote && this.byRemote.get(remote) === sessionId) {
      this.byRemote.delete(remote);
    }
  }

  closeAll(): void {
    for (const sessionId of [...this.byId.keys()]) {
      this.close(sessionId);
    }
  }

  /** Snapshot of every live session. Walks byId once; returns a new
   *  array so React setState doesn't share references. */
  sessions(): P2PSession[] {
    const out: P2PSession[] = [];
    for (const mgr of this.byId.values()) {
      const s = mgr.session();
      if (s) out.push({ ...s });
    }
    return out;
  }

  /** Manager for a given session, exposed so higher-level primitives
   *  (JournalReplicator, workflow replicators) can bind their own
   *  protocol directly to the underlying channel. */
  manager(sessionId: string): PeerConnectionManager | null {
    return this.byId.get(sessionId) ?? null;
  }

  /** DPP/1 multi-hop support — find the live session whose remote
   *  peer is {@code deviceId}. Used by {@link WorkflowHandoff} to
   *  pick the right channel to relay a run-advance frame through
   *  when the next-step owner isn't the peer on the current session.
   *  Returns null when the device isn't currently reachable on any
   *  channel. */
  sessionFor(deviceId: string): PeerConnectionManager | null {
    const sessionId = this.byRemote.get(deviceId);
    if (!sessionId) return null;
    return this.byId.get(sessionId) ?? null;
  }

  onMessage(listener: MeshMessageListener): () => void {
    this.messageListeners.add(listener);
    return () => this.messageListeners.delete(listener);
  }

  onStatus(listener: MeshStatusListener): () => void {
    this.statusListeners.add(listener);
    return () => this.statusListeners.delete(listener);
  }

  onError(listener: MeshErrorListener): () => void {
    this.errorListeners.add(listener);
    return () => this.errorListeners.delete(listener);
  }

  // ---- internals ----

  private register(
    sessionId: string,
    remoteDevice: string,
    mgr: PeerConnectionManager,
  ): void {
    this.byId.set(sessionId, mgr);
    this.byRemote.set(remoteDevice, sessionId);
    mgr.onStatus((s) => {
      for (const l of this.statusListeners) l(sessionId, s);
      if (s.status === 'closed' || s.status === 'failed') {
        // Clean up index once the manager admits terminal state.
        this.byId.delete(sessionId);
        if (this.byRemote.get(remoteDevice) === sessionId) {
          this.byRemote.delete(remoteDevice);
        }
      }
    });
    mgr.onMessage((m) => {
      for (const l of this.messageListeners) l(sessionId, m);
    });
    mgr.onError((err, phase) => {
      for (const l of this.errorListeners) l(sessionId, err, phase);
    });
  }

  private require(sessionId: string): PeerConnectionManager {
    const mgr = this.byId.get(sessionId);
    if (!mgr) throw new Error(`no session ${sessionId}`);
    return mgr;
  }
}
