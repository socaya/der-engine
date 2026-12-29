import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AccountPreferences } from './AccountPreferences';
import { renderWithProviders } from '../test/renderWithProviders';
import type { SignInResponse } from '../api/edgeApi';

const user: SignInResponse = {
  userId: 'u1', username: 'alice', displayName: 'Alice',
  roles: ['OPERATOR', 'REVIEWER'], expiresAt: '2026-10-22T09:01:28Z',
};

beforeEach(() => { window.localStorage.clear(); });
afterEach(() => { window.localStorage.clear(); vi.restoreAllMocks(); });

describe('AccountPreferences', () => {
  it('renders the identity summary from the auth session', async () => {
    renderWithProviders(<AccountPreferences />, {
      authApi: { session: vi.fn().mockResolvedValue(user), signIn: vi.fn(), signOut: vi.fn() },
    });
    await waitFor(() => expect(screen.getByTestId('preferences-tab-account')).toBeInTheDocument());
    await userEvent.click(screen.getByTestId('preferences-tab-account'));
    await waitFor(() => expect(screen.getByTestId('account-preferences-name'))
      .toHaveTextContent('Alice (alice)'));
    expect(screen.getByTestId('account-preferences-roles'))
      .toHaveTextContent('OPERATOR · REVIEWER');
  });

  it('theme radios persist the chosen theme to localStorage', async () => {
    renderWithProviders(<AccountPreferences />, {
      authApi: { session: vi.fn().mockResolvedValue(user), signIn: vi.fn(), signOut: vi.fn() },
    });
    await waitFor(() => expect(screen.getByTestId('account-preferences-theme-system'))
      .toBeInTheDocument());
    await userEvent.click(screen.getByTestId('account-preferences-theme-dark'));
    expect(window.localStorage.getItem('der.pref.theme')).toBe('dark');
    await userEvent.click(screen.getByTestId('account-preferences-theme-system'));
    expect(window.localStorage.getItem('der.pref.theme')).toBeNull();
  });

  it('shows the ApprovalBadge when a device status is stored', async () => {
    window.localStorage.setItem('der_device_id',
      '11111111-2222-3333-4444-555555555555');
    window.localStorage.setItem('der_device_status', 'APPROVED');
    renderWithProviders(<AccountPreferences />, {
      authApi: { session: vi.fn().mockResolvedValue(user), signIn: vi.fn(), signOut: vi.fn() },
    });
    await waitFor(() => expect(screen.getByTestId('preferences-tab-account')).toBeInTheDocument());
    await userEvent.click(screen.getByTestId('preferences-tab-account'));
    await waitFor(() => expect(screen.getByTestId('approval-badge-approved'))
      .toBeInTheDocument());
  });
});
