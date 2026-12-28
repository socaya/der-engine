import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ProgramPicker } from './ProgramPicker';
import { renderWithProviders } from '../test/renderWithProviders';

const health = (dhis2Integrated = true) => ({
  service: 'der-server', status: 'ok', version: '0',
  dhis2Integrated, dhis2Reference: { version: '2.44' }, timestamp: 'now',
});

afterEach(() => vi.restoreAllMocks());

describe('ProgramPicker', () => {
  it('renders programs, routes tracker vs event flows, and filters by query', async () => {
    const api = {
      metadataList: vi.fn().mockResolvedValue({
        programs: [
          { id: 'p1', displayName: 'ANC Tracker', programType: 'WITH_REGISTRATION' },
          { id: 'p2', displayName: 'Outpatient Register', programType: 'WITHOUT_REGISTRATION' },
        ],
      }),
      health: vi.fn().mockResolvedValue(health(true)),
    };

    renderWithProviders(<ProgramPicker api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('programs-heading')).toBeInTheDocument());
    expect(screen.getByTestId('program-open-p1')).toHaveAttribute('href', '/tracker/p1/search');
    expect(screen.getByTestId('program-open-p2')).toHaveAttribute('href', '/programs/p2/events');

    fireEvent.change(screen.getByTestId('programs-filter'), { target: { value: 'outpatient' } });
    expect(screen.queryByTestId('program-p1')).toBeNull();
    expect(screen.getByTestId('program-p2')).toBeInTheDocument();

    fireEvent.change(screen.getByTestId('programs-filter'), { target: { value: 'missing' } });
    expect(screen.getByTestId('programs-no-match')).toBeInTheDocument();
  });

  it('shows empty state and offline banner when central is unintegrated', async () => {
    const api = {
      metadataList: vi.fn().mockResolvedValue({ programs: [] }),
      health: vi.fn().mockResolvedValue(health(false)),
    };
    renderWithProviders(<ProgramPicker api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('programs-empty')).toBeInTheDocument());
    expect(screen.getByTestId('programs-offline')).toBeInTheDocument();
  });

  it('shows error state on fetch failure', async () => {
    const api = {
      metadataList: vi.fn().mockRejectedValue(new Error('offline')),
      health: vi.fn().mockResolvedValue(health(true)),
    };
    renderWithProviders(<ProgramPicker api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('programs-error')).toBeInTheDocument());
  });
});
