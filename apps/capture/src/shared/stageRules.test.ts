import { describe, expect, it, vi } from 'vitest';
import type { CaptureApi } from './types';
import { loadHiddenStages } from './stageRules';
import { evaluateRules, evaluateExpression } from './ruleEngine';
import { parseProgramRules } from './rules';

const rawRules = [{ id: 'rule', condition: "#{result} == 'negative'", programRuleActions: [
  { id: 'action', programRuleActionType: 'HIDEPROGRAMSTAGE', programStage: { id: 'followup' } }
] }];
const rawVariables = [{ id: 'v', name: 'result', programRuleVariableSourceType: 'DATAELEMENT_NEWEST_EVENT_PROGRAM_STAGE',
  programStage: { id: 'lab' }, dataElement: { id: 'result' } }];
const { rules, variables } = parseProgramRules(rawRules, rawVariables);
const history = [
  { eventUid: 'old', programStageUid: 'lab', occurredAt: '2026-01-01', dataValues: { result: 'positive' } },
  { eventUid: 'new', programStageUid: 'lab', occurredAt: '2026-01-03', dataValues: { result: 'negative' } },
  { eventUid: 'other', programStageUid: 'visit', occurredAt: '2026-01-04', dataValues: { result: 'positive' } },
];
describe('enrolment stage rules', () => {
  it('uses latest value in the declared stage and ignores other stages', () => {
    expect(evaluateRules(rules, variables, {}, 'visit', {history}).hiddenStageIds?.has('followup')).toBe(true);
    expect(evaluateRules(rules, variables, {}, 'visit', {history: history.slice(0,1)}).hiddenStageIds?.size).toBe(0);
  });
  it('does not turn missing context into a false value', () => {
    expect(evaluateExpression('!d2:hasValue(#{missing})', new Map()).kind).toBe('error');
  });
  it('loads only the selected enrolment and preserves rule output', async () => {
    const api = {
      listProgramRules: async () => rawRules,
      listProgramRuleVariables: async () => rawVariables,
      listProgramRuleActions: async () => [],
      listCaptureEnrollmentEvents: vi.fn(async () => ({events:history})),
      getCaptureEventDetail: async (uid: string) => ({ ...history.find(e => e.eventUid === uid), enrollmentUid:'enr' }),
    } as unknown as CaptureApi;
    expect((await loadHiddenStages(api, 'program', 'enr', {})).hidden.has('followup')).toBe(true);
    expect(api.listCaptureEnrollmentEvents).toHaveBeenCalledWith('enr');
  });
});
