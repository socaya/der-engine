import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, NavLink, useLocation } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { NAV_GROUPS, groupForRoute, type NavGroup } from '../app/navigation';
import { NavIcon } from './NavIcon';
import { SectionTabs } from './SectionTabs';
import { ClockDriftBanner } from './ClockDriftBanner';
import { OnboardingTour } from '../screens/OnboardingTour';
import { useOrgUnit } from './OrgUnitContext';
import { UserMenu } from './UserMenu';
import { UiIcon, type UiIconId } from './UiIcon';
import { CommandPalette } from './CommandPalette';
import * as edgeApi from '../api/edgeApi';
import {
  RuntimeStatusProvider, useRuntimeStatus,
} from './RuntimeStatusProvider';

function iconForMode(mode: string): UiIconId {
  if (mode === 'operational') return 'check';
  if (mode === 'degraded') return 'attention';
  if (mode === 'offline-first') return 'pause';
  if (mode === 'recovering') return 'refresh';
  if (mode === 'starting') return 'schedule';
  return 'cog';
}

export interface AdminShellProps {
  readonly children: ReactNode;
}

/** Quiet sidebar footer — links to System Health without duplicating the
 *  topbar's live operating-mode badge. */
function SidebarFooter({ collapsed }: { collapsed: boolean }): JSX.Element {
  return (
    <Link
      to="/monitoring/health"
      className="ea-sidebar-footer ea-sidebar-footer-link"
      title="Open System Health & diagnostics"
      data-test="runtime-footer"
    >
      <span className="ea-sidebar-footer-icon" aria-hidden="true">
        <UiIcon icon="health" size={14} />
      </span>
      {!collapsed && (
        <span className="ea-sidebar-footer-text">System Health</span>
      )}
    </Link>
  );
}

interface AttentionItem {
  readonly kind: string;
  readonly label: string;
  readonly count: number;
  readonly tone: 'danger' | 'warning' | 'info';
  readonly to: string;
}

interface AttentionSummary {
  readonly items: AttentionItem[];
  readonly total: number;
  readonly conflictCount: number;
  readonly approvalCount: number;
}

function useAttentionItems(enabled: boolean): AttentionSummary {
  const [summary, setSummary] = useState<AttentionSummary>({
    items: [],
    total: 0,
    conflictCount: 0,
    approvalCount: 0,
  });

  useEffect(() => {
    if (!enabled) return undefined;
    let cancel = false;
    async function tick(): Promise<void> {
      try {
        const [c, a, r, w] = await Promise.allSettled([
          edgeApi.listConflicts(100),
          edgeApi.listPendingApprovals(100),
          edgeApi.listReferralInbox(100),
          edgeApi.workerHealth(),
        ]);
        if (cancel) return;
        const next: AttentionItem[] = [];
        let conflictCount = 0;
        let approvalCount = 0;
        if (c.status === 'fulfilled' && c.value.length > 0) {
          conflictCount = c.value.length;
          next.push({
            kind: 'conflict',
            label: 'Sync conflicts needing review',
            count: conflictCount,
            tone: 'danger',
            to: '/conflicts',
          });
        }
        if (a.status === 'fulfilled' && a.value.rows.length > 0) {
          approvalCount = a.value.rows.length;
          next.push({
            kind: 'approval',
            label: 'Approvals waiting for review',
            count: approvalCount,
            tone: 'warning',
            to: '/approvals',
          });
        }
        if (r.status === 'fulfilled') {
          const pending = r.value.entries.filter((x) => x.status === 'PENDING').length;
          if (pending > 0) {
            next.push({
              kind: 'referral',
              label: 'Incoming facility referrals',
              count: pending,
              tone: 'warning',
              to: '/referral/inbox',
            });
          }
        }
        if (w.status === 'fulfilled' && !w.value.enabled) {
          next.push({
            kind: 'worker',
            label: 'Sync service is paused',
            count: 1,
            tone: 'warning',
            to: '/sync/worker',
          });
        }
        const total = next.reduce((acc, it) => acc + it.count, 0);
        setSummary({ items: next, total, conflictCount, approvalCount });
      } catch {
        /* ignore transient poll failures */
      }
    }
    tick().catch(() => undefined);
    const id = window.setInterval(() => { tick().catch(() => undefined); }, 30_000);
    return () => { cancel = true; window.clearInterval(id); };
  }, [enabled]);

  return summary;
}

/** Accessible, React-controlled Attention popover (closes on outside click + Escape). */
function AttentionCentre({ items, total }: { items: AttentionItem[]; total: number }): JSX.Element {
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!open) return undefined;
    const onDocClick = (e: MouseEvent): void => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const onEsc = (e: KeyboardEvent): void => {
      if (e.key === 'Escape') setOpen(false);
    };
    document.addEventListener('mousedown', onDocClick);
    document.addEventListener('keydown', onEsc);
    return () => {
      document.removeEventListener('mousedown', onDocClick);
      document.removeEventListener('keydown', onEsc);
    };
  }, [open]);

  return (
    <div className="ea-attention-centre" ref={rootRef}>
      <button
        type="button"
        className="ea-topbar-icon-btn"
        aria-label={`Attention (${total})`}
        aria-haspopup="menu"
        aria-expanded={open}
        data-test="topbar-bell"
        onClick={() => setOpen((v) => !v)}
      >
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M15 17h5l-1.4-1.4A2 2 0 0118 14.2V11a6 6 0 10-12 0v3.2a2 2 0 01-.6 1.4L4 17h5" />
          <path d="M10 21a2 2 0 004 0" />
        </svg>
        {total > 0 && (
          <span className="ea-attention-badge" aria-hidden="true">
            {total > 99 ? '99+' : total}
          </span>
        )}
      </button>

      {open && (
        <div className="ea-attention-popover" role="menu" data-test="attention-popover">
          <div className="ea-attention-popover-head">
            <strong>Attention</strong>
            <span className="ea-attention-popover-sub">
              {total === 0 ? 'All clear' : `${total} item${total === 1 ? '' : 's'}`}
            </span>
          </div>
          {items.length === 0 ? (
            <div className="ea-attention-popover-empty">
              Nothing needs your action right now.
            </div>
          ) : (
            <ul className="ea-attention-popover-list">
              {items.map((it) => (
                <li key={it.kind}>
                  <Link
                    to={it.to}
                    className="ea-attention-popover-item"
                    role="menuitem"
                    onClick={() => setOpen(false)}
                  >
                    <span className={'ea-attention-dot ea-attention-dot--' + it.tone} aria-hidden="true" />
                    <span className="ea-attention-popover-label">{it.label}</span>
                    <span className="ea-attention-popover-count">{it.count}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
          <div className="ea-attention-popover-foot">
            <Link to="/conflicts" onClick={() => setOpen(false)}>
              Open Needs Review →
            </Link>
          </div>
        </div>
      )}
    </div>
  );
}

/** Topbar operating-mode pill with non-color icon + clear label. */
function TopbarOperatingMode(): JSX.Element {
  const r = useRuntimeStatus();
  return (
    <Link to="/sync" className={'ea-topbar-mode ea-topbar-mode--' + r.mode}
          title={r.detail} data-test="topbar-mode">
      <span className="ea-topbar-mode-dot" aria-hidden="true" />
      <span className="ea-topbar-mode-icon" aria-hidden="true">
        <UiIcon icon={iconForMode(r.mode)} size={12} />
      </span>
      <span className="ea-topbar-mode-label">{r.label.replace(/^DER /, '')}</span>
    </Link>
  );
}

function SidebarPrimary({ grp, activeGroupId, badgeCount }: {
  grp: NavGroup;
  activeGroupId: string | null;
  badgeCount?: number;
}): JSX.Element | null {
  const primary = grp.items.find((it) => it.id === grp.primaryId);
  if (!primary) return null;
  const isActive = activeGroupId === grp.id;
  return (
    <NavLink
      to={primary.to}
      end={primary.to === '/'}
      data-test={`nav-${grp.id}`}
      className={({ isActive: linkActive }) =>
        'ea-sidebar-item'
          + (linkActive || isActive ? ' ea-sidebar-item-active' : '')
      }
      title={grp.label}
    >
      <span className="ea-sidebar-icon" aria-hidden="true">
        <NavIcon icon={grp.icon} />
      </span>
      <span className="ea-sidebar-label">{grp.label}</span>
      {badgeCount != null && badgeCount > 0 && (
        <span className="ea-sidebar-badge" aria-label={`${badgeCount} items`}>
          {badgeCount > 99 ? '99+' : badgeCount}
        </span>
      )}
    </NavLink>
  );
}

export function AdminShell({ children }: AdminShellProps): JSX.Element {
  const { state } = useAuth();
  const location = useLocation();
  const [mobileOpen, setMobileOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const { binding: ou } = useOrgUnit();
  const onSignIn = location.pathname === '/sign-in';
  const authed = state.status === 'AUTHENTICATED';
  const attention = useAttentionItems(authed && !onSignIn);

  useEffect(() => {
    setMobileOpen(false);
  }, [location.pathname]);

  // Global ⌘K / Ctrl+K shortcut for Quick Jump Command Palette.
  useEffect(() => {
    if (!authed || onSignIn) return undefined;
    const onKey = (e: KeyboardEvent): void => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setPaletteOpen((v) => !v);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [authed, onSignIn]);

  const shellCls =
    'ea-shell' +
    (onSignIn ? ' ea-shell--signin' : '') +
    (collapsed && !onSignIn ? ' ea-shell--collapsed' : '') +
    (mobileOpen ? ' ea-shell--mobile-open' : '');

  const activeGroupId = groupForRoute(location.pathname)?.id ?? null;

  return (
    <RuntimeStatusProvider enabled={authed && !onSignIn}>
      <div className={shellCls}>
        <a href="#ea-main" className="ea-skip-link">Skip to main content</a>
        {!onSignIn && (
          <aside className="ea-sidebar" data-test="sidebar" aria-label="Primary navigation">
            <div className="ea-sidebar-brand">
              <img
                src="/admin/assets/der-logo.svg"
                alt="DER — DHIS2 Edge Runtime"
                className="ea-sidebar-logo-img"
                width="140"
                height="40"
              />
              <img
                src="/admin/assets/der-icon.svg"
                alt="DER"
                className="ea-sidebar-logo-img-sm"
                width="36"
                height="36"
              />
              <button
                type="button"
                className="ea-sidebar-collapse-btn"
                data-test="sidebar-collapse"
                aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
                title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
                onClick={() => setCollapsed((v) => !v)}
              >
                <svg viewBox="0 0 24 24" width="16" height="16" fill="none"
                     stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"
                     aria-hidden="true">
                  {collapsed
                    ? <path d="M9 6l6 6-6 6" />
                    : <path d="M15 6l-6 6 6 6" />}
                </svg>
              </button>
            </div>
            <nav className="ea-sidebar-nav" aria-label="Primary">
              {NAV_GROUPS.map((grp) => (
                <SidebarPrimary
                  key={grp.id}
                  grp={grp}
                  activeGroupId={activeGroupId}
                  badgeCount={grp.id === 'sync' ? attention.conflictCount : undefined}
                />
              ))}
            </nav>
            <SidebarFooter collapsed={collapsed} />
          </aside>
        )}
        {!onSignIn && (
          <div
            className="ea-sidebar-backdrop"
            onClick={() => setMobileOpen(false)}
            aria-hidden="true"
          />
        )}

        {onSignIn ? (
          <div data-test="brand" hidden>DER</div>
        ) : (
          <header className="ea-topbar" data-test="headerbar">
            {authed && (
              <button
                type="button"
                className="ea-topbar-icon-btn ea-mobile-nav-btn"
                aria-label="Open navigation menu"
                aria-expanded={mobileOpen}
                data-test="mobile-nav-toggle"
                onClick={() => setMobileOpen((prev) => !prev)}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M4 6h16M4 12h16M4 18h16" />
                </svg>
              </button>
            )}
            {authed && (
              <Link
                to="/dhis2/organisation-unit"
                className={'ea-topbar-ou'
                    + (ou?.bound ? ' ea-topbar-ou--bound' : ' ea-topbar-ou--unbound')}
                aria-label={ou?.bound
                    ? `Bound facility: ${ou.orgUnitDisplayName ?? ou.orgUnitId}`
                    : 'No facility bound — click to bind'}
                title={ou?.bound
                    ? `Bound to ${ou.orgUnitDisplayName ?? ou.orgUnitId}`
                    : 'No facility bound — click to assign a facility'}
                data-test="topbar-ou"
              >
                <span className="ea-topbar-ou-label">Facility</span>
                <span className="ea-topbar-ou-value">
                  {ou == null ? '…'
                      : ou.bound ? (ou.orgUnitDisplayName ?? ou.orgUnitId ?? '—')
                      : 'Not bound'}
                </span>
              </Link>
            )}

            {authed && (
              <button
                type="button"
                className="ea-topbar-search"
                data-test="topbar-search"
                aria-label="Quick jump to any screen or setting"
                onClick={() => setPaletteOpen(true)}
              >
                <svg viewBox="0 0 24 24" width="15" height="15" fill="none"
                     stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"
                     aria-hidden="true">
                  <circle cx="11" cy="11" r="7" />
                  <path d="M20 20l-3.5-3.5" />
                </svg>
                <span className="ea-topbar-search-text">Jump to screen or setting…</span>
                <kbd className="ea-topbar-search-kbd">⌘K</kbd>
              </button>
            )}

            <div style={{ flex: 1 }} />
            <div data-test="brand" style={{ display: 'none' }}>DER</div>
            <div className="ea-topbar-right">
              {authed && <TopbarOperatingMode />}
              {authed && (
                <>
                  <AttentionCentre items={attention.items} total={attention.total} />
                  <UserMenu />
                </>
              )}
            </div>
          </header>
        )}

        {!onSignIn && <ClockDriftBanner />}

        <main id="ea-main" className="ea-main" data-der-app="admin-ui" tabIndex={-1}>
          <div className="ea-main-inner">
            {!onSignIn && <SectionTabs />}
            {children}
          </div>
        </main>
        {!onSignIn && <OnboardingTour />}
        {authed && !onSignIn && (
          <CommandPalette open={paletteOpen} onClose={() => setPaletteOpen(false)} />
        )}
      </div>
    </RuntimeStatusProvider>
  );
}
