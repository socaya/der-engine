import { listPendingForReplay, markAttempt, markQuarantined, remove } from './queue';

/**
 * Drain-all of the offline queue in FIFO order with Proposal §3.3 idempotency
 * headers (`X-DER-Operation-Id`, `X-DER-Base-Revision`, `X-DER-Metadata-Snapshot`)
 * and non-blocking 4xx quarantine (so one rejected submission never head-of-line
 * blocks valid queued captures behind it).
 */
export async function drainOfflineQueue(
  { maxEntries = 100, fetchImpl = fetch }:
  { maxEntries?: number; fetchImpl?: typeof fetch } = {},
): Promise<number> {
  let drained = 0;
  const pending = await listPendingForReplay();
  const batch = pending.slice(0, maxEntries);
  for (const entry of batch) {
    try {
      const headers: Record<string, string> = {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        ...(entry.headers ?? {}),
      };
      if (entry.operationId && !headers['X-DER-Operation-Id']) {
        headers['X-DER-Operation-Id'] = entry.operationId;
      }
      if (entry.sourceDevice && !headers['X-DER-Device-Id']) {
        headers['X-DER-Device-Id'] = entry.sourceDevice;
      }
      if (entry.baseRevision !== undefined && !headers['X-DER-Base-Revision']) {
        headers['X-DER-Base-Revision'] = String(entry.baseRevision);
      }
      if (entry.metadataVersion && !headers['X-DER-Metadata-Snapshot']) {
        headers['X-DER-Metadata-Snapshot'] = entry.metadataVersion;
      }
      const resp = await fetchImpl(entry.url, {
        method: entry.method,
        credentials: 'include',
        headers,
        body: JSON.stringify(entry.body),
      });
      if (resp.ok) {
        await remove(entry.id);
        drained++;
      } else if (resp.status >= 400 && resp.status < 500 && resp.status !== 401 && resp.status !== 408 && resp.status !== 429) {
        // Non-retryable 4xx (validation/conflict): quarantine so entries behind it keep draining.
        await markQuarantined(entry.id, `HTTP ${resp.status}`);
      } else {
        await markAttempt(entry.id, `HTTP ${resp.status}`);
        break; // 5xx / 401 / 429 — stop draining until edge/session recovers
      }
    } catch (err) {
      await markAttempt(entry.id,
        err instanceof Error ? err.message : String(err));
      break;
    }
  }
  return drained;
}
