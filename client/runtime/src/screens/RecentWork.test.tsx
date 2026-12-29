import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { RecentWork } from './RecentWork';
import { RecentWorkDetail } from './RecentWorkDetail';
import type { ActivityEntry } from '../api/edgeApi';

const entries: ActivityEntry[] = [
  {
    id: 'journal:op-1',
    auditId: 0,
    source: 'JOURNAL',
    category: 'Data capture',
    eventType: 'AGGREGATE_DATA_VALUE_SUBMITTED',
    title: 'Aggregate data submitted',
    summary: 'BCG doses · Period 202611 · Value 15',
    targetRef: 'de1:202611:ou1',
    outcome: 'SYNCED',
    observedAt: '2026-10-22T09:10:00Z',
    details: { period: '202611', value: '15' },
  },
  { auditId: 1, eventType: 'SIGN_IN_SUCCESS', outcome: 'SUCCESS', observedAt: '2026-10-22T09:00:00Z' },
  { auditId: 2, eventType: 'USER_CREATED', outcome: 'SUCCESS', observedAt: '2026-10-22T09:05:00Z' },
];

describe('RecentWork', () => {
  it('renders single-line activity rows with detail links once loaded', async () => {
    const api = { recentActivity: vi.fn().mockResolvedValue({ entries }) };
    render(
      <MemoryRouter>
        <RecentWork api={api} />
      </MemoryRouter>,
    );
    await waitFor(() => expect(screen.getByTestId('recent-heading')).toBeInTheDocument());
    expect(screen.getByTestId('recent-row-journal:op-1')).toHaveTextContent('Aggregate data submitted');
    expect(screen.getByTestId('recent-row-1')).toBeInTheDocument();
    expect(screen.getByTestId('recent-row-2')).toBeInTheDocument();
    expect(screen.getByTestId('recent-detail-link-journal:op-1'))
      .toHaveAttribute('href', '/recent/journal%3Aop-1');
    expect(api.recentActivity).toHaveBeenCalledWith(20);
  });

  it('renders the empty state when there is no activity', async () => {
    const api = { recentActivity: vi.fn().mockResolvedValue({ entries: [] }) };
    render(
      <MemoryRouter>
        <RecentWork api={api} />
      </MemoryRouter>,
    );
    await waitFor(() => expect(screen.getByText(/No activity recorded yet/i)).toBeInTheDocument());
  });

  it('renders an error on fetch failure', async () => {
    const api = { recentActivity: vi.fn().mockRejectedValue(new Error('kaboom')) };
    render(
      <MemoryRouter>
        <RecentWork api={api} />
      </MemoryRouter>,
    );
    await waitFor(() => expect(screen.getByTestId('recent-error')).toBeInTheDocument());
    expect(screen.getByText(/kaboom/)).toBeInTheDocument();
  });

  it('renders an error for non-Error rejections too', async () => {
    const api = { recentActivity: vi.fn().mockRejectedValue('plain-string-reject' as unknown as Error) };
    render(
      <MemoryRouter>
        <RecentWork api={api} />
      </MemoryRouter>,
    );
    await waitFor(() => expect(screen.getByTestId('recent-error')).toBeInTheDocument());
    expect(screen.getByText(/plain-string-reject/)).toBeInTheDocument();
  });

  it('renders the dedicated RecentWorkDetail page for a log entry', async () => {
    const api = {
      recentActivityDetail: vi.fn().mockResolvedValue({ entry: entries[0] }),
    };
    render(
      <MemoryRouter initialEntries={['/recent/journal%3Aop-1']}>
        <Routes>
          <Route path="/recent/:id" element={<RecentWorkDetail api={api} />} />
        </Routes>
      </MemoryRouter>,
    );
    await waitFor(() => expect(screen.getByTestId('recent-detail-heading')).toBeInTheDocument());
    expect(screen.getByTestId('recent-detail-heading')).toHaveTextContent('Aggregate data submitted');
    expect(screen.getByTestId('recent-detail-field-period')).toHaveTextContent('202611');
    expect(screen.getByTestId('recent-detail-field-value')).toHaveTextContent('15');
  });
});
