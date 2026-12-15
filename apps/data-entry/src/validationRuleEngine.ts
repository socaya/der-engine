/**
 * Proposal §2.8 & §3.4 — Offline DHIS2 Aggregate Validation Rule Evaluator
 * for the Web Data Entry app (`apps/data-entry`).
 *
 * Parity with `server/.../ValidationRuleEvaluator.java` and
 * `android/.../Validation.kt`: evaluates `#{de}` and `#{de.coc}` arithmetic
 * expressions across all 8 DHIS2 operators, respects missingValueStrategy,
 * and records any unsupported syntax or operators in `deferred[]` so DER
 * reports exact agreement vs. deferred checks.
 */

export interface Dhis2ValidationSide {
  readonly expression?: string;
  readonly description?: string;
  readonly missingValueStrategy?: string;
}

export interface Dhis2ValidationRule {
  readonly id: string;
  readonly displayName?: string;
  readonly name?: string;
  readonly importance?: string;
  readonly operator?: string;
  readonly leftSide?: Dhis2ValidationSide;
  readonly rightSide?: Dhis2ValidationSide;
}

export interface ValidationRuleViolation {
  readonly ruleId: string;
  readonly ruleName: string;
  readonly importance: string;
  readonly operator: string;
  readonly leftValue: number;
  readonly rightValue: number;
  readonly leftDescription: string;
  readonly rightDescription: string;
  readonly message: string;
}

export interface DeferredValidationRule {
  readonly ruleId: string;
  readonly ruleName: string;
  readonly reason: string;
}

export interface ValidationRuleEvalResult {
  readonly violations: ValidationRuleViolation[];
  readonly deferred: DeferredValidationRule[];
  readonly evaluatedCount: number;
}

const SUPPORTED_OPERATORS = new Set([
  'equal_to',
  'not_equal_to',
  'greater_than',
  'greater_than_or_equal_to',
  'less_than',
  'less_than_or_equal_to',
  'compulsory_pair',
  'exclusive_pair',
]);

const REF_RE = /#\{([A-Za-z0-9_]+)(?:\.([A-Za-z0-9_*]+))?\}/g;
const SAFE_ARITH_RE = /^[0-9+\-*/().\s]+$/;

function evaluateSide(
  side: Dhis2ValidationSide | undefined,
  cellValues: Map<string, number>,
  deTotals: Map<string, number>,
): { value: number | null; unsupported?: string; skipped?: boolean } {
  const expr = side?.expression?.trim();
  if (!expr) {
    return { value: null, unsupported: 'empty expression' };
  }
  // Reject non-aggregate functions (e.g. OUG{}, R{}, orgUnitGroup, etc.) cleanly as deferred
  if (/[A-Z]+\{/.test(expr) || /\b(d2:|if\s*\(|isNull|firstNonNull|greatest|least)\b/i.test(expr)) {
    return { value: null, unsupported: `unsupported expression syntax: ${expr}` };
  }

  const strategy = (side?.missingValueStrategy ?? 'SKIP_IF_ANY_VALUE_MISSING').toUpperCase();
  let totalRefs = 0;
  let missingRefs = 0;

  const replaced = expr.replace(REF_RE, (_match, deId: string, cocId?: string) => {
    totalRefs++;
    let found: number | undefined;
    if (cocId && cocId !== '*') {
      found = cellValues.get(`${deId}.${cocId}`);
    } else {
      found = deTotals.get(deId);
    }
    if (found === undefined || Number.isNaN(found)) {
      missingRefs++;
      return '0';
    }
    return String(found);
  });

  if (totalRefs > 0) {
    if (strategy === 'SKIP_IF_ALL_VALUES_MISSING' && missingRefs === totalRefs) {
      return { value: null, skipped: true };
    }
    if (strategy === 'SKIP_IF_ANY_VALUE_MISSING' && missingRefs > 0) {
      return { value: null, skipped: true };
    }
  }

  if (!SAFE_ARITH_RE.test(replaced)) {
    return { value: null, unsupported: `non-arithmetic token in '${expr}'` };
  }

  const num = parseArithmetic(replaced);
  if (num === null || !Number.isFinite(num)) {
    return { value: null, unsupported: `invalid arithmetic expression '${expr}'` };
  }
  return { value: num };
}

/** Recursive-descent arithmetic parser (+, -, *, /, unary -, parentheses). */
function parseArithmetic(input: string): number | null {
  let pos = 0;
  const len = input.length;

  function skipWs() {
    while (pos < len && /\s/.test(input[pos]!)) pos++;
  }

  function parseExpr(): number | null {
    let left = parseTerm();
    if (left === null) return null;
    while (true) {
      skipWs();
      const ch = input[pos];
      if (ch === '+' || ch === '-') {
        pos++;
        const right = parseTerm();
        if (right === null) return null;
        left = ch === '+' ? left + right : left - right;
      } else {
        break;
      }
    }
    return left;
  }

  function parseTerm(): number | null {
    let left = parseFactor();
    if (left === null) return null;
    while (true) {
      skipWs();
      const ch = input[pos];
      if (ch === '*' || ch === '/') {
        pos++;
        const right = parseFactor();
        if (right === null) return null;
        if (ch === '/' && right === 0) return null;
        left = ch === '*' ? left * right : left / right;
      } else {
        break;
      }
    }
    return left;
  }

  function parseFactor(): number | null {
    skipWs();
    if (pos >= len) return null;
    if (input[pos] === '-') {
      pos++;
      const inner = parseFactor();
      return inner === null ? null : -inner;
    }
    if (input[pos] === '+') {
      pos++;
      return parseFactor();
    }
    if (input[pos] === '(') {
      pos++;
      const inner = parseExpr();
      skipWs();
      if (inner === null || input[pos] !== ')') return null;
      pos++;
      return inner;
    }
    const start = pos;
    while (pos < len && /[0-9.]/.test(input[pos]!)) pos++;
    if (pos === start) return null;
    const n = Number(input.slice(start, pos));
    return Number.isNaN(n) ? null : n;
  }

  const out = parseExpr();
  skipWs();
  return pos === len ? out : null;
}

function compareSides(operator: string, left: number, right: number): boolean {
  const eps = 1e-9;
  switch (operator) {
    case 'equal_to': return Math.abs(left - right) <= eps;
    case 'not_equal_to': return Math.abs(left - right) > eps;
    case 'greater_than': return left > right + eps;
    case 'greater_than_or_equal_to': return left >= right - eps;
    case 'less_than': return left < right - eps;
    case 'less_than_or_equal_to': return left <= right + eps;
    default: return true;
  }
}

export function evaluateValidationRules(
  rules: readonly Dhis2ValidationRule[],
  cells: ReadonlyArray<{ deId: string; cocId: string; value: string }>,
): ValidationRuleEvalResult {
  const cellValues = new Map<string, number>();
  const deTotals = new Map<string, number>();

  for (const c of cells) {
    const trimmed = c.value.trim();
    if (trimmed === '') continue;
    const n = Number(trimmed);
    if (Number.isNaN(n)) continue;
    cellValues.set(`${c.deId}.${c.cocId}`, n);
    deTotals.set(c.deId, (deTotals.get(c.deId) ?? 0) + n);
  }

  const violations: ValidationRuleViolation[] = [];
  const deferred: DeferredValidationRule[] = [];
  let evaluatedCount = 0;

  for (const rule of rules) {
    const ruleName = rule.displayName || rule.name || rule.id;
    const op = (rule.operator ?? '').toLowerCase();
    if (!SUPPORTED_OPERATORS.has(op)) {
      deferred.push({ ruleId: rule.id, ruleName, reason: `unsupported operator '${rule.operator ?? ''}'` });
      continue;
    }

    const left = evaluateSide(rule.leftSide, cellValues, deTotals);
    const right = evaluateSide(rule.rightSide, cellValues, deTotals);
    if (left.unsupported || right.unsupported) {
      deferred.push({
        ruleId: rule.id,
        ruleName,
        reason: left.unsupported || right.unsupported || 'unsupported expression',
      });
      continue;
    }

    if (op === 'compulsory_pair') {
      evaluatedCount++;
      const lPresent = left.value !== null && !left.skipped;
      const rPresent = right.value !== null && !right.skipped;
      if (lPresent !== rPresent) {
        violations.push({
          ruleId: rule.id,
          ruleName,
          importance: rule.importance ?? 'MEDIUM',
          operator: op,
          leftValue: left.value ?? 0,
          rightValue: right.value ?? 0,
          leftDescription: rule.leftSide?.description ?? rule.leftSide?.expression ?? '',
          rightDescription: rule.rightSide?.description ?? rule.rightSide?.expression ?? '',
          message: `${ruleName}: both sides must be present together`,
        });
      }
      continue;
    }

    if (op === 'exclusive_pair') {
      evaluatedCount++;
      const lPresent = left.value !== null && !left.skipped;
      const rPresent = right.value !== null && !right.skipped;
      if (lPresent && rPresent) {
        violations.push({
          ruleId: rule.id,
          ruleName,
          importance: rule.importance ?? 'MEDIUM',
          operator: op,
          leftValue: left.value ?? 0,
          rightValue: right.value ?? 0,
          leftDescription: rule.leftSide?.description ?? rule.leftSide?.expression ?? '',
          rightDescription: rule.rightSide?.description ?? rule.rightSide?.expression ?? '',
          message: `${ruleName}: left and right sides are mutually exclusive`,
        });
      }
      continue;
    }

    if (left.skipped || right.skipped || left.value === null || right.value === null) {
      continue;
    }
    evaluatedCount++;
    if (!compareSides(op, left.value, right.value)) {
      violations.push({
        ruleId: rule.id,
        ruleName,
        importance: rule.importance ?? 'MEDIUM',
        operator: op,
        leftValue: left.value,
        rightValue: right.value,
        leftDescription: rule.leftSide?.description ?? rule.leftSide?.expression ?? '',
        rightDescription: rule.rightSide?.description ?? rule.rightSide?.expression ?? '',
        message: `${ruleName}: ${left.value} ${op.replace(/_/g, ' ')} ${right.value} failed`,
      });
    }
  }

  return { violations, deferred, evaluatedCount };
}
