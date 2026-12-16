import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/**
 * About DER — full-page project profile, aligned to the DER
 * proposal (Stephen Ocaya, Plan B, Makerere University, Nov 2026):
 * "A Conflict-Aware DHIS2 Edge Runtime (DER) for Offline-First
 * Distributed Workflows". Terminology, scope boundaries and
 * component names follow the proposal verbatim where applicable.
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
          <p style={SUBTITLE}>
            A conflict-aware DHIS2 Edge Runtime (DER) for offline-first
            distributed workflows.
          </p>
          <p style={LEDE}>
            Distributed DHIS2 workflows — where several authorised users
            at the same organisational site contribute to a shared record
            over time — are interrupted when the central server or the
            wide-area network becomes inaccessible. DER is an edge
            runtime that keeps these workflows running during such
            interruptions, and then reconciles the work with central
            DHIS2 when access is restored.
          </p>
        </div>
      </header>

      <div style={GRID}>
        <main style={PROSE}>
          <Section
            title="Purpose"
            body={<>
              <p>
                The purpose of DER is to develop a conflict-aware
                DHIS2 Edge Runtime for continuity of distributed
                workflows during interruptions in access to shared
                DHIS2 data and application services. It supports{' '}
                <em>offline-first execution of selected distributed
                workflows</em> within an organisational site, without
                modifying the DHIS2 core, so that authorised users
                can continue work using locally available information
                during network and server interruptions.
              </p>
              <p>
                Central DHIS2 remains authoritative for consolidated
                records and centrally managed metadata. Local workflow
                completion is kept distinct from successful central
                synchronisation: validated records are exchanged with
                central DHIS2 through supported Web APIs when
                connectivity is available, and conflicts that cannot
                be resolved automatically remain available for
                authorised review.
              </p>
            </>}
          />

          <Section
            title="Design principles"
            body={<>
              <p>
                Seven principles shape every interface and server-side
                decision inside DER:
              </p>
              <ul>
                <li>
                  <strong>Edge computing and local-first.</strong>{' '}
                  Shared data and application services are provided
                  within an organisational site. Each site synchronises
                  independently with central DHIS2 over a WAN
                  connection; direct inter-site replication is not
                  assumed.
                </li>
                <li>
                  <strong>No modification of the DHIS2 core.</strong>{' '}
                  DER preserves DHIS2 data identities, relationships,
                  access restrictions and validation rules. It
                  consumes supported DHIS2 Web APIs rather than
                  altering the server.
                </li>
                <li>
                  <strong>Workflow completion ≠ central synchronisation.</strong>{' '}
                  These are separate events and must be assessed
                  separately. Outcomes are reported as accepted,
                  rejected, pending or requiring review.
                </li>
                <li>
                  <strong>Conflict-aware, not merely convergent.</strong>{' '}
                  DER distinguishes complementary workflow
                  contributions from incompatible updates, validation
                  violations, and inconsistencies in workflow
                  execution. Agreement between records does not
                  necessarily mean the resulting data are valid.
                </li>
                <li>
                  <strong>Authorisation is application-level.</strong>{' '}
                  Service discovery and network connectivity do not
                  establish permission to access or modify application
                  data. Authorisation, data protection and operation
                  traceability remain application-level concerns.
                </li>
                <li>
                  <strong>Data and metadata synchronise separately.</strong>{' '}
                  Pending contributions are revalidated where relevant
                  configurations or permissions change.
                </li>
                <li>
                  <strong>Recoverable synchronisation.</strong>{' '}
                  Every operation retains a unique identifier,
                  originating user and device, target object, base
                  revision and applicable metadata context so uncertain
                  submission outcomes can be checked before retrying.
                </li>
              </ul>
            </>}
          />

          <Section
            title="Representative workflows"
            body={<>
              <p>
                DER demonstrates offline-first continuity on three
                representative DHIS2 workflow shapes that together
                exercise the main points of the DHIS2 data model:
              </p>
              <ol>
                <li>
                  <strong>Aggregate reporting.</strong> A shared data
                  set whose sections are completed by different users
                  within the site, each contribution assembled into a
                  DHIS2-compatible data-value set.
                </li>
                <li>
                  <strong>Event capture.</strong> A programme event
                  with partial contributions from different users
                  (e.g. clerk captures demographics; nurse captures
                  measurements), assembled into a single event.
                </li>
                <li>
                  <strong>Tracker follow-up.</strong> A tracked entity
                  linked to an enrolment and at least three
                  program-stage events over time, contributed to by
                  users at different roles.
                </li>
              </ol>
            </>}
          />

          <Section
            title="Scope"
            body={<>
              <p>
                In scope for DER is everything a site needs to capture,
                validate and reconcile the selected distributed
                workflows: a configurable workflow engine, shared
                local data services, a durable operation journal, a
                conflict management subsystem, authorised peer
                communication for bounded continuity during server
                unavailability, and recoverable synchronisation with
                central DHIS2 through supported Web APIs.
              </p>
              <p style={{ marginTop: 10, marginBottom: 4 }}>
                Explicit non-goals of the DER proposal:
              </p>
              <ul>
                <li>Modifying the DHIS2 core.</li>
                <li>Covering the full DHIS2 functionality — only the selected workflows.</li>
                <li>Comprehensive analytics development.</li>
                <li>Clinical decision-making.</li>
                <li>Nationwide deployment.</li>
                <li>Unrestricted peer or inter-site replication.</li>
                <li>Community-cloud implementation.</li>
                <li>Automatic edge-node failover.</li>
              </ul>
              <p style={{ marginTop: 10 }}>
                Peer communication provides a <em>bounded</em>{' '}
                continuity mechanism rather than unrestricted
                server-independent operation. Findings apply to the
                selected DHIS2 release, workflows, hardware and
                experimental conditions.
              </p>
            </>}
          />

          <Section
            title="Evaluation dimensions"
            body={<>
              <p>
                DER is evaluated along four interlocking dimensions.
                These frame both the built-in diagnostics and the
                experimental scenarios in the project's
                requirements-traceability matrix.
              </p>
              <ul>
                <li>
                  <strong>Workflow continuity</strong> — do authorised
                  users at the site continue to make progress through
                  a workflow during WAN interruption, temporary
                  DER-Server unavailability, and partial restoration?
                </li>
                <li>
                  <strong>Execution correctness</strong> — are
                  workflow states advanced only when dependencies and
                  authorisation permit, and only with contributions
                  that respect validation and program rules?
                </li>
                <li>
                  <strong>Data integrity</strong> — are duplicate
                  submissions, competing updates, uncertain
                  acknowledgements and metadata evolution handled
                  without silently overwriting newer values?
                </li>
                <li>
                  <strong>Recovery</strong> — after an interruption,
                  does the system reconcile independently retained or
                  peer-exchanged contributions, reporting outcomes
                  accurately as accepted, rejected, pending or
                  requiring review?
                </li>
              </ul>
            </>}
          />

          <Section
            title="Interoperability"
            body={<>
              <p>
                DER targets the DHIS2 Web API as the integration
                contract with central DHIS2. Compatibility with
                DHIS2 application services is informed by the Web
                API and App Runtime Data Engine specifications. The
                DHIS2 data model is preserved — data element,
                category option combination, attribute option
                combination, organisation unit and period for
                aggregate records; event identities for events;
                tracked entities, enrolments and program-stage
                events for Tracker.
              </p>
              <p>
                Local service discovery inside a site follows the
                IETF Multicast DNS (RFC&nbsp;6762) and DNS-based
                Service Discovery (RFC&nbsp;6763) specifications,
                with authorisation enforced at the application
                layer. Product-quality attributes are organised
                against ISO/IEC&nbsp;25010:2023 — functional
                suitability, compatibility, reliability, security,
                performance efficiency.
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
              <dt>Author</dt>
              <dd>Stephen Ocaya</dd>
              <dt>Programme</dt>
              <dd>MSDCSE Plan B, Makerere University</dd>
              <dt>Proposal</dt>
              <dd>November 2026</dd>
              <dt>DHIS2 target</dt>
              <dd>2.43 (reference release)</dd>
              <dt>Methodology</dt>
              <dd>Design Science Research · FEDS</dd>
            </dl>
          </section>

          <section style={ASIDE_CARD}>
            <h2 style={ASIDE_HEAD}>Support</h2>
            <p style={ASIDE_TEXT}>
              Operator help and troubleshooting live on the{' '}
              <Link to="/help" data-test="about-der-help-link" style={LINK}>
                Help &amp; documentation
              </Link>{' '}
              page. For questions this edge can&apos;t answer,
              contact the site administrator through the email they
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
  margin: '4px 0 6px',
  fontSize: 32,
  lineHeight: 1.15,
  fontWeight: 600,
  letterSpacing: '-0.015em',
  color: 'var(--der-ink-900)',
};

const SUBTITLE: React.CSSProperties = {
  margin: '0 0 14px',
  maxWidth: 820,
  fontSize: 17,
  lineHeight: 1.4,
  color: 'var(--der-ink-700)',
  fontStyle: 'italic',
};

const LEDE: React.CSSProperties = {
  margin: 0,
  maxWidth: 820,
  fontSize: 15.5,
  lineHeight: 1.65,
  color: 'var(--der-ink-800)',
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
