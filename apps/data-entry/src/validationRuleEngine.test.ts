import { describe, expect, it } from 'vitest';
import { evaluateValidationRules, type Dhis2ValidationRule } from './validationRuleEngine';

describe('evaluateValidationRules (Proposal §2.8 / §3.4)', () => {
  it('detects cross-cell less_than_or_equal_to violation', () => {
    const rules: Dhis2ValidationRule[] = [{
      id: 'vr1',
      displayName: 'Positive tests <= Total tested',
      importance: 'HIGH',
      operator: 'less_than_or_equal_to',
      leftSide: { expression: '#{dePos.coc1}', missingValueStrategy: 'SKIP_IF_ANY_VALUE_MISSING' },
      rightSide: { expression: '#{deTot.coc1}', missingValueStrategy: 'SKIP_IF_ANY_VALUE_MISSING' },
    }];
    const res = evaluateValidationRules(rules, [
      { deId: 'dePos', cocId: 'coc1', value: '15' },
      { deId: 'deTot', cocId: 'coc1', value: '10' },
    ]);
    expect(res.evaluatedCount).toBe(1);
    expect(res.violations).toHaveLength(1);
    expect(res.violations[0]!.ruleId).toBe('vr1');
    expect(res.deferred).toHaveLength(0);
  });

  it('passes valid arithmetic expression summing disaggregations', () => {
    const rules: Dhis2ValidationRule[] = [{
      id: 'vr2',
      displayName: 'Male + Female == Total',
      operator: 'equal_to',
      leftSide: { expression: '#{deCases.cocM} + #{deCases.cocF}' },
      rightSide: { expression: '#{deTotal}' },
    }];
    const res = evaluateValidationRules(rules, [
      { deId: 'deCases', cocId: 'cocM', value: '12' },
      { deId: 'deCases', cocId: 'cocF', value: '18' },
      { deId: 'deTotal', cocId: 'HllvX50cXC0', value: '30' },
    ]);
    expect(res.violations).toHaveLength(0);
    expect(res.evaluatedCount).toBe(1);
  });

  it('records unsupported syntax cleanly in deferred[]', () => {
    const rules: Dhis2ValidationRule[] = [{
      id: 'vr3',
      displayName: 'OrgUnitGroup rule',
      operator: 'greater_than',
      leftSide: { expression: 'OUG{group1}' },
      rightSide: { expression: '0' },
    }];
    const res = evaluateValidationRules(rules, []);
    expect(res.violations).toHaveLength(0);
    expect(res.deferred).toHaveLength(1);
    expect(res.deferred[0]!.ruleId).toBe('vr3');
  });
});
