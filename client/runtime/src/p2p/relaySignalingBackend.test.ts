import { describe, it, expect, vi } from 'vitest';

import { RelaySignalingBackend } from './relaySignalingBackend';
import type { SignalRelayLocalHandler, SignalRelayPayload } from './peerSignaling';

/**
 * Broker-down signaling fallback (audit gap #5).
 *
 * When the DER server (and therefore the HTTP WebRTC broker at
 * /edge-api/v1/webrtc/*) is unreachable, RelaySignalingBackend
 * tunnels the same SDP + ICE exchange through a DPP
 * {@code control.signal-relay} frame to an already-connected mesh
 * intermediary. The initiator still gets back a sessionId, an
 * answer SDP, and a stream of ICE candidates -- shape-compatible
 * with the HTTP backend so {@link PeerConnectionManager} doesn't
 * need to know which path it's on.
 *
 * These tests use minimal fakes for the intermediary DPP + the
 * PeerSignalingRelay so we exercise the backend behaviour alone,
 * without pulling in a full mesh harness.
 */

// Minimal shape of PeerSignalingRelay that RelaySignalingBackend actually uses.
interface RelayLike {
  sendVia: (intermediary: unknown, payload: SignalRelayPayload) => Promise<void>;
  onSession: (sessionId: string, handler: SignalRelayLocalHandler) => () => void;
}

function fakeRelay(): {
  relay: RelayLike;
  sendCalls: SignalRelayPayload[];
  triggerInbound: (sessionId: string, payload: SignalRelayPayload) => void;
} {
  const sendCalls: SignalRelayPayload[] = [];
  const handlers = new Map<string, SignalRelayLocalHandler>();
  const relay: RelayLike = {
    sendVia: async (_inter, payload) => {
      sendCalls.push(payload);
    },
    onSession: (sessionId, handler) => {
      handlers.set(sessionId, handler);
      return () => handlers.delete(sessionId);
    },
  };
  return {
    relay,
    sendCalls,
    triggerInbound: (sessionId, payload) => {
      const h = handlers.get(sessionId);
      if (h) void h(payload);
    },
  };
}

describe('RelaySignalingBackend (broker-down fallback)', () => {
  it('declares its transport kind as "relay" for the "signaling via peer <X>" UI chip', () => {
    const { relay } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    expect(backend.kind).toBe('relay');
  });

  it('routes the initiator offer through the intermediary via control.signal-relay', async () => {
    const { relay, sendCalls } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    const sessionId = await backend.offer('device-C', 'v=0...sdp-offer', 'data');

    expect(sessionId).toBeTruthy();
    expect(sendCalls).toHaveLength(1);
    expect(sendCalls[0]).toMatchObject({
      kind: 'offer',
      from: 'device-A',
      target: 'device-C',
      sessionId,
      sdp: 'v=0...sdp-offer',
    });
  });

  it('buffers inbound answer into session() so the polling loop sees it', async () => {
    const { relay, triggerInbound } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    const sessionId = await backend.offer('device-C', 'off', 'data');

    // Before answer arrives, state is OFFERED.
    const before = await backend.session(sessionId);
    expect(before.state).toBe('OFFERED');
    expect(before.sdpAnswer).toBeNull();

    // Peer answered -- arrives via the relay's onSession fan-out.
    triggerInbound(sessionId, {
      kind: 'answer',
      from: 'device-C',
      target: 'device-A',
      sessionId,
      sdp: 'v=0...sdp-answer',
    });

    const after = await backend.session(sessionId);
    expect(after.state).toBe('ANSWERED');
    expect(after.sdpAnswer).toBe('v=0...sdp-answer');
  });

  it('buffers inbound ICE candidates with monotonic ids for pullIce()', async () => {
    const { relay, triggerInbound } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    const sessionId = await backend.offer('device-C', 'off', 'data');

    // Zero candidates buffered initially.
    expect(await backend.pullIce(sessionId, 0)).toEqual([]);

    triggerInbound(sessionId, {
      kind: 'ice', from: 'device-C', target: 'device-A',
      sessionId, candidate: 'cand1', sdpMid: '0', sdpMLineIndex: 0,
    });
    triggerInbound(sessionId, {
      kind: 'ice', from: 'device-C', target: 'device-A',
      sessionId, candidate: 'cand2', sdpMid: '0', sdpMLineIndex: 0,
    });

    const first = await backend.pullIce(sessionId, 0);
    expect(first).toHaveLength(2);
    expect(first.map((c) => c.candidateSdp)).toEqual(['cand1', 'cand2']);
    expect(first.map((c) => c.candidateId)).toEqual([1, 2]);

    // Incremental pull returns only newer candidates.
    const incr = await backend.pullIce(sessionId, 1);
    expect(incr.map((c) => c.candidateSdp)).toEqual(['cand2']);
  });

  it('forwards outbound ICE candidates through the intermediary', async () => {
    const { relay, sendCalls } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    const sessionId = await backend.offer('device-C', 'off', 'data');
    sendCalls.length = 0;

    await backend.postIce(sessionId, 'local-cand', '0', 0);

    expect(sendCalls).toHaveLength(1);
    expect(sendCalls[0]).toMatchObject({
      kind: 'ice',
      from: 'device-A',
      target: 'device-C',
      candidate: 'local-cand',
      sdpMid: '0',
      sdpMLineIndex: 0,
    });
  });

  it('unregisters the relay listener on complete() so the handler map does not leak', async () => {
    const unreg = vi.fn();
    const relay: RelayLike = {
      sendVia: async () => undefined,
      onSession: () => unreg,
    };
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    await backend.complete(await backend.offer('device-C', 'off', 'data'));
    expect(unreg).toHaveBeenCalledTimes(1);
  });

  it('pending() returns empty -- relay sessions dont surface via periodic poll', async () => {
    const { relay } = fakeRelay();
    const backend = new RelaySignalingBackend(
      'device-A', 'device-C', {} as never, relay as never);
    expect(await backend.pending()).toEqual([]);
  });
});
