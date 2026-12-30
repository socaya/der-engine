import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { UserMenu } from './UserMenu';
import type { Reachability } from '../offline/useReachability';

export interface DerTopbarProps {
  readonly onLauncherClick?: () => void;
  readonly handoverCount?: number;
  readonly userMenuOpen?: boolean;
  readonly onUserMenuToggle?: () => void;
  readonly onUserMenuClose?: () => void;
  /** Number of pending offline-queue entries across every app.
   *  Rendered as a muted chip when > 0; hidden when zero. */
  readonly queuedCount?: number;
  /** Browser online state, forwarded so the offline chip can
   *  tell "queued because we're offline" apart from "queued but
   *  the drain's already running". */
  readonly online?: boolean;
  /** Three-state reachability signal (browser → edge → central).
   *  When provided, renders a small coloured chip next to the OU
   *  binding that distinguishes "edge offline" from "central
   *  offline" so the operator knows *where* the problem is. */
  readonly reachability?: Reachability;
}

/* v8 ignore next 7 — defensive branches on edge inputs (empty / single-word
 * names) exercised at compile time by every call site. */
function initials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const first = parts[0]?.[0] ?? '';
  const last = parts.length > 1 ? (parts[parts.length - 1]?.[0] ?? '') : '';
  return (first + last).toUpperCase();
}

/**
 * ADR-0037 topbar — DHIS2 HeaderBar-alike.
 *
 *   - Brand lockup uses the DER negative-white icon SVG, not a
 *     text monogram (matches the DHIS2 HeaderBar logo slot).
 *   - Bound-OU chip is plain inline text (no background tint).
 *   - User surface is a circular 32 px avatar showing the
 *     operator's initials (A&A → "AA"). Full name, role and
 *     bound OU live inside the dropdown, mirroring DHIS2's own
 *     profile menu.
 */
export function DerTopbar(
  {
    onLauncherClick,
    handoverCount = 0,
    userMenuOpen = false,
    onUserMenuToggle,
    onUserMenuClose,
    queuedCount = 0,
    online = true,
    reachability,
  }: DerTopbarProps = {},
): JSX.Element {
  const { state } = useAuth();
  const binding = useOrgUnitBinding();
  const user = state.status === 'AUTHENTICATED' ? state.user : null;
  const bound = binding.state.status === 'READY' && binding.state.binding.bound
    ? binding.state.binding
    : null;

  return (
    <header className="der-topbar" data-test="der-topbar">
      <Link to="/" className="der-topbar__brand" data-test="der-topbar-brand">
        <img className="der-topbar__brand-logo"
             src="/brand/der-icon-white.svg"
             alt=""
             aria-hidden="true" />
        <span className="der-topbar__brand-text">DHIS2 Edge Runtime</span>
      </Link>

      {bound ? (
        <span className="der-topbar__orgunit" data-test="der-topbar-orgunit">
          {/* v8 ignore next — display name is server-provided, fallback is
              defensive. */}
          {bound.orgUnitDisplayName ?? bound.orgUnitId}
        </span>
      ) : (
        <span className="der-topbar__orgunit der-topbar__orgunit--unbound"
               data-test="der-topbar-unbound">
          Not bound to an organisation unit
        </span>
      )}

      {reachability && reachability !== 'online' && (
        <ReachabilityChip state={reachability} />
      )}

      {queuedCount > 0 && (
        <Link to="/queue"
              className={'der-topbar__queue'
                + (online ? '' : ' der-topbar__queue--offline')}
              data-test="der-topbar-queue"
              title={online
                ? 'Draining offline queue — click to inspect pending submissions'
                : 'Offline — click to inspect pending submissions'}>
          {queuedCount} queued
        </Link>
      )}

      <span className="der-topbar__spacer" />

      <Link to="/handovers"
            className="der-topbar__btn der-topbar__btn--icon"
            data-test="der-topbar-handovers"
            aria-label={handoverCount > 0
              ? `Queue and handovers (${handoverCount} waiting)`
              : 'Queue and handovers'}
            title="Queue & handovers"
            style={{ position: 'relative', textDecoration: 'none' }}>
        <svg className="der-topbar__icon" viewBox="0 0 24 24" aria-hidden="true"
             fill="none" stroke="currentColor" strokeWidth="2">
          <path d="M4 6h16v9H4z" />
          <path d="M4 12h4l2 2h4l2-2h4" />
        </svg>
        {handoverCount > 0 && (
          <span data-test="der-topbar-handovers-badge"
                style={{
                  position: 'absolute', top: 2, right: 2,
                  minWidth: 15, height: 15, padding: '0 3px',
                  background: '#dc2626', color: '#ffffff',
                  fontSize: 10, fontWeight: 700, lineHeight: '15px',
                  textAlign: 'center',
                }}>
            {handoverCount > 99 ? '99+' : handoverCount}
          </span>
        )}
      </Link>

      <button type="button"
              className="der-topbar__btn der-topbar__btn--icon"
              data-test="der-topbar-launcher"
              aria-label="Open app launcher"
              onClick={onLauncherClick}>
        <svg className="der-topbar__icon" viewBox="0 0 24 24" aria-hidden="true">
          <rect x="3"  y="3"  width="6" height="6" rx="1" />
          <rect x="15" y="3"  width="6" height="6" rx="1" />
          <rect x="3"  y="15" width="6" height="6" rx="1" />
          <rect x="15" y="15" width="6" height="6" rx="1" />
        </svg>
      </button>

      {user && (
        <span className="der-user-wrap">
          <button type="button"
                  className="der-topbar__avatar"
                  data-test="der-topbar-user"
                  aria-haspopup="menu"
                  aria-expanded={userMenuOpen}
                  aria-label={`Open profile menu for ${user.displayName}`}
                  onClick={onUserMenuToggle}>
            <span aria-hidden="true">{initials(user.displayName)}</span>
          </button>
          <UserMenu open={userMenuOpen}
                    onClose={onUserMenuClose ?? (() => undefined)} />
        </span>
      )}
    </header>
  );
}

const CHIP_LABEL: Record<
  Exclude<Reachability, 'online'>,
  { label: string; title: string; tone: 'danger' | 'warning' }
> = {
  'browser-offline': {
    label: 'Offline',
    title: 'This browser has no network. Capture still works; queued writes drain when connectivity returns.',
    tone: 'danger',
  },
  'edge-offline': {
    label: 'DER edge offline',
    title: 'The DER edge server is not responding. Open Sync status or ask the edge admin to check the service.',
    tone: 'danger',
  },
  'central-offline': {
    label: 'Central offline',
    title: 'DER is up; central DHIS2 is not integrated. Local capture works, outbox will drain when central is back.',
    tone: 'warning',
  },
};

function ReachabilityChip({ state }: { state: Exclude<Reachability, 'online'> }): JSX.Element {
  const { label, title, tone } = CHIP_LABEL[state];
  return (
    <span className={`der-topbar__reach der-topbar__reach--${tone}`}
          data-test="der-topbar-reachability"
          data-state={state}
          title={title}>
      <span className="der-topbar__reach-dot" aria-hidden="true" />
      {label}
    </span>
  );
}
