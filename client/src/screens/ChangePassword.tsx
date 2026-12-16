import { useEffect, useState } from 'react';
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

/** Change-password surface for the signed-in user. Posts to
 *  POST /api/account/password (DER's DHIS2-compatible endpoint) and
 *  reads policy constraints from GET /api/account/password so the
 *  helper text matches what the server will actually accept. */
export function ChangePassword({ api = edgeApi }: ChangePasswordProps = {}): JSX.Element {
  const [policy, setPolicy] = useState<edgeApi.PasswordPolicy | null>(null);
  const [policyError, setPolicyError] = useState<string | null>(null);
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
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
    return <ErrorBlock title="Password policy unavailable"
                       testId="change-password-policy-error">{policyError}</ErrorBlock>;
  }
  if (!policy) return <LoadingBlock testId="change-password-loading" />;

  return (
    <div className="der-change-password" data-test="change-password">
      <h1 data-test="change-password-heading">Change password</h1>
      <Card dataTest="change-password-card">
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12,
                      padding: '4px 4px 8px', maxWidth: 420 }}>
          {done && (
            <NoticeBox valid title="Password updated"
                       dataTest="change-password-done">
              Use the new password the next time you sign in.
            </NoticeBox>
          )}
          {errorMsg && (
            <NoticeBox error title="Could not change password"
                       dataTest="change-password-error">
              {errorMsg}
            </NoticeBox>
          )}

          <InputField label="Current password" type="password"
                      value={current}
                      dataTest="change-password-current"
                      onChange={({ value }) => setCurrent(value ?? '')} />

          <InputField label="New password" type="password"
                      value={next}
                      helpText={describePolicy(policy)}
                      dataTest="change-password-new"
                      onChange={({ value }) => setNext(value ?? '')} />

          <InputField label="Confirm new password" type="password"
                      value={confirm}
                      error={mismatch}
                      validationText={mismatch ? 'Passwords do not match.' : undefined}
                      dataTest="change-password-confirm"
                      onChange={({ value }) => setConfirm(value ?? '')} />

          <div>
            <Button primary
                    disabled={!canSubmit}
                    dataTest="change-password-submit"
                    onClick={() => { void submit(); }}>
              {saving ? 'Updating…' : 'Update password'}
            </Button>
          </div>
        </div>
      </Card>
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
