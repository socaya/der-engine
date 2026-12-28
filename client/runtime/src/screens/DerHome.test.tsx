import { screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DerHome } from './DerHome';
import { renderWithProviders } from '../test/renderWithProviders';

function stubApi(overrides: Record<string, unknown> = {}): never {
  return {
    listDrafts: vi.fn().mockResolvedValue({ drafts: [
      { draftId: 'd1', kind: 'aggregate', title: 't', payload: {}, updatedAt: 'x' },
      { draftId: 'd2', kind: 'aggregate', title: 't2', payload: {}, updatedAt: 'x' },
    ] }),
    journalWorkerHealth: vi.fn().mockResolvedValue({
      enabled: true, lastTick: 'x', lastBatchSize: 0,
      backlog: { PENDING: 3, RETRYABLE: 1, CONFLICT_REVIEW: 0, CENTRAL_ACCEPTED: 99 },
    }),
    ...overrides,
  } as never;
}

afterEach(() => vi.restoreAllMocks());

describe('DerHome', () => {
  it('shows the bound OU card when bound', async () => {
    renderWithProviders(<DerHome api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-bound')).toHaveTextContent('Facility A'));
    expect(screen.getByTestId('der-home-bound')).toHaveTextContent('OU-A');
  });

  it('shows "Not bound" when the edge has no OU binding', async () => {
    renderWithProviders(<DerHome api={stubApi()} />, { orgUnitBinding: null });
    await waitFor(() =>
      expect(screen.getByTestId('der-home-bound')).toHaveTextContent('Not bound'));
  });

  it('renders drafts count from listDrafts', async () => {
    renderWithProviders(<DerHome api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-drafts')).toHaveTextContent('2'));
  });

  it('splits attention: CONFLICT_REVIEW stays in the conflicts card, PENDING+RETRYABLE+UNKNOWN go to retrying', async () => {
    /* The default stub returns PENDING:3 + RETRYABLE:1 + CONFLICT_REVIEW:0,
     * so conflicts should be 0 and retrying should be 4. */
    renderWithProviders(<DerHome api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-conflicts')).toHaveTextContent('0'));
    expect(screen.getByTestId('der-home-retrying')).toHaveTextContent('4');
  });

  it('conflicts card picks up CONFLICT_REVIEW only, not retrying', async () => {
    renderWithProviders(<DerHome api={stubApi({
      journalWorkerHealth: vi.fn().mockResolvedValue({
        enabled: true, lastTick: 'x', lastBatchSize: 0,
        backlog: { PENDING: 0, RETRYABLE: 0, CONFLICT_REVIEW: 7, UNKNOWN_OUTCOME: 0 },
      }),
    })} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-conflicts')).toHaveTextContent('7'));
    expect(screen.getByTestId('der-home-retrying')).toHaveTextContent('0');
  });

  it('shows 0 on listDrafts failure', async () => {
    renderWithProviders(<DerHome api={stubApi({
      listDrafts: vi.fn().mockRejectedValue(new Error('boom')),
    })} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-drafts')).toHaveTextContent('0'));
  });

  it('shows 0 on journalWorkerHealth failure', async () => {
    renderWithProviders(<DerHome api={stubApi({
      journalWorkerHealth: vi.fn().mockRejectedValue(new Error('boom')),
    })} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-conflicts')).toHaveTextContent('0'));
    expect(screen.getByTestId('der-home-retrying')).toHaveTextContent('0');
  });

  it('exposes links to drafts / sync-status / offline queue', async () => {
    renderWithProviders(<DerHome api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-drafts-link'))
        .toHaveAttribute('href', '/drafts'));
    expect(screen.getByTestId('der-home-conflicts-link'))
      .toHaveAttribute('href', '/sync/status');
    expect(screen.getByTestId('der-home-retrying-link'))
      .toHaveAttribute('href', '/sync/status');
    expect(screen.getByTestId('der-home-queued-link'))
      .toHaveAttribute('href', '/queue');
  });

  it('renders the primary Start-capture CTAs pointing at the deep-link apps', async () => {
    renderWithProviders(<DerHome api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('der-home-cta-capture'))
        .toBeInTheDocument());
    expect(screen.getByTestId('der-home-cta-capture'))
      .toHaveAttribute('href', '/apps/capture');
    expect(screen.getByTestId('der-home-cta-aggregate'))
      .toHaveAttribute('href', '/aggregate/datasets');
    expect(screen.getByTestId('der-home-cta-workflow'))
      .toHaveAttribute('href', '/apps/workflow-capture');
  });
});
