import { render, screen } from '@testing-library/react';
import { MemoryRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { describe, expect, it } from 'vitest';

/** The ForwardToApp helper in App.tsx is a Navigate wrapper that
 *  appends location.search to the target. This test file exercises
 *  the same pattern in isolation so we can assert query-preservation
 *  without booting the full App (AuthProvider + router + shell).
 *  App.tsx itself inlines the component so the redirect logic lives
 *  next to the routes it serves. */
function ForwardToApp({ to }: { to: string }): JSX.Element {
  const { search } = useLocation();
  return <Navigate to={`${to}${search}`} replace />;
}

function Landing(): JSX.Element {
  const { search } = useLocation();
  return <div data-test="landing">{search}</div>;
}

function renderAt(path: string): void {
  render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/aggregate/entry" element={<ForwardToApp to="/apps/data-entry" />} />
        <Route path="/apps/data-entry" element={<Landing />} />
      </Routes>
    </MemoryRouter>,
  );
}

describe('ForwardToApp', () => {
  it('forwards a ?dataSet= query param from /aggregate/entry to /apps/data-entry', () => {
    renderAt('/aggregate/entry?dataSet=ds-1');
    expect(screen.getByTestId('landing')).toHaveTextContent('?dataSet=ds-1');
  });

  it('forwards multiple query params unchanged', () => {
    renderAt('/aggregate/entry?dataSet=ds-1&period=2026Q1&orgUnit=OU-A');
    expect(screen.getByTestId('landing'))
      .toHaveTextContent('?dataSet=ds-1&period=2026Q1&orgUnit=OU-A');
  });

  it('is a no-op when the source URL has no search string', () => {
    renderAt('/aggregate/entry');
    expect(screen.getByTestId('landing').textContent).toBe('');
  });
});
