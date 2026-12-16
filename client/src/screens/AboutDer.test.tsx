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
  it('renders the health probe fields in the "This edge" strip', async () => {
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

  it('renders the five prose sections, the aside cards, and the Help cross-link', async () => {
    renderWithProviders(<AboutDer api={{ health: vi.fn().mockResolvedValue(h) }} />);
    await waitFor(() => expect(screen.getByTestId('about-der-heading'))
      .toBeInTheDocument());
    /* Prose sections are plain <h2>s — exercise them by heading text
     * so the test is tied to the user-visible content, not a styling
     * data-test marker. */
    expect(screen.getByRole('heading', { level: 2, name: /Mission/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /Design philosophy/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /^Scope$/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /Users and operators/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /Interoperability/i }))
      .toBeInTheDocument();
    /* The aside carries three cards: This edge, Project, Support. */
    expect(screen.getByRole('heading', { level: 2, name: /This edge/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /^Project$/i }))
      .toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: /^Support$/i }))
      .toBeInTheDocument();
    expect(screen.getByTestId('about-der-help-link'))
      .toHaveAttribute('href', '/help');
  });
});
