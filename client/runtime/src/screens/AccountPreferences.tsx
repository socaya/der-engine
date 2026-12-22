import { useEffect, useState } from 'react';
import { Card, NoticeBox } from '@dhis2/ui';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';

const THEME_KEY = 'der.pref.theme';

/** Operator-facing account-preferences surface. Server-side
 *  preference storage lives on the admin side today (edge-api/v1
 *  /user-prefs) — the capture client surfaces the local-only tweaks
 *  the operator can act on right now (theme) plus a read-only
 *  snapshot of the session context so they don't have to flip to
 *  SessionDetails to see their own identity. */
export function AccountPreferences(): JSX.Element {
  const { state } = useAuth();
  const binding = useOrgUnitBinding();
  const [theme, setTheme] = useState<'system' | 'light' | 'dark'>(() => {
    if (typeof window === 'undefined') return 'system';
    const stored = window.localStorage.getItem(THEME_KEY);
    return stored === 'light' || stored === 'dark' ? stored : 'system';
  });

  useEffect(() => {
    if (typeof window === 'undefined') return;
    if (theme === 'system') window.localStorage.removeItem(THEME_KEY);
    else window.localStorage.setItem(THEME_KEY, theme);
    document.documentElement.setAttribute('data-theme', theme);
  }, [theme]);

  const user = state.status === 'AUTHENTICATED' ? state.user : null;
  const bound = binding.state.status === 'READY' && binding.state.binding.bound
    ? binding.state.binding : null;
  const deviceId = getStoredDeviceId();
  const deviceStatus = getStoredDeviceStatus();

  return (
    <div className="der-preferences" data-test="account-preferences">
      <h1 data-test="account-preferences-heading">Account preferences</h1>

      <Card dataTest="account-preferences-identity">
        <div style={{ padding: '4px 4px 8px' }}>
          <h2 style={{ margin: '0 0 12px', fontSize: 15 }}>Identity</h2>
          <dl style={{ display: 'grid', gridTemplateColumns: 'auto 1fr',
                       gap: '6px 16px', margin: 0 }}>
            <dt>Signed in as</dt>
            <dd data-test="account-preferences-name">
              {user ? `${user.displayName} (${user.username})` : '—'}
            </dd>
            <dt>Roles</dt>
            <dd data-test="account-preferences-roles">
              {user?.roles.join(' · ') ?? '—'}
            </dd>
            <dt>Bound organisation</dt>
            <dd data-test="account-preferences-ou">
              {bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Not bound'}
            </dd>
            <dt>This device</dt>
            <dd data-test="account-preferences-device"
                style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
              {deviceId
                ? <>
                    <code>{deviceId.slice(0, 8)}</code>
                    {deviceStatus && <ApprovalBadge status={deviceStatus} />}
                  </>
                : <span>not enrolled yet (sign in enrols automatically)</span>}
            </dd>
          </dl>
        </div>
      </Card>

      <Card dataTest="account-preferences-appearance">
        <div style={{ padding: '4px 4px 8px' }}>
          <h2 style={{ margin: '0 0 12px', fontSize: 15 }}>Appearance</h2>
          <fieldset style={{ border: 0, padding: 0, margin: 0,
                             display: 'flex', flexDirection: 'column', gap: 8 }}>
            <legend style={{ marginBottom: 6, fontSize: 13, opacity: 0.8 }}>Theme</legend>
            {(['system', 'light', 'dark'] as const).map((t) => (
              <label key={t} style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
                <input type="radio" name="der-theme"
                       value={t} checked={theme === t}
                       data-test={`account-preferences-theme-${t}`}
                       onChange={() => setTheme(t)} />
                <span style={{ textTransform: 'capitalize' }}>{t}</span>
              </label>
            ))}
          </fieldset>
          <p style={{ marginTop: 10, fontSize: 13, opacity: 0.7 }}>
            Stored locally on this device.
          </p>
        </div>
      </Card>

      <NoticeBox title="Where are language and timezone?"
                 dataTest="account-preferences-notice">
        Language, timezone and DHIS2-side user settings live in the
        admin console. Ask an administrator if you need them changed.
      </NoticeBox>
    </div>
  );
}
