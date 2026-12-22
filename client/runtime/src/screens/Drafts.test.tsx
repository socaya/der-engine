import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Drafts } from './Drafts';
import { renderWithProviders } from '../test/renderWithProviders';

afterEach(() => vi.restoreAllMocks());

function api(drafts: Array<{ draftId: string; kind: string; title: string; updatedAt: string }>) {
  return {
    listDrafts: vi.fn().mockResolvedValue({
      drafts: drafts.map((d) => ({ ...d, payload: {} })),
    }),
    deleteDraft: vi.fn().mockResolvedValue(undefined),
  };
}

describe('Drafts', () => {
  it('renders the empty state when there are no drafts', async () => {
    renderWithProviders(<Drafts api={api([]) as never} />);
    await waitFor(() => expect(screen.getByTestId('drafts-empty'))
      .toBeInTheDocument());
  });

  it('renders a row per draft with a kind-specific Resume link', async () => {
    renderWithProviders(<Drafts api={api([
      { draftId: 'd-agg', kind: 'aggregate',
        title: 'HIV monthly draft', updatedAt: '2026-11-01T10:00:00Z' },
      { draftId: 'd-trk', kind: 'tracker',
        title: 'ANC enrolment draft', updatedAt: '2026-11-02T10:00:00Z' },
    ]) as never} />);
    await waitFor(() => expect(screen.getByTestId('draft-title-d-agg'))
      .toBeInTheDocument());
    expect(screen.getByTestId('draft-resume-d-agg'))
      .toHaveAttribute('href', '/apps/data-entry?draftId=d-agg');
    expect(screen.getByTestId('draft-resume-d-trk'))
      .toHaveAttribute('href', '/apps/capture?draftId=d-trk');
  });

  it('Discard button invokes deleteDraft and reloads', async () => {
    const stub = api([{ draftId: 'd-1', kind: 'aggregate',
      title: 'Old draft', updatedAt: '2026-11-01T10:00:00Z' }]);
    renderWithProviders(<Drafts api={stub as never} />);
    await waitFor(() => expect(screen.getByTestId('draft-delete-d-1'))
      .toBeInTheDocument());
    await userEvent.click(screen.getByTestId('draft-delete-d-1'));
    await waitFor(() => expect(stub.deleteDraft).toHaveBeenCalledWith('d-1'));
    /* reload fires on success — listDrafts called twice (mount + reload). */
    expect(stub.listDrafts.mock.calls.length).toBeGreaterThanOrEqual(2);
  });
});
