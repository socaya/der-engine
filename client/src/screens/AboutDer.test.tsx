import { screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AboutDer } from './AboutDer';
import { renderWithProviders } from '../test/renderWithProviders';
import type { HealthResponse } from '../api/edgeApi';

const h: HealthResponse = {
  service: 'der-server', status: 'ok', version: '2.3.125',
  dhis2Integrated: true,
  dhis2Reference: { version: '2.44-SNAPSHOT' },
  timestamp: '2026-12-16T10:00:00Z',
};

afterEach(() => vi.restoreAllMocks());

describe('AboutDer', () => {
  it('renders the health probe fields', async () => {
    renderWithProviders(<AboutDer api={{ health: vi.fn().mockResolvedValue(h) }} />);
    await waitFor(() => expect(screen.getByTestId('about-der-version'))
      .toHaveTextContent('2.3.125'));
    expect(screen.getByTestId('about-der-service')).toHaveTextContent('der-server');
    expect(screen.getByTestId('about-der-status')).toHaveTextContent('ok');
    expect(screen.getByTestId('about-der-integrated')).toHaveTextContent('yes');
    expect(screen.getByTestId('about-der-dhis2-version'))
      .toHaveTextContent('2.44-SNAPSHOT');
  });

  it('shows the error block when /system/health rejects', async () => {
    renderWithProviders(<AboutDer api={{
      health: vi.fn().mockRejectedValue(new Error('edge down')),
    }} />);
    await waitFor(() => expect(screen.getByTestId('about-der-error'))
      .toBeInTheDocument());
  });
});
