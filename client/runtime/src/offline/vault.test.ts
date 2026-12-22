import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  VAULT_DEVICE_FILENAME,
  VAULT_FORMAT,
  VAULT_METADATA_FILENAME,
  VAULT_QUEUE_FILENAME,
  VAULT_SESSION_FILENAME,
  VAULT_STATE_FILENAME,
  VAULT_WAL_FILENAME,
  __setVaultHandleForTests,
  clearSessionFromVault,
  importVaultEntries,
  mirrorQueueToVault,
  parseVaultJson,
  readDeviceFromVault,
  readMetadataFromVault,
  readSessionFromVault,
  saveDeviceToVault,
  saveMetadataBatchToVault,
  saveSessionToVault,
  serializeVault,
  vaultClearNamespace,
  vaultDelete,
  vaultGet,
  vaultListKeys,
  vaultSet,
} from './vault';
import { installVaultBrowserApi } from './vaultApi';
import type { QueueEntry } from './queue';

afterEach(() => {
  __setVaultHandleForTests(null);
});

const sampleEntry = (id = 1): QueueEntry => ({
  id,
  kind: 'aggregate',
  url: '/api/dataValueSets',
  method: 'POST',
  body: { dataSet: 'ds1', period: '202611', dataValues: [{ dataElement: 'de1', value: '42' }] },
  createdAt: '2026-11-24T10:00:00.000Z',
  attempts: 0,
});

describe('DER Offline Storage Vault', () => {
  it('serializes and parses a vault snapshot round-trip', () => {
    const snap = serializeVault([sampleEntry(1)]);
    expect(snap.format).toBe(VAULT_FORMAT);
    expect(snap.count).toBe(1);
    const parsed = parseVaultJson(JSON.stringify(snap));
    expect(parsed).toHaveLength(1);
    expect(parsed[0].url).toBe('/api/dataValueSets');
    expect(parsed[0].kind).toBe('aggregate');
  });

  it('rejects malformed or wrong-format vault files', () => {
    expect(() => parseVaultJson('')).toThrow(/empty/i);
    expect(() => parseVaultJson('{bad')).toThrow(/not valid json/i);
    expect(() => parseVaultJson(JSON.stringify({ format: 'other', version: 1, entries: [] })))
      .toThrow(/unsupported/i);
  });

  it('deduplicates entries on restore so re-importing never duplicates records', async () => {
    const existing = [sampleEntry(1)];
    const incoming = [
      ...parseVaultJson(JSON.stringify(serializeVault([sampleEntry(1)]))),
      ...parseVaultJson(JSON.stringify(serializeVault([{
        ...sampleEntry(2),
        kind: 'peer-handoff',
        url: '/edge-api/v1/workflows/runs/r1/contributions',
        createdAt: '2026-11-24T10:05:00.000Z',
      }]))),
    ];
    const enqueueFn = vi.fn().mockResolvedValue(2);
    const res = await importVaultEntries(incoming, existing, enqueueFn);
    expect(res).toEqual({ restored: 1, skipped: 1 });
    expect(enqueueFn).toHaveBeenCalledTimes(1);
    expect(enqueueFn).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'peer-handoff',
      url: '/edge-api/v1/workflows/runs/r1/contributions',
    }));
  });

  it('mirrors queue snapshot and appends WAL line to linked OS folder handle', async () => {
    const written = new Map<string, string>();
    const mockDir = {
      name: 'DER-Offline',
      queryPermission: vi.fn().mockResolvedValue('granted' as PermissionState),
      getFileHandle: vi.fn().mockImplementation(async (name: string) => ({
        getFile: async () => ({ size: (written.get(name) ?? '').length } as File),
        createWritable: async () => ({
          write: async (chunk: string | { data: string }) => {
            const text = typeof chunk === 'string' ? chunk : chunk.data;
            written.set(name, (name === VAULT_WAL_FILENAME ? (written.get(name) ?? '') : '') + text);
          },
          close: async () => undefined,
        }),
      })),
    };
    __setVaultHandleForTests(mockDir);

    const entry = sampleEntry(1);
    const ok = await mirrorQueueToVault([entry], entry);
    expect(ok).toBe(true);
    expect(written.has(VAULT_QUEUE_FILENAME)).toBe(true);
    expect(written.has(VAULT_WAL_FILENAME)).toBe(true);
    expect(written.get(VAULT_QUEUE_FILENAME)!).toMatch(/^DERV1:/);
    const restored = parseVaultJson(written.get(VAULT_QUEUE_FILENAME)!);
    expect(restored).toHaveLength(1);
    expect(written.get(VAULT_WAL_FILENAME)!).toMatch(/^DERW1:/);
  });

  it('persists and reads P2P metadata inside der-metadata.dervault', async () => {
    const written = new Map<string, string>();
    const mockDir = {
      name: 'DER-Offline',
      queryPermission: vi.fn().mockResolvedValue('granted' as PermissionState),
      getFileHandle: vi.fn().mockImplementation(async (name: string) => ({
        getFile: async () => ({
          size: (written.get(name) ?? '').length,
          text: async () => written.get(name) ?? '',
        } as File),
        createWritable: async () => ({
          write: async (chunk: string | { data: string }) => {
            written.set(name, typeof chunk === 'string' ? chunk : chunk.data);
          },
          close: async () => undefined,
        }),
      })),
    };
    __setVaultHandleForTests(mockDir);

    await saveMetadataBatchToVault(7, [{
      resource: 'validationRules',
      items: [{ uid: 'vr1', displayName: 'ANC Rule', payload: { id: 'vr1' } }],
    }]);
    expect(written.get(VAULT_METADATA_FILENAME)!).toMatch(/^DERV1:/);

    const loaded = await readMetadataFromVault();
    expect(loaded?.snapshotId).toBe(7);
    expect(loaded?.resources.validationRules).toHaveLength(1);
    expect(loaded?.resources.validationRules[0].uid).toBe('vr1');
  });

  it('persists session, device identity, and app KV state in .dervault files via Browser Vault API', async () => {
    const written = new Map<string, string>();
    const mockDir = {
      name: 'DER-Vault',
      queryPermission: vi.fn().mockResolvedValue('granted' as PermissionState),
      getFileHandle: vi.fn().mockImplementation(async (name: string) => {
        if (!written.has(name)) {
          // Allow creation only when writable is opened; reads fail until written.
        }
        return {
          getFile: async () => {
            if (!written.has(name)) throw new Error('NotFoundError');
            return {
              size: (written.get(name) ?? '').length,
              text: async () => written.get(name) ?? '',
            } as File;
          },
          createWritable: async () => ({
            write: async (chunk: string | { data: string }) => {
              written.set(name, typeof chunk === 'string' ? chunk : chunk.data);
            },
            close: async () => undefined,
          }),
        };
      }),
    };
    __setVaultHandleForTests(mockDir);

    const api = installVaultBrowserApi();
    expect((globalThis as unknown as { derVault?: unknown }).derVault).toBe(api);

    await saveSessionToVault({
      userId: 'u1',
      username: 'clinician',
      displayName: 'Clinic Nurse',
      roles: ['CAPTURE'],
    });
    expect(written.get(VAULT_SESSION_FILENAME)).toMatch(/^DERV1:/);
    expect((await readSessionFromVault())?.username).toBe('clinician');

    await clearSessionFromVault();
    expect(await readSessionFromVault()).toBeNull();

    await saveDeviceToVault({ deviceId: 'dev-123', status: 'APPROVED' });
    expect(written.get(VAULT_DEVICE_FILENAME)).toMatch(/^DERV1:/);
    expect((await readDeviceFromVault())?.deviceId).toBe('dev-123');

    await vaultSet('workflow-drafts', 'run-42', { temperature: 37.2 });
    expect(written.get(VAULT_STATE_FILENAME)).toMatch(/^DERV1:/);
    expect(await vaultGet<{ temperature: number }>('workflow-drafts', 'run-42'))
      .toEqual({ temperature: 37.2 });
    expect(await vaultListKeys('workflow-drafts')).toEqual(['run-42']);
    await vaultDelete('workflow-drafts', 'run-42');
    expect(await vaultGet('workflow-drafts', 'run-42')).toBeNull();
    await vaultSet('workflow-drafts', 'run-99', { ok: true });
    await vaultClearNamespace('workflow-drafts');
    expect(await vaultListKeys('workflow-drafts')).toEqual([]);

    const st = await api.status();
    expect(st.linked).toBe(true);
    expect(st.storageTier).toBe('os-folder');
    expect(st.folderName).toBe('DER-Vault');
  });
});
