import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { DerBreadcrumb } from './DerBreadcrumb';
import { renderWithProviders } from '../test/renderWithProviders';
import { trailFor } from './breadcrumb';

describe('trailFor', () => {
  it('returns empty on root', () => {
    expect(trailFor('/')).toEqual([]);
  });

  it('maps /aggregate/entry', () => {
    expect(trailFor('/aggregate/entry').map((c) => c.label))
      .toEqual(['Data', 'Aggregate', 'Entry']);
  });

  it('maps /session + /recent', () => {
    expect(trailFor('/session').map((c) => c.label))
      .toEqual(['Administration', 'Session']);
    expect(trailFor('/recent').map((c) => c.label))
      .toEqual(['Administration', 'Recent work']);
  });

  it('returns empty for an unknown path', () => {
    expect(trailFor('/totally/unknown/path')).toEqual([]);
  });

});

describe('DerBreadcrumb', () => {
  it('renders nothing on /', () => {
    renderWithProviders(<DerBreadcrumb />, { route: '/' });
    expect(screen.queryByTestId('der-breadcrumb')).toBeNull();
  });

  it('renders the trail + marks the last crumb aria-current', () => {
    renderWithProviders(<DerBreadcrumb />, { route: '/aggregate/entry' });
    expect(screen.getByTestId('der-breadcrumb')).toBeInTheDocument();
    expect(screen.getByTestId('der-breadcrumb-home')).toHaveTextContent('Home');
    expect(screen.getByTestId('der-breadcrumb-current'))
      .toHaveTextContent('Entry');
  });

  it('renders middle crumb as a link when it declares a `to`', () => {
    renderWithProviders(<DerBreadcrumb />,
      { route: '/aggregate/entry' });
    const el = screen.getByText('Aggregate');
    expect(el.tagName).toBe('A');
    expect(el).toHaveAttribute('href', '/aggregate/datasets');
  });
});
