import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import {
  useAuth,
  useDevice,
  useOrgUnitBinding,
  useOnlineStatus,
  useDerApi,
} from '@der/app-sdk';

/* ─── Types mirroring DER edge-api workflow shapes ─────────────────── */

type Banner =
  | { kind: 'idle' }
  | { kind: 'ok'; message: string }
  | { kind: 'error'; message: string };

type Readiness = 'BLOCKED' | 'READY' | 'IN_PROGRESS' | 'COMPLETE';

interface WorkflowStep {
  readonly stepId: string;
  readonly ordinal: number;
  readonly displayName: string;
  readonly ownerRole: string;
  readonly ownerDeviceId: string | null;
  readonly stepKind: string;
  readonly sectionKind: string;
  readonly sectionRef: string | null;
}

interface WorkflowDef {
  readonly workflowId: string;
  readonly displayName: string;
  readonly boundMetadataKind: string;
  readonly boundMetadataId: string | null;
  readonly enabled: boolean;
  readonly version: number;
  readonly requiresApproval?: boolean;
  readonly steps?: readonly WorkflowStep[];
}

interface QueueRow {
  readonly runId: string;
  readonly workflowId: string;
  readonly workflowName: string;
  readonly businessKey: string;
  readonly stepId: string;
  readonly stepOrdinal: number;
  readonly stepName: string;
  readonly ownerRole: string;
  readonly ownerDeviceId: string | null;
  readonly readiness: Readiness;
  readonly runCreatedAt: string;
  readonly runUpdatedAt: string;
  readonly validationErrorCount: number;
}

interface RunRow {
  readonly runId: string;
  readonly workflowId: string;
  readonly businessKey: string;
  readonly currentStepId: string | null;
  readonly state: 'OPEN' | 'AWAITING' | 'COMPLETED' | 'REJECTED';
  readonly createdAt?: string;
  readonly updatedAt: string;
}

interface FormField {
  readonly fieldRef: string;
  readonly dataElementUid: string;
  readonly categoryOptionComboUid: string | null;
  readonly dataElementDisplayName: string;
  readonly categoryOptionComboDisplayName: string | null;
  readonly valueType: string;
  readonly optionSetUid: string | null;
  readonly requirement: 'REQUIRED' | 'OPTIONAL' | 'READONLY';
}

interface FormSection {
  readonly sectionUid: string | null;
  readonly displayName: string;
  readonly fields: readonly FormField[];
}

interface UpstreamStep {
  readonly stepId: string;
  readonly stepDisplayName: string;
  readonly fields: readonly FormField[];
}

interface FormAssembly {
  readonly displayName: string;
  readonly formType: 'AGGREGATE' | 'EVENT_STAGE' | 'TRACKER_STAGE';
  readonly bindingKind: string;
  readonly bindingUid: string;
  readonly ownership: {
    readonly ownerRole: string | null;
    readonly ownerDeviceId: string | null;
    readonly isMyStep: boolean;
    readonly blockingReason?: string | null;
  };
  readonly sections: readonly FormSection[];
  readonly upstreamContext: readonly UpstreamStep[];
}

interface FormPrefill {
  readonly cells: Record<string, string>;
  readonly lastUpdatedAt: string | null;
}

interface ValidationIssue {
  readonly issueId: string;
  readonly stepId: string | null;
  readonly code: string;
  readonly severity: 'ERROR' | 'WARNING';
  readonly message: string;
  readonly fieldRef: string | null;
}

interface OptionItem {
  readonly code: string;
  readonly displayName: string;
}

/* ─── Human-readable formatting helpers ────────────────────────────── */

function formatRole(role: string | null | undefined): string {
  if (!role) return 'Any assigned role';
  return role
    .replace(/^ROLE_/i, '')
    .toLowerCase()
    .replace(/_/g, ' ')
    .replace(/\b\w/g, (c) => c.toUpperCase());
}

function formatBindingKind(kind: string | null | undefined): string {
  switch (kind) {
    case 'DATA_SET':
    case 'DATA_SET_SECTION':
    case 'DATA_ELEMENT':
      return 'Aggregate report';
    case 'PROGRAM':
    case 'PROGRAM_SECTION':
    case 'PROGRAM_STAGE':
    case 'PROGRAM_STAGE_SECTION':
      return 'Patient / event program';
    case 'TRACKED_ENTITY_TYPE':
    case 'TRACKED_ENTITY_ATTRIBUTE':
      return 'Tracked entity';
    default:
      return 'Workflow';
  }
}

function isAggregateBinding(kind: string | null | undefined): boolean {
  return kind === 'DATA_SET' || kind === 'DATA_SET_SECTION' || kind === 'DATA_ELEMENT';
}

function formatRunState(state: RunRow['state']): { label: string; tone: string } {
  switch (state) {
    case 'OPEN':
      return { label: 'In progress', tone: 'wc-tone--info' };
    case 'AWAITING':
      return { label: 'Awaiting next step', tone: 'wc-tone--warn' };
    case 'COMPLETED':
      return { label: 'Completed · queued for DHIS2', tone: 'wc-tone--ok' };
    case 'REJECTED':
      return { label: 'Rejected', tone: 'wc-tone--danger' };
  }
}

function formatReadiness(r: Readiness | undefined, isMine: boolean): { label: string; tone: string } {
  switch (r) {
    case 'COMPLETE':
      return { label: 'Completed', tone: 'wc-tone--ok' };
    case 'READY':
      return isMine
        ? { label: 'Ready — your turn', tone: 'wc-tone--ok' }
        : { label: 'Ready — another role', tone: 'wc-tone--info' };
    case 'IN_PROGRESS':
      return { label: 'In progress', tone: 'wc-tone--info' };
    case 'BLOCKED':
      return { label: 'Waiting on earlier step', tone: 'wc-tone--warn' };
    default:
      return { label: 'Pending', tone: 'wc-tone--neutral' };
  }
}

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function fieldLabel(f: FormField): string {
  if (f.categoryOptionComboDisplayName && f.categoryOptionComboDisplayName !== 'default') {
    return `${f.dataElementDisplayName} — ${f.categoryOptionComboDisplayName}`;
  }
  return f.dataElementDisplayName || f.fieldRef;
}

function currentYearMonth(): string {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  return `${y}${m}`;
}

function buildContributionPayload(
  form: FormAssembly | null,
  values: Record<string, string>,
  orgUnitUid: string,
  businessKey: string,
  signOffNote: string,
): string {
  const allFields: FormField[] = [];
  if (form) {
    for (const sec of form.sections) {
      for (const f of sec.fields) allFields.push(f);
    }
  }

  // Extract period hint if businessKey contains a YYYYMM / YYYY suffix (e.g. ou:202604 or 202604).
  const keyParts = businessKey.split(':');
  const periodCandidate = keyParts[keyParts.length - 1] ?? '';
  const period = /^\d{4}(?:\d{2}|Q[1-4]|W\d{1,2})?$/.test(periodCandidate)
    ? periodCandidate
    : currentYearMonth();

  if (!form || form.formType === 'AGGREGATE') {
    const dataValues = allFields
      .filter((f) => f.requirement !== 'READONLY')
      .map((f) => {
        const val = (values[f.fieldRef] ?? '').trim();
        if (val === '') return null;
        const entry: Record<string, string> = {
          dataElement: f.dataElementUid,
          value: val,
        };
        if (f.categoryOptionComboUid) {
          entry.categoryOptionCombo = f.categoryOptionComboUid;
        }
        if (orgUnitUid) entry.orgUnit = orgUnitUid;
        if (period) entry.period = period;
        return entry;
      })
      .filter((x): x is Record<string, string> => x !== null);

    const payload: Record<string, unknown> = { dataValues };
    if (signOffNote.trim()) payload.note = signOffNote.trim();
    return JSON.stringify(payload);
  }

  // Event / Tracker program stage payload matching WorkflowCompiler.compileProgram.
  const dataValues = allFields
    .filter((f) => f.requirement !== 'READONLY')
    .map((f) => {
      const val = (values[f.fieldRef] ?? '').trim();
      if (val === '') return null;
      return { dataElement: f.dataElementUid, value: val };
    })
    .filter((x): x is { dataElement: string; value: string } => x !== null);

  const event: Record<string, unknown> = {
    programStage: form.bindingUid,
    orgUnit: orgUnitUid || undefined,
    occurredAt: new Date().toISOString().slice(0, 10),
    dataValues,
  };
  const payload: Record<string, unknown> = {
    events: [event],
    dataValues,
  };
  if (signOffNote.trim()) payload.note = signOffNote.trim();
  return JSON.stringify(payload);
}

/* ─── Main Workflow Capture App ────────────────────────────────────── */

export default function WorkflowCaptureApp(): JSX.Element {
  const auth = useAuth();
  const device = useDevice();
  const ou = useOrgUnitBinding();
  const online = useOnlineStatus();
  const api = useDerApi();
  const apiRef = useRef(api);
  apiRef.current = api;

  const [tab, setTab] = useState<'tasks' | 'workflows'>('tasks');
  const [runTab, setRunTab] = useState<'form' | 'steps' | 'previous'>('form');
  const [workflows, setWorkflows] = useState<WorkflowDef[]>([]);
  const [workflowId, setWorkflowId] = useState('');
  const [queueRows, setQueueRows] = useState<QueueRow[]>([]);
  const [runs, setRuns] = useState<RunRow[]>([]);
  const [runFilter, setRunFilter] = useState<'ALL' | 'OPEN' | 'COMPLETED' | 'REJECTED'>('ALL');
  const [loadingList, setLoadingList] = useState(true);
  const [banner, setBanner] = useState<Banner>({ kind: 'idle' });

  // Start new workflow run form state.
  const [startOpen, setStartOpen] = useState(false);
  const [startWorkflowId, setStartWorkflowId] = useState('');
  const [referenceKey, setReferenceKey] = useState('');
  const [starting, setStarting] = useState(false);

  // Selected run workspace state.
  const [activeRun, setActiveRun] = useState<RunRow | null>(null);
  const [loadingRun, setLoadingRun] = useState(false);
  const [form, setForm] = useState<FormAssembly | null>(null);
  const [prefill, setPrefill] = useState<FormPrefill | null>(null);
  const [readiness, setReadiness] = useState<Record<string, Readiness>>({});
  const [validationIssues, setValidationIssues] = useState<ValidationIssue[]>([]);
  const [fieldValues, setFieldValues] = useState<Record<string, string>>({});
  const [optionSets, setOptionSets] = useState<Record<string, OptionItem[]>>({});
  const [signOffNote, setSignOffNote] = useState('');
  const [submitting, setSubmitting] = useState(false);

  // Reject run inline panel state.
  const [rejectOpen, setRejectOpen] = useState(false);
  const [rejectReason, setRejectReason] = useState('');

  const workflowById = useMemo(() => {
    const m = new Map<string, WorkflowDef>();
    for (const w of workflows) m.set(w.workflowId, w);
    return m;
  }, [workflows]);

  const loadWorkflowsAndQueue = useCallback(async (): Promise<void> => {
    const client = apiRef.current;
    setLoadingList(true);
    try {
      const [wfRes, queueRes] = await Promise.all([
        client.listCaptureWorkflows(),
        typeof client.listWorkflowQueue === 'function'
          ? client.listWorkflowQueue({ allDevices: true }).catch(() => ({ rows: [] }))
          : Promise.resolve({ rows: [] }),
      ]);
      const enabled = (wfRes.workflows as WorkflowDef[]).filter((w) => w.enabled);
      setWorkflows(enabled);
      setQueueRows((queueRes.rows ?? []) as QueueRow[]);
      setBanner((prev) => (prev.kind === 'error' ? { kind: 'idle' } : prev));
      if (enabled.length > 0) {
        setWorkflowId((prev) => prev || enabled[0].workflowId);
        setStartWorkflowId((prev) => prev || enabled[0].workflowId);
      }
      // If user has no pending tasks in queue but workflows exist, default to All workflows view on first load.
      if ((queueRes.rows ?? []).length === 0 && enabled.length > 0) {
        setTab((prev) => (prev === 'tasks' ? 'workflows' : prev));
      }
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not load workflows.',
      });
    } finally {
      setLoadingList(false);
    }
  }, []);

  useEffect(() => {
    void loadWorkflowsAndQueue();
  }, [loadWorkflowsAndQueue]);

  const loadRunsForWorkflow = useCallback(async (wfId: string): Promise<void> => {
    if (!wfId) {
      setRuns([]);
      return;
    }
    try {
      const r = await apiRef.current.listCaptureRuns({ workflowId: wfId });
      setRuns(r.runs as RunRow[]);
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not load workflow cases.',
      });
    }
  }, []);

  useEffect(() => {
    if (workflowId) void loadRunsForWorkflow(workflowId);
  }, [workflowId, loadRunsForWorkflow]);

  const openRunWorkspace = useCallback(async (runSummary: RunRow): Promise<void> => {
    setActiveRun(runSummary);
    setRunTab('form');
    setLoadingRun(true);
    setForm(null);
    setPrefill(null);
    setReadiness({});
    setValidationIssues([]);
    setFieldValues({});
    setSignOffNote('');
    setRejectOpen(false);
    setRejectReason('');
    setBanner({ kind: 'idle' });

    try {
      const client = apiRef.current;
      const [latestRun, formRes, dataRes, readyRes, valRes] = await Promise.all([
        client.getCaptureRun(runSummary.runId).catch(() => runSummary),
        client.getCaptureRunForm(runSummary.runId).catch(() => null),
        client.getCaptureRunData(runSummary.runId).catch(() => ({ cells: {}, lastUpdatedAt: null })),
        typeof client.getWorkflowRunReadiness === 'function'
          ? client.getWorkflowRunReadiness(runSummary.runId).catch(() => ({ readiness: {} }))
          : Promise.resolve({ readiness: {} }),
        typeof client.runValidation === 'function'
          ? client.runValidation(runSummary.runId).catch(() => ({ issues: [] }))
          : Promise.resolve({ issues: [] }),
      ]);

      const resolvedRun = latestRun as RunRow;
      const resolvedForm = formRes as FormAssembly | null;
      const resolvedData = dataRes as FormPrefill;

      setActiveRun(resolvedRun);
      setForm(resolvedForm);
      setPrefill(resolvedData);
      setReadiness((readyRes.readiness ?? {}) as Record<string, Readiness>);
      setValidationIssues((valRes.issues ?? []) as ValidationIssue[]);

      // Seed editable field values from prefill cells.
      const initial: Record<string, string> = {};
      for (const [k, v] of Object.entries(resolvedData?.cells ?? {})) {
        initial[k] = v ?? '';
      }
      setFieldValues(initial);

      // Fetch any option sets needed for select fields.
      if (resolvedForm && typeof client.getOptionSet === 'function') {
        const optionUids = new Set<string>();
        for (const sec of resolvedForm.sections) {
          for (const f of sec.fields) {
            if (f.optionSetUid) optionUids.add(f.optionSetUid);
          }
        }
        if (optionUids.size > 0) {
          const loaded: Record<string, OptionItem[]> = {};
          await Promise.all(
            Array.from(optionUids).map(async (uid) => {
              try {
                const os = await client.getOptionSet(uid);
                loaded[uid] = (os.options ?? []).map((o: { code: string; displayName?: string; name?: string }) => ({
                  code: o.code,
                  displayName: o.displayName || o.name || o.code,
                }));
              } catch {
                // Keep free-text fallback if option set is unavailable offline.
              }
            }),
          );
          setOptionSets((prev) => ({ ...prev, ...loaded }));
        }
      }
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not open this workflow run.',
      });
    } finally {
      setLoadingRun(false);
    }
  }, []);

  const handleStartRun = async (e: FormEvent<HTMLFormElement>): Promise<void> => {
    e.preventDefault();
    const targetWf = startWorkflowId || workflowId;
    if (!targetWf || !referenceKey.trim()) return;
    setStarting(true);
    setBanner({ kind: 'idle' });
    try {
      const created = (await api.startCaptureRun(targetWf, referenceKey.trim())) as RunRow;
      setReferenceKey('');
      setStartOpen(false);
      setWorkflowId(targetWf);
      await Promise.all([loadWorkflowsAndQueue(), loadRunsForWorkflow(targetWf)]);
      setBanner({ kind: 'ok', message: `Started "${created.businessKey}".` });
      await openRunWorkspace(created);
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not start workflow run.',
      });
    } finally {
      setStarting(false);
    }
  };

  const activeWorkflow = activeRun ? workflowById.get(activeRun.workflowId) ?? null : null;
  const activeSteps = useMemo(() => {
    const steps = activeWorkflow?.steps ?? [];
    return [...steps].sort((a, b) => a.ordinal - b.ordinal);
  }, [activeWorkflow]);

  // Identify which step can be contributed right now.
  const currentStep = useMemo(() => {
    if (!activeRun) return null;
    if (activeRun.currentStepId) {
      const byId = activeSteps.find((s) => s.stepId === activeRun.currentStepId);
      if (byId) return byId;
    }
    return activeSteps.find((s) => readiness[s.stepId] === 'READY') ?? null;
  }, [activeRun, activeSteps, readiness]);

  const issueByField = useMemo(() => {
    const m = new Map<string, ValidationIssue>();
    for (const iss of validationIssues) {
      if (iss.fieldRef) m.set(iss.fieldRef, iss);
    }
    return m;
  }, [validationIssues]);

  const handleSubmitStep = async (e: FormEvent<HTMLFormElement>): Promise<void> => {
    e.preventDefault();
    if (!activeRun) return;

    // Validate client-side required fields before sending.
    if (form) {
      const missing: string[] = [];
      for (const sec of form.sections) {
        for (const f of sec.fields) {
          if (f.requirement === 'REQUIRED' && !(fieldValues[f.fieldRef] ?? '').trim()) {
            missing.push(fieldLabel(f));
          }
        }
      }
      if (missing.length > 0) {
        setBanner({
          kind: 'error',
          message: `Please complete required field${missing.length === 1 ? '' : 's'}: ${missing.slice(0, 3).join(', ')}${missing.length > 3 ? '…' : ''}.`,
        });
        return;
      }
    }

    setSubmitting(true);
    setBanner({ kind: 'idle' });
    try {
      const stepId = currentStep?.stepId ?? activeRun.currentStepId;
      if (stepId && typeof api.contributeWorkflowStep === 'function') {
        const payload = buildContributionPayload(
          form,
          fieldValues,
          ou.orgUnitUid,
          activeRun.businessKey,
          signOffNote,
        );
        const res = await api.contributeWorkflowStep(
          activeRun.runId,
          stepId,
          payload,
          device.deviceId,
        );
        if (res.offlineQueued) {
          setBanner({
            kind: 'ok',
            message: 'Step saved to your offline queue — it will hand off automatically when the DER edge reconnects.',
          });
        } else if (res.completed) {
          setBanner({
            kind: 'ok',
            message: 'All workflow steps are complete. The compiled DHIS2 submission is saved on the edge and queued for central synchronisation.',
          });
        } else {
          setBanner({
            kind: 'ok',
            message: `Step "${currentStep?.displayName ?? 'current step'}" submitted and handed off to the next role.`,
          });
        }
        await Promise.all([
          loadWorkflowsAndQueue(),
          loadRunsForWorkflow(activeRun.workflowId),
          openRunWorkspace(activeRun),
        ]);
      } else {
        const adv = await api.advanceCaptureRun(activeRun.runId);
        setBanner({
          kind: 'ok',
          message: adv.completedByThisCall
            ? 'Workflow completed and queued for DHIS2 synchronisation.'
            : 'Workflow advanced to the next step.',
        });
        await Promise.all([
          loadWorkflowsAndQueue(),
          loadRunsForWorkflow(activeRun.workflowId),
          openRunWorkspace(activeRun),
        ]);
      }
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not submit this step.',
      });
    } finally {
      setSubmitting(false);
    }
  };

  const handleReject = async (): Promise<void> => {
    if (!activeRun || !rejectReason.trim() || typeof api.rejectWorkflowRun !== 'function') return;
    setSubmitting(true);
    setBanner({ kind: 'idle' });
    try {
      await api.rejectWorkflowRun(activeRun.runId, rejectReason.trim());
      setRejectOpen(false);
      setRejectReason('');
      setBanner({ kind: 'ok', message: 'Workflow run marked as rejected.' });
      await Promise.all([
        loadWorkflowsAndQueue(),
        loadRunsForWorkflow(activeRun.workflowId),
        openRunWorkspace(activeRun),
      ]);
    } catch (err) {
      setBanner({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Could not reject run.',
      });
    } finally {
      setSubmitting(false);
    }
  };

  const selectedStartWorkflow = workflowById.get(startWorkflowId || workflowId) ?? null;

  const filteredRuns = useMemo(() => {
    if (runFilter === 'ALL') return runs;
    if (runFilter === 'OPEN') return runs.filter((r) => r.state === 'OPEN' || r.state === 'AWAITING');
    return runs.filter((r) => r.state === runFilter);
  }, [runs, runFilter]);

  const readyTaskCount = useMemo(
    () => queueRows.filter((q) => q.readiness === 'READY').length,
    [queueRows],
  );

  const isTerminal = activeRun?.state === 'COMPLETED' || activeRun?.state === 'REJECTED';
  const canEditStep = Boolean(
    activeRun
    && !isTerminal
    && (!form || form.ownership.isMyStep),
  );

  const resolveStepName = (wfId: string, stepId: string | null): string => {
    if (!stepId) return '—';
    const wf = workflowById.get(wfId);
    const step = wf?.steps?.find((s) => s.stepId === stepId);
    return step ? `${step.ordinal}. ${step.displayName}` : `${stepId.slice(0, 8)}…`;
  };

  return (
    <div className="wc-page">
      <style>{workflowCaptureStyles}</style>

      {/* ─── Editorial Header ─── */}
      <header className="wc-header">
        <div className="wc-header__text">
          <div className="wc-header__title-row">
            <h1 className="wc-header__title">Workflow capture</h1>
            <span
              className={`wc-tone ${online.isOnline ? 'wc-tone--ok' : 'wc-tone--warn'}`}
              title={online.isOnline ? 'Connected to DER edge' : `Offline — ${online.queuedCount} queued`}
            >
              {online.isOnline
                ? 'Online'
                : `Offline (${online.queuedCount} queued)`}
            </span>
          </div>
          <div className="wc-meta-line">
            <span>{auth.displayName || auth.username}</span>
            <span>·</span>
            <span>{ou.bound ? (ou.orgUnitDisplayName || ou.orgUnitUid) : 'Facility not bound'}</span>
            {device.deviceId && (
              <>
                <span>·</span>
                <code className="wc-mono">{device.deviceId.slice(0, 8)}…</code>
              </>
            )}
          </div>
        </div>

        <div className="wc-header__actions">
          {!activeRun && (
            <>
              <button
                type="button"
                className="wc-btn wc-btn--secondary"
                onClick={() => {
                  void loadWorkflowsAndQueue();
                  if (workflowId) void loadRunsForWorkflow(workflowId);
                }}
                disabled={loadingList}
              >
                {loadingList ? 'Refreshing…' : 'Refresh'}
              </button>
              <button
                type="button"
                className="wc-btn wc-btn--primary"
                disabled={!ou.bound || workflows.length === 0}
                onClick={() => {
                  setStartWorkflowId(workflowId || workflows[0]?.workflowId || '');
                  setStartOpen((v) => !v);
                }}
              >
                {startOpen ? 'Close form' : 'Start new workflow'}
              </button>
            </>
          )}
          {activeRun && (
            <button
              type="button"
              className="wc-btn wc-btn--secondary"
              onClick={() => {
                setActiveRun(null);
                setForm(null);
                setBanner({ kind: 'idle' });
              }}
            >
              ← Back to workflows
            </button>
          )}
        </div>
      </header>

      {!ou.bound && (
        <p className="wc-inline-alert wc-inline-alert--danger">
          This device is not bound to a facility (organisation unit) yet. Ask an administrator
          to finish provisioning before starting or submitting workflow runs.
        </p>
      )}

      {banner.kind === 'ok' && (
        <p className="wc-inline-alert wc-inline-alert--ok" data-test="wc-ok">
          {banner.message}
        </p>
      )}
      {banner.kind === 'error' && (
        <p className="wc-inline-alert wc-inline-alert--danger" data-test="wc-err">
          {banner.message}
        </p>
      )}

      {/* ─── Start New Workflow Inline Drawer ─── */}
      {startOpen && !activeRun && (
        <section className="wc-panel" data-test="wc-start-panel">
          <div className="wc-panel__head">
            <h2 className="wc-panel__title">Start new workflow</h2>
          </div>
          <form onSubmit={handleStartRun} className="wc-form-grid">
            <label className="wc-field">
              <span className="wc-field__label">Workflow</span>
              <select
                className="wc-input"
                value={startWorkflowId}
                onChange={(e) => setStartWorkflowId(e.target.value)}
              >
                {workflows.map((w) => (
                  <option key={w.workflowId} value={w.workflowId}>
                    {w.displayName} ({formatBindingKind(w.boundMetadataKind)} · {(w.steps?.length ?? 0)} step{(w.steps?.length ?? 0) === 1 ? '' : 's'})
                  </option>
                ))}
              </select>
            </label>

            <label className="wc-field">
              <span className="wc-field__label">
                {isAggregateBinding(selectedStartWorkflow?.boundMetadataKind)
                  ? 'Reporting period / facility reference'
                  : 'Case or patient reference'}
              </span>
              <div style={{ display: 'flex', gap: 8 }}>
                <input
                  className="wc-input"
                  value={referenceKey}
                  onChange={(e) => setReferenceKey(e.target.value)}
                  placeholder={
                    isAggregateBinding(selectedStartWorkflow?.boundMetadataKind)
                      ? `e.g. ${ou.orgUnitUid || 'facility'}:${currentYearMonth()}`
                      : 'e.g. ANC-2026-0042 or patient ID'
                  }
                />
                {isAggregateBinding(selectedStartWorkflow?.boundMetadataKind) && (
                  <button
                    type="button"
                    className="wc-btn wc-btn--secondary"
                    style={{ whiteSpace: 'nowrap' }}
                    onClick={() => {
                      const prefix = ou.orgUnitUid ? `${ou.orgUnitUid}:` : '';
                      setReferenceKey(`${prefix}${currentYearMonth()}`);
                    }}
                  >
                    Use {currentYearMonth()}
                  </button>
                )}
              </div>
              <span className="wc-field__hint">
                Unique case or reporting period ID.
              </span>
            </label>

            <div className="wc-form-actions">
              <button
                type="submit"
                className="wc-btn wc-btn--primary"
                disabled={!startWorkflowId || !referenceKey.trim() || starting}
              >
                {starting ? 'Starting…' : 'Start & open first step'}
              </button>
              <button
                type="button"
                className="wc-btn wc-btn--secondary"
                onClick={() => setStartOpen(false)}
              >
                Cancel
              </button>
            </div>
          </form>
        </section>
      )}

      {/* ─── EMPTY STATE: No workflows configured on the edge ─── */}
      {!loadingList && workflows.length === 0 && !activeRun && (
        <section className="wc-panel">
          <p style={{ margin: 0, fontSize: 14.5, color: 'var(--der-ink-600)' }}>
            No active workflows configured. Enable a workflow in the Admin Console to begin.
          </p>
        </section>
      )}

      {/* ─── LIST MODE: My pending tasks / All workflows & runs ─── */}
      {!activeRun && workflows.length > 0 && (
        <>
          <div className="wc-toolbar" data-test="der-wc-toolbar">
            <div className="wc-seg-group" role="tablist" aria-label="Workflow view">
              <button
                type="button"
                role="tab"
                aria-selected={tab === 'tasks'}
                className={`wc-seg-btn${tab === 'tasks' ? ' wc-seg-btn--active' : ''}`}
                onClick={() => setTab('tasks')}
              >
                My pending tasks ({readyTaskCount})
              </button>
              <button
                type="button"
                role="tab"
                aria-selected={tab === 'workflows'}
                className={`wc-seg-btn${tab === 'workflows' ? ' wc-seg-btn--active' : ''}`}
                onClick={() => setTab('workflows')}
              >
                All workflows ({workflows.length})
              </button>
            </div>

            {tab === 'workflows' && (
              <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
                <select
                  aria-label="Select workflow"
                  className="wc-input wc-input--compact"
                  value={workflowId}
                  onChange={(e) => setWorkflowId(e.target.value)}
                >
                  {workflows.map((w) => (
                    <option key={w.workflowId} value={w.workflowId}>
                      {w.displayName}
                    </option>
                  ))}
                </select>
                <div className="wc-seg-group" role="group" aria-label="Filter runs by status">
                  {(['ALL', 'OPEN', 'COMPLETED', 'REJECTED'] as const).map((f) => (
                    <button
                      key={f}
                      type="button"
                      className={`wc-seg-btn${runFilter === f ? ' wc-seg-btn--active' : ''}`}
                      onClick={() => setRunFilter(f)}
                    >
                      {f === 'ALL' ? 'All' : f === 'OPEN' ? 'In progress' : f === 'COMPLETED' ? 'Completed' : 'Rejected'}
                    </button>
                  ))}
                </div>
              </div>
            )}
          </div>

          {tab === 'tasks' ? (
            <section className="wc-panel">
              {queueRows.length === 0 ? (
                <p style={{ margin: 0, fontSize: 14.5, color: 'var(--der-ink-500)' }}>
                  No pending tasks.
                </p>
              ) : (
                <div className="wc-table-wrap">
                  <table className="wc-table">
                    <thead>
                      <tr>
                        <th>Case / reference</th>
                        <th>Workflow</th>
                        <th>Step</th>
                        <th>Role</th>
                        <th>Status</th>
                        <th>Updated</th>
                        <th>Action</th>
                      </tr>
                    </thead>
                    <tbody>
                      {queueRows.map((row) => {
                        const ready = row.readiness === 'READY';
                        return (
                          <tr key={`${row.runId}:${row.stepId}`}>
                            <td>
                              <button
                                type="button"
                                className="wc-link-btn wc-link-btn--strong"
                                onClick={() => {
                                  void openRunWorkspace({
                                    runId: row.runId,
                                    workflowId: row.workflowId,
                                    businessKey: row.businessKey,
                                    currentStepId: row.stepId,
                                    state: 'OPEN',
                                    updatedAt: row.runUpdatedAt,
                                  });
                                }}
                              >
                                {row.businessKey}
                              </button>
                            </td>
                            <td>{row.workflowName}</td>
                            <td>{row.stepOrdinal}. {row.stepName}</td>
                            <td>{formatRole(row.ownerRole)}</td>
                            <td>
                              <span className={`wc-tone ${ready ? 'wc-tone--ok' : 'wc-tone--warn'}`}>
                                {ready ? 'Ready for you' : 'Waiting on prior step'}
                              </span>
                              {row.validationErrorCount > 0 && (
                                <span className="wc-tone wc-tone--danger" style={{ marginLeft: 10 }}>
                                  {row.validationErrorCount} issue{row.validationErrorCount === 1 ? '' : 's'}
                                </span>
                              )}
                            </td>
                            <td className="wc-muted">{formatTime(row.runUpdatedAt)}</td>
                            <td>
                              <button
                                type="button"
                                className="wc-link-btn"
                                onClick={() => {
                                  void openRunWorkspace({
                                    runId: row.runId,
                                    workflowId: row.workflowId,
                                    businessKey: row.businessKey,
                                    currentStepId: row.stepId,
                                    state: 'OPEN',
                                    updatedAt: row.runUpdatedAt,
                                  });
                                }}
                              >
                                {ready ? 'Continue →' : 'View →'}
                              </button>
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          ) : (
            <section className="wc-panel">
              {filteredRuns.length === 0 ? (
                <p style={{ margin: 0, fontSize: 14.5, color: 'var(--der-ink-500)' }}>
                  {runs.length === 0
                    ? 'No runs for this workflow yet.'
                    : 'No runs match this filter.'}
                </p>
              ) : (
                <div className="wc-table-wrap">
                  <table className="wc-table">
                    <thead>
                      <tr>
                        <th>Case / reference</th>
                        <th>Current step</th>
                        <th>Status</th>
                        <th>Last updated</th>
                        <th>Action</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredRuns.map((r) => {
                        const st = formatRunState(r.state);
                        return (
                          <tr key={r.runId}>
                            <td>
                              <button
                                type="button"
                                className="wc-link-btn wc-link-btn--strong"
                                onClick={() => { void openRunWorkspace(r); }}
                              >
                                {r.businessKey}
                              </button>
                            </td>
                            <td>
                              {r.state === 'COMPLETED'
                                ? 'Finished'
                                : resolveStepName(r.workflowId, r.currentStepId)}
                            </td>
                            <td>
                              <span className={`wc-tone ${st.tone}`}>{st.label}</span>
                            </td>
                            <td className="wc-muted">{formatTime(r.updatedAt)}</td>
                            <td>
                              <button
                                type="button"
                                className="wc-link-btn"
                                onClick={() => { void openRunWorkspace(r); }}
                              >
                                Open →
                              </button>
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          )}
        </>
      )}

      {/* ─── RUN WORKSPACE: Step Progress + Upstream Context + Real Editable Form ─── */}
      {activeRun && (
        <div className="wc-workspace" data-test="wc-run-card">
          <div className="wc-workspace__head">
            <div>
              <div className="wc-breadcrumb">
                <button
                  type="button"
                  className="wc-link-btn"
                  onClick={() => {
                    setActiveRun(null);
                    setForm(null);
                    setBanner({ kind: 'idle' });
                  }}
                >
                  Workflow capture
                </button>
                <span>/</span>
                <span>{activeWorkflow?.displayName ?? 'Workflow'}</span>
              </div>
              <h2 className="wc-workspace__title">
                {activeRun.businessKey}
              </h2>
              <div className="wc-meta-line">
                <span className={`wc-tone ${formatRunState(activeRun.state).tone}`}>
                  {formatRunState(activeRun.state).label}
                </span>
                <span>·</span>
                <span>Updated {formatTime(activeRun.updatedAt)}</span>
                <span>·</span>
                <span>Run ID <code className="wc-mono">{activeRun.runId.slice(0, 8)}…</code></span>
              </div>
            </div>
          </div>

          {/* Focused Run Workspace Tabs (one content view at a time) */}
          <nav className="wc-tabs" role="tablist" aria-label="Run workspace sections">
            <button
              type="button"
              role="tab"
              aria-selected={runTab === 'form'}
              className={`wc-tab${runTab === 'form' ? ' wc-tab--active' : ''}`}
              onClick={() => setRunTab('form')}
            >
              {isTerminal ? 'Recorded values' : (currentStep ? `Step ${currentStep.ordinal}: ${currentStep.displayName}` : 'Current step')}
            </button>
            {activeSteps.length > 0 && (
              <button
                type="button"
                role="tab"
                aria-selected={runTab === 'steps'}
                className={`wc-tab${runTab === 'steps' ? ' wc-tab--active' : ''}`}
                onClick={() => setRunTab('steps')}
              >
                Steps ({activeSteps.length})
              </button>
            )}
            <button
              type="button"
              role="tab"
              aria-selected={runTab === 'previous'}
              className={`wc-tab${runTab === 'previous' ? ' wc-tab--active' : ''}`}
              onClick={() => setRunTab('previous')}
            >
              Previous entries
            </button>
          </nav>

          {loadingRun ? (
            <p className="wc-muted">Loading…</p>
          ) : runTab === 'steps' ? (
            <section className="wc-panel">
              <div className="wc-table-wrap">
                <table className="wc-table">
                  <thead>
                    <tr>
                      <th>Step</th>
                      <th>Assigned role</th>
                      <th>Status</th>
                    </tr>
                  </thead>
                  <tbody>
                    {activeSteps.map((s) => {
                      const isCurrent = s.stepId === (currentStep?.stepId ?? activeRun.currentStepId);
                      const isMyTurn = isCurrent && (!form || form.ownership.isMyStep);
                      const r = activeRun.state === 'COMPLETED'
                        ? { label: 'Completed', tone: 'wc-tone--ok' }
                        : formatReadiness(readiness[s.stepId], isMyTurn);
                      return (
                        <tr key={s.stepId}>
                          <td>
                            <strong style={{ fontWeight: isCurrent ? 700 : 500 }}>
                              {s.ordinal}. {s.displayName}
                            </strong>
                            {isCurrent && !isTerminal && (
                              <span className="wc-muted" style={{ marginLeft: 8 }}>(active)</span>
                            )}
                          </td>
                          <td>{formatRole(s.ownerRole)}</td>
                          <td>
                            <span className={`wc-tone ${r.tone}`}>{r.label}</span>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </section>
          ) : runTab === 'previous' ? (
            <section className="wc-panel">
              {form && form.upstreamContext.length > 0 ? (
                <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
                  {form.upstreamContext.map((step) => (
                    <div key={step.stepId}>
                      <h4 className="wc-section-title">{step.stepDisplayName}</h4>
                      <dl className="wc-kv-list">
                        {step.fields.map((f) => (
                          <div key={f.fieldRef} className="wc-kv-row">
                            <dt>{fieldLabel(f)}</dt>
                            <dd>{prefill?.cells[f.fieldRef] || '—'}</dd>
                          </div>
                        ))}
                      </dl>
                    </div>
                  ))}
                </div>
              ) : prefill && Object.keys(prefill.cells).length > 0 ? (
                <dl className="wc-kv-list">
                  {Object.entries(prefill.cells).map(([k, v]) => (
                    <div key={k} className="wc-kv-row">
                      <dt><code className="wc-mono">{k}</code></dt>
                      <dd>{v || '—'}</dd>
                    </div>
                  ))}
                </dl>
              ) : (
                <p className="wc-muted" style={{ margin: 0, fontSize: 14 }}>
                  No earlier entries recorded.
                </p>
              )}
            </section>
          ) : (
            <section className="wc-panel" style={{ maxWidth: 720 }}>
              {/* Ownership / Device Revocation guidance */}
              {form && !form.ownership.isMyStep && !isTerminal && (
                <p className="wc-inline-alert wc-inline-alert--warn">
                  {form.ownership.blockingReason === 'DEVICE_REVOKED'
                    ? 'Assigned device revoked — needs reassignment.'
                    : `Read-only — assigned to ${formatRole(form.ownership.ownerRole)}${form.ownership.ownerDeviceId ? ` (${form.ownership.ownerDeviceId.slice(0, 8)}…)` : ''}.`}
                </p>
              )}

              {/* Run-level validation issues */}
              {validationIssues.length > 0 && (
                <div className="wc-issues" data-test="wc-validation-issues">
                  <div className="wc-issues__title">
                    Validation ({validationIssues.length})
                  </div>
                  <ul className="wc-issues__list">
                    {validationIssues.map((iss) => (
                      <li
                        key={iss.issueId}
                        className={iss.severity === 'ERROR' ? 'wc-tone--danger' : 'wc-tone--warn'}
                      >
                        <strong>{iss.severity === 'ERROR' ? 'Error' : 'Notice'}:</strong> {iss.message}
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              <form onSubmit={handleSubmitStep} className="wc-form-grid">
                {form && form.sections.length > 0 ? (
                  form.sections.map((sec, idx) => (
                    <div key={sec.sectionUid ?? `sec-${idx}`} className="wc-section-block">
                      {sec.displayName && (
                        <h4 className="wc-section-title">{sec.displayName}</h4>
                      )}
                      <div className="wc-fields-stack">
                        {sec.fields.map((f) => {
                          const val = fieldValues[f.fieldRef] ?? '';
                          const disabled = !canEditStep || f.requirement === 'READONLY';
                          const issue = issueByField.get(f.fieldRef);
                          const opts = f.optionSetUid ? optionSets[f.optionSetUid] : undefined;

                          return (
                            <label key={f.fieldRef} className="wc-field">
                              <span className="wc-field__label">
                                {fieldLabel(f)}
                                {f.requirement === 'REQUIRED' && (
                                  <span className="wc-tone--danger" aria-hidden="true"> *</span>
                                )}
                                {f.requirement === 'READONLY' && (
                                  <span className="wc-muted"> (read-only)</span>
                                )}
                              </span>

                              {renderFieldControl(
                                f,
                                val,
                                disabled,
                                opts,
                                (next) => setFieldValues((prev) => ({ ...prev, [f.fieldRef]: next })),
                              )}

                              {issue && (
                                <span
                                  className={`wc-field__hint ${issue.severity === 'ERROR' ? 'wc-tone--danger' : 'wc-tone--warn'}`}
                                >
                                  {issue.message}
                                </span>
                              )}
                            </label>
                          );
                        })}
                      </div>
                    </div>
                  ))
                ) : (
                  !isTerminal && (
                    <label className="wc-field">
                      <span className="wc-field__label">Review note (optional)</span>
                      <textarea
                        className="wc-input wc-textarea"
                        rows={3}
                        disabled={!canEditStep}
                        value={signOffNote}
                        onChange={(e) => setSignOffNote(e.target.value)}
                        placeholder="Optional handoff note…"
                      />
                    </label>
                  )
                )}

                {!isTerminal && (
                  <div className="wc-form-actions">
                    <button
                      type="submit"
                      className="wc-btn wc-btn--primary"
                      disabled={!canEditStep || submitting}
                    >
                      {submitting
                        ? 'Submitting…'
                        : activeSteps.length > 0
                            && currentStep
                            && currentStep.ordinal === activeSteps[activeSteps.length - 1].ordinal
                          ? 'Complete workflow'
                          : 'Submit & hand off'}
                    </button>
                    {typeof api.rejectWorkflowRun === 'function' && (
                      <button
                        type="button"
                        className="wc-btn wc-btn--ghost-danger"
                        disabled={submitting}
                        onClick={() => setRejectOpen((v) => !v)}
                      >
                        {rejectOpen ? 'Cancel' : 'Reject'}
                      </button>
                    )}
                  </div>
                )}
              </form>

              {rejectOpen && !isTerminal && (
                <div className="wc-reject-box">
                  <label className="wc-field">
                    <span className="wc-field__label">Rejection reason</span>
                    <input
                      className="wc-input"
                      value={rejectReason}
                      onChange={(e) => setRejectReason(e.target.value)}
                      placeholder="Reason for rejecting…"
                    />
                  </label>
                  <div className="wc-form-actions">
                    <button
                      type="button"
                      className="wc-btn wc-btn--danger"
                      disabled={!rejectReason.trim() || submitting}
                      onClick={() => { void handleReject(); }}
                    >
                      Confirm rejection
                    </button>
                  </div>
                </div>
              )}
            </section>
          )}
        </div>
      )}
    </div>
  );
}

/* ─── Field Control Renderer (supports all DHIS2 value types) ───────── */

function renderFieldControl(
  field: FormField,
  value: string,
  disabled: boolean,
  options: OptionItem[] | undefined,
  onChange: (next: string) => void,
): JSX.Element {
  const vt = field.valueType;

  if (options && options.length > 0) {
    return (
      <select
        className="wc-input"
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(e.target.value)}
      >
        <option value="">— Select —</option>
        {options.map((o) => (
          <option key={o.code} value={o.code}>
            {o.displayName}
          </option>
        ))}
      </select>
    );
  }

  if (vt === 'BOOLEAN' || vt === 'TRUE_ONLY') {
    return (
      <span className="wc-checkbox-row">
        <input
          type="checkbox"
          checked={value === 'true'}
          disabled={disabled}
          onChange={(e) => onChange(e.target.checked ? 'true' : (vt === 'TRUE_ONLY' ? '' : 'false'))}
        />
        <span>{value === 'true' ? 'Yes' : 'No'}</span>
      </span>
    );
  }

  if (vt === 'LONG_TEXT') {
    return (
      <textarea
        className="wc-input wc-textarea"
        rows={3}
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(e.target.value)}
      />
    );
  }

  if (
    vt === 'NUMBER'
    || vt === 'INTEGER'
    || vt === 'INTEGER_POSITIVE'
    || vt === 'INTEGER_NEGATIVE'
    || vt === 'INTEGER_ZERO_OR_POSITIVE'
    || vt === 'PERCENTAGE'
    || vt === 'UNIT_INTERVAL'
  ) {
    return (
      <input
        type="number"
        className="wc-input"
        value={value}
        disabled={disabled}
        step={vt.startsWith('INTEGER') ? '1' : 'any'}
        onChange={(e) => onChange(e.target.value)}
      />
    );
  }

  if (vt === 'DATE') {
    return (
      <input
        type="date"
        className="wc-input"
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(e.target.value)}
      />
    );
  }

  if (vt === 'DATETIME') {
    return (
      <input
        type="datetime-local"
        className="wc-input"
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(e.target.value)}
      />
    );
  }

  if (vt === 'TIME') {
    return (
      <input
        type="time"
        className="wc-input"
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(e.target.value)}
      />
    );
  }

  return (
    <input
      type="text"
      className="wc-input"
      value={value}
      disabled={disabled}
      onChange={(e) => onChange(e.target.value)}
    />
  );
}

/* ─── Full-width, soft borderless styles matching About / Help ─────── */

const workflowCaptureStyles = `
.wc-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: 100%;
  max-width: none;
  margin: 0;
  padding: 10px 18px 22px;
  background: transparent;
  color: var(--der-ink-800, #1f2f46);
  line-height: 1.5;
  box-sizing: border-box;
}

.wc-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-header__text {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.wc-header__title-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}

.wc-header__title {
  margin: 0;
  font-size: 20px;
  line-height: 1.2;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
  letter-spacing: -0.015em;
}

.wc-header__sub {
  margin: 0;
  font-size: 15px;
  color: var(--der-ink-600, #475569);
  max-width: 780px;
}

.wc-meta-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--der-ink-500, #64748b);
}

.wc-header__actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.wc-tabs {
  display: flex;
  align-items: center;
  gap: 18px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow-x: auto;
  margin-top: -4px;
}

.wc-tab {
  appearance: none;
  background: transparent;
  border: none;
  border-bottom: 2px solid transparent;
  padding: 6px 2px;
  margin-bottom: -1px;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--der-ink-500, #64748b);
  cursor: pointer;
  white-space: nowrap;
}

.wc-tab:hover { color: var(--der-ink-900, #0f1c2e); }

.wc-tab--active {
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
  border-bottom-color: var(--der-ink-900, #0f1c2e);
}

.wc-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.wc-seg-group {
  display: inline-flex;
  border: 1px solid var(--der-border-subtle, #dce3ec);
  border-radius: 0;
  overflow: hidden;
  background: transparent;
}

.wc-seg-btn {
  appearance: none;
  border: none;
  background: transparent;
  padding: 7px 14px;
  font-size: 13px;
  font-weight: 500;
  color: var(--der-ink-600, #475569);
  cursor: pointer;
  border-right: 1px solid var(--der-border-subtle, #dce3ec);
}

.wc-seg-btn:last-child { border-right: none; }

.wc-seg-btn--active {
  background: rgba(17, 29, 46, 0.07);
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
}

.wc-seg-btn:not(.wc-seg-btn--active):hover {
  background: rgba(17, 29, 46, 0.035);
  color: var(--der-ink-900, #0f1c2e);
}

.wc-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 0;
  background: transparent;
  border: none;
}

.wc-panel__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-panel__title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 600;
  color: var(--der-ink-900, #0f1c2e);
  letter-spacing: -0.01em;
}

.wc-panel__subtitle {
  margin: 3px 0 0;
  font-size: 13.5px;
  color: var(--der-ink-500, #64748b);
}

.wc-pipeline {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 10px 24px;
}

.wc-pipeline__step {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: 14px;
}

.wc-pipeline__num {
  font-weight: 700;
  color: var(--der-ink-500, #64748b);
}

.wc-pipeline__name {
  font-weight: 600;
  color: var(--der-ink-900, #0f1c2e);
}

.wc-pipeline__role {
  font-size: 13px;
  color: var(--der-ink-500, #64748b);
}

.wc-table-wrap {
  width: 100%;
  overflow-x: auto;
}

.wc-table {
  width: 100%;
  max-width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  background: transparent;
}

.wc-table thead th {
  text-align: left;
  font-size: 11.5px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
  padding: 7px 12px 7px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wc-table tbody td {
  padding: 7px 12px 7px 0;
  font-size: 13.5px;
  color: var(--der-ink-800, #1f2f46);
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: middle;
}

.wc-table thead th:last-child,
.wc-table tbody td:last-child {
  padding-right: 0;
}

.wc-table tbody tr:hover td {
  background: rgba(17, 29, 46, 0.025);
}

.wc-tone {
  font-size: 13.5px;
  font-weight: 600;
}
.wc-tone--ok { color: var(--der-success-ink, #166534); }
.wc-tone--warn { color: var(--der-warning-ink, #9a5b13); }
.wc-tone--danger { color: var(--der-danger-ink, #b91c1c); }
.wc-tone--info { color: var(--der-ink-700, #334155); }
.wc-tone--neutral { color: var(--der-ink-500, #64748b); }

.wc-muted { color: var(--der-ink-500, #64748b); }

.wc-mono {
  font-family: var(--der-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 13px;
}

.wc-inline-alert {
  margin: 0;
  padding: 10px 0;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
  font-size: 14px;
  font-weight: 500;
}
.wc-inline-alert--ok { color: var(--der-success-ink, #166534); }
.wc-inline-alert--warn { color: var(--der-warning-ink, #9a5b13); }
.wc-inline-alert--danger { color: var(--der-danger-ink, #b91c1c); }

.wc-btn {
  appearance: none;
  padding: 8px 16px;
  min-height: 36px;
  border-radius: 0;
  font-size: 13.5px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: background 120ms ease, border-color 120ms ease;
}
.wc-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.wc-btn--primary {
  background: var(--der-primary, #147cd7);
  border: 1px solid var(--der-primary-700, #1063ad);
  color: #ffffff;
}
.wc-btn--secondary {
  background: transparent;
  border: 1px solid var(--der-border, #cbd5e1);
  color: var(--der-ink-900, #0f1c2e);
}
.wc-btn--secondary:hover:not(:disabled) { background: rgba(17, 29, 46, 0.04); }
.wc-btn--danger {
  background: var(--der-danger-ink, #b91c1c);
  border: 1px solid var(--der-danger-ink, #b91c1c);
  color: #ffffff;
}
.wc-btn--ghost-danger {
  background: transparent;
  border: 1px solid var(--der-border-subtle, #dce3ec);
  color: var(--der-danger-ink, #b91c1c);
}

.wc-link-btn {
  appearance: none;
  background: none;
  border: none;
  padding: 0;
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--der-brand-500, #147cd7);
  cursor: pointer;
}
.wc-link-btn:hover { text-decoration: underline; }
.wc-link-btn--strong {
  color: var(--der-ink-900, #0f1c2e);
  font-weight: 600;
}

.wc-workspace {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.wc-breadcrumb {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--der-ink-500, #64748b);
  margin-bottom: 2px;
}

.wc-workspace__title {
  margin: 0 0 3px;
  font-size: 17px;
  font-weight: 700;
  color: var(--der-ink-900, #0f1c2e);
}

.wc-grid-2 {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  column-gap: 28px;
  row-gap: 14px;
  align-items: start;
}

.wc-form-grid {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wc-section-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.wc-section-title {
  margin: 0;
  font-size: 12px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--der-ink-500, #64748b);
}

.wc-fields-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wc-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.wc-field__label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--der-ink-800, #1f2f46);
}

.wc-field__hint {
  font-size: 12.5px;
  color: var(--der-ink-500, #64748b);
}

.wc-input {
  width: 100%;
  box-sizing: border-box;
  min-height: 38px;
  padding: 7px 11px;
  border: 1px solid var(--der-border-subtle, #cbd5e1);
  border-radius: 0;
  background: rgba(255, 255, 255, 0.78);
  color: var(--der-ink-900, #0f1c2e);
  font-size: 14px;
  font-family: inherit;
}

.wc-input:focus {
  outline: none;
  background: #ffffff;
  border-color: var(--der-border-strong, #64748b);
}

.wc-input:disabled {
  background: transparent;
  color: var(--der-ink-600, #475569);
}

.wc-input--compact {
  width: auto;
  min-width: 220px;
  min-height: 34px;
  padding: 5px 10px;
}

.wc-textarea {
  resize: vertical;
  min-height: 76px;
}

.wc-checkbox-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}

.wc-form-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding-top: 6px;
}

.wc-reject-box {
  padding-top: 14px;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wc-issues {
  padding: 10px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}

.wc-issues__title {
  font-size: 13px;
  font-weight: 700;
  color: var(--der-ink-800, #1f2f46);
  margin-bottom: 6px;
}

.wc-issues__list {
  margin: 0;
  padding-left: 18px;
  font-size: 13.5px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wc-kv-list {
  display: flex;
  flex-direction: column;
  margin: 4px 0 0;
}

.wc-kv-row {
  display: grid;
  grid-template-columns: minmax(130px, 180px) minmax(0, 1fr);
  gap: 12px;
  padding: 6px 0;
  border-bottom: 1px solid var(--der-border-subtle, #e3e8ef);
}
.wc-kv-row:last-child { border-bottom: none; }
.wc-kv-row dt { font-size: 13.5px; color: var(--der-ink-500, #64748b); }
.wc-kv-row dd { margin: 0; font-size: 14px; color: var(--der-ink-900, #0f1c2e); word-break: break-word; }

.wc-note {
  margin: 10px 0 0;
  padding-top: 14px;
  border-top: 1px solid var(--der-border-subtle, #e3e8ef);
  font-size: 13.5px;
  color: var(--der-ink-500, #64748b);
}
.wc-note strong { color: var(--der-ink-700, #334155); }

@media (max-width: 1024px) {
  .wc-grid-2 { grid-template-columns: 1fr; }
}

@media (max-width: 768px) {
  .wc-page { padding: 12px 14px 32px; }
  .wc-kv-row { grid-template-columns: 1fr; gap: 2px; }
}
`;
