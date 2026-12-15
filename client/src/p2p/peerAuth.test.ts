import { beforeEach, describe, expect, it } from 'vitest';
import {
  hasSeenPeerOperation,
  loadPeerAttestation,
  markPeerOperationSeen,
  savePeerAttestation,
  verifyPeerAttestationOffline,
  type PeerAttestation,
} from './peerAuth';

describe('peerAuth (Proposal §2.3 / §3.3)', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  const validAtt: PeerAttestation = {
    deviceId: 'dev-a',
    userId: '11111111-1111-1111-1111-111111111111',
    username: 'nurse_a',
    roles: ['OPERATOR'],
    boundOrgUnitId: 'HL2zXaIULBe',
    issuedAt: '2026-11-25T10:00:00Z',
    expiresAt: '2026-11-26T10:00:00Z',
    signature: 'sig-abc123',
  };

  it('persists and verifies valid same-OU attestation offline', () => {
    savePeerAttestation(validAtt);
    expect(loadPeerAttestation()?.deviceId).toBe('dev-a');
    const res = verifyPeerAttestationOffline(
      validAtt, 'HL2zXaIULBe', Date.parse('2026-11-25T12:00:00Z'));
    expect(res.ok).toBe(true);
  });

  it('rejects expired or cross-OU peer attestations', () => {
    const expired = verifyPeerAttestationOffline(
      validAtt, 'HL2zXaIULBe', Date.parse('2026-11-27T00:00:00Z'));
    expect(expired.ok).toBe(false);

    const wrongOu = verifyPeerAttestationOffline(
      validAtt, 'OTHER_OU_UID', Date.parse('2026-11-25T12:00:00Z'));
    expect(wrongOu.ok).toBe(false);
  });

  it('persists seen operationIds across calls', () => {
    expect(hasSeenPeerOperation('op-1')).toBe(false);
    markPeerOperationSeen('op-1');
    expect(hasSeenPeerOperation('op-1')).toBe(true);
  });
});
