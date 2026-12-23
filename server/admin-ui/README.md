# DER Admin UI

Vite + React + TypeScript admin shell. Built independently and embedded into the server jar at package time; also served from `:5173` during local dev.

Served to operators at `http://<der-host>/admin/`.

---

## Prerequisites

| Tool | Version |
|---|---|
| Node.js | 20.x |
| npm | 10.x |

## Commands

```bash
npm install
npm run dev               # Vite dev server on :5173 (proxies /api/* + /edge-api/v1/* to localhost:8085)
npm run build             # Production build -> dist/
DER_ADMIN_UI_BASE=/admin/ npm run build   # Build with /admin/ URL base (for jar embedding)
npm test -- --run         # Vitest unit suite (1758 tests)
npm run typecheck         # tsc --noEmit
npm run lint              # ESLint
npm run format:check      # Prettier dry-run
npm run test:e2e          # Playwright (requires npm run test:e2e:install first)
```

## Architecture

```
src/
├── App.tsx                    # Router root; mounts AdminShell + routes
├── main.tsx                   # React root + service worker registration
├── env.d.ts                   # __DER_VERSION__ ambient declaration
│
├── api/
│   └── edgeApi.ts             # Fetch wrapper + 500+ typed call sites (will split per domain in a follow-up)
│
├── app/
│   └── navigation.ts          # Top-level nav manifest
│
├── auth/
│   └── AuthContext.tsx        # Session + sign-in + sign-out + role check
│
├── components/                # Shared UI primitives
│   ├── AdminShell.tsx         # Top-bar + nav drawer + main column
│   ├── forms/                 # Labelled input / select / date / textarea / number
│   ├── network/               # Topology canvas + mesh summary + node details
│   └── workflow/              # Editor primitives (steps, dependencies, validate)
│
├── features/
│   └── demo/                  # Deterministic simulate-store for screen demos
│
├── i18n/                      # en / fr / pt bundles
├── lib/                       # dhis2Periods, parseAppManifest, ...
├── screens/                   # 70+ screens
│   ├── CapabilityScreens.tsx  # Capabilities -> specific capability detail pages
│   ├── EACoreScreens.tsx      # Edge-admin core (overview, health, policies)
│   ├── workflow/              # WorkflowForm, run detail, peer exchange, prefetch
│   ├── sync/                  # Attention list / detail, conflict history, worker health
│   ├── devices/               # Fleet, device detail, approvals
│   ├── access/                # Audit log, user scope, DHIS2 mappings
│   ├── access/metadata/       # Snapshot list + diff
│   └── system/                # Backup/restore, metrics, ops
│
├── styles.css                 # Base + token import from ../../client/sdk/src/tokens.css
└── test/                      # Vitest setup + providers + fixtures
```

### Design tokens

All colour, radius, type-scale, shadow and motion tokens live at [`../../client/sdk/src/tokens.css`](../../client/sdk/src/tokens.css). `styles.css` re-imports them so admin-ui and the client runtime + dispatched apps share the same visual vocabulary.

### API client

Currently a single [`src/api/edgeApi.ts`](src/api/edgeApi.ts) (~4 300 lines, ~500 exports). Scheduled for split into domain modules (`metadata.ts`, `data.ts`, `workflow.ts`, `sync.ts`, ...) per [`docs/evidence/phase1_api_clients_overlap.md`](../../docs/evidence/phase1_api_clients_overlap.md) -- 20 functions overlap with `client/runtime/src/api/edgeApi.ts` and will converge into `client/sdk/`.

## Server embedding

The server packages `dist/` into the fat jar via `server/pom.xml`:

```xml
<resource>
  <directory>${project.basedir}/admin-ui/dist</directory>
  <targetPath>static/admin</targetPath>
</resource>
```

`AdminUiController` (at `server/src/main/java/ug/ac/mak/der/management/adminui/`) serves the classpath copy when `DER_ADMIN_UI_DIST` points at a non-existent directory. Build order when distributing:

```bash
cd server/admin-ui && DER_ADMIN_UI_BASE=/admin/ npm run build
cd ..              && ./mvnw package -DskipTests
```

## Service worker

A small SW at `public/sw.js` caches the SPA shell + static assets. Scope is `/admin/`. Watch out for breaking this scope when changing the server mount path.

## Testing

- `npm test -- --run` runs vitest across `src/**/*.test.{ts,tsx}` -- **1 758 tests** at HEAD.
- `npm run typecheck` runs `tsc --noEmit`.
- Playwright E2E lives at `e2e/` -- opt-in because it needs a running server; install with `npm run test:e2e:install`.

## Conventions

- Keep screens label + input only. No AES / ADR filler copy in forms (CLAUDE memory `feedback_no_form_narration`).
- Accessibility: skip link + focus-visible outline + visually-hidden + reduced-motion safety at the top of `styles.css`.
- Responsive breakpoints are fixed by convention: `sm 480 · md 768 · tablet 1024 · lg 1280`. Anything else is a bug.
- Shared screens use the design tokens via CSS vars (`--der-brand-*`, `--der-chrome-*`, `--der-ink-*`, `--der-surface-*`).

## Pointers

- Full UX audit + simplification history: [`docs/DER_Admin_UI_UX_Audit_2026-12-18.md`](../../docs/DER_Admin_UI_UX_Audit_2026-12-18.md)
- Per-screen specs: [`docs/ui/screens/`](../../docs/ui/screens/)
- Screen register: [`docs/ui/`](../../docs/ui/)
