import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/**
 * About DER — full-page project profile.
 *
 * Layout fills the viewport width with a document-style grid: a
 * reading column on the left for the narrative, an "at a glance"
 * sidebar on the right for build / version / support anchors.
 * Collapses to single column below 960 px.
 */
export function AboutDer({ api = edgeApi }: AboutDerProps = {}): JSX.Element {
  const [h, setH] = useState<HealthResponse | null>(null);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    api.health()
      .then((r) => setH(r))
      .catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, [api]);

  return (
    <div className="der-about" data-test="about-der" style={PAGE}>
      <header style={HEADER}>
        <div style={HEADER_INNER}>
          <p style={EYEBROW}>About</p>
          <h1 data-test="about-der-heading" style={TITLE}>
            DHIS2 Edge Runtime
          </h1>
          <p style={LEDE}>
            DER is an edge-tier runtime for the DHIS2 health
            information system. It mounts next to the people who do
            the capture — at a health facility, in a community
            clinic, or on a fieldworker's tablet — and takes
            responsibility for the two things routine health
            information systems most often mishandle in the field:
            reliable local capture when the network is down, and
            orderly reconciliation with the national server when it
            is up.
          </p>
        </div>
      </header>

      <div style={GRID}>
        <main style={PROSE}>
          <Section
            title="Mission"
            body={<>
              <p>
                DER exists to decouple capture from connectivity.
                In the places where DHIS2 is most consequential —
                low-resource facilities, mobile teams, areas with
                intermittent uplink — the fastest way to lose data
                is to make the browser tab need the national server
                to save a form. DER inverts that assumption:
                capture is local, synchronisation is a background
                concern, and the operator sees clear signals when
                either side is unwell instead of silent failures.
              </p>
              <p>
                The project is a working implementation of the
                DHIS2 edge-runtime concept proposed and developed
                through the MSDCSE research programme. It targets
                routine service delivery first and controlled
                research deployments second; both have the same
                need for a defensible, auditable, operator-friendly
                capture layer that works at the facility and
                reconciles cleanly with the national instance.
              </p>
            </>}
          />

          <Section
            title="Design philosophy"
            body={<>
              <p>
                Five commitments shape every interface and every
                server-side decision inside DER:
              </p>
              <ul>
                <li>
                  <strong>Capture never blocks on the uplink.</strong>{' '}
                  Every write lands in the local journal first;
                  upstream delivery is a reconciliation concern, not
                  a capture precondition.
                </li>
                <li>
                  <strong>Operators see the truth about reachability.</strong>{' '}
                  Three distinct signals — browser, edge, central —
                  separate "my device has no network" from "the edge
                  is down" from "central DHIS2 isn't integrated." No
                  conflated spinners.
                </li>
                <li>
                  <strong>Device identity is first class.</strong>{' '}
                  Every operation carries a client operation id, a
                  device id, and a carrier device id for peer-relayed
                  work. Workflow ownership is per role and per
                  device, and only approved devices can own steps.
                </li>
                <li>
                  <strong>Synchronisation is controlled, not noisy.</strong>{' '}
                  Administrators choose the cadence (manual, instant,
                  scheduled, paused), the dispatch shape (bulk or
                  single-request), and the conflict-isolation mode
                  (partial or all-or-nothing) per domain.
                </li>
                <li>
                  <strong>DHIS2 compatibility is a hard requirement.</strong>{' '}
                  The emulator layer exposes the DHIS2 Web API that
                  DHIS2's own apps (Capture, Data Entry, Maintenance)
                  consume, so existing field investments run
                  unchanged against the edge.
                </li>
              </ul>
            </>}
          />

          <Section
            title="Scope"
            body={<>
              <p>
                In scope for DER is everything a facility needs to
                capture, validate and reconcile routine data: an
                offline-first capture client, a local journal and
                outbox, a workflow engine for multi-device case
                flows, a peer-to-peer replicator for LAN-only
                operation, a device and user registry, a
                DHIS2-compatible API surface, a local analytics
                columnar store, an admin console, and backups.
              </p>
              <p>
                Out of scope is replacing central DHIS2. DER does
                not own the canonical metadata, the final aggregate
                values, the long-term analytics, the national
                dashboards, or the cross-facility rollups. Those
                stay on the central instance. DER is an{' '}
                <em>edge</em>: it captures, batches, reconciles and
                hands off.
              </p>
            </>}
          />

          <Section
            title="Users and operators"
            body={<>
              <p>
                DER serves three operator personas, each with a
                tailored surface:
              </p>
              <ul>
                <li>
                  <strong>Field operators</strong> — data clerks,
                  nurses, community health workers. They use the DER
                  Client for aggregate reporting, programme events,
                  tracker enrolments and follow-ups, and workflow
                  runs. Session state and device approval are
                  explicit; drafts auto-save; the offline queue
                  drains automatically.
                </li>
                <li>
                  <strong>Facility administrators</strong> — IT
                  officers, M&amp;E leads. They use the admin
                  console on the edge server to approve devices,
                  manage workflow templates and step assignments,
                  tune sync policy, trigger and verify backups, and
                  read the hash-chained audit log.
                </li>
                <li>
                  <strong>Programme / district officers</strong> —
                  review submitted work, resolve import conflicts,
                  reassign revoked-owner runs, and reconcile the
                  local analytics columnar store against central
                  aggregates.
                </li>
              </ul>
            </>}
          />

          <Section
            title="Interoperability and standards"
            body={<>
              <p>
                DER targets DHIS2 2.41 through 2.44 and tracks the
                upstream DHIS2 release cadence. The server emulates
                the DHIS2 Web API endpoints that apps actually
                exercise, keeps a snapshot-pinned metadata mirror
                per workflow, runs the standard program-rule and
                validation-rule grammars locally, and answers the
                supported subset of <code>/api/analytics</code>{' '}
                against a local columnar store.
              </p>
              <p>
                The DER Client is a progressive web app built on the
                DHIS2 UI toolkit, so the look-and-feel is familiar
                to teams already using DHIS2 Capture or Data Entry.
                The peer protocol (DPP/1) carries DHIS2 journal
                records over WebRTC data channels; the device
                registry mirrors DHIS2's user / role / authority
                model so permissions are declared once.
              </p>
            </>}
          />
        </main>

        <aside style={ASIDE} aria-label="At a glance">
          <section data-test="about-der-card" style={ASIDE_CARD}>
            <h2 style={ASIDE_HEAD}>This edge</h2>
            {err ? (
              <p data-test="about-der-error" style={{ color: 'var(--der-danger-ink)' }}>
                Could not read: {err}
              </p>
            ) : !h ? (
              <p data-test="about-der-loading" style={{ color: 'var(--der-ink-500)' }}>
                Reading edge health…
              </p>
            ) : (
              <dl style={DL}>
                <dt>Service</dt>
                <dd data-test="about-der-service">{h.service}</dd>
                <dt>Status</dt>
                <dd data-test="about-der-status">{h.status}</dd>
                <dt>DER version</dt>
                <dd data-test="about-der-version"><code>{h.version}</code></dd>
                <dt>DHIS2 integrated</dt>
                <dd data-test="about-der-integrated">
                  {h.dhis2Integrated ? 'yes' : 'no'}
                </dd>
                <dt>DHIS2 reference</dt>
                <dd data-test="about-der-dhis2-version">
                  <code>{h.dhis2Reference?.version ?? '—'}</code>
                </dd>
                <dt>Last probe</dt>
                <dd data-test="about-der-timestamp"><code>{h.timestamp}</code></dd>
              </dl>
            )}
          </section>

          <section style={ASIDE_CARD}>
            <h2 style={ASIDE_HEAD}>Project</h2>
            <dl style={DL}>
              <dt>Programme</dt>
              <dd>MSDCSE, Makerere University</dd>
              <dt>Licence</dt>
              <dd>Open source</dd>
              <dt>Tracks</dt>
              <dd>DHIS2 2.41 – 2.44</dd>
              <dt>Peer protocol</dt>
              <dd><code>DPP/1</code></dd>
            </dl>
          </section>

          <section style={ASIDE_CARD}>
            <h2 style={ASIDE_HEAD}>Support</h2>
            <p style={ASIDE_TEXT}>
              Operator help and troubleshooting live on the{' '}
              <Link to="/help" data-test="about-der-help-link" style={LINK}>
                Help &amp; documentation
              </Link>{' '}
              page. For questions this edge can't answer, contact
              the facility administrator through the email they
              gave you at sign-in.
            </p>
          </section>
        </aside>
      </div>
    </div>
  );
}

function Section({ title, body }: { title: ReactNode; body: ReactNode }): JSX.Element {
  return (
    <section style={SECTION}>
      <h2 style={SECTION_TITLE}>{title}</h2>
      <div style={SECTION_BODY}>{body}</div>
    </section>
  );
}

/* --- styles --- */

const PAGE: React.CSSProperties = {
  display: 'grid',
  gridTemplateRows: 'auto 1fr',
  gap: 24,
  minHeight: 'calc(100vh - 132px)',
  padding: '0 0 12px',
};

const HEADER: React.CSSProperties = {
  background: 'var(--der-surface)',
  borderBottom: '1px solid var(--der-border-subtle)',
  padding: '20px 0 24px',
};

const HEADER_INNER: React.CSSProperties = {
  maxWidth: 1200,
  margin: '0 auto',
  padding: '0 32px',
};

const EYEBROW: React.CSSProperties = {
  margin: 0,
  fontSize: 12,
  letterSpacing: '0.12em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-brand-500)',
};

const TITLE: React.CSSProperties = {
  margin: '4px 0 12px',
  fontSize: 32,
  lineHeight: 1.15,
  fontWeight: 600,
  letterSpacing: '-0.015em',
  color: 'var(--der-ink-900)',
};

const LEDE: React.CSSProperties = {
  margin: 0,
  maxWidth: 820,
  fontSize: 16,
  lineHeight: 1.65,
  color: 'var(--der-ink-700)',
};

const GRID: React.CSSProperties = {
  maxWidth: 1200,
  width: '100%',
  margin: '0 auto',
  padding: '0 32px',
  display: 'grid',
  gridTemplateColumns: 'minmax(0, 1fr) 320px',
  gap: 48,
  alignItems: 'start',
};

const PROSE: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 28,
  color: 'var(--der-ink-800)',
  fontSize: 14.5,
  lineHeight: 1.7,
};

const SECTION: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
};

const SECTION_TITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 18,
  fontWeight: 600,
  color: 'var(--der-ink-900)',
  letterSpacing: '-0.005em',
  paddingBottom: 6,
  borderBottom: '1px solid var(--der-border-subtle)',
};

const SECTION_BODY: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 12,
};

const ASIDE: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 16,
  position: 'sticky',
  top: 12,
};

const ASIDE_CARD: React.CSSProperties = {
  background: 'var(--der-surface-raised, #f8fafc)',
  border: '1px solid var(--der-border-subtle)',
  padding: '14px 16px',
};

const ASIDE_HEAD: React.CSSProperties = {
  margin: '0 0 10px',
  fontSize: 11,
  letterSpacing: '0.1em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const ASIDE_TEXT: React.CSSProperties = {
  margin: 0,
  fontSize: 13.5,
  lineHeight: 1.6,
  color: 'var(--der-ink-700)',
};

const DL: React.CSSProperties = {
  margin: 0,
  display: 'grid',
  gridTemplateColumns: 'auto 1fr',
  rowGap: 6,
  columnGap: 16,
  fontSize: 13,
};

const LINK: React.CSSProperties = {
  color: 'var(--der-brand-500)',
  fontWeight: 600,
};
