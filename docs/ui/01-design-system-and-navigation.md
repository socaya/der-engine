# UI design system and navigation architecture

> **Project baseline:** Design and Implementation of a Conflict-Aware Edge Synchronisation Runtime for Offline-First Distributed DHIS2 Workflows. **DER target:** DHIS2 2.41–2.44+. **Updated:** 2026-12-30 (enforced across Admin-UI, DER Web Client, and Native Android). **Audience:** Student developer, supervisor, reviewers and future maintainers.

## Institutional flat visual standard
- **Geometry:** Strict `0px` border-radius (`RoundedCornerShape(0.dp)` on Android) across cards, buttons, tables, banners, and navigation items. No rounded decorative pills or floating badges.
- **Colour discipline:** Neutral surfaces (`#ffffff` / `#f8fafc`), crisp `1px` hairline dividers (`#e2e8f0`), strong readable typography, and zero AI-style pastel card fills or coloured status chips. Sidebar active states use crisp typographic/left-border indication without saturated fill blocks.
- **Density:** Compact headers, minimal dead vertical whitespace between page headers and body content, full-width responsive data tables (`100%` viewport width) with single-line rows and dedicated detail views where needed, and no redundant AI explanatory subtitles.

## Three experiences
1. **DER Web Client (`client/runtime/`):**
   - **App Launcher:** Separated cleanly into **DER Modules**, **DER Apps**, and **DHIS2 Apps**, keyed by `(hostKind, appKey)` so DHIS2 Capture (`?host=dhis2`) and DER Capture coexist without shadowing.
   - **Non-Overlay Domain Queue & Handovers (ADR-0043):** Slide-over drawers are prohibited. Operators access a full-page `/handovers` workspace (`Incoming | Tracking | Approvals` + `All | Aggregate | Events | Tracker`) and contextual inline **Queue & Handovers** panels embedded on Home (`/`), Aggregate Data Entry (`AGGREGATE`), Programs (`EVENT | TRACKER`), and embedded capture apps (`AppHost.tsx` compact 1-row strip).
   - **Utility & Status Pages:** Fullscreen soft layout (consistent with About / Help) for `/session`, `/recent` (single-line activity table + detail drawer/page), `/session/preferences`, `/session/password`, `/dhis2/status` (comprehensive paired Central DHIS2 metadata), `/network/status` (peer mesh & transport details), `/sync/status`, `/storage`, and `/peers`.
2. **Edge Administration (`server/admin-ui/`):**
   - Redesigned **Overview** KPI dashboard presenting DER-relevant edge operational metrics (sync queue depth, central reachability, metadata drift, active fleet, and recent activity) without decorative stat-card clutter.
   - Streamlined **Workflows** list and 4-step workflow policy wizard (`Settings`, `DHIS2 target`, `Service points`, `Handover`) exposing `enforcementMode`, `syncPolicy`, `targetAppKey`, and `scopeReads`.
   - Admin surfaces remain strictly separated from standard operator sessions.
3. **Native Android Client (`client/mobile/android/`):**
   - Shares the exact flat `RoundedCornerShape(0.dp)` token set (`DerTheme.kt`, `DerHandoverSection.kt`).
   - Surfaces inline domain-scoped Queue & Handovers on Home (`All | Aggregate | Events | Tracker`), Data Entry (`AGGREGATE`), Capture (`EVENT | TRACKER`), and the dedicated **Handovers** bottom-navigation tab.

## Components
Responsive app shell, breadcrumb, context banner (edge available / central unavailable), full-width accessible data tables, domain filter strips (`All | Aggregate | Events | Tracker`), inline handover lists (`DomainHandoverBar` / `DerHandoverSection`), form controls, save-state indicator, validation summary, modal confirmation for destructive actions, conflict comparison, audit timeline, skeleton/empty/error views. Status labels separate local edge durability from central DHIS2 confirmation.

## Responsive and interaction rules
Desktop 1280+, tablet 768–1279, small devices <768. No horizontal clipping of data entry fields; tables use responsive overflow with accessible headings. Label every control; visible focus; keyboard-operable dialogs; no colour-only critical status.

## Screen production workflow
For each `DC-*` and `EA-*` screen: purpose and authorised role; routed URL; source API; fields; primary/secondary actions; validation/error/empty/loading/pending/denied/conflict/offline states; responsive spec; acceptance checks; status `specified|reused|implemented|verified`. Individual screen documents live under `ui/screens/`.
