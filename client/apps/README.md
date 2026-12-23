# DER-Dispatched Apps

Signed ESM bundles that run inside the client runtime shell (ADR-0037). Each app is independent, bundled by `esbuild` from a single `src/index.tsx`, signed Ed25519 by the server at upload, verified by the client at install, and dynamic-imported from a Blob URL into `AppHost`.

Apps **only** depend on [`@der/app-sdk`](../sdk/README.md) at runtime -- `react`, `react-dom`, `react-router-dom` and the SDK itself are externals, resolved by the shell's `<script type="importmap">` so the app shares the shell's React instance.

---

## Current apps

| App | Module | Purpose | Replaces |
|---|---|---|---|
| [`data-entry/`](data-entry/) | Data | Aggregate dataset entry + validation + submission | `client/runtime/src/screens/AggregateEntry.tsx` (legacy) |
| [`capture/`](capture/) | Capture | Unified Tracker + Event capture (list, register, detail, stage form, event sheet, relationships, program rules) | previously-separate `capture-event` + `capture-tracker` scaffolds |
| [`workflow-capture/`](workflow-capture/) | Data | Workflow-run capture | `client/runtime/src/screens/CaptureRun{List,Form}.tsx` (legacy) |
| [`analytics/`](analytics/) | Analytics | Site-local offline-capable analytics UI -- Explore, Data catalogue, Data quality | n/a (new surface) |

## Manifest

Every app declares a `derAppManifest` block in its `package.json`:

```json
{
  "name": "@der/app-<appKey>",
  "derAppManifest": {
    "appKey":          "data-entry",
    "displayName":     "Data Entry",
    "module":          "Data",
    "version":         "0.1.0-alpha.2",
    "requiresDerApi":  "1.0.0"
  }
}
```

- `appKey` -- stable launcher identifier (slug).
- `module` -- group in the launcher UI (`Data`, `Capture`, `Analytics`, `Workflow`, `Admin`).
- `requiresDerApi` -- minimum SDK major; installer refuses a bundle whose required version is newer than the shell's.

## Build

All four apps are built as a batch from the client runtime (so they share one node_modules and one toolchain):

```bash
cd client/runtime
npm install
npm run build:apps
```

Output: `client/apps/<name>/dist/bundle.js` per app. The server-side admin UI uploads these to the App catalogue (`server/src/main/java/ug/ac/mak/der/management/applications/`).

Local-dev single-app rebuild:

```bash
cd client/apps/<name>
npx esbuild src/index.tsx --bundle --format=esm \
  --external:react --external:react-dom --external:react-router-dom --external:@der/app-sdk \
  --outfile=dist/bundle.js
```

(Prefer `npm run build:apps` -- it also updates `manifest.webapp` for DHIS2 compatibility.)

## File sizes (follow-up decomposition targets)

Per [`docs/evidence/phase1_frontend_matrix.md`](../../docs/evidence/phase1_frontend_matrix.md) section 3:

| File | Lines | Action |
|---|---:|---|
| `apps/data-entry/src/index.tsx` | 7 831 | Split into aggregate form, selection, validation, completion, persistence, UI state |
| `apps/capture/src/features/event/EventSheetPage.tsx` | 2 925 | Split event form / rules / persistence / navigation |
| `apps/capture/src/features/TrackerRelationshipsSection.tsx` | 2 040 | Split into section-level components |
| `apps/capture/src/features/tracker/TrackerDetailPage.tsx` | 1 944 | Split timeline / enrolment / relationships |
| `apps/capture/src/features/tracker/TrackerRelationshipWizardPage.tsx` | 1 014 | Split wizard steps |
| `apps/analytics/src/index.tsx` | 814 | Will decompose into Explore / Catalogue / Data-quality once features stabilise |

These sizes are a Phase-6 decomposition target; the current whole-file modules are already functional and shipping.

## Capture app internals

```
capture/src/
├── index.tsx                        # default-exports the Capture app root
├── features/
│   ├── DistributedWorkflowPanel.tsx
│   ├── EventWorkflow.tsx
│   ├── TrackerDashboard.tsx
│   ├── TrackerRelationshipsSection.tsx
│   ├── TrackerStageEditor.tsx
│   ├── TrackerWorkflow.tsx
│   ├── event/
│   │   ├── EventDetailPage.tsx
│   │   ├── EventFormPage.tsx
│   │   ├── EventListPage.tsx
│   │   └── EventSheetPage.tsx
│   └── tracker/
│       ├── DomainCompositeActions.tsx
│       ├── RelatedStageActions.tsx
│       ├── TrackerDetailPage.tsx
│       ├── TrackerEnrolPage.tsx
│       ├── TrackerListPage.tsx
│       ├── TrackerRegisterPage.tsx
│       ├── TrackerRelationshipWizardPage.tsx
│       └── TrackerStageFormPage.tsx
└── shared/
    ├── ContextInspector.tsx  DerDatePicker.tsx  DirtyContext.tsx
    ├── EntityHeader.tsx  EventHeader.tsx  FormEngine.tsx
    ├── RowActions.tsx  SectionNav.tsx  SheetCell.tsx  SyncChip.tsx
    ├── model.ts  openDatePicker.ts  parser.ts  pdfExport.ts  pdfTemplate.ts
    ├── routing.ts  ruleEngine.ts  rules.ts  styles.ts  types.ts
    ├── useAutofocusFirstField.ts  useDirtyGuard.ts
    └── derBrandMark.ts
```

## Pointers

- SDK contract: [`../sdk/README.md`](../sdk/README.md)
- Host shell: [`../runtime/README.md`](../runtime/README.md)
- Per-app design specs: [`docs/apps/`](../../docs/apps/)
- Build script: [`../runtime/scripts/build-apps.mjs`](../runtime/scripts/build-apps.mjs)
- App catalogue + signing server-side: `server/src/main/java/ug/ac/mak/der/management/applications/`
