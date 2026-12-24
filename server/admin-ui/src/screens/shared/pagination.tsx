import { useState } from 'react';

/**
 * Pagination primitives used across admin-ui tables.
 *
 * - `usePaged<T>`  -- client-side slice of a fully-loaded array.
 *                     Pair with `<TablePager {...paged.pagerProps} />`.
 * - `TablePager`   -- Shared control for server-pager-backed tables
 *                     (page, pageSize, total, pageCount).
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */

export function usePaged<T>(rows: ReadonlyArray<T>, defaultPageSize = 50): {
  rows: ReadonlyArray<T>;
  page: number;
  pageSize: number;
  pageCount: number;
  total: number;
  pagerProps: {
    page: number; pageSize: number; pageCount: number; total: number;
    onPage: (p: number) => void; onPageSize: (n: number) => void;
  };
} {
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(defaultPageSize);
  const total = rows.length;
  const pageCount = Math.max(1, Math.ceil(total / pageSize));
  // Clamp page when the data shrinks (filter/search) so we don't
  // get stuck on an empty page past the end.
  const safePage = Math.min(page, pageCount);
  const from = (safePage - 1) * pageSize;
  const paged = rows.slice(from, from + pageSize);
  return {
    rows: paged, page: safePage, pageSize, pageCount, total,
    pagerProps: {
      page: safePage, pageSize, pageCount, total,
      onPage: setPage,
      onPageSize: (n: number) => { setPageSize(n); setPage(1); },
    },
  };
}

export function TablePager({ page, pageCount, pageSize, total, onPage, onPageSize }: {
  page: number; pageCount: number; pageSize: number; total: number;
  onPage: (p: number) => void; onPageSize?: (n: number) => void;
}): JSX.Element | null {
  if (total === 0) return null;
  const from = (page - 1) * pageSize + 1;
  const to = Math.min(page * pageSize, total);
  return (
    <div className="ea-table-footer" data-test="table-pager">
      <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
        <span className="ea-text-muted ea-text-sm">
          {from.toLocaleString()}-{to.toLocaleString()} of {total.toLocaleString()}
        </span>
        {onPageSize && (
          <label style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 'var(--fs-sm)' }}>
            <span className="ea-text-muted">Rows:</span>
            <select className="ea-input" style={{ height: 34, minHeight: 34, padding: '4px 10px', fontSize: 'var(--fs-sm)', width: 'auto' }}
                    value={pageSize}
                    onChange={(e) => onPageSize(Number(e.target.value))}
                    data-test="pager-size">
              {[25, 50, 100, 200].map((n) => <option key={n} value={n}>{n}</option>)}
            </select>
          </label>
        )}
      </div>
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
        <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                disabled={page <= 1}
                data-test="pager-first"
                aria-label="Go to first page"
                onClick={() => onPage(1)}>« First</button>
        <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                disabled={page <= 1}
                data-test="pager-prev"
                aria-label={`Go to page ${Math.max(1, page - 1)} of ${pageCount}`}
                onClick={() => onPage(page - 1)}>‹ Prev</button>
        <span style={{ fontSize: 'var(--fs-sm)', padding: '0 8px' }}
              aria-live="polite">
          Page {page} of {pageCount}
        </span>
        <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                disabled={page >= pageCount}
                data-test="pager-next"
                aria-label={`Go to page ${Math.min(pageCount, page + 1)} of ${pageCount}`}
                onClick={() => onPage(page + 1)}>Next ›</button>
        <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                disabled={page >= pageCount}
                data-test="pager-last"
                aria-label={`Go to last page (${pageCount})`}
                onClick={() => onPage(pageCount)}>Last »</button>
      </div>
    </div>
  );
}
