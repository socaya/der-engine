import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { MODULES } from './modules';
import { useAppCatalogue, type CatalogueApp } from '../apps/catalogue';

export interface DerAppLauncherProps {
  readonly open: boolean;
  readonly onClose: () => void;
}

type LauncherGroupId = 'modules' | 'der-apps' | 'dhis2-apps';

interface Tile {
  readonly id: string;
  readonly to: string;
  readonly label: string;
  readonly testId: string;
  readonly iconPath?: string;
  readonly iconRects?: boolean;
  readonly iconImageUrl?: string | null;
  readonly group: LauncherGroupId;
}

interface TileGroup {
  readonly id: LauncherGroupId;
  readonly label: string;
  readonly tiles: readonly Tile[];
}

function LauncherTileIcon({ tile }: { readonly tile: Tile }): JSX.Element {
  const [imgFailed, setImgFailed] = useState(false);

  useEffect(() => {
    setImgFailed(false);
  }, [tile.iconImageUrl]);

  if (tile.iconImageUrl && !imgFailed) {
    return (
      <img
        src={tile.iconImageUrl}
        alt=""
        className="der-launcher__tile-img"
        onError={() => setImgFailed(true)}
      />
    );
  }
  return (
    <svg viewBox="0 0 24 24">
      {tile.iconRects ? (
        <>
          <rect x="4" y="4" width="7" height="7" />
          <rect x="13" y="4" width="7" height="7" />
          <rect x="4" y="13" width="7" height="7" />
          <rect x="13" y="13" width="7" height="7" />
        </>
      ) : (
        <path d={tile.iconPath} />
      )}
    </svg>
  );
}

/**
 * ADR-0037 C-UI-2/5a — App launcher.
 *
 * Groups entries into three distinct sections so operators can immediately
 * tell workspace tools, DER-native offline apps, and installed DHIS2 apps
 * apart:
 *   1. DER Modules   — Synchronisation, Data, Peers, DER Storage
 *   2. DER Apps      — DER-native ESM apps (Workflow Capture, Capture, Data Entry, Analytics)
 *   3. DHIS2 Apps    — Installed DHIS2 core & custom apps (Dashboard, Data Visualizer, etc.)
 */
export function DerAppLauncher(
  { open, onClose }: DerAppLauncherProps,
): JSX.Element | null {
  const gridRef = useRef<HTMLDivElement>(null);
  const filterRef = useRef<HTMLInputElement>(null);
  const [filter, setFilter] = useState('');
  const { apps } = useAppCatalogue(open);

  const tiles: Tile[] = useMemo(() => {
    const mods: Tile[] = MODULES.map((m) => ({
      id: `mod-${m.id}`,
      to: m.to,
      label: m.label,
      testId: m.testId,
      iconPath: m.icon,
      group: 'modules',
    }));

    const derKeys = new Set(
      apps.filter((a) => a.hostKind === 'DER_ESM').map((a) => a.appKey),
    );

    // Workflows operate transparently as DER's policy & handover control plane
    // surfaced via the Topbar Handover Queue — hide the retired standalone
    // `workflow-capture` runner from the launcher grid.
    const derApps: Tile[] = apps
      .filter((a: CatalogueApp) => a.hostKind === 'DER_ESM' && a.appKey !== 'workflow-capture')
      .map((a: CatalogueApp) => ({
        id: `der-app-${a.appKey}`,
        to: `/apps/${a.appKey}`,
        label: a.displayName,
        testId: `der-launcher-app-${a.appKey}`,
        iconRects: true,
        iconImageUrl: a.iconUrl,
        group: 'der-apps',
      }));

    const dhis2Apps: Tile[] = apps
      .filter((a: CatalogueApp) => a.hostKind === 'DHIS2_IFRAME')
      .map((a: CatalogueApp) => {
        const collides = derKeys.has(a.appKey);
        return {
          id: `dhis2-app-${a.appKey}`,
          to: collides ? `/apps/${a.appKey}?host=dhis2` : `/apps/${a.appKey}`,
          label: a.displayName,
          testId: collides
            ? `der-launcher-dhis2-app-${a.appKey}`
            : `der-launcher-app-${a.appKey}`,
          iconRects: true,
          iconImageUrl: a.iconUrl,
          group: 'dhis2-apps',
        };
      });

    return [...mods, ...derApps, ...dhis2Apps];
  }, [apps]);

  const q = filter.trim().toLowerCase();
  const visible = q === ''
    ? tiles
    : tiles.filter((t) => t.label.toLowerCase().includes(q));

  const groups: readonly TileGroup[] = useMemo(() => [
    {
      id: 'modules',
      label: 'DER Modules',
      tiles: visible.filter((t) => t.group === 'modules'),
    },
    {
      id: 'der-apps',
      label: 'DER Apps',
      tiles: visible.filter((t) => t.group === 'der-apps'),
    },
    {
      id: 'dhis2-apps',
      label: 'DHIS2 Apps',
      tiles: visible.filter((t) => t.group === 'dhis2-apps'),
    },
  ], [visible]);

  useEffect(() => {
    if (open) filterRef.current?.focus();
    if (!open) setFilter('');
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent): void => {
      if (e.key === 'Escape') { e.preventDefault(); onClose(); }
    };
    window.addEventListener('keydown', onKey);
    return () => { window.removeEventListener('keydown', onKey); };
  }, [open, onClose]);

  const onArrow = useCallback((e: React.KeyboardEvent<HTMLDivElement>) => {
    if (!['ArrowRight', 'ArrowLeft', 'ArrowUp', 'ArrowDown'].includes(e.key)) {
      return;
    }
    e.preventDefault();
    /* v8 ignore next 2 — defensive fallback when ref isn't attached yet. */
    const row = Array.from(
      gridRef.current?.querySelectorAll<HTMLAnchorElement>('a.der-launcher__tile')
      ?? [],
    );
    const active = row.findIndex((t) => t === document.activeElement);
    if (active === -1) { row[0]?.focus(); return; }
    const cols = window.innerWidth <= 640 ? 2 : 3;
    let next = active;
    if (e.key === 'ArrowRight') next = Math.min(active + 1, row.length - 1);
    if (e.key === 'ArrowLeft')  next = Math.max(active - 1, 0);
    if (e.key === 'ArrowDown')  next = Math.min(active + cols, row.length - 1);
    if (e.key === 'ArrowUp')    next = Math.max(active - cols, 0);
    row[next]?.focus();
  }, []);

  if (!open) return null;

  return (
    <div className="der-launcher-backdrop"
         data-test="der-launcher-backdrop"
         onClick={(e) => {
           if (e.target === e.currentTarget) onClose();
         }}>
      <div className="der-launcher"
           role="dialog"
           aria-modal="true"
           aria-labelledby="der-launcher-title"
           data-test="der-launcher">
        <h2 id="der-launcher-title" className="der-launcher__visually-hidden">
          App launcher
        </h2>
        <div className="der-launcher__search">
          <input
            ref={filterRef}
            type="search"
            className="der-launcher__filter"
            placeholder="Search apps"
            aria-label="Search apps"
            value={filter}
            data-test="der-launcher-filter"
            onChange={(e) => setFilter(e.target.value)}
          />
          <button type="button"
                  className="der-launcher__close"
                  data-test="der-launcher-close"
                  aria-label="Close launcher"
                  onClick={onClose}>
            ✕
          </button>
        </div>
        <div className="der-launcher__list"
             ref={gridRef}
             onKeyDown={onArrow}
             data-test="der-launcher-list">
          {visible.length === 0 ? (
            <div className="der-launcher__empty"
                 data-test="der-launcher-empty">
              No apps match “{filter}”.
            </div>
          ) : (
            groups.map((g) => g.tiles.length === 0 ? null : (
              <div key={g.id} className="der-launcher__group"
                   data-test={`der-launcher-group-${g.id}`}>
                <h3 className="der-launcher__group-label"
                    style={{
                      margin: '6px 4px 8px',
                      paddingBottom: 4,
                      borderBottom: '1px solid var(--border, #e2e8f0)',
                      fontSize: 11, fontWeight: 600,
                      letterSpacing: 0.5, textTransform: 'uppercase',
                      color: 'var(--ink-muted, #64748b)',
                    }}>
                  {g.label}
                </h3>
                <div className="der-launcher__group-grid"
                     style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
                  {g.tiles.map((t) => (
                    <Link key={t.id}
                          to={t.to}
                          className="der-launcher__tile"
                          data-test={t.testId}
                          onClick={onClose}>
                      <span className="der-launcher__tile-glyph" aria-hidden="true">
                        <LauncherTileIcon tile={t} />
                      </span>
                      <span className="der-launcher__tile-label">{t.label}</span>
                    </Link>
                  ))}
                </div>
              </div>
            ))
          )}
        </div>
      </div>
    </div>
  );
}
