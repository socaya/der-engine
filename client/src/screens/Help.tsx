import { useMemo, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';

/**
 * Operator help & documentation hub.
 *
 * Two-pane viewport-fitting layout: a grouped topic rail on the
 * left, an inline content panel on the right. No "jump to app"
 * shortcuts — operators already have those in the launcher. This
 * page is for *reading*: what DER is, how to use the capture flows,
 * how to recover when something's wrong, what the admin side owns.
 *
 * Content is static Markdown-style ReactNode so a tablet with no
 * uplink still has the full docs. The build / version appears on
 * /help/about via the health probe.
 */
export function Help(): JSX.Element {
  const [activeId, setActiveId] = useState<string>(TOPICS[0]!.id);
  const [query, setQuery] = useState('');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return TOPICS;
    return TOPICS.filter((t) =>
      t.title.toLowerCase().includes(q)
      || t.summary.toLowerCase().includes(q)
      || t.keywords.some((k) => k.toLowerCase().includes(q)));
  }, [query]);

  const active = TOPICS.find((t) => t.id === activeId) ?? TOPICS[0]!;
  const groups = useMemo(() => {
    const out = new Map<string, Topic[]>();
    for (const t of filtered) {
      const arr = out.get(t.group) ?? [];
      arr.push(t);
      out.set(t.group, arr);
    }
    return Array.from(out.entries());
  }, [filtered]);

  return (
    <div className="der-help" data-test="help-root" style={PAGE}>
      <header style={HEADER}>
        <div>
          <p style={EYEBROW}>Documentation &amp; support</p>
          <h1 style={TITLE}>Help</h1>
        </div>
        <input
          type="search"
          value={query}
          placeholder="Search topics"
          data-test="help-search"
          aria-label="Search help topics"
          onChange={(e) => setQuery(e.target.value)}
          style={SEARCH}
        />
      </header>

      <div style={BODY}>
        <nav aria-label="Help topics" style={RAIL}>
          {groups.length === 0 ? (
            <p style={RAIL_EMPTY} data-test="help-topics-empty">
              No topics match “{query}”.
            </p>
          ) : groups.map(([group, topics]) => (
            <section key={group} data-test={`help-group-${slug(group)}`}>
              <h2 style={RAIL_GROUP}>{group}</h2>
              <ul style={RAIL_LIST}>
                {topics.map((t) => (
                  <li key={t.id}>
                    <button
                      type="button"
                      data-test={`help-topic-${t.id}`}
                      onClick={() => setActiveId(t.id)}
                      style={{
                        ...RAIL_BTN,
                        ...(t.id === activeId ? RAIL_BTN_ACTIVE : null),
                      }}>
                      {t.title}
                    </button>
                  </li>
                ))}
              </ul>
            </section>
          ))}
        </nav>

        <article aria-labelledby="help-content-title"
                 data-test="help-content"
                 style={CONTENT}>
          <header style={CONTENT_HEAD}>
            <p style={CONTENT_EYEBROW}>{active.group}</p>
            <h2 id="help-content-title"
                data-test="help-content-title"
                style={CONTENT_TITLE}>
              {active.title}
            </h2>
            <p style={CONTENT_SUMMARY}>{active.summary}</p>
          </header>
          <div style={CONTENT_BODY}>{active.body}</div>
          {active.seeAlso && active.seeAlso.length > 0 && (
            <footer style={CONTENT_SEEALSO}
                    data-test="help-content-seealso">
              <h3 style={SEEALSO_HEAD}>See also</h3>
              <ul style={SEEALSO_LIST}>
                {active.seeAlso
                  .map((id) => TOPICS.find((t) => t.id === id))
                  .filter((t): t is Topic => t != null)
                  .map((t) => (
                    <li key={t.id}>
                      <button type="button"
                              data-test={`help-seealso-${t.id}`}
                              onClick={() => setActiveId(t.id)}
                              style={SEEALSO_BTN}>
                        {t.title}
                        <span style={SEEALSO_GROUP}> · {t.group}</span>
                      </button>
                    </li>
                  ))}
              </ul>
            </footer>
          )}
        </article>
      </div>

      <footer style={FOOTER}>
        <span>
          Build &amp; version info on{' '}
          <Link to="/help/about" data-test="help-about-link"
                style={LINK}>About DER</Link>.
        </span>
        <span>
          Still stuck?{' '}
          <a href="mailto:support@der.local"
             data-test="help-contact-support"
             style={LINK}>
            Email the edge administrator
          </a>{' '}
          with a short description and the time it happened.
        </span>
      </footer>
    </div>
  );
}

/* ================= TOPIC DATA ================= */

interface Topic {
  readonly id: string;
  readonly group: TopicGroup;
  readonly title: string;
  readonly summary: string;
  readonly keywords: readonly string[];
  readonly body: ReactNode;
  /** IDs of related topics shown in a "See also" footer. */
  readonly seeAlso?: readonly string[];
}

type TopicGroup = 'Start here' | 'Field capture' | 'Keep syncing'
  | 'Devices & peers' | 'Server & administration'
  | 'DHIS2 integration' | 'Troubleshooting' | 'Reference';

/** Inline callout box — Note / Tip / Warning / Example. Used sparingly
 *  inside topic bodies to flag pointers that interrupt the reading
 *  flow (preconditions, pitfalls, worked examples). */
function Callout({
  tone, title, children,
}: {
  tone: 'note' | 'tip' | 'warning' | 'example';
  title?: string;
  children: ReactNode;
}): JSX.Element {
  const palette = CALLOUT_PALETTE[tone];
  const label = title ?? CALLOUT_LABEL[tone];
  return (
    <aside style={{
      margin: '12px 0',
      padding: '10px 14px',
      borderLeft: `3px solid ${palette.bar}`,
      background: palette.bg,
      color: 'var(--der-ink-800)',
      fontSize: 13.5,
      lineHeight: 1.55,
    }}>
      <strong style={{
        display: 'block',
        marginBottom: 4,
        fontSize: 11,
        letterSpacing: '0.08em',
        textTransform: 'uppercase',
        color: palette.ink,
      }}>{label}</strong>
      {children}
    </aside>
  );
}

const CALLOUT_LABEL = {
  note: 'Note',
  tip: 'Tip',
  warning: 'Warning',
  example: 'Example',
} as const;

const CALLOUT_PALETTE: Record<
  'note' | 'tip' | 'warning' | 'example',
  { bar: string; bg: string; ink: string }
> = {
  note:    { bar: 'var(--der-primary-ink, #0b3d70)', bg: 'var(--der-primary-wash, #f0f6fd)', ink: 'var(--der-primary-ink, #0b3d70)' },
  tip:     { bar: 'var(--der-success-ink, #126b42)', bg: 'var(--der-success-soft, #e7f6ee)', ink: 'var(--der-success-ink, #126b42)' },
  warning: { bar: 'var(--der-warning-ink, #8f5708)', bg: 'var(--der-warning-wash, #fef8eb)', ink: 'var(--der-warning-ink, #8f5708)' },
  example: { bar: 'var(--der-ink-500, #52627a)',     bg: 'var(--der-surface-muted, #edf1f7)', ink: 'var(--der-ink-700, #334561)' },
};

/* H3 helper — keeps every topic's in-body subheadings consistent. */
function SubHeading({ children }: { children: ReactNode }): JSX.Element {
  return (
    <h3 style={{
      margin: '20px 0 6px',
      fontSize: 14,
      fontWeight: 600,
      letterSpacing: '0.01em',
      color: 'var(--der-ink-900)',
    }}>{children}</h3>
  );
}

/* Table styles used by the Quick reference topic. Declared before
 * TOPICS so the body JSX can reference them at module load. */
const TABLE: React.CSSProperties = {
  width: '100%',
  borderCollapse: 'collapse',
  marginTop: 8,
  fontSize: 13,
  background: 'var(--der-surface)',
};
const TH: React.CSSProperties = {
  textAlign: 'left',
  padding: '8px 10px',
  background: 'var(--der-surface-muted, #edf1f7)',
  borderBottom: '1px solid var(--der-border)',
  color: 'var(--der-ink-800)',
  fontSize: 12,
  letterSpacing: '0.04em',
};
const TD: React.CSSProperties = {
  padding: '7px 10px',
  borderBottom: '1px solid var(--der-border-subtle)',
  color: 'var(--der-ink-800)',
  verticalAlign: 'top',
};

const TOPICS: readonly Topic[] = [
  /* ============ Start here ============ */
  {
    id: 'what-is-der',
    group: 'Start here',
    title: 'What is DER?',
    summary: 'A conflict-aware DHIS2 Edge Runtime for offline-first execution of selected distributed workflows.',
    keywords: ['overview', 'edge', 'dhis2', 'offline', 'runtime', 'conflict-aware'],
    seeAlso: ['distributed-workflows', 'der-architecture', 'synchronisation', 'glossary'],
    body: (
      <>
        <p>
          DER — the <strong>DHIS2 Edge Runtime</strong> — is a
          conflict-aware edge runtime that supports offline-first
          execution of selected distributed DHIS2 workflows within
          an organisational site, without modifying the DHIS2 core.
        </p>

        <SubHeading>The problem DER addresses</SubHeading>
        <p>
          Distributed workflows — where several authorised users at
          a site contribute to a shared record over time — are
          interrupted when access to central DHIS2 is lost. A clerk
          captures a patient's demographics; a nurse captures the
          clinical observations; a supervisor approves the result.
          If any of those steps needs the central server to save,
          the whole workflow stalls when the uplink drops.
        </p>
        <p>
          DER keeps the workflow running during the interruption,
          preserves DHIS2 semantics while doing so, and reconciles
          the work with central DHIS2 when access returns.
        </p>

        <SubHeading>Local completion vs central acceptance</SubHeading>
        <p>
          Central DHIS2 remains authoritative for consolidated
          records and centrally managed metadata. Local workflow
          completion is kept distinct from successful central
          synchronisation — these are reported as separate outcomes
          on every write:
        </p>
        <ul>
          <li><strong>accepted</strong> — central DHIS2 took the contribution.</li>
          <li><strong>rejected</strong> — central refused it (with the server-provided reason).</li>
          <li><strong>pending</strong> — queued locally, not yet pushed.</li>
          <li><strong>requiring review</strong> — central replied but the outcome needs a human decision (typically a conflict).</li>
        </ul>

        <Callout tone="note">
          A workflow can be <em>complete at the site</em> while the
          corresponding writes are still <em>pending</em> upstream.
          Teams who need upstream acceptance before closing a shift
          should check Sync status before signing off.
        </Callout>
      </>
    ),
  },
  {
    id: 'der-architecture',
    group: 'Start here',
    title: 'DER Server, DER Clients and central DHIS2',
    summary: 'A site-level server with a shared local database, per-site client sessions, and recoverable sync to central DHIS2.',
    keywords: ['architecture', 'client', 'server', 'edge', 'components', 'site'],
    seeAlso: ['what-is-der', 'distributed-workflows', 'peer-mesh', 'admin-console'],
    body: (
      <>
        <p>
          A DER deployment at an organisational site has three
          interacting tiers:
        </p>
        <ul>
          <li>
            <strong>DER Server</strong> — the site-level component.
            It holds a shared local database and a synchronisation
            journal; runs workflow coordination, data processing,
            authorisation, validation and conflict management
            locally. It is the system of record for in-progress
            work until contributions are accepted centrally.
          </li>
          <li>
            <strong>DER Clients</strong> — client devices connect to
            the DER Server over LAN or a supported access point and
            host multiple concurrent authorised-user sessions.
            Previously provisioned clients retain application
            resources, metadata and queued operations, and can
            continue selected operations during temporary DER-Server
            unavailability.
          </li>
          <li>
            <strong>Central DHIS2</strong> — the authoritative
            upstream. DER exchanges validated records with central
            DHIS2 through supported Web APIs when connectivity is
            available. Each site synchronises independently; direct
            inter-site replication is not assumed.
          </li>
        </ul>
        <p>
          The DER Server's major subsystems are the{' '}
          <strong>configurable workflow engine</strong> (coordinates
          activities, dependencies and states), the{' '}
          <strong>shared local data services</strong> (make
          contributions by one user available to other authorised
          users within the site without prior central sync), the{' '}
          <strong>durable operation journal</strong> (local commits,
          pending submissions, transmission attempts,
          acknowledgements, rejections, unresolved operations), and
          the <strong>conflict management subsystem</strong>
          (version-aware comparisons with defined resolution rules).
          A separate administrator surface runs on the DER Server
          for configuration; the client app you&apos;re reading this
          in is for authorised users to capture.
        </p>
      </>
    ),
  },
  {
    id: 'signing-in',
    group: 'Start here',
    title: 'Signing in',
    summary: 'DER uses your DHIS2 credentials. First sign-in enrols the device; status gates writes.',
    keywords: ['login', 'auth', 'password', 'device enrolment', 'enrolment'],
    seeAlso: ['device-approval', 'welcome-page', 'ts-edge-unreachable'],
    body: (
      <>
        <p>
          Enter your DHIS2 username and password on the sign-in
          screen. If the site's org-unit binding is already set,
          DER puts you straight on the welcome page; otherwise an
          administrator needs to bind the edge to its organisation
          unit before you can capture.
        </p>
        <p>
          The first time you sign in on a device, DER enrols it with
          a one-shot token kept only as a server-side hash. Depending
          on the site's device-approval policy the administrator
          may need to move the device from <strong>PENDING</strong>{' '}
          to <strong>APPROVED</strong> before writes go through. Your
          current device state is visible in the top-right user menu
          under <strong>Session details</strong>.
        </p>
        <p>
          Sessions have server-side TTLs. If a session expires
          mid-use the client redirects to the sign-in screen the
          next time you perform a protected action, rather than
          silently failing. To change your password, open the
          top-right user menu → <strong>Change password</strong>; the
          policy (minimum length, required characters) appears as
          helper text under the new-password field.
        </p>
      </>
    ),
  },
  {
    id: 'distributed-workflows',
    group: 'Start here',
    title: 'Distributed workflows — DER\'s central capability',
    summary: 'Multiple authorised users at the same site contributing to a shared workflow record.',
    keywords: ['distributed', 'workflow', 'capability', 'contributions', 'representative'],
    seeAlso: ['workflow-runs', 'aggregate', 'programme-events', 'tracker-capture'],
    body: (
      <>
        <p>
          The capability DER is proposed to add to DHIS2 is
          <strong> continuity of distributed workflows</strong> — a
          workflow where several authorised users at the same
          organisational site contribute to a shared record over
          time (e.g. one user records demographics, another records
          measurements, a third approves the result). These
          workflows are the ones most disrupted when access to the
          central server is lost, and are the first-class concern of
          both the DER Server and the DER Client.
        </p>
        <p>
          DER demonstrates distributed-workflow continuity on three
          representative DHIS2 shapes:
        </p>
        <ol>
          <li>
            <strong>Aggregate reporting</strong> — a shared data
            set whose sections are completed by different users
            within the site.
          </li>
          <li>
            <strong>Event capture</strong> — a programme event
            with partial contributions from different users,
            assembled into one event.
          </li>
          <li>
            <strong>Tracker follow-up</strong> — a tracked entity
            linked to an enrolment and at least three program-stage
            events, contributed to by users at different roles.
          </li>
        </ol>
        <p>
          Everything else DER provides — the operation journal, the
          offline queue, the vault, peer communication, the sync
          policies, the admin surfaces — exists to keep these
          distributed workflows correct and recoverable. See the
          topics below for how each feature supports that goal.
        </p>
      </>
    ),
  },
  {
    id: 'welcome-page',
    group: 'Start here',
    title: 'The welcome page',
    summary: 'A status strip for you at a glance: bound site, pending work, quick starts.',
    keywords: ['home', 'dashboard', 'welcome', 'start'],
    seeAlso: ['drafts-and-resume', 'offline-mode', 'synchronisation'],
    body: (
      <>
        <p>
          The welcome page has five status cards and a primary
          Start-capture row. Each card is a signal, not a destination:
        </p>
        <ul>
          <li><strong>Bound to</strong> — which site / org unit this edge serves. Shown with the DHIS2 UID and org-unit path for admins.</li>
          <li><strong>Queued offline</strong> — writes waiting to leave this device. Click to inspect the Offline queue.</li>
          <li><strong>Local drafts</strong> — saved-but-not-submitted forms you can resume. Click to open Drafts.</li>
          <li><strong>Conflicts (needs me)</strong> — DHIS2 import conflicts awaiting operator review. These are the ones you must act on.</li>
          <li><strong>Retrying</strong> — writes the journal worker is replaying automatically. These usually resolve on their own.</li>
        </ul>
        <p>
          The <strong>Start capture</strong> row holds the three
          primary flows: events &amp; tracker, aggregate entry, and
          workflow capture. Everything else — status, storage,
          peers, DHIS2 integration — lives in the app launcher
          (grid icon, top-right).
        </p>
      </>
    ),
  },

  /* ============ Field capture ============ */
  {
    id: 'aggregate',
    group: 'Field capture',
    title: 'Capture an aggregate report',
    summary: 'Pick a dataset + period, fill the fields, submit. DER auto-saves drafts as you go.',
    keywords: ['aggregate', 'dataset', 'period', 'data entry'],
    seeAlso: ['drafts-and-resume', 'validation-on-client', 'synchronisation'],
    body: (
      <>
        <ol>
          <li>Open <strong>Aggregate entry</strong> (welcome page or app launcher).</li>
          <li>Pick a dataset the site reports on.</li>
          <li>
            Choose a reporting period. DER limits the picker to the
            dataset's supported period types (daily, weekly,
            weekly-Wednesday, bi-weekly, monthly, bi-monthly,
            quarterly, six-monthly, yearly, financial-year variants).
          </li>
          <li>
            Fill the fields. Validation runs inline — mandatory
            fields, min/max constraints, option sets, category
            option combinations. Values persist to a draft on blur
            so a browser crash doesn't lose work.
          </li>
          <li>
            Press <strong>Submit</strong>. The write lands in the
            local journal first; if central is reachable it's
            forwarded there too. If not, it queues and drains when
            connectivity returns.
          </li>
        </ol>
        <p>
          Multi-attribute datasets (finance / funder splits by
          attribute option combination) are supported; the client
          surfaces the AOC picker when the dataset's category combo
          requires one.
        </p>
      </>
    ),
  },
  {
    id: 'programme-events',
    group: 'Field capture',
    title: 'Capture programme events',
    summary: 'Standalone events — vaccinations, visits, sessions — recorded against your org unit.',
    keywords: ['event', 'program', 'programme', 'session', 'single-event'],
    body: (
      <>
        <p>
          Programme events live inside the DER <strong>Capture</strong>{' '}
          app. Open it from the welcome page or the launcher; the app
          loads with your bound organisation unit in scope so you
          don't have to re-pick it on every record.
        </p>
        <p>
          Pick a program, then a program stage, then an event date.
          Required fields are enforced before submit; program rules
          evaluated server-side decide which fields show, hide, or
          become compulsory. Submissions follow the same journal →
          outbox path as aggregate writes, so events captured during
          an outage queue locally and drain to central on reconnect.
        </p>
        <p>
          If the program is <em>workflow-bound</em> (an administrator
          has defined a capture-workflow for it), the Capture app
          opens the current step's form directly; you won't see a
          generic "new event" button. Who owns the next step is
          shown at the top of the form.
        </p>
      </>
    ),
  },
  {
    id: 'tracker-capture',
    group: 'Field capture',
    title: 'Enrol and follow up tracked entities',
    summary: 'Longitudinal cases — mother/child, index/contact, chronic patients — across visits.',
    keywords: ['tracker', 'tei', 'enrolment', 'follow-up', 'program'],
    body: (
      <>
        <p>
          Tracker is for records that live across multiple visits:
          mother-and-child pairs, index/contact relationships,
          chronic-care follow-ups. Open the Capture app, switch to
          the tracker program you need, and either search for an
          existing tracked-entity instance or enrol a new one.
        </p>
        <p>
          Once enrolled, the TEI dashboard lists the program stages
          (ANC visit 1, visit 2, …). Adding a stage event opens a
          form for that visit; completing it moves the TEI forward
          in the programme. Relationships between tracked entities
          (RelationshipType) attach at the TEI level, not the event
          level.
        </p>
        <p>
          Everything you capture queues locally first. The worker
          drains tracker writes through the DHIS2 Tracker API
          (<code>/api/tracker</code>) in batches, with partial-import
          conflict isolation so one bad TEI in a batch doesn't block
          the rest.
        </p>
      </>
    ),
  },
  {
    id: 'workflow-runs',
    group: 'Field capture',
    title: 'Workflow runs and step ownership',
    summary: 'Multi-step records route through specific devices or roles. Operators see only their step.',
    keywords: ['workflow', 'handoff', 'step', 'ownership', 'reassignment', 'run'],
    seeAlso: ['distributed-workflows', 'device-approval', 'ts-reassignment'],
    body: (
      <>
        <p>
          A <strong>workflow run</strong> is a single case — an ANC
          visit, a referral, an audit cycle, a procurement order —
          walked through a defined series of steps. Each step is
          owned by a role (operator, reviewer, admin) and optionally
          pinned to a specific device.
        </p>
        <p>
          When it is your step, the capture form opens editable.
          When it is someone else's, the form opens read-only with
          an explanation banner naming the owning role and device so
          you can see who to wait on. Submitting your step advances
          the run; the next owner sees it in their queue.
        </p>
        <p>
          If the current step's owner device has been revoked, the
          form shows a <strong>Needs reassignment</strong> banner
          and inputs stay disabled until an administrator picks a
          new owner. Reassignment happens in the admin console, not
          the client. Only APPROVED devices can own workflow steps —
          this is a server-enforced invariant, not a UI convenience.
        </p>
      </>
    ),
  },
  {
    id: 'drafts-and-resume',
    group: 'Field capture',
    title: 'Drafts and resume',
    summary: 'Every capture form auto-saves. Reopen Drafts to resume mid-form.',
    keywords: ['draft', 'resume', 'autosave', 'incomplete', 'save'],
    body: (
      <>
        <p>
          DER auto-saves a draft every time a capture field loses
          focus. The draft carries enough state to reopen the form
          with the values pre-filled, the chosen dataset/period/
          program/stage, and the current validation state.
        </p>
        <p>
          Open <strong>Drafts</strong> from the app launcher to see
          every saved form keyed to your user. Each row shows the
          draft title, kind (aggregate / event / tracker), and when
          it was last updated. The <em>Resume</em> link opens the
          relevant capture app with the draft loaded; <em>Discard</em>{' '}
          removes it after a confirm prompt.
        </p>
        <p>
          Drafts live in the local DER Storage vault — they survive
          tab closes, browser restarts, and even device reboots.
          They do <strong>not</strong> leave this device until you
          submit them, so a lost tablet means lost drafts. For
          anything long-lived, submit; the journal is the system of
          record.
        </p>
      </>
    ),
  },
  {
    id: 'validation-on-client',
    group: 'Field capture',
    title: 'Validation: program rules and validation rules',
    summary: 'Inline field-level validation + run-level progressive validation before submit.',
    keywords: ['validation', 'program rules', 'validation rules', 'progressive', 'inline'],
    body: (
      <>
        <p>
          DER evaluates two kinds of rules on capture:
        </p>
        <ul>
          <li>
            <strong>Program rules</strong> (per-field, per-event) —
            standard DHIS2 program-rule actions: show / hide / assign
            value / display error or warning / set mandatory. These
            run inline while you type.
          </li>
          <li>
            <strong>Validation rules</strong> (cross-field,
            cross-period) — the DHIS2 <code>/api/validationRules</code>{' '}
            semantics. These run at submit-time and compare operands
            (data elements with category and attribute option combos)
            over a period.
          </li>
        </ul>
        <p>
          For workflow runs, DER additionally runs{' '}
          <strong>progressive validation</strong> — rules can scope
          to a step or a subset of steps, so a validation error in a
          later step doesn't block capture of an earlier one. Errors
          surface per step in the run detail.
        </p>
      </>
    ),
  },

  /* ============ Keep syncing ============ */
  {
    id: 'offline-mode',
    group: 'Keep syncing',
    title: 'Working offline',
    summary: 'DER captures locally whenever the browser, edge, or central link drops. Writes queue and drain.',
    keywords: ['offline', 'queue', 'drain', 'pwa'],
    seeAlso: ['reachability-signals', 'drafts-queue-review', 'der-storage-vault'],
    body: (
      <>
        <p>
          DER is a progressive web app (PWA). When the browser goes
          offline (no interface, airplane mode, bad Wi-Fi), writes
          are intercepted by the service worker and stored in the
          local offline queue. The top-right <em>queued</em> chip
          shows how many are waiting.
        </p>
        <p>
          As soon as connectivity returns the queue drains
          automatically. You'll see the number count down;
          successful submissions move into <strong>Submitted
          review</strong> and, if central is integrated, land in
          central DHIS2. A failed drain stays in the queue with the
          last error message attached — read the error before
          contacting support, it usually names the central API's
          rejection reason.
        </p>
        <p>
          The PWA installs to the device home screen if the admin
          has enabled it. Once installed, DER works even when
          launched from the home icon without a network — the shell,
          the capture surfaces, and the local vault are fully
          offline-ready.
        </p>
      </>
    ),
  },
  {
    id: 'reachability-signals',
    group: 'Keep syncing',
    title: 'Reachability signals',
    summary: 'A three-state chip in the topbar separates browser, edge, and central reachability.',
    keywords: ['reachability', 'online', 'offline', 'chip', 'network', 'status'],
    body: (
      <>
        <p>
          <code>navigator.onLine</code> alone conflates three
          distinct things. DER polls the edge every 15 seconds and
          surfaces one of four states in the topbar:
        </p>
        <ul>
          <li><strong>Online</strong> (chip hidden) — browser, edge, and central all healthy.</li>
          <li><strong>Offline</strong> — this device has no network interface. Local capture works; nothing goes out.</li>
          <li><strong>DER edge offline</strong> — browser has a network, but the edge server isn't responding. Open <em>Sync status</em> or ask the admin to check the service.</li>
          <li><strong>Central offline</strong> — DER is up; central DHIS2 isn't integrated. Capture still works; the outbox will drain when central is back.</li>
        </ul>
        <p>
          The chip is informational, not a block. Captures never
          fail because of a reachability state — they queue. The
          chip just tells you <em>where</em> the problem is so you
          know who to call.
        </p>
      </>
    ),
  },
  {
    id: 'synchronisation',
    group: 'Keep syncing',
    title: 'Recoverable synchronisation',
    summary: 'DER reconciles with central DHIS2 on an administrator-chosen cadence, with recovery for uncertain outcomes.',
    keywords: ['sync', 'recoverable synchronisation', 'journal', 'batch', 'policy', 'reconciliation'],
    seeAlso: ['admin-sync-policy', 'offline-mode', 'ts-writes-failing'],
    body: (
      <>
        <p>
          Local workflow completion is kept distinct from successful
          central synchronisation. DER&apos;s journal batches validated
          contributions and reconciles them with central DHIS2 through
          supported Web APIs when connectivity is available, reporting
          outcomes as <em>accepted</em>, <em>rejected</em>,{' '}
          <em>pending</em>, or <em>requiring review</em>.
        </p>
        <p>
          Administrators choose the cadence per domain (aggregate
          data values, tracker, metadata), not system-wide. Four
          modes are supported:
        </p>
        <ul>
          <li><strong>Scheduled</strong> — batched reconciliation on a cron (default: every 5 minutes, bulk, partial-conflict isolation). The calmest option.</li>
          <li><strong>Instant</strong> — one contribution, one upstream call. Best when central is reliable and latency matters.</li>
          <li><strong>Manual</strong> — authorised user triggers the drain on demand. Useful for review-and-release workflows.</li>
          <li><strong>Paused</strong> — hold writes locally until explicitly released. For planned outages or migrations.</li>
        </ul>
        <p>
          Every operation retains a unique identifier, originating
          user and device, target object, base revision and
          applicable metadata context, so uncertain acknowledgements
          can be checked before retrying (preventing duplicate
          submissions). Within each mode, administrators also pick
          dispatch shape (bulk vs. single-request) and conflict
          isolation (PARTIAL vs. ALL) on bulk posts. PARTIAL means
          one bad record in a 200-row post doesn't reject the other
          199. See <strong>Admin: sync policy</strong>.
        </p>
      </>
    ),
  },
  {
    id: 'drafts-queue-review',
    group: 'Keep syncing',
    title: 'Drafts, queue, and submitted review',
    summary: 'Three screens for three states of your work: unsaved, queued, and submitted.',
    keywords: ['drafts', 'queue', 'review', 'submitted', 'states'],
    body: (
      <>
        <p>
          Three screens, three states of your work:
        </p>
        <ul>
          <li>
            <strong>Drafts</strong> holds in-progress forms you paused.
            Each row has a <em>Resume</em> link that reopens the capture
            screen with the fields pre-filled.
          </li>
          <li>
            <strong>Offline queue</strong> holds submissions this
            device has intercepted. Rows carry the attempt count and
            last error. Drains happen automatically on reconnect; the
            queue screen also lets you inspect the vault folder it
            persists to and (for admins) link / unlink an external
            vault.
          </li>
          <li>
            <strong>Submitted review</strong> lists writes that have
            been committed — locally or pushed to central — with the
            outcome tagged <em>locally-committed</em> or{' '}
            <em>pending-central</em>. Useful for day-end
            reconciliation before closing a shift.
          </li>
        </ul>
      </>
    ),
  },
  {
    id: 'der-storage-vault',
    group: 'Keep syncing',
    title: 'DER Storage vault',
    summary: 'The local-first data store behind drafts, offline queue, metadata cache, and peer state.',
    keywords: ['storage', 'vault', 'opfs', 'encrypted', 'sealed envelope'],
    body: (
      <>
        <p>
          Everything DER keeps on the device — drafts, the offline
          queue, the metadata snapshot cache, device enrolment keys,
          and peer session material — lives in the DER Storage
          vault. The vault uses the browser's Origin Private File
          System (OPFS) by default and falls back to IndexedDB (and
          finally to in-memory) on older browsers.
        </p>
        <p>
          When the DER Server's <code>DER_SECURITY_SECRET_KEY</code>{' '}
          is set, sensitive vault entries are sealed with an
          envelope-encryption scheme at rest; when unset (the
          default in local development), the sealing layer is a
          pass-through. Either way, nothing leaves the device until
          you submit — the vault is strictly local.
        </p>
        <p>
          Open <strong>DER Storage</strong> from the app launcher
          to see vault health, link or unlink an external vault
          folder, export a <code>.dervault</code> bundle for
          transfer, inspect browser storage quota, and review the
          container inventory. Admins see additional diagnostics for
          continuity and recovery.
        </p>
      </>
    ),
  },

  /* ============ Devices & peers ============ */
  {
    id: 'device-approval',
    group: 'Devices & peers',
    title: 'Device enrolment and approval',
    summary: 'Every DER device has a lifecycle: pending → approved → suspended / revoked.',
    keywords: ['device', 'enrolment', 'approval', 'revoked', 'suspended', 'pending'],
    seeAlso: ['signing-in', 'workflow-runs', 'ts-reassignment'],
    body: (
      <>
        <p>
          When you first sign in on a tablet, DER enrols the device
          in <strong>PENDING</strong>. If the site's policy
          requires approval, an administrator in the admin console
          moves it to <strong>APPROVED</strong>. Device states:
        </p>
        <ul>
          <li><strong>APPROVED</strong> — writes accepted. Can own workflow steps and participate in peer mesh.</li>
          <li><strong>PENDING</strong> — enrolled but not yet trusted. Reads allowed; writes gated by the admin's policy toggle.</li>
          <li><strong>SUSPENDED</strong> — temporarily paused. Operator sees a warning banner; writes blocked; status reversible.</li>
          <li><strong>REVOKED</strong> — terminal. Owned workflow runs flip to the <em>needs reassignment</em> state; peer sessions tear down.</li>
        </ul>
        <p>
          Status transitions publish a server-side event the
          workflow reconciler listens for: a revoke flips its owned
          runs to <code>DEVICE_REVOKED</code> inside one event cycle,
          and a re-approval clears the block. This is a
          server-enforced invariant, not a UI check.
        </p>
      </>
    ),
  },
  {
    id: 'peer-mesh',
    group: 'Devices & peers',
    title: 'Authorised peer communication',
    summary: 'LAN-only days: authorised peers exchange journal contributions directly for bounded continuity.',
    keywords: ['peer', 'mesh', 'p2p', 'pairing', 'lan', 'dpp', 'authorised'],
    seeAlso: ['manual-pairing', 'peer-crypto', 'ts-pairing-failed'],
    body: (
      <>
        <p>
          When the uplink to the DER Server is temporarily
          unavailable but two authorised DER Clients can still see
          each other on the LAN, they exchange operation-journal
          contributions directly over WebRTC (DPP/1, the DER peer
          protocol). This provides a <em>bounded continuity
          mechanism</em> so distributed workflows can keep moving
          during temporary server unavailability — not unrestricted
          server-independent operation.
        </p>
        <p>
          Service discovery inside the site uses Multicast DNS
          (RFC&nbsp;6762) and DNS-based Service Discovery
          (RFC&nbsp;6763). Discovery and connectivity alone do not
          establish permission: authorisation, data protection and
          operation traceability are enforced at the application
          layer on every exchanged contribution.
        </p>
        <p>
          Open <strong>Peer devices</strong> from the launcher to
          see incoming pairing offers, active peer sessions, and
          enrolled devices. Active sessions carry the current
          replicator state (journal, metadata, workflow handoff)
          and expose a <em>Flush</em> / <em>Close</em> affordance
          per session. The DER Server still holds the canonical
          journal — peer-exchanged contributions reconcile back to
          it when the server returns.
        </p>
      </>
    ),
  },
  {
    id: 'manual-pairing',
    group: 'Devices & peers',
    title: 'Manual peer pairing',
    summary: "First-time pairing with a QR code or copy-paste payload when the edge can't broker it.",
    keywords: ['pairing', 'qr', 'manual', 'peer', 'trust'],
    body: (
      <>
        <p>
          DER prefers brokered pairing: devices enrol through the
          edge, which hands out a mutual trust token. When the edge
          isn't reachable but two devices need to start collaborating
          immediately, they can pair manually.
        </p>
        <ol>
          <li>
            On the device initiating the session, open{' '}
            <strong>Peer devices → Manual pairing</strong> and
            display the pairing payload as a QR code.
          </li>
          <li>
            On the other device, scan the QR code or paste the
            payload. The device computes a challenge-response from
            the shared payload.
          </li>
          <li>
            Accept the incoming session on the initiator. Both
            devices derive a session key and begin DPP/1.
          </li>
        </ol>
        <p>
          Manual pairings are recorded locally so the edge can
          reconcile them (and revoke them) on reconnect. If a
          pairing was obtained from a compromised device, revoking
          that device at the edge tears down the session the next
          time the edge is reachable.
        </p>
      </>
    ),
  },
  {
    id: 'peer-crypto',
    group: 'Devices & peers',
    title: 'How peers authenticate',
    summary: 'Each enrolled device has a long-lived key-pair; peer sessions ride on a per-session derived key.',
    keywords: ['crypto', 'peer', 'authentication', 'keys', 'challenge', 'response'],
    body: (
      <>
        <p>
          Device enrolment generates a long-lived key-pair stored in
          the local vault. The public key registers with the edge;
          the private key never leaves the device.
        </p>
        <p>
          When two devices open a peer session, they exchange a
          challenge-response signed with their long-lived keys and
          derive a per-session symmetric key from the exchange. All
          DPP/1 frames in that session are authenticated with the
          per-session key.
        </p>
        <p>
          Journal records replicated over a peer session carry a
          <code>carrier_device_id</code> alongside the originating
          device's id, so on reconciliation the edge can distinguish
          "captured here and arrived directly" from "captured on
          another device and relayed via peer X." That provenance is
          surfaced in the admin audit log and in per-run drill-downs.
        </p>
      </>
    ),
  },

  /* ============ Server & administration ============ */
  {
    id: 'admin-console',
    group: 'Server & administration',
    title: 'Where the admin console lives',
    summary: 'DER Server has its own admin UI for workflows, users, devices, sync, backups and audit.',
    keywords: ['admin', 'server', 'console', 'management'],
    body: (
      <>
        <p>
          The DER Client (this app) is strictly for capture.
          Everything administrative lives in the separate{' '}
          <strong>DER admin console</strong> that an administrator
          opens directly on the edge server.
        </p>
        <p>
          The admin console is organised into eight top-level
          modules, aligned to the proposal: Home, Workflows, Local
          Data, Sync &amp; Outbox, Conflicts &amp; Review, Devices
          &amp; Peers, Central DHIS2, Settings &amp; System. Each
          module caps at five visible tabs; deeper tools (All runs,
          Import inbox, Assignments, Audit) are reachable via
          in-screen drill-down or direct URL.
        </p>
        <p>
          If you need something changed — a workflow template
          edited, a device approved, a sync policy flipped, a
          backup restored, a user role reassigned — ask your
          administrator. The client surfaces the <em>result</em> of
          those decisions, not the decisions themselves.
        </p>
      </>
    ),
  },
  {
    id: 'admin-workflows',
    group: 'Server & administration',
    title: 'Administering workflows',
    summary: 'Defining templates, assigning steps, reviewing runs — all in the admin console.',
    keywords: ['admin', 'workflow', 'template', 'step', 'assignment'],
    body: (
      <>
        <p>
          Workflow templates are authored in the admin console under{' '}
          <strong>Workflows → Templates</strong>. A template binds a
          DHIS2 data set, program, or program stage and defines a
          sequence of steps. Each step has:
        </p>
        <ul>
          <li>An owner role (operator, reviewer, admin).</li>
          <li>
            An optional owner device. Only APPROVED devices can own
            steps — the server rejects non-approved assignments with
            HTTP 422 <code>INVALID_DEVICE_ASSIGNMENT</code>, listing
            the offending device ids so the admin can re-pick in one
            attempt.
          </li>
          <li>A selection of the bound metadata's fields with per-field owner overrides.</li>
        </ul>
        <p>
          When a device is revoked, runs whose current step points
          at it are flagged with <code>DEVICE_REVOKED</code> by the
          workflow-assignment reconciler. The admin opens the run
          detail and uses <strong>Reassign</strong> to pick a new
          approved device; the run resumes immediately.
        </p>
        <p>
          The <em>Monitoring</em> tab exposes prefetch readiness
          per device, bulk-dispatch state, blockages, open issues,
          and pending conflicts — enough signal to see where work
          is piling up.
        </p>
      </>
    ),
  },
  {
    id: 'admin-sync-policy',
    group: 'Server & administration',
    title: 'Sync policy and dispatch',
    summary: 'Per-domain cadence, bulk shape, and conflict-isolation strategy configured per edge.',
    keywords: ['sync policy', 'dispatch', 'bulk', 'cadence', 'manual', 'instant'],
    body: (
      <>
        <p>
          Administrators configure sync behaviour per domain (data
          values, tracker, metadata, GLOBAL fallback) in{' '}
          <strong>Sync &amp; Outbox → Sync policy</strong>. Each
          policy row carries:
        </p>
        <ul>
          <li>
            <strong>Mode</strong> — SCHEDULED, INSTANT, MANUAL, or PAUSED.
          </li>
          <li>
            <strong>Schedule cron</strong> — when mode is SCHEDULED
            (default <code>0 */5 * * * ?</code> — every 5 minutes).
          </li>
          <li>
            <strong>Dispatch mode</strong> — BULK (POST a batch of
            up to <code>bulk_max_items</code> records per HTTP call)
            or SINGLE (one record per call, for legacy central
            instances that struggle with batches).
          </li>
          <li>
            <strong>Bulk atomic mode</strong> — PARTIAL (import
            report rolls up per-record outcomes, one bad record
            doesn't block the batch) or ALL (whole batch rolls back
            on any error).
          </li>
        </ul>
        <p>
          Changing a policy takes effect on the next scheduler tick.
          Pausing a policy stops its drain immediately; MANUAL mode
          surfaces a <em>Drain now</em> affordance in the Sync
          overview.
        </p>
      </>
    ),
  },
  {
    id: 'admin-backups',
    group: 'Server & administration',
    title: 'Backups and restore',
    summary: 'The edge server runs scheduled backups. Administrators can trigger and verify them.',
    keywords: ['backup', 'restore', 'audit', 'wal', 'recovery'],
    body: (
      <>
        <p>
          DER Server takes scheduled backups of the journal and the
          metadata snapshot. Administrators can trigger an ad-hoc
          backup from the admin console and verify integrity
          (checksum + WAL archive).
        </p>
        <p>
          Backup kinds:
        </p>
        <ul>
          <li>
            <strong>FULL</strong> — journal + metadata snapshot +
            audit log + sync policy. Restorable to a fresh edge.
          </li>
          <li>
            <strong>AUDIT</strong> — hash-chain audit log only, for
            compliance transfers.
          </li>
        </ul>
        <p>
          Restore is operator-gated: it requires an administrator
          sign-off and locks the journal while running so no writes
          interleave with the restore window. After restore, the
          hash-chain verifier confirms the audit tail is intact.
        </p>
      </>
    ),
  },
  {
    id: 'admin-audit',
    group: 'Server & administration',
    title: 'Audit log and hash-chain verifier',
    summary: 'Every operation appends a hash-chained row. The verifier proves the log is unbroken.',
    keywords: ['audit', 'hash chain', 'tamper', 'compliance', 'verifier'],
    body: (
      <>
        <p>
          Every server-side state-changing operation — enrolment,
          approval, revocation, workflow save, journal transition,
          sync policy edit, backup — appends a row to the audit log
          with a hash of the previous row's payload.
        </p>
        <p>
          The <strong>hash-chain verifier</strong> in the admin
          console walks the log and confirms every row's hash
          matches the prior row's. A broken link means the log has
          been tampered with (or a bug corrupted a row) and the
          verifier names the first broken offset so an admin can
          investigate.
        </p>
        <p>
          The audit log is exported as part of the <em>AUDIT</em>{' '}
          backup kind; compliance transfers typically ship it
          separately from the operational journal so the two can be
          handled under different retention policies.
        </p>
      </>
    ),
  },
  {
    id: 'admin-apps-catalogue',
    group: 'Server & administration',
    title: 'The DER app catalogue',
    summary: 'DER-dispatched apps and DHIS2 iframe apps that run inside the shell.',
    keywords: ['apps', 'catalogue', 'install', 'esm', 'iframe', 'dhis2 app'],
    body: (
      <>
        <p>
          The client's app launcher shows two kinds of entries:
        </p>
        <ul>
          <li>
            <strong>Server modules</strong> — built-in DER screens
            (Sync, Peers, Storage, Data, DHIS2 status). Not
            installable; they ship with the client.
          </li>
          <li>
            <strong>Apps</strong> — the dispatched applications
            (Capture, Data Entry, Workflow Capture, Analytics, plus
            any custom DHIS2 apps the administrator has installed).
          </li>
        </ul>
        <p>
          Dispatched apps have two host kinds:
        </p>
        <ul>
          <li>
            <strong>DER_ESM</strong> — a signed ES-module bundle
            dynamically imported inside the shell. Native-feeling
            performance; shares the DER cache and session.
          </li>
          <li>
            <strong>DHIS2_IFRAME</strong> — a DHIS2 .zip app mounted
            at <code>/dhis-web-&lt;key&gt;/</code> inside a
            sandboxed iframe. Lets existing DHIS2 apps run against
            the edge without modification.
          </li>
        </ul>
        <p>
          Administrators install, enable, disable and sign apps from
          the admin console's apps catalogue. Devices preinstall the
          enabled set on first reconnect so operators find them in
          the launcher without an explicit install step.
        </p>
      </>
    ),
  },

  /* ============ DHIS2 integration ============ */
  {
    id: 'dhis2-emulator',
    group: 'DHIS2 integration',
    title: 'DHIS2-compatible API surface',
    summary: 'DER emulates the DHIS2 Web API so existing DHIS2 apps work unchanged.',
    keywords: ['dhis2', 'emulator', 'api', 'compatibility', 'tracker', 'datavalueset'],
    body: (
      <>
        <p>
          DER Server exposes a subset of the DHIS2 Web API under its
          own <code>/api/</code> path so DHIS2's own apps — Capture,
          Data Entry, Maintenance, Dashboard — can run against it
          with no code changes. Everything an app reads or writes
          through the emulator path hits the local journal first,
          not central DHIS2 directly.
        </p>
        <p>
          The proposal's reference release is DHIS2 <strong>2.43</strong>{' '}
          (the Web API and User Guides it cites). Current coverage
          includes the endpoints DHIS2 apps actually hit against
          that release: account / session management, metadata
          browse, data-value-sets, tracker, events, validation
          rules, program rules, drafts, users, roles, authorities,
          apps, and system info. The analytics subset answered
          locally (raw data, dimensions, outliers) is scoped to the
          queries facilities actually use at the site level.
        </p>
        <p>
          When a DHIS2 app posts through the emulator, DER applies
          its own invariants (idempotency via
          <code>client_operation_id</code>, device-owner enforcement,
          progressive validation) and then forwards or batches
          upstream per the sync policy. The app never has to know
          whether central is reachable.
        </p>
      </>
    ),
  },
  {
    id: 'metadata-mirror',
    group: 'DHIS2 integration',
    title: 'Metadata mirror and drift',
    summary: 'DER keeps a local metadata copy pinned per workflow; drift detection flags upstream changes.',
    keywords: ['metadata', 'mirror', 'drift', 'snapshot', 'pin'],
    body: (
      <>
        <p>
          Capture forms depend on DHIS2 metadata (data sets, data
          elements, option sets, programs, program stages, program
          rules, attribute-option combos). DER mirrors the subset
          each workflow actually uses into its local store, keyed to
          a pinned snapshot id.
        </p>
        <p>
          Workflows pin to a snapshot so upstream metadata changes
          don't silently reshape in-flight runs. When central
          DHIS2's metadata changes, the <strong>drift detector</strong>{' '}
          compares the live metadata against each pinned snapshot
          and reports diffs — added / removed / changed elements —
          in the admin console's drift inspector.
        </p>
        <p>
          Administrators can bump a workflow to a newer snapshot
          when they're ready. In-flight runs stay on their pinned
          version until completion, so a mid-cycle metadata change
          doesn't invalidate work already captured.
        </p>
      </>
    ),
  },
  {
    id: 'analytics-store',
    group: 'DHIS2 integration',
    title: 'Local analytics columnar store',
    summary: 'DER answers /api/analytics locally from a columnar store built from the journal.',
    keywords: ['analytics', 'columnar', 'query', 'site', 'local', 'reports'],
    body: (
      <>
        <p>
          Central DHIS2's analytics run on a dedicated analytics
          schema populated by a scheduled job. In the field, waiting
          for that job (and for the uplink) breaks site-level
          decision making. DER ships a local columnar store that
          answers the subset of <code>/api/analytics</code> a
          site actually asks for — totals, splits by org unit,
          splits by period, outlier detection, raw data queries.
        </p>
        <p>
          The columnar store is built from the local journal and
          refreshed by a publication-drain worker. It supports the
          same query grammar as central analytics (dimension and
          filter) and its own query engine with explain output, so
          an admin can trace why a query returned the numbers it
          did.
        </p>
        <p>
          When central analytics has the authoritative figure (for
          QA, audit, or cross-site rollup), DER reconciles the
          local store against central via the analytics
          reconciliation fetcher and surfaces any divergences.
        </p>
      </>
    ),
  },
  {
    id: 'validation-rules-server',
    group: 'DHIS2 integration',
    title: 'Server-side validation rules',
    summary: 'DER evaluates DHIS2 validation-rule expressions locally and surfaces violations before submit.',
    keywords: ['validation', 'rules', 'expression', 'operand', 'constraint'],
    body: (
      <>
        <p>
          DHIS2's validation rules compare operand expressions
          (data-element combinations with category / attribute
          option combos) over a period. They flag inconsistencies
          like "under-5 immunisations &lt; total immunisations" or
          "stockout days &gt; days in period."
        </p>
        <p>
          DER runs these rules locally via its validation-rule
          evaluator before submit, so an operator sees violations
          immediately rather than after a round-trip to central.
          The evaluator honours the full DHIS2 operand grammar:
          sum, min, max, avg, stddev, reference to another period,
          nested expressions.
        </p>
        <p>
          A submit that violates validation rules is either blocked
          (hard violation) or accepted with a warning (soft
          violation) depending on the rule's importance level. Both
          cases land in the run's issues list for the operator's
          reviewer to confirm later.
        </p>
      </>
    ),
  },

  /* ============ Troubleshooting ============ */
  {
    id: 'ts-edge-unreachable',
    group: 'Troubleshooting',
    title: 'The edge is unreachable',
    summary: 'If you see the DER edge-offline screen, check the local server and NGINX routing first.',
    keywords: ['troubleshooting', 'edge', 'offline', 'unreachable'],
    seeAlso: ['reachability-signals', 'offline-mode', 'der-architecture'],
    body: (
      <>
        <p>
          When the client probes <code>/edge-api/v1/auth/session</code>
          and the DER server doesn't respond, the client shows a full
          edge-error screen with an auto-retry timer.
        </p>
        <ol>
          <li>Confirm the DER server is running on the edge host (<code>systemctl status der</code>).</li>
          <li>
            Confirm NGINX (or the dev proxy) is routing{' '}
            <code>/edge-api/v1</code> to the DER server port.
          </li>
          <li>Ask the edge administrator to check systemd + <code>/var/log/der</code>.</li>
        </ol>
        <p>
          The screen keeps retrying with exponential backoff (5 s →
          10 → 20 → 40 → 60 s). Capture queued before the outage
          drains automatically when the edge is back; no operator
          action required.
        </p>
      </>
    ),
  },
  {
    id: 'ts-writes-failing',
    group: 'Troubleshooting',
    title: 'Writes keep failing',
    summary: 'If a submission never leaves the queue, check device approval first, then central reachability.',
    keywords: ['writes', 'failing', 'reject', 'approval', 'conflicts'],
    seeAlso: ['device-approval', 'reachability-signals', 'synchronisation'],
    body: (
      <>
        <ol>
          <li>
            Open <strong>Session details</strong>. If your device is{' '}
            <strong>PENDING</strong> or <strong>SUSPENDED</strong>,
            writes are blocked server-side. Ask an administrator to
            approve or re-enable it.
          </li>
          <li>
            Check the top-right reachability chip. If it reads{' '}
            <em>Central offline</em>, DER is capturing locally but
            can't push to central DHIS2 yet — not a failure, just
            pending.
          </li>
          <li>
            Open <strong>Offline queue</strong>. Rows carry the last
            error from the journal worker — read it before
            contacting support; it usually tells you what the
            central API rejected.
          </li>
          <li>
            If a row has <strong>Conflicts (needs me)</strong>{' '}
            state, open <em>Sync status</em> to resolve (keep local,
            overwrite central, discard).
          </li>
        </ol>
      </>
    ),
  },
  {
    id: 'ts-reassignment',
    group: 'Troubleshooting',
    title: 'A run says "Needs reassignment"',
    summary: 'The current step is assigned to a revoked device. An administrator must pick a new owner.',
    keywords: ['reassignment', 'revoked', 'workflow'],
    seeAlso: ['device-approval', 'workflow-runs', 'admin-workflows'],
    body: (
      <>
        <p>
          The <em>Needs reassignment</em> banner on a workflow run
          means its current step was owned by a device the admin has
          revoked. The run can't advance until someone with admin
          rights picks a new owner.
        </p>
        <p>
          You can't action this from the client. Flag it to your
          administrator — they open the run detail in the admin
          console and use <strong>Reassign</strong> to pick an
          approved device. The run resumes immediately after.
        </p>
      </>
    ),
  },
  {
    id: 'ts-pairing-failed',
    group: 'Troubleshooting',
    title: 'Peer pairing keeps failing',
    summary: 'Pairing depends on both devices being APPROVED and on the LAN seeing each other.',
    keywords: ['peer', 'pairing', 'manual', 'qr', 'failed'],
    body: (
      <>
        <p>
          If a manual pairing or an automatic peer-session attempt
          fails, work through these in order:
        </p>
        <ol>
          <li>
            Confirm both devices are in <strong>APPROVED</strong>{' '}
            state (Session details on each). A revoked device
            refuses pairing even manually.
          </li>
          <li>
            Confirm both devices see each other on the same LAN.
            DER uses mDNS to discover peers; a guest-Wi-Fi isolation
            policy will break this.
          </li>
          <li>
            On the device displaying the QR, refresh the pairing
            payload — it's time-bound and expires after a few
            minutes to prevent replay.
          </li>
          <li>
            If pairing still fails, open <strong>Peer devices</strong>{' '}
            and check the signalling-relay log on either device for
            a specific error.
          </li>
        </ol>
      </>
    ),
  },
  {
    id: 'ts-degraded-storage',
    group: 'Troubleshooting',
    title: 'The storage is degraded',
    seeAlso: ['der-storage-vault', 'offline-mode'],
    summary: "When OPFS or persistent storage isn't available, the client surfaces a banner and falls back.",
    keywords: ['storage', 'degraded', 'opfs', 'persistent', 'quota'],
    body: (
      <>
        <p>
          DER's local store runs on three tiers in preference order:
          Origin Private File System (OPFS), IndexedDB, and finally
          in-memory. When the preferred tier isn't available or the
          browser hasn't granted persistent storage, the client
          shows a <strong>Degraded storage</strong> banner.
        </p>
        <p>
          In-memory mode is dangerous: a tab close loses every
          draft, queued write, and cached snapshot. The banner
          offers a <em>Request persistent storage</em> button that
          prompts the browser for permission. Granting it elevates
          the tier back to OPFS on supported browsers.
        </p>
        <p>
          If the banner persists after granting permission, open{' '}
          <strong>DER Storage</strong> for a detailed tier report
          (which backend is active, quota remaining, last health
          check) and send the output to the edge administrator.
        </p>
      </>
    ),
  },

  /* ============ Reference ============ */
  {
    id: 'glossary',
    group: 'Reference',
    title: 'Glossary',
    summary: 'Defined terms used throughout DER, aligned to the proposal\'s vocabulary.',
    keywords: ['glossary', 'terms', 'definitions', 'vocabulary'],
    seeAlso: ['what-is-der', 'der-architecture', 'distributed-workflows'],
    body: (
      <>
        <p>
          DER follows the DER proposal&apos;s vocabulary. Terms
          below are defined once; other topics use them as marked.
        </p>
        <dl style={{ margin: 0, display: 'grid',
                     gridTemplateColumns: 'minmax(170px, 220px) 1fr',
                     columnGap: 24, rowGap: 8,
                     fontSize: 13.5, lineHeight: 1.55 }}>
          <dt><strong>DHIS2 Edge Runtime (DER)</strong></dt>
          <dd>
            The conflict-aware edge runtime that supports
            offline-first execution of selected distributed DHIS2
            workflows at an organisational site.
          </dd>

          <dt><strong>Organisational site</strong></dt>
          <dd>
            The unit of deployment — a facility, clinic or
            fieldwork post that runs one DER Server. Sites do not
            replicate directly to each other.
          </dd>

          <dt><strong>DER Server</strong></dt>
          <dd>
            The site-level service that holds the shared local
            database and the synchronisation journal, and runs
            workflow coordination, authorisation, validation and
            conflict management.
          </dd>

          <dt><strong>DER Client</strong></dt>
          <dd>
            This browser-based progressive web app. Hosts
            authorised-user sessions for capture; connects to the
            DER Server over LAN or a supported access point.
          </dd>

          <dt><strong>Authorised user</strong></dt>
          <dd>
            A user who has signed in and whose roles grant them the
            permission required by a given operation. DER never
            treats network reachability as authorisation.
          </dd>

          <dt><strong>Distributed workflow</strong></dt>
          <dd>
            A DHIS2 workflow — aggregate, event or Tracker — whose
            record is contributed to by more than one authorised user
            at the same site, usually over time.
          </dd>

          <dt><strong>Contribution</strong></dt>
          <dd>
            A single user&apos;s portion of a distributed workflow
            record — an aggregate section, an event&apos;s field
            values, a program-stage event&apos;s data values.
          </dd>

          <dt><strong>Durable operation journal</strong></dt>
          <dd>
            The append-only local record of operations and their
            lifecycle: commits, pending submissions, transmission
            attempts, acknowledgements, rejections, and unresolved
            operations.
          </dd>

          <dt><strong>Operation</strong></dt>
          <dd>
            A unit of work in the journal. Each retains a unique
            identifier, originating user and device, target object,
            base revision, and applicable metadata context.
          </dd>

          <dt><strong>Base revision</strong></dt>
          <dd>
            The version of the target record the operation was
            composed against. Used to detect competing updates
            during reconciliation.
          </dd>

          <dt><strong>Outcome</strong></dt>
          <dd>
            How central DHIS2 responded to an operation. One of:
            <em> accepted</em>, <em> rejected</em>,{' '}
            <em> pending</em>, or <em> requiring review</em>.
          </dd>

          <dt><strong>Recoverable synchronisation</strong></dt>
          <dd>
            DER&apos;s reconciliation model: operations retain enough
            provenance that uncertain acknowledgements can be
            checked before retrying, preventing duplicate submissions.
          </dd>

          <dt><strong>Authorised peer communication</strong></dt>
          <dd>
            Direct LAN exchange of journal contributions between
            authorised DER Clients when the DER Server is
            temporarily unavailable. A <em>bounded</em> continuity
            mechanism — not unrestricted server-independent operation.
          </dd>

          <dt><strong>DPP/1</strong></dt>
          <dd>
            The DER peer protocol used by authorised peer
            communication, carried over WebRTC data channels.
          </dd>

          <dt><strong>Device state</strong></dt>
          <dd>
            One of <code>PENDING</code>, <code>APPROVED</code>,{' '}
            <code>SUSPENDED</code>, <code>REVOKED</code>. Only
            APPROVED devices can own workflow steps.
          </dd>

          <dt><strong>Metadata snapshot</strong></dt>
          <dd>
            A pinned copy of the DHIS2 metadata subset a workflow
            uses. Workflows pin to a snapshot so upstream metadata
            changes don&apos;t silently reshape in-flight runs.
          </dd>

          <dt><strong>Conflict management subsystem</strong></dt>
          <dd>
            The server component that performs version-aware
            comparisons, applies defined resolution rules, and
            escalates conflicts that cannot be resolved automatically
            for authorised review.
          </dd>
        </dl>
      </>
    ),
  },
  {
    id: 'quick-reference',
    group: 'Reference',
    title: 'Quick reference',
    summary: 'One-page cheatsheet of screens, keyboard shortcuts, and reachability states.',
    keywords: ['quick', 'reference', 'cheatsheet', 'shortcuts', 'summary'],
    seeAlso: ['welcome-page', 'reachability-signals', 'device-approval'],
    body: (
      <>
        <SubHeading>Screens at a glance</SubHeading>
        <table style={TABLE}>
          <thead>
            <tr><th style={TH}>What you want to do</th><th style={TH}>Where to go</th></tr>
          </thead>
          <tbody>
            <tr><td style={TD}>Aggregate report</td><td style={TD}>Welcome → Open Aggregate entry</td></tr>
            <tr><td style={TD}>Programme event / Tracker</td><td style={TD}>Welcome → Open Capture</td></tr>
            <tr><td style={TD}>Workflow run</td><td style={TD}>Welcome → Workflow capture</td></tr>
            <tr><td style={TD}>Resume a saved form</td><td style={TD}>Launcher → Data → Drafts</td></tr>
            <tr><td style={TD}>Inspect queued writes</td><td style={TD}>Topbar queued chip, or Launcher → Offline queue</td></tr>
            <tr><td style={TD}>Review submitted writes</td><td style={TD}>Launcher → Submitted review</td></tr>
            <tr><td style={TD}>Check DHIS2 reachability</td><td style={TD}>Launcher → DHIS2 status</td></tr>
            <tr><td style={TD}>Check sync worker</td><td style={TD}>Launcher → Sync status</td></tr>
            <tr><td style={TD}>Pair / inspect peers</td><td style={TD}>Launcher → Peer devices</td></tr>
            <tr><td style={TD}>Manage local vault</td><td style={TD}>Launcher → DER Storage</td></tr>
            <tr><td style={TD}>Change password</td><td style={TD}>User menu (top right) → Change password</td></tr>
            <tr><td style={TD}>Session details</td><td style={TD}>User menu → Session details</td></tr>
          </tbody>
        </table>

        <SubHeading>Reachability chip states</SubHeading>
        <table style={TABLE}>
          <thead>
            <tr>
              <th style={TH}>Chip</th>
              <th style={TH}>Meaning</th>
              <th style={TH}>What still works</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td style={TD}><em>(hidden)</em></td>
              <td style={TD}>Online — browser, edge and central all green</td>
              <td style={TD}>Everything</td>
            </tr>
            <tr>
              <td style={TD}>Offline</td>
              <td style={TD}>Browser has no network interface</td>
              <td style={TD}>Local capture, drafts, vault</td>
            </tr>
            <tr>
              <td style={TD}>DER edge offline</td>
              <td style={TD}>Edge server not responding</td>
              <td style={TD}>Local capture via cached shell; peers if paired</td>
            </tr>
            <tr>
              <td style={TD}>Central offline</td>
              <td style={TD}>Edge up; central DHIS2 not integrated</td>
              <td style={TD}>Capture, local analytics; outbox backfills on return</td>
            </tr>
          </tbody>
        </table>

        <SubHeading>Device states</SubHeading>
        <table style={TABLE}>
          <thead>
            <tr><th style={TH}>State</th><th style={TH}>Can read?</th><th style={TH}>Can write?</th><th style={TH}>Can own a workflow step?</th></tr>
          </thead>
          <tbody>
            <tr><td style={TD}><code>APPROVED</code></td><td style={TD}>yes</td><td style={TD}>yes</td><td style={TD}>yes</td></tr>
            <tr><td style={TD}><code>PENDING</code></td><td style={TD}>yes</td><td style={TD}>policy-gated</td><td style={TD}>no</td></tr>
            <tr><td style={TD}><code>SUSPENDED</code></td><td style={TD}>yes</td><td style={TD}>no</td><td style={TD}>no</td></tr>
            <tr><td style={TD}><code>REVOKED</code></td><td style={TD}>no</td><td style={TD}>no</td><td style={TD}>no — reassignment required</td></tr>
          </tbody>
        </table>

        <SubHeading>Sync modes</SubHeading>
        <table style={TABLE}>
          <thead>
            <tr><th style={TH}>Mode</th><th style={TH}>When it reconciles</th><th style={TH}>Best for</th></tr>
          </thead>
          <tbody>
            <tr><td style={TD}>Scheduled</td><td style={TD}>On cron (default every 5 min)</td><td style={TD}>Steady-state, high write volume</td></tr>
            <tr><td style={TD}>Instant</td><td style={TD}>On every write</td><td style={TD}>Reliable link, low volume, low-latency needs</td></tr>
            <tr><td style={TD}>Manual</td><td style={TD}>When an authorised user triggers drain</td><td style={TD}>Review-and-release workflows</td></tr>
            <tr><td style={TD}>Paused</td><td style={TD}>Never, until released</td><td style={TD}>Planned outages, migrations</td></tr>
          </tbody>
        </table>

        <SubHeading>Keyboard shortcuts</SubHeading>
        <table style={TABLE}>
          <thead>
            <tr><th style={TH}>Context</th><th style={TH}>Key</th><th style={TH}>Action</th></tr>
          </thead>
          <tbody>
            <tr><td style={TD}>Any modal</td><td style={TD}><kbd>Esc</kbd></td><td style={TD}>Close / dismiss</td></tr>
            <tr><td style={TD}>App launcher</td><td style={TD}><kbd>↑ ↓ ← →</kbd></td><td style={TD}>Move between tiles</td></tr>
            <tr><td style={TD}>Capture forms</td><td style={TD}><kbd>Tab</kbd></td><td style={TD}>Next field (auto-saves on blur)</td></tr>
            <tr><td style={TD}>Help</td><td style={TD}>Click a topic</td><td style={TD}>Content pane swaps in place</td></tr>
          </tbody>
        </table>

        <Callout tone="tip">
          Print this page (Ctrl/Cmd + P) for a wall-pinned cheat
          sheet. Everything above is static text — no dynamic data
          to wait on.
        </Callout>
      </>
    ),
  },
];

/* ================= STYLES ================= */

const PAGE: React.CSSProperties = {
  display: 'grid',
  gridTemplateRows: 'auto 1fr auto',
  gap: 12,
  minHeight: 'calc(100vh - 132px)',
  padding: '8px 4px',
};

const HEADER: React.CSSProperties = {
  display: 'flex',
  alignItems: 'flex-end',
  justifyContent: 'space-between',
  gap: 24,
  padding: '12px 24px 16px',
  borderBottom: '1px solid var(--der-border-subtle)',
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
  margin: '4px 0 0',
  fontSize: 26,
  lineHeight: 1.2,
  fontWeight: 600,
  letterSpacing: '-0.015em',
  color: 'var(--der-ink-900)',
};

const SEARCH: React.CSSProperties = {
  width: 260,
  height: 36,
  padding: '0 12px',
  border: '1px solid var(--der-border)',
  background: 'var(--der-surface)',
  fontSize: 14,
  color: 'var(--der-ink-900)',
  outline: 'none',
};

const BODY: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: '280px 1fr',
  gap: 16,
  padding: '0 24px',
  minHeight: 0,
};

const RAIL: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 14,
  overflowY: 'auto',
  padding: '4px 4px 4px 0',
};

const RAIL_EMPTY: React.CSSProperties = {
  padding: '12px 8px',
  color: 'var(--der-ink-500)',
  fontSize: 13,
};

const RAIL_GROUP: React.CSSProperties = {
  margin: '0 0 6px',
  padding: '0 8px',
  fontSize: 11,
  letterSpacing: '0.08em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const RAIL_LIST: React.CSSProperties = {
  listStyle: 'none',
  margin: 0,
  padding: 0,
  display: 'flex',
  flexDirection: 'column',
  gap: 2,
};

const RAIL_BTN: React.CSSProperties = {
  display: 'block',
  width: '100%',
  textAlign: 'left',
  padding: '8px 10px',
  background: 'transparent',
  border: 0,
  borderLeft: '2px solid transparent',
  color: 'var(--der-ink-900)',
  fontSize: 13.5,
  fontFamily: 'inherit',
  cursor: 'pointer',
  lineHeight: 1.4,
};

const RAIL_BTN_ACTIVE: React.CSSProperties = {
  background: 'var(--der-primary-wash, #f0f6fd)',
  borderLeftColor: 'var(--der-brand-500)',
  color: 'var(--der-ink-900)',
  fontWeight: 600,
};

const CONTENT: React.CSSProperties = {
  background: 'var(--der-surface)',
  border: '1px solid var(--der-border-subtle)',
  padding: '20px 28px',
  overflowY: 'auto',
  minHeight: 0,
  lineHeight: 1.6,
  color: 'var(--der-ink-800)',
};

const CONTENT_HEAD: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 4,
  marginBottom: 16,
  paddingBottom: 12,
  borderBottom: '1px solid var(--der-border-subtle)',
};

const CONTENT_EYEBROW: React.CSSProperties = {
  margin: 0,
  fontSize: 11,
  letterSpacing: '0.1em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const CONTENT_TITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 22,
  fontWeight: 600,
  color: 'var(--der-ink-900)',
  letterSpacing: '-0.01em',
};

const CONTENT_SUMMARY: React.CSSProperties = {
  margin: '4px 0 0',
  fontSize: 14,
  color: 'var(--der-ink-700)',
};

const CONTENT_BODY: React.CSSProperties = {
  fontSize: 14,
  maxWidth: 760,
  lineHeight: 1.65,
};

const CONTENT_SEEALSO: React.CSSProperties = {
  marginTop: 32,
  paddingTop: 16,
  borderTop: '1px solid var(--der-border-subtle)',
  maxWidth: 760,
};

const SEEALSO_HEAD: React.CSSProperties = {
  margin: '0 0 10px',
  fontSize: 11,
  letterSpacing: '0.1em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const SEEALSO_LIST: React.CSSProperties = {
  listStyle: 'none',
  margin: 0,
  padding: 0,
  display: 'flex',
  flexDirection: 'column',
  gap: 4,
};

const SEEALSO_BTN: React.CSSProperties = {
  background: 'transparent',
  border: 0,
  padding: '4px 0',
  color: 'var(--der-brand-500)',
  cursor: 'pointer',
  fontFamily: 'inherit',
  fontSize: 13.5,
  textAlign: 'left',
};

const SEEALSO_GROUP: React.CSSProperties = {
  color: 'var(--der-ink-500)',
  fontWeight: 400,
};

const FOOTER: React.CSSProperties = {
  display: 'flex',
  flexWrap: 'wrap',
  justifyContent: 'space-between',
  gap: 12,
  padding: '10px 24px',
  borderTop: '1px solid var(--der-border-subtle)',
  color: 'var(--der-ink-500)',
  fontSize: 13,
};

const LINK: React.CSSProperties = {
  color: 'var(--der-brand-500)',
  fontWeight: 600,
};

function slug(s: string): string {
  return s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}
