import type {
  CaptureField, CaptureFormSection, CaptureParseIssue, OptionFilter,
  CaptureProgramRule, CaptureProgramRuleVariable, CaptureRuleAction,
} from './model';

/**
 * Program-rule evaluator for the unified Capture app
 * (requirements doc §11 PR-002/PR-003, §7.4 Rules engine
 * acceptance matrix).
 *
 * <p>Design goals</p>
 *   • Deterministic: pure function of (rules, variables, values).
 *   • Safe: rules with unsupported expressions are skipped and
 *     surface an issue; they never silently misapply (§PR-004,
 *     §PR-008).
 * <p>Expression grammar (subset of the DHIS2 rule language):</p>
 * <pre>
 *   expr    := or
 *   or      := and ('||' and)*
 *   and     := not ('&&' not)*
 *   not     := '!' not | cmp
 *   cmp     := unary (('==' | '!=' | '<' | '<=' | '>' | '>=') unary)?
 *   unary   := '-' unary | primary
 *   primary := number | string | bool | var | fn | '(' expr ')'
 *   var     := '#{' ident '}'
 *   fn      := 'd2:hasValue' '(' var ')'
 * </pre>
 */

export interface RuleWarning {
  readonly ruleId: string;
  readonly severity: 'warning' | 'error';
  readonly message: string;
  readonly fieldId: string | null;
}

type Filters = Map<string, { hidden: Set<string>; shown?: Set<string> }>;

export interface RuleEffectSet {
  readonly hiddenStageIds?: ReadonlySet<string>;
  readonly notices?: readonly string[];
  readonly optionFilters?: ReadonlyMap<string, OptionFilter>;
  readonly hiddenFieldIds: ReadonlySet<string>;
  readonly hiddenSectionIds: ReadonlySet<string>;
  readonly mandatoryFieldIds: ReadonlySet<string>;
  /** Values produced by ASSIGN actions, keyed by dataElement/TEA UID.
   *  Consumers merge these into the row's typed values before
   *  rendering + persistence (DHIS2 parity: ASSIGN writes into
   *  the cell that referenced data element). */
  readonly assignedValues: ReadonlyMap<string, string>;
  readonly warnings: readonly RuleWarning[];
  readonly issues: readonly CaptureParseIssue[];
}

const EMPTY_EFFECTS: RuleEffectSet = {
  hiddenFieldIds: new Set(),
  hiddenSectionIds: new Set(),
  mandatoryFieldIds: new Set(),
  assignedValues: new Map(),
  warnings: [],
  issues: [],
};

export interface RuleHistoryEvent {
  readonly eventUid: string;
  readonly programStageUid: string;
  readonly occurredAt: string;
  readonly dataValues: Readonly<Record<string, string>>;
}

export interface RuleContext {
  readonly attributes?: Readonly<Record<string, string>>;
  readonly history?: readonly RuleHistoryEvent[];
  readonly currentStageUid?: string;
  readonly currentEventUid?: string | null;
  readonly occurredAt?: string;
}

function resolveVariable(v: CaptureProgramRuleVariable,
    values: Readonly<Record<string, string>>, context?: RuleContext): string | undefined {
  if (v.source === 'DATAELEMENT_CURRENT_EVENT' && v.dataElementId) {
    return values[v.dataElementId] ?? '';
  }
  if (v.source === 'TEI_ATTRIBUTE' && v.trackedEntityAttributeId && context?.attributes) {
    return context.attributes[v.trackedEntityAttributeId] ?? '';
  }
  if (!context?.history || !v.dataElementId ||
      !['DATAELEMENT_PREVIOUS_EVENT', 'DATAELEMENT_NEWEST_EVENT_PROGRAM',
        'DATAELEMENT_NEWEST_EVENT_PROGRAM_STAGE'].includes(v.source)) return undefined;
  if (v.source === 'DATAELEMENT_PREVIOUS_EVENT' && !context.occurredAt) return undefined;
  const events = context.history.filter(e => e.eventUid !== context.currentEventUid
    && (v.source !== 'DATAELEMENT_NEWEST_EVENT_PROGRAM_STAGE' || e.programStageUid === v.programStageId)
    && (v.source !== 'DATAELEMENT_PREVIOUS_EVENT' || e.occurredAt < context.occurredAt!)
    && Object.hasOwn(e.dataValues, v.dataElementId!));
  if (v.source !== 'DATAELEMENT_PREVIOUS_EVENT' && context.occurredAt
      && context.currentStageUid && Object.hasOwn(values, v.dataElementId)
      && (v.source !== 'DATAELEMENT_NEWEST_EVENT_PROGRAM_STAGE' || context.currentStageUid === v.programStageId)) {
    events.push({ eventUid: context.currentEventUid ?? '', programStageUid: context.currentStageUid,
      occurredAt: context.occurredAt, dataValues: values });
  }
  events.sort((a,b) => b.occurredAt.localeCompare(a.occurredAt) || b.eventUid.localeCompare(a.eventUid));
  return events[0]?.dataValues[v.dataElementId] ?? '';
}

export function evaluateRules(
  rules: readonly CaptureProgramRule[],
  variables: readonly CaptureProgramRuleVariable[],
  values: Readonly<Record<string, string>>,
  stageUid?: string,
  context?: RuleContext,
): RuleEffectSet {
  if (rules.length === 0) return EMPTY_EFFECTS;

  const hiddenStageIds = new Set<string>();
  const notices: string[] = [];
  const optionFilters: Filters = new Map();
  const hiddenFieldIds = new Set<string>();
  const hiddenSectionIds = new Set<string>();
  const mandatoryFieldIds = new Set<string>();
  const assignedValues = new Map<string, string>();
  const warnings: RuleWarning[] = [];
  const issues: CaptureParseIssue[] = [];

  const varLookup = new Map<string, { value: string; hasValue: boolean }>();
  for (const v of variables) {
    const raw = resolveVariable(v, values, context);
    if (raw === undefined) {
      issues.push({ severity: 'warning', code: 'RULE_VAR_SOURCE_UNSUPPORTED',
        message: `Variable "${v.name}" (${v.source}) has no available context`,
        path: 'programRuleVariables[' + v.id + ']' });
    } else {
      varLookup.set(v.name, { value: raw, hasValue: raw.trim() !== '' });
    }
  }

  for (const rule of rules) {
    if (stageUid !== undefined && rule.programStageId && rule.programStageId !== stageUid) continue;
    if (rule.condition.trim() === '') continue;
    const result = evaluateExpression(rule.condition, varLookup);
    if (result.kind === 'error') {
      issues.push({ severity: 'warning', code: 'RULE_EXPR_UNSUPPORTED',
        message: `Rule "${rule.name}" (${rule.id}) uses an expression `
          + 'the G3-2 engine cannot evaluate: ' + result.reason,
        path: 'programRules[' + rule.id + '].condition' });
      continue;
    }
    if (!result.value) continue;
    for (const action of rule.actions) applyAction(action, rule,
      hiddenFieldIds, hiddenSectionIds, mandatoryFieldIds, assignedValues,
      hiddenStageIds, notices, optionFilters, warnings, issues, varLookup);
  }

  return { hiddenStageIds, notices, optionFilters, hiddenFieldIds, hiddenSectionIds, mandatoryFieldIds,
    assignedValues, warnings, issues };
}

function applyAction(
  action: CaptureRuleAction,
  rule: CaptureProgramRule,
  hiddenFieldIds: Set<string>,
  hiddenSectionIds: Set<string>,
  mandatoryFieldIds: Set<string>,
  assignedValues: Map<string, string>,
  hiddenStageIds: Set<string>,
  notices: string[],
  optionFilters: Filters,
  warnings: RuleWarning[],
  issues: CaptureParseIssue[],
  varLookup: ReadonlyMap<string, { value: string; hasValue: boolean }>,
): void {
  switch (action.type) {
    case 'HIDEFIELD': {
      const target = action.dataElementId ?? action.trackedEntityAttributeId;
      if (target) hiddenFieldIds.add(target);
      return;
    }
    case 'HIDESECTION': {
      if (action.programStageSectionId) {
        hiddenSectionIds.add(action.programStageSectionId);
      }
      return;
    }
    case 'SETMANDATORYFIELD': {
      const target = action.dataElementId ?? action.trackedEntityAttributeId;
      if (target) mandatoryFieldIds.add(target);
      return;
    }
    case 'SHOWWARNING':
    case 'WARNINGONCOMPLETE':
    case 'SHOWERROR':
    case 'ERRORONCOMPLETE': {
      const severity: 'warning' | 'error' =
        action.type === 'SHOWERROR' || action.type === 'ERRORONCOMPLETE'
          ? 'error' : 'warning';
      const extra = action.data
        ? ' (' + describeData(action.data, varLookup) + ')'
        : '';
      warnings.push({
        ruleId: rule.id,
        severity,
        message: (action.content ?? rule.name) + extra,
        fieldId: action.dataElementId
          ?? action.trackedEntityAttributeId
          ?? null,
      });
      return;
    }
    case 'ASSIGN': {
      // DHIS2 ASSIGN writes a computed value into the targeted
      // dataElement (or TEA). action.data holds the expression,
      // action.dataElementId / trackedEntityAttributeId holds the
      // write target. Last ASSIGN wins when the same target appears
      // in multiple rules — matches DHIS2's priority-ordered eval.
      const target = action.dataElementId
        ?? action.trackedEntityAttributeId;
      if (!target) {
        issues.push({ severity: 'warning',
          code: 'RULE_ASSIGN_NO_TARGET',
          message: `ASSIGN rule "${rule.name}" has no target field`,
          path: 'programRules[' + rule.id + '].actions['
            + action.id + ']' });
        return;
      }
      if (!action.data) {
        // Bare ASSIGN with no expression: clear the cell.
        assignedValues.set(target, '');
        return;
      }
      const r = evaluateExpression(action.data, varLookup);
      if (r.kind !== 'ok') {
        issues.push({ severity: 'warning',
          code: 'RULE_ASSIGN_EXPR_UNSUPPORTED',
          message: `ASSIGN rule "${rule.name}" could not evaluate its `
            + 'expression: ' + r.reason,
          path: 'programRules[' + rule.id + '].actions['
            + action.id + ']' });
        return;
      }
      assignedValues.set(target, typeof r.value === 'string'
        ? r.value
        : typeof r.value === 'boolean' ? (r.value ? 'true' : 'false')
        : String(r.value));
      return;
    }
    case 'DISPLAYTEXT':
    case 'DISPLAYKEYVALUEPAIR': {
      const result = action.data ? evaluateExpression(action.data, varLookup) : null;
      if (result && result.kind !== 'ok') {
        issues.push({ severity: 'warning', code: 'RULE_ACTION_NOT_APPLIED',
          message: 'Cannot evaluate display value for ' + rule.name,
          path: 'programRules[' + rule.id + '].actions[' + action.id + ']' });
        return;
      }
      const label = action.content ?? rule.name;
      const separator = action.type === 'DISPLAYKEYVALUEPAIR' ? ': ' : ' ';
      notices.push(result ? label + separator + String(result.value) : label);
      return;
    }
    case 'CREATEEVENT': {
      // Match the workflow evaluator: re-evaluating a form must never write an event.
      const stage = action.programStageId ? ' in stage ' + action.programStageId : '';
      notices.push('Suggested follow-up event' + stage + ' (not created): '
        + (action.content ?? rule.name));
      return;
    }
    case 'HIDEOPTION':
    case 'HIDEOPTIONGROUP':
    case 'SHOWOPTIONGROUP': {
      const target = action.dataElementId ?? action.trackedEntityAttributeId;
      const ids = action.optionIds;
      if (!target || !ids?.length || ids.some(id => !id)) {
        issues.push({ severity: 'warning', code: 'RULE_ACTION_NOT_APPLIED',
          message: action.type + ' requires a field and resolved option IDs',
          path: 'programRules[' + rule.id + '].actions[' + action.id + ']' });
        return;
      }
      const filter = optionFilters.get(target) ?? { hidden: new Set<string>(), shown: undefined };
      // Combine active show groups. Explicit hides win regardless of priority.
      const set = action.type === 'SHOWOPTIONGROUP'
        ? (filter.shown ??= new Set<string>()) : filter.hidden;
      for (const id of ids) set.add(id);
      optionFilters.set(target, filter);
      return;
    }
    case 'HIDEPROGRAMSTAGE':
      if (action.programStageId) {
        hiddenStageIds.add(action.programStageId);
        return;
      }
      issues.push({ severity: 'warning', code: 'RULE_ACTION_NOT_APPLIED',
        message: 'HIDEPROGRAMSTAGE requires a target stage',
        path: 'programRules[' + rule.id + '].actions[' + action.id + ']' });
      return;
    case 'UNKNOWN':
    default:
      issues.push({ severity: 'warning', code: 'RULE_ACTION_NOT_APPLIED',
        message: `Action ${action.type} on rule "${rule.name}" is not `
          + 'applied in Capture',
        path: 'programRules[' + rule.id + '].actions[' + action.id + ']' });
  }
}

/** Evaluate the {@code data} payload of a warning/error action and
 *  render it for display. Falls back to the raw text if the data
 *  expression can't be evaluated — the warning is still useful. */
function describeData(
  data: string,
  varLookup: ReadonlyMap<string, { value: string; hasValue: boolean }>,
): string {
  const r = evaluateExpression(data, varLookup);
  if (r.kind === 'ok') return typeof r.value === 'string'
    ? r.value : String(r.value);
  return data;
}

/* ─── Expression evaluator ─────────────────────────────────── */

type Token =
  | { kind: 'num'; value: number }
  | { kind: 'str'; value: string }
  | { kind: 'bool'; value: boolean }
  | { kind: 'var'; value: string }
  | { kind: 'fn'; value: string }
  | { kind: 'op'; value: string };

interface EvalOk { kind: 'ok'; value: number | string | boolean }
interface EvalErr { kind: 'error'; reason: string }
type EvalResult = EvalOk | EvalErr;

export function evaluateExpression(
  expr: string,
  variables: ReadonlyMap<string, { value: string; hasValue: boolean }>,
): EvalResult {
  let tokens: readonly Token[];
  try {
    tokens = tokenize(expr);
  } catch (err) {
    return { kind: 'error', reason: (err as Error).message };
  }
  const parser = { pos: 0, tokens };
  let value: EvalResult;
  try {
    value = parseOr(parser, variables);
  } catch (err) {
    return { kind: 'error', reason: (err as Error).message };
  }
  if (parser.pos !== tokens.length) {
    return { kind: 'error',
      reason: 'trailing tokens after expression' };
  }
  return value;
}

function tokenize(expr: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  while (i < expr.length) {
    const c = expr[i]!;
    if (/\s/.test(c)) { i++; continue; }
    if (c === '(' || c === ')') {
      tokens.push({ kind: 'op', value: c }); i++; continue;
    }
    if (c === '!' || c === '=' || c === '<' || c === '>'
        || c === '&' || c === '|') {
      const two = expr.slice(i, i + 2);
      if (['==', '!=', '<=', '>=', '&&', '||'].includes(two)) {
        tokens.push({ kind: 'op', value: two }); i += 2; continue;
      }
      if (c === '!' || c === '<' || c === '>') {
        tokens.push({ kind: 'op', value: c }); i++; continue;
      }
      throw new Error('unexpected character: ' + c);
    }
    if (c === '-' || c === '+') {
      tokens.push({ kind: 'op', value: c }); i++; continue;
    }
    if (c === "'" || c === '"') {
      const quote = c; let j = i + 1;
      while (j < expr.length && expr[j] !== quote) j++;
      if (j === expr.length) throw new Error('unterminated string');
      tokens.push({ kind: 'str', value: expr.slice(i + 1, j) });
      i = j + 1; continue;
    }
    if (/\d/.test(c)) {
      let j = i;
      while (j < expr.length && /[\d.]/.test(expr[j]!)) j++;
      const n = Number(expr.slice(i, j));
      if (!Number.isFinite(n)) throw new Error('bad number');
      tokens.push({ kind: 'num', value: n });
      i = j; continue;
    }
    if (c === '#' && expr[i + 1] === '{') {
      let j = i + 2;
      while (j < expr.length && expr[j] !== '}') j++;
      if (j === expr.length) throw new Error('unterminated #{...}');
      tokens.push({ kind: 'var', value: expr.slice(i + 2, j) });
      i = j + 1; continue;
    }
    if (/[a-zA-Z_]/.test(c)) {
      let j = i;
      while (j < expr.length && /[a-zA-Z0-9_:]/.test(expr[j]!)) j++;
      const ident = expr.slice(i, j);
      if (ident === 'true' || ident === 'false') {
        tokens.push({ kind: 'bool', value: ident === 'true' });
      } else if (ident.includes(':')) {
        tokens.push({ kind: 'fn', value: ident });
      } else {
        throw new Error('unknown identifier: ' + ident);
      }
      i = j; continue;
    }
    throw new Error('unexpected character: ' + c);
  }
  return tokens;
}

interface Parser { pos: number; tokens: readonly Token[] }

function peek(p: Parser): Token | null {
  return p.tokens[p.pos] ?? null;
}
function consume(p: Parser): Token {
  const t = p.tokens[p.pos];
  if (!t) throw new Error('unexpected end of expression');
  p.pos++;
  return t;
}

function parseOr(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  let left = parseAnd(p, vars);
  while (left.kind === 'ok' && peek(p)?.value === '||') {
    consume(p);
    const right = parseAnd(p, vars);
    if (right.kind === 'error') return right;
    left = { kind: 'ok', value: toBool(left.value) || toBool(right.value) };
  }
  return left;
}

function parseAnd(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  let left = parseNot(p, vars);
  while (left.kind === 'ok' && peek(p)?.value === '&&') {
    consume(p);
    const right = parseNot(p, vars);
    if (right.kind === 'error') return right;
    left = { kind: 'ok', value: toBool(left.value) && toBool(right.value) };
  }
  return left;
}

function parseNot(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  if (peek(p)?.value === '!') {
    consume(p);
    const r = parseNot(p, vars);
    if (r.kind === 'error') return r;
    return { kind: 'ok', value: !toBool(r.value) };
  }
  return parseCmp(p, vars);
}

function parseCmp(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  const left = parseUnary(p, vars);
  if (left.kind === 'error') return left;
  const op = peek(p);
  if (op && (op.value === '==' || op.value === '!='
      || op.value === '<' || op.value === '<='
      || op.value === '>' || op.value === '>=')) {
    consume(p);
    const right = parseUnary(p, vars);
    if (right.kind === 'error') return right;
    return compare(op.value, left.value, right.value);
  }
  return left;
}

function parseUnary(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  if (peek(p)?.value === '-') {
    consume(p);
    const r = parsePrimary(p, vars);
    if (r.kind === 'error') return r;
    const n = toNum(r.value);
    if (n === null) return { kind: 'error',
      reason: 'cannot negate non-numeric value' };
    return { kind: 'ok', value: -n };
  }
  return parsePrimary(p, vars);
}

function parsePrimary(p: Parser, vars:
    ReadonlyMap<string, { value: string; hasValue: boolean }>): EvalResult {
  const t = consume(p);
  if (t.kind === 'num') return { kind: 'ok', value: t.value };
  if (t.kind === 'str') return { kind: 'ok', value: t.value };
  if (t.kind === 'bool') return { kind: 'ok', value: t.value };
  if (t.kind === 'var') {
    const v = vars.get(t.value);
    if (!v) return { kind: 'error',
      reason: 'unknown variable #{' + t.value + '}' };
    return { kind: 'ok', value: v.value };
  }
  if (t.kind === 'fn') {
    return evalFunction(t.value, p, vars);
  }
  if (t.value === '(') {
    const inner = parseOr(p, vars);
    if (inner.kind === 'error') return inner;
    const close = consume(p);
    if (close.value !== ')') return { kind: 'error',
      reason: 'missing )' };
    return inner;
  }
  return { kind: 'error',
    reason: 'unexpected token: ' + JSON.stringify(t) };
}

function evalFunction(
  name: string, p: Parser,
  vars: ReadonlyMap<string, { value: string; hasValue: boolean }>,
): EvalResult {
  if (name !== 'd2:hasValue') {
    return { kind: 'error', reason: 'unsupported function: ' + name };
  }
  const open = consume(p);
  if (open.value !== '(') return { kind: 'error',
    reason: 'expected ( after ' + name };
  const varTok = consume(p);
  if (varTok.kind !== 'var') return { kind: 'error',
    reason: 'd2:hasValue expects a #{var} argument' };
  const close = consume(p);
  if (close.value !== ')') return { kind: 'error',
    reason: 'missing ) for d2:hasValue' };
  const v = vars.get(varTok.value);
  return v ? { kind: 'ok', value: v.hasValue } : { kind: 'error', reason: 'unknown variable #{' + varTok.value + '}' };
}

function compare(op: string, a: EvalOk['value'], b: EvalOk['value']):
    EvalResult {
  // If either side is a number OR both parse as numbers, coerce.
  const na = toNum(a); const nb = toNum(b);
  const bothNum = na !== null && nb !== null;
  const l: number | string | boolean = bothNum ? na! : a;
  const r: number | string | boolean = bothNum ? nb! : b;
  switch (op) {
    case '==': return { kind: 'ok', value: l === r };
    case '!=': return { kind: 'ok', value: l !== r };
    case '<':  return { kind: 'ok', value: (l as number) < (r as number) };
    case '<=': return { kind: 'ok', value: (l as number) <= (r as number) };
    case '>':  return { kind: 'ok', value: (l as number) > (r as number) };
    case '>=': return { kind: 'ok', value: (l as number) >= (r as number) };
    default:   return { kind: 'error', reason: 'unknown operator ' + op };
  }
}

function toBool(v: number | string | boolean): boolean {
  if (typeof v === 'boolean') return v;
  if (typeof v === 'number') return v !== 0;
  return v.trim() !== '' && v !== 'false' && v !== '0';
}

function toNum(v: number | string | boolean): number | null {
  if (typeof v === 'number') return v;
  if (typeof v === 'boolean') return v ? 1 : 0;
  if (v.trim() === '') return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

/* ─── Effect application ───────────────────────────────────── */

/** Strip hidden fields / hidden sections from the parsed form and
 *  promote mandatory flags per the effect set. Returns a brand
 *  new sections array so the React form never mutates in place
 *  (§FR-009 — preserve focus, scroll position + values on rule
 *  changes). */
export function applyRuleEffectsToSections(
  sections: readonly CaptureFormSection[],
  effects: RuleEffectSet,
): readonly CaptureFormSection[] {
  const { hiddenFieldIds, hiddenSectionIds, mandatoryFieldIds } = effects;
  if (hiddenFieldIds.size === 0 && hiddenSectionIds.size === 0
      && mandatoryFieldIds.size === 0 && !effects.optionFilters?.size) {
    return sections;
  }
  const out: CaptureFormSection[] = [];
  for (const s of sections) {
    if (s.id && hiddenSectionIds.has(s.id)) continue;
    const fields: CaptureField[] = [];
    for (const f of s.fields) {
      if (hiddenFieldIds.has(f.id)) continue;
      const mandatoryOverride = mandatoryFieldIds.has(f.id);
      const optionFilter = effects.optionFilters?.get(f.id);
      if (optionFilter || (mandatoryOverride && !f.required)) {
        fields.push({ ...f, optionFilter, required: mandatoryOverride || f.required });
      } else {
        fields.push(f);
      }
    }
    out.push({ ...s, fields });
  }
  return out;
}
