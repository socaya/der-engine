import { useEffect, useState } from 'react';
import * as edgeApi from '../api/edgeApi';

/**
 * Three-state reachability signal used by the topbar + DerHome banner.
 *
 * `navigator.onLine` alone tells you only "the browser thinks it has
 * a network interface" — not "the DER edge is reachable" nor
 * "central DHIS2 is integrated." Operators need all three distinct
 * states because the next action differs:
 *
 *   - `browser-offline` → local-only work, queue intercepts writes.
 *   - `edge-offline`    → DER server isn't responding, see /edge-error.
 *   - `central-offline` → DER is up but central DHIS2 isn't integrated
 *                         (e.g. no internet, upstream down); captures
 *                         still work locally, outbox will backfill.
 *   - `online`          → all three green.
 *
 * Polls GET /edge-api/v1/system/health at {@code intervalMs} and on
 * `online` transitions; drops to `edge-offline` on fetch failure and
 * to `central-offline` when health responds with
 * {@code dhis2Integrated === false}. Silent on errors — never throws.
 */
export type Reachability = 'online' | 'central-offline' | 'edge-offline' | 'browser-offline';

export function useReachability(intervalMs = 15_000): Reachability {
  const [state, setState] = useState<Reachability>(() =>
    typeof navigator !== 'undefined' && !navigator.onLine
      ? 'browser-offline'
      : 'online');

  useEffect(() => {
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | null = null;

    async function probe(): Promise<void> {
      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        if (!cancelled) setState('browser-offline');
        return;
      }
      try {
        const h = await edgeApi.health();
        if (cancelled) return;
        setState(h.dhis2Integrated ? 'online' : 'central-offline');
      } catch {
        if (!cancelled) setState('edge-offline');
      }
    }

    function schedule(): void {
      timer = setTimeout(() => {
        probe().catch(() => undefined).finally(() => {
          if (!cancelled) schedule();
        });
      }, intervalMs);
    }

    const onBrowserOnline = (): void => { void probe(); };
    const onBrowserOffline = (): void => setState('browser-offline');
    window.addEventListener('online', onBrowserOnline);
    window.addEventListener('offline', onBrowserOffline);

    void probe();
    schedule();

    return () => {
      cancelled = true;
      if (timer) clearTimeout(timer);
      window.removeEventListener('online', onBrowserOnline);
      window.removeEventListener('offline', onBrowserOffline);
    };
  }, [intervalMs]);

  return state;
}
