/**
 * Thin wrapper around the DER /edge-api/v1/* endpoints.
 *
 * These are NOT DHIS2-shaped — they are DER's coordination API (auth, sync,
 * provisioning, system). The DHIS2-shaped reads (/api/*) go through
 * @dhis2/app-runtime's Data Engine. Both paths use the same DER_SESSION cookie,
 * so once a user signs in via POST /edge-api/v1/auth/sign-in the Data Engine
 * works too.
 */

export interface SignInResponse {
  userId: string;
  username: string;
  displayName: string;
  roles: string[];
  expiresAt: string;
}

export class EdgeApiError extends Error {
  public readonly status: number;
  public readonly code: 'INVALID_CREDENTIALS' | 'RATE_LIMITED' | 'EDGE_UNREACHABLE' | 'UNKNOWN';

  constructor(status: number, code: EdgeApiError['code'], message: string) {
    super(message);
    this.status = status;
    this.code = code;
    this.name = 'EdgeApiError';
  }
}

/**
 * ADR-0023 D-DOE-5. Reads the installation UUID from localStorage so
 * every write carries X-DER-Device-Id. Returns null when no device is
 * enrolled yet or localStorage is unavailable (private-mode / tests).
 */
function readDeviceHeader(): string | null {
  try {
    return window.localStorage.getItem('der_device_id');
  } catch {
    return null;
  }
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    const headers: Record<string, string> = body == null
      ? { Accept: 'application/json' }
      : { Accept: 'application/json', 'Content-Type': 'application/json' };
    const device = readDeviceHeader();
    if (device) {
      headers['X-DER-Device-Id'] = device;
    }
    response = await fetch(path, {
      method,
      credentials: 'include',
      headers,
      body: body == null ? undefined : JSON.stringify(body),
    });
  } catch (err) {
    throw new EdgeApiError(0, 'EDGE_UNREACHABLE',
      `edge unreachable (${method} ${path}): ${String(err)}`);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  if (response.ok) {
    const text = await response.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
  if (response.status === 401) {
    throw new EdgeApiError(401, 'INVALID_CREDENTIALS', 'invalid credentials');
  }
  if (response.status === 429) {
    throw new EdgeApiError(429, 'RATE_LIMITED', 'too many attempts; try again shortly');
  }
  if (response.status === 0 || response.status >= 500) {
    throw new EdgeApiError(response.status, 'EDGE_UNREACHABLE', `edge responded ${response.status}`);
  }
  throw new EdgeApiError(response.status, 'UNKNOWN', `unexpected status ${response.status}`);
}

export function signIn(username: string, password: string): Promise<SignInResponse> {
  return request<SignInResponse>('POST', '/edge-api/v1/auth/sign-in', { username, password });
}

export function signOut(): Promise<void> {
  return request<void>('POST', '/edge-api/v1/auth/sign-out');
}

export function session(): Promise<SignInResponse> {
  return request<SignInResponse>('GET', '/edge-api/v1/auth/session');
}

/** Minimal shape of a DHIS2 data-set payload served by the mirror at
 *  /api/dataSets/{uid}. The client reads the periodType so it can
 *  generate the appropriate period picker without the operator having
 *  to type a DHIS2 period id by hand. */
export interface DataSetMeta {
  id: string;
  displayName?: string;
  name?: string;
  periodType?: string;
  /** DHIS2 — how many future periods may be opened for entry
   *  (default 0 = the current period is NOT available until it
   *  ends, past periods only). Honoured by the period picker so
   *  operators can never submit values Central would reject as
   *  outside the open window. */
  openFuturePeriods?: number;
  /** DHIS2 — grace window after a period ends during which entry
   *  stays open. 0 = closes as soon as the period ends. */
  expiryDays?: number;
  /** DHIS2 — target lag between period end and data entry
   *  completion; informational, not enforced. */
  timelyDays?: number;
  formType?: 'CUSTOM' | 'SECTION' | 'DEFAULT' | string;
  dataEntryForm?: {
    id: string;
    name?: string;
    /** The actual DHIS2 custom-form HTML. May be absent on
     *  SECTION / DEFAULT datasets or when the mirror didn't sync
     *  the field (field-mask default on /api/dataSets omits
     *  `htmlCode`; the C-UI-5f slice-2 client fetches it
     *  explicitly via `?fields=…dataEntryForm[id,name,htmlCode]`
     *  when it needs to render). */
    htmlCode?: string;
  } | null;
}

export function getDataSetMeta(dataSetUid: string): Promise<DataSetMeta> {
  // Ask for the entry-window fields by name. DER's mirror emits the
  // whole payload regardless of ?fields=, but DHIS2 2.44 defaults to
  // a narrow projection that omits openFuturePeriods / expiryDays —
  // naming them here keeps the client behaviour identical whether
  // we talk to the mirror or straight to central.
  // Brackets must be percent-encoded — Tomcat 10 rejects literal
  // `[`/`]` in the query string as RFC 3986 violation, which
  // produces a 400 BAD_REQUEST before the controller sees it.
  const q = 'fields=id,displayName,name,periodType,formType,'
          + 'openFuturePeriods,expiryDays,timelyDays,'
          + 'dataEntryForm%5Bid,name%5D';
  return request<DataSetMeta>('GET',
    `/api/dataSets/${encodeURIComponent(dataSetUid)}?${q}`);
}

/**
 * List all datasets in the DER mirror — used by the device
 * client's data-entry app to populate the dataset picker. The
 * mirror follows the bound-OU's assignments (sync job filters
 * on OU), so there's no extra `?filter=organisationUnits.id`
 * needed for pilot deployments. `paging=false` to get them all
 * in a single round-trip (datasets are a bounded set per OU).
 */
export function listDataSets(orgUnit?: string): Promise<{
  dataSets: Array<{
    id: string; displayName?: string; name?: string;
    periodType?: string; formType?: string;
  }>;
}> {
  const fields = 'id,displayName,name,periodType,formType';
  const q = new URLSearchParams({ fields, paging: 'false' });
  if (orgUnit && orgUnit.trim()) q.set('orgUnit', orgUnit.trim());
  return request('GET', `/api/dataSets?${q.toString()}`);
}

/**
 * Fetch the full dataset metadata expansion needed to populate
 * DHIS2's `dhis2.de.*` globals before loading a custom form.
 * Calls DER's /api/dataSets/{uid} with a nested `fields=` mask so
 * data elements, option sets, categoryCombos, indicators all come
 * back in one round-trip. Returns the raw payload — the caller
 * reshapes into the shape form.js + entry.js expect.
 */
export function getDataSetFormMetadata(dataSetUid: string): Promise<unknown> {
  // DHIS2's dhis-web-dataentry prefers displayFormName -> displayName
  // -> formName -> name for every user-facing label. Every nested
  // entity requests both `name` (fallback) + `displayName` (and
  // `displayFormName` where applicable) so the renderer never has
  // to fall back to a raw UID.
  const fields = [
    'id,name,displayName,periodType,formType,version',
    'categoryCombo[id,name,displayName,'
      + 'categories[id,name,displayName,'
      + 'categoryOptions[id,name,displayName]],'
      + 'categoryOptionCombos[id,name,displayName]]',
    'dataSetElements[dataElement[id,name,displayName,formName,'
      + 'displayFormName,valueType,optionSet'
      + '[id,name,options[id,code,name,displayName]],categoryCombo'
      + '[id,name,displayName,categoryOptionCombos[id,name,displayName]]]]',
    'indicators[id,name,displayName,numerator,denominator,'
      + 'indicatorType[id,factor]]',
    'compulsoryDataElementOperands[dimensionItem]',
    'dataEntryForm[id,name]',
    // Section-form metadata (C-UI-5f slice 8). DHIS2 datasets with
    // formType=SECTION ship an ordered `sections` array; DER
    // renders them into a DHIS2-shaped table at client load time.
    'sections[id,name,displayName,sortOrder,dataElements[id],'
      + 'indicators[id],greyedFields[dataElement[id],categoryOptionCombo[id]]]',
  ].join(',');
  const q = new URLSearchParams({ fields }).toString();
  return request('GET',
    `/api/dataSets/${encodeURIComponent(dataSetUid)}?${q}`);
}

/**
 * Enrichment registry shape — raw DHIS2 /api/dataElements items, as
 * emitted by the DER mirror. Captures the fields renderSectionForm
 * needs when the dataset's own payload only carries `{id}` refs.
 */
export interface DataElementEntry {
  id: string;
  name?: string;
  displayName?: string;
  formName?: string;
  displayFormName?: string;
  valueType?: string;
  categoryCombo?: { id: string };
  optionSet?: { id: string };
}

export interface CategoryComboEntry {
  id: string;
  name?: string;
  displayName?: string;
  categories?: Array<{ id: string; name?: string; displayName?: string;
    categoryOptions?: Array<{ id: string; name?: string;
      displayName?: string }> }>;
  categoryOptionCombos?: Array<{ id: string; name?: string;
    displayName?: string }>;
}

/**
 * Paginate through a list endpoint until exhausted. DER's
 * MetadataListController caps pageSize at 500 — the mirror holds a
 * few hundred of each metadata kind in a typical deployment, so
 * two or three round-trips brings down the full registry for a
 * dataset render. Caller caches the result; this helper has no
 * memoisation of its own.
 */
async function listAllPaged<T>(
  resource: string,
  fields?: string,
): Promise<T[]> {
  const out: T[] = [];
  let page = 1;
  for (;;) {
    const fieldsParam = fields ? `&fields=${encodeURIComponent(fields)}` : '';
    const body = await request<{
      pager?: { pageCount?: number };
      [k: string]: unknown;
    }>('GET', `/api/${resource}?pageSize=500&page=${page}${fieldsParam}`);
    const chunk = body[resource] as T[] | undefined;
    if (!chunk || chunk.length === 0) break;
    out.push(...chunk);
    const pageCount = body.pager?.pageCount ?? page;
    if (page >= pageCount) break;
    page += 1;
  }
  return out;
}

export function listAllDataElements(): Promise<DataElementEntry[]> {
  // Explicit fields — DER's MetadataListController returns only the
  // raw .name column if no fields mask is provided, and translated
  // labels (displayName/displayFormName) are lost. Enumerating keeps
  // the aggregate-data-entry renderer locale-aware.
  const fields = 'id,name,displayName,formName,displayFormName,valueType,'
    + 'categoryCombo[id],optionSet[id]';
  return listAllPaged<DataElementEntry>('dataElements', fields);
}

export function listAllCategoryCombos(): Promise<CategoryComboEntry[]> {
  const fields = 'id,name,displayName,'
    + 'categories[id,name,displayName,'
    + 'categoryOptions[id,name,displayName]],'
    + 'categoryOptionCombos[id,name,displayName]';
  return listAllPaged<CategoryComboEntry>('categoryCombos', fields);
}

export interface CategoryOptionComboEntry {
  id: string;
  name?: string;
  displayName?: string;
  categoryCombo?: { id: string };
  categoryOptions?: Array<{ id: string; name?: string;
    displayName?: string }>;
}

export function listAllCategoryOptionCombos(): Promise<CategoryOptionComboEntry[]> {
  const fields = 'id,name,displayName,categoryCombo[id],'
    + 'categoryOptions[id,name,displayName]';
  return listAllPaged<CategoryOptionComboEntry>('categoryOptionCombos', fields);
}

/**
 * Fetch `dataEntryForm.htmlCode` separately — DHIS2 doesn't include
 * it in the default `/api/dataSets/{uid}` response, and even when
 * the mirror has it, the column is heavy. The C-UI-5f client only
 * calls this when the operator opts into the custom-form view.
 */
export function getDataEntryFormHtml(formUid: string): Promise<{
  id: string; htmlCode?: string;
}> {
  return request('GET',
    `/api/dataEntryForms/${encodeURIComponent(formUid)}`);
}

/**
 * Validation rules for a dataset, shaped the way DHIS2 entry.js
 * expects on `dhis2.de.validationRules[<id>]`. Falls back to an
 * empty list when the mirror hasn't synced rules yet.
 */
export function listValidationRules(dataSetUid: string): Promise<{
  validationRules: Array<{
    id: string; name: string;
    importance?: string; operator?: string;
    periodType?: string;
    leftSide?: { expression?: string; missingValueStrategy?: string;
      description?: string };
    rightSide?: { expression?: string; missingValueStrategy?: string;
      description?: string };
  }>;
}> {
  const fields = [
    'id,name,importance,operator,periodType',
    'leftSide[expression,missingValueStrategy,description]',
    'rightSide[expression,missingValueStrategy,description]',
  ].join(',');
  const q = new URLSearchParams({
    dataSet: dataSetUid, fields, paging: 'false',
  }).toString();
  return request('GET', `/api/validationRules?${q}`);
}

/**
 * FR-06-06 — dataset completeness marker. Maps to DHIS2's
 * `CompleteDataSetRegistration` resource; DER stores a local row
 * per (dataSet, orgUnit, period, attributeOptionCombo) + replays
 * to the central at the next journal drain.
 */
export interface CompletionRecord {
  dataSet: string;
  orgUnit: string;
  period: string;
  attributeOptionCombo?: string | null;
  completed: boolean;
  completedBy?: string | null;
  completedAt?: string;
}

export function getCompletion(
  dataSet: string, orgUnit: string, period: string,
  attributeOptionCombo?: string,
): Promise<CompletionRecord> {
  const q = new URLSearchParams({ dataSet, orgUnit, period });
  if (attributeOptionCombo) q.set('attributeOptionCombo', attributeOptionCombo);
  return request('GET', `/edge-api/v1/aggregate/completion?${q.toString()}`);
}

export async function markCompletion(body: {
  dataSet: string; orgUnit: string; period: string;
  attributeOptionCombo?: string; completed: boolean;
}): Promise<CompletionRecord> {
  try {
    return await request('POST', '/edge-api/v1/aggregate/completion', body);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      await enqueue({
        kind: 'aggregate',
        url: '/edge-api/v1/aggregate/completion',
        body,
      });
      return {
        dataSet: body.dataSet,
        orgUnit: body.orgUnit,
        period: body.period,
        attributeOptionCombo: body.attributeOptionCombo ?? null,
        completed: body.completed,
        completedAt: new Date().toISOString(),
      };
    }
    throw err;
  }
}

/** ADR-0015 — the single orgUnit the edge is bound to. The device
 *  client defaults every capture-related orgUnit field to this value
 *  and refuses to submit against any other OU. */
export interface OrgUnitBinding {
  bound: boolean;
  orgUnitId: string | null;
  orgUnitDisplayName: string | null;
  orgUnitPath: string | null;
  boundAt: string | null;
  boundBy: string | null;
}

export function getOrgUnitBinding(): Promise<OrgUnitBinding> {
  return request<OrgUnitBinding>('GET', '/edge-api/v1/system/org-unit');
}

export interface HealthResponse {
  service: string;
  status: string;
  version: string;
  dhis2Integrated: boolean;
  dhis2Reference: { version: string };
  timestamp: string;
}

export function health(): Promise<HealthResponse> {
  return request<HealthResponse>('GET', '/edge-api/v1/system/health');
}

export interface DeviceApprovalMode { readonly required: boolean }

/** ADR-0019 slice B — public read of the server's current
 *  strict/permissive posture so the DeviceBoot banner can tailor its
 *  wording. Not an admin surface; only the boolean leaks. */
export function deviceApprovalMode(): Promise<DeviceApprovalMode> {
  return request<DeviceApprovalMode>('GET',
    '/edge-api/v1/system/device-approval-mode');
}

/* ───── Module status (Server Modules alignment) ────────────────────
 *
 * DHIS2 / Synchronisation / Network status endpoints that the device
 * client's Launcher surfaces as operator-facing status tiles. Each
 * endpoint is operator-readable on the server (ADR-0005 SecurityConfig +
 * AuthorityCatalog). Admin-only mutators (ap/start, journal/pause,
 * jobs/trigger, …) stay in admin-ui.
 */

export interface Dhis2PingSnapshot {
  reachable: boolean;
  observedVersion: string | null;
  latencyMs: number;
  probedAt: string;
  message: string | null;
}

export function dhis2Ping(): Promise<Dhis2PingSnapshot> {
  return request<Dhis2PingSnapshot>('GET', '/edge-api/v1/dhis2/ping');
}

export interface CompatSnapshot {
  status: string;
  observedVersion: string | null;
  pinnedVersion: string | null;
  revision: string | null;
  buildTime: string | null;
  message: string | null;
}

export function dhis2Compat(): Promise<CompatSnapshot> {
  return request<CompatSnapshot>('GET', '/edge-api/v1/dhis2/compatibility');
}

export interface Dhis2EndpointProbe {
  endpoint: string;
  method: string;
  status: number;
  durationMs: number;
  reachable: boolean;
  notes: string | null;
}

export interface Dhis2SupportedApiEndpoint {
  path: string;
  methods: string[];
  domain: string;
  controller?: string;
  versioned: boolean;
}

export interface Dhis2SupportedApisSummary {
  totalEndpoints: number;
  supportedDhis2Versions: string;
  supportedApiVersions: string[];
  domains: string[];
  endpoints: Dhis2SupportedApiEndpoint[];
}

export interface Dhis2DetailsSnapshot {
  reachability: Dhis2PingSnapshot & {
    gateState?: string | null;
    gateSince?: string | null;
    consecutiveSuccess?: number;
    consecutiveFailure?: number;
    drainsAllowed?: boolean;
  };
  instance: {
    systemName: string | null;
    systemId: string | null;
    version: string | null;
    revision: string | null;
    buildTime: string | null;
    contextPath: string | null;
    calendar: string | null;
    dateFormat: string | null;
    serverTimeZoneId: string | null;
    serverTimeZoneDisplayName: string | null;
    serverDate: string | null;
    lastAnalyticsTableSuccess: string | null;
    lastAnalyticsTableRuntime: string | null;
    databaseName: string | null;
    spatialSupport: boolean | null;
  };
  connection: {
    configuredUrl: string | null;
    authMode: string | null;
    serviceAccount: string | null;
    connectTimeoutMs: number | null;
    proxyEnabled: boolean | null;
    proxyAllowWrites: boolean | null;
    updatedAt: string | null;
    boundOrgUnit: {
      bound: boolean;
      orgUnitId: string | null;
      displayName: string | null;
      path: string | null;
    };
  };
  compatibility: CompatSnapshot & {
    profileName?: string | null;
    minSupportedVersion?: string | null;
    maxTestedVersion?: string | null;
    compatMode?: string | null;
    allowMismatch?: boolean;
    snapshotTtlHours?: number | null;
    probeCapturedAt?: string | null;
    probeDurationMs?: number | null;
    probeReachable?: boolean | null;
    endpoints?: Dhis2EndpointProbe[];
  };
  metadata: {
    available: boolean;
    snapshotId?: number;
    importedAt?: string | null;
    importedFrom?: string | null;
    centralVersion?: string | null;
    centralRevision?: string | null;
    fingerprint?: string | null;
    counts?: {
      organisationUnits: number;
      dataElements: number;
      dataSets: number;
      programs: number;
      trackedEntityTypes: number;
    };
  };
  supportedApis?: Dhis2SupportedApisSummary;
}

export function dhis2Details(refresh = false): Promise<Dhis2DetailsSnapshot> {
  const path = refresh ? '/edge-api/v1/dhis2/details?refresh=true' : '/edge-api/v1/dhis2/details';
  return request<Dhis2DetailsSnapshot>('GET', path);
}

export function dhis2Apis(): Promise<Dhis2SupportedApisSummary> {
  return request<Dhis2SupportedApisSummary>('GET', '/edge-api/v1/dhis2/apis');
}

export interface SyncJobRun {
  runId: number | null;
  jobName: string;
  startedAt: string;
  finishedAt: string | null;
  outcome: 'STARTED' | 'SUCCESS' | 'FAILED' | 'SKIPPED';
  durationMs: number | null;
  detail: string | null;
  triggeredBy: string;
}

export function listSyncJobs(limit = 20): Promise<SyncJobRun[]> {
  return request<SyncJobRun[]>(
    'GET', `/edge-api/v1/sync/jobs?limit=${encodeURIComponent(String(limit))}`);
}

/** Fire a named scheduler job out-of-band — the Capture app uses
 *  this for the 'Flush now' button next to the sync-status
 *  indicator so operators can force a drain before closing the
 *  app (§ED-001). Returns true when the job accepted (HTTP
 *  200/202), false otherwise. */
export async function triggerSyncJob(jobName: string): Promise<boolean> {
  try {
    await request<unknown>('POST',
      '/edge-api/v1/sync/jobs/'
        + encodeURIComponent(jobName) + '/trigger');
    return true;
  } catch {
    return false;
  }
}

export interface DriftSnapshot {
  status?: string;
  message?: string;
  driftId?: number;
  capturedAt?: string;
  snapshotFrom?: number;
  snapshotTo?: number;
  fingerprintFrom?: string;
  fingerprintTo?: string;
  deltasJson?: string;
  triggeredBy?: string;
}

export function latestDrift(): Promise<DriftSnapshot> {
  return request<DriftSnapshot>('GET', '/edge-api/v1/sync/drift');
}

export interface JournalWorkerHealth {
  enabled: boolean;
  lastTick: string | null;
  lastBatchSize: number;
  backlog: Record<string, number>;
}

export function journalWorkerHealth(): Promise<JournalWorkerHealth> {
  return request<JournalWorkerHealth>('GET', '/edge-api/v1/journal/worker');
}

export interface NetworkStatus {
  [k: string]: unknown;
}

export function networkStatus(): Promise<NetworkStatus> {
  return request<NetworkStatus>('GET', '/edge-api/v1/network/status');
}

export interface NetworkInterface {
  name: string;
  state?: string;
  purpose?: string;
  priority?: number | null;
  ipv4?: string | null;
  ipv6?: string | null;
  mac?: string | null;
  [k: string]: unknown;
}

export function listNetworkInterfaces(): Promise<{ interfaces: NetworkInterface[] }> {
  return request('GET', '/edge-api/v1/network/interfaces');
}

export interface AccessPointStatus {
  [k: string]: unknown;
}

export function networkAccessPoint(): Promise<AccessPointStatus> {
  return request('GET', '/edge-api/v1/network/access-point');
}

export interface EnrolQr {
  [k: string]: unknown;
}

export function networkEnrolQr(): Promise<EnrolQr> {
  return request('GET', '/edge-api/v1/network/ap/qr');
}

export interface NetworkPeer {
  id: string;
  nodeId?: string | null;
  siteId?: string | null;
  endpoint?: string | null;
  allowedIps?: string | null;
  state?: string | null;
  trust?: string | null;
  lastHandshake?: string | null;
  [k: string]: unknown;
}

export function listNetworkPeers(): Promise<{ peers: NetworkPeer[] }> {
  return request('GET', '/edge-api/v1/network/peers');
}

export interface NetworkMeshDevice {
  id: string;
  name?: string | null;
  formFactor?: string | null;
  status?: string | null;
  lastSeen?: string | null;
  ip?: string | null;
  mac?: string | null;
  link?: string | null;
  owner?: string | null;
  sync?: { state?: string; pending?: number } | null;
  [k: string]: unknown;
}

export interface NetworkMeshConnection {
  source?: string | null;
  target?: string | null;
  type?: string | null;
  linkType?: string | null;
  status?: string | null;
  lastSeenAt?: string | null;
  [k: string]: unknown;
}

export interface NetworkMeshSnapshot {
  site?: { id?: string; name?: string } | null;
  wan?: { status?: string; state?: string; centralDhis2Available?: boolean; internetAvailable?: boolean; lastProbeAt?: string | null } | null;
  der?: { id?: string; name?: string; status?: string; fingerprint?: string | null; ipAddress?: string | null; hostname?: string | null; centralBridge?: boolean } | null;
  devices?: NetworkMeshDevice[];
  peers?: NetworkPeer[];
  connections?: NetworkMeshConnection[];
  summary?: {
    devices?: number;
    devicesOnline?: number;
    devicesDegraded?: number;
    devicesOffline?: number;
    syncQueueTotal?: number;
    peers?: number;
    peersConnected?: number;
    wanStatus?: string;
  } | null;
}

export function networkMesh(): Promise<NetworkMeshSnapshot> {
  return request<NetworkMeshSnapshot>('GET', '/edge-api/v1/network/mesh');
}

export interface ActivityEntry {
  id?: string;
  auditId: number;
  source?: string;
  category?: string;
  eventType: string;
  title?: string;
  summary?: string;
  targetRef?: string;
  outcome: string;
  observedAt: string;
  details?: Record<string, unknown>;
}

export function recentActivity(limit = 20): Promise<{ entries: ActivityEntry[] }> {
  return request<{ entries: ActivityEntry[] }>('GET', `/edge-api/v1/activity/recent?limit=${limit}`);
}

export function recentActivityDetail(id: string): Promise<{ entry: ActivityEntry }> {
  return request<{ entry: ActivityEntry }>('GET', `/edge-api/v1/activity/${encodeURIComponent(id)}`);
}

// Phase 06 Release 1 — DC-06..17 helpers.

export interface MetadataListItem {
  id: string;
  displayName: string;
  [key: string]: unknown;
}

export interface MetadataListResponse {
  [key: string]: MetadataListItem[] | unknown;
}

export function metadataList(resource: string): Promise<MetadataListResponse> {
  return request<MetadataListResponse>('GET', `/api/${resource}?fields=id,displayName&paging=false`);
}

export interface AggregateReadbackRow {
  dataElement: string;
  orgUnit: string;
  period: string;
  categoryOptionCombo: string;
  attributeOptionCombo: string;
  value: string;
  comment?: string;
  lastUpdated?: string;
  storedBy?: string;
  storedByUsername?: string;
}

export async function readAggregateValues(
  orgUnit: string, period: string, limit = 500,
): Promise<{ dataValues: AggregateReadbackRow[] }> {
  const q = new URLSearchParams({ orgUnit, period, limit: String(limit) }).toString();
  // DER's wire shape uses the DHIS2-native stored_by + a sibling
  // stored_by_username. Normalise to our camelCase surface so the
  // data-entry app can render the audit tooltip without knowing
  // the server's field names.
  const raw = await request<{ dataValues: Array<AggregateReadbackRow
      & { 'stored_by'?: string; 'stored_by_username'?: string }> }>(
    'GET', `/api/dataValueSets?${q}`);
  const dataValues = (raw.dataValues ?? []).map((r) => ({
    ...r,
    storedBy: r.storedBy ?? r['stored_by'],
    storedByUsername: r.storedByUsername ?? r['stored_by_username'],
  }));
  return { dataValues };
}

/**
 * Latest journal state for the form bucket (dataSet:orgUnit:period:aoc).
 * Every aggregate write to this form coalesces into one envelope, so
 * `state === 'CENTRAL_ACCEPTED'` means every cell in the form is
 * accepted by Central DHIS2.
 */
export interface AggregateFormSyncState {
  formKey: string;
  state: 'PENDING' | 'IN_FLIGHT' | 'RETRYABLE' | 'UNKNOWN_OUTCOME'
       | 'CENTRAL_ACCEPTED' | 'CENTRAL_REJECTED'
       | 'CONFLICT_REVIEW' | 'QUARANTINED' | 'REQUIRES_APPROVAL' | null;
  operationId?: string;
  updatedAt?: string;
  createdAt?: string;
  attemptCount?: number;
}

export function readAggregateFormSyncState(
  dataSet: string, orgUnit: string, period: string, aoc?: string,
): Promise<AggregateFormSyncState> {
  const q = new URLSearchParams({ dataSet, orgUnit, period });
  if (aoc) q.set('aoc', aoc);
  return request<AggregateFormSyncState>(
    'GET', `/edge-api/v1/data/aggregate-form-sync-state?${q.toString()}`);
}

/**
 * DHIS2 dataValueSets envelope. DER requires an envelope-level
 * `dataSet` (DataValueSetsController §2.3.84) — the server rejects
 * payloads without it as 400 BAD_REQUEST. `orgUnit` and `period` may
 * be set on the envelope so per-row fields can inherit them.
 */
export interface AggregateSubmitInput {
  dataSet: string;
  orgUnit?: string;
  period?: string;
  categoryOptionCombo?: string;
  attributeOptionCombo?: string;
  dataValues: readonly {
    dataElement: string;
    orgUnit?: string;
    period?: string;
    categoryOptionCombo?: string;
    attributeOptionCombo?: string;
    value: string;
    comment?: string;
  }[];
}

export interface ImportSummary {
  status: string;
  importCount?: { imported: number; updated: number; ignored: number; deleted: number };
  conflicts?: { object: string; value: string }[];
  derServerDate?: string;
}

export async function submitAggregate(body: AggregateSubmitInput): Promise<ImportSummary> {
  // §2.3.129 — offline-first capture. The DER edge lives on the
  // facility LAN (or localhost in dev), so reachability has nothing
  // to do with `navigator.onLine` — that's the browser's view of
  // WAN connectivity. A laptop that loses WiFi can still reach the
  // DER server over wired LAN; a phone that loses its carrier data
  // can still reach it over the facility hotspot. Always TRY the
  // fetch first and only fall back to the queue when the fetch
  // itself fails with EDGE_UNREACHABLE (network dropped mid-flight,
  // DER server actually down, CORS preflight denied). The queue
  // then drains in insertion order on the next successful round-
  // trip — see offline/queue.ts.
  try {
    return await request<ImportSummary>('POST', '/api/dataValueSets', body);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      return enqueueAggregate(body);
    }
    throw err;
  }
}

async function enqueueAggregate(body: AggregateSubmitInput): Promise<ImportSummary> {
  const { enqueue } = await import('../offline/queue');
  const id = await enqueue({
    kind: 'aggregate',
    url: '/api/dataValueSets',
    body,
  });
  return {
    status: 'OFFLINE_QUEUED',
    derServerDate: new Date().toISOString(),
    importCount: { imported: 0, updated: 0, ignored: 0, deleted: 0 },
    conflicts: [],
    offlineQueueId: id,
  } as ImportSummary & { offlineQueueId: number };
}

export interface EventRow {
  event: string;
  program: string;
  programStage: string;
  orgUnit: string;
  occurredAt: string;
  scheduledAt?: string;
  status: string;
  enrollment?: string;
  dataValues?: { dataElement: string; value: string }[];
}

export function listEvents(program: string, orgUnit: string, pageSize = 100):
    Promise<{ events?: EventRow[]; instances?: EventRow[]; total: number }> {
  const q = new URLSearchParams({ program, orgUnit, pageSize: String(pageSize) }).toString();
  return request('GET', `/api/events?${q}`);
}

export interface EventSubmitInput {
  readonly program: string;
  readonly programStage?: string;
  readonly orgUnit: string;
  readonly occurredAt?: string;
  readonly eventDate?: string;
  readonly dataValues?: ReadonlyArray<{ dataElement: string; value: string }>;
  readonly enrollment?: string;
  /** DHIS2 event status — ACTIVE / COMPLETED / VISITED / SCHEDULE /
   *  OVERDUE / SKIPPED. Capture only toggles between ACTIVE and
   *  COMPLETED today (§TR-043); other states are server-driven. */
  readonly status?: string;
  readonly event?: string;
}

/** All event saves — tracker AND event-program — route through the
 *  canonical edge endpoint. Event-program events pass no enrolment
 *  UID; tracker events carry their enrolment UID. Both land in
 *  edge_tracker_event (DHIS2-shaped, text 11-char UIDs). The
 *  legacy /api/events path that wrote to der.event with UUIDs is
 *  no longer the default. */
export function submitEvent(body: EventSubmitInput): Promise<unknown> {
  return submitTrackerEvent(body);
}

/** POST /edge-api/v1/tracker/events — writes to edge_tracker_event
 *  (text UID keys), which is the table the Capture tracker detail
 *  page reads via listCaptureEnrollmentEvents. The parallel
 *  /api/events path writes to der.event (UUID keys) which is
 *  invisible to the detail page's stage pane list — so for tracker
 *  stage events we always use this endpoint. */
export async function submitTrackerEvent(
  body: EventSubmitInput,
): Promise<unknown> {
  const occurredDate = (body.occurredAt ?? body.eventDate ?? '')
    .slice(0, 10);
  const values: Record<string, string> = {};
  for (const dv of body.dataValues ?? []) {
    if (dv.dataElement) values[dv.dataElement] = dv.value;
  }
  const eventUid = body.event && body.event.length === 11
    ? body.event : generateDhis2EventUid();
  const payload = {
    eventUid,
    enrollmentUid: body.enrollment,
    programUid: body.program,
    programStageUid: body.programStage,
    orgUnitUid: body.orgUnit,
    status: body.status ?? 'ACTIVE',
    occurredDate,
    dataValues: values,
  };
  try {
    return await request('POST', '/edge-api/v1/tracker/events', payload);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      const queueId = await enqueue({
        kind: body.enrollment ? 'tracker' : 'event',
        url: '/edge-api/v1/tracker/events',
        body: payload,
      });
      return {
        ...payload,
        event: eventUid,
        status: 'OFFLINE_QUEUED',
        offlineQueueId: queueId,
      };
    }
    throw err;
  }
}

/** 11-char DHIS2 UID — same shape generateDhis2Uid uses in the
 *  relationship wrapper. Duplicated locally to keep the helpers
 *  colocated with their call sites (same contract, two distinct
 *  concerns). */
function generateDhis2EventUid(): string {
  const alpha = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
  const alphanum = alpha + '0123456789';
  let out = alpha[Math.floor(Math.random() * alpha.length)];
  for (let i = 0; i < 10; i++) {
    out += alphanum[Math.floor(Math.random() * alphanum.length)];
  }
  return out;
}

/** DHIS2-parity {@code DELETE /api/events/{eventId}} — physically
 *  removes the event from the edge mirror. The DER server's
 *  tracker-sync pipeline queues the equivalent central delete on
 *  the next drain when the device is online. */
export function deleteEvent(eventId: string): Promise<{ deleted: true;
    eventId: string }> {
  return request('DELETE', '/api/events/' + encodeURIComponent(eventId));
}

export function listTrackerEvents(program: string, orgUnit: string, pageSize = 100):
    Promise<{ instances: EventRow[]; total: number }> {
  const q = new URLSearchParams({ program, orgUnit, pageSize: String(pageSize) }).toString();
  return request('GET', `/api/tracker/events?${q}`);
}

export function listScheduledEvents(orgUnit?: string, pageSize = 100):
    Promise<{ events?: EventRow[]; total: number }> {
  const params = new URLSearchParams({
    status: 'SCHEDULE',
    pageSize: String(pageSize),
  });
  if (orgUnit) {
    params.set('orgUnit', orgUnit);
  }
  return request('GET', `/api/tracker/events?${params.toString()}`);
}

/** Minimal tracked-entity shape returned by the DHIS2 tracker proxy. The
 *  C-UI-5c slice-5 capture-tracker app renders a small list; later
 *  slices will enrich the shape with program-status, enrollments, etc. */
export interface TrackedEntityRow {
  readonly trackedEntity?: string;
  readonly trackedEntityInstance?: string;
  readonly displayName?: string;
  readonly lastUpdated?: string;
  readonly orgUnit?: string;
  /** Attributes keyed by tracked-entity-attribute UID. The DER-
   *  native /edge-api/v1/tracked-entities endpoint returns this
   *  per TEI; downstream renderers use it to drive metadata-
   *  driven columns in the TEI working list. */
  readonly attributes?: Record<string, string>;
}

/** List tracked entities for a program + bound OU.
 *
 *  <p>Mirrors DHIS2's
 *  {@code /api/tracker/trackedEntities?program=X&orgUnit=Y} behaviour:
 *  only TEIs with an enrollment in the given program are returned.
 *  The DER-native {@code /edge-api/v1/tracked-entities} endpoint
 *  accepts {@code program} + {@code trackedEntityType} + {@code orgUnit};
 *  without {@code program}, programs sharing a tracked-entity type
 *  would surface the same TEI on every program's list, which diverges
 *  from DHIS2. Resolving program → TET still happens so the TET index
 *  is used before the enrollment join.</p> */
export async function listTrackerEntities(
  program: string, orgUnit: string, pageSize = 50,
): Promise<{ instances?: TrackedEntityRow[];
    trackedEntities?: TrackedEntityRow[]; total?: number }> {
  let tetUid: string | null = null;
  try {
    const tet = await getCaptureProgramTeiType(program);
    tetUid = tet?.trackedEntityTypeUid ?? null;
  } catch {
    tetUid = null;
  }
  const q = new URLSearchParams({
    orgUnit, limit: String(pageSize),
  });
  if (tetUid) q.set('trackedEntityType', tetUid);
  if (program) q.set('program', program);
  const r = await fetch('/edge-api/v1/tracked-entities?' + q.toString(),
    { credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) {
    return { trackedEntities: [], total: 0 };
  }
  const body = await r.json() as { trackedEntities?: Array<{
    teiUid?: string; displayName?: string;
    orgUnit?: string; updatedAt?: string;
    attributes?: Record<string, string>;
  }>; count?: number };
  const rows: TrackedEntityRow[] = (body.trackedEntities ?? [])
    .map((t) => ({
      trackedEntity: t.teiUid,
      displayName: t.displayName,
      orgUnit: t.orgUnit,
      lastUpdated: t.updatedAt,
      attributes: t.attributes ?? {},
    }));
  return { trackedEntities: rows, total: body.count ?? rows.length };
}

/** Enrol a single TEI into a program via POST /api/tracker. Minimal
 *  single-attribute shape used by the capture-tracker slice-5 app.
 *  Full enrolment (multi-attribute, program-rules) lives in the shell
 *  EnrollmentCreate screen and migrates in later slices. */
export interface TrackerEnrolInput {
  readonly program: string;
  readonly orgUnit: string;
  readonly trackedEntityType: string;
  readonly enrolledAt?: string;
  readonly attributes: ReadonlyArray<{ attribute: string; value: string }>;
}

/**
 * Register a tracked entity on the DER edge via
 * {@code POST /edge-api/v1/tracked-entities}. The DER-native
 * endpoint accepts a flat {@code {teiUid?, trackedEntityType,
 * orgUnit, attributes: {uid: value}}} shape — not the DHIS2
 * {@code /api/tracker} envelope, which DER's emulator only reads
 * for events. The journal publisher propagates the row + queued
 * enrolment to central at drain time.
 *
 * <p>The {@code program} is attached so the journal envelope can
 * carry the enrolment intent for the central tracker import. The
 * edge keeps the TEI available on the LAN immediately
 * (§ED-003).</p>
 */
export interface EnrolmentNote {
  readonly noteUid: string;
  readonly enrollmentUid: string;
  readonly noteText: string;
  readonly createdBy: string;
  readonly createdAt: string;
}

/** List notes attached to a tracker enrolment. Notes are
 *  append-only + enrolment-scoped (not TEI-scoped) so re-enrolments
 *  don't inherit chatter from a prior enrolment. */
export async function listEnrolmentNotes(
  enrollmentUid: string,
): Promise<EnrolmentNote[]> {
  const r = await fetch('/edge-api/v1/tracker/enrolments/'
      + encodeURIComponent(enrollmentUid) + '/notes',
    { credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) return [];
  const body = await r.json() as { notes?: EnrolmentNote[] };
  return body.notes ?? [];
}

/** Append a new note to a tracker enrolment. noteUid is generated
 *  client-side per DHIS2 UID conventions (11-char text). */
export async function addEnrolmentNote(
  enrollmentUid: string, noteText: string,
): Promise<EnrolmentNote | null> {
  const noteUid = generateNoteUid();
  const r = await fetch('/edge-api/v1/tracker/enrolments/'
      + encodeURIComponent(enrollmentUid) + '/notes',
    { method: 'POST', credentials: 'include',
      headers: { 'Content-Type': 'application/json',
        Accept: 'application/json' },
      body: JSON.stringify({ noteUid, noteText }) });
  if (!r.ok) return null;
  return await r.json() as EnrolmentNote;
}

function generateNoteUid(): string {
  const alpha = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
  const alphanum = alpha + '0123456789';
  let out = alpha[Math.floor(Math.random() * alpha.length)];
  for (let i = 0; i < 10; i++) {
    out += alphanum[Math.floor(Math.random() * alphanum.length)];
  }
  return out;
}

/** Update an existing tracked entity's attribute values in place.
 *  POSTs to the same /edge-api/v1/tracked-entities endpoint as
 *  enrolTei but with teiUid set, so the server UPSERTs on the
 *  existing row instead of creating a new TEI. No enrolment
 *  flows — this is strictly an attribute update for the profile-
 *  edit flow on the tracker detail page. */
export async function updateTeiAttributes(input: {
  readonly teiUid: string;
  readonly trackedEntityType: string;
  readonly orgUnit: string;
  readonly attributes: Readonly<Record<string, string>>;
}): Promise<unknown> {
  const payload = {
    teiUid: input.teiUid,
    trackedEntityType: input.trackedEntityType,
    orgUnit: input.orgUnit,
    attributes: input.attributes,
  };
  try {
    return await request('POST', '/edge-api/v1/tracked-entities', payload);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      const queueId = await enqueue({
        kind: 'tracker',
        url: '/edge-api/v1/tracked-entities',
        body: payload,
      });
      return { ...payload, status: 'OFFLINE_QUEUED', offlineQueueId: queueId };
    }
    throw err;
  }
}

export async function enrolTei(input: TrackerEnrolInput): Promise<unknown> {
  const attributes: Record<string, string> = {};
  for (const a of input.attributes) attributes[a.attribute] = a.value;
  const teiUid = generateDhis2EventUid();
  const body = {
    teiUid,
    trackedEntityType: input.trackedEntityType,
    orgUnit: input.orgUnit,
    attributes,
    enrolledAt: input.enrolledAt
      ?? new Date().toISOString().slice(0, 10),
    program: input.program,
  };
  try {
    return await request('POST', '/edge-api/v1/tracked-entities', body);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      const queueId = await enqueue({
        kind: 'tracker',
        url: '/edge-api/v1/tracked-entities',
        body,
      });
      return { ...body, trackedEntity: teiUid, status: 'OFFLINE_QUEUED', offlineQueueId: queueId };
    }
    throw err;
  }
}

export interface TrackerEnrollmentInput {
  readonly enrollmentUid: string;
  readonly teiUid: string;
  readonly programUid: string;
  readonly orgUnitUid: string;
  readonly enrollmentDate: string;
  readonly incidentDate?: string;
  readonly status?: 'ACTIVE' | 'COMPLETED' | 'CANCELLED';
}

export async function createEnrollment(
  input: TrackerEnrollmentInput,
): Promise<{ enrollmentUid: string; teiUid: string;
    programUid: string; orgUnitUid: string;
    status: string; enrollmentDate: string;
    incidentDate: string | null }> {
  try {
    return await request('POST', '/edge-api/v1/tracker/enrollments', input);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      await enqueue({
        kind: 'tracker',
        url: '/edge-api/v1/tracker/enrollments',
        body: input,
      });
      return {
        enrollmentUid: input.enrollmentUid,
        teiUid: input.teiUid,
        programUid: input.programUid,
        orgUnitUid: input.orgUnitUid,
        status: 'OFFLINE_QUEUED',
        enrollmentDate: input.enrollmentDate,
        incidentDate: input.incidentDate ?? null,
      };
    }
    throw err;
  }
}

export function deleteEnrollment(enrollmentUid: string):
    Promise<{ deleted: true }> {
  return request('DELETE',
    '/edge-api/v1/tracker/enrollments/' + encodeURIComponent(enrollmentUid));
}

export function deleteTrackedEntity(teiUid: string):
    Promise<{ deleted: true }> {
  return request('DELETE',
    '/edge-api/v1/tracked-entities/' + encodeURIComponent(teiUid));
}

export interface DraftRow {
  draftId: string;
  kind: string;
  title: string;
  payload: Record<string, unknown>;
  updatedAt: string;
}

export function listDrafts(): Promise<{ drafts: DraftRow[] }> {
  return request<{ drafts: DraftRow[] }>('GET', '/edge-api/v1/drafts');
}

/** DER emulates DHIS2's /api/account/password endpoints:
 *   GET  → current password policy constraints
 *   POST → change the signed-in user's password. */
export interface PasswordPolicy {
  minLength: number;
  maxLength: number;
  requiresDigit: boolean;
  requiresUpper: boolean;
  requiresSpecial: boolean;
}

export function getPasswordPolicy(): Promise<PasswordPolicy> {
  return request<PasswordPolicy>('GET', '/api/account/password');
}

export function changePassword(oldPassword: string, newPassword: string): Promise<{ message: string }> {
  return request<{ message: string }>('POST', '/api/account/password',
    { oldPassword, newPassword });
}

export function saveDraft(draft: Omit<DraftRow, 'draftId' | 'updatedAt'>): Promise<DraftRow> {
  return request<DraftRow>('POST', '/edge-api/v1/drafts', draft);
}

export function deleteDraft(draftId: string): Promise<void> {
  return request<void>('DELETE', `/edge-api/v1/drafts/${draftId}`);
}

// ---- der-1.2.0-alpha.3 Initiative 1 client half (ADR-0019) ----

export type DeviceStatus = 'PENDING' | 'APPROVED' | 'SUSPENDED' | 'REVOKED';

export interface EnrolledDevice {
  deviceId: string;
  assignedUserId: string | null;
  enrolledAt: string;
  lastSeenAt: string | null;
  userAgent: string | null;
  status: DeviceStatus;
  /** One-shot token; only returned on the enrol response. */
  enrolmentToken?: string;
}

export function enrollDevice(deviceId: string, userAgent: string): Promise<EnrolledDevice> {
  return request<EnrolledDevice>('POST', '/edge-api/v1/devices/enroll',
    { deviceId, userAgent });
}

export function heartbeatDevice(deviceId: string): Promise<{ outcome: string }> {
  return request('POST', `/edge-api/v1/devices/${deviceId}/heartbeat`);
}

export function fetchDevice(deviceId: string): Promise<EnrolledDevice> {
  return request<EnrolledDevice>('GET', `/edge-api/v1/devices/${deviceId}`);
}

/** DER-APPS-DHIS2-001 P2P.2 — list every enrolled device on this
 *  appliance so the Peers screen can present them as candidate
 *  endpoints for a WebRTC data-channel session. The server already
 *  enforces authentication; this call is cookie-based like the rest
 *  of the API layer. */
export function listDevices(): Promise<EnrolledDevice[]> {
  return request<{ devices: EnrolledDevice[] }>(
    'GET', '/edge-api/v1/devices',
  ).then((r) => r.devices ?? []);
}

/** DPP/1 step ownership — which capture_workflow_step UUIDs this
 *  device is the configured owner for. Fed into the P2P HELLO
 *  frame's ownsSteps capability so the mesh route table is
 *  populated at session open. */
export function listOwnedStepIds(deviceId: string): Promise<string[]> {
  return request<{ stepIds: string[] }>(
    'GET', `/edge-api/v1/workflows/steps/owned-by-device/${deviceId}`,
  ).then((r) => r.stepIds ?? []);
}

/** §2.3.30 — progressive-validation issues attached to a workflow run. */
export interface ValidationIssue {
  issueId: string;
  runId: string;
  stepId: string | null;
  code: string;
  severity: 'ERROR' | 'WARNING' | 'INFO';
  message: string;
  fieldRef: string | null;
  /** §2.3.37 — structured value for ASSIGN issues. Falls back to the
   *  message-text parser in older clients. */
  suggestedValue?: string | null;
}

export function runValidation(runId: string): Promise<{
  runId: string;
  errorCount: number;
  issues: ValidationIssue[];
}> {
  return request<{ runId: string; errorCount: number; issues: ValidationIssue[] }>(
    'GET', `/edge-api/v1/workflows/runs/${runId}/validation`);
}

// ────────────────────────────────────────────────────────────────────
// ADR-0036 — Capture form API bridge
//
// All /edge-api/v1/capture/* responses are DER-native shapes projected
// server-side from the metadata mirror.  The projection already
// normalises across the DHIS2 versions DER supports (ADR-0002 /
// ADR-0006 — currently 2.41 floor through 2.44 head), so the client
// consumes a stable envelope regardless of which upstream DHIS2
// version seeded the mirror.  Writes still flow through the ADR-0004
// /api/* emulator path and use the same version-aware shape.
// ────────────────────────────────────────────────────────────────────

/** D-CAP-3 envelope — projected form for a workflow run's current
 *  step, or a free-standing dataSet / programStage form. */
export interface CaptureFormAssembly {
  formType: 'AGGREGATE' | 'EVENT_STAGE' | 'TRACKER_STAGE';
  bindingKind: 'DATA_SET' | 'DATA_SET_SECTION' | 'DATA_ELEMENT' | 'PROGRAM'
    | 'PROGRAM_SECTION' | 'PROGRAM_STAGE' | 'PROGRAM_STAGE_SECTION'
    | 'TRACKED_ENTITY_TYPE' | 'TRACKED_ENTITY_ATTRIBUTE' | 'SYSTEM';
  bindingUid: string;
  displayName: string;
  ownership: {
    ownerRole: string | null;
    ownerDeviceId: string | null;
    isMyStep: boolean;
    /** V135 — non-null when the server-side reconciler has flagged the
     *  owning step's device (e.g. DEVICE_REVOKED). The capture form
     *  reads this to render a DHIS2-parity "Needs reassignment" banner
     *  instead of the generic read-only notice. */
    blockingReason?: string | null;
  };
  sections: CaptureFormSection[];
  upstreamContext: CaptureFormUpstreamContext[];
}

export interface CaptureFormSection {
  sectionUid: string | null;
  displayName: string;
  fields: CaptureFormField[];
}

export interface CaptureFormField {
  fieldRef: string;
  dataElementUid: string;
  categoryOptionComboUid: string | null;
  dataElementDisplayName: string;
  categoryOptionComboDisplayName: string | null;
  valueType: string;
  optionSetUid: string | null;
  requirement: 'REQUIRED' | 'OPTIONAL' | 'READONLY';
  allowFutureDate?: boolean;
}

export interface CaptureFormUpstreamContext {
  stepId: string;
  stepDisplayName: string;
  fields: CaptureFormField[];
}

export interface CaptureFormDataPrefill {
  cells: Record<string, string>;
  lastUpdatedAt: string | null;
}

export interface CaptureRunSummary {
  runId: string;
  workflowId: string;
  workflowVersion: number;
  businessKey: string;
  currentStepId: string | null;
  state: 'OPEN' | 'AWAITING' | 'COMPLETED' | 'REJECTED';
  createdAt: string;
  updatedAt: string;
}

export interface CaptureAdvanceResponse extends CaptureRunSummary {
  completedByThisCall: boolean;
}

/** D-CAP-8 error codes — surface for UI error handling. */
export type CaptureErrorCode =
  | 'CAPTURE_PARAM_INVALID'
  | 'WORKFLOW_RUN_NOT_FOUND'
  | 'WORKFLOW_RUN_BLOCKED'
  | 'WORKFLOW_RUN_NOT_OWNED'
  | 'DEVICE_HEADER_REQUIRED'
  | 'METADATA_NOT_READY';

export class CaptureFormError extends Error {
  readonly code: CaptureErrorCode;
  readonly status: number;
  readonly blockedOnStepIds?: string[];
  constructor(status: number, code: CaptureErrorCode, message: string,
              blockedOnStepIds?: string[]) {
    super(message);
    this.name = 'CaptureFormError';
    this.code = code;
    this.status = status;
    this.blockedOnStepIds = blockedOnStepIds;
  }
}

async function captureRequest<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    const headers: Record<string, string> = body == null
      ? { Accept: 'application/json' }
      : { Accept: 'application/json', 'Content-Type': 'application/json' };
    const device = readDeviceHeader();
    if (device) headers['X-DER-Device-Id'] = device;
    response = await fetch(path, {
      method,
      credentials: 'include',
      headers,
      body: body == null ? undefined : JSON.stringify(body),
    });
  } catch (err) {
    throw new EdgeApiError(0, 'EDGE_UNREACHABLE',
      `edge unreachable (${method} ${path}): ${String(err)}`);
  }
  if (response.status === 204) return undefined as T;
  if (response.ok) {
    const text = await response.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
  /* Translate D-CAP-8 error envelopes into CaptureFormError so the UI can
   * switch on `.code`. Any body we can't parse as D-CAP-8 falls back to a
   * plain EdgeApiError. */
  const errBody = await response.text();
  try {
    const parsed = JSON.parse(errBody) as {
      code?: string; message?: string; blockedOnStepIds?: string[];
    };
    if (parsed && typeof parsed.code === 'string') {
      throw new CaptureFormError(
        response.status,
        parsed.code as CaptureErrorCode,
        parsed.message ?? parsed.code,
        parsed.blockedOnStepIds,
      );
    }
  } catch (ex) {
    if (ex instanceof CaptureFormError) throw ex;
    // not JSON — fall through to generic
  }
  throw new EdgeApiError(
    response.status,
    response.status >= 500 ? 'EDGE_UNREACHABLE' : 'UNKNOWN',
    `unexpected status ${response.status}`,
  );
}

/* ───── capture workflow listing (for picker) ────────────────────── */

export interface CaptureWorkflowStepSummary {
  stepId: string;
  ordinal: number;
  displayName: string;
  ownerRole: string;
  ownerDeviceId: string | null;
  stepKind: string;
  sectionKind: string;
  sectionRef: string | null;
}

export interface CaptureWorkflowDependencySummary {
  stepId: string;
  dependsOnStepId: string;
  kind: string;
}

export interface CaptureWorkflowSummary {
  workflowId: string;
  displayName: string;
  boundMetadataKind: string;
  boundMetadataId: string | null;
  enabled: boolean;
  version: number;
  requiresApproval?: boolean;
  steps?: CaptureWorkflowStepSummary[];
  dependencies?: CaptureWorkflowDependencySummary[];
}

export interface WorkflowQueueRow {
  runId: string;
  workflowId: string;
  workflowName: string;
  businessKey: string;
  stepId: string;
  stepOrdinal: number;
  stepName: string;
  ownerRole: string;
  ownerDeviceId: string | null;
  readiness: 'READY' | 'BLOCKED' | 'IN_PROGRESS' | 'COMPLETE';
  runCreatedAt: string;
  runUpdatedAt: string;
  validationErrorCount: number;
}

export interface WorkflowContributeResponse {
  run: CaptureRunSummary;
  completed: boolean;
  readiness: Record<string, 'BLOCKED' | 'READY' | 'IN_PROGRESS' | 'COMPLETE'>;
  offlineQueued?: boolean;
}

export function listCaptureWorkflows():
    Promise<{ workflows: CaptureWorkflowSummary[] }> {
  return request('GET', '/edge-api/v1/workflows');
}

export function listWorkflowQueue(opts?: {
  deviceId?: string;
  allDevices?: boolean;
}): Promise<{
  rows: WorkflowQueueRow[];
  appliedDeviceId: string | null;
  deviceScopeSource: string;
}> {
  const q = new URLSearchParams();
  if (opts?.deviceId) q.set('deviceId', opts.deviceId);
  if (opts?.allDevices) q.set('allDevices', 'true');
  const qs = q.toString();
  return request('GET', qs ? `/edge-api/v1/workflows/queue?${qs}` : '/edge-api/v1/workflows/queue');
}

export function getWorkflowRunReadiness(runId: string): Promise<{
  readiness: Record<string, 'BLOCKED' | 'READY' | 'IN_PROGRESS' | 'COMPLETE'>;
}> {
  return request('GET', `/edge-api/v1/workflows/runs/${encodeURIComponent(runId)}/readiness`);
}

export async function contributeWorkflowStep(
  runId: string,
  stepId: string,
  payloadJson: string,
  deviceId?: string | null,
): Promise<WorkflowContributeResponse> {
  const url = `/edge-api/v1/workflows/runs/${encodeURIComponent(runId)}/steps/${encodeURIComponent(stepId)}/contribute`;
  const body = { payload: payloadJson, deviceId: deviceId ?? null };
  try {
    return await captureRequest('POST', url, body);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      await enqueue({ kind: 'tracker', url, body });
      return {
        run: {
          runId,
          workflowId: '',
          workflowVersion: 1,
          businessKey: '',
          currentStepId: stepId,
          state: 'OPEN',
          createdAt: new Date().toISOString(),
          updatedAt: new Date().toISOString(),
        },
        completed: false,
        readiness: { [stepId]: 'COMPLETE' },
        offlineQueued: true,
      };
    }
    throw err;
  }
}

export function rejectWorkflowRun(
  runId: string,
  reason: string,
): Promise<CaptureRunSummary> {
  return captureRequest(
    'POST',
    `/edge-api/v1/workflows/runs/${encodeURIComponent(runId)}/reject`,
    { reason },
  );
}

/* ───── run-scoped (ADR-0036 D-CAP-2) ────────────────────────────── */

export function listCaptureRuns(opts: {
  workflowId: string;
  state?: CaptureRunSummary['state'];
}): Promise<{ count: number; runs: CaptureRunSummary[] }> {
  const q = new URLSearchParams();
  q.set('workflowId', opts.workflowId);
  if (opts.state) q.set('state', opts.state);
  return captureRequest('GET',
    `/edge-api/v1/capture/runs?${q.toString()}`);
}

export async function startCaptureRun(workflowId: string, businessKey: string):
    Promise<CaptureRunSummary> {
  try {
    return await captureRequest('POST', '/edge-api/v1/capture/runs',
      { workflowId, businessKey });
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      await enqueue({
        kind: 'tracker',
        url: '/edge-api/v1/capture/runs',
        body: { workflowId, businessKey },
      });
      const localRunId = `offline-${generateDhis2EventUid()}`;
      return {
        runId: localRunId,
        workflowId,
        businessKey,
        state: 'IN_PROGRESS',
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
      } as unknown as CaptureRunSummary;
    }
    throw err;
  }
}

export function getCaptureRun(runId: string): Promise<CaptureRunSummary> {
  return captureRequest('GET',
    `/edge-api/v1/capture/runs/${encodeURIComponent(runId)}`);
}

export function getCaptureRunForm(runId: string): Promise<CaptureFormAssembly> {
  return captureRequest('GET',
    `/edge-api/v1/capture/runs/${encodeURIComponent(runId)}/form`);
}

export function getCaptureRunData(runId: string): Promise<CaptureFormDataPrefill> {
  return captureRequest('GET',
    `/edge-api/v1/capture/runs/${encodeURIComponent(runId)}/data`);
}

export async function advanceCaptureRun(runId: string): Promise<CaptureAdvanceResponse> {
  try {
    return await captureRequest('POST',
      `/edge-api/v1/capture/runs/${encodeURIComponent(runId)}/advance`);
  } catch (err) {
    if (err instanceof EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
      const { enqueue } = await import('../offline/queue');
      await enqueue({
        kind: 'tracker',
        url: `/edge-api/v1/capture/runs/${encodeURIComponent(runId)}/advance`,
        body: {},
      });
      return {
        runId,
        state: 'OFFLINE_QUEUED',
      } as unknown as CaptureAdvanceResponse;
    }
    throw err;
  }
}

/* ───── free-standing aggregate (D-CAP-4) ────────────────────────── */

export function getCaptureDataSetForm(dataSetUid: string):
    Promise<CaptureFormAssembly> {
  return captureRequest('GET',
    `/edge-api/v1/capture/datasets/${encodeURIComponent(dataSetUid)}/form`);
}

export function getCaptureDataSetData(dataSetUid: string,
                                        orgUnit: string,
                                        period: string):
    Promise<CaptureFormDataPrefill> {
  const q = new URLSearchParams({ orgUnit, period });
  return captureRequest('GET',
    `/edge-api/v1/capture/datasets/${encodeURIComponent(dataSetUid)}/data?${q.toString()}`);
}

/* ───── event / program-stage (phase 2) ──────────────────────────── */

export interface CaptureProgramStageSummary {
  stageUid: string;
  displayName: string;
  repeatable: boolean;
  sortOrder: number;
}

export interface CaptureEventSummary {
  eventUid: string;
  programStageUid: string;
  orgUnitUid: string;
  occurredAt: string;
  status: string | null;
  /** §EV1-A — dataElement UID → value map; lets the client render
   *  metadata-driven columns in the event working list without
   *  N+1 detail fetches. Empty when the event has no values. */
  dataValues?: Record<string, string>;
}

export interface CaptureEventDetail {
  eventUid: string;
  enrollmentUid: string | null;
  programUid: string;
  programStageUid: string;
  orgUnitUid: string;
  occurredAt: string;
  status: string | null;
  attributeOptionComboUid: string | null;
  dataValues: Record<string, string>;
  workflowRunId: string | null;
}

export function listCaptureProgramStages(programUid: string):
    Promise<{ count: number; stages: CaptureProgramStageSummary[] }> {
  return captureRequest('GET',
    `/edge-api/v1/capture/programs/${encodeURIComponent(programUid)}/stages`);
}

export function getCaptureStageForm(programUid: string, stageUid: string):
    Promise<CaptureFormAssembly> {
  return captureRequest('GET',
    `/edge-api/v1/capture/programs/${encodeURIComponent(programUid)}`
    + `/stages/${encodeURIComponent(stageUid)}/form`);
}

export function listCaptureProgramEvents(programUid: string, orgUnit: string,
                                           limit = 100):
    Promise<{ count: number; events: CaptureEventSummary[] }> {
  const q = new URLSearchParams({ orgUnit, limit: String(limit) });
  return captureRequest('GET',
    `/edge-api/v1/capture/programs/${encodeURIComponent(programUid)}`
    + `/events?${q.toString()}`);
}

export function getCaptureEventDetail(eventUid: string):
    Promise<CaptureEventDetail> {
  return captureRequest('GET',
    `/edge-api/v1/capture/events/${encodeURIComponent(eventUid)}/detail`);
}

/* ───── tracker reads (phase 3) ──────────────────────────────────── */

export interface CaptureProgramInfo {
  programUid: string;
  displayName: string;
  programType: 'WITH_REGISTRATION' | 'WITHOUT_REGISTRATION';
  trackedEntityTypeUid: string | null;
}

export interface CaptureTrackedEntityTypeRef {
  trackedEntityTypeUid: string;
}

export interface CaptureTrackedEntityAttributeSummary {
  attributeUid: string;
  displayName: string;
  valueType: string;
  optionSetUid: string | null;
  searchable: boolean;
  uniqueAttribute: boolean;
}

export interface CaptureEnrollmentSummary {
  enrollmentUid: string;
  teiUid: string;
  programUid: string;
  orgUnitUid: string;
  status: string | null;
  enrollmentDate: string | null;
  incidentDate: string | null;
  lastUpdatedAt: string;
}

export interface CaptureTrackerEventSummary {
  eventUid: string;
  enrollmentUid: string;
  programUid: string;
  programStageUid: string;
  orgUnitUid: string;
  status: string | null;
  occurredDate: string | null;
  lastUpdatedAt: string;
}

export function getCaptureProgram(programUid: string):
    Promise<CaptureProgramInfo> {
  return captureRequest('GET',
    `/edge-api/v1/capture/programs/${encodeURIComponent(programUid)}`);
}

export function getCaptureProgramTeiType(programUid: string):
    Promise<CaptureTrackedEntityTypeRef> {
  return captureRequest('GET',
    `/edge-api/v1/capture/programs/${encodeURIComponent(programUid)}`
    + '/trackedEntityType');
}

export function listCaptureTeiTypeAttributes(teiTypeUid: string):
    Promise<{ count: number; attributes: CaptureTrackedEntityAttributeSummary[] }> {
  return captureRequest('GET',
    `/edge-api/v1/capture/trackedEntityTypes/${encodeURIComponent(teiTypeUid)}`
    + '/attributes');
}

export function listCaptureTeiEnrollments(teiUid: string, programUid?: string):
    Promise<{ count: number; enrollments: CaptureEnrollmentSummary[] }> {
  const q = new URLSearchParams();
  if (programUid) q.set('programUid', programUid);
  const qs = q.toString();
  return captureRequest('GET',
    `/edge-api/v1/capture/trackedEntities/${encodeURIComponent(teiUid)}/enrollments`
    + (qs ? `?${qs}` : ''));
}

export function listCaptureEnrollmentEvents(enrollmentUid: string,
                                              programStageUid?: string):
    Promise<{ count: number; events: CaptureTrackerEventSummary[] }> {
  const q = new URLSearchParams();
  if (programStageUid) q.set('programStageUid', programStageUid);
  const qs = q.toString();
  return captureRequest('GET',
    `/edge-api/v1/capture/enrollments/${encodeURIComponent(enrollmentUid)}/events`
    + (qs ? `?${qs}` : ''));
}

/** Program summary used by the capture app pickers. */
export interface ProgramSummary {
  id: string;
  displayName: string;
  programType: 'WITH_REGISTRATION' | 'WITHOUT_REGISTRATION';
  trackedEntityTypeId: string | null;
  orgUnitIds: readonly string[];
}

/**
 * List programs from the DER mirror (`GET /api/programs`). When
 * {@code orgUnit} is provided, only programs assigned to that OU
 * are returned — mirrors {@link listDataSets}'s OU filter so the
 * capture-event picker can't conflict out on E8022.
 */
export async function listPrograms(orgUnit?: string):
    Promise<ProgramSummary[]> {
  // URL-encode the bracketed field selectors; Tomcat rejects raw
  // '[' and ']' in the query string with HTTP 400 (strict RFC 3986)
  // even though downstream DHIS2 would accept them.
  const r = await fetch('/api/programs?fields=id,displayName,'
      + 'programType,trackedEntityType%5Bid%5D,'
      + 'organisationUnits%5Bid%5D&paging=false',
    { credentials: 'include', headers: { Accept: 'application/json' } });
  if (!r.ok) return [];
  const body = await r.json() as {
    programs?: Array<{
      id: string;
      displayName?: string;
      name?: string;
      programType?: string;
      trackedEntityType?: { id: string };
      organisationUnits?: Array<{ id: string }>;
    }>;
  };
  const all: ProgramSummary[] = (body.programs ?? []).map((p) => ({
    id: p.id,
    displayName: p.displayName ?? p.name ?? p.id,
    programType: (p.programType === 'WITH_REGISTRATION'
      ? 'WITH_REGISTRATION' : 'WITHOUT_REGISTRATION'),
    trackedEntityTypeId: p.trackedEntityType?.id ?? null,
    orgUnitIds: (p.organisationUnits ?? []).map((o) => o.id),
  }));
  if (!orgUnit) return all;
  return all.filter((p) =>
    p.orgUnitIds.length === 0 || p.orgUnitIds.includes(orgUnit));
}

/** Raw DHIS2 program rule payload — kept wide so the parser in
 *  apps/capture decides what it supports (§MD-005 "resolve program
 *  rules after building metadata field indexes"). */
export interface RawProgramRule {
  readonly id: string;
  readonly displayName?: string;
  readonly name?: string;
  readonly program?: { id?: string } | null;
  readonly programStage?: { id?: string } | null;
  readonly condition?: string;
  readonly description?: string;
  readonly priority?: number | null;
  readonly programRuleActions?: readonly RawProgramRuleAction[];
}

export interface RawProgramRuleAction {
  readonly id: string;
  readonly programRuleActionType?: string;
  readonly content?: string;
  readonly data?: string;
  readonly dataElement?: { id?: string } | null;
  readonly trackedEntityAttribute?: { id?: string } | null;
  readonly programStage?: { id?: string } | null;
  readonly programStageSection?: { id?: string } | null;
  readonly location?: string;
}

export interface RawProgramRuleVariable {
  readonly id: string;
  readonly displayName?: string;
  readonly name?: string;
  readonly program?: { id?: string } | null;
  readonly programRuleVariableSourceType?: string;
  readonly dataElement?: { id?: string } | null;
  readonly trackedEntityAttribute?: { id?: string } | null;
  readonly programStage?: { id?: string } | null;
  readonly useCodeForOptionSet?: boolean;
  readonly valueType?: string;
}

async function listAllPages<T>(url: string, key: string): Promise<T[]> {
  const first = await fetch(url + (url.includes('?') ? '&' : '?')
    + 'pageSize=500&page=1', { credentials: 'include',
    headers: { Accept: 'application/json' } });
  if (!first.ok) return [];
  const body = await first.json() as { pager?: { pageCount?: number };
    [k: string]: unknown };
  const out = (body[key] as T[] | undefined) ?? [];
  const pageCount = body.pager?.pageCount ?? 1;
  for (let p = 2; p <= pageCount; p++) {
    const r = await fetch(url + (url.includes('?') ? '&' : '?')
      + 'pageSize=500&page=' + p,
      { credentials: 'include', headers: { Accept: 'application/json' } });
    if (!r.ok) break;
    const b = await r.json() as { [k: string]: unknown };
    const chunk = (b[key] as T[] | undefined) ?? [];
    out.push(...chunk);
  }
  return out;
}

/** List all program rules, optionally filtered to one program UID
 *  client-side. DHIS2 2.44's `/api/programRules` supports a
 *  `filter=program.id:eq:<uid>` but DER's emulator may not — so we
 *  pull all + filter here to keep behaviour consistent across
 *  server variants. */
export async function listProgramRules(programUid?: string):
    Promise<RawProgramRule[]> {
  const rules = await listAllPages<RawProgramRule>(
    '/api/programRules?fields=id,name,displayName,program%5Bid%5D,'
    + 'programStage%5Bid%5D,condition,description,priority,'
    + 'programRuleActions%5Bid,programRuleActionType,content,data,'
    + 'dataElement%5Bid%5D,trackedEntityAttribute%5Bid%5D,'
    + 'programStage%5Bid%5D,programStageSection%5Bid%5D,location%5D',
    'programRules');
  if (!programUid) return rules;
  return rules.filter((r) => r.program?.id === programUid);
}

/** DER's /api/programRules response returns programRuleActions as
 *  id-only stubs (the mirror's inline expansion is shallow). Pull
 *  the full action list separately and let the client join them by
 *  rule UID. */
export async function listProgramRuleActions():
    Promise<Array<RawProgramRuleAction & {
      programRule?: { id?: string } }>> {
  return await listAllPages<RawProgramRuleAction
    & { programRule?: { id?: string } }>(
    '/api/programRuleActions?fields=id,programRule%5Bid%5D,'
      + 'programRuleActionType,content,data,'
      + 'dataElement%5Bid%5D,trackedEntityAttribute%5Bid%5D,'
      + 'programStage%5Bid%5D,programStageSection%5Bid%5D,location',
    'programRuleActions');
}

export async function listProgramRuleVariables(programUid?: string):
    Promise<RawProgramRuleVariable[]> {
  const vars = await listAllPages<RawProgramRuleVariable>(
    '/api/programRuleVariables?fields=id,name,displayName,'
    + 'program%5Bid%5D,programRuleVariableSourceType,'
    + 'dataElement%5Bid%5D,trackedEntityAttribute%5Bid%5D,'
    + 'programStage%5Bid%5D,useCodeForOptionSet,valueType',
    'programRuleVariables');
  if (!programUid) return vars;
  return vars.filter((v) => v.program?.id === programUid);
}

export interface RawOptionSet {
  readonly id: string;
  readonly displayName?: string;
  readonly name?: string;
  readonly options?: ReadonlyArray<{
    id?: string;
    code?: string;
    displayName?: string;
    name?: string;
    sortOrder?: number;
  }>;
}

/** Fetch an option set's options from the DHIS2 proxy. Returns
 *  {@code null} on error so the FormEngine can degrade to a plain
 *  text input without breaking the whole form (§MD-006). */
export async function getOptionSet(optionSetUid: string):
    Promise<RawOptionSet | null> {
  const r = await fetch(
    '/api/optionSets/' + encodeURIComponent(optionSetUid)
      + '?fields=id,displayName,name,options%5Bid,code,displayName,'
      + 'name,sortOrder%5D',
    { credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) return null;
  return await r.json() as RawOptionSet;
}

/** Minimal relationship row shape returned by the DHIS2 tracker
 *  relationships read endpoint. Fields come wide so the Capture
 *  parser decides what's displayable with current permissions
 *  (§REL-UX-002 — never expose unauthorized target attributes). */
/** Relationship endpoint carrier — DHIS2's nested from/to shape,
 *  one and only one of the three nested objects populated. The
 *  enrolment / event sub-objects carry the server-enriched display
 *  metadata (programName, enrollmentDate, …) when the list
 *  endpoint resolves them from the mirror; absent otherwise. */
/** Compact label/value pair rendered under the target name in
 *  the Capture relationship list so operators can identify a
 *  linked record without clicking through. The server emits up
 *  to three per endpoint, sorted by TEA sortOrder (TEI) or
 *  stage-DE sortOrder (event). */
export interface RelationshipSummaryField {
  readonly label: string;
  readonly value: string;
}

export interface RelationshipEndpoint {
  trackedEntity?: {
    trackedEntity?: string;
    displayName?: string;
    summaryFields?: ReadonlyArray<RelationshipSummaryField>;
  };
  enrollment?: {
    enrollment?: string;
    programUid?: string;
    programName?: string;
    teiUid?: string;
    teiDisplayName?: string;
    teiSummaryFields?: ReadonlyArray<RelationshipSummaryField>;
    enrollmentDate?: string;
    status?: string;
  };
  event?: {
    event?: string;
    enrollmentUid?: string;
    programUid?: string;
    programName?: string;
    programStageUid?: string;
    programStageName?: string;
    occurredDate?: string;
    status?: string;
    summaryFields?: ReadonlyArray<RelationshipSummaryField>;
  };
}

export interface TrackerRelationshipRow {
  readonly relationship?: string;
  readonly relationshipType?: string;
  readonly relationshipName?: string;
  readonly bidirectional?: boolean;
  readonly createdAt?: string;
  readonly lastUpdated?: string;
  /** Per-row sync state surfaced to the UI as a status badge
   *  (REL-C-008). Defaults to LOCAL when the server didn't emit
   *  it — pre-V099 payloads shouldn't exist in practice but we
   *  stay forward-safe rather than erroring. */
  readonly syncStatus?:
    'LOCAL' | 'PENDING' | 'SYNCED' | 'FAILED' | 'BLOCKED' | 'CONFLICT';
  readonly from?: RelationshipEndpoint;
  readonly to?: RelationshipEndpoint;
}

/** Raw DHIS2 relationship-type payload. The Capture app does its
 *  own eligibility projection (§REL-MD-004) against this shape;
 *  we return the full constraint blocks so cross-program /
 *  cross-TET constraints can be honoured. */
/** Admin-configured custom action — surfaces as an item in
 *  the Capture row context menu for links of this type.
 *  urlTemplate supports {targetUid}, {relationshipUid},
 *  {teiUid} placeholders substituted client-side at click
 *  time. opensInNewTab defaults to true. */
export interface RelationshipCustomAction {
  readonly label: string;
  readonly urlTemplate: string;
  readonly opensInNewTab?: boolean;
  readonly destructive?: boolean;
}

export interface RawRelationshipType {
  readonly id: string;
  readonly displayName?: string;
  readonly name?: string;
  readonly fromToName?: string;
  readonly toFromName?: string;
  readonly bidirectional?: boolean;
  readonly customActions?: ReadonlyArray<RelationshipCustomAction>;
  readonly fromConstraint?: {
    readonly relationshipEntity?: string;
    readonly trackedEntityType?: { id?: string } | null;
    readonly program?: { id?: string } | null;
    readonly programStage?: { id?: string } | null;
  };
  readonly toConstraint?: {
    readonly relationshipEntity?: string;
    readonly trackedEntityType?: { id?: string } | null;
    readonly program?: { id?: string } | null;
    readonly programStage?: { id?: string } | null;
  };
}

/** Body shape for a minimal TEI↔TEI relationship create via the
 *  DHIS2 tracker import endpoint (§REL-EDGE-001). G7-2b only
 *  Full-matrix shape — any side may be anchored on a TRACKED_ENTITY,
 *  an ENROLLMENT, or an EVENT. The client resolves the type's
 *  constraint-kinds from the metadata mirror and pins the UID
 *  accordingly; the edge controller validates referential
 *  integrity before enqueuing the drain journal entry. */
export interface TrackerRelationshipCreate {
  readonly relationshipType: string;
  readonly fromEntityType: 'TRACKED_ENTITY' | 'ENROLLMENT' | 'EVENT';
  readonly fromEntityUid: string;
  readonly toEntityType: 'TRACKED_ENTITY' | 'ENROLLMENT' | 'EVENT';
  readonly toEntityUid: string;
  readonly bidirectional?: boolean;
}

/** Delete a tracker relationship by UID. Requires explicit
 *  operator confirmation; the caller enforces the window.confirm
 *  prompt. Routes to the edge endpoint so the row is soft-deleted
 *  locally + a journal entry is enqueued for drain → central. */
export async function deleteTrackerRelationship(
  relationshipUid: string,
): Promise<{ ok: true } | { ok: false; status: number; message: string }> {
  const r = await fetch('/edge-api/v1/tracker/relationships/'
      + encodeURIComponent(relationshipUid),
    { method: 'DELETE', credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) {
    let message = `HTTP ${r.status}`;
    try {
      const err = await r.json() as { message?: string };
      if (err.message) message = err.message;
    } catch { /* keep default */ }
    return { ok: false, status: r.status, message };
  }
  return { ok: true };
}

export async function submitTrackerRelationship(
  body: TrackerRelationshipCreate,
): Promise<{ ok: true } | { ok: false; status: number; message: string }> {
  // DHIS2-style 11-char UID generated client-side so the drain can
  // POST with the same UID central will accept as the server UID.
  const payload = {
    relationshipUid: generateDhis2Uid(),
    relationshipType: body.relationshipType,
    fromEntityType: body.fromEntityType,
    fromEntityUid: body.fromEntityUid,
    toEntityType: body.toEntityType,
    toEntityUid: body.toEntityUid,
    bidirectional: body.bidirectional ?? false,
  };
  const r = await fetch('/edge-api/v1/tracker/relationships', {
    method: 'POST',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json',
      Accept: 'application/json' },
    body: JSON.stringify(payload),
  });
  if (!r.ok) {
    let message = `HTTP ${r.status}`;
    try {
      const err = await r.json() as { message?: string };
      if (err.message) message = err.message;
    } catch { /* keep default */ }
    return { ok: false, status: r.status, message };
  }
  return { ok: true };
}

/** DHIS2 UID generator — 11 chars, first alpha, remainder
 *  alphanumeric. Matches the server's record validator so the
 *  edge POST never 400s on a malformed UID. */
function generateDhis2Uid(): string {
  const alpha = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
  const alphanum = alpha + '0123456789';
  let out = alpha[Math.floor(Math.random() * alpha.length)];
  for (let i = 0; i < 10; i++) {
    out += alphanum[Math.floor(Math.random() * alphanum.length)];
  }
  return out;
}

/** List relationship-type definitions — slice 4 reads from the
 *  edge mirror populated by metadata sync, so the picker works
 *  offline. The optional trackedEntityType filter narrows the
 *  list to types valid for the current TEI side. */
export async function listRelationshipTypes(
  trackedEntityTypeUid?: string,
): Promise<RawRelationshipType[]> {
  const qs = trackedEntityTypeUid
    ? '?trackedEntityType=' + encodeURIComponent(trackedEntityTypeUid)
    : '';
  const r = await fetch('/edge-api/v1/relationship-types' + qs,
    { credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) return [];
  const body = await r.json() as {
    relationshipTypes?: Array<{
      relationshipTypeUid: string;
      displayName: string;
      bidirectional: boolean;
      fromConstraintKind: string | null;
      fromConstraintUid: string | null;
      toConstraintKind: string | null;
      toConstraintUid: string | null;
      /** Directional display names from the DHIS2 payload — what
       *  the FROM/TO side calls this relationship ("Baby" /
       *  "Mother"). Optional; present only when the admin has
       *  configured them in the upstream metadata. */
      fromToName?: string;
      toFromName?: string;
      /** Admin-configured per-type actions (shipped V104) —
       *  surfaced as menu items in the Capture relationship row
       *  context menu. Nullable; types without custom actions
       *  emit no field. */
      customActions?: ReadonlyArray<RelationshipCustomAction>;
    }>;
  };
  // Adapt the edge mirror's flat shape to the RawRelationshipType
  // the Capture app already parses.
  return (body.relationshipTypes ?? []).map((t) => ({
    id: t.relationshipTypeUid,
    name: t.displayName,
    displayName: t.displayName,
    bidirectional: t.bidirectional,
    fromToName: t.fromToName,
    toFromName: t.toFromName,
    customActions: t.customActions,
    fromConstraint: t.fromConstraintKind ? {
      relationshipEntity: t.fromConstraintKind,
      trackedEntityType: t.fromConstraintKind === 'TRACKED_ENTITY_INSTANCE'
        ? { id: t.fromConstraintUid ?? '' } : undefined,
      program: t.fromConstraintKind === 'PROGRAM_INSTANCE'
        ? { id: t.fromConstraintUid ?? '' } : undefined,
      programStage: t.fromConstraintKind === 'PROGRAM_STAGE_INSTANCE'
        ? { id: t.fromConstraintUid ?? '' } : undefined,
    } : undefined,
    toConstraint: t.toConstraintKind ? {
      relationshipEntity: t.toConstraintKind,
      trackedEntityType: t.toConstraintKind === 'TRACKED_ENTITY_INSTANCE'
        ? { id: t.toConstraintUid ?? '' } : undefined,
      program: t.toConstraintKind === 'PROGRAM_INSTANCE'
        ? { id: t.toConstraintUid ?? '' } : undefined,
      programStage: t.toConstraintKind === 'PROGRAM_STAGE_INSTANCE'
        ? { id: t.toConstraintUid ?? '' } : undefined,
    } : undefined,
  }));
}

/** List tracker relationships for a tracked entity. Slice 4
 *  routes to the edge endpoint which reads from the local
 *  edge_tracker_relationship table (populated by slice 2's POST
 *  + slice 3's drain), so the list works offline too. */
export async function listTrackerRelationships(teiUid: string):
    Promise<TrackerRelationshipRow[]> {
  const r = await fetch('/edge-api/v1/tracker/relationships'
      + '?entityType=TRACKED_ENTITY&entityUid='
      + encodeURIComponent(teiUid),
    { credentials: 'include',
      headers: { Accept: 'application/json' } });
  if (!r.ok) return [];
  const body = await r.json() as {
    relationships?: Array<{
      relationshipUid: string;
      relationshipType: string;
      fromEntityType: string;
      fromEntityUid: string;
      toEntityType: string;
      toEntityUid: string;
      bidirectional: boolean;
      createdAt: string;
      /** Per-row sync state from the server — LOCAL / PENDING /
       *  SYNCED / FAILED / BLOCKED / CONFLICT. Nullable for pre-
       *  V099 payloads (the client treats absent as LOCAL). */
      syncStatus?: string;
      /** Optional display-enrichment for ENROLLMENT / EVENT
       *  endpoints — the server joins against the metadata mirror
       *  so the client can render human labels without extra
       *  round-trips. Absent for TRACKED_ENTITY endpoints or when
       *  the referenced row has been purged. */
      fromDetail?: EndpointDetail;
      toDetail?: EndpointDetail;
    }>;
  };
  // Adapt the edge flat shape to the TrackerRelationshipRow the
  // Capture app already parses (DHIS2's nested from/to shape).
  // Enrichment is tucked into the nested enrolment/event objects
  // so callers (describeEndpoint etc.) can render labels inline.
  return (body.relationships ?? []).map((r) => ({
    relationship: r.relationshipUid,
    relationshipType: r.relationshipType,
    bidirectional: r.bidirectional,
    createdAt: r.createdAt,
    lastUpdated: r.createdAt,
    syncStatus: (r.syncStatus ?? 'LOCAL') as RelationshipSyncStatus,
    from: buildSide(r.fromEntityType, r.fromEntityUid, r.fromDetail),
    to:   buildSide(r.toEntityType,   r.toEntityUid,   r.toDetail),
  } as TrackerRelationshipRow));
}

export type RelationshipSyncStatus =
  'LOCAL' | 'PENDING' | 'SYNCED' | 'FAILED' | 'BLOCKED' | 'CONFLICT';

interface EndpointDetail {
  readonly teiUid?: string;
  readonly teiDisplayName?: string;
  readonly displayName?: string;
  readonly enrollmentUid?: string;
  readonly programUid?: string;
  readonly programName?: string;
  readonly programStageUid?: string;
  readonly programStageName?: string;
  readonly enrollmentDate?: string;
  readonly occurredDate?: string;
  readonly status?: string;
  readonly summaryFields?: ReadonlyArray<RelationshipSummaryField>;
  readonly teiSummaryFields?: ReadonlyArray<RelationshipSummaryField>;
}

function buildSide(kind: string, uid: string,
                   detail: EndpointDetail | undefined):
    NonNullable<TrackerRelationshipRow['from']> {
  if (kind === 'TRACKED_ENTITY') {
    return { trackedEntity: {
      trackedEntity: uid,
      displayName: detail?.displayName,
      summaryFields: detail?.summaryFields,
    } };
  }
  if (kind === 'ENROLLMENT') {
    return { enrollment: {
      enrollment: uid,
      programUid: detail?.programUid,
      programName: detail?.programName,
      teiUid: detail?.teiUid,
      teiDisplayName: detail?.teiDisplayName,
      teiSummaryFields: detail?.teiSummaryFields,
      enrollmentDate: detail?.enrollmentDate,
      status: detail?.status,
    } };
  }
  return { event: {
    event: uid,
    enrollmentUid: detail?.enrollmentUid,
    programUid: detail?.programUid,
    programName: detail?.programName,
    programStageUid: detail?.programStageUid,
    programStageName: detail?.programStageName,
    occurredDate: detail?.occurredDate,
    status: detail?.status,
    summaryFields: detail?.summaryFields,
  } };
}

/** §2.3.43 — pull a program's tracked-entity-attribute UID list from
 *  the DHIS2 proxy so EnrollmentCreate can render the right inputs
 *  without the operator having to paste them into the URL. */
export async function programTrackedEntityAttributes(programId: string):
    Promise<string[]> {
  const r = await fetch(
    `/api/programs/${programId}?fields=id,programTrackedEntityAttributes`,
    { credentials: 'include', headers: { Accept: 'application/json' } });
  if (!r.ok) return [];
  const body = await r.json() as {
    programTrackedEntityAttributes?: Array<{
      trackedEntityAttribute?: { id: string };
    }>;
  };
  return (body.programTrackedEntityAttributes ?? [])
    .map((p) => p.trackedEntityAttribute?.id)
    .filter((id): id is string => !!id);
}

/** UX deferred — batch journal-state lookup for per-row sync chips
 *  in the Capture tracker + event lists.
 *
 *  The DHIS2-shaped {@code /api/events} and
 *  {@code /api/trackedEntityInstances} responses don't carry journal
 *  state (keeping the wire shape DHIS2-compatible). This batched
 *  lookup hydrates the chip after the list loads: one GET per list
 *  refresh, up to 500 refs.
 *
 *  Refs with no journal row are omitted — callers treat the absence
 *  as "edge-only, never attempted", which is the correct state for
 *  a brand-new row that hasn't entered the drain queue yet.
 */
export type JournalEntityType =
  | 'EVENT'
  | 'TRACKED_ENTITY'
  | 'ENROLLMENT'
  | 'PROGRAM_STAGE_EVENT'
  | 'AGGREGATE_DATA_VALUE'
  | 'RELATIONSHIP';

export interface JournalRefState {
  readonly operationId: string;
  readonly state: string;
  readonly attemptCount: number;
  readonly updatedAt: string | null;
  readonly lastError?: string;
}

export async function listJournalStateBatch(
  entityType: JournalEntityType,
  refs: readonly string[],
): Promise<Record<string, JournalRefState>> {
  const cleaned = refs.filter((r) => !!r && r.length > 0);
  if (cleaned.length === 0) return {};
  const chunks: string[][] = [];
  for (let i = 0; i < cleaned.length; i += 500) {
    chunks.push(cleaned.slice(i, i + 500));
  }
  const out: Record<string, JournalRefState> = {};
  for (const chunk of chunks) {
    const url = '/edge-api/v1/journal/state?entityType='
      + encodeURIComponent(entityType)
      + '&refs=' + chunk.map(encodeURIComponent).join(',');
    try {
      const r = await fetch(url, { credentials: 'include',
        headers: { Accept: 'application/json' } });
      if (!r.ok) continue;
      // Match the rest of edgeApi: read response as text and parse
      // manually. The test fixture supplies `.text()` but not
      // `.json()`, so sticking to one path keeps tests honest.
      const text = await r.text();
      const body = (text ? JSON.parse(text) : {}) as {
        refs?: Record<string, JournalRefState>;
      };
      Object.assign(out, body.refs ?? {});
    } catch {
      // Soft-fail: a missing chip is fine; the list still renders.
    }
  }
  return out;
}
