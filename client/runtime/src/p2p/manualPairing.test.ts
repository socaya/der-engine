import { describe, expect, it } from 'vitest';
import {
  ManualSignalingBackend,
  decodePairingToken,
  encodePairingToken,
} from './manualPairing';

describe('manualPairing', () => {
  it('round-trips an offer token cleanly', () => {
    const code = encodePairingToken({
      v: 1,
      kind: 'offer',
      sessionId: 'offline-123',
      deviceId: 'dev-a',
      sdp: 'v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\n',
    });
    expect(code.startsWith('DER1:')).toBe(true);
    const decoded = decodePairingToken(code);
    expect(decoded.kind).toBe('offer');
    expect(decoded.sessionId).toBe('offline-123');
    expect(decoded.deviceId).toBe('dev-a');
    expect(decoded.sdp).toContain('v=0');
  });

  it('rejects empty or malformed pairing codes', () => {
    expect(() => decodePairingToken('')).toThrow(/empty/i);
    expect(() => decodePairingToken('DER1:!!!not-base64!!!')).toThrow(/invalid/i);
  });

  it('ManualSignalingBackend captures offer and accepts matching answer', async () => {
    const backend = new ManualSignalingBackend('dev-a', 'offline-peer', 'offline-s1');
    const sid = await backend.offer('offline-peer', 'v=0 offer-sdp');
    expect(sid).toBe('offline-s1');
    const offerCode = backend.getOfferCode();
    expect(decodePairingToken(offerCode).sdp).toBe('v=0 offer-sdp');

    const before = await backend.session(sid);
    expect(before.sdpAnswer).toBeNull();

    backend.supplyRemoteAnswer({
      v: 1,
      kind: 'answer',
      sessionId: 'offline-s1',
      deviceId: 'dev-b',
      sdp: 'v=0 answer-sdp',
    });

    const after = await backend.session(sid);
    expect(after.sdpAnswer).toBe('v=0 answer-sdp');
    expect(after.responderDevice).toBe('dev-b');
  });

  it('rejects answer from a mismatched session', async () => {
    const backend = new ManualSignalingBackend('dev-a', 'offline-peer', 'offline-s1');
    await backend.offer('offline-peer', 'v=0 offer-sdp');
    expect(() => backend.supplyRemoteAnswer({
      v: 1,
      kind: 'answer',
      sessionId: 'other-session',
      deviceId: 'dev-b',
      sdp: 'v=0 answer-sdp',
    })).toThrow(/different pairing session/i);
  });
});
