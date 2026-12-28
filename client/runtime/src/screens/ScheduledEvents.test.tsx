import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ScheduledEvents } from './ScheduledEvents';
import { renderWithProviders } from '../test/renderWithProviders';

afterEach(() => vi.restoreAllMocks());

describe('ScheduledEvents', () => {
  it('loads scheduled events from edgeApi using the bound org unit by default', async () => {
    const api = {
      listScheduledEvents: vi.fn().mockResolvedValue({
        events: [
          {
            event: 'evt-12345678',
            program: 'prog-anc',
            programStage: 'stage-1',
            orgUnit: 'OU-A',
            occurredAt: '2026-11-05T09:00:00Z',
            scheduledAt: '2026-11-05T09:00:00Z',
            status: 'SCHEDULE',
          },
          {
            event: 'evt-87654321',
            program: 'prog-hiv',
            programStage: 'stage-2',
            orgUnit: 'OU-A',
            occurredAt: '2026-11-04T09:00:00Z',
            status: 'OVERDUE',
          },
        ],
        total: 2,
      }),
    };

    renderWithProviders(<ScheduledEvents api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('scheduled-event-evt-12345678')).toBeInTheDocument());
    expect(api.listScheduledEvents).toHaveBeenCalledWith('OU-A');
    expect(screen.getByTestId('scheduled-heading')).toHaveTextContent('Scheduled events');

    // Filter down to a single event
    fireEvent.change(screen.getByTestId('scheduled-filter'), { target: { value: 'prog-hiv' } });
    expect(screen.queryByTestId('scheduled-event-evt-12345678')).toBeNull();
    expect(screen.getByTestId('scheduled-event-evt-87654321')).toBeInTheDocument();

    // Filter with no matches
    fireEvent.change(screen.getByTestId('scheduled-filter'), { target: { value: 'zzz-none' } });
    expect(screen.getByTestId('scheduled-no-match')).toBeInTheDocument();
  });

  it('honors custom load prop and shows empty state when no events due', async () => {
    const load = vi.fn().mockResolvedValue([]);
    renderWithProviders(<ScheduledEvents load={load} />);
    await waitFor(() =>
      expect(screen.getByTestId('scheduled-empty')).toBeInTheDocument());
  });

  it('shows error state when loading fails', async () => {
    const load = vi.fn().mockRejectedValue(new Error('network down'));
    renderWithProviders(<ScheduledEvents load={load} />);
    await waitFor(() =>
      expect(screen.getByTestId('scheduled-error')).toHaveTextContent('network down'));
  });
});
