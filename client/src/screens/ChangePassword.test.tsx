import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ChangePassword } from './ChangePassword';
import { renderWithProviders } from '../test/renderWithProviders';
import type { PasswordPolicy } from '../api/edgeApi';

const policy: PasswordPolicy = {
  minLength: 8, maxLength: 64,
  requiresDigit: true, requiresUpper: true, requiresSpecial: false,
};

afterEach(() => vi.restoreAllMocks());

describe('ChangePassword', () => {
  it('loads the policy, disables submit until fields match, then posts', async () => {
    const change = vi.fn().mockResolvedValue({ message: 'Password updated' });
    renderWithProviders(<ChangePassword api={{
      getPasswordPolicy: vi.fn().mockResolvedValue(policy),
      changePassword: change,
    }} />);
    await waitFor(() => expect(screen.getByTestId('change-password-heading'))
      .toBeInTheDocument());
    const submit = screen.getByTestId('change-password-submit');
    expect(submit).toBeDisabled();
    await userEvent.type(
      screen.getByTestId('change-password-current').querySelector('input')!, 'old');
    await userEvent.type(
      screen.getByTestId('change-password-new').querySelector('input')!, 'NewPass1');
    /* Confirm empty — still disabled. */
    expect(submit).toBeDisabled();
    await userEvent.type(
      screen.getByTestId('change-password-confirm').querySelector('input')!, 'NewPass1');
    await waitFor(() => expect(submit).not.toBeDisabled());
    await userEvent.click(submit);
    await waitFor(() => expect(change).toHaveBeenCalledWith('old', 'NewPass1'));
    await waitFor(() => expect(screen.getByTestId('change-password-done'))
      .toBeInTheDocument());
  });

  it('shows the server error when the password change rejects', async () => {
    renderWithProviders(<ChangePassword api={{
      getPasswordPolicy: vi.fn().mockResolvedValue(policy),
      changePassword: vi.fn().mockRejectedValue(new Error('current password is incorrect')),
    }} />);
    await waitFor(() => expect(screen.getByTestId('change-password-heading'))
      .toBeInTheDocument());
    await userEvent.type(
      screen.getByTestId('change-password-current').querySelector('input')!, 'wrong');
    await userEvent.type(
      screen.getByTestId('change-password-new').querySelector('input')!, 'NewPass1');
    await userEvent.type(
      screen.getByTestId('change-password-confirm').querySelector('input')!, 'NewPass1');
    await userEvent.click(screen.getByTestId('change-password-submit'));
    await waitFor(() => expect(screen.getByTestId('change-password-error'))
      .toHaveTextContent('current password is incorrect'));
  });

  it('shows the policy-load error when GET /api/account/password fails', async () => {
    renderWithProviders(<ChangePassword api={{
      getPasswordPolicy: vi.fn().mockRejectedValue(new Error('policy down')),
      changePassword: vi.fn(),
    }} />);
    await waitFor(() => expect(screen.getByTestId('change-password-policy-error'))
      .toBeInTheDocument());
  });
});
