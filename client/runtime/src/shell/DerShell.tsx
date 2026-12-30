import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { DerAppLauncher } from './DerAppLauncher';
import { DerBreadcrumb } from './DerBreadcrumb';
import { DerTopbar } from './DerTopbar';
import {
  fetchIncomingHandoverCount,
  syncBufferedP2pHandoversToServer,
} from '../handovers/handoverService';
import { useOnlineStatus } from '../offline/useOnlineStatus';
import { useReachability } from '../offline/useReachability';
import { count as queueCount } from '../offline/queue';
import { drainOfflineQueue } from '../offline/replay';
import { fetchAppCatalogue } from '../apps/catalogue';
import { preinstallDerApps } from '../apps/installer';
import { RecoveryBanner } from '../dbe/RecoveryBanner';
import { InstallBlocker } from '../dbe/InstallBlocker';

export interface DerShellProps {
  readonly children: ReactNode;
}

/**
 * ADR-0037 C-UI-2 — device-client shell.
 *
 * Owns the app-launcher overlay and the user-menu dropdown. The
 * overlay is dismissable (Esc, backdrop click, close button, tile
 * click); the menu is dismissable (Esc, outside click). No nested
 * router is needed — both overlays close themselves on navigation.
 */
export function DerShell({ children }: DerShellProps): JSX.Element {
  const [launcherOpen, setLauncherOpen] = useState(false);
  const [handoverCount, setHandoverCount] = useState<number>(0);
  const [userMenuOpen, setUserMenuOpen] = useState(false);
  const [queued, setQueued] = useState<number>(0);
  const online = useOnlineStatus();
  const reachability = useReachability();

  // Shell-level offline-queue plumbing. Two reasons to live here:
  //   1. One auto-drain for every dispatched app — the drain used
  //      to live on AggregateEntry only; capture-event +
  //      capture-tracker + workflow-capture had their own
  //      duplicate copies or none at all.
  //   2. The topbar chip can show "N queued" regardless of which
  //      app owns the submission.
  // Re-count every 2 s so a submit that queues from inside a
  // dispatched app bumps the badge without the app needing to
  // push.
  const lastDrainOnline = useRef<boolean | null>(null);
  const preinstalledRef = useRef(false);
  useEffect(() => {
    if (online && lastDrainOnline.current !== true) {
      drainOfflineQueue().catch(() => undefined);
      syncBufferedP2pHandoversToServer().catch(() => undefined);
      if (!preinstalledRef.current) {
        preinstalledRef.current = true;
        void fetchAppCatalogue()
          .then((apps) => (apps.length > 0 ? preinstallDerApps(apps) : undefined))
          .catch(() => undefined);
      }
    }
    lastDrainOnline.current = online;
  }, [online]);
  useEffect(() => {
    let cancelled = false;
    const tick = async (): Promise<void> => {
      try {
        const n = await queueCount();
        if (!cancelled) setQueued(n);
      } catch { /* queue unavailable */ }
    };
    void tick();
    const id = window.setInterval(() => { void tick(); }, 2000);
    return () => { cancelled = true; window.clearInterval(id); };
  }, []);

  // Keep Topbar Handover Queue badge live via SSE + P2P browser event.
  useEffect(() => {
    let cancelled = false;
    const refreshCount = (): void => {
      void fetchIncomingHandoverCount()
        .then((n) => { if (!cancelled) setHandoverCount(n); })
        .catch(() => undefined);
    };
    refreshCount();
    const onP2p = (): void => refreshCount();
    window.addEventListener('der:p2p-handover', onP2p);
    let es: EventSource | null = null;
    if (online && typeof EventSource !== 'undefined') {
      try {
        es = new EventSource('/edge-api/v1/workflows/queue/stream', { withCredentials: true });
        es.addEventListener('queue.invalidate', () => refreshCount());
      } catch { /* EventSource optional in test env */ }
    }
    const poll = window.setInterval(refreshCount, 30_000);
    return () => {
      cancelled = true;
      window.removeEventListener('der:p2p-handover', onP2p);
      window.clearInterval(poll);
      es?.close();
    };
  }, [online]);

  const toggleLauncher = useCallback(() => {
    setUserMenuOpen(false);
    setLauncherOpen((v) => !v);
  }, []);
  const closeLauncher = useCallback(() => setLauncherOpen(false), []);
  const toggleUserMenu = useCallback(() => {
    setLauncherOpen(false);
    setUserMenuOpen((v) => !v);
  }, []);
  const closeUserMenu = useCallback(() => setUserMenuOpen(false), []);

  return (
    <div className="der-shell" data-test="der-shell">
      <DerTopbar onLauncherClick={toggleLauncher}
                  handoverCount={handoverCount}
                  userMenuOpen={userMenuOpen}
                  onUserMenuToggle={toggleUserMenu}
                  onUserMenuClose={closeUserMenu}
                  queuedCount={queued}
                  online={online}
                  reachability={reachability} />
      <DerBreadcrumb />
      <RecoveryBanner />
      <main className="der-shell__main" data-test="der-shell-main">
        {children}
      </main>
      <InstallBlocker />
      <DerAppLauncher open={launcherOpen} onClose={closeLauncher} />
    </div>
  );
}
