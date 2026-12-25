import { afterEach, beforeEach, describe, it, expect, vi } from 'vitest';
import { render, screen, waitFor, fireEvent, cleanup } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

import { MergePolicyScreen, type MergePolicyRow } from './MergePolicy';

/** ADR-0042 Phase E -- the admin UI screen lists policies, lets the
 *  operator pick a new class inline, and PUTs the change. */

function mockRows(): MergePolicyRow[] {
  return [
    {
      entityType: 'EVENT',
      mergeClass: 'MANUAL',
      appliesFilter: {},
      updatedAt: new Date(Date.now() - 60_000).toISOString(),
      updatedBy: null,
    },
    {
      entityType: 'AGGREGATE_DATA_VALUE',
      mergeClass: 'COMMUTATIVE',
      appliesFilter: { valueType: ['INTEGER'] },
      updatedAt: new Date(Date.now() - 300_000).toISOString(),
      updatedBy: '00000000-0000-0000-0000-000000000001',
    },
  ];
}

function withRouter(node: React.ReactNode): JSX.Element {
  return <MemoryRouter>{node}</MemoryRouter>;
}

describe('MergePolicyScreen', () => {
  const fetchMock = vi.fn();

  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    cleanup();
  });

  it('renders the policy rows after a successful GET', async () => {
    fetchMock.mockResolvedValueOnce({ ok: true, json: async () => mockRows() });
    render(withRouter(<MergePolicyScreen />));

    await waitFor(() => expect(screen.getByTestId('merge-policy-table')).toBeTruthy());
    expect(screen.getByTestId('merge-policy-row-EVENT')).toBeTruthy();
    expect(screen.getByTestId('merge-policy-row-AGGREGATE_DATA_VALUE')).toBeTruthy();
  });

  it('issues a PUT with the chosen class when Save is clicked', async () => {
    fetchMock
      .mockResolvedValueOnce({ ok: true, json: async () => mockRows() })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          entityType: 'EVENT',
          mergeClass: 'LWW',
          appliesFilter: {},
          updatedAt: new Date().toISOString(),
          updatedBy: null,
        }),
      });
    render(withRouter(<MergePolicyScreen />));
    await waitFor(() => expect(screen.getByTestId('merge-policy-row-EVENT')).toBeTruthy());

    const select = screen.getByTestId('merge-policy-class-EVENT') as HTMLSelectElement;
    fireEvent.change(select, { target: { value: 'LWW' } });
    fireEvent.click(screen.getByTestId('merge-policy-save-EVENT'));

    await waitFor(() => {
      const put = fetchMock.mock.calls.find(
        (c) => String(c[0]).includes('/merge-policy/EVENT')
            && (c[1] as RequestInit).method === 'PUT');
      expect(put, 'PUT must have fired').toBeDefined();
      const body = JSON.parse((put![1] as RequestInit).body as string);
      expect(body).toEqual({ mergeClass: 'LWW' });
    });
  });

  it('shows the error block when the initial GET fails', async () => {
    fetchMock.mockResolvedValueOnce({ ok: false, status: 500 });
    render(withRouter(<MergePolicyScreen />));
    await waitFor(() => expect(screen.getByTestId('merge-policy-error')).toBeTruthy());
  });

  it('disables Save when the selected class matches the current class', async () => {
    fetchMock.mockResolvedValueOnce({ ok: true, json: async () => mockRows() });
    render(withRouter(<MergePolicyScreen />));
    await waitFor(() => expect(screen.getByTestId('merge-policy-row-EVENT')).toBeTruthy());
    const save = screen.getByTestId('merge-policy-save-EVENT') as HTMLButtonElement;
    expect(save.disabled).toBe(true);
  });
});
