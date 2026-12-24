import { describe, it, expect, vi } from 'vitest';
import { fetchIceServers, FALLBACK_STUN_ONLY } from './iceServers';

describe('fetchIceServers', () => {
  it('returns server-provided list on 200', async () => {
    const stub = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        iceServers: [
          { urls: ['stun:stun.l.google.com:19302'] },
          {
            urls: ['turn:der.example.org:3478?transport=udp'],
            username: '1798115400:device-abc',
            credential: 'aGFzaC1iYXNlNjQ=',
            ttlSeconds: 3600,
          },
        ],
        hasTurn: true,
        turnMode: 'rest',
      }),
    });
    const res = await fetchIceServers({ deviceId: 'device-abc', fetchImpl: stub as never });
    expect(res.hasTurn).toBe(true);
    expect(res.turnMode).toBe('rest');
    expect(res.iceServers).toHaveLength(2);
    expect(stub).toHaveBeenCalledWith(
      '/edge-api/v1/webrtc/ice-servers',
      expect.objectContaining({
        headers: expect.objectContaining({ 'X-DER-Device-Id': 'device-abc' }),
      }),
    );
  });

  it('falls back to STUN-only when the server returns non-200', async () => {
    const stub = vi.fn().mockResolvedValue({ ok: false, json: async () => ({}) });
    const res = await fetchIceServers({ fetchImpl: stub as never });
    expect(res.iceServers).toEqual(FALLBACK_STUN_ONLY);
    expect(res.hasTurn).toBe(false);
  });

  it('falls back when fetch throws (network down / no server)', async () => {
    const stub = vi.fn().mockRejectedValue(new Error('offline'));
    const res = await fetchIceServers({ fetchImpl: stub as never });
    expect(res.iceServers).toEqual(FALLBACK_STUN_ONLY);
    expect(res.turnMode).toBe('none');
  });

  it('falls back when server returns empty iceServers array', async () => {
    const stub = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ iceServers: [], hasTurn: false, turnMode: 'none' }),
    });
    const res = await fetchIceServers({ fetchImpl: stub as never });
    expect(res.iceServers).toEqual(FALLBACK_STUN_ONLY);
  });

  it('omits the X-DER-Device-Id header when no deviceId provided', async () => {
    const stub = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ iceServers: [{ urls: ['stun:x'] }], hasTurn: false, turnMode: 'none' }),
    });
    await fetchIceServers({ fetchImpl: stub as never });
    const call = stub.mock.calls[0];
    const headers = call[1].headers as Record<string, string>;
    expect(headers['X-DER-Device-Id']).toBeUndefined();
  });
});
