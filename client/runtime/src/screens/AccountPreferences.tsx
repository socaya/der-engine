import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Card, NoticeBox } from '@dhis2/ui';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';
import { describeRole, initialsFor } from './screenFormatters';

const THEME_KEY = 'der.pref.theme';
const DENSITY_KEY = 'der.pref.density';
const TIME_FORMAT_KEY = 'der.pref.timeFormat';

type ThemeChoice = 'system' | 'light' | 'dark';
type DensityChoice = 'comfortable' | 'compact';
type TimeFormatChoice = 'local' | 'iso';

const THEME_OPTIONS: ReadonlyArray<{
  value: ThemeChoice;
  title: string;
  desc: string;
}> = [
  {
    value: 'system',
    title: 'System',
    desc: 'Automatically matches your device or operating system appearance.',
  },
  {
    value: 'light',
    title: 'Light',
    desc: 'High-contrast alabaster surfaces designed for bright clinic environments.',
  },
  {
    value: 'dark',
    title: 'Dark',
    desc: 'Reduced-glare palette suited for low-light night shifts and wards.',
  },
];

/**
 * Operator-facing account preferences — visual theme selection, local
 * readability/density controls, and clear account/device identity context.
 */
export function AccountPreferences(): JSX.Element {
  const { state } = useAuth();
  const binding = useOrgUnitBinding();

  const [theme, setTheme] = useState<ThemeChoice>(() => {
    if (typeof window === 'undefined') return 'system';
    const stored = window.localStorage.getItem(THEME_KEY);
    return stored === 'light' || stored === 'dark' ? stored : 'system';
  });

  const [density, setDensity] = useState<DensityChoice>(() => {
    if (typeof window === 'undefined') return 'comfortable';
    return window.localStorage.getItem(DENSITY_KEY) === 'compact' ? 'compact' : 'comfortable';
  });

  const [timeFormat, setTimeFormat] = useState<TimeFormatChoice>(() => {
    if (typeof window === 'undefined') return 'local';
    return window.localStorage.getItem(TIME_FORMAT_KEY) === 'iso' ? 'iso' : 'local';
  });

  const [savedBanner, setSavedBanner] = useState(false);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    if (theme === 'system') window.localStorage.removeItem(THEME_KEY);
    else window.localStorage.setItem(THEME_KEY, theme);
    document.documentElement.setAttribute('data-theme', theme);
  }, [theme]);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    if (density === 'comfortable') window.localStorage.removeItem(DENSITY_KEY);
    else window.localStorage.setItem(DENSITY_KEY, density);
    document.documentElement.setAttribute('data-density', density);
  }, [density]);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    if (timeFormat === 'local') window.localStorage.removeItem(TIME_FORMAT_KEY);
    else window.localStorage.setItem(TIME_FORMAT_KEY, timeFormat);
  }, [timeFormat]);

  function markSaved(): void {
    setSavedBanner(true);
    window.setTimeout(() => setSavedBanner(false), 2000);
  }

  const user = state.status === 'AUTHENTICATED' ? state.user : null;
  const bound = binding.state.status === 'READY' && binding.state.binding.bound
    ? binding.state.binding : null;
  const deviceId = getStoredDeviceId();
  const deviceStatus = getStoredDeviceStatus();

  return (
    <div className="der-preferences der-pro-page" data-test="account-preferences">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="account-preferences-heading">
              Account preferences
            </h1>
            {savedBanner && (
              <span className="der-pill der-pill--ok" data-test="account-preferences-saved">
                Saved to this device
              </span>
            )}
          </div>
          <p className="der-pro-header__sub">
            Personalise appearance and display density on this device, and review your
            active facility identity.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/session" className="der-copy-btn">Session details</Link>
          <Link to="/session/password" className="der-copy-btn">Change password</Link>
        </div>
      </header>

      <Card dataTest="account-preferences-appearance">
        <div className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Appearance &amp; display</h2>
              <p className="der-panel__subtitle">
                Preferences apply immediately and are saved locally in this browser.
              </p>
            </div>
            <span className="der-pill der-pill--info">Device local</span>
          </div>

          <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
            <legend style={{ marginBottom: 10, fontSize: 13.5, fontWeight: 600, color: 'var(--der-ink-700)' }}>
              Theme
            </legend>
            <div className="der-theme-grid">
              {THEME_OPTIONS.map((opt) => {
                const selected = theme === opt.value;
                return (
                  <label
                    key={opt.value}
                    className={`der-theme-option ${selected ? 'der-theme-option--selected' : ''}`}
                  >
                    <div className={`der-theme-preview der-theme-preview--${opt.value}`} aria-hidden="true">
                      <div className="der-theme-preview__bar" />
                      <div className="der-theme-preview__body">
                        <div className="der-theme-preview__card" />
                        <div className="der-theme-preview__card" />
                      </div>
                    </div>
                    <div className="der-theme-option__head">
                      <input
                        type="radio"
                        name="der-theme"
                        value={opt.value}
                        checked={selected}
                        data-test={`account-preferences-theme-${opt.value}`}
                        onChange={() => { setTheme(opt.value); markSaved(); }}
                      />
                      <span>{opt.title}</span>
                    </div>
                    <span className="der-theme-option__desc">{opt.desc}</span>
                  </label>
                );
              })}
            </div>
          </fieldset>

          <div className="der-grid-2">
            <div>
              <div style={{ fontSize: 13.5, fontWeight: 600, color: 'var(--der-ink-700)', marginBottom: 8 }}>
                Interface density
              </div>
              <div className="der-seg-group" role="group" aria-label="Interface density">
                <button
                  type="button"
                  className={`der-seg-btn ${density === 'comfortable' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => { setDensity('comfortable'); markSaved(); }}
                >
                  Comfortable
                </button>
                <button
                  type="button"
                  className={`der-seg-btn ${density === 'compact' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => { setDensity('compact'); markSaved(); }}
                >
                  Compact
                </button>
              </div>
              <span className="der-kv-sub">
                Comfortable spacing is recommended for touch tablets; compact fits more rows on desktop.
              </span>
            </div>

            <div>
              <div style={{ fontSize: 13.5, fontWeight: 600, color: 'var(--der-ink-700)', marginBottom: 8 }}>
                Timestamp display
              </div>
              <div className="der-seg-group" role="group" aria-label="Timestamp display">
                <button
                  type="button"
                  className={`der-seg-btn ${timeFormat === 'local' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => { setTimeFormat('local'); markSaved(); }}
                >
                  Local &amp; relative
                </button>
                <button
                  type="button"
                  className={`der-seg-btn ${timeFormat === 'iso' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => { setTimeFormat('iso'); markSaved(); }}
                >
                  ISO-8601 (UTC)
                </button>
              </div>
              <span className="der-kv-sub">
                Stored locally on this device.
              </span>
            </div>
          </div>
        </div>
      </Card>

      <Card dataTest="account-preferences-identity">
        <div className="der-panel">
          <div className="der-panel__head">
            <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
              {user && (
                <div
                  className="der-avatar"
                  style={{ width: 40, height: 40, fontSize: 15, background: 'var(--der-primary)', border: 'none' }}
                  aria-hidden="true"
                >
                  {initialsFor(user.displayName, user.username)}
                </div>
              )}
              <div>
                <h2 className="der-panel__title">Account &amp; facility context</h2>
                <p className="der-panel__subtitle">
                  Read-only snapshot of your authenticated identity and device binding.
                </p>
              </div>
            </div>
          </div>
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Signed in as</dt>
              <dd data-test="account-preferences-name">
                {user ? `${user.displayName} (${user.username})` : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Roles</dt>
              <dd data-test="account-preferences-roles">
                {user?.roles.join(' · ') ?? '—'}
                {user && user.roles.length > 0 && (
                  <span className="der-kv-sub">
                    {user.roles.map((r) => `${r}: ${describeRole(r)}`).join(' ')}
                  </span>
                )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Bound organisation</dt>
              <dd data-test="account-preferences-ou">
                {bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Not bound'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>This device</dt>
              <dd data-test="account-preferences-device">
                {deviceId
                  ? <>
                      <code className="der-code-chip">{deviceId.slice(0, 8)}</code>
                      {deviceStatus && <ApprovalBadge status={deviceStatus} />}
                    </>
                  : <span>not enrolled yet (sign in enrols automatically)</span>}
              </dd>
            </div>
          </dl>
        </div>
      </Card>

      <NoticeBox title="Where are language and timezone?"
                 dataTest="account-preferences-notice">
        Language, timezone, and DHIS2-side user profile settings are managed centrally
        or through the Admin Console so they remain consistent across all facility devices.
        Ask a facility administrator if you need them changed.
      </NoticeBox>
    </div>
  );
}
