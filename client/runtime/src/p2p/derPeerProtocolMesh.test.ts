import { beforeEach, describe, it, expect, vi } from 'vitest';

import { DerPeerProtocol, type DppCapabilities, type DppFrame } from './derPeerProtocol';
import type { P2PConnectionStatus, P2PMessage, P2PSession } from './types';

/**
 * Three-hop mesh coverage for the RELAY path (audit gap #5).
 *
 * Topology:
 *
 *   device-A <-- A/B link --> device-B <-- B/C link --> device-C
 *
 * There is no direct A/C link. A frame originating on A and routed to
 * C MUST hop through B. The hop is wired by registering a
 * {@code relayDispatcher} on B's A-facing DerPeerProtocol that forwards
 * via B's C-facing DerPeerProtocol. This mirrors the way the real mesh
 * manager wires sessions in {@code devicePeers.tsx}.
 */

type Listener<T> = (arg: T) => void;

class FakeMgr {
  readonly localDevice: string;
  readonly remoteDevice: string;
  private partner: FakeMgr | null = null;
  private msgListeners: Array<Listener<P2PMessage>> = [];
  private statusListeners: Array<Listener<P2PSession>> = [];
  private _session: P2PSession;

  constructor(localDevice: string, remoteDevice: string) {
    this.localDevice = localDevice;
    this.remoteDevice = remoteDevice;
    this._session = this.build('idle');
  }

  pair(other: FakeMgr): void {
    this.partner = other;
    other.partner = this;
  }

  goConnected(): void {
    this._session = this.build('connected');
    this.statusListeners.forEach((l) => l(this._session));
  }

  onMessage(cb: Listener<P2PMessage>): () => void {
    this.msgListeners.push(cb);
    return () => { this.msgListeners = this.msgListeners.filter((x) => x !== cb); };
  }
  onStatus(cb: Listener<P2PSession>): () => void {
    this.statusListeners.push(cb);
    return () => { this.statusListeners = this.statusListeners.filter((x) => x !== cb); };
  }
  onError(_cb: (e: Error, phase: string) => void): () => void {
    return () => undefined;
  }
  send(msg: P2PMessage): void {
    const partner = this.partner;
    if (!partner) return;
    queueMicrotask(() => {
      partner.msgListeners.forEach((l) => l(msg));
    });
  }
  session(): P2PSession {
    return this._session;
  }

  private build(status: P2PConnectionStatus): P2PSession {
    return {
      sessionId: `sess-${this.localDevice}-${this.remoteDevice}`,
      localDevice: this.localDevice,
      remoteDevice: this.remoteDevice,
      role: 'initiator',
      status,
      lastChangeAt: new Date().toISOString(),
      kind: 'data',
    } as unknown as P2PSession;
  }
}

function caps(deviceId: string): DppCapabilities {
  return {
    deviceId,
    capabilities: ['workflow', 'journal', 'control'],
    ownsSteps: [],
  };
}

async function tickAFew(): Promise<void> {
  for (let i = 0; i < 10; i += 1) {
    await Promise.resolve();
  }
}

describe('DerPeerProtocol 3-hop mesh (A -> B -> C)', () => {
  let aMgr: FakeMgr;       // on A side of A/B link, remote='B'
  let bFromA: FakeMgr;     // on B side of A/B link, remote='A'
  let bToC: FakeMgr;       // on B side of B/C link, remote='C'
  let cMgr: FakeMgr;       // on C side of B/C link, remote='B'

  let dppAB: DerPeerProtocol;   // A's protocol on A/B link
  let dppBA: DerPeerProtocol;   // B's protocol on A/B link
  let dppBC: DerPeerProtocol;   // B's protocol on B/C link
  let dppCB: DerPeerProtocol;   // C's protocol on B/C link

  beforeEach(() => {
    aMgr   = new FakeMgr('device-A', 'device-B');
    bFromA = new FakeMgr('device-B', 'device-A');
    bToC   = new FakeMgr('device-B', 'device-C');
    cMgr   = new FakeMgr('device-C', 'device-B');

    aMgr.pair(bFromA);
    bToC.pair(cMgr);

    dppAB = new DerPeerProtocol(aMgr as never, caps('device-A'));
    dppBA = new DerPeerProtocol(bFromA as never, caps('device-B'));
    dppBC = new DerPeerProtocol(bToC as never, caps('device-B'));
    dppCB = new DerPeerProtocol(cMgr as never, caps('device-C'));

    aMgr.goConnected();
    bFromA.goConnected();
    bToC.goConnected();
    cMgr.goConnected();
  });

  it('forwards a RELAY frame via the registered relayDispatcher to a non-directly-connected device', async () => {
    const terminalHandler = vi.fn();
    dppCB.on('workflow', 'run-advance', terminalHandler);
    await tickAFew();

    // Wire B's A-facing protocol: when a RELAY arrives with a non-local
    // route, forward through B's C-facing protocol. This mirrors the
    // real mesh manager wiring in DevicePeers.
    dppBA.registerRelayDispatcher(async (frame: DppFrame, newTtl: number) => {
      if (frame.route !== 'device-C') return false;
      await dppBC.relay(
        frame.resource!, frame.action!,
        frame.payload, frame.route!, newTtl);
      return true;
    });

    await dppAB.relay('workflow', 'run-advance',
      { operationId: 'op-3hop', runId: 'r-mesh', completedStep: 's1' },
      'device-C', 3);
    await tickAFew();

    expect(terminalHandler).toHaveBeenCalledTimes(1);
    const [frame, ctx] = terminalHandler.mock.calls[0];
    expect(frame.action).toBe('run-advance');
    expect(ctx.sourceDevice).toBe('device-B'); // C sees the hop immediately in front of it
    expect(ctx.relayed).toBe(true);
  });

  it('propagates TTL decrement down the chain and rejects when exhausted mid-hop', async () => {
    const terminalHandler = vi.fn();
    dppCB.on('workflow', 'run-advance', terminalHandler);
    await tickAFew();

    // Dispatcher forwards -- but with ttl=1 the forwarded hop decrements
    // to 0 on C's side (handleRelay subtracts 1 before checking <= 0).
    dppBA.registerRelayDispatcher(async (frame: DppFrame, newTtl: number) => {
      if (frame.route !== 'device-C') return false;
      await dppBC.relay(
        frame.resource!, frame.action!,
        frame.payload, frame.route!, newTtl);
      return true;
    });

    // Originator ttl=1 -> B receives ttl=1, dispatcher called with newTtl=0,
    // forwarded to C with ttl=0, C decrements -> -1, RELAY_EXHAUSTED.
    await expect(
      dppAB.relay('workflow', 'run-advance',
        { operationId: 'op-exhaust', runId: 'r-exh' },
        'device-C', 1),
    ).rejects.toThrow(/TTL expired|exhausted|RELAY_FAILED|REMOTE_NACK/i);
    expect(terminalHandler).not.toHaveBeenCalled();
  });

  it('NACKs UNKNOWN_ROUTE when no dispatcher is registered on the hop', async () => {
    // No registerRelayDispatcher() call on dppBA.
    await expect(
      dppAB.relay('workflow', 'run-advance',
        { operationId: 'op-no-route', runId: 'r-norte' },
        'device-C', 3),
    ).rejects.toThrow(/no relay dispatcher|UNKNOWN_ROUTE/i);
  });

  it('NACKs UNKNOWN_ROUTE when the dispatcher reports no live session to the target', async () => {
    dppBA.registerRelayDispatcher(async () => false);
    await expect(
      dppAB.relay('workflow', 'run-advance',
        { operationId: 'op-nolive', runId: 'r-nolive' },
        'device-C', 3),
    ).rejects.toThrow(/no live session|UNKNOWN_ROUTE/i);
  });
});
