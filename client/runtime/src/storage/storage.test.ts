import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  DER_STORAGE_APP_ID,
  DER_STORAGE_BRAND,
  DER_STORAGE_MIME,
  installDerStorageApi,
} from './index';
import {
  __setVaultHandleForTests,
  decodeDerContainer,
  encodeDerContainer,
  parseVaultJson,
} from '../offline/vault';

afterEach(() => {
  __setVaultHandleForTests(null);
});

describe('DER Storage Module (DER-Only)', () => {
  it('installs window.derStorage and window.derVault with DER-only metadata', () => {
    const api = installDerStorageApi();
    expect(api.brand).toBe(DER_STORAGE_BRAND);
    expect(api.appId).toBe(DER_STORAGE_APP_ID);
    expect(api.mimeType).toBe(DER_STORAGE_MIME);
    expect((globalThis as unknown as { derStorage?: unknown }).derStorage).toBe(api);
    expect((globalThis as unknown as { derVault?: unknown }).derVault).toBeDefined();
  });

  it('stamps DER-CLIENT app id inside containers and rejects non-DER containers', () => {
    const encoded = encodeDerContainer({ format: 'der-state-vault', version: 1, ok: true });
    const decoded = decodeDerContainer<{ app: string; ok: boolean }>(encoded);
    expect(decoded?.app).toBe('DER-CLIENT');
    expect(decoded?.ok).toBe(true);

    // Non-DER app stamp must be rejected even if JSON is structurally valid.
    expect(() => parseVaultJson(JSON.stringify({
      app: 'OTHER-APP',
      format: 'der-offline-vault',
      version: 1,
      entries: [],
    }))).toThrow(/unsupported/i);
  });

  it('produces a unified DerStorageReport across vault, outbox, metadata, and files', async () => {
    const written = new Map<string, string>();
    const mockDir = {
      name: 'DER-Vault',
      queryPermission: vi.fn().mockResolvedValue('granted' as PermissionState),
      getFileHandle: vi.fn().mockImplementation(async (name: string) => ({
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
      })),
    };
    __setVaultHandleForTests(mockDir);

    const api = installDerStorageApi();
    await api.set('test-ns', 'k1', { value: 123 });
    await api.metadata.saveBatch(9, [{
      resource: 'programs',
      items: [{ uid: 'p1', displayName: 'ANC', payload: { id: 'p1' } }],
    }]);

    const report = await api.report();
    expect(report.brand).toBe('DER Storage');
    expect(report.appId).toBe('DER-CLIENT');
    expect(report.vault.linked).toBe(true);
    expect(report.vault.folderName).toBe('DER-Vault');
    expect(report.metadata.snapshotId).toBe(9);
    expect(report.metadata.itemCount).toBe(1);
    expect(report.files.find((f) => f.filename === 'der-metadata.dervault')?.present).toBe(true);
    expect(report.files.find((f) => f.filename === 'der-state.dervault')?.present).toBe(true);
  });
});
