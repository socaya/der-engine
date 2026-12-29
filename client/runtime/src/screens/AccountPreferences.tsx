import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';

const THEME_KEY = 'der.pref.theme';
const DENSITY_KEY = 'der.pref.density';
const TIME_FORMAT_KEY = 'der.pref.timeFormat';

type ThemeChoice = 'system' | 'light' | 'dark';
type DensityChoice = 'comfortable' | 'compact';
type TimeFormatChoice = 'local' | 'iso';
type PrefTab = 'appearance' | 'account';

const THEME_OPTIONS: ReadonlyArray<{ value: ThemeChoice; title: string }> = [
  { value: 'system', title: 'System' },
  { value: 'light', title: 'Light' },
  { value: 'dark', title: 'Dark' },
];

export function AccountPreferences(): JSX.Element {
  const { state } = useAuth();
  const binding = useOrgUnitBinding();

  const [tab, setTab] = useState<PrefTab>('appearance');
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
                Saved
              </span>
            )}
          </div>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/session" className="der-copy-btn">Session details</Link>
          <Link to="/session/password" className="der-copy-btn">Change password</Link>
        </div>
      </header>

      <nav className="der-tabs" role="tablist" aria-label="Preferences sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'appearance'}
          data-test="preferences-tab-appearance"
          className={`der-tab${tab === 'appearance' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('appearance')}
        >
          Appearance
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'account'}
          data-test="preferences-tab-account"
          className={`der-tab${tab === 'account' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('account')}
        >
          Account
        </button>
      </nav>

      {tab === 'appearance' && (
        <section className="der-panel" data-test="account-preferences-appearance">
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
                  </label>
                );
              })}
            </div>
          </fieldset>

          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Density</dt>
              <dd>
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
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Timestamps</dt>
              <dd>
                <div className="der-seg-group" role="group" aria-label="Timestamp display">
                  <button
                    type="button"
                    className={`der-seg-btn ${timeFormat === 'local' ? 'der-seg-btn--active' : ''}`}
                    onClick={() => { setTimeFormat('local'); markSaved(); }}
                  >
                    Local
                  </button>
                  <button
                    type="button"
                    className={`der-seg-btn ${timeFormat === 'iso' ? 'der-seg-btn--active' : ''}`}
                    onClick={() => { setTimeFormat('iso'); markSaved(); }}
                  >
                    ISO-8601 (UTC)
                  </button>
                </div>
              </dd>
            </div>
          </dl>
        </section>
      )}

      {tab === 'account' && (
        <section className="der-panel" data-test="account-preferences-identity">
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
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Facility</dt>
              <dd data-test="account-preferences-ou">
                {bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Not bound'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Device</dt>
              <dd data-test="account-preferences-device">
                {deviceId ? (
                  <>
                    <code className="der-code-chip">{deviceId.slice(0, 8)}</code>
                    {deviceStatus && <ApprovalBadge status={deviceStatus} />}
                  </>
                ) : (
                  <span>Not enrolled</span>
                )}
              </dd>
            </div>
          </dl>
        </section>
      )}
    </div>
  );
}
