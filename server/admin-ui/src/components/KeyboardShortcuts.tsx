import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useFocusTrap } from './useFocusTrap';

/**
 * Global keyboard shortcuts aligned to canonical routes.
 *   ⌘K / Ctrl+K → Quick jump command palette
 *   g + h       → Overview
 *   g + l       → Local Data
 *   g + w       → Workflows
 *   g + j       → Sync History
 *   g + c       → Needs Review (Conflicts)
 *   g + d       → Devices
 *   g + n       → Network & Wi-Fi
 *   g + m       → Metadata
 *   g + o       → Compatibility
 *   g + a       → Apps
 *   g + b       → Backups
 *   g + u       → Users & Roles
 *   g + s       → Settings
 *   /           → Focus the first search input on the page
 *   ?           → Open / close this help modal
 */

const G_MAP: Record<string, string> = {
  h: '/',
  l: '/data',
  w: '/workflows',
  j: '/sync/history',
  c: '/conflicts',
  m: '/dhis2/metadata',
  d: '/devices',
  n: '/network',
  a: '/apps',
  b: '/backup',
  u: '/provisioning/users',
  s: '/settings',
  o: '/dhis2/compat',
};

function isTyping(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  const tag = target.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
  return target.isContentEditable;
}

export function KeyboardShortcuts(): JSX.Element {
  const navigate = useNavigate();
  const [showHelp, setShowHelp] = useState(false);
  const [gPending, setGPending] = useState(false);
  const modalRef = useFocusTrap<HTMLDivElement>({
    active: showHelp,
    onClose: () => setShowHelp(false),
  });

  useEffect(() => {
    function onKey(e: KeyboardEvent): void {
      if (isTyping(e.target)) {
        if (e.key === 'Escape') {
          (e.target as HTMLElement).blur();
        }
        return;
      }
      if (e.key === '?' || (e.shiftKey && e.key === '/')) {
        e.preventDefault();
        setShowHelp((s) => !s);
        return;
      }
      if (e.key === 'Escape') {
        setShowHelp(false);
        setGPending(false);
        return;
      }
      if (e.key === '/') {
        e.preventDefault();
        const search = document.querySelector(
          'input[type="search"], input[type="text"]',
        ) as HTMLInputElement | null;
        search?.focus();
        return;
      }
      if (!gPending && e.key === 'g') {
        setGPending(true);
        setTimeout(() => setGPending(false), 1500);
        return;
      }
      if (gPending && G_MAP[e.key]) {
        navigate(G_MAP[e.key]);
        setGPending(false);
      }
    }
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [gPending, navigate]);

  if (!showHelp) return <></>;

  return (
    <div
      className="ea-help-overlay"
      role="dialog"
      aria-modal="true"
      aria-labelledby="ea-help-title"
      data-test="help-overlay"
      onClick={() => setShowHelp(false)}
    >
      <div
        ref={modalRef}
        className="ea-help-modal"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="ea-help-head">
          <h2 id="ea-help-title">Keyboard shortcuts</h2>
          <button
            type="button"
            onClick={() => setShowHelp(false)}
            aria-label="Close"
            data-test="help-close"
          >
            ✕
          </button>
        </div>
        <dl className="ea-help-dl">
          <dt><kbd>⌘</kbd> <kbd>K</kbd></dt><dd>Quick jump to any screen or setting</dd>
          <dt><kbd>?</kbd></dt><dd>Open / close this help</dd>
          <dt><kbd>/</kbd></dt><dd>Focus the first search field on the page</dd>
          <dt><kbd>Esc</kbd></dt><dd>Dismiss modals or blur the active input</dd>
          <dt><kbd>g</kbd> <kbd>h</kbd></dt><dd>Overview</dd>
          <dt><kbd>g</kbd> <kbd>l</kbd></dt><dd>Local Data</dd>
          <dt><kbd>g</kbd> <kbd>w</kbd></dt><dd>Workflows</dd>
          <dt><kbd>g</kbd> <kbd>j</kbd></dt><dd>Sync History</dd>
          <dt><kbd>g</kbd> <kbd>c</kbd></dt><dd>Needs Review (Conflicts)</dd>
          <dt><kbd>g</kbd> <kbd>d</kbd></dt><dd>Devices</dd>
          <dt><kbd>g</kbd> <kbd>n</kbd></dt><dd>Network &amp; Wi-Fi</dd>
          <dt><kbd>g</kbd> <kbd>m</kbd></dt><dd>Central DHIS2 Metadata</dd>
          <dt><kbd>g</kbd> <kbd>o</kbd></dt><dd>DHIS2 Compatibility</dd>
          <dt><kbd>g</kbd> <kbd>a</kbd></dt><dd>Apps</dd>
          <dt><kbd>g</kbd> <kbd>b</kbd></dt><dd>Backups</dd>
          <dt><kbd>g</kbd> <kbd>u</kbd></dt><dd>Users &amp; Roles</dd>
          <dt><kbd>g</kbd> <kbd>s</kbd></dt><dd>Settings</dd>
        </dl>
      </div>
    </div>
  );
}
