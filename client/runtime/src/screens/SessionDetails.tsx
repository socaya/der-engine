import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';
import {
  formatReadableDateTime,
  formatRelativeTime,
} from './screenFormatters';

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

  return (
    <div className="der-session-details der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="session-heading">
              Session details
            </h1>
            <span className={`der-pill ${isExpired ? 'der-pill--danger' : 'der-pill--ok'}`}>
              {isExpired ? 'Expired' : 'Active'}
            </span>
          </div>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/session/preferences" className="der-copy-btn">Preferences</Link>
          <Link to="/session/password" className="der-copy-btn">Change password</Link>
          <Link to="/recent" className="der-copy-btn">Recent work</Link>
        </div>
      </header>

      <section className="der-panel">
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
            <dt>Facility</dt>
            <dd>{bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Not bound'}</dd>
          </div>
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
              {deviceId ? (
                <>
                  <code className="der-code-chip">{deviceId.slice(0, 8)}</code>
                  {deviceStatus ? (
                    <span data-test="session-device-status">
                      <ApprovalBadge status={deviceStatus} />
                    </span>
                  ) : (
                    <span className="der-pill der-pill--neutral der-device-tag" data-test="session-device-status">
                      UNKNOWN
                    </span>
                  )}
                  <button
                    type="button"
                    className="der-copy-btn"
                    onClick={() => copyValue(deviceId, 'device')}
                  >
                    {copiedField === 'device' ? 'Copied' : 'Copy ID'}
                  </button>
                </>
              ) : (
                <span data-test="session-device-missing">Not enrolled</span>
              )}
            </dd>
          </div>
          <div className="der-kv-row">
            <dt>Expires at</dt>
            <dd>
              <span data-test="session-expires" className="der-code-chip">{user.expiresAt}</span>
              <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
                {formattedExpiry}{relativeExpiry ? ` (${relativeExpiry})` : ''}
              </span>
            </dd>
          </div>
        </dl>
      </section>
    </div>
  );
}
