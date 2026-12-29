import { useContinuity } from './continuity';

function levelClass(level: string): string {
  switch (level) {
    case 'healthy': return 'der-pill--ok';
    case 'degraded': return 'der-pill--warn';
    case 'offline': return 'der-pill--danger';
    default: return 'der-pill--neutral';
  }
}

function formatLevel(level: string): string {
  return level.charAt(0).toUpperCase() + level.slice(1);
}

/**
 * Detailed breakdown of the DBE continuity envelope. Renders as a
 * seamless borderless panel on the Device Peers screen so operators
 * have one clear place to see offline readiness.
 */
export function ContinuityCard(): JSX.Element | null {
  const snap = useContinuity();
  if (!snap) return null;

  const pressurePct = Math.round(snap.storage.pressureRatio * 100);

  return (
    <section className="der-panel" data-test="continuity-panel">
      <div className="der-panel__head">
        <div>
          <h2 className="der-panel__title">Offline continuity</h2>
          <p className="der-panel__subtitle">
            Local cache, vault durability, and server reachability on this browser.
          </p>
        </div>
        <span className={`der-pill ${levelClass(snap.level)}`}>
          {formatLevel(snap.level)}
        </span>
      </div>

      <dl className="der-kv-list">
        <div className="der-kv-row">
          <dt>DER server</dt>
          <dd>
            <span className={`der-pill ${snap.serverReachable ? 'der-pill--ok' : 'der-pill--warn'}`}>
              {snap.serverReachable ? 'Reachable' : 'Unreachable'}
            </span>
            {snap.lastServerOkAt && (
              <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
                Last ok {new Date(snap.lastServerOkAt).toLocaleTimeString()}
              </span>
            )}
          </dd>
        </div>

        <div className="der-kv-row">
          <dt>Queued submissions</dt>
          <dd>{snap.queued.toLocaleString()}</dd>
        </div>

        <div className="der-kv-row">
          <dt>DER Storage Vault</dt>
          <dd>
            {snap.vault.linked ? (
              <span className="der-pill der-pill--ok">
                OS Vault ({snap.vault.folderName})
              </span>
            ) : snap.vault.opfsAvailable ? (
              <span className="der-pill der-pill--warn">OPFS Vault</span>
            ) : (
              <span className="der-pill der-pill--neutral">Unconfigured</span>
            )}
          </dd>
        </div>

        <div className="der-kv-row">
          <dt>Persistent storage</dt>
          <dd>
            <span className={`der-pill ${snap.storage.persistent ? 'der-pill--ok' : 'der-pill--warn'}`}>
              {snap.storage.persistent ? 'Persistent' : 'Best-effort'}
            </span>
            {snap.storage.quota > 0 && (
              <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
                {pressurePct}% of {Math.round(snap.storage.quota / 1_048_576)} MB
              </span>
            )}
          </dd>
        </div>

        <div className="der-kv-row">
          <dt>Local caches</dt>
          <dd>
            {snap.dbeShellCacheEntries.toLocaleString()} app-shell ·{' '}
            {snap.dbeApiMirrorEntries.toLocaleString()} API mirror
          </dd>
        </div>

        <div className="der-kv-row">
          <dt>Last prefetch</dt>
          <dd>
            {snap.prefetchLastRunAt ? (
              <>
                {new Date(snap.prefetchLastRunAt).toLocaleTimeString()}
                <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
                  ({snap.prefetchLastCached} cached)
                </span>
              </>
            ) : (
              <span style={{ color: 'var(--der-ink-500)' }}>Never</span>
            )}
          </dd>
        </div>
      </dl>

      {snap.level === 'offline' && (
        <p className="der-pro-note">
          DER server is unreachable and the local cache is empty — this browser
          cannot render DHIS2 apps right now. Reconnect to a network with DER
          reachability, or open an installed app while online at least once to prime the cache.
        </p>
      )}
    </section>
  );
}
