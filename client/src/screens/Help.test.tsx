import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Help } from './Help';
import { renderWithProviders } from '../test/renderWithProviders';

describe('Help', () => {
  it('renders the common-tasks + status + escalate cards', () => {
    renderWithProviders(<Help />);
    expect(screen.getByTestId('help-root')).toBeInTheDocument();
    expect(screen.getByTestId('help-card')).toHaveTextContent(/Capture an aggregate/);
    expect(screen.getByTestId('help-support')).toHaveTextContent(/DHIS2 status/);
    expect(screen.getByTestId('help-escalate')).toBeInTheDocument();
  });

  it('cross-links to About DER + support mailto', () => {
    renderWithProviders(<Help />);
    expect(screen.getByTestId('help-about-link'))
      .toHaveAttribute('href', '/help/about');
    expect(screen.getByTestId('help-contact-support'))
      .toHaveAttribute('href', 'mailto:support@der.local');
  });
});
