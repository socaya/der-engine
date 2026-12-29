import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Card, Tag } from '@dhis2/ui';
import { useAuth } from '../auth/AuthContext';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { getStoredDeviceId, getStoredDeviceStatus } from '../device/DeviceEnrollment';
import { ApprovalBadge } from '../components/ApprovalBadge';
import {
  describeRole,
  formatReadableDateTime,
  formatRelativeTime,
  initialsFor,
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

  const deviceTrustTone = deviceStatus === 'APPROVED'
    ? 'ok'
    : deviceStatus === 'PENDING'
      ? 'warn'
      : deviceStatus === 'REVOKED' || deviceStatus === 'SUSPENDED'
        ? 'danger'
        : 'neutral';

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
      </header>

      <section className="der-identity-hero" aria-label="Account summary">
        <div className="der-identity-hero__left">
          <div className="der-avatar" aria-hidden="true">
            {initialsFor(user.displayName, user.username)}
          </div>
          <div>
            <h2 className="der-identity-hero__name">{user.displayName}</h2>
            <p className="der-identity-hero__meta">
              <span>@{user.username}</span>
              <span>·</span>
              <span>{bound ? (bound.orgUnitDisplayName ?? bound.orgUnitId) : 'Facility not bound'}</span>
            </p>
          </div>
        </div>
        <div className="der-identity-hero__links">
          <Link to="/session/preferences" className="der-hero-link">Account preferences</Link>
          <Link to="/session/password" className="der-hero-link">Change password</Link>
          <Link to="/recent" className="der-hero-link">Recent work</Link>
        </div>
      </section>

      <section className="der-kpi-grid" aria-label="Session summary metrics">
        <div className={`der-kpi-card ${isExpired ? 'der-kpi-card--danger' : 'der-kpi-card--ok'}`}>
          <span className="der-kpi-card__label">Session status</span>
          <div className="der-kpi-card__value">
            {isExpired ? 'Expired' : 'Active'}
          </div>
          <span className="der-kpi-card__hint">
            {relativeExpiry ? (isExpired ? `Expired ${relativeExpiry}` : `Expires ${relativeExpiry}`) : formattedExpiry}
          </span>
        </div>

        <div className="der-kpi-card der-kpi-card--accent">
          <span className="der-kpi-card__label">Assigned roles</span>
          <div className="der-kpi-card__value">
            {user.roles.length} {user.roles.length === 1 ? 'role' : 'roles'}
          </div>
          <span className="der-kpi-card__hint">
            {user.roles.join(', ') || 'No roles assigned'}
          </span>
        </div>

        <div className={`der-kpi-card der-kpi-card--${deviceTrustTone}`}>
          <span className="der-kpi-card__label">Device trust</span>
          <div className="der-kpi-card__value">
            {deviceStatus ?? (deviceId ? 'Unknown' : 'Not enrolled')}
          </div>
          <span className="der-kpi-card__hint">
            {deviceId ? `Device ${deviceId.slice(0, 8)}…` : 'Enrolment required for full access'}
          </span>
        </div>
      </section>

      <div className="der-grid-2">
        <Card>
          <div className="der-panel">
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
          </div>
        </Card>

        <Card>
          <div className="der-panel">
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
                    <Tag key={r} className="der-role-tag">{r}</Tag>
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
                          : <Tag className="der-device-tag" data-test="session-device-status">
                              UNKNOWN
                            </Tag>}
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
                    <Tag className="der-role-tag">{r}</Tag>
                    <span>{describeRole(r)}</span>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </Card>
      </div>
    </div>
  );
}
