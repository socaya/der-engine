import { useCallback, useEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type MouseEvent as ReactMouseEvent, type CSSProperties } from 'react';
import { Link } from 'react-router-dom';

/**
 * RowMenu + RelatedMenu -- cross-screen row / header dropdowns.
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */

export interface RowMenuItem {
  readonly label: string;
  readonly onSelect?: () => void;
  readonly to?: string;        // Link navigation instead of callback.
  readonly danger?: boolean;   // Red tone (destructive actions).
  readonly disabled?: boolean;
  /** Optional `data-test` attribute on the rendered menuitem — lets
   *  existing per-item test probes (e.g. `snapshot-row-9-retire`)
   *  keep matching once the inline button is folded into a RowMenu. */
  readonly dataTest?: string;
}

/** §2.3.107 R-AB — labelled "Related" dropdown used in screen
 *  headers to disclose cross-module navigation. Operators should
 *  never jump to another module via a hidden primary button; this
 *  component makes every cross-module jump explicit + labelled.
 *
 *  Styling matches RowMenu (same {@code <details>} pattern) but with
 *  a visible pill button instead of a {@code ⋮} kebab.
 *
 *  Each item may carry a {@code module} label — shown as a dim prefix
 *  in the dropdown ({@code "Sync › Settings"}) so the operator sees
 *  which module they're about to enter. */
export interface RelatedMenuItem {
  readonly label: string;
  readonly to: string;
  readonly module?: string;    // 'Sync' | 'Workflows' | 'Access' | ...
  readonly disabled?: boolean;
}

export function RelatedMenu(
  { items, label = 'Related', dataTest }:
    { items: ReadonlyArray<RelatedMenuItem>;
      label?: string;
      dataTest?: string }
): JSX.Element {
  const stop = (e: ReactMouseEvent): void => { e.stopPropagation(); };
  return (
    <details className="ea-related-menu"
             onClick={stop}
             data-test={dataTest ?? 'related-menu'}
             style={{ position: 'relative', display: 'inline-block' }}>
      <summary
        aria-label={label}
        className="ea-btn ea-btn--ghost ea-btn--sm"
        style={{
          listStyle: 'none', cursor: 'pointer', userSelect: 'none',
          display: 'inline-flex', alignItems: 'center', gap: 6,
        }}>
        <span>{label}</span>
        <span aria-hidden="true" style={{ fontSize: 12 }}>▾</span>
      </summary>
      <div role="menu"
           style={{
             position: 'absolute', right: 0, top: 'calc(100% + 4px)',
             zIndex: 50, minWidth: 250,
             background: 'var(--der-surface, #fff)',
             border: '1px solid var(--der-border)',
             borderRadius: 'var(--r-md, 8px)',
             boxShadow: 'var(--el-2)',
             padding: 6,
           }}>
        {items.map((it, i) => {
          const style: CSSProperties = {
            display: 'flex', alignItems: 'baseline', gap: 6,
            width: '100%', textAlign: 'left',
            padding: '9px 12px',
            background: 'none', border: 'none',
            fontSize: 'var(--fs-sm)',
            cursor: it.disabled ? 'not-allowed' : 'pointer',
            color: it.disabled ? 'var(--der-ink-300)'
                 : 'var(--der-ink-900)',
            textDecoration: 'none',
            borderRadius: 'var(--r-xs, 4px)',
          };
          const content = (
            <>
              {it.module && (
                <span style={{ color: 'var(--der-ink-500)', fontSize: 'var(--fs-xs)' }}>
                  {it.module} ›
                </span>
              )}
              <span>{it.label}</span>
            </>
          );
          // §2.3.112 R-AI — every cross-module Link rendered by this
          // menu carries data-cross-module so the regression guard
          // in scripts/lint/check_cross_module.sh can distinguish
          // disclosed jumps from hidden ones.
          return it.disabled
            ? <span key={i} role="menuitem" style={style} aria-disabled="true">{content}</span>
            : <Link key={i} to={it.to} role="menuitem" style={style}
                     data-cross-module={it.module ?? 'unspecified'}>{content}</Link>;
        })}
      </div>
    </details>
  );
}

/** Per-row context menu, kebab-anchored.  Fully keyboard accessible:
 *
 *    Enter / Space on kebab   → open menu, focus first enabled item
 *    ArrowDown / ArrowUp      → roving focus between enabled items
 *    Home / End               → jump to first / last enabled item
 *    Escape                   → close menu, return focus to kebab
 *    Tab / Shift-Tab          → close menu, continue natural tab flow
 *    Click outside            → close menu
 *
 *  Uses native `<details>` so form-level Enter still works, then
 *  layers the ARIA + roving-focus behavior on top.
 */
export function RowMenu({ items, label = 'Actions' }: {
  items: ReadonlyArray<RowMenuItem>;
  label?: string;
}): JSX.Element {
  const detailsRef = useRef<HTMLDetailsElement | null>(null);
  const summaryRef = useRef<HTMLElement | null>(null);
  const itemRefs = useRef<Array<HTMLElement | null>>([]);
  const [open, setOpen] = useState(false);
  /* Panel uses `position: fixed` with coordinates computed from the
   * kebab's bounding rect. `fixed` escapes `overflow:hidden` on any
   * ancestor (including the `.ea-table--nowrap td { overflow:hidden }`
   * that was clipping the old `position:absolute` panel). Rendering
   * the panel inline (not a portal) keeps `within(cell).findByRole`
   * test queries working unchanged. */
  const [panelXY, setPanelXY] = useState<{ top: number; left: number } | null>(null);
  function computePanelXY(): void {
    const sum = summaryRef.current;
    if (!sum) { setPanelXY(null); return; }
    const r = sum.getBoundingClientRect();
    const PANEL_MIN_W = 200;
    setPanelXY({
      /* right-align the panel to the kebab's right edge,
       * then drop below with 4 px breathing room. */
      top:  r.bottom + 4,          /* fixed → viewport coords */
      left: r.right  - PANEL_MIN_W,
    });
  }

  // Keep local open state in sync with the native <details> element so
  // aria-expanded + outside-click handlers see fresh state.
  useEffect(() => {
    const el = detailsRef.current;
    if (!el) return;
    const sync = (): void => {
      setOpen(el.open);
      if (el.open) computePanelXY();
    };
    el.addEventListener('toggle', sync);
    return () => el.removeEventListener('toggle', sync);
  }, []);
  /* Re-measure on resize / scroll while open so the portal panel
   * tracks the kebab if the layout shifts. */
  useEffect(() => {
    if (!open) return;
    const onReflow = (): void => computePanelXY();
    window.addEventListener('scroll', onReflow, true);
    window.addEventListener('resize', onReflow);
    return () => {
      window.removeEventListener('scroll', onReflow, true);
      window.removeEventListener('resize', onReflow);
    };
  }, [open]);

  const close = useCallback((returnFocus: boolean): void => {
    const el = detailsRef.current;
    if (!el) return;
    el.open = false;
    setOpen(false);
    if (returnFocus) summaryRef.current?.focus();
  }, []);

  // Outside-click-to-close: only while open.
  useEffect(() => {
    if (!open) return;
    const onDocClick = (ev: MouseEvent): void => {
      const el = detailsRef.current;
      if (el && ev.target instanceof Node && !el.contains(ev.target)) {
        close(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [open, close]);

  // When the menu opens, move focus to the first enabled item.
  useEffect(() => {
    if (!open) return;
    const firstEnabled = itemRefs.current.find((el, i) =>
      el != null && !items[i]?.disabled);
    firstEnabled?.focus();
  }, [open, items]);

  function moveFocus(from: number, direction: 1 | -1 | 'first' | 'last'): void {
    const enabledIdx = items
      .map((it, i) => (it.disabled ? -1 : i))
      .filter((i) => i >= 0);
    if (enabledIdx.length === 0) return;
    let targetIdx: number;
    if (direction === 'first') {
      targetIdx = enabledIdx[0];
    } else if (direction === 'last') {
      targetIdx = enabledIdx[enabledIdx.length - 1];
    } else {
      const pos = enabledIdx.indexOf(from);
      const next = pos < 0
        ? (direction === 1 ? enabledIdx[0] : enabledIdx[enabledIdx.length - 1])
        : enabledIdx[(pos + direction + enabledIdx.length) % enabledIdx.length];
      targetIdx = next;
    }
    itemRefs.current[targetIdx]?.focus();
  }

  function onItemKeyDown(i: number, e: ReactKeyboardEvent): void {
    if (e.key === 'Escape') {
      e.preventDefault(); e.stopPropagation();
      close(true);
    } else if (e.key === 'ArrowDown') {
      e.preventDefault();
      moveFocus(i, 1);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      moveFocus(i, -1);
    } else if (e.key === 'Home') {
      e.preventDefault();
      moveFocus(i, 'first');
    } else if (e.key === 'End') {
      e.preventDefault();
      moveFocus(i, 'last');
    } else if (e.key === 'Tab') {
      // Let Tab/Shift-Tab leave the menu, but close it so focus
      // doesn't land on a hidden item on the next render cycle.
      close(false);
    }
  }

  // Stop the row-click handler from firing when the operator clicks
  // inside the menu or on the kebab.
  const stop = (e: ReactMouseEvent): void => { e.stopPropagation(); };

  // Unique id so aria-controls on the summary can point at the menu.
  const menuId = useRef(`ea-row-menu-${Math.random().toString(36).slice(2, 8)}`);

  return (
    <details className="ea-row-menu"
             ref={detailsRef}
             onClick={stop}
             style={{ position: 'relative', display: 'inline-block' }}>
      <summary
        ref={summaryRef as unknown as React.Ref<HTMLElement>}
        aria-label={label}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={menuId.current}
        onKeyDown={(e) => {
          if (e.key === 'Escape' && open) {
            e.preventDefault();
            close(true);
          }
        }}
        style={{
          listStyle: 'none', cursor: 'pointer', userSelect: 'none',
          width: 24, height: 24, borderRadius: 4,
          display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
          color: 'var(--der-ink-500)',
          border: '1px solid var(--der-border-subtle)',
          background: 'white', fontSize: 16, lineHeight: 1,
        }}>
        ⋮
      </summary>
      <div role="menu"
           id={menuId.current}
           onClick={stop}
           hidden={!open}
           style={{
             position: 'fixed',
             top:  panelXY?.top  ?? 0,
             left: panelXY?.left ?? 0,
             zIndex: 2000, minWidth: 200,
             background: 'white',
             border: '1px solid var(--der-border, #d4dae2)',
             boxShadow: '0 4px 14px rgba(15, 28, 46, 0.14)',
             padding: 4,
           }}>
        {items.map((it, i) => {
          const style: CSSProperties = {
            display: 'block', width: '100%', textAlign: 'left',
            padding: '7px 12px',
            background: 'none', border: 'none',
            fontSize: 13, cursor: it.disabled ? 'not-allowed' : 'pointer',
            color: it.disabled ? 'var(--der-ink-300)'
                 : it.danger ? 'var(--der-danger-ink)'
                 : 'var(--der-ink-900)',
            textDecoration: 'none',
          };
          const setItemRef = (el: HTMLElement | null): void => {
            itemRefs.current[i] = el;
          };
          const commonAriaProps = {
            role: 'menuitem' as const,
            tabIndex: -1,
            onKeyDown: (e: ReactKeyboardEvent) => onItemKeyDown(i, e),
          };
          if (it.to) {
            return (
              <Link key={i} to={it.to} style={style}
                    ref={setItemRef as React.Ref<HTMLAnchorElement>}
                    onClick={() => close(false)}
                    data-test={it.dataTest}
                    {...commonAriaProps}>
                {it.label}
              </Link>
            );
          }
          return (
            <button key={i} type="button" style={style}
                    ref={setItemRef as React.Ref<HTMLButtonElement>}
                    disabled={it.disabled}
                    aria-disabled={it.disabled}
                    data-test={it.dataTest}
                    {...commonAriaProps}
                    onClick={(e) => {
                      e.stopPropagation();
                      close(false);
                      it.onSelect?.();
                    }}>
              {it.label}
            </button>
          );
        })}
      </div>
    </details>
  );
}

