# DER Admin UI -- UX Audit

**Scope:** `admin-ui/src/screens/**` and `admin-ui/src/components/**`
**Target reader:** a site administrator at a health-centre / clinic. Technically
literate but **not a developer**.
**Audit date:** 2026-12-18
**"Clear to a human" means:** terminology non-jargon, information prioritised,
no wall-of-fields forms, consistent empty/loading/error states, accessible
controls, obvious primary action per screen.

> This is a findings document, not an implementation plan. Pair it with
> `docs/DER_Admin_UI_Simplification_Enhancement_Plan.md` when scheduling the
> fix work.

---

## 1. Jargon in UI copy

Internal DER vocabulary leaks into labels, headings, empty-state text and
column titles that a user actually sees.

### 1.1 -- `screens/EACoreScreens.tsx:18` and related metadata screens
Empty-state text reads *"No snapshots yet"* rather than operator-friendly
*"No metadata versions saved yet."*
**Severity:** med · **Fix:** rename "metadata snapshot" -> "metadata version"
in all empty states and table headers.

### 1.2 -- `screens/DataAggregateDetail.tsx:234, 245`
Journal panel surfaces an **"Operation ID"** column; operators don't
troubleshoot by operation id.
**Severity:** med · **Fix:** drop the column (or truncate to "ID") and keep
only *State · Attempts · Last error*.

### 1.3 -- `screens/RelationshipDiagnostics.tsx:170-187`
Column header **"Sync status"** is a database term; **"relClass"** appears in
table rows.
**Severity:** low · **Fix:** rename to *Status* and *Relationship type*.

### 1.4 -- `screens/SyncOverview.tsx:35` and others
Empty-state copy says *"No captured records in the sync journal yet"*.
"Journal" is implementation jargon.
**Severity:** low · **Fix:** global rename *journal* -> *sync queue* across
headings, empty states and link labels.

---

## 2. Dense tables / forms

Tables with more than 8 columns, or forms with more than 12 fields grouped
on a single page without progressive disclosure.

### 2.1 -- `screens/DataTracker.tsx:301-310`
8-column table (*Kind · Row · TEI · Program · Status · Sync state · v ·
Updated*) with a custom `<SyncPath>` icon-arrow-label widget in *Sync state*.
Forces horizontal scroll on 1366x768 tablets; the two-icon diagram is novel
and not habitual.
**Severity:** med · **Fix:** drop the *v* column (move to per-row drawer);
replace `<SyncPath>` with a single-word chip.

### 2.2 -- `screens/DataAggregate.tsx:263-271`
7 columns (*Dataset · Data element · Period · Value · v · Sync state · Last
updated*); dataset column truncates and requires hover.
**Severity:** med · **Fix:** reorder so *Data element* leads; demote
*Dataset* to the row detail view; drop *v*.

### 2.3 -- `screens/Fleet.tsx:87-95` (fleet roster) and `:126-136` (peer health)
Fleet roster carries 7 columns, peer-health table 8. Operators glance at
these once a day; most columns dilute the signal.
**Severity:** med · **Fix:** collapse to key columns only
(*Edge ID · Display name · Last seen* for roster; *Node · Status · Latency*
for peer health). Move the rest into a row detail view.

### 2.4 -- `screens/workflow/WorkflowForm.tsx:470-526`
Settings section is a 2x2 grid, but the overall workflow-creation flow is a
4-step cascade (Type -> Metadata -> Breakables -> Steps + Fields) with no
step indicator. Operators don't know whether they're 25% or 75% done.
**Severity:** high · **Fix:** add a *Step 1 of 4* indicator; split the
cascade into separate panels with explicit *Next / Back*.

### 2.5 -- `screens/system/SystemOps.tsx:242-250` (SiteConfig)
Ten-plus config keys in a 3-column table with per-row *Save* buttons. No
*Save all*; related settings are not grouped.
**Severity:** med · **Fix:** group into collapsible sections
(*Connectivity · Display · Scheduler*) with a single *Save all* at the end.

---

## 3. Primary-action ambiguity

Screens with no clear primary CTA, or multiple competing primary buttons,
or *Save* / *Apply* without a Cancel / Back / Discard partner.

### 3.1 -- `screens/DataEvents.tsx:134-162`
Four header buttons (*Open DHIS2 capture · Pull from Central · Ready for
Central · Sync queue*) all look like medium-priority chips. The actual
primary action (open capture) doesn't visually dominate.
**Severity:** med · **Fix:** keep *Open DHIS2 capture* as the only primary
chip; nest *Pull / Ready* under a *Sync* dropdown.

### 3.2 -- `screens/RelationshipDiagnostics.tsx:125-133`
Refresh button is styled with inline `style` props instead of
`ea-btn--primary`. Operators don't recognise it as a primary action.
**Severity:** low · **Fix:** apply the canonical button class
(`ea-btn ea-btn--primary ea-btn--sm`).

### 3.3 -- `screens/DataAggregateDetail.tsx:85-91`
Detail page button labelled *Back to Aggregate* -- the breadcrumb already
says the same thing.
**Severity:** low · **Fix:** shorten to *<- Back*.

---

## 4. Missing empty / loading / error states

Tables and lists that render a bare empty element or return `null` on
error / loading.

### 4.1 -- `screens/Fleet.tsx:79-84`
Empty state explains the 5-minute refresh cadence but offers no way to
refresh immediately from the empty state itself.
**Severity:** low · **Fix:** add an inline *Refresh now* link, or a
countdown to the next auto-refresh.

### 4.2 -- `screens/RelationshipDiagnostics.tsx:111, 168-170` **(high)**
Returns a bare `<></>` fragment when data is missing -- operator sees a
blank screen with no recourse.
**Severity:** high · **Fix:** always render `<ErrorBlock>` or
`<LoadingBlock>`, never a bare fragment.

### 4.3 -- `screens/DataEvents.tsx:260-264` ✅ good
*"No matching tracker rows. Try widening the filters or capturing data via
**Open DHIS2 capture**."* -- included as a positive reference pattern.

---

## 5. Inconsistent patterns

The same concept is rendered with different visual vocabularies in
different screens.

### 5.1 -- Sync state rendering
- `DataAggregateDetail.tsx:258-263` -- `<span className="ea-chip ea-chip--...">` text badge.
- `DataTracker.tsx:388-390` -- `<SyncPath state={...}>` icon-arrow-label diagram.
- `Fleet.tsx:102-104, 143-154` -- `<Status tone={...}>` component.
Operators learn a new vocabulary per screen.
**Severity:** med · **Fix:** extract a single `<SyncBadge>` and use it
everywhere.

### 5.2 -- Approval / sign-off status
- `WorkflowForm.tsx:498-504` -- dropdown *YES / NO*.
- `ApprovalBadge` component -- chip style.
- `SiteConfig.tsx:214` -- plain text *"yes" / "no"*.
**Severity:** low · **Fix:** standardise on a labelled badge (or a toggle
when editable).

### 5.3 -- Empty / unset values
- `DataAggregateDetail.tsx:106` -- `<strong style={{ fontSize: 15 }}>--</strong>`.
- `Fleet.tsx:106` -- plain `'--'`.
- `SiteConfig.tsx` -- plain `'--'` no styling.
**Severity:** low · **Fix:** `<NoValue />` component rendering
`<span className="ea-text-muted">--</span>`.

---

## 6. Accessibility gaps

Controls and dialogs missing accessible names, labels or roles.

### 6.1 -- `screens/RelationshipDiagnostics.tsx:125-133` **(high)**
Refresh button has no `aria-label` -- screen reader users can't determine
its purpose. WCAG 2.1 Level A fail.
**Severity:** high · **Fix:** `aria-label="Refresh relationship diagnostics"`.

### 6.2 -- `screens/SyncPolicyScreen.tsx` and others **(high)**
Table `<th>` elements without `scope="col"`. Screen readers can't map cells
to columns. WCAG 2.1 Level A fail.
**Severity:** high · **Fix:** add `scope="col"` to every data-table `<th>`.

### 6.3 -- `screens/DataAggregate.tsx:384`
Custom dialog uses `role="dialog" aria-modal="true" aria-label="..."` but
does not use `aria-labelledby` pointing at the title node.
**Severity:** med · **Fix:** use the canonical `<Dialog>` component in
`components/Dialog.tsx` -- it wires `aria-labelledby` + `aria-modal="true"`.

### 6.4 -- `screens/workflow/WorkflowForm.tsx:480-525`
Form inputs use `<label>` (good), but `placeholder` text is used as the
label for several selects (*"Workflow name"*, *"-- pick --"*). Placeholders
disappear on focus and in high-contrast modes.
**Severity:** med · **Fix:** always keep the label visible above the input;
never use placeholder-as-label.

---

## 7. Overly-complex pickers / modals

Multi-step wizards or nested dialogs without clear navigation or depth
indicators.

### 7.1 -- `screens/workflow/WorkflowForm.tsx:445-600+` **(high)**
Workflow creation is 4 steps with **no step indicator**, no required-vs-
optional marking, no visual progress. Operators abandon or submit early.
**Severity:** high · **Fix:** add a step indicator at the top; break each
major section into its own panel with *Next / Back*; mark required fields
with a visible asterisk + helper text.

### 7.2 -- `screens/DataAggregate.tsx:384-500+` (Pull-from-Central modal)
3 required fields (*DataSet / OrgUnit / Period*). If one is blank, the
*Pull* button stays disabled with no reason given.
**Severity:** med · **Fix:** inline validation message under each missing
field; keep the submit button enabled and surface the error on submit.

### 7.3 -- `components/Dialog.tsx:30-65`
The canonical `<Dialog>` is well-built, but several screens bypass it and
roll their own. That fragments the visual treatment (shadows, borders,
z-stacking).
**Severity:** low · **Fix:** migrate all inline `role="dialog"` markup to
the canonical component.

---

## Top 10 to fix first

Ordered by impact x ease (operator pain weighted against developer effort).

| # | Fix | Impact | Effort |
|---|-----|--------|--------|
| 1 | Add step indicator to `WorkflowForm` | High | Low |
| 2 | Consolidate sync-state visuals into one `<SyncBadge>` | High | Med |
| 3 | Add `aria-label` to every icon-only button | High | Low |
| 4 | Add `scope="col"` to every data-table `<th>` | High | Low |
| 5 | Drop the *v* column from `DataTracker` + `DataAggregate` | Med | Low |
| 6 | Replace bare `<></>` returns in `RelationshipDiagnostics` with proper empty / error blocks | High | Low |
| 7 | Rename *journal* -> *sync queue* everywhere in UI copy | Med | Low |
| 8 | Inline validation on the Pull-from-Central modal | Med | Med |
| 9 | Simplify Fleet & Peer-health tables (fewer columns, row drawer for the rest) | Low | Med |
| 10 | Migrate custom dialogs to the canonical `<Dialog>` component | Low | Med |

---

## Patterns to standardise

Extract these components once, delete the one-offs they replace.

1. **`<StatusBadge>` / `<SyncBadge>`** -- single source of truth for
   sync-state rendering. Replaces `<SyncPath>`, `<Status>` and the various
   one-off `<span className="ea-chip">` lines in data-browse tables.
2. **`<EmptyFieldValue>`** -- renders missing values the same way everywhere
   (`<span className="ea-text-muted">--</span>`).
3. **`<FormSection>`** -- wrapper carrying a title, optional help text and
   the input slot. Standardises SiteConfig, WorkflowForm and every settings
   screen.
4. **`<StepIndicator>`** -- multi-step form progress. Used by WorkflowForm
   and any import / setup wizards.
5. **`<DenseTableColumnManager>`** -- column picker so operators can hide
   columns they don't care about (e.g. *Version*). Lets the default view
   stay simple while power-users can expand on demand.

---

## Summary

The admin UI is well-structured and already uses consistent component
primitives (`ea-btn`, `ea-chip`, `Panel`). The main friction points are:

- **Terminology** -- *snapshot*, *journal*, *operation_id* leak into
  user-facing copy.
- **Density** -- Tracker, Aggregate and Fleet tables squeeze too many
  columns without progressive disclosure.
- **Ambiguity** -- workflow creation lacks a step indicator; pull dialogs
  don't inline-validate.
- **Consistency** -- sync states and empty values render differently across
  screens.
- **Accessibility** -- icon-only buttons miss `aria-label`; table headers
  miss `scope="col"`.

Most fixes are low-effort -- renames, attribute additions, and extracting
one or two reusable components. Prioritise the top 5 items to unblock
non-technical operators from common workflows (data browse, workflow
creation, sync management).
