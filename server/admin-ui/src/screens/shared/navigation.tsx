
import { Link } from 'react-router-dom';

/**
 * Navigation primitives -- BackLink, ScopedFilterChip, Breadcrumbs.
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */

/** Back-link rendered above a details page title. */
export function BackLink({ to, label }: { to: string; label: string }): JSX.Element {
  return (
    <Link to={to}
          style={{
            display: 'inline-flex', alignItems: 'center', gap: 6,
            fontSize: 'var(--fs-sm)', color: 'var(--der-ink-500)',
            marginBottom: 8, textDecoration: 'none',
          }}>
      ← {label}
    </Link>
  );
}

/** §2.3.80 R-B/2 + R-B/3 — a persistent chip rendered under the
 *  SyncStatusBar when a list screen (Sync Data, Sync Attention,
 *  Drafts) is reached via a cross-module filter URL
 *  (`?workflowRunId=…`). Shows the originating context, offers a
 *  one-click return to the originating page, and a Clear button
 *  to drop the filter. The chip is purely a UX surface for now —
 *  server-side filter columns land with R-A-data; until then we
 *  render a quiet "data-driven filter pending" note so admins
 *  know the destination list isn't yet narrowed. */
export function ScopedFilterChip(
  { label, openTo, openLabel, onClear, hint }:
    { label: string;
      openTo: string;
      openLabel: string;
      onClear(): void;
      hint?: string }
): JSX.Element {
  return (
    <div className="ea-scope-chip"
         role="status"
         data-test="scoped-filter-chip"
         style={{
           display: 'flex', alignItems: 'center', flexWrap: 'wrap',
           gap: 10, marginBottom: 12, padding: '10px 14px',
           border: '1px solid var(--der-primary-ink, #0b3d70)',
           background: 'var(--der-primary-wash, #f0f6fd)',
           borderRadius: 'var(--r-md, 8px)', fontSize: 'var(--fs-sm)',
           color: 'var(--der-ink-900)',
         }}>
      <span style={{ fontWeight: 600 }}>Scope:</span>
      <span>{label}</span>
      <Link to={openTo}
            className="ea-btn ea-btn--ghost ea-btn--sm"
            style={{ marginLeft: 'auto' }}>
        {openLabel}
      </Link>
      <button type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              data-test="scoped-filter-clear"
              onClick={onClear}>
        Clear
      </button>
      {hint && (
        <div style={{ flexBasis: '100%', color: 'var(--der-ink-500)',
                        fontSize: 'var(--fs-xs)', marginTop: 2 }}>
          {hint}
        </div>
      )}
    </div>
  );
}

export interface BreadcrumbItem {
  readonly label: string;
  /** Omit on the current (last) page item. Non-last items without `to`
   *  render as muted labels (useful for grouping concepts that aren't
   *  routes, e.g. "Monitoring" when there's no `/monitoring` route). */
  readonly to?: string;
}

/** Breadcrumb trail rendered above a detail page's status bar. §2.3.79
 *  — introduced to give drill-down pages (/workflows/monitoring/runs/*,
 *  /sync/history/*, /devices/*) explicit section context so a user
 *  arriving via a direct URL can navigate without guessing. */
export function Breadcrumbs(
  { items, testId }: { items: ReadonlyArray<BreadcrumbItem>; testId?: string }
): JSX.Element {
  return (
    <nav aria-label="Breadcrumb"
         data-test={testId}
         className="ea-breadcrumbs"
         style={{
           display: 'flex', alignItems: 'center', flexWrap: 'wrap',
           gap: 6, marginBottom: 8, fontSize: 'var(--fs-sm)',
           color: 'var(--der-ink-500)',
         }}>
      {items.map((item, i) => {
        const last = i === items.length - 1;
        return (
          <span key={`${item.label}-${i}`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
            {item.to && !last ? (
              <Link to={item.to}
                    style={{ color: 'var(--der-ink-500)', textDecoration: 'none' }}>
                {item.label}
              </Link>
            ) : (
              <span style={{
                      color: last ? 'var(--der-ink-900)' : undefined,
                      fontWeight: last ? 500 : undefined,
                    }}>
                {item.label}
              </span>
            )}
            {!last && <span aria-hidden="true" style={{ opacity: 0.5 }}>›</span>}
          </span>
        );
      })}
    </nav>
  );
}

