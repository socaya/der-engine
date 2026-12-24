import { afterEach, beforeEach, describe, it, expect, vi } from 'vitest';

import { DerPeerProtocol, DppError, DPP_VERSION, type DppCapabilities, type DppFrame } from './derPeerProtocol';
import type { P2PConnectionStatus, P2PMessage, P2PSession } from './types';

/**
 * Bridged pair of fake PeerConnectionManager instances so two
 * DerPeerProtocol instances can handshake and exchange frames in
 * memory, without touching WebRTC. Frames sent on side A show up on
 * side B's registered onMessage listener on the next microtask.
 *
 * Exercises the end-to-end DPP paths called out as uncovered in the
 * post-Phase-6 P2P audit:
 *   - duplicate-frame dedup at both the (sourceDevice,resource,seq)
 *     level and the payload.operationId level
 *   - unknown-handler NACK
 *   - RELAY TTL exhaustion
 */

type Listener<T> = (arg: T) => void;

class FakeMgr {
  readonly localDevice: string;
  readonly remoteDevice: string;
  private partner: FakeMgr | null = null;
  private msgListeners: Array<Listener<P2PMessage>> = [];
  private statusListeners: Array<Listener<P2PSession>> = [];
  private errorListeners: Array<(e: Error, phase: string) => void> = [];
  private _session: P2PSession;

  constructor(localDevice: string, remoteDevice: string) {
    this.localDevice = localDevice;
    this.remoteDevice = remoteDevice;
    this._session = this.buildSession('idle');
  }

  pair(other: FakeMgr): void {
    this.partner = other;
    other.partner = this;
  }

  /** Flip to 'connected' on both sides to trigger HELLO emission. */
  goConnected(): void {
    this._session = this.buildSession('connected');
    this.statusListeners.forEach((l) => l(this._session));
  }

  // --- PeerConnectionManager contract ---
  onMessage(cb: Listener<P2PMessage>): () => void {
    this.msgListeners.push(cb);
    return () => {
      this.msgListeners = this.msgListeners.filter((x) => x !== cb);
    };
  }
  onStatus(cb: Listener<P2PSession>): () => void {
    this.statusListeners.push(cb);
    return () => {
      this.statusListeners = this.statusListeners.filter((x) => x !== cb);
    };
  }
  onError(cb: (e: Error, phase: string) => void): () => void {
    this.errorListeners.push(cb);
    return () => {
      this.errorListeners = this.errorListeners.filter((x) => x !== cb);
    };
  }
  send(msg: P2PMessage): void {
    // Deliver to the partner asynchronously so send()->await ack()
    // cycles complete without relying on synchronous reentrancy.
    const partner = this.partner;
    if (!partner) return;
    queueMicrotask(() => {
      partner.msgListeners.forEach((l) => l(msg));
    });
  }
  session(): P2PSession {
    return this._session;
  }

  // --- test-only pokes ---
  /** Directly deliver a frame to this side's DPP instance, bypassing
   *  the partner send(). Useful for simulating a duplicate arriving
   *  twice without the sender's state advancing. */
  deliver(frame: DppFrame): void {
    this.msgListeners.forEach((l) => l({ type: 'dpp', payload: frame }));
  }

  private buildSession(status: P2PConnectionStatus): P2PSession {
    return {
      sessionId: `sess-${this.localDevice}`,
      localDevice: this.localDevice,
      remoteDevice: this.remoteDevice,
      role: 'initiator',
      status,
      lastChangeAt: new Date().toISOString(),
      kind: 'data',
    } as unknown as P2PSession;
  }
}

function caps(deviceId: string, extra: Partial<DppCapabilities> = {}): DppCapabilities {
  return {
    deviceId,
    capabilities: ['workflow', 'journal', 'control'],
    ownsSteps: [],
    ...extra,
  };
}

async function tickAFew(): Promise<void> {
  // Flush a few microtask + macrotask boundaries so bridged send()
  // -> onMessage -> ACK round-trip completes.
  for (let i = 0; i < 5; i += 1) {
    await Promise.resolve();
  }
}

describe('DerPeerProtocol end-to-end', () => {
  let a: FakeMgr;
  let b: FakeMgr;
  let dppA: DerPeerProtocol;
  let dppB: DerPeerProtocol;

  beforeEach(() => {
    a = new FakeMgr('device-A', 'device-B');
    b = new FakeMgr('device-B', 'device-A');
    a.pair(b);
    dppA = new DerPeerProtocol(a as never, caps('device-A'));
    dppB = new DerPeerProtocol(b as never, caps('device-B'));
    // Trigger HELLO both ways so the handshake completes and
    // negotiated capabilities populate on both sides.
    a.goConnected();
    b.goConnected();
  });

  afterEach(() => {
    // Clear seenOps cache leakage between tests.
    try { window.localStorage.clear(); } catch { /* no DOM */ }
  });

  it('completes capability-intersection handshake', async () => {
    await tickAFew();
    expect([...dppA.negotiatedCapabilities()].sort())
      .toEqual(['control', 'journal', 'workflow']);
    expect([...dppB.negotiatedCapabilities()].sort())
      .toEqual(['control', 'journal', 'workflow']);
  });

  it('delivers a DATA frame to the registered handler exactly once on duplicate send', async () => {
    const handler = vi.fn();
    dppB.on('workflow', 'run-advance', handler);
    await tickAFew();

    // First legitimate send + ACK round-trip.
    await dppA.send('workflow', 'run-advance',
      { operationId: 'op-abc', runId: 'r1', completedStep: 's1' });
    await tickAFew();
    expect(handler).toHaveBeenCalledTimes(1);

    // Replay the exact same raw frame directly to B — simulates a
    // duplicate carrier delivering the same operation twice.
    const replay: DppFrame = {
      dpp: DPP_VERSION,
      type: 'DATA',
      seq: 1,                     // same seq as first send
      resource: 'workflow',
      action: 'run-advance',
      payload: { operationId: 'op-abc', runId: 'r1', completedStep: 's1' },
    };
    b.deliver(replay);
    await tickAFew();

    // Handler must not re-fire; dedup via (sourceDevice, resource, seq)
    // or payload.operationId (both match here).
    expect(handler).toHaveBeenCalledTimes(1);
  });

  it('NACKs HANDLER_NOT_REGISTERED when no handler is bound', async () => {
    await tickAFew();
    // No handler on B for workflow.unknown-action.
    await expect(dppA.send('workflow', 'unknown-action', { foo: 1 }))
      .rejects.toThrow(/no handler/i);
  });

  it('rejects send() with UNSUPPORTED_RESOURCE when the resource was not negotiated', async () => {
    // Create a fresh pair where B only announces 'journal' — so
    // 'metadata' is not in the intersection.
    const x = new FakeMgr('dev-X', 'dev-Y');
    const y = new FakeMgr('dev-Y', 'dev-X');
    x.pair(y);
    const dppX = new DerPeerProtocol(x as never, caps('dev-X', { capabilities: ['metadata', 'control'] }));
    // Instantiated for its side-effect of installing the HELLO/WELCOME listener on y.
    new DerPeerProtocol(y as never, caps('dev-Y', { capabilities: ['journal', 'control'] }));
    x.goConnected();
    y.goConnected();
    await tickAFew();

    await expect(dppX.send('metadata', 'push', {}))
      .rejects.toThrow(DppError);
  });

  it('NACKs RELAY_EXHAUSTED when a relay frame arrives with ttl <= 0 after decrement', async () => {
    const handler = vi.fn();
    dppB.on('workflow', 'run-advance', handler);
    await tickAFew();

    // Send a RELAY with ttl=1 for a route that isn't us -- the
    // receiver decrements to 0 and must NACK rather than forward.
    await expect(
      dppA.relay('workflow', 'run-advance',
        { operationId: 'op-xyz', runId: 'r2' },
        'device-C',   // a device neither A nor B is pretending to be
        1),
    ).rejects.toThrow(/TTL expired|exhausted/i);
    expect(handler).not.toHaveBeenCalled();
  });

  it('treats a RELAY frame whose route equals local deviceId as a local DATA frame', async () => {
    const handler = vi.fn();
    dppB.on('workflow', 'run-advance', handler);
    await tickAFew();

    await dppA.relay('workflow', 'run-advance',
      { operationId: 'op-local', runId: 'r3' },
      'device-B',    // local on B's side
      3);
    await tickAFew();

    expect(handler).toHaveBeenCalledTimes(1);
    const [, ctx] = handler.mock.calls[0];
    expect(ctx).toMatchObject({ sourceDevice: 'device-A', relayed: true });
  });
});
