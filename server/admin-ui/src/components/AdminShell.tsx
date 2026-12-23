import { useEffect, useState, type ReactNode } from 'react';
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
import * as edgeApi from '../api/edgeApi';
import {
  RuntimeStatusProvider, useRuntimeStatus,
} from './RuntimeStatusProvider';

/** UX-C — second non-color cue for the runtime-mode indicator. One
 *  icon per mode keeps the sidebar footer accessible without relying
 *  on the dot colour alone. */
function iconForMode(mode: string): UiIconId {
  if (mode === 'operational') return 'check';
  if (mode === 'degraded') return 'attention';
  if (mode === 'offline-first') return 'pause';
  if (mode === 'recovering') return 'refresh';
  if (mode === 'starting') return 'schedule';
  return 'cog';
}

/* Runtime-mode indicator — the actual polling + derivation live in
 * `./RuntimeStatusProvider.tsx` so sidebar footer + top-bar pill share
 * one poll loop. The two consumers below now both read from that
 * single cache instead of mounting independent 15-second timers. */

/**
 * DER admin shell per
 * docs/figures/ui/DER_ADMIN_UI_NAVIGATION_IMPLEMENTATION.md.
 *
 * Shell:
 *   ┌──────────┬────────────────────────────────────┐
 *   │ sidebar  │ topbar (search · bell · OU · user) │
 *   │ (navy)   ├────────────────────────────────────┤
 *   │          │ main (breadcrumbs + screen)        │
 *   └──────────┴────────────────────────────────────┘
 *
 * - Flat quiet surfaces per §3 (no gradient blocks, no bright
 *   decorative cards).
 * - Approved DER logo SVG served from /admin/assets/der-logo.svg
 *   (icon-only variant at /admin/assets/der-icon.svg).
 * - 10 nav groups from the registry; capability-gap items shown
 *   greyed with a "n/a" badge.
 * - Responsive: labels hidden on ≤1024 px, drawer on ≤768 px.
 */

export interface AdminShellProps {
  readonly children: ReactNode;
}

function RuntimeFooter(): JSX.Element {
  const r = useRuntimeStatus();
  return (
    <Link to="/sync" className="ea-sidebar-footer ea-sidebar-footer-link"
          title={r.detail} data-test="runtime-footer">
      <span className={'ea-sidebar-footer-dot ea-sidebar-footer-dot--' + r.mode} aria-hidden="true" />
      <span className="ea-sidebar-footer-icon" aria-hidden="true">
        <UiIcon icon={iconForMode(r.mode)} size={12} />
      </span>
      <span className="ea-sidebar-footer-text">{r.label}</span>
      {r.sub && <span className="ea-sidebar-footer-sub">{r.sub}</span>}
    </Link>
  );
}

/** AttentionCentre — §17 functional notification dropdown. Aggregates
 *  attention sources (conflicts, pending approvals, pending referrals,
 *  worker paused) into a single actionable list. Polls every 30 s. */
interface AttentionItem {
  readonly kind: string;
  readonly label: string;
  readonly count: number;
  readonly tone: 'danger' | 'warning' | 'info';
  readonly to: string;
}

function useAttentionItems(): { items: AttentionItem[]; total: number } {
  const [items, setItems] = useState<AttentionItem[]>([]);
  useEffect(() => {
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
        if (c.status === 'fulfilled' && c.value.length > 0) {
          next.push({ kind: 'conflict', label: 'Captured records needing review',
            count: c.value.length, tone: 'danger', to: '/conflicts' });
        }
        if (a.status === 'fulfilled' && a.value.rows.length > 0) {
          next.push({ kind: 'approval', label: 'Approvals pending review',
            count: a.value.rows.length, tone: 'warning', to: '/approvals' });
        }
        if (r.status === 'fulfilled') {
          const pending = r.value.entries.filter((x) => x.status === 'PENDING').length;
          if (pending > 0) {
            next.push({ kind: 'referral', label: 'Referrals waiting to be handled',
              count: pending, tone: 'warning', to: '/referral/inbox' });
          }
        }
        if (w.status === 'fulfilled' && !w.value.enabled) {
          next.push({ kind: 'worker', label: 'Sync service paused',
            count: 1, tone: 'warning', to: '/sync/worker' });
        }
        setItems(next);
      } catch { /* ignore */ }
    }
    tick().catch(() => undefined);
    const id = window.setInterval(() => { tick().catch(() => undefined); }, 30_000);
    return () => { cancel = true; window.clearInterval(id); };
  }, []);
  const total = items.reduce((a, b) => a + b.count, 0);
  return { items, total };
}

function AttentionCentre(): JSX.Element {
  const { items, total } = useAttentionItems();
  return (
    <details className="ea-attention-centre" style={{ position: 'relative' }}>
      <summary className="ea-topbar-icon-btn" aria-label={`Attention (${total})`}
               data-test="topbar-bell">
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M15 17h5l-1.4-1.4A2 2 0 0118 14.2V11a6 6 0 10-12 0v3.2a2 2 0 01-.6 1.4L4 17h5" />
          <path d="M10 21a2 2 0 004 0" />
        </svg>
        {total > 0 && <span className="ea-attention-badge" aria-hidden="true">
          {total > 99 ? '99+' : total}
        </span>}
      </summary>
      <div className="ea-attention-popover" role="menu">
        <div className="ea-attention-popover-head">
          <strong>Attention</strong>
          <span className="ea-attention-popover-sub">
            {total === 0 ? 'All clear' : `${total} item${total === 1 ? '' : 's'}`}
          </span>
        </div>
        {items.length === 0 ? (
          <div className="ea-attention-popover-empty">
            Nothing needs attention right now.
          </div>
        ) : (
          <ul className="ea-attention-popover-list">
            {items.map((it) => (
              <li key={it.kind}>
                <Link to={it.to} className="ea-attention-popover-item" role="menuitem"
                      onClick={(e) => {
                        const d = (e.currentTarget.closest('details'));
                        if (d) d.removeAttribute('open');
                      }}>
                  <span className={'ea-attention-dot ea-attention-dot--' + it.tone} aria-hidden="true" />
                  <span className="ea-attention-popover-label">{it.label}</span>
                  <span className="ea-attention-popover-count">{it.count}</span>
                </Link>
              </li>
            ))}
          </ul>
        )}
        <div className="ea-attention-popover-foot">
          <Link to="/conflicts"
                onClick={(e) => {
                  const d = (e.currentTarget.closest('details'));
                  if (d) d.removeAttribute('open');
                }}>
            Open Conflicts &amp; review →
          </Link>
        </div>
      </div>
    </details>
  );
}

/** Topbar operating-mode pill (§6.2 mandatory global operating-state control). */
function TopbarOperatingMode(): JSX.Element {
  const r = useRuntimeStatus();
  return (
    <Link to="/sync" className={'ea-topbar-mode ea-topbar-mode--' + r.mode}
          title={r.detail} data-test="topbar-mode">
      <span className="ea-topbar-mode-dot" aria-hidden="true" />
      <span className="ea-topbar-mode-label">{r.label.replace(/^DER /, '')}</span>
    </Link>
  );
}

function SidebarPrimary({ grp, activeGroupId }: {
  grp: NavGroup; activeGroupId: string | null;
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
    </NavLink>
  );
}

export function AdminShell({ children }: AdminShellProps): JSX.Element {
  const { state } = useAuth();
  const location = useLocation();
  const [mobileOpen, setMobileOpen] = useState(false);
  const { binding: ou } = useOrgUnit();
  const onSignIn = location.pathname === '/sign-in';
  const authed = state.status === 'AUTHENTICATED';

  useEffect(() => {
    setMobileOpen(false);
  }, [location.pathname]);

  /* UI-11 — sign-out now lives in <UserMenu />; the shell's
   * handleSignOut / navigate-after-signout path is handled there. */

  const shellCls =
    'ea-shell' +
    (onSignIn ? ' ea-shell--signin' : '') +
    (mobileOpen ? ' ea-shell--mobile-open' : '');

  return (
    <RuntimeStatusProvider enabled={authed && !onSignIn}>
    <div className={shellCls}>
      {/* §8 a11y — skip link lands keyboard users on main content */}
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
          </div>
          <nav className="ea-sidebar-nav" aria-label="Primary">
            {NAV_GROUPS.map((grp) => (
              <SidebarPrimary key={grp.id} grp={grp}
                              activeGroupId={groupForRoute(location.pathname)?.id ?? null} />
            ))}
          </nav>
          <RuntimeFooter />
        </aside>
      )}
      {!onSignIn && (
        <div
          className="ea-sidebar-backdrop"
          onClick={() => setMobileOpen(false)}
          aria-hidden="true"
        />
      )}

      {/* Topbar renders only for authenticated screens — the sign-in
       * page is a standalone marketing-style surface (card on
       * blended background) so we omit the header entirely there.
       * A hidden brand div is kept under /sign-in so the existing
       * `data-test="brand"` contract (tested by the AdminShell
       * sign-in-mode test) still resolves. */}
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
                  : 'No facility bound — click to bind'}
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
          <div style={{ flex: 1 }} />
          <div data-test="brand" style={{ display: 'none' }}>DER</div>
          <div className="ea-topbar-right">
            {authed && <TopbarOperatingMode />}
            {authed && (
              <>
                <AttentionCentre />
                <UserMenu />
              </>
            )}
          </div>
        </header>
      )}

      {/* NFR-28: surface unsafe clock drift + time-zone mismatch above
         the main content so operators see it on every page. Silent
         no-op when the clocks agree. */}
      {!onSignIn && <ClockDriftBanner />}

      <main id="ea-main" className="ea-main" data-der-app="admin-ui" tabIndex={-1}>
        <div className="ea-main-inner">
          {!onSignIn && <SectionTabs />}
          {children}
        </div>
      </main>
      {!onSignIn && <OnboardingTour />}
    </div>
    </RuntimeStatusProvider>
  );
}
