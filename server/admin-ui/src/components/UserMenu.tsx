import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';

/**
 * Topbar user avatar and profile menu — styled cleanly via CSS classes
 * (`.ea-user-menu*`) rather than inline style blocks.
 */
export function UserMenu(): JSX.Element | null {
  const { state, signOut } = useAuth();
  const [open, setOpen] = useState<boolean>(false);
  const rootRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!open) return undefined;
    const onDocClick = (e: MouseEvent): void => {
      if (!rootRef.current) return;
      if (!rootRef.current.contains(e.target as Node)) {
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

  const handleSignOut = useCallback(async (): Promise<void> => {
    try { await signOut(); }
    catch { /* no-op */ }
    finally { setOpen(false); }
  }, [signOut]);

  if (state.status !== 'AUTHENTICATED') return null;
  const user = state.user;
  const name = user.displayName ?? user.username;
  const roles = (user.roles ?? []).join(' · ');

  return (
    <div className="ea-user-menu" ref={rootRef} data-test="user-menu">
      <button
        type="button"
        className="ea-user-menu__trigger"
        data-test="user-menu-trigger"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
        title={name}
      >
        <span className="ea-user-avatar" aria-hidden="true">
          {initials(name)}
        </span>
        <svg className="ea-user-menu__caret" viewBox="0 0 24 24" width={12} height={12}
             fill="none" stroke="currentColor" strokeWidth="2"
             strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M6 9l6 6 6-6" />
        </svg>
      </button>

      {open && (
        <div role="menu" className="ea-user-menu__pop" data-test="user-menu-pop">
          <div className="ea-user-menu__head">
            <div className="ea-user-menu__name">{name}</div>
            <div className="ea-user-menu__meta">
              {user.username}
              {roles ? ` · ${roles}` : ''}
            </div>
          </div>
          <Link
            to={`/provisioning/users/${encodeURIComponent(user.userId)}`}
            role="menuitem"
            className="ea-user-menu__item"
            data-test="user-menu-profile"
            onClick={() => setOpen(false)}
          >
            <svg viewBox="0 0 24 24" width={14} height={14}
                 fill="none" stroke="currentColor" strokeWidth="1.75"
                 strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="8" r="4" />
              <path d="M4 21c0-4.4 3.6-8 8-8s8 3.6 8 8" />
            </svg>
            <span>My profile</span>
          </Link>
          <Link
            to="/settings"
            role="menuitem"
            className="ea-user-menu__item"
            data-test="user-menu-settings"
            onClick={() => setOpen(false)}
          >
            <svg viewBox="0 0 24 24" width={14} height={14}
                 fill="none" stroke="currentColor" strokeWidth="1.75"
                 strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="3" />
              <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.6 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.6a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09A1.65 1.65 0 0 0 15 4.6a1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
            </svg>
            <span>Settings</span>
          </Link>
          <button
            type="button"
            role="menuitem"
            className="ea-user-menu__item ea-user-menu__item--danger"
            data-test="user-menu-signout"
            onClick={() => { void handleSignOut(); }}
          >
            <svg viewBox="0 0 24 24" width={14} height={14}
                 fill="none" stroke="currentColor" strokeWidth="1.75"
                 strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
              <polyline points="16 17 21 12 16 7" />
              <line x1="21" y1="12" x2="9" y2="12" />
            </svg>
            <span>Sign out</span>
          </button>
        </div>
      )}
    </div>
  );
}

function initials(name: string): string {
  const parts = (name ?? '').trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '·';
  if (parts.length === 1) return parts[0]!.slice(0, 2).toUpperCase();
  return (parts[0]![0]! + parts[parts.length - 1]![0]!).toUpperCase();
}
