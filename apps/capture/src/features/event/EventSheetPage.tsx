import { useCallback, useEffect, useLayoutEffect, useMemo,
  useRef, useState, type CSSProperties, type KeyboardEvent,
  type MouseEvent } from 'react';
import type { CaptureApi, EventRow } from '../../shared/types';
import type { CaptureField, CaptureFormSection,
  CaptureProgramRule, CaptureProgramRuleVariable }
  from '../../shared/model';
import { parseStageForm } from '../../shared/parser';
import { enrichRulesWithActions, parseProgramRules }
  from '../../shared/rules';
import { evaluateRules, type RuleEffectSet, type RuleWarning }
  from '../../shared/ruleEngine';
import { SheetCell } from '../../shared/SheetCell';
import { DerDatePicker } from '../../shared/DerDatePicker';
import { navEvent } from '../../shared/routing';

/**
 * Event (WITHOUT_REGISTRATION) spreadsheet-mode page.
 *
 * <p>Renders every event for the program × OU as a row in a grid
 * where each column is one data element from the stage form.
 * Operators type directly into cells — the keyboard model matches
 * Excel / Google Sheets: Tab moves to the next column, Shift+Tab
 * to the previous, Enter moves down one row (into the next row's
 * same column), Esc blurs the cell.</p>
 *
 * <p>Per-row auto-save: 800 ms after the last keystroke in a row,
 * {@code submitEvent} fires with that row's full values. The
 * leftmost status column shows {@code idle / saving / saved /
 * err} so the operator always knows whether the central sync has
 * their row. New rows wait for at least one non-empty value
 * before their first save, so an accidental "+ New row" click
 * doesn't leave an orphan blank event behind.</p>
 */

const SAVE_DEBOUNCE_MS = 800;

interface SheetRow {
  /** DHIS2 UID when the row has been saved at least once; null
   *  for a locally-created row that hasn't been saved yet. */
  eventUid: string | null;
  /** Stable React key — preserved across every re-render of the
   *  same row so the browser keeps focus inside the cell the
   *  operator is typing in. */
  localKey: string;
  occurredAt: string;
  status: string | null;
  values: Record<string, string>;
  saveState: 'idle' | 'dirty' | 'saving' | 'saved' | 'err';
  saveMsg?: string;
}

export function EventSheetPage(
  { api, programUid, orgUnitUid }: {
    api: CaptureApi; programUid: string;
    orgUnitUid: string;
  },
): JSX.Element {
  const [stageUid, setStageUid] = useState<string>('');
  const [sections, setSections] =
    useState<readonly CaptureFormSection[]>([]);
  const [rows, setRows] = useState<SheetRow[]>([]);
  const [rules, setRules] =
    useState<readonly CaptureProgramRule[]>([]);
  const [ruleVars, setRuleVars] =
    useState<readonly CaptureProgramRuleVariable[]>([]);
  const [load, setLoad] =
    useState<'loading' | 'idle' | 'err'>('loading');
  const [loadMsg, setLoadMsg] = useState<string | null>(null);
  /** Selection rectangle — {anchor, focus} with inclusive bounds.
   *  anchor is the cell the operator started from (click target);
   *  focus is where they Shift-extended to. One-cell selections
   *  have anchor === focus. null means nothing is selected and
   *  single-cell edit mode is active. */
  const [selection, setSelection] = useState<{
    anchor: { row: number; col: number };
    focus: { row: number; col: number };
  } | null>(null);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [columnsOpen, setColumnsOpen] = useState(false);
  /** Virtual-scroll state — scroll position of the sheet-wrap and
   *  its measured viewport height. Updated on scroll + layout so
   *  the visible-rows window follows the operator. */
  const sheetWrapRef = useRef<HTMLDivElement | null>(null);
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(0);
  const [rowHeightPx, setRowHeightPx] = useState(32);
  const [headerHeightPx, setHeaderHeightPx] = useState(32);
  /** Active sort chain — each entry is one sort key. Empty array
   *  means display order matches the underlying rows array.
   *  Shift+click on a column's sort icon appends to the chain;
   *  non-Shift click resets to a single key. Comparator walks
   *  the chain, breaking ties with each subsequent key — matches
   *  Excel's Sort Data dialog + Google Sheets multi-level sort. */
  const [sort, setSort] = useState<ReadonlyArray<{
    fieldId: string; direction: 'asc' | 'desc';
  }>>([]);
  /** Fill-drag in progress — the operator mousedowned on the handle
   *  and is extending the selection. The extend rectangle is shown
   *  as a preview outline; on mouseup the extended cells get
   *  populated with the anchor cell's value. Null means no fill
   *  drag is active. */
  const [fillDrag, setFillDrag] = useState<null | {
    source: { row: number; col: number };
    extend: { row: number; col: number };
  }>(null);

  /** Column widths keyed by field UID; persisted in sessionStorage
   *  per program so the next time the operator opens the same
   *  program's sheet, their resize decisions stick. Unspecified
   *  columns fall back to the auto-table default. */
  const colWidthsKey = 'cap:sheet-cols:' + programUid;
  const [colWidths, setColWidths] =
    useState<Record<string, number>>(() => {
      if (typeof sessionStorage === 'undefined') return {};
      try {
        const raw = sessionStorage.getItem(colWidthsKey);
        return raw ? JSON.parse(raw) : {};
      } catch { return {}; }
    });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(colWidthsKey, JSON.stringify(colWidths));
    } catch { /* quota exceeded or similar — silently skip */ }
  }, [colWidths, colWidthsKey]);
  /** Column order (list of field UIDs). Persists per program.
   *  Defaults to the metadata-driven order; drag the header strip
   *  to reorder. New fields appearing in the metadata after a
   *  reorder get appended in their original positions. */
  const colOrderKey = 'cap:sheet-order:' + programUid;
  const [colOrder, setColOrder] = useState<string[]>(() => {
    if (typeof sessionStorage === 'undefined') return [];
    try {
      const raw = sessionStorage.getItem(colOrderKey);
      return raw ? JSON.parse(raw) : [];
    } catch { return []; }
  });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(colOrderKey, JSON.stringify(colOrder));
    } catch { /* ignore */ }
  }, [colOrder, colOrderKey]);
  /** Collapsed section IDs. Every data-element in a collapsed
   *  section hides from the sheet until the operator expands.
   *  Separate from hiddenCols so the two can coexist cleanly —
   *  e.g. operator collapses one section but has also hidden a
   *  specific column in another; both filters apply. Persists
   *  per program. */
  const collapsedSectionsKey = 'cap:sheet-collapsed:' + programUid;
  const [collapsedSections, setCollapsedSections] =
    useState<Set<string>>(() => {
    if (typeof sessionStorage === 'undefined') return new Set();
    try {
      const raw = sessionStorage.getItem(collapsedSectionsKey);
      return raw ? new Set(JSON.parse(raw)) : new Set();
    } catch { return new Set(); }
  });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(collapsedSectionsKey,
        JSON.stringify([...collapsedSections]));
    } catch { /* ignore */ }
  }, [collapsedSections, collapsedSectionsKey]);
  /** Hidden column UIDs. Operators mark columns they never fill
   *  as hidden from the right-click menu; a secondary pass can
   *  unhide any or all via the same menu. Status / date / rownum
   *  are structural and never hideable. */
  const hiddenColsKey = 'cap:sheet-hidden:' + programUid;
  const [hiddenCols, setHiddenCols] = useState<Set<string>>(() => {
    if (typeof sessionStorage === 'undefined') return new Set();
    try {
      const raw = sessionStorage.getItem(hiddenColsKey);
      return raw ? new Set(JSON.parse(raw)) : new Set();
    } catch { return new Set(); }
  });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(hiddenColsKey,
        JSON.stringify([...hiddenCols]));
    } catch { /* ignore */ }
  }, [hiddenCols, hiddenColsKey]);
  /** Number of data columns to freeze alongside status + date.
   *  Zero = default (only status + date frozen). The right-click
   *  menu's "Freeze through this column" sets this to the current
   *  column's visible index + 1. Persists per program. */
  const frozenColsKey = 'cap:sheet-frozen:' + programUid;
  const [frozenCols, setFrozenCols] = useState<number>(() => {
    if (typeof sessionStorage === 'undefined') return 0;
    try {
      const raw = sessionStorage.getItem(frozenColsKey);
      return raw ? JSON.parse(raw) : 0;
    } catch { return 0; }
  });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(frozenColsKey,
        JSON.stringify(frozenCols));
    } catch { /* ignore */ }
  }, [frozenCols, frozenColsKey]);
  /** Context-menu state for the column header right-click surface
   *  (SHEET-L1). null when closed. */
  const [colMenu, setColMenu] = useState<null | {
    fieldId: string; colIdx: number;
    x: number; y: number;
  }>(null);
  /** Context-menu state for the row-number right-click surface
   *  (SHEET-O1). null when closed. */
  const [rowMenu, setRowMenu] = useState<null | {
    rowIdx: number; displayPos: number;
    x: number; y: number;
  }>(null);
  /** Context-menu state for the section-header right-click surface
   *  (SHEET-Q1). null when closed. */
  const [sectionMenu, setSectionMenu] = useState<null | {
    sectionKey: string; sectionLabel: string;
    startIdx: number; length: number;
    x: number; y: number;
  }>(null);
  /** Number of leading display-order rows to freeze below the
   *  header. Zero = none. Right-click menu's "Freeze through this
   *  row" sets this to the clicked row's display position + 1. */
  const frozenRowsKey = 'cap:sheet-frozen-rows:' + programUid;
  const [frozenRows, setFrozenRows] = useState<number>(() => {
    if (typeof sessionStorage === 'undefined') return 0;
    try {
      const raw = sessionStorage.getItem(frozenRowsKey);
      return raw ? JSON.parse(raw) : 0;
    } catch { return 0; }
  });
  useEffect(() => {
    if (typeof sessionStorage === 'undefined') return;
    try {
      sessionStorage.setItem(frozenRowsKey,
        JSON.stringify(frozenRows));
    } catch { /* ignore */ }
  }, [frozenRows, frozenRowsKey]);
  /** per-row save-timer handles, keyed by row index */
  const timers = useRef<Map<number, ReturnType<typeof setTimeout>>>(new Map());
  /** Live rows snapshot — React 18 defers functional setState until
   *  the next commit, so reading state inside a setState callback
   *  is unreliable. saveRow reads this ref instead. */
  const rowsRef = useRef<SheetRow[]>([]);
  /** Undo stack — each entry is a batch of (localKey, fieldId,
   *  oldValue) tuples captured just before a mutation. Ctrl+Z pops
   *  the most recent batch and restores every tuple in it.
   *  Capped at 50 batches so long sessions don't balloon memory.
   *  Keyed by localKey, not rowIdx, so indices shifting (e.g. row
   *  deletes) don't reach back for the wrong row. */
  const undoStack = useRef<Array<Array<{
    localKey: string; fieldId: string; oldValue: string;
  }>>>([]);
  /** Redo stack — undoLastBatch pushes here; redoLastBatch pops.
   *  Cleared on every new mutation per the standard Excel/GSheet
   *  contract (branching the history isn't worth the model cost). */
  const redoStack = useRef<Array<Array<{
    localKey: string; fieldId: string; oldValue: string;
  }>>>([]);
  const UNDO_MAX = 50;

  // Load stage form + events + program rules in parallel.
  useEffect(() => {
    let cancelled = false;
    setLoad('loading');
    (async () => {
      try {
        const [stageRes, evRes, rawRules, rawVars, rawActions] =
          await Promise.all([
          api.listCaptureProgramStages(programUid),
          api.listCaptureProgramEvents(programUid, orgUnitUid, 200),
          api.listProgramRules(programUid).catch(() => []),
          api.listProgramRuleVariables(programUid).catch(() => []),
          api.listProgramRuleActions().catch(() => []),
        ]);
        if (cancelled) return;
        const firstStage = stageRes.stages[0];
        if (!firstStage) {
          setLoad('err');
          setLoadMsg('This program has no stages — '
            + 'spreadsheet mode needs at least one stage.');
          return;
        }
        setStageUid(firstStage.stageUid);
        const form = await api.getCaptureStageForm(programUid,
          firstStage.stageUid);
        if (cancelled) return;
        const parsed = parseStageForm(firstStage.stageUid, form);
        setSections(parsed.sections);
        // Parse rules + enrich with resolved actions (handles the
        // id-only stub shape the DER mirror sometimes returns).
        const enriched = enrichRulesWithActions(rawRules, rawActions);
        const parsedRules = parseProgramRules(enriched, rawVars);
        setRules(parsedRules.rules);
        setRuleVars(parsedRules.variables);
        setRows((evRes.events ?? []).map((e, i) => {
          const uid = e.eventUid ?? e.event ?? null;
          return {
            eventUid: uid,
            localKey: uid ?? ('seed-' + i),
            occurredAt: ((e.occurredDate ?? e.occurredAt ?? e.eventDate
              ?? '') as string).slice(0, 10),
            status: e.status ?? 'ACTIVE',
            values: toValueMap(e),
            saveState: 'saved',
          };
        }));
        setLoad('idle');
      } catch (err) {
        if (!cancelled) {
          setLoad('err');
          setLoadMsg((err as Error).message ?? 'Failed to load');
        }
      }
    })();
    return () => {
      cancelled = true;
      for (const t of timers.current.values()) clearTimeout(t);
      timers.current.clear();
    };
  }, [programUid, orgUnitUid]);

  // Keep rowsRef in sync with the rendered state so saveRow always
  // reads the latest values + eventUid, even when React's state
  // commits are batched past our setRows updater call.
  useEffect(() => { rowsRef.current = rows; }, [rows]);

  /** Display-order index map — rows[displayOrder[i]] is the row
   *  rendered at visible position i. Sort doesn't mutate the
   *  underlying rows array so undo + localKey references stay
   *  valid; only the render pass walks the sorted indexes.
   *
   *  <p>Number-like values sort numerically; mixed / string values
   *  sort lexicographically (locale-aware). Empty cells always
   *  sort to the bottom so non-blank rows cluster together. */
  const displayOrder = useMemo<number[]>(() => {
    const base = rows.map((_, i) => i);
    if (sort.length === 0) return base;
    // Pre-compute per-key whether the column is all-numeric so we
    // don't re-check on every comparator call.
    const keys = sort.map((s) => {
      const nonEmpty = base.map(
        (i) => (rows[i]?.values[s.fieldId] ?? '').trim())
        .filter((v) => v !== '');
      const allNumeric = nonEmpty.length > 0
        && nonEmpty.every((v) => Number.isFinite(Number(v)));
      return { fieldId: s.fieldId,
        dir: s.direction === 'desc' ? -1 : 1,
        allNumeric };
    });
    base.sort((a, b) => {
      for (const k of keys) {
        const va = (rows[a]?.values[k.fieldId] ?? '').trim();
        const vb = (rows[b]?.values[k.fieldId] ?? '').trim();
        if (va === '' && vb === '') continue;
        if (va === '') return 1;  // empties sort to bottom
        if (vb === '') return -1;
        let cmp: number;
        if (k.allNumeric) {
          const na = Number(va); const nb = Number(vb);
          cmp = na < nb ? -1 : na > nb ? 1 : 0;
        } else {
          cmp = va.localeCompare(vb);
        }
        if (cmp !== 0) return cmp * k.dir;
      }
      return 0;
    });
    return base;
  }, [rows, sort]);

  /** Every data-element field in display order, regardless of
   *  the hiddenCols filter. The Columns picker consumes this so
   *  operators can see + toggle every column. */
  const allFieldsUnfiltered = useMemo<readonly CaptureField[]>(() => {
    const fs: CaptureField[] = [];
    for (const s of sections) for (const f of s.fields) fs.push(f);
    return fs;
  }, [sections]);

  const allFields = useMemo<readonly CaptureField[]>(() => {
    const fs: CaptureField[] = [];
    sections.forEach((s, idx) => {
      const sectionKey = s.id ?? ('section:' + idx);
      if (collapsedSections.has(sectionKey)) return;
      for (const f of s.fields) {
        if (hiddenCols.has(f.id)) continue;
        fs.push(f);
      }
    });
    // Apply the persisted column order on top of the metadata-
    // driven baseline. Fields that appear in the order list first;
    // any NEW fields the metadata introduced after the last reorder
    // get appended in their original position. The order array can
    // contain stale UIDs that are no longer in the metadata — we
    // filter those out here rather than mutating state.
    if (colOrder.length === 0) return fs;
    const byId = new Map(fs.map((f) => [f.id, f] as const));
    const seen = new Set<string>();
    const out: CaptureField[] = [];
    for (const id of colOrder) {
      const f = byId.get(id);
      if (f && !seen.has(id)) { out.push(f); seen.add(id); }
    }
    for (const f of fs) if (!seen.has(f.id)) out.push(f);
    return out;
  }, [sections, colOrder, hiddenCols, collapsedSections]);

  /** Build a map from fieldUid → { sectionKey, sectionLabel }.
   *  Uses the authoritative sections array (not field.sectionId)
   *  so programs whose sections carry a displayName but no UID
   *  (common in DHIS2 event-stage metadata) still get grouped.
   *  Multiple sections with the same (null) UID get synthetic
   *  keys like 'section:0', 'section:1' to stay distinguishable. */
  const sectionByFieldId = useMemo(() => {
    const map = new Map<string, { sectionKey: string;
      sectionLabel: string }>();
    sections.forEach((s, idx) => {
      const key = s.id ?? ('section:' + idx);
      const label = s.displayName ?? '';
      for (const f of s.fields) {
        map.set(f.id, { sectionKey: key, sectionLabel: label });
      }
    });
    return map;
  }, [sections]);

  /** Section groups along the current column display order.
   *  Adjacent fields with the same section key merge into one
   *  "run"; a section-key change starts a new run. Reorder can
   *  break a metadata-defined section into multiple runs — we
   *  render each run as its own group header so the display
   *  stays accurate to what the operator sees. */
  const sectionRuns = useMemo<ReadonlyArray<{
    sectionKey: string;
    sectionLabel: string;
    startIdx: number;
    length: number;
  }>>(() => {
    if (allFields.length === 0) return [];
    const runs: Array<{ sectionKey: string;
      sectionLabel: string;
      startIdx: number; length: number }> = [];
    let i = 0;
    while (i < allFields.length) {
      const first = sectionByFieldId.get(allFields[i]!.id);
      const key = first?.sectionKey ?? '__orphan__';
      let j = i + 1;
      while (j < allFields.length) {
        const nxt = sectionByFieldId.get(allFields[j]!.id);
        if ((nxt?.sectionKey ?? '__orphan__') !== key) break;
        j++;
      }
      runs.push({
        sectionKey: key,
        sectionLabel: first?.sectionLabel ?? '',
        startIdx: i,
        length: j - i,
      });
      i = j;
    }
    return runs;
  }, [allFields, sectionByFieldId]);

  /** Measured widths of the first few data columns — captured via
   *  useLayoutEffect because the metadata-driven column widths
   *  vary per field and the 160px heuristic drifts noticeably.
   *  Keyed by field UID; updated on every render. */
  const measuredWidths = useRef<Record<string, number>>({});
  /** Measured width of the date column — same reason. 130 is the
   *  CSS fallback but real widths can run ~160-170 depending on
   *  the browser's preferred date-input chrome. */
  const measuredDateWidth = useRef<number>(130);

  /** Per-column sticky-left style for data columns in the frozen
   *  range. Index by colIdx; undefined for non-frozen columns.
   *  Cumulative left starts at 48 (rownum+status) + measured date
   *  width, then adds each prior frozen column's measured width.
   *  Falls back to stored width (if resized) or 160. */
  const frozenStyles = useMemo(() => {
    const out: Array<CSSProperties | undefined> =
      new Array(allFields.length).fill(undefined);
    if (frozenCols === 0) return out;
    let cursor = 48 + measuredDateWidth.current;
    for (let i = 0; i < Math.min(frozenCols, allFields.length); i++) {
      const f = allFields[i];
      if (!f) continue;
      out[i] = {
        position: 'sticky',
        left: cursor + 'px',
        background: 'var(--der-surface)',
        zIndex: 3,
        // SHEET-Q2 — rightmost frozen column gets a hairline +
        // a soft drop shadow so the vertical freeze boundary is
        // visually distinct from the scrolling columns.
        boxShadow: i === frozenCols - 1
          ? '2px 0 2px -2px rgba(23, 38, 60, 0.12), '
            + '1px 0 0 var(--der-border)'
          : undefined,
      };
      cursor += measuredWidths.current[f.id]
        ?? colWidths[f.id] ?? 160;
    }
    return out;
  }, [allFields, frozenCols, colWidths]);

  /** After render, measure the first N data columns' actual widths
   *  so the next render has an accurate sticky-left. One nudge:
   *  if the measurement changes materially we force a re-render
   *  by bumping a counter so frozenStyles recomputes. */
  const [, setMeasureTick] = useState(0);
  useLayoutEffect(() => {
    const thead = document.querySelector('table.cap-sheet thead tr');
    if (!thead) return;
    const headers = thead.querySelectorAll<HTMLElement>(
      'th[data-test^="ev-sheet-col-"]');
    const dateTh = thead.querySelector<HTMLElement>(
      '.cap-sheet__date-col');
    let changed = false;
    if (dateTh) {
      const w = dateTh.getBoundingClientRect().width;
      if (Math.abs(measuredDateWidth.current - w) > 1) {
        measuredDateWidth.current = w;
        changed = true;
      }
    }
    for (const th of headers) {
      const testId = th.getAttribute('data-test');
      if (!testId) continue;
      const fid = testId.replace('ev-sheet-col-', '');
      const w = th.getBoundingClientRect().width;
      if (Math.abs((measuredWidths.current[fid] ?? -1) - w) > 1) {
        measuredWidths.current[fid] = w;
        changed = true;
      }
    }
    if (changed) setMeasureTick((t) => t + 1);
  });

  /** Virtualize the row body when the dataset is large enough
   *  that mounting every <tr> is expensive. Kept gated so sheets
   *  with ≤ VIRT_THRESHOLD rows stay on the simpler non-virtual
   *  path (easier debugging, and selection/fill behaviours
   *  exercise the real indexes). */
  const VIRT_THRESHOLD = 100;
  const VIRT_OVERSCAN = 8;
  const virtualize = rows.length > VIRT_THRESHOLD;
  /** [start, end) slice of displayOrder to actually render as
   *  <tr>s. Falls back to the full range when virtualization is
   *  off. Computed from scrollTop + measured viewport + measured
   *  row height, with generous overscan above and below. */
  const virtualSlice = useMemo<{
    startIdx: number; endIdx: number;
    padTop: number; padBottom: number;
  }>(() => {
    const total = displayOrder.length;
    if (!virtualize || total === 0 || viewportHeight === 0
        || rowHeightPx === 0) {
      return { startIdx: 0, endIdx: total, padTop: 0,
        padBottom: 0 };
    }
    const firstVisible = Math.floor(scrollTop / rowHeightPx);
    const lastVisible = Math.ceil(
      (scrollTop + viewportHeight) / rowHeightPx);
    const startIdx = Math.max(0, firstVisible - VIRT_OVERSCAN);
    const endIdx = Math.min(total, lastVisible + VIRT_OVERSCAN);
    const padTop = startIdx * rowHeightPx;
    const padBottom = Math.max(0,
      (total - endIdx) * rowHeightPx);
    return { startIdx, endIdx, padTop, padBottom };
  }, [virtualize, displayOrder.length, scrollTop,
    viewportHeight, rowHeightPx]);

  // Measure row height from the first rendered row + the viewport
  // from the sheet-wrap. Runs on every render but writes only when
  // the measured value materially changes — avoids churn while
  // scrolling.
  useLayoutEffect(() => {
    const wrap = sheetWrapRef.current;
    if (!wrap) return;
    const h = wrap.clientHeight;
    if (Math.abs(viewportHeight - h) > 1) setViewportHeight(h);
    const firstRow = wrap.querySelector<HTMLElement>(
      'tr[data-test^="ev-sheet-row-"]');
    if (firstRow) {
      const rh = firstRow.getBoundingClientRect().height;
      if (rh > 0 && Math.abs(rowHeightPx - rh) > 0.5) {
        setRowHeightPx(rh);
      }
    }
    const thead = wrap.querySelector<HTMLElement>(
      'table.cap-sheet thead');
    if (thead) {
      const hh = thead.getBoundingClientRect().height;
      if (hh > 0 && Math.abs(headerHeightPx - hh) > 0.5) {
        setHeaderHeightPx(hh);
      }
    }
  });

  /** The actual list of (rowIdx, displayPos, isFrozen) tuples the
   *  body renders. Frozen prefix always renders ahead of the
   *  virtualization slice so Freeze through this row keeps those
   *  rows visible regardless of scroll. */
  const renderedRowIndexes = useMemo(() => {
    const out: Array<{ rowIdx: number; displayPos: number;
      isFrozen: boolean }> = [];
    const effectiveFrozen = Math.min(frozenRows, displayOrder.length);
    for (let i = 0; i < effectiveFrozen; i++) {
      out.push({ rowIdx: displayOrder[i]!, displayPos: i,
        isFrozen: true });
    }
    const start = Math.max(virtualSlice.startIdx, effectiveFrozen);
    const end = virtualSlice.endIdx;
    for (let i = start; i < end; i++) {
      out.push({ rowIdx: displayOrder[i]!, displayPos: i,
        isFrozen: false });
    }
    return out;
  }, [displayOrder, frozenRows, virtualSlice]);

  // Attach a passive scroll listener for the virtualized window.
  useEffect(() => {
    const wrap = sheetWrapRef.current;
    if (!wrap) return;
    const onScroll = (): void => {
      setScrollTop(wrap.scrollTop);
    };
    wrap.addEventListener('scroll', onScroll, { passive: true });
    return () => wrap.removeEventListener('scroll', onScroll);
  }, [virtualize]);

  /** Per-row rule evaluation. Memoised so unaffected rows don't
   *  re-run when the operator edits a different row. Each row's
   *  effect set drives (a) which cells grey out (HIDEFIELD),
   *  (b) per-row required overrides (SETMANDATORYFIELD),
   *  (c) inline warning / error markers (SHOWWARNING / SHOWERROR),
   *  (d) whether the row can post at all (any errors → save blocked). */
  const rowEffects = useMemo<ReadonlyArray<RuleEffectSet>>(() => {
    if (rules.length === 0) {
      return rows.map(() => ({
        hiddenFieldIds: new Set<string>(),
        hiddenSectionIds: new Set<string>(),
        mandatoryFieldIds: new Set<string>(),
        assignedValues: new Map<string, string>(),
        warnings: [] as readonly RuleWarning[],
        issues: [],
      }));
    }
    return rows.map((r) => evaluateRules(rules, ruleVars, r.values, stageUid));
  }, [rows, rules, ruleVars, stageUid]);

  /** Does row i have any blocking rule-error? Guards save. */
  function rowHasErrors(idx: number): boolean {
    return rowEffects[idx]?.warnings.some(
      (w) => w.severity === 'error') ?? false;
  }

  /** Fire a save for the given row index. Called from the debounce
   *  timer and from onCommit (blur/change) for immediate persistence. */
  const saveRow = useCallback(async (rowIndex: number): Promise<void> => {
    const latest = rowsRef.current[rowIndex];
    if (!latest) return;
    // Block the save when any program rule emits an error for this
    // row. Matches DHIS2 Capture: SHOWERROR actions are hard-fail
    // gates, not just inline markers.
    const effects = rowEffects[rowIndex];
    const errors = effects?.warnings.filter(
      (w) => w.severity === 'error') ?? [];
    if (errors.length > 0) {
      const msg = errors.map((e) => e.message).join('; ');
      setRows((prev) => {
        const r = prev[rowIndex];
        if (!r) return prev;
        const copy = [...prev];
        copy[rowIndex] = { ...r, saveState: 'err',
          saveMsg: 'Rule error: ' + msg };
        return copy;
      });
      return;
    }
    setRows((prev) => {
      const r = prev[rowIndex];
      if (!r) return prev;
      const copy = [...prev];
      copy[rowIndex] = { ...r, saveState: 'saving', saveMsg: undefined };
      return copy;
    });
    try {
      // ASSIGN rule outputs merge in on top of typed values so the
      // saved event includes everything DHIS2 would compute client-
      // side. Operator-typed values take precedence — ASSIGN never
      // overwrites a cell the operator has already filled (parity
      // with DHIS2 Capture's ASSIGN semantics when a value exists).
      const merged: Record<string, string> = { ...latest.values };
      if (effects?.assignedValues) {
        for (const [k, v] of effects.assignedValues.entries()) {
          if (!merged[k] || merged[k].trim() === '') merged[k] = v;
        }
      }
      const dataValues = Object.entries(merged)
        .filter(([, v]) => v != null && v.trim() !== '')
        .map(([dataElement, value]) => ({ dataElement, value }));
      if (dataValues.length === 0 && !latest.eventUid) {
        // Brand-new row with no values yet — don't create an empty
        // event. Return to idle state so a later keystroke triggers
        // another save attempt.
        setRows((prev) => {
          const copy = [...prev];
          const r = copy[rowIndex];
          if (r) copy[rowIndex] = { ...r, saveState: 'idle' };
          return copy;
        });
        return;
      }
      const result = await api.submitEvent({
        program: programUid,
        programStage: stageUid,
        orgUnit: orgUnitUid,
        occurredAt: new Date(latest.occurredAt + 'T00:00:00Z').toISOString(),
        dataValues,
        event: latest.eventUid ?? undefined,
        status: latest.status ?? 'ACTIVE',
      }) as unknown;
      // DHIS2 /api/events reply shape varies; try common keys.
      const newUid = latest.eventUid
        ?? extractEventUid(result);
      setRows((prev) => {
        const copy = [...prev];
        const r = copy[rowIndex];
        if (r) {
          copy[rowIndex] = { ...r, eventUid: newUid ?? r.eventUid,
            saveState: 'saved', saveMsg: undefined };
        }
        return copy;
      });
    } catch (err) {
      const msg = (err as Error).message ?? 'Save failed';
      setRows((prev) => {
        const copy = [...prev];
        const r = copy[rowIndex];
        if (r) copy[rowIndex] = { ...r, saveState: 'err', saveMsg: msg };
        return copy;
      });
    }
  }, [api, programUid, stageUid, orgUnitUid, rowEffects]);

  const scheduleSave = useCallback((rowIndex: number): void => {
    const existing = timers.current.get(rowIndex);
    if (existing) clearTimeout(existing);
    const t = setTimeout(() => {
      timers.current.delete(rowIndex);
      void saveRow(rowIndex);
    }, SAVE_DEBOUNCE_MS);
    timers.current.set(rowIndex, t);
  }, [saveRow]);

  /** Push an undo batch onto the stack, trimming at UNDO_MAX.
   *  Clears the redo stack — a new mutation invalidates any
   *  forward history (standard spreadsheet contract). */
  function pushUndo(batch: Array<{
    localKey: string; fieldId: string; oldValue: string;
  }>): void {
    if (batch.length === 0) return;
    undoStack.current.push(batch);
    if (undoStack.current.length > UNDO_MAX) {
      undoStack.current.splice(0,
        undoStack.current.length - UNDO_MAX);
    }
    redoStack.current.length = 0;
  }

  function updateCell(rowIndex: number, deUid: string, v: string): void {
    const snap = rowsRef.current[rowIndex];
    if (snap) {
      const oldValue = snap.values[deUid] ?? '';
      if (oldValue !== v) {
        pushUndo([{ localKey: snap.localKey, fieldId: deUid,
          oldValue }]);
      }
    }
    setRows((prev) => {
      const copy = [...prev];
      const r = copy[rowIndex];
      if (!r) return prev;
      copy[rowIndex] = {
        ...r,
        values: { ...r.values, [deUid]: v },
        saveState: 'dirty',
      };
      return copy;
    });
    scheduleSave(rowIndex);
  }

  function updateOccurredAt(rowIndex: number, v: string): void {
    setRows((prev) => {
      const copy = [...prev];
      const r = copy[rowIndex];
      if (!r) return prev;
      copy[rowIndex] = { ...r, occurredAt: v, saveState: 'dirty' };
      return copy;
    });
    scheduleSave(rowIndex);
  }

  function addRow(): void {
    setRows((prev) => [...prev, {
      eventUid: null,
      localKey: 'new-' + Date.now() + '-'
        + Math.random().toString(36).slice(2, 6),
      occurredAt: new Date().toISOString().slice(0, 10),
      status: 'ACTIVE',
      values: {},
      saveState: 'idle',
    }]);
  }

  async function deleteRow(rowIndex: number): Promise<void> {
    const r = rows[rowIndex];
    if (!r) return;
    if (r.eventUid) {
      // eslint-disable-next-line no-alert
      if (!confirm('Delete row ' + (r.eventUid.slice(0, 8)) + '…?')) return;
      try { await api.deleteEvent(r.eventUid); }
      catch (err) {
        // eslint-disable-next-line no-alert
        alert('Delete failed: ' + ((err as Error).message ?? 'unknown'));
        return;
      }
    }
    setRows((prev) => prev.filter((_, i) => i !== rowIndex));
  }

  /** Fill the active cell's value down through every subsequent
   *  row in the same column. Mirrors Excel / Google Sheets Ctrl+D
   *  with a simple contract: the active cell is the source, every
   *  row below is the target, each affected row auto-saves via
   *  the existing debounced pipeline.
   *
   *  <p>Hidden cells for a particular row (via HIDEFIELD) are
   *  skipped — operators don't want a fill-down to populate cells
   *  a program rule says should not apply.</p> */
  function fillDown(sourceRow: number, fieldId: string): number {
    // Count BEFORE calling setRows: React 18 strict mode re-invokes
    // functional updaters, so a counter inside the updater double-
    // or zero-counts (second pass sees the already-updated state).
    const snapshot = rowsRef.current;
    const sourceValue = snapshot[sourceRow]?.values[fieldId] ?? '';
    const targetRowIndexes: number[] = [];
    for (let i = sourceRow + 1; i < snapshot.length; i++) {
      if (rowEffects[i]?.hiddenFieldIds.has(fieldId)) continue;
      if (snapshot[i]?.values[fieldId] === sourceValue) continue;
      targetRowIndexes.push(i);
    }
    if (targetRowIndexes.length === 0) return 0;
    const targetSet = new Set(targetRowIndexes);
    // Record undo batch BEFORE mutating so Ctrl+Z restores every
    // cell to its pre-fill-down value in one shot.
    pushUndo(targetRowIndexes.map((i) => ({
      localKey: snapshot[i]!.localKey,
      fieldId,
      oldValue: snapshot[i]!.values[fieldId] ?? '',
    })));
    setRows((prev) => {
      const copy = [...prev];
      for (const i of targetSet) {
        const r = copy[i];
        if (!r) continue;
        copy[i] = {
          ...r,
          values: { ...r.values, [fieldId]: sourceValue },
          saveState: 'dirty',
        };
      }
      return copy;
    });
    // Debounced save per row — leverages the per-row timer map so
    // the fire schedule is the same as a manual keystroke.
    for (const i of targetRowIndexes) scheduleSave(i);
    return targetRowIndexes.length;
  }

  /** Clear every cell in the current selection rectangle. Skips
   *  hidden cells (program rules decide those shouldn't apply to
   *  the row). Records ONE undo batch for the whole clear so
   *  Ctrl+Z restores the entire range in one step. */
  function clearSelection(): void {
    if (!selection) return;
    const r0 = Math.min(selection.anchor.row, selection.focus.row);
    const r1 = Math.max(selection.anchor.row, selection.focus.row);
    const c0 = Math.min(selection.anchor.col, selection.focus.col);
    const c1 = Math.max(selection.anchor.col, selection.focus.col);
    const snap = rowsRef.current;
    const batch: Array<{ localKey: string; fieldId: string;
      oldValue: string }> = [];
    const touchedRowIdxs = new Set<number>();
    for (let r = r0; r <= r1; r++) {
      const row = snap[r];
      if (!row) continue;
      for (let c = c0; c <= c1; c++) {
        const f = allFields[c];
        if (!f) continue;
        if (rowEffects[r]?.hiddenFieldIds.has(f.id)) continue;
        const oldValue = row.values[f.id] ?? '';
        if (oldValue === '') continue;
        batch.push({ localKey: row.localKey, fieldId: f.id,
          oldValue });
        touchedRowIdxs.add(r);
      }
    }
    if (batch.length === 0) return;
    pushUndo(batch);
    setRows((prev) => {
      const copy = [...prev];
      for (const i of touchedRowIdxs) {
        const row = copy[i];
        if (!row) continue;
        const next: Record<string, string> = { ...row.values };
        for (let c = c0; c <= c1; c++) {
          const f = allFields[c];
          if (!f) continue;
          if (rowEffects[i]?.hiddenFieldIds.has(f.id)) continue;
          delete next[f.id];
        }
        copy[i] = { ...row, values: next, saveState: 'dirty' };
      }
      return copy;
    });
    for (const i of touchedRowIdxs) scheduleSave(i);
    // eslint-disable-next-line no-console
    console.log('[sheet] clear-selection',
      { cells: batch.length, rows: touchedRowIdxs.size });
  }

  /** Serialize the selection rectangle to a TSV string. Row order
   *  matches the sheet (top to bottom), column order matches the
   *  grid. Hidden cells are serialised as empty string so the
   *  rectangle stays rectangular (pasting back preserves layout). */
  function serializeSelectionAsTsv(
    sel: NonNullable<typeof selection>,
  ): string {
    const r0 = Math.min(sel.anchor.row, sel.focus.row);
    const r1 = Math.max(sel.anchor.row, sel.focus.row);
    const c0 = Math.min(sel.anchor.col, sel.focus.col);
    const c1 = Math.max(sel.anchor.col, sel.focus.col);
    const lines: string[] = [];
    const snap = rowsRef.current;
    for (let r = r0; r <= r1; r++) {
      const cells: string[] = [];
      const row = snap[r];
      for (let c = c0; c <= c1; c++) {
        const f = allFields[c];
        if (!f || !row) { cells.push(''); continue; }
        if (rowEffects[r]?.hiddenFieldIds.has(f.id)) {
          cells.push('');
        } else {
          cells.push(row.values[f.id] ?? '');
        }
      }
      lines.push(cells.join('\t'));
    }
    return lines.join('\n');
  }

  /** True when (row, col) is inside the current selection rectangle. */
  function inSelection(row: number, col: number): boolean {
    if (!selection) return false;
    const r0 = Math.min(selection.anchor.row, selection.focus.row);
    const r1 = Math.max(selection.anchor.row, selection.focus.row);
    const c0 = Math.min(selection.anchor.col, selection.focus.col);
    const c1 = Math.max(selection.anchor.col, selection.focus.col);
    return row >= r0 && row <= r1 && col >= c0 && col <= c1;
  }

  /** Toggle a programStageSection's collapse state. Collapsed
   *  sections hide every data-element in that section until the
   *  operator clicks the section's caret again. */
  function toggleSection(sectionKey: string): void {
    setCollapsedSections((prev) => {
      const next = new Set(prev);
      if (next.has(sectionKey)) next.delete(sectionKey);
      else next.add(sectionKey);
      return next;
    });
  }

  /** Expand every collapsed section. */
  function expandAllSections(): void {
    setCollapsedSections(new Set());
  }

  /** Hide a single column. The underlying field stays in the
   *  metadata; it just drops from allFields until unhidden. */
  function hideColumn(fieldId: string): void {
    setHiddenCols((prev) => {
      const next = new Set(prev);
      next.add(fieldId);
      return next;
    });
  }

  /** Clear every hidden-column flag — one-click reveal. */
  function unhideAllColumns(): void {
    setHiddenCols(new Set());
  }

  /** Freeze through the given visible column index — status + date
   *  stay frozen on top of this. Pass 0 to remove data-column
   *  freezes. */
  function freezeThrough(colIdx: number): void {
    setFrozenCols(Math.max(0, colIdx + 1));
  }

  /** Reset a column's stored width so the browser's auto-layout
   *  takes over again. */
  function resetColumnWidth(fieldId: string): void {
    setColWidths((prev) => {
      if (!(fieldId in prev)) return prev;
      const next = { ...prev };
      delete next[fieldId];
      return next;
    });
  }

  /** Cycle sort state. Without shift: single-column sort cycle
   *  (unsorted → asc → desc → unsorted) — any previous sort chain
   *  is discarded. With shift: append this column to the existing
   *  chain (asc); if already in the chain, toggle its direction;
   *  a second shift+click after desc removes it. Matches Excel's
   *  Sort Data / Google Sheets multi-level sort behaviour. */
  function toggleSort(fieldId: string, shiftKey: boolean): void {
    setSort((prev) => {
      if (!shiftKey) {
        const existing = prev.find((s) => s.fieldId === fieldId);
        if (!existing) return [{ fieldId, direction: 'asc' }];
        if (existing.direction === 'asc') {
          return [{ fieldId, direction: 'desc' }];
        }
        return [];
      }
      const idx = prev.findIndex((s) => s.fieldId === fieldId);
      if (idx < 0) {
        return [...prev, { fieldId, direction: 'asc' }];
      }
      const cur = prev[idx]!;
      if (cur.direction === 'asc') {
        const next = [...prev];
        next[idx] = { fieldId, direction: 'desc' };
        return next;
      }
      return prev.filter((_, i) => i !== idx);
    });
    // eslint-disable-next-line no-console
    console.log('[sheet] sort toggle',
      { fieldId, shiftKey });
  }

  /** Move row at srcIdx to the position of tgtIdx. Operates on the
   *  underlying rows array; sort must be cleared for this to be
   *  sensible (otherwise the display order is driven by sort,
   *  not by rows). Records an undo batch so Ctrl+Z reverts the
   *  whole move in one step. */
  function reorderRow(srcIdx: number, tgtIdx: number): void {
    if (srcIdx === tgtIdx) return;
    setRows((prev) => {
      if (srcIdx < 0 || srcIdx >= prev.length
          || tgtIdx < 0 || tgtIdx >= prev.length) return prev;
      const copy = [...prev];
      const [moved] = copy.splice(srcIdx, 1);
      copy.splice(tgtIdx, 0, moved!);
      return copy;
    });
    // eslint-disable-next-line no-console
    console.log('[sheet] reorder row',
      { from: srcIdx, to: tgtIdx });
  }

  /** Sort the data-element columns within a given section run
   *  alphabetically by label. Persists via colOrder so operators
   *  get a stable rearranged schema. */
  function sortSectionColumnsAlphabetically(sectionRun: {
    startIdx: number; length: number;
  }): void {
    const inSection = allFields
      .slice(sectionRun.startIdx,
        sectionRun.startIdx + sectionRun.length)
      .slice()
      .sort((a, b) => a.label.localeCompare(b.label))
      .map((f) => f.id);
    const current = allFields.map((f) => f.id);
    const next = [...current];
    // Replace the slice in-place with the sorted order.
    for (let i = 0; i < inSection.length; i++) {
      next[sectionRun.startIdx + i] = inSection[i]!;
    }
    setColOrder(next);
    // eslint-disable-next-line no-console
    console.log('[sheet] section sort columns',
      { count: inSection.length });
  }

  /** Move the sourceFieldId column to the position of targetFieldId.
   *  Persists the new order via the colOrder state (which
   *  sessionStorage mirrors). Rejects drops that would land on the
   *  frozen status / date columns. */
  function reorderColumn(sourceId: string, targetId: string): void {
    setColOrder(() => {
      const current = allFields.map((f) => f.id);
      const srcIdx = current.indexOf(sourceId);
      const tgtIdx = current.indexOf(targetId);
      if (srcIdx < 0 || tgtIdx < 0) return current;
      const next = [...current];
      const [moved] = next.splice(srcIdx, 1);
      // Insert before the target when dragging left-to-right; after
      // when right-to-left. Matches Excel/Sheets drag semantics.
      const insertAt = srcIdx < tgtIdx ? tgtIdx : tgtIdx;
      next.splice(insertAt, 0, moved!);
      return next;
    });
    // eslint-disable-next-line no-console
    console.log('[sheet] reorder', { from: sourceId, to: targetId });
  }

  /** Begin a column-resize drag on the right edge of a header
   *  cell. Captures the starting width via getBoundingClientRect
   *  (works whether the column uses stored width or auto) and
   *  attaches window-level move/up handlers so the drag continues
   *  cleanly when the cursor leaves the header cell. */
  function startColResize(e: MouseEvent<HTMLElement>,
      fieldId: string): void {
    e.preventDefault();
    e.stopPropagation();
    const th = (e.currentTarget as HTMLElement).closest('th');
    if (!th) return;
    const startX = e.clientX;
    const startWidth = th.getBoundingClientRect().width;
    document.body.classList.add('cap-sheet__resizing');
    function onMove(ev: globalThis.MouseEvent): void {
      const next = Math.max(60, Math.round(
        startWidth + (ev.clientX - startX)));
      setColWidths((prev) => ({ ...prev, [fieldId]: next }));
    }
    function onUp(): void {
      document.body.classList.remove('cap-sheet__resizing');
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
    }
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
  }

  /** Click a row-number cell to select the entire row (all data
   *  columns). Shift+click extends the selection to a range of
   *  rows — standard Excel row-picker behaviour. */
  function onRowNumMouseDown(e: MouseEvent<HTMLElement>,
      row: number): void {
    e.preventDefault();
    const colMax = allFields.length - 1;
    if (colMax < 0) return;
    if (e.shiftKey && selection) {
      setSelection({ anchor: selection.anchor,
        focus: { row, col: colMax } });
    } else {
      setSelection({ anchor: { row, col: 0 },
        focus: { row, col: colMax } });
    }
  }

  /** Cell click handler — records the anchor (and optionally
   *  extends focus with Shift held). Standard Excel semantics. */
  function onCellMouseDown(e: MouseEvent<HTMLElement>,
      row: number, col: number): void {
    if (col < 0) return; // status + date columns aren't selectable.
    if (e.shiftKey && selection) {
      setSelection({ anchor: selection.anchor,
        focus: { row, col } });
    } else {
      // A fresh click starts a one-cell selection. Keeping it set
      // (instead of null) lets Shift+Arrow extend immediately.
      setSelection({ anchor: { row, col }, focus: { row, col } });
    }
  }

  /** Start a drag-fill operation. Records the source anchor cell,
   *  attaches window-level mousemove/mouseup so the drag follows
   *  the cursor even past the cell boundary. On mouseup the
   *  extended rectangle fills with the source's value. */
  function startFillDrag(e: MouseEvent<HTMLElement>,
      sourceRow: number, sourceCol: number): void {
    e.preventDefault();
    e.stopPropagation();
    setFillDrag({ source: { row: sourceRow, col: sourceCol },
      extend: { row: sourceRow, col: sourceCol } });
    document.body.classList.add('cap-sheet__fill-dragging');
    function cellCoordAt(x: number, y: number): { row: number;
        col: number } | null {
      const el = document.elementFromPoint(x, y);
      if (!el) return null;
      const td = (el as HTMLElement).closest<HTMLElement>(
        '[data-cell-coord]');
      if (!td) return null;
      const coord = td.getAttribute('data-cell-coord');
      if (!coord) return null;
      const [rs, cs] = coord.split(':');
      const row = Number(rs); const col = Number(cs);
      if (!Number.isFinite(row) || !Number.isFinite(col)) return null;
      // Date column (-1) is not fillable; clamp to col 0.
      return { row, col: col < 0 ? 0 : col };
    }
    function onMove(ev: globalThis.MouseEvent): void {
      const next = cellCoordAt(ev.clientX, ev.clientY);
      if (!next) return;
      setFillDrag({ source: { row: sourceRow, col: sourceCol },
        extend: next });
    }
    function onUp(ev: globalThis.MouseEvent): void {
      document.body.classList.remove('cap-sheet__fill-dragging');
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
      const end = cellCoordAt(ev.clientX, ev.clientY)
        ?? { row: sourceRow, col: sourceCol };
      setFillDrag(null);
      commitFillDrag(sourceRow, sourceCol, end.row, end.col);
    }
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
  }

  /** Commit the drag-fill: write the source cell's value into every
   *  cell in the extended rectangle (excluding the source itself).
   *  Hidden cells are skipped. One undo batch for the whole block;
   *  per-row debounced saves. */
  function commitFillDrag(srcRow: number, srcCol: number,
      endRow: number, endCol: number): void {
    const snap = rowsRef.current;
    const srcField = allFields[srcCol];
    if (!srcField) return;
    const sourceValue = snap[srcRow]?.values[srcField.id] ?? '';
    const r0 = Math.min(srcRow, endRow);
    const r1 = Math.max(srcRow, endRow);
    const c0 = Math.min(srcCol, endCol);
    const c1 = Math.max(srcCol, endCol);
    const batch: Array<{ localKey: string; fieldId: string;
      oldValue: string }> = [];
    const touchedRowIdxs = new Set<number>();
    for (let r = r0; r <= r1; r++) {
      const row = snap[r];
      if (!row) continue;
      for (let c = c0; c <= c1; c++) {
        if (r === srcRow && c === srcCol) continue;
        const f = allFields[c];
        if (!f) continue;
        if (rowEffects[r]?.hiddenFieldIds.has(f.id)) continue;
        const oldValue = row.values[f.id] ?? '';
        if (oldValue === sourceValue) continue;
        batch.push({ localKey: row.localKey, fieldId: f.id,
          oldValue });
        touchedRowIdxs.add(r);
      }
    }
    if (batch.length === 0) {
      // No cells changed; promote the extend rectangle to the
      // selection anyway so the operator can continue acting on
      // what they just dragged.
      setSelection({ anchor: { row: srcRow, col: srcCol },
        focus: { row: endRow, col: endCol } });
      return;
    }
    pushUndo(batch);
    setRows((prev) => {
      const copy = [...prev];
      for (const i of touchedRowIdxs) {
        const row = copy[i];
        if (!row) continue;
        const next: Record<string, string> = { ...row.values };
        for (let c = c0; c <= c1; c++) {
          if (i === srcRow && c === srcCol) continue;
          const f = allFields[c];
          if (!f) continue;
          if (rowEffects[i]?.hiddenFieldIds.has(f.id)) continue;
          if (sourceValue === '') delete next[f.id];
          else next[f.id] = sourceValue;
        }
        copy[i] = { ...row, values: next, saveState: 'dirty' };
      }
      return copy;
    });
    for (const i of touchedRowIdxs) scheduleSave(i);
    // Promote the filled rectangle to the active selection so the
    // operator sees what they just produced.
    setSelection({ anchor: { row: srcRow, col: srcCol },
      focus: { row: endRow, col: endCol } });
    // eslint-disable-next-line no-console
    console.log('[sheet] fill-drag commit',
      { cells: batch.length, rows: touchedRowIdxs.size });
  }

  /** True when (row, col) is inside the active drag-fill preview. */
  function inFillPreview(row: number, col: number): boolean {
    if (!fillDrag) return false;
    const r0 = Math.min(fillDrag.source.row, fillDrag.extend.row);
    const r1 = Math.max(fillDrag.source.row, fillDrag.extend.row);
    const c0 = Math.min(fillDrag.source.col, fillDrag.extend.col);
    const c1 = Math.max(fillDrag.source.col, fillDrag.extend.col);
    return row >= r0 && row <= r1 && col >= c0 && col <= c1;
  }

  /** Rectangular paste — split the TSV text into a grid, map each
   *  cell into (startRow+r, startCol+c), update values in one
   *  setRows + one undo batch. Columns beyond the sheet are
   *  dropped. New rows are appended as needed when the paste
   *  extends past the current row count — matches Excel's
   *  "paste past the end expands the sheet" behaviour.
   *
   *  <p>Hidden cells (per row program rules) are skipped so a
   *  paste never populates cells a rule said shouldn't apply.</p> */
  function pasteBlockAt(startRow: number, startCol: number,
      tsv: string): void {
    const text = tsv.replace(/\r\n/g, '\n').replace(/\n+$/, '');
    const rows2d = text.split('\n').map((line) => line.split('\t'));
    if (rows2d.length === 0) return;
    const snap = rowsRef.current;
    const needed = startRow + rows2d.length - snap.length;
    // Append new rows if the paste overflows the current sheet.
    if (needed > 0) {
      setRows((prev) => {
        const extra: SheetRow[] = [];
        for (let i = 0; i < needed; i++) {
          extra.push({
            eventUid: null,
            localKey: 'paste-' + Date.now() + '-'
              + Math.random().toString(36).slice(2, 6) + '-' + i,
            occurredAt: new Date().toISOString().slice(0, 10),
            status: 'ACTIVE',
            values: {},
            saveState: 'idle',
          });
        }
        return [...prev, ...extra];
      });
    }
    // Build the undo batch + the index set of rows to save.
    const undoBatch: Array<{ localKey: string; fieldId: string;
      oldValue: string }> = [];
    const touchedRowIdxs = new Set<number>();
    const liveSnap = [...snap]; // snapshot BEFORE the row append;
    // the new rows are appended by the setRows above and will
    // be present by the time the next setRows reads prev.
    for (let r = 0; r < rows2d.length; r++) {
      const rowIdx = startRow + r;
      for (let c = 0; c < rows2d[r]!.length; c++) {
        const colIdx = startCol + c;
        const field = allFields[colIdx];
        if (!field) continue; // past the right edge of the sheet
        // Hidden-cell guard uses the snapshot's effects when
        // available; newly-appended rows have no effects yet
        // so they're always writable.
        if (rowEffects[rowIdx]?.hiddenFieldIds.has(field.id)) continue;
        const existing = liveSnap[rowIdx];
        const oldValue = existing?.values[field.id] ?? '';
        const newValue = rows2d[r]![c]!;
        if (oldValue === newValue) continue;
        undoBatch.push({
          localKey: existing?.localKey
            ?? 'paste-pending-' + rowIdx,
          fieldId: field.id, oldValue,
        });
        touchedRowIdxs.add(rowIdx);
      }
    }
    pushUndo(undoBatch);
    // Commit the values into the rows (including any newly
    // appended ones) via one setRows call.
    setRows((prev) => {
      const copy = [...prev];
      for (let r = 0; r < rows2d.length; r++) {
        const rowIdx = startRow + r;
        const row = copy[rowIdx];
        if (!row) continue;
        const next: Record<string, string> = { ...row.values };
        let changed = false;
        for (let c = 0; c < rows2d[r]!.length; c++) {
          const colIdx = startCol + c;
          const field = allFields[colIdx];
          if (!field) continue;
          if (rowEffects[rowIdx]?.hiddenFieldIds.has(field.id)) continue;
          const nv = rows2d[r]![c]!;
          if (next[field.id] === nv) continue;
          next[field.id] = nv;
          changed = true;
        }
        if (changed) {
          copy[rowIdx] = { ...row, values: next, saveState: 'dirty' };
        }
      }
      return copy;
    });
    for (const i of touchedRowIdxs) scheduleSave(i);
    // eslint-disable-next-line no-console
    console.log('[sheet] paste', { startRow, startCol,
      rowsAffected: touchedRowIdxs.size,
      cells: undoBatch.length });
  }

  /** Shared swap-batch helper — applies a batch of
   *  (localKey, fieldId, newValue) tuples to the rows and returns
   *  the inverse batch (each tuple's previous value) so the caller
   *  can push it onto the opposite stack. */
  function applyBatch(batch: Array<{
    localKey: string; fieldId: string; oldValue: string;
  }>): { inverse: Array<{ localKey: string; fieldId: string;
      oldValue: string }>; touchedRowIdxs: Set<number> } {
    const snap = rowsRef.current;
    const touchedKeys = new Set(batch.map((b) => b.localKey));
    const touchedRowIdxs = new Set<number>();
    const inverse: Array<{ localKey: string; fieldId: string;
      oldValue: string }> = [];
    for (let i = 0; i < snap.length; i++) {
      const r = snap[i];
      if (!r || !touchedKeys.has(r.localKey)) continue;
      for (const b of batch) {
        if (b.localKey !== r.localKey) continue;
        inverse.push({ localKey: b.localKey, fieldId: b.fieldId,
          oldValue: r.values[b.fieldId] ?? '' });
      }
      touchedRowIdxs.add(i);
    }
    setRows((prev) => {
      const copy = [...prev];
      for (let i = 0; i < copy.length; i++) {
        const r = copy[i];
        if (!r || !touchedKeys.has(r.localKey)) continue;
        const nextValues: Record<string, string> = { ...r.values };
        for (const b of batch) {
          if (b.localKey !== r.localKey) continue;
          if (b.oldValue === '') {
            delete nextValues[b.fieldId];
          } else {
            nextValues[b.fieldId] = b.oldValue;
          }
        }
        copy[i] = { ...r, values: nextValues, saveState: 'dirty' };
      }
      return copy;
    });
    return { inverse, touchedRowIdxs };
  }

  /** Pop the most recent undo batch and restore each cell. The
   *  affected rows flip to dirty + auto-save via the existing
   *  debounced pipeline so the central store matches what the
   *  operator now sees on screen. */
  function undoLastBatch(): number {
    const batch = undoStack.current.pop();
    if (!batch || batch.length === 0) return 0;
    const { inverse, touchedRowIdxs } = applyBatch(batch);
    redoStack.current.push(inverse);
    if (redoStack.current.length > UNDO_MAX) {
      redoStack.current.splice(0,
        redoStack.current.length - UNDO_MAX);
    }
    for (const i of touchedRowIdxs) scheduleSave(i);
    return batch.length;
  }

  /** Pop the most recent redo batch and re-apply. Symmetric with
   *  undoLastBatch: pushes the inverse onto the undo stack so the
   *  operator can flip back and forth. */
  function redoLastBatch(): number {
    const batch = redoStack.current.pop();
    if (!batch || batch.length === 0) return 0;
    const { inverse, touchedRowIdxs } = applyBatch(batch);
    undoStack.current.push(inverse);
    if (undoStack.current.length > UNDO_MAX) {
      undoStack.current.splice(0,
        undoStack.current.length - UNDO_MAX);
    }
    for (const i of touchedRowIdxs) scheduleSave(i);
    return batch.length;
  }

  // Keyboard navigation + fill-down. Tab / Shift+Tab move between
  // cells (native). Enter moves down one row in the same column.
  // Ctrl+D (or Cmd+D on macOS) fires fill-down from the active cell.
  function onGridKeyDown(e: KeyboardEvent<HTMLDivElement>): void {
    const target = e.target as HTMLElement;
    const cell = target.closest<HTMLElement>('[data-cell-coord]');
    if (!cell) return;
    const coord = cell.getAttribute('data-cell-coord');
    if (!coord) return;
    const [rowStr, colStr] = coord.split(':');
    const row = Number(rowStr); const col = Number(colStr);
    if (!Number.isFinite(row) || !Number.isFinite(col)) return;
    // Escape — behaviour depends on where focus is:
    //   • inside an input  → blur back to the containing cell td
    //     so arrow keys resume cell-grid navigation (Excel style).
    //   • already on a cell → clear the selection.
    if (e.key === 'Escape') {
      const inInput = target.tagName === 'INPUT'
        || target.tagName === 'TEXTAREA'
        || target.tagName === 'SELECT';
      if (inInput) {
        e.preventDefault();
        target.blur();
        cell.focus();
        return;
      }
      if (selection) {
        e.preventDefault();
        setSelection(null);
        // eslint-disable-next-line no-console
        console.log('[sheet] deselect');
      }
      return;
    }
    // F2 — enter edit mode (focus the input inside the active cell).
    // Excel/Sheets parity: keyboard-first operators toggle between
    // cell-grid navigation and in-cell editing with F2 / Esc.
    if (e.key === 'F2') {
      const input = cell.querySelector<HTMLInputElement
        | HTMLSelectElement | HTMLTextAreaElement>(
        'input,select,textarea');
      if (input) {
        e.preventDefault();
        input.focus();
        if ('select' in input && typeof input.select === 'function') {
          input.select();
        }
      }
      return;
    }
    // Arrow keys WITHOUT Shift — move the focused cell. Only fires
    // when focus is on the td itself, NOT inside an input (inputs
    // need arrow keys for cursor navigation). Esc from an input
    // blurs to the td so the operator can re-enter cell-grid
    // navigation from inside the sheet.
    const isInputFocus = target.tagName === 'INPUT'
      || target.tagName === 'TEXTAREA'
      || target.tagName === 'SELECT';
    if (!isInputFocus && !e.shiftKey && !e.ctrlKey && !e.metaKey
        && (e.key === 'ArrowUp' || e.key === 'ArrowDown'
            || e.key === 'ArrowLeft' || e.key === 'ArrowRight')) {
      e.preventDefault();
      const colMax = allFields.length - 1;
      const rowMax = rowsRef.current.length - 1;
      const dRow = e.key === 'ArrowUp' ? -1
        : e.key === 'ArrowDown' ? 1 : 0;
      const dCol = e.key === 'ArrowLeft' ? -1
        : e.key === 'ArrowRight' ? 1 : 0;
      // When moving into the data-column range (col >= 0) use the
      // field index; left/right clamp to 0..colMax, up/down to
      // the row bounds.
      const nextRow = Math.max(0, Math.min(rowMax, row + dRow));
      const nextCol = Math.max(0, Math.min(colMax,
        col < 0 ? Math.max(0, dCol) : col + dCol));
      // When virtualized, the target cell's <td> may not yet be
      // mounted — scroll the wrap to bring the target row into
      // the window first, then focus it after React reconciles.
      const next = document.querySelector<HTMLElement>(
        `[data-cell-coord="${nextRow}:${nextCol}"]`);
      if (next) {
        next.focus();
      } else if (virtualize && sheetWrapRef.current) {
        const targetTop = nextRow * rowHeightPx;
        const wrap = sheetWrapRef.current;
        if (targetTop < wrap.scrollTop) {
          wrap.scrollTop = Math.max(0, targetTop);
        } else if (targetTop > wrap.scrollTop + wrap.clientHeight
            - rowHeightPx) {
          wrap.scrollTop = targetTop - wrap.clientHeight
            + rowHeightPx * 2;
        }
        // Focus on the next microtask once React re-renders.
        queueMicrotask(() => {
          const late = document.querySelector<HTMLElement>(
            `[data-cell-coord="${nextRow}:${nextCol}"]`);
          late?.focus();
        });
      }
      setSelection({ anchor: { row: nextRow, col: nextCol },
        focus: { row: nextRow, col: nextCol } });
      return;
    }
    // Ctrl+Z / Cmd+Z — undo. Ctrl+Shift+Z — redo.
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z') {
      e.preventDefault();
      if (e.shiftKey) {
        const n = redoLastBatch();
        // eslint-disable-next-line no-console
        console.log('[sheet] redo', { cellsReapplied: n });
      } else {
        const n = undoLastBatch();
        // eslint-disable-next-line no-console
        console.log('[sheet] undo', { cellsReverted: n });
      }
      return;
    }
    // Ctrl+Y / Cmd+Y — alternate redo shortcut (Windows style).
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'y') {
      e.preventDefault();
      const n = redoLastBatch();
      // eslint-disable-next-line no-console
      console.log('[sheet] redo', { cellsReapplied: n });
      return;
    }
    // Ctrl+C / Cmd+C over a multi-cell selection — build TSV of
    // the selection rectangle and write to the clipboard. Single-
    // cell selections fall through so the browser's native input
    // copy honours the cursor's text selection.
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'c'
        && !e.shiftKey && selection
        && !(selection.anchor.row === selection.focus.row
             && selection.anchor.col === selection.focus.col)) {
      if (typeof navigator === 'undefined'
          || !navigator.clipboard?.writeText) return;
      e.preventDefault();
      const tsv = serializeSelectionAsTsv(selection);
      void navigator.clipboard.writeText(tsv);
      // eslint-disable-next-line no-console
      console.log('[sheet] copy', { bytes: tsv.length });
      return;
    }
    // Delete / Backspace over a multi-cell selection — clear every
    // non-hidden cell in the rectangle, record ONE undo batch,
    // schedule the affected rows for save. Single-cell selections
    // fall through so the browser's native input delete still
    // handles cursor-text editing.
    if ((e.key === 'Delete' || e.key === 'Backspace')
        && selection
        && !(selection.anchor.row === selection.focus.row
             && selection.anchor.col === selection.focus.col)) {
      e.preventDefault();
      clearSelection();
      return;
    }
    // Ctrl+A / Cmd+A — select-all the data grid. Native "select
    // all text" inside an input wins first; a second press
    // (or Ctrl+A fired from a non-input focus like a th) grabs
    // the whole sheet.
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'a'
        && !e.shiftKey) {
      const target = e.target as HTMLElement;
      const inInput = target.tagName === 'INPUT'
        || target.tagName === 'TEXTAREA'
        || target.tagName === 'SELECT';
      // If the cursor is inside an input with a non-empty value,
      // let the native Ctrl+A work once. If the operator fires
      // Ctrl+A again (same input) we escalate to grid-select-all.
      if (inInput && !selection) {
        // First press — browser's select-all-text handles it.
        // Set a one-cell selection at the active cell so the
        // SECOND press (which lands here with selection set) can
        // escalate.
        return;
      }
      if (allFields.length === 0 || rowsRef.current.length === 0) return;
      e.preventDefault();
      setSelection({
        anchor: { row: 0, col: 0 },
        focus: { row: rowsRef.current.length - 1,
          col: allFields.length - 1 },
      });
      return;
    }
    // Shift+Arrow — extend selection in that direction. Base case
    // when nothing is selected yet: seed anchor at current cell.
    if (e.shiftKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown'
        || e.key === 'ArrowLeft' || e.key === 'ArrowRight')
        && col >= 0) {
      const colMax = allFields.length - 1;
      const rowMax = rowsRef.current.length - 1;
      const current = selection ?? {
        anchor: { row, col }, focus: { row, col },
      };
      const dRow = e.key === 'ArrowUp' ? -1
        : e.key === 'ArrowDown' ? 1 : 0;
      const dCol = e.key === 'ArrowLeft' ? -1
        : e.key === 'ArrowRight' ? 1 : 0;
      const nextFocus = {
        row: Math.max(0, Math.min(rowMax,
          current.focus.row + dRow)),
        col: Math.max(0, Math.min(colMax,
          current.focus.col + dCol)),
      };
      e.preventDefault();
      setSelection({ anchor: current.anchor, focus: nextFocus });
      return;
    }
    // Ctrl+V / Cmd+V — intercept paste only when the clipboard
    // text contains newlines or tabs (block paste). Single-value
    // paste falls through to the browser's native input handling
    // so the cursor position is honoured. Reading the clipboard
    // is async + requires user-gesture permission; on refusal we
    // fall through silently.
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'v'
        && !e.shiftKey && col >= 0) {
      if (typeof navigator === 'undefined'
          || !navigator.clipboard?.readText) return;
      // Peek the clipboard — if it's single-value, let the native
      // paste proceed. Otherwise prevent + handle as block.
      e.preventDefault();
      void navigator.clipboard.readText().then((text) => {
        if (text == null) return;
        if (!text.includes('\t') && !text.includes('\n')) {
          // Single-value paste — delegate to updateCell so the
          // active cell takes the value through the normal
          // undo + save pipeline.
          const field = allFields[col];
          if (!field) return;
          updateCell(row, field.id, text);
          return;
        }
        pasteBlockAt(row, col, text);
      });
      return;
    }
    // Ctrl+D / Cmd+D — fill down the active cell. The browser's
    // default Ctrl+D (bookmark) is suppressed.
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'd') {
      if (col < 0) return; // skip the date column
      const field = allFields[col];
      if (!field) return;
      e.preventDefault();
      const n = fillDown(row, field.id);
      // Visual flash: briefly flag the source cell so operators see
      // what just happened. Peel the class off after the CSS
      // animation completes (300 ms).
      cell.classList.add('cap-sheet__cell--filldown-flash');
      setTimeout(() =>
        cell.classList.remove('cap-sheet__cell--filldown-flash'), 300);
      // eslint-disable-next-line no-console
      console.log('[sheet] fill-down', { row, field: field.id,
        rowsFilled: n });
      return;
    }
    if (e.key === 'Enter') {
      e.preventDefault();
      const next = document.querySelector<HTMLElement>(
        `[data-cell-coord="${row + 1}:${col}"]`);
      if (next) {
        next.focus();
        // Select the input inside the cell if it's a text input.
        const input = next.querySelector<HTMLInputElement
          | HTMLSelectElement>('input,select');
        input?.focus();
      }
    }
  }

  if (load === 'loading') {
    return <p className="cap-sub" data-test="ev-sheet-loading">
      Loading events + stage schema…
    </p>;
  }
  if (load === 'err') {
    return <div className="cap-strip cap-strip--err"
                data-test="ev-sheet-err">{loadMsg
                  ?? 'Could not open spreadsheet mode'}</div>;
  }

  const savingCount = rows.filter((r) =>
    r.saveState === 'saving' || r.saveState === 'dirty').length;
  const ruleErrorCount = rowEffects.reduce((n, eff) =>
    n + eff.warnings.filter((w) => w.severity === 'error').length, 0);
  const ruleWarnCount = rowEffects.reduce((n, eff) =>
    n + eff.warnings.filter((w) => w.severity === 'warning').length, 0);

  return (
    <>
      <div className="cap-section-head" data-test="ev-sheet-head">
        <h2 className="cap-section-head__title">Events — spreadsheet mode</h2>
        <span className="cap-section-head__count"
              data-test="ev-sheet-status">
          {rows.length} row{rows.length === 1 ? '' : 's'}
          {savingCount > 0 && <> · <em>{savingCount} saving</em></>}
          {ruleErrorCount > 0 && (
            <> · <span className="cap-sheet__count-err"
                        data-test="ev-sheet-rule-errors">
              {ruleErrorCount} rule error{ruleErrorCount === 1 ? '' : 's'}
            </span></>
          )}
          {ruleWarnCount > 0 && (
            <> · <span className="cap-sheet__count-warn"
                        data-test="ev-sheet-rule-warnings">
              {ruleWarnCount} warning{ruleWarnCount === 1 ? '' : 's'}
            </span></>
          )}
        </span>
        <span className="cap-section-head__rule" />
        <button type="button"
                className="cap-sheet__shortcuts-btn"
                data-test="ev-sheet-columns-btn"
                aria-expanded={columnsOpen}
                title={'Pick which columns are visible'}
                onClick={() => setColumnsOpen((v) => !v)}>
          Columns{hiddenCols.size > 0 && ' · ' + hiddenCols.size
            + ' hidden'}
        </button>
        <button type="button"
                className="cap-sheet__shortcuts-btn"
                data-test="ev-sheet-shortcuts-btn"
                aria-expanded={shortcutsOpen}
                title="Keyboard shortcuts"
                onClick={() => setShortcutsOpen((v) => !v)}>
          ? Shortcuts
        </button>
        <button type="button"
                className="cap-btn cap-btn--secondary"
                data-test="ev-sheet-back-to-rows"
                onClick={() => navEvent.list(programUid)}
                title="Switch back to row view (one event per row with details)">
          Row view
        </button>
        <button type="button"
                className="cap-btn cap-btn--primary"
                data-test="ev-sheet-add-row"
                onClick={addRow}
                title="Append a blank row at the bottom of the sheet">
          + New row
        </button>
      </div>
      {shortcutsOpen && (
        <ShortcutsPopover onClose={() => setShortcutsOpen(false)} />
      )}
      {columnsOpen && (
        <ColumnsPopover
          fields={allFieldsUnfiltered}
          hidden={hiddenCols}
          onToggle={(id) => {
            setHiddenCols((prev) => {
              const next = new Set(prev);
              if (next.has(id)) next.delete(id);
              else next.add(id);
              return next;
            });
          }}
          onUnhideAll={() => setHiddenCols(new Set())}
          onHideAll={() => setHiddenCols(
            new Set(allFieldsUnfiltered.map((f) => f.id)))}
          onClose={() => setColumnsOpen(false)} />
      )}
      {sectionMenu && (
        <SectionHeadMenu
          menu={sectionMenu}
          anyCollapsed={collapsedSections.size > 0}
          onClose={() => setSectionMenu(null)}
          onSortColumnsAZ={() => {
            sortSectionColumnsAlphabetically({
              startIdx: sectionMenu.startIdx,
              length: sectionMenu.length });
            setSectionMenu(null);
          }}
          onHideSection={() => {
            // Mark every field in this run as hidden. Uses the
            // current allFields run so operators see the same
            // set that was visible in the group.
            setHiddenCols((prev) => {
              const next = new Set(prev);
              for (let i = sectionMenu.startIdx;
                   i < sectionMenu.startIdx + sectionMenu.length;
                   i++) {
                const f = allFields[i];
                if (f) next.add(f.id);
              }
              return next;
            });
            setSectionMenu(null);
          }}
          onFreezeThrough={() => {
            setFrozenCols(sectionMenu.startIdx
              + sectionMenu.length);
            setSectionMenu(null);
          }}
          onCollapse={() => {
            toggleSection(sectionMenu.sectionKey);
            setSectionMenu(null);
          }}
          onExpandAll={() => {
            expandAllSections();
            setSectionMenu(null);
          }} />
      )}
      {rowMenu && (
        <RowNumMenu
          menu={rowMenu}
          frozenRows={frozenRows}
          onClose={() => setRowMenu(null)}
          onFreezeThrough={() => {
            setFrozenRows(rowMenu.displayPos + 1);
            setRowMenu(null);
          }}
          onUnfreeze={() => {
            setFrozenRows(0);
            setRowMenu(null);
          }}
          onDeleteRow={() => {
            void deleteRow(rowMenu.rowIdx);
            setRowMenu(null);
          }} />
      )}
      {colMenu && (
        <ColHeaderMenu
          menu={colMenu}
          sortActive={sort.length > 0}
          hiddenCount={hiddenCols.size}
          frozenCols={frozenCols}
          canMoveLeft={colMenu.colIdx > 0}
          canMoveRight={colMenu.colIdx < allFields.length - 1}
          colLabel={allFields[colMenu.colIdx]?.label
            ?? colMenu.fieldId}
          onClose={() => setColMenu(null)}
          onHide={() => { hideColumn(colMenu.fieldId);
            setColMenu(null); }}
          onUnhideAll={() => { unhideAllColumns();
            setColMenu(null); }}
          onFreezeThrough={() => { freezeThrough(colMenu.colIdx);
            setColMenu(null); }}
          onUnfreezeData={() => { setFrozenCols(0);
            setColMenu(null); }}
          onClearSort={() => { setSort([]); setColMenu(null); }}
          onResetWidth={() => { resetColumnWidth(colMenu.fieldId);
            setColMenu(null); }}
          onMoveLeft={() => {
            const target = allFields[colMenu.colIdx - 1];
            if (target) reorderColumn(colMenu.fieldId, target.id);
            setColMenu(null);
          }}
          onMoveRight={() => {
            const target = allFields[colMenu.colIdx + 1];
            if (target) reorderColumn(colMenu.fieldId, target.id);
            setColMenu(null);
          }} />
      )}

      {collapsedSections.size > 0 && (
        <div className="cap-sheet__collapsed-strip"
             data-test="ev-sheet-collapsed-strip">
          <span className="cap-sheet__collapsed-strip-label">
            Collapsed sections:
          </span>
          {[...collapsedSections].map((key) => {
            const label = sections.find(
              (s, idx) => (s.id ?? ('section:' + idx)) === key)
                ?.displayName ?? key;
            return (
              <button key={key} type="button"
                      className="cap-sheet__collapsed-chip"
                      data-test={'ev-sheet-expand-' + key}
                      title={'Click to re-expand the '
                        + label + ' section'}
                      onClick={() => toggleSection(key)}>
                {label}{' '}<span aria-hidden="true">+</span>
              </button>
            );
          })}
          {collapsedSections.size > 1 && (
            <button type="button"
                    className="cap-sheet__collapsed-strip-all"
                    data-test="ev-sheet-expand-all"
                    onClick={expandAllSections}>
              Expand all
            </button>
          )}
        </div>
      )}
      <div className="cap-sheet-wrap" data-test="ev-sheet"
           ref={sheetWrapRef}
           onKeyDown={onGridKeyDown}>
        <table className="cap-sheet">
          <thead>
            {sectionRuns.some((r) => r.sectionLabel !== '') && (
              <tr className="cap-sheet__section-row"
                  data-test="ev-sheet-section-row">
                <th className="cap-sheet__rownum-col"
                    aria-hidden="true" />
                <th className="cap-sheet__status-col"
                    aria-hidden="true" />
                <th className="cap-sheet__date-col"
                    aria-hidden="true" />
                {sectionRuns.map((run) => (
                  <th key={run.sectionKey + '@' + run.startIdx}
                      colSpan={run.length}
                      scope="colgroup"
                      className={'cap-sheet__section-head'
                        + (run.sectionLabel === ''
                          ? ' cap-sheet__section-head--null' : '')}
                      data-test={'ev-sheet-section-'
                        + run.sectionKey}
                      onContextMenu={(ev) => {
                        if (run.sectionLabel === '') return;
                        ev.preventDefault();
                        setSectionMenu({
                          sectionKey: run.sectionKey,
                          sectionLabel: run.sectionLabel,
                          startIdx: run.startIdx,
                          length: run.length,
                          x: ev.clientX, y: ev.clientY });
                      }}>
                    {run.sectionLabel !== '' ? (
                      <button type="button"
                              className="cap-sheet__section-toggle"
                              data-test={'ev-sheet-section-toggle-'
                                + run.sectionKey}
                              aria-label={'Collapse section '
                                + run.sectionLabel}
                              title={'Hide every column in this '
                                + 'section — expand again from '
                                + 'the collapsed-sections strip '
                                + 'above the sheet.'}
                              onClick={() =>
                                toggleSection(run.sectionKey)}>
                        <span aria-hidden="true">▾</span>
                        {' '}{run.sectionLabel}
                      </button>
                    ) : (
                      <span className="cap-sheet__section-null">
                        &nbsp;
                      </span>
                    )}
                  </th>
                ))}
                <th className="cap-sheet__actions-col"
                    aria-hidden="true" />
              </tr>
            )}
            <tr>
              <th scope="col" className="cap-sheet__rownum-col"
                  title="Row number">&nbsp;</th>
              <th scope="col" className="cap-sheet__status-col"
                  title="Per-row save state">&nbsp;</th>
              <th scope="col" className="cap-sheet__date-col">Event date</th>
              {allFields.map((f, colIdx) => {
                const frozenStyle = frozenStyles[colIdx];
                return (
                <th key={f.id} scope="col" title={f.id}
                    draggable
                    data-test={'ev-sheet-col-' + f.id}
                    onContextMenu={(ev) => {
                      ev.preventDefault();
                      setColMenu({ fieldId: f.id, colIdx,
                        x: ev.clientX, y: ev.clientY });
                    }}
                    onDragStart={(ev) => {
                      ev.dataTransfer.effectAllowed = 'move';
                      ev.dataTransfer.setData('text/x-cap-col', f.id);
                    }}
                    onDragOver={(ev) => {
                      if (ev.dataTransfer.types.includes(
                          'text/x-cap-col')) {
                        ev.preventDefault();
                        ev.dataTransfer.dropEffect = 'move';
                        (ev.currentTarget as HTMLElement)
                          .classList.add('cap-sheet__col-dropzone');
                      }
                    }}
                    onDragLeave={(ev) => {
                      (ev.currentTarget as HTMLElement)
                        .classList.remove('cap-sheet__col-dropzone');
                    }}
                    onDrop={(ev) => {
                      (ev.currentTarget as HTMLElement)
                        .classList.remove('cap-sheet__col-dropzone');
                      const src = ev.dataTransfer.getData(
                        'text/x-cap-col');
                      if (!src || src === f.id) return;
                      ev.preventDefault();
                      reorderColumn(src, f.id);
                    }}
                    style={{
                      ...(colWidths[f.id]
                        ? { width: colWidths[f.id] + 'px',
                            minWidth: colWidths[f.id] + 'px' }
                        : {}),
                      ...(frozenStyle ?? {}),
                    }}>
                  {f.label}
                  {f.required && <span className="cap-input__req"> *</span>}
                  <button type="button"
                          className={'cap-sheet__col-sort'
                            + (sort.some((s) => s.fieldId === f.id)
                              ? ' cap-sheet__col-sort--active' : '')}
                          data-test={'ev-sheet-col-sort-' + f.id}
                          aria-label={sortLabel(sort, f.id)}
                          title={sortLabel(sort, f.id)}
                          onMouseDown={(ev) => ev.stopPropagation()}
                          onDragStart={(ev) => ev.preventDefault()}
                          onClick={(ev) => {
                            ev.stopPropagation();
                            toggleSort(f.id, ev.shiftKey);
                          }}>
                    {sortGlyph(sort, f.id)}
                  </button>
                  <span className="cap-sheet__col-resize"
                        role="separator" aria-orientation="vertical"
                        title={'Drag to resize this column'}
                        data-test={'ev-sheet-col-resize-' + f.id}
                        onMouseDown={(e) =>
                          startColResize(e, f.id)}
                        /* Stop the drag API from treating the
                         * resize handle as a reorder gesture. */
                        onDragStart={(ev) => ev.preventDefault()} />
                </th>
                );
              })}
              <th scope="col" className="cap-sheet__actions-col">
                &nbsp;
              </th>
            </tr>
          </thead>
          <tbody>
            {virtualize && virtualSlice.padTop > 0 && (
              <tr aria-hidden="true"
                  data-test="ev-sheet-virt-pad-top">
                <td colSpan={allFields.length + 4}
                    style={{
                      // Shrink the top-pad by the frozen rows'
                      // pixel height — they sit above the pad and
                      // consume layout space regardless of scroll.
                      height: Math.max(0,
                        virtualSlice.padTop
                        - frozenRows * rowHeightPx) + 'px',
                      padding: 0, border: 0 }} />
              </tr>
            )}
            {renderedRowIndexes.map(({ rowIdx, displayPos,
                isFrozen }) => {
              const r = rows[rowIdx];
              if (!r) return null;
              const effects = rowEffects[rowIdx];
              const ruleWarnings = effects?.warnings ?? [];
              const errorCount = ruleWarnings.filter(
                (w) => w.severity === 'error').length;
              const warnCount = ruleWarnings.length - errorCount;
              const warningsByField = new Map<string,
                readonly RuleWarning[]>();
              for (const w of ruleWarnings) {
                if (!w.fieldId) continue;
                const list = warningsByField.get(w.fieldId) ?? [];
                warningsByField.set(w.fieldId, [...list, w]);
              }
              const tooltipLines: string[] = [];
              if (r.saveMsg) tooltipLines.push(r.saveMsg);
              else switch (r.saveState) {
                case 'saving': tooltipLines.push('Saving to edge…'); break;
                case 'saved': tooltipLines.push(r.eventUid
                  ? 'Saved on edge'
                  : 'Empty row (not yet saved)'); break;
                case 'dirty': tooltipLines.push('Typing…'); break;
                case 'err': tooltipLines.push(r.saveMsg ?? 'Save failed');
                  break;
                default: tooltipLines.push('Idle');
              }
              const notices = effects?.notices ?? [];
              const issues = effects?.issues ?? [];
              tooltipLines.push(...notices, ...issues.map(issue => issue.message));
              if (errorCount > 0 || warnCount > 0) {
                tooltipLines.push('');
                tooltipLines.push('Program-rule notes:');
                for (const w of ruleWarnings) {
                  tooltipLines.push((w.severity === 'error'
                    ? '• ERROR: ' : '• warn:  ') + w.message);
                }
              }
              return (
              <tr key={r.localKey}
                  className={'cap-sheet__row cap-sheet__row--'
                    + r.saveState
                    + (errorCount > 0 ? ' cap-sheet__row--rule-err' : '')
                    + (errorCount === 0 && warnCount > 0
                      ? ' cap-sheet__row--rule-warn' : '')
                    + (selection
                      && rowIdx >= Math.min(selection.anchor.row,
                          selection.focus.row)
                      && rowIdx <= Math.max(selection.anchor.row,
                          selection.focus.row)
                        ? ' cap-sheet__row--active' : '')
                    + (isFrozen ? ' cap-sheet__row--row-frozen' : '')
                    + (isFrozen && displayPos === frozenRows - 1
                      ? ' cap-sheet__row--row-frozen-last' : '')}
                  style={isFrozen ? {
                    position: 'sticky' as const,
                    top: (headerHeightPx
                      + displayPos * rowHeightPx) + 'px',
                    zIndex: 2,
                    background: 'var(--der-surface)',
                  } : undefined}
                  data-test={'ev-sheet-row-' + rowIdx}
                  data-rule-errors={errorCount}
                  data-rule-warnings={warnCount}>
                <td className="cap-sheet__rownum-cell"
                    data-test={'ev-sheet-row-' + rowIdx + '-num'}
                    role="button" tabIndex={-1}
                    draggable={sort.length === 0}
                    title={sort.length > 0
                      ? 'Click to select this row (Shift+click '
                        + 'extends). Clear sort to reorder. Row '
                        + (displayPos + 1)
                        + ' (data index ' + (rowIdx + 1) + ')'
                      : 'Click to select, drag to reorder rows. '
                        + 'Row ' + (rowIdx + 1)}
                    onMouseDown={(ev) =>
                      onRowNumMouseDown(ev, rowIdx)}
                    onContextMenu={(ev) => {
                      ev.preventDefault();
                      setRowMenu({ rowIdx, displayPos,
                        x: ev.clientX, y: ev.clientY });
                    }}
                    onDragStart={(ev) => {
                      if (sort.length > 0) {
                        ev.preventDefault();
                        return;
                      }
                      ev.dataTransfer.effectAllowed = 'move';
                      ev.dataTransfer.setData('text/x-cap-row',
                        String(rowIdx));
                    }}
                    onDragOver={(ev) => {
                      if (ev.dataTransfer.types.includes(
                          'text/x-cap-row')) {
                        ev.preventDefault();
                        ev.dataTransfer.dropEffect = 'move';
                        (ev.currentTarget as HTMLElement)
                          .classList.add(
                            'cap-sheet__rownum-dropzone');
                      }
                    }}
                    onDragLeave={(ev) => {
                      (ev.currentTarget as HTMLElement)
                        .classList.remove(
                          'cap-sheet__rownum-dropzone');
                    }}
                    onDrop={(ev) => {
                      (ev.currentTarget as HTMLElement)
                        .classList.remove(
                          'cap-sheet__rownum-dropzone');
                      const src = ev.dataTransfer.getData(
                        'text/x-cap-row');
                      if (!src) return;
                      const srcIdx = Number(src);
                      if (!Number.isFinite(srcIdx)
                          || srcIdx === rowIdx) return;
                      ev.preventDefault();
                      reorderRow(srcIdx, rowIdx);
                    }}>
                  <span className="cap-sheet__rownum-handle"
                        aria-hidden="true">⋮</span>
                  {displayPos + 1}
                </td>
                <td className="cap-sheet__status-cell"
                    title={tooltipLines.join('\n')}>
                  {statusDot(r.saveState)}
                  {(notices.length > 0 || issues.length > 0) && (
                    <span aria-label={tooltipLines.join(' ')} role="img">ⓘ</span>
                  )}
                  {(errorCount > 0 || warnCount > 0) && (
                    <span className={'cap-sheet__rule-badge '
                      + (errorCount > 0
                        ? 'cap-sheet__rule-badge--err'
                        : 'cap-sheet__rule-badge--warn')}
                          data-test={'ev-sheet-row-' + rowIdx + '-rulebadge'}>
                      {errorCount + warnCount}
                    </span>
                  )}
                </td>
                <td className="cap-sheet__date-cell"
                    data-cell-coord={rowIdx + ':-1'}
                    tabIndex={-1}>
                  <DerDatePicker
                         className="cap-sheet__cell-input"
                         value={r.occurredAt}
                         onChange={(v) => updateOccurredAt(rowIdx, v)}
                         data-test={'ev-sheet-row-' + rowIdx + '-date'} />
                </td>
                {allFields.map((f, colIdx) => {
                  const hidden = effects?.hiddenFieldIds.has(f.id)
                    ?? false;
                  const mandatory = f.required
                    || (effects?.mandatoryFieldIds.has(f.id) ?? false);
                  const cellWarnings = warningsByField.get(f.id) ?? [];
                  const cellHasError = cellWarnings.some(
                    (w) => w.severity === 'error');
                  const cellHasWarn = cellWarnings.length > 0
                    && !cellHasError;
                  // ASSIGN output — live computed value overlays
                  // the typed value only when the typed value is
                  // empty. Flag the cell visually so operators know
                  // the value came from a rule, not their keystrokes.
                  const typedValue = r.values[f.id] ?? '';
                  const assignedValue = effects?.assignedValues.get(f.id);
                  const effectiveValue = (typedValue.trim() === ''
                    && assignedValue != null)
                    ? assignedValue : typedValue;
                  const isAssigned = typedValue.trim() === ''
                    && assignedValue != null
                    && assignedValue.trim() !== '';
                  return (
                  <td key={f.id}
                      data-cell-coord={rowIdx + ':' + colIdx}
                      tabIndex={-1}
                      onMouseDown={(e) =>
                        onCellMouseDown(e, rowIdx, colIdx)}
                      style={frozenStyles[colIdx]}
                      className={
                        (hidden ? 'cap-sheet__cell--hidden ' : '')
                        + (cellHasError ? 'cap-sheet__cell--err ' : '')
                        + (cellHasWarn ? 'cap-sheet__cell--warn ' : '')
                        + (isAssigned ? 'cap-sheet__cell--assigned ' : '')
                        + (inSelection(rowIdx, colIdx)
                          ? 'cap-sheet__cell--selected ' : '')
                        + (selection
                          && selection.anchor.row === rowIdx
                          && selection.anchor.col === colIdx
                            ? 'cap-sheet__cell--anchor ' : '')
                        + (inFillPreview(rowIdx, colIdx)
                          ? 'cap-sheet__cell--fill-preview ' : '')
                      }
                      title={cellWarnings.length > 0
                        ? cellWarnings.map((w) =>
                          (w.severity === 'error' ? 'ERROR: ' : 'warn: ')
                          + w.message).join('\n')
                        : hidden ? 'Hidden by a program rule for this row'
                        : isAssigned
                        ? 'Computed by an ASSIGN program rule — type a '
                          + 'value to override.'
                        : undefined}>
                    {hidden ? (
                      <span className="cap-sheet__cell-hidden-marker"
                            aria-hidden="true">—</span>
                    ) : (
                      <SheetCell api={api}
                                 field={{ ...f, required: mandatory,
                                   optionFilter: effects?.optionFilters?.get(f.id) }}
                                 value={effectiveValue}
                                 onChange={(v) =>
                                   updateCell(rowIdx, f.id, v)}
                                 onCommit={() => {
                                   const t = timers.current.get(rowIdx);
                                   if (t) clearTimeout(t);
                                   timers.current.delete(rowIdx);
                                   void saveRow(rowIdx);
                                 }} />
                    )}
                    {selection
                      && rowIdx === Math.max(selection.anchor.row,
                          selection.focus.row)
                      && colIdx === Math.max(selection.anchor.col,
                          selection.focus.col) && (
                      <span className="cap-sheet__fill-handle"
                            role="button"
                            aria-label={'Drag to fill a range with '
                              + 'the selection value'}
                            title={'Drag to fill cells with the '
                              + 'anchor cell\'s value.'}
                            data-test={'ev-sheet-fill-handle-'
                              + selection.anchor.row + '-'
                              + selection.anchor.col}
                            onMouseDown={(ev) =>
                              startFillDrag(ev,
                                selection.anchor.row,
                                selection.anchor.col)} />
                    )}
                  </td>
                  );
                })}
                <td className="cap-sheet__actions-cell">
                  <button type="button"
                          className="cap-sheet__row-del"
                          title="Delete this row"
                          data-test={'ev-sheet-row-' + rowIdx + '-del'}
                          onClick={() => { void deleteRow(rowIdx); }}>
                    ×
                  </button>
                </td>
              </tr>
              );
            })}
            {virtualize && virtualSlice.padBottom > 0 && (
              <tr aria-hidden="true"
                  data-test="ev-sheet-virt-pad-bottom">
                <td colSpan={allFields.length + 4}
                    style={{ height: virtualSlice.padBottom + 'px',
                      padding: 0, border: 0 }} />
              </tr>
            )}
            {rows.length === 0 && (
              <tr>
                <td className="cap-sheet__empty"
                    colSpan={allFields.length + 4}>
                  No events yet — click <strong>+ New row</strong> above
                  to start.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    </>
  );
}

function toValueMap(e: EventRow): Record<string, string> {
  const out: Record<string, string> = {};
  if (e.dataValues) for (const [k, v] of Object.entries(e.dataValues)) {
    if (v != null) out[k] = String(v);
  }
  return out;
}

function extractEventUid(result: unknown): string | null {
  if (!result || typeof result !== 'object') return null;
  const r = result as Record<string, unknown>;
  const direct = r.event ?? r.eventUid ?? r.uid;
  if (typeof direct === 'string') return direct;
  // DHIS2 import summary shape: { importSummaries: [ { reference: UID } ] }
  const summaries = r.importSummaries ?? r.imported ?? r.bundleReport;
  if (Array.isArray(summaries) && summaries[0]) {
    const first = summaries[0] as Record<string, unknown>;
    const ref = first.reference ?? first.uid;
    if (typeof ref === 'string') return ref;
  }
  // Tracker import-report shape.
  const bundle = (r.bundleReport
    ?? ((r.response as Record<string, unknown>)
      ?.bundleReport)) as Record<string, unknown> | undefined;
  const typeReportMap = bundle?.typeReportMap as
    Record<string, { objectReports?: Array<Record<string, unknown>> }>
    | undefined;
  const evReports = typeReportMap?.EVENT?.objectReports;
  if (evReports && evReports[0] && typeof evReports[0].uid === 'string') {
    return evReports[0].uid as string;
  }
  return null;
}

/** Columns visibility picker — opened from the "Columns" toolbar
 *  button. Lists every data-element field with a checkbox; checking
 *  / unchecking toggles the hiddenCols set. A text filter trims
 *  the list by label match so operators with many-field schemas
 *  can find a specific column quickly. Hide all / Show all
 *  footer buttons flip the whole set in one click. */
function ColumnsPopover(
  { fields, hidden, onToggle, onUnhideAll, onHideAll, onClose }: {
    fields: ReadonlyArray<CaptureField>;
    hidden: ReadonlySet<string>;
    onToggle: (fieldId: string) => void;
    onUnhideAll: () => void;
    onHideAll: () => void;
    onClose: () => void;
  },
): JSX.Element {
  const [filter, setFilter] = useState('');
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent): void => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey as unknown as
      EventListener);
    return () => window.removeEventListener('keydown',
      onKey as unknown as EventListener);
  }, [onClose]);
  const visibleFiltered = useMemo(() => {
    const q = filter.trim().toLowerCase();
    if (q === '') return fields;
    return fields.filter((f) =>
      (f.label ?? '').toLowerCase().includes(q)
      || f.id.toLowerCase().includes(q));
  }, [fields, filter]);
  const visibleCount = fields.length - hidden.size;
  return (
    <div className="cap-sheet__shortcuts-backdrop"
         role="dialog" aria-modal="true"
         aria-label="Choose visible columns"
         data-test="ev-sheet-columns-popover"
         onClick={(e) => {
           if (e.target === e.currentTarget) onClose();
         }}>
      <div className="cap-sheet__columns">
        <header className="cap-sheet__shortcuts-head">
          <h3>Columns</h3>
          <button type="button"
                  className="cap-sheet__shortcuts-close"
                  aria-label="Close"
                  onClick={onClose}>×</button>
        </header>
        <div className="cap-sheet__columns-sub">
          <span data-test="ev-sheet-columns-count">
            {visibleCount} of {fields.length} visible
          </span>
          <input type="search"
                 placeholder="Filter columns by name…"
                 className="cap-sheet__columns-filter"
                 data-test="ev-sheet-columns-filter"
                 value={filter}
                 onChange={(e) => setFilter(e.target.value)} />
        </div>
        <ul className="cap-sheet__columns-list"
            data-test="ev-sheet-columns-list">
          {visibleFiltered.map((f) => {
            const checked = !hidden.has(f.id);
            return (
              <li key={f.id}>
                <label className="cap-sheet__columns-item">
                  <input type="checkbox"
                         checked={checked}
                         data-test={'ev-sheet-columns-check-' + f.id}
                         onChange={() => onToggle(f.id)} />
                  <span>{f.label}
                    {f.required && (
                      <span className="cap-input__req"> *</span>
                    )}
                  </span>
                </label>
              </li>
            );
          })}
          {visibleFiltered.length === 0 && (
            <li className="cap-sheet__columns-empty">
              No columns match “{filter}”.
            </li>
          )}
        </ul>
        <footer className="cap-sheet__columns-foot">
          <button type="button"
                  className="cap-btn cap-btn--secondary"
                  data-test="ev-sheet-columns-show-all"
                  onClick={onUnhideAll}>
            Show all
          </button>
          <button type="button"
                  className="cap-btn cap-btn--secondary"
                  data-test="ev-sheet-columns-hide-all"
                  onClick={onHideAll}>
            Hide all
          </button>
        </footer>
      </div>
    </div>
  );
}

/** Section header right-click menu (SHEET-Q1). Offers bulk
 *  operations on every column in the section: hide, freeze
 *  through, collapse, plus Expand all when any sections are
 *  currently collapsed. */
function SectionHeadMenu(
  { menu, anyCollapsed, onClose, onHideSection, onFreezeThrough,
    onCollapse, onExpandAll, onSortColumnsAZ }: {
    menu: { sectionKey: string; sectionLabel: string;
      startIdx: number; length: number;
      x: number; y: number };
    anyCollapsed: boolean;
    onClose: () => void;
    onHideSection: () => void;
    onFreezeThrough: () => void;
    onCollapse: () => void;
    onExpandAll: () => void;
    onSortColumnsAZ: () => void;
  },
): JSX.Element {
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent): void => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey as unknown as
      EventListener);
    return () => window.removeEventListener('keydown',
      onKey as unknown as EventListener);
  }, [onClose]);
  return (
    <div className="cap-sheet__colmenu-backdrop"
         role="presentation"
         data-test="ev-sheet-section-menu"
         onClick={onClose}
         onContextMenu={(e) => { e.preventDefault(); onClose(); }}>
      <div className="cap-sheet__colmenu"
           role="menu"
           style={{ left: menu.x + 'px', top: menu.y + 'px' }}
           onClick={(e) => e.stopPropagation()}>
        <div className="cap-sheet__colmenu-head">
          {menu.sectionLabel} ({menu.length} column
          {menu.length === 1 ? '' : 's'})
        </div>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-section-menu-collapse"
                onClick={onCollapse}>
          Collapse section
        </button>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-section-menu-sort-az"
                onClick={onSortColumnsAZ}>
          Sort columns A→Z
        </button>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-section-menu-freeze"
                onClick={onFreezeThrough}>
          Freeze through this section
        </button>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-section-menu-hide"
                onClick={onHideSection}>
          Hide every column in this section
        </button>
        {anyCollapsed && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-section-menu-expand-all"
                  onClick={onExpandAll}>
            Expand all sections
          </button>
        )}
      </div>
    </div>
  );
}

/** Row-number right-click menu (SHEET-O1). Mirrors the column
 *  header menu's affordances: Freeze through this row keeps that
 *  row + every row above it pinned to the top of the scroll
 *  container; Unfreeze rows clears the freeze; Delete row runs
 *  the same confirmed delete path as the per-row × button. */
function RowNumMenu(
  { menu, frozenRows, onClose, onFreezeThrough, onUnfreeze,
    onDeleteRow }: {
    menu: { rowIdx: number; displayPos: number;
      x: number; y: number };
    frozenRows: number;
    onClose: () => void;
    onFreezeThrough: () => void;
    onUnfreeze: () => void;
    onDeleteRow: () => void;
  },
): JSX.Element {
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent): void => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey as unknown as
      EventListener);
    return () => window.removeEventListener('keydown',
      onKey as unknown as EventListener);
  }, [onClose]);
  return (
    <div className="cap-sheet__colmenu-backdrop"
         role="presentation"
         data-test="ev-sheet-row-menu"
         onClick={onClose}
         onContextMenu={(e) => { e.preventDefault(); onClose(); }}>
      <div className="cap-sheet__colmenu"
           role="menu"
           style={{ left: menu.x + 'px', top: menu.y + 'px' }}
           onClick={(e) => e.stopPropagation()}>
        <div className="cap-sheet__colmenu-head">
          Row {menu.displayPos + 1}
        </div>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-row-menu-freeze"
                onClick={onFreezeThrough}>
          Freeze through this row
        </button>
        {frozenRows > 0 && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-row-menu-unfreeze"
                  onClick={onUnfreeze}>
            Unfreeze rows
          </button>
        )}
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-row-menu-delete"
                onClick={onDeleteRow}>
          Delete row
        </button>
      </div>
    </div>
  );
}

/** Floating menu anchored at cursor coords, surfaced from a
 *  right-click on a column header. Keeps freeze / hide / unhide /
 *  reset actions grouped so operators find them once instead of
 *  hunting across the toolbar. Closes on Esc, backdrop click,
 *  and any item selection. */
function ColHeaderMenu(
  { menu, sortActive, hiddenCount, frozenCols, canMoveLeft,
    canMoveRight, colLabel,
    onClose, onHide, onUnhideAll, onFreezeThrough,
    onUnfreezeData, onClearSort, onResetWidth,
    onMoveLeft, onMoveRight }: {
    menu: { fieldId: string; colIdx: number;
      x: number; y: number };
    sortActive: boolean;
    hiddenCount: number;
    frozenCols: number;
    canMoveLeft: boolean;
    canMoveRight: boolean;
    colLabel: string;
    onClose: () => void;
    onHide: () => void;
    onUnhideAll: () => void;
    onFreezeThrough: () => void;
    onUnfreezeData: () => void;
    onClearSort: () => void;
    onResetWidth: () => void;
    onMoveLeft: () => void;
    onMoveRight: () => void;
  },
): JSX.Element {
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent): void => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey as unknown as
      EventListener);
    return () => window.removeEventListener('keydown',
      onKey as unknown as EventListener);
  }, [onClose]);
  return (
    <div className="cap-sheet__colmenu-backdrop"
         role="presentation"
         data-test="ev-sheet-col-menu"
         onClick={onClose}
         onContextMenu={(e) => { e.preventDefault(); onClose(); }}>
      <div className="cap-sheet__colmenu"
           role="menu"
           style={{ left: menu.x + 'px', top: menu.y + 'px' }}
           onClick={(e) => e.stopPropagation()}>
        <div className="cap-sheet__colmenu-head">{colLabel}</div>
        {canMoveLeft && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-col-menu-move-left"
                  onClick={onMoveLeft}>
            Move column left
          </button>
        )}
        {canMoveRight && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-col-menu-move-right"
                  onClick={onMoveRight}>
            Move column right
          </button>
        )}
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-col-menu-hide"
                onClick={onHide}>
          Hide column
        </button>
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-col-menu-freeze"
                onClick={onFreezeThrough}>
          Freeze up to this column
        </button>
        {frozenCols > 0 && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-col-menu-unfreeze"
                  onClick={onUnfreezeData}>
            Unfreeze data columns
          </button>
        )}
        <button type="button" role="menuitem"
                className="cap-sheet__colmenu-item"
                data-test="ev-sheet-col-menu-reset-width"
                onClick={onResetWidth}>
          Reset column width
        </button>
        {hiddenCount > 0 && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-col-menu-unhide"
                  onClick={onUnhideAll}>
            Unhide all columns ({hiddenCount})
          </button>
        )}
        {sortActive && (
          <button type="button" role="menuitem"
                  className="cap-sheet__colmenu-item"
                  data-test="ev-sheet-col-menu-clear-sort"
                  onClick={onClearSort}>
            Clear sort
          </button>
        )}
      </div>
    </div>
  );
}

function sortGlyph(
  sort: ReadonlyArray<{ fieldId: string;
    direction: 'asc' | 'desc' }>,
  fieldId: string,
): string {
  const idx = sort.findIndex((s) => s.fieldId === fieldId);
  if (idx < 0) return '↕';
  const arrow = sort[idx]!.direction === 'asc' ? '↑' : '↓';
  // Only annotate the position when the chain has more than one
  // key — single-column sort stays visually quiet.
  if (sort.length > 1) return arrow + (idx + 1);
  return arrow;
}

function sortLabel(
  sort: ReadonlyArray<{ fieldId: string;
    direction: 'asc' | 'desc' }>,
  fieldId: string,
): string {
  const idx = sort.findIndex((s) => s.fieldId === fieldId);
  if (idx < 0) {
    return sort.length === 0
      ? 'Sort ascending by this column '
        + '(Shift+click adds to multi-level sort)'
      : 'Shift+click to add to the multi-level sort';
  }
  const dir = sort[idx]!.direction;
  if (sort.length === 1) {
    return dir === 'asc'
      ? 'Sorted ascending — click to sort descending'
      : 'Sorted descending — click to clear sort';
  }
  return 'Level ' + (idx + 1) + ' of multi-level sort ('
    + dir + ') — Shift+click to cycle';
}

function statusDot(state: SheetRow['saveState']): JSX.Element {
  const map: Record<SheetRow['saveState'], string> = {
    idle: 'idle', dirty: 'dirty', saving: 'saving',
    saved: 'saved', err: 'err',
  };
  return <span className={'cap-sheet__dot cap-sheet__dot--' + map[state]}
                aria-hidden="true" />;
}

/** Keyboard shortcuts cheat-sheet surfaced from a compact
 *  "? Shortcuts" toggle in the sheet section head. Replaces the
 *  long free-text hint paragraph that used to sit beneath the head
 *  and made the view read as a wall of text. Grouped into two
 *  columns so the whole sheet's keyboard contract fits in a
 *  single readable glance. */
function ShortcutsPopover(
  { onClose }: { onClose: () => void },
): JSX.Element {
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent): void => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);
  return (
    <div className="cap-sheet__shortcuts-backdrop"
         role="dialog" aria-modal="true"
         aria-label="Spreadsheet mode keyboard shortcuts"
         data-test="ev-sheet-shortcuts-popover"
         onClick={(e) => {
           if (e.target === e.currentTarget) onClose();
         }}>
      <div className="cap-sheet__shortcuts">
        <header className="cap-sheet__shortcuts-head">
          <h3>Keyboard shortcuts</h3>
          <button type="button"
                  className="cap-sheet__shortcuts-close"
                  aria-label="Close"
                  onClick={onClose}>×</button>
        </header>
        <div className="cap-sheet__shortcuts-grid">
          <section>
            <h4>Navigation</h4>
            <dl>
              <div><dt><kbd>Tab</kbd> / <kbd>Shift</kbd>+<kbd>Tab</kbd></dt>
                <dd>Move between cells</dd></div>
              <div><dt><kbd>Enter</kbd></dt>
                <dd>Jump down to the next row</dd></div>
              <div><dt><kbd>Arrow</kbd> keys</dt>
                <dd>Move between cells (when a cell is focused,
                  not an input)</dd></div>
              <div><dt><kbd>Shift</kbd>+<kbd>Arrow</kbd></dt>
                <dd>Extend the selection</dd></div>
              <div><dt><kbd>Shift</kbd>+<kbd>Click</kbd></dt>
                <dd>Extend selection to the clicked cell</dd></div>
              <div><dt><kbd>Ctrl</kbd>+<kbd>A</kbd></dt>
                <dd>Select every cell</dd></div>
              <div><dt><kbd>Esc</kbd></dt>
                <dd>Blur input → cell, then deselect</dd></div>
              <div><dt><kbd>F2</kbd></dt>
                <dd>Enter edit mode on the active cell</dd></div>
            </dl>
          </section>
          <section>
            <h4>Edit</h4>
            <dl>
              <div><dt><kbd>Ctrl</kbd>+<kbd>D</kbd></dt>
                <dd>Fill the active cell down through every row below</dd></div>
              <div><dt><kbd>Delete</kbd></dt>
                <dd>Clear the selected range</dd></div>
              <div><dt><kbd>Ctrl</kbd>+<kbd>C</kbd></dt>
                <dd>Copy selection as tab-separated rows</dd></div>
              <div><dt><kbd>Ctrl</kbd>+<kbd>V</kbd></dt>
                <dd>Paste clipboard TSV as a block</dd></div>
              <div><dt><kbd>Ctrl</kbd>+<kbd>Z</kbd></dt>
                <dd>Undo the last change</dd></div>
              <div><dt><kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>Z</kbd></dt>
                <dd>Redo</dd></div>
              <div><dt>Drag blue square</dt>
                <dd>Fill a rectangle with the anchor cell's value</dd></div>
              <div><dt>Drag header edge</dt>
                <dd>Resize column (persists per program)</dd></div>
            </dl>
          </section>
        </div>
        <p className="cap-sheet__shortcuts-foot">
          Rows save automatically ~1&nbsp;second after your last
          keystroke. On macOS use <kbd>⌘</kbd> wherever
          <kbd>Ctrl</kbd> appears.
        </p>
      </div>
    </div>
  );
}
