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
}

type TopicGroup = 'Start here' | 'Field capture' | 'Keep syncing'
  | 'Devices & peers' | 'Server & administration' | 'Troubleshooting';

const TOPICS: readonly Topic[] = [
  {
    id: 'what-is-der',
    group: 'Start here',
    title: 'What is DER?',
    summary: 'DHIS2 Edge Runtime — an offline-first facility edge for DHIS2 capture and sync.',
    keywords: ['overview', 'edge', 'dhis2', 'offline'],
    body: (
      <>
        <p>
          DER is an edge runtime for DHIS2. It runs at a facility (or on
          a fieldworker's device) and takes care of two jobs:
        </p>
        <ol>
          <li>
            <strong>Capture</strong> routine and case-level data locally —
            aggregate reports, programme events, tracker enrolments and
            multi-step workflow runs — regardless of whether central
            DHIS2 is reachable.
          </li>
          <li>
            <strong>Reconcile</strong> that work with central DHIS2 on a
            controlled schedule — manual, instant, or batched — with
            conflict review and audit trail.
          </li>
        </ol>
        <p>
          You interact with DER through this web app (<em>DER Client</em>).
          Behind the scenes a per-facility server (<em>DER Server</em>)
          persists the journal and talks to central DHIS2. The two sides
          are designed so capture never blocks on the uplink.
        </p>
      </>
    ),
  },
  {
    id: 'signing-in',
    group: 'Start here',
    title: 'Signing in',
    summary: 'DER uses your DHIS2 username and password. First sign-in enrols the device.',
    keywords: ['login', 'auth', 'password', 'device enrolment'],
    body: (
      <>
        <p>
          Enter your DHIS2 username and password on the sign-in screen.
          If the facility's org-unit binding is already set, DER puts
          you straight on the welcome page; otherwise an administrator
          needs to bind the edge to its organisation unit first.
        </p>
        <p>
          The first time you sign in on a device, DER enrols it.
          Depending on the facility's device-approval policy the
          administrator may need to approve it before writes go through.
          Your current device status is visible in the top-right
          user menu → <strong>Session details</strong>.
        </p>
        <p>
          To change your password, open the top-right user menu →
          <strong> Change password</strong>. The password policy
          (minimum length, required characters) is shown as helper text.
        </p>
      </>
    ),
  },
  {
    id: 'welcome-page',
    group: 'Start here',
    title: 'The welcome page',
    summary: 'A status strip for you at a glance: bound facility, pending work, quick starts.',
    keywords: ['home', 'dashboard', 'welcome'],
    body: (
      <>
        <p>The welcome page has five cards and a Start-capture row:</p>
        <ul>
          <li><strong>Bound to</strong> — which facility / org unit this edge serves.</li>
          <li><strong>Queued offline</strong> — writes waiting to leave this device.</li>
          <li><strong>Local drafts</strong> — saved-but-not-submitted forms you can resume.</li>
          <li><strong>Conflicts (needs me)</strong> — DHIS2 import conflicts awaiting operator review.</li>
          <li><strong>Retrying</strong> — writes the journal worker is replaying automatically.</li>
        </ul>
        <p>
          The <strong>Start capture</strong> row holds the three primary
          flows — events &amp; tracker, aggregate entry, and workflow
          capture. Everything else — status, storage, peers, admin —
          is in the app launcher (grid icon, top-right).
        </p>
      </>
    ),
  },
  {
    id: 'aggregate',
    group: 'Field capture',
    title: 'Capture an aggregate report',
    summary: 'Pick a dataset + period, fill the fields, submit. DER auto-saves drafts as you go.',
    keywords: ['aggregate', 'dataset', 'period', 'data entry'],
    body: (
      <>
        <ol>
          <li>Open <strong>Aggregate entry</strong> (welcome page or app launcher).</li>
          <li>Pick a dataset the facility reports on.</li>
          <li>
            Choose a reporting period. DER limits the picker to the
            dataset's supported period types (weekly, monthly, quarterly,
            yearly, financial-year variants).
          </li>
          <li>
            Fill the fields. Validation runs inline — mandatory fields,
            min/max constraints, option sets.
          </li>
          <li>
            Press <strong>Submit</strong>. The write goes to the local
            journal first; if central is reachable it's forwarded there
            too. If not, it queues and drains when connectivity returns.
          </li>
        </ol>
        <p>
          Drafts auto-save on blur. If you close the tab or lose power,
          open <strong>Drafts</strong> from the app launcher and press
          <em> Resume</em> on the row.
        </p>
      </>
    ),
  },
  {
    id: 'events-tracker',
    group: 'Field capture',
    title: 'Capture events and tracker records',
    summary: 'Program events, enrolments and tracker follow-ups run inside the Capture app.',
    keywords: ['event', 'tracker', 'enrolment', 'tei', 'program'],
    body: (
      <>
        <p>
          Programme and tracker capture happen inside the DER{' '}
          <strong>Capture</strong> app. Open it from the welcome page
          or the launcher; the app loads with your bound org unit in
          scope.
        </p>
        <ul>
          <li>
            <strong>Programs</strong> — for standalone events (vaccination
            session, visit, etc.) pick a program and record the event
            against the org unit.
          </li>
          <li>
            <strong>Tracker</strong> — for longitudinal cases, search for
            an existing tracked entity instance or enrol a new one, then
            record stage events against the enrolment.
          </li>
          <li>
            <strong>Workflow-bound capture</strong> — if the record is
            the current step of a workflow run, submitting it advances
            the run. The Capture app shows which step you own.
          </li>
        </ul>
      </>
    ),
  },
  {
    id: 'workflow-runs',
    group: 'Field capture',
    title: 'Workflow runs and step ownership',
    summary: 'Multi-step records route through specific devices or roles. Operators see only their step.',
    keywords: ['workflow', 'handoff', 'step', 'ownership', 'reassignment'],
    body: (
      <>
        <p>
          A <strong>workflow run</strong> is a single case (an ANC visit,
          a referral, an audit cycle) walked through a series of steps.
          Each step is owned by a role or a specific device.
        </p>
        <p>
          When it's your step, the capture form opens editable. When a
          later step is someone else's, the form opens read-only with
          an explanation so you know who's next. If the current step's
          owner device has been revoked, the form shows{' '}
          <strong>Needs reassignment</strong> — an administrator must
          pick a new owner before the run can advance.
        </p>
        <p>
          Administrators configure workflows and step-ownership in the
          admin console under <em>Workflows → Templates</em>. Only
          approved devices can own workflow steps.
        </p>
      </>
    ),
  },
  {
    id: 'offline-mode',
    group: 'Keep syncing',
    title: 'Working offline',
    summary: 'DER captures locally whenever the browser, edge, or central link drops. Writes queue and drain.',
    keywords: ['offline', 'queue', 'drain', 'pwa'],
    body: (
      <>
        <p>
          DER is a progressive web app. When the browser goes offline
          (no interface, airplane mode, bad Wi-Fi), writes are
          intercepted and stored in the local offline queue. The
          top-right queued chip shows how many are waiting.
        </p>
        <p>
          As soon as connectivity returns the queue drains
          automatically. You'll see the number count down; successful
          submissions move into <strong>Submitted review</strong> and,
          if central is integrated, land in central DHIS2.
        </p>
        <p>
          The top-right reachability chip distinguishes three failure
          modes:
        </p>
        <ul>
          <li><strong>Offline</strong> — this device has no network interface.</li>
          <li><strong>DER edge offline</strong> — DER server not responding.</li>
          <li><strong>Central offline</strong> — DER is up; central DHIS2 isn't integrated. Local capture still works.</li>
        </ul>
      </>
    ),
  },
  {
    id: 'synchronisation',
    group: 'Keep syncing',
    title: 'Controlled synchronisation',
    summary: 'The edge chooses when to push writes to central. Manual, instant, or scheduled.',
    keywords: ['sync', 'controlled synchronisation', 'journal', 'batch'],
    body: (
      <>
        <p>
          DER doesn't push to central DHIS2 on every keystroke. The
          edge batches writes in its journal and sends them on a
          cadence the administrator sets:
        </p>
        <ul>
          <li><strong>Scheduled</strong> — batched runs on a cron (e.g. every 5 minutes).</li>
          <li><strong>Instant</strong> — one write, one upstream call. Best when central is reliable.</li>
          <li><strong>Manual</strong> — operator triggers the drain on demand.</li>
          <li><strong>Paused</strong> — hold writes locally until explicitly released.</li>
        </ul>
        <p>
          The <em>Sync status</em> screen in the launcher shows the
          worker state, backlog counts, last tick, and recent scheduled
          runs. Journal rows that failed with a conflict land in{' '}
          <strong>Conflicts (needs me)</strong> on the welcome page.
        </p>
      </>
    ),
  },
  {
    id: 'drafts-queue-review',
    group: 'Keep syncing',
    title: 'Drafts, queue, and submitted review',
    summary: 'Three screens for three states of your work: unsaved, queued, and submitted.',
    keywords: ['drafts', 'queue', 'review', 'submitted'],
    body: (
      <>
        <ul>
          <li>
            <strong>Drafts</strong> holds in-progress forms you paused.
            Each row has a <em>Resume</em> link that reopens the capture
            screen with the fields pre-filled.
          </li>
          <li>
            <strong>Offline queue</strong> holds submissions this device
            has intercepted. Rows carry the attempt count and last
            error. Drains happen automatically on reconnect.
          </li>
          <li>
            <strong>Submitted review</strong> lists writes that have
            been committed — locally or pushed to central — with the
            outcome. Useful for day-end reconciliation.
          </li>
        </ul>
      </>
    ),
  },
  {
    id: 'device-approval',
    group: 'Devices & peers',
    title: 'Device enrolment and approval',
    summary: 'Every DER device has a lifecycle: pending → approved → suspended / revoked.',
    keywords: ['device', 'enrolment', 'approval', 'revoked', 'suspended'],
    body: (
      <>
        <p>
          When you first sign in on a tablet, DER enrols the device in{' '}
          <strong>PENDING</strong>. If the facility's policy requires
          approval, an administrator in the admin console moves it to{' '}
          <strong>APPROVED</strong>.
        </p>
        <p>Device states:</p>
        <ul>
          <li><strong>APPROVED</strong> — writes accepted. Can own workflow steps.</li>
          <li><strong>PENDING</strong> — enrolled but not yet trusted. Can read; writes gated.</li>
          <li><strong>SUSPENDED</strong> — temporarily paused. Operator-visible warning; no writes.</li>
          <li><strong>REVOKED</strong> — terminal. Owned workflow runs flag for reassignment.</li>
        </ul>
        <p>
          Your current device state is shown next to the device id on
          the <strong>Session details</strong> screen.
        </p>
      </>
    ),
  },
  {
    id: 'peer-mesh',
    group: 'Devices & peers',
    title: 'Peer-to-peer mesh',
    summary: 'LAN-only days: devices exchange journal records directly without the edge server.',
    keywords: ['peer', 'mesh', 'p2p', 'pairing', 'lan'],
    body: (
      <>
        <p>
          When the uplink to the edge is down but two DER devices can
          still see each other on the LAN, they can exchange journal
          records directly. This keeps workflow handoffs moving in
          partial outages.
        </p>
        <p>
          Open <strong>Peers</strong> from the launcher to see
          incoming offers, active peer sessions, and enrolled devices.
          First-time pairing is manual: scan a QR code (or paste the
          pairing payload) from the device you want to trust.
        </p>
      </>
    ),
  },
  {
    id: 'admin-console',
    group: 'Server & administration',
    title: 'Where the admin console lives',
    summary: 'DER Server has its own admin UI for workflows, users, devices, backups and audit.',
    keywords: ['admin', 'server', 'console', 'management'],
    body: (
      <>
        <p>
          The DER Client (this app) is for capture. Everything
          administrative — workflow templates, user management, device
          approval, sync policy, backup &amp; restore, audit — lives in
          the separate <strong>DER admin console</strong> that an
          administrator opens directly on the edge server.
        </p>
        <p>
          The admin console is organised into eight top-level modules:
          Home, Workflows, Local Data, Sync &amp; Outbox, Conflicts
          &amp; Review, Devices &amp; Peers, Central DHIS2, Settings
          &amp; System. If you need something changed — a workflow
          template, a device approved, a backup restored — ask your
          administrator.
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
          <li>An optional owner device — only APPROVED devices can own steps.</li>
          <li>A selection of the bound metadata's fields.</li>
        </ul>
        <p>
          When a device is revoked, runs whose current step points at
          it are flagged with <code>DEVICE_REVOKED</code>. The admin
          opens the run detail and uses <em>Reassign</em> to pick a
          new approved device; the run resumes.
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
          DER Server takes scheduled backups of the journal and
          metadata snapshot. Administrators can trigger an ad-hoc
          backup from the admin console and verify integrity
          (checksum + WAL archive).
        </p>
        <p>
          Restore is operator-gated: it requires an administrator
          sign-off and locks the journal while running so no writes
          interleave with the restore window.
        </p>
      </>
    ),
  },
  {
    id: 'ts-edge-unreachable',
    group: 'Troubleshooting',
    title: 'The edge is unreachable',
    summary: 'If you see the DER edge-offline screen, check the local server and NGINX routing first.',
    keywords: ['troubleshooting', 'edge', 'offline', 'unreachable'],
    body: (
      <>
        <p>
          When the client probes <code>/edge-api/v1/auth/session</code>
          and the DER server doesn't respond, the client shows a full
          edge-error screen with an auto-retry timer.
        </p>
        <ol>
          <li>Confirm the DER server is running on the edge host.</li>
          <li>
            Confirm NGINX (or the dev proxy) is routing{' '}
            <code>/edge-api/v1</code> to the DER server port.
          </li>
          <li>Ask the edge administrator to check systemd + <code>/var/log/der</code>.</li>
        </ol>
        <p>
          The screen keeps retrying with exponential backoff (5 s → 10
          → 20 → 40 → 60 s). Capture queued before the outage drains
          automatically when the edge is back.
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
            error from the journal worker — read it before contacting
            support; it usually tells you what the central API
            rejected.
          </li>
          <li>
            If a row has <strong>Conflicts (needs me)</strong> state,
            open <em>Sync status</em> to resolve (keep local, overwrite
            central, discard).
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
