import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';
import {
  describeRole,
  formatReadableDateTime,
  formatRelativeTime,
} from './screenFormatters';

/**
 * DC-02 Session details — production operator overview of active session,
 * identity, assigned roles, bound facility, and device trust posture.
 */
export function SessionDetails(): JSX.Element {
  const { state } = useAuth();
  const binding = useOrgUnitBinding();
  const [copiedField, setCopiedField] = useState<'user' | 'device' | null>(null);
  const deviceId = getStoredDeviceId();
  const deviceStatus = getStoredDeviceStatus();

  if (state.status !== 'AUTHENTICATED') {
    return <p data-test="session-placeholder">Not signed in.</p>;
  }

  const user = state.user;
  const bound = binding.state.status === 'READY' && binding.state.binding.bound
    ? binding.state.binding
    : null;
  const expiresMs = Date.parse(user.expiresAt);
  const isExpired = !Number.isNaN(expiresMs) && expiresMs < Date.now();
  const relativeExpiry = formatRelativeTime(user.expiresAt);
  const formattedExpiry = formatReadableDateTime(user.expiresAt);

  function copyValue(value: string, field: 'user' | 'device'): void {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      void navigator.clipboard.writeText(value);
    }
    setCopiedField(field);
    window.setTimeout(() => setCopiedField((prev) => (prev === field ? null : prev)), 2000);
  }

  const deviceTrustExplanation = deviceStatus === 'APPROVED'
    ? 'This device is trusted for offline data capture, signed apps, and peer-to-peer workflow handoffs.'
    : deviceStatus === 'PENDING'
      ? 'Waiting for an administrator to approve this device in the Admin Console.'
      : deviceStatus === 'REVOKED' || deviceStatus === 'SUSPENDED'
        ? 'Device trust has been revoked. Contact a facility administrator to re-enrol.'
        : deviceId
          ? 'Device identifier is stored locally; trust state will refresh on next server contact.'
          : 'Sign in through the Launcher to enrol this browser with the edge appliance.';

  return (
    <div className="der-session-details der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="session-heading">
              Session details
            </h1>
            <span className={`der-pill ${isExpired ? 'der-pill--danger' : 'der-pill--ok'}`}>
              {isExpired ? 'Session expired' : 'Active session'}
            </span>
          </div>
          <p className="der-pro-header__sub">
            Your signed-in account, assigned permissions, session expiry, and device trust
            status on this edge appliance.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/session/preferences" className="der-copy-btn">Account preferences</Link>
          <Link to="/session/password" className="der-copy-btn">Change password</Link>
          <Link to="/recent" className="der-copy-btn">Recent work</Link>
        </div>
      </header>

      <div className="der-grid-2">
        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Account &amp; session</h2>
              <p className="der-panel__subtitle">
                Verified locally via edge session cookie (HttpOnly, SameSite=Strict).
              </p>
            </div>
          </div>
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Display name</dt>
              <dd>{user.displayName}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Username</dt>
              <dd data-test="session-username">{user.username}</dd>
            </div>
            <div className="der-kv-row">
              <dt>User ID</dt>
              <dd data-test="session-userId">
                <code className="der-code-chip">{user.userId}</code>
                <button
                  type="button"
                  className="der-copy-btn"
                  onClick={() => copyValue(user.userId, 'user')}
                >
                  {copiedField === 'user' ? 'Copied' : 'Copy'}
                </button>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Bound facility</dt>
              <dd>{bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Not bound'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Expires at</dt>
              <dd>
                <span data-test="session-expires" className="der-code-chip">{user.expiresAt}</span>
                <span className="der-kv-sub">
                  Local time: {formattedExpiry}
                  {relativeExpiry ? ` (${relativeExpiry})` : ''}
                </span>
              </dd>
            </div>
          </dl>
        </section>

        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Roles &amp; device trust</h2>
              <p className="der-panel__subtitle">
                Permissions granted to your account and this browser&apos;s enrolment state.
              </p>
            </div>
          </div>
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Roles</dt>
              <dd data-test="session-roles">
                {user.roles.map((r) => (
                  <span key={r} className="der-code-chip der-role-tag">{r}</span>
                ))}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Device</dt>
              <dd data-test="session-device">
                {deviceId
                  ? <>
                      <code className="der-code-chip">{deviceId.slice(0, 8)}</code>
                      {' '}
                      {deviceStatus
                        ? <span data-test="session-device-status">
                            <ApprovalBadge status={deviceStatus} />
                          </span>
                        : <span className="der-pill der-pill--neutral der-device-tag" data-test="session-device-status">
                            UNKNOWN
                          </span>}
                      <button
                        type="button"
                        className="der-copy-btn"
                        onClick={() => copyValue(deviceId, 'device')}
                      >
                        {copiedField === 'device' ? 'Copied' : 'Copy full ID'}
                      </button>
                    </>
                  : <span data-test="session-device-missing">
                      not enrolled yet (see Launcher)
                    </span>}
                <span className="der-kv-sub">{deviceTrustExplanation}</span>
              </dd>
            </div>
          </dl>

          {user.roles.length > 0 && (
            <ul className="der-role-list" aria-label="Role permissions summary">
              {user.roles.map((r) => (
                <li key={r} className="der-role-list__item">
                  <span className="der-code-chip der-role-tag">{r}</span>
                  <span>{describeRole(r)}</span>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
