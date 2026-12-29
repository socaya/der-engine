import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Button,
  Card,
  InputField,
  NoticeBox,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';

export interface ChangePasswordProps {
  readonly api?: Pick<typeof edgeApi, 'getPasswordPolicy' | 'changePassword'>;
}

interface PolicyCheck {
  readonly id: string;
  readonly label: string;
  readonly met: boolean;
}

function evaluateStrength(pw: string, policy: edgeApi.PasswordPolicy): {
  score: 0 | 1 | 2 | 3 | 4;
  label: string;
  tone: 'weak' | 'fair' | 'good' | 'strong';
} {
  if (!pw) return { score: 0, label: 'Enter a new password', tone: 'weak' };
  let pts = 0;
  if (pw.length >= policy.minLength) pts++;
  if (pw.length >= Math.max(12, policy.minLength + 4)) pts++;
  if (/[A-Z]/.test(pw) && /[a-z]/.test(pw)) pts++;
  if (/\d/.test(pw)) pts++;
  if (/[^A-Za-z0-9]/.test(pw)) pts++;
  if (pts <= 1) return { score: 1, label: 'Weak', tone: 'weak' };
  if (pts === 2) return { score: 2, label: 'Fair', tone: 'fair' };
  if (pts === 3 || pts === 4) return { score: 3, label: 'Good', tone: 'good' };
  return { score: 4, label: 'Strong', tone: 'strong' };
}

/**
 * Production Change Password screen with live policy requirement checklist,
 * password strength indicator, show/hide toggles, and clear edge-credential guidance.
 */
export function ChangePassword({ api = edgeApi }: ChangePasswordProps = {}): JSX.Element {
  const [policy, setPolicy] = useState<edgeApi.PasswordPolicy | null>(null);
  const [policyError, setPolicyError] = useState<string | null>(null);
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [showPasswords, setShowPasswords] = useState(false);
  const [saving, setSaving] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [done, setDone] = useState(false);

  useEffect(() => {
    api.getPasswordPolicy()
      .then((p) => setPolicy(p))
      .catch((e: unknown) => setPolicyError(e instanceof Error ? e.message : String(e)));
  }, [api]);

  const mismatch = confirm.length > 0 && confirm !== next;
  const canSubmit = !saving && current.length > 0 && next.length > 0
    && confirm === next && !mismatch;

  async function submit(): Promise<void> {
    setSaving(true);
    setErrorMsg(null);
    try {
      await api.changePassword(current, next);
      setDone(true);
      setCurrent('');
      setNext('');
      setConfirm('');
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : String(err));
    } finally {
      setSaving(false);
    }
  }

  if (policyError) {
    return (
      <ErrorBlock title="Password policy unavailable"
                  testId="change-password-policy-error">
        {policyError}
      </ErrorBlock>
    );
  }
  if (!policy) return <LoadingBlock testId="change-password-loading" />;

  const strength = evaluateStrength(next, policy);
  const checks: PolicyCheck[] = [
    {
      id: 'length',
      label: `Between ${policy.minLength} and ${policy.maxLength} characters`,
      met: next.length >= policy.minLength && next.length <= policy.maxLength,
    },
    ...(policy.requiresUpper ? [{
      id: 'upper',
      label: 'At least one uppercase letter (A–Z)',
      met: /[A-Z]/.test(next),
    }] : []),
    ...(policy.requiresDigit ? [{
      id: 'digit',
      label: 'At least one number (0–9)',
      met: /\d/.test(next),
    }] : []),
    ...(policy.requiresSpecial ? [{
      id: 'special',
      label: 'At least one special character (!@#$…)',
      met: /[^A-Za-z0-9]/.test(next),
    }] : []),
    {
      id: 'match',
      label: 'Confirmation matches new password',
      met: confirm.length > 0 && confirm === next,
    },
  ];

  const inputType = showPasswords ? 'text' : 'password';

  return (
    <div className="der-change-password der-pro-page" data-test="change-password">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <h1 className="der-pro-header__title" data-test="change-password-heading">
            Change password
          </h1>
          <p className="der-pro-header__sub">
            Update your local edge sign-in password. Your new password takes effect immediately
            for both online and offline authentication on this appliance.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/session" className="der-copy-btn">Back to Session details</Link>
        </div>
      </header>

      <div className="der-grid-2">
        <Card dataTest="change-password-card">
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Update credentials</h2>
                <p className="der-panel__subtitle">
                  Enter your current password and choose a strong replacement.
                </p>
              </div>
              <button
                type="button"
                className="der-pw-toggle"
                onClick={() => setShowPasswords((v) => !v)}
              >
                {showPasswords ? 'Hide passwords' : 'Show passwords'}
              </button>
            </div>

            {done && (
              <NoticeBox valid title="Password updated"
                         dataTest="change-password-done">
                Your password has been updated. Use the new password the next time you sign in.
              </NoticeBox>
            )}
            {errorMsg && (
              <NoticeBox error title="Could not change password"
                         dataTest="change-password-error">
                {errorMsg}
              </NoticeBox>
            )}

            <div className="der-pw-field-wrap">
              <InputField
                label="Current password"
                type={inputType}
                value={current}
                dataTest="change-password-current"
                onChange={({ value }) => { setCurrent(value ?? ''); setDone(false); }}
              />
            </div>

            <div className="der-pw-field-wrap">
              <InputField
                label="New password"
                type={inputType}
                value={next}
                helpText={describePolicy(policy)}
                dataTest="change-password-new"
                onChange={({ value }) => { setNext(value ?? ''); setDone(false); }}
              />
            </div>

            <div className="der-strength" aria-live="polite">
              <div className="der-strength__head">
                <span>Password strength</span>
                <span>{strength.label}</span>
              </div>
              <div className="der-strength__bars">
                {[1, 2, 3, 4].map((bar) => (
                  <div
                    key={bar}
                    className={`der-strength__bar ${bar <= strength.score ? `der-strength__bar--${strength.tone}` : ''}`}
                  />
                ))}
              </div>
            </div>

            <div className="der-pw-field-wrap">
              <InputField
                label="Confirm new password"
                type={inputType}
                value={confirm}
                error={mismatch}
                validationText={mismatch ? 'Passwords do not match.' : undefined}
                dataTest="change-password-confirm"
                onChange={({ value }) => setConfirm(value ?? '')}
              />
            </div>

            <div style={{ display: 'flex', alignItems: 'center', gap: 12, paddingTop: 4 }}>
              <Button
                primary
                disabled={!canSubmit}
                dataTest="change-password-submit"
                onClick={() => { void submit(); }}
              >
                {saving ? 'Updating…' : 'Update password'}
              </Button>
              {(current || next || confirm) && (
                <Button
                  secondary
                  disabled={saving}
                  onClick={() => { setCurrent(''); setNext(''); setConfirm(''); setErrorMsg(null); }}
                >
                  Clear
                </Button>
              )}
            </div>
          </div>
        </Card>

        <Card>
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Password requirements</h2>
                <p className="der-panel__subtitle">
                  Live policy loaded from this DER appliance.
                </p>
              </div>
              <span className="der-pill der-pill--neutral">
                {checks.filter((c) => c.met).length} / {checks.length} met
              </span>
            </div>

            <ul className="der-checklist" aria-label="Password policy checklist">
              {checks.map((c) => (
                <li
                  key={c.id}
                  className={`der-checklist__item ${c.met ? 'der-checklist__item--met' : ''}`}
                >
                  <span className="der-checklist__icon" aria-hidden="true">
                    {c.met ? '✓' : '○'}
                  </span>
                  <span>{c.label}</span>
                </li>
              ))}
            </ul>

            <NoticeBox title="Edge credential security">
              Passwords are hashed locally using Argon2id and never stored in plaintext.
              If you ever lose access while offline, contact a facility administrator for
              assisted account recovery.
            </NoticeBox>
          </div>
        </Card>
      </div>
    </div>
  );
}

function describePolicy(p: edgeApi.PasswordPolicy): string {
  const bits: string[] = [`${p.minLength}–${p.maxLength} characters`];
  if (p.requiresDigit) bits.push('at least one digit');
  if (p.requiresUpper) bits.push('at least one uppercase letter');
  if (p.requiresSpecial) bits.push('at least one special character');
  return bits.join(' · ');
}
