import * as ShellReact from 'react';
import * as ShellReactJsxRuntime from 'react/jsx-runtime';
import * as ShellReactDom from 'react-dom';
import * as ShellReactDomClient from 'react-dom/client';
import * as ShellReactRouterDom from 'react-router-dom';
import { useAuth as useShellAuth } from '../auth/AuthContext';
import { useOrgUnitBinding as useShellOrgUnit } from '../orgunit/OrgUnitBindingContext';
import { useOnlineStatus as useShellOnline } from '../offline/useOnlineStatus';
import { count as queueCount } from '../offline/queue';
import { derStorage, derVault, type DerStorageApi, type DerVaultBrowserApi } from '../storage';
import * as edgeApi from '../api/edgeApi';
import { ScreenCard as ShellScreenCard, StatusPill as ShellStatusPill } from '../shell/ScreenCard';
import { useEffect, useMemo, useState } from 'react';
import { useDeviceEnrollment } from '../device/useDeviceEnrollment';

/**
 * Shell-side implementation of the SDK surface. Installed on
 * `globalThis.__DER_SDK_RUNTIME__` at boot by `main.tsx`; the
 * published `/vendor/der-app-sdk.js` bridge forwards every
 * exported symbol to this object. One React instance, one context
 * tree, every DER-dispatched app feels native.
 */

const DER_API = Object.freeze({
  submitAggregate: edgeApi.submitAggregate,
  submitEvent: edgeApi.submitEvent,
  deleteEvent: edgeApi.deleteEvent,
  listEvents: edgeApi.listEvents,
  listDrafts: edgeApi.listDrafts,
  dhis2Ping: edgeApi.dhis2Ping,
  getDataSetMeta: edgeApi.getDataSetMeta,
  listDataSets: edgeApi.listDataSets,
  readAggregateValues: edgeApi.readAggregateValues,
  readAggregateFormSyncState: edgeApi.readAggregateFormSyncState,
  health: edgeApi.health,
  getDataSetFormMetadata: edgeApi.getDataSetFormMetadata,
  getDataEntryFormHtml: edgeApi.getDataEntryFormHtml,
  listValidationRules: edgeApi.listValidationRules,
  listAllDataElements: edgeApi.listAllDataElements,
  listAllCategoryCombos: edgeApi.listAllCategoryCombos,
  listAllCategoryOptionCombos: edgeApi.listAllCategoryOptionCombos,
  getCompletion: edgeApi.getCompletion,
  markCompletion: edgeApi.markCompletion,
  listTrackerEntities: edgeApi.listTrackerEntities,
  enrolTei: edgeApi.enrolTei,
  updateTeiAttributes: edgeApi.updateTeiAttributes,
  listEnrolmentNotes: edgeApi.listEnrolmentNotes,
  addEnrolmentNote: edgeApi.addEnrolmentNote,
  createEnrollment: edgeApi.createEnrollment,
  deleteEnrollment: edgeApi.deleteEnrollment,
  deleteTrackedEntity: edgeApi.deleteTrackedEntity,
  listCaptureWorkflows: edgeApi.listCaptureWorkflows,
  listCaptureRuns: edgeApi.listCaptureRuns,
  startCaptureRun: edgeApi.startCaptureRun,
  getCaptureRun: edgeApi.getCaptureRun,
  getCaptureRunForm: edgeApi.getCaptureRunForm,
  getCaptureRunData: edgeApi.getCaptureRunData,
  advanceCaptureRun: edgeApi.advanceCaptureRun,
  listWorkflowQueue: edgeApi.listWorkflowQueue,
  getWorkflowRunReadiness: edgeApi.getWorkflowRunReadiness,
  contributeWorkflowStep: edgeApi.contributeWorkflowStep,
  rejectWorkflowRun: edgeApi.rejectWorkflowRun,
  runValidation: edgeApi.runValidation,
  listPrograms: edgeApi.listPrograms,
  listCaptureProgramStages: edgeApi.listCaptureProgramStages,
  getCaptureStageForm: edgeApi.getCaptureStageForm,
  listCaptureProgramEvents: edgeApi.listCaptureProgramEvents,
  listProgramRules: edgeApi.listProgramRules,
  listProgramRuleVariables: edgeApi.listProgramRuleVariables,
  listProgramRuleActions: edgeApi.listProgramRuleActions,
  getCaptureProgramTeiType: edgeApi.getCaptureProgramTeiType,
  listCaptureTeiTypeAttributes: edgeApi.listCaptureTeiTypeAttributes,
  listCaptureTeiEnrollments: edgeApi.listCaptureTeiEnrollments,
  listCaptureEnrollmentEvents: edgeApi.listCaptureEnrollmentEvents,
  getCaptureEventDetail: edgeApi.getCaptureEventDetail,
  listTrackerRelationships: edgeApi.listTrackerRelationships,
  listRelationshipTypes: edgeApi.listRelationshipTypes,
  submitTrackerRelationship: edgeApi.submitTrackerRelationship,
  deleteTrackerRelationship: edgeApi.deleteTrackerRelationship,
  getOptionSet: edgeApi.getOptionSet,
  triggerSyncJob: edgeApi.triggerSyncJob,
  listJournalStateBatch: edgeApi.listJournalStateBatch,
});

function useDerApi(): typeof DER_API {
  return DER_API;
}

const EMPTY_AUTH = Object.freeze({ username: '', displayName: '', roles: Object.freeze([] as string[]) });
const EMPTY_ORG_UNIT = Object.freeze({ bound: false, orgUnitUid: '', orgUnitPath: '', orgUnitDisplayName: '' });

/**
 * Flatten the shell's AuthContext into the shape documented by
 * `@der/app-sdk`: apps read `auth.username`, `auth.displayName`,
 * `auth.roles[]` directly. When the shell is in INITIAL / ANONYMOUS
 * / EDGE_DOWN (no user), return a safe empty shape so apps never
 * see `undefined.displayName`.
 */
function useAppAuth(): {
  readonly username: string;
  readonly displayName: string;
  readonly roles: readonly string[];
} {
  const ctx = useShellAuth();
  return useMemo(() => {
    if (ctx.state.status !== 'AUTHENTICATED') {
      return EMPTY_AUTH;
    }
    const u = ctx.state.user;
    return {
      username: u.username ?? '',
      displayName: u.displayName ?? u.username ?? '',
      roles: u.roles ?? [],
    };
  }, [ctx.state]);
}

/** DER device identity — surfaced so apps can detect
 *  step-assigned distributed workflows (ownerDeviceId match). */
function useAppDevice(): { deviceId: string | null;
    status: string | null } {
  const enroll = useDeviceEnrollment();
  const deviceId = enroll?.deviceId ?? null;
  const status = enroll?.status ?? null;
  return useMemo(() => ({ deviceId, status }), [deviceId, status]);
}

function useAppOnline(): { isOnline: boolean; queuedCount: number } {
  const isOnline = useShellOnline();
  const [queuedCount, setQ] = useState(0);
  useEffect(() => {
    let cancelled = false;
    queueCount().then((n) => { if (!cancelled) setQ(n); }).catch(() => undefined);
    return () => { cancelled = true; };
  }, [isOnline]);
  return useMemo(() => ({ isOnline, queuedCount }), [isOnline, queuedCount]);
}

/**
 * Flatten the shell's OrgUnitBinding context value into the shape
 * documented by `@der/app-sdk` — apps read `ou.bound`,
 * `ou.orgUnitUid`, `ou.orgUnitPath` directly, not `ou.state.binding.*`.
 * LOADING / ERROR / unbound surfaces as `bound=false` so apps can
 * render their "not provisioned" fallback consistently.
 */
function useAppOrgUnit(): {
  readonly bound: boolean;
  readonly orgUnitUid: string;
  readonly orgUnitPath: string;
  readonly orgUnitDisplayName: string;
} {
  const ctx = useShellOrgUnit();
  return useMemo(() => {
    if (ctx.state.status !== 'READY' || !ctx.state.binding.bound) {
      return EMPTY_ORG_UNIT;
    }
    const b = ctx.state.binding;
    return {
      bound: true,
      orgUnitUid: b.orgUnitId ?? '',
      orgUnitPath: b.orgUnitPath ?? '',
      orgUnitDisplayName: b.orgUnitDisplayName ?? b.orgUnitId ?? '',
    };
  }, [ctx.state]);
}

function useAppVault(): DerVaultBrowserApi {
  return derVault;
}

function useAppStorage(): DerStorageApi {
  return derStorage;
}

export const sdkRuntime = {
  useAuth: useAppAuth,
  useOrgUnitBinding: useAppOrgUnit,
  useOnlineStatus: useAppOnline,
  useDevice: useAppDevice,
  useDerApi,
  useVault: useAppVault,
  useStorage: useAppStorage,
  derVault,
  derStorage,
  ScreenCard: ShellScreenCard,
  StatusPill: ShellStatusPill,
} as const;

/**
 * Install the SDK on globalThis once, before any app can load.
 *
 * Also publishes the shell's React / ReactDOM / Router instances
 * so the generated /vendor/<name>.js files can re-export from them
 * — guaranteeing shell and apps share **one** React, which is
 * what React's hook rules (and our shared context providers)
 * require.
 */
export function installSdkRuntime(): void {
  const g = globalThis as unknown as {
    __DER_SDK_RUNTIME__: typeof sdkRuntime;
    __DER_SHELL_VENDOR__: Record<string, unknown>;
  };
  g.__DER_SDK_RUNTIME__ = sdkRuntime;
  g.__DER_SHELL_VENDOR__ = {
    react: ShellReact,
    'react/jsx-runtime': ShellReactJsxRuntime,
    'react-dom': ShellReactDom,
    'react-dom/client': ShellReactDomClient,
    'react-router-dom': ShellReactRouterDom,
  };
}
