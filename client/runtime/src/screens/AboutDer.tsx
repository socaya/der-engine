import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/**
 * About DER — single-document Docusaurus-style page. Shares the
 * reading experience of /help: breadcrumb at the top, large title,
 * long-form body, right-rail auto-generated TOC keyed off H2s.
 * Content follows the DER proposal (Stephen Ocaya, Plan B,
 * Makerere University, December 2026).
 */
export function AboutDer({ api = edgeApi }: AboutDerProps = {}): JSX.Element {
  const [h, setH] = useState<HealthResponse | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const bodyRef = useRef<HTMLElement | null>(null);
  const contentRef = useRef<HTMLDivElement | null>(null);
  const [toc, setToc] = useState<Array<{ id: string; label: string }>>([]);
  const [activeAnchor, setActiveAnchor] = useState<string | null>(null);

  useEffect(() => {
    api.health()
      .then((r) => setH(r))
      .catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, [api]);

  useLayoutEffect(() => {
    if (!contentRef.current) return;
    const h2s = Array.from(contentRef.current.querySelectorAll('h2'));
    const items: Array<{ id: string; label: string }> = [];
    for (const el of h2s) {
      const label = (el.textContent ?? '').trim();
      if (!label) continue;
      const id = `h-${label.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '')}`;
      el.id = id;
      items.push({ id, label });
    }
    setToc(items);
    setActiveAnchor(items[0]?.id ?? null);
  }, []);

  useEffect(() => {
    const scroller = bodyRef.current;
    if (!scroller || toc.length === 0) return;
    const onScroll = (): void => {
      let current: string | null = null;
      for (const item of toc) {
        const el = document.getElementById(item.id);
        if (!el) continue;
        const rect = el.getBoundingClientRect();
        const parentRect = scroller.getBoundingClientRect();
        if (rect.top - parentRect.top < 120) current = item.id;
      }
      if (current && current !== activeAnchor) setActiveAnchor(current);
    };
    scroller.addEventListener('scroll', onScroll);
    return () => scroller.removeEventListener('scroll', onScroll);
  }, [toc, activeAnchor]);

  return (
    <div className="der-about" data-test="about-der" style={PAGE}>
      <main style={BODY} ref={bodyRef}>
        <article style={CONTENT}>
          <div ref={contentRef}>
            <nav aria-label="Breadcrumb" style={BREADCRUMB}>
              <span style={BREADCRUMB_ITEM}>Help</span>
              <span style={BREADCRUMB_SEP}>›</span>
              <span style={BREADCRUMB_CURRENT}>About DER</span>
            </nav>

            <header style={HEADER}>
              <h1 data-test="about-der-heading" style={TITLE}>
                DHIS2 Edge Runtime
              </h1>
              <p style={SUMMARY}>
                A conflict-aware DHIS2 Edge Runtime (DER) for
                offline-first distributed workflows.
              </p>
              <p style={LEDE}>
                Distributed DHIS2 workflows — where several authorised
                users at the same organisational site contribute to a
                shared record over time — are interrupted when the
                central server or the wide-area network becomes
                inaccessible. DER is an edge runtime that keeps these
                workflows running during such interruptions, and then
                reconciles the work with central DHIS2 when access
                returns.
              </p>
            </header>

            <Section title="Purpose">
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
            </Section>

            <Section title="Design principles">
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
            </Section>

            <Section title="Representative workflows">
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
            </Section>

            <Section title="Scope">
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
              <p>Explicit non-goals of the DER proposal:</p>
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
              <p>
                Peer communication provides a <em>bounded</em>{' '}
                continuity mechanism rather than unrestricted
                server-independent operation. Findings apply to the
                selected DHIS2 release, workflows, hardware and
                experimental conditions.
              </p>
            </Section>

            <Section title="Evaluation dimensions">
              <p>
                DER is evaluated along four interlocking dimensions.
                These frame both the built-in diagnostics and the
                experimental scenarios in the project&apos;s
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
            </Section>

            <Section title="Interoperability">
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
            </Section>

            <Section title="This edge">
              {err ? (
                <p data-test="about-der-error" style={{ color: 'var(--der-danger-ink)' }}>
                  Could not read: {err}
                </p>
              ) : !h ? (
                <p data-test="about-der-loading" style={{ color: 'var(--der-ink-500)' }}>
                  Reading edge health…
                </p>
              ) : (
                <div data-test="about-der-card">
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
                </div>
              )}
            </Section>

            <Section title="Project">
              <dl style={DL}>
                <dt>Author</dt>
                <dd>Stephen Ocaya</dd>
                <dt>Programme</dt>
                <dd>MSDCSE Plan B, Makerere University</dd>
                <dt>Proposal</dt>
                <dd>December 2026</dd>
                <dt>DHIS2 target</dt>
                <dd>2.43 (reference release)</dd>
                <dt>Methodology</dt>
                <dd>Design Science Research · FEDS</dd>
              </dl>
            </Section>

            <Section title="Support">
              <p>
                Operator help and troubleshooting live on the{' '}
                <Link to="/help" data-test="about-der-help-link"
                      style={{ color: 'var(--der-mak-navy, #002147)', fontWeight: 700, borderBottom: '2px solid var(--der-mak-gold, #FFCC00)' }}>
                  Help &amp; documentation
                </Link>{' '}
                page. For issues outside what the Help topics cover,
                reach the implementation team at{' '}
                <a href="mailto:support@der.local"
                   style={{ color: 'var(--der-mak-navy, #002147)', fontWeight: 700, borderBottom: '2px solid var(--der-mak-gold, #FFCC00)' }}>
                  support@der.local
                </a>.
              </p>
            </Section>
          </div>
        </article>

        <aside aria-label="On this page" style={TOC}>
          {toc.length > 0 && (
            <>
              <p style={TOC_HEAD}>On this page</p>
              <ul style={TOC_LIST}>
                {toc.map((item) => (
                  <li key={item.id}>
                    <a href={`#${item.id}`}
                       onClick={(e) => {
                         e.preventDefault();
                         const el = document.getElementById(item.id);
                         if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });
                         setActiveAnchor(item.id);
                       }}
                       style={{
                         ...TOC_LINK,
                         ...(item.id === activeAnchor ? TOC_LINK_ACTIVE : null),
                       }}>
                      {item.label}
                    </a>
                  </li>
                ))}
              </ul>
            </>
          )}
        </aside>
      </main>
    </div>
  );
}

function Section({ title, children }: { title: ReactNode; children: ReactNode }): JSX.Element {
  return (
    <section style={SECTION}>
      <h2 style={SECTION_TITLE}>{title}</h2>
      <div style={SECTION_BODY}>{children}</div>
    </section>
  );
}

/* ================= STYLES ================= */

const PAGE: React.CSSProperties = {
  display: 'grid',
  gridTemplateRows: '1fr',
  minHeight: 'calc(100vh - 132px)',
  padding: '8px 4px',
  background: 'var(--der-canvas, #f4f6f9)',
};

const BODY: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: 'minmax(0, 1fr) 220px',
  gap: 24,
  padding: '0 24px',
  minHeight: 0,
  overflowY: 'auto',
};

const CONTENT: React.CSSProperties = {
  background: 'var(--der-surface)',
  border: '1px solid var(--der-border-subtle)',
  borderRadius: 6,
  padding: '32px 48px 24px',
  overflowY: 'auto',
  minHeight: 0,
  lineHeight: 1.72,
  color: 'var(--der-ink-800)',
  maxWidth: 820,
  margin: '0 auto',
  width: '100%',
};

const BREADCRUMB: React.CSSProperties = {
  display: 'flex', alignItems: 'center', gap: 6,
  fontSize: 12.5,
  color: 'var(--der-ink-500)',
  marginBottom: 14,
};
const BREADCRUMB_ITEM: React.CSSProperties = { color: 'var(--der-ink-500)' };
const BREADCRUMB_SEP: React.CSSProperties = { color: 'var(--der-ink-300)' };
const BREADCRUMB_CURRENT: React.CSSProperties = {
  color: 'var(--der-mak-navy, #002147)', fontWeight: 700,
};

const HEADER: React.CSSProperties = {
  marginBottom: 20,
  paddingBottom: 14,
  borderBottom: '1px solid var(--der-border-subtle)',
};

const TITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 32,
  fontWeight: 700,
  color: 'var(--der-mak-navy, #002147)',
  letterSpacing: '-0.02em',
  lineHeight: 1.15,
};

const SUMMARY: React.CSSProperties = {
  margin: '10px 0 0',
  fontSize: 16,
  color: 'var(--der-ink-700)',
  lineHeight: 1.55,
  fontStyle: 'italic',
};

const LEDE: React.CSSProperties = {
  margin: '14px 0 0',
  fontSize: 15,
  color: 'var(--der-ink-800)',
  lineHeight: 1.72,
};

const SECTION: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
  margin: '28px 0 0',
};

const SECTION_TITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 22,
  fontWeight: 700,
  color: 'var(--der-mak-navy, #002147)',
  letterSpacing: '-0.01em',
  borderLeft: '3px solid var(--der-mak-gold, #FFCC00)',
  paddingLeft: 12,
};

const SECTION_BODY: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
  fontSize: 15,
};

const DL: React.CSSProperties = {
  margin: 0,
  display: 'grid',
  gridTemplateColumns: 'auto 1fr',
  rowGap: 6,
  columnGap: 24,
  fontSize: 14,
};

const TOC: React.CSSProperties = {
  position: 'sticky',
  top: 8,
  alignSelf: 'start',
  paddingTop: 36,
  overflowY: 'auto',
  maxHeight: 'calc(100vh - 160px)',
};
const TOC_HEAD: React.CSSProperties = {
  margin: '0 0 8px',
  fontSize: 11,
  letterSpacing: '0.1em',
  textTransform: 'uppercase',
  fontWeight: 700,
  color: 'var(--der-ink-700)',
};
const TOC_LIST: React.CSSProperties = {
  listStyle: 'none',
  margin: 0,
  padding: 0,
  display: 'flex',
  flexDirection: 'column',
  gap: 4,
  borderLeft: '1px solid var(--der-border-subtle)',
};
const TOC_LINK: React.CSSProperties = {
  display: 'block',
  padding: '4px 10px',
  marginLeft: -1,
  borderLeft: '1px solid transparent',
  color: 'var(--der-ink-500)',
  fontSize: 13,
  lineHeight: 1.4,
  textDecoration: 'none',
};
const TOC_LINK_ACTIVE: React.CSSProperties = {
  color: 'var(--der-brand-500)',
  borderLeftColor: 'var(--der-brand-500)',
  fontWeight: 600,
};
