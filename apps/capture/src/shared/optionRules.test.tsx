import { RuleNotices } from './RuleNotices';
import { describe, expect, it, vi } from 'vitest';
import { render, waitFor } from '@testing-library/react';
import type { CaptureField } from './model';
import type { CaptureApi } from './types';
import { parseProgramRules, type RawProgramRuleAction } from './rules';
import { evaluateRules, applyRuleEffectsToSections } from './ruleEngine';
import { SheetCell } from './SheetCell';

const field: CaptureField = {
  id: 'de', fieldRef: 'de', domain: 'EVENT_DATA_ELEMENT', valueType: 'TEXT',
  label: 'de', description: null, required: false, readonly: false,
  optionSetId: 'set1', sortOrder: 0, sectionId: null,
  renderType: 'DEFAULT', allowFutureDate: false,
};
function effects(actions: RawProgramRuleAction[], condition = 'true') {
  const { rules } = parseProgramRules([{ id: 'r', condition,
    programRuleActions: actions.map(a => ({ dataElement: { id: 'de' }, ...a })) }], []);
  return evaluateRules(rules, [], {});
}
function group(type: string, ...ids: string[]) {
  return { id: ids.join('-'), programRuleActionType: type,
    optionGroup: { options: ids.map(id => ({ id })) } };
}
const hide = { id: 'h', programRuleActionType: 'HIDEOPTION', option: { id: 'b' } };

describe('Capture option visibility', () => {
  it('unions show groups, gives hides priority and isolates rows sharing a cache', async () => {
    const api = { getOptionSet: vi.fn(async () => ({ id: 'set1',
      options: ['a','b','c','d','e'].map(id => ({ id, code: id.toUpperCase() })) })) } as unknown as CaptureApi;
    const actions = [hide, group('SHOWOPTIONGROUP', 'a', 'b'),
      group('SHOWOPTIONGROUP', 'c', 'd'), group('HIDEOPTIONGROUP', 'c')];
    const rows = ['true', 'false'].map(condition => effects(actions, condition));
    const view = render(<>{rows.map((row, i) =>
      <SheetCell key={i} api={api} value="" onChange={() => {}}
        field={{ ...field, optionFilter: row.optionFilters?.get('de') }} />)}</>);
    await waitFor(() => expect(view.getAllByRole('combobox')).toHaveLength(2));
    const codes = view.getAllByRole('combobox').map(el =>
      Array.from((el as HTMLSelectElement).options, o => o.value));
    expect(codes).toEqual([['', 'A', 'D'], ['', 'A', 'B', 'C', 'D', 'E']]);
    expect(api.getOptionSet).toHaveBeenCalledTimes(1);
    view.unmount();
  });

  it('applies form rules to the target only and restores choices on re-evaluation', () => {
    const form = [{ id: 'sec', displayName: '', sortOrder: 0, renderType: 'LISTING' as const,
      fields: [field, { ...field, id: 'other' }] }];
    const result = applyRuleEffectsToSections(form, effects([hide]));
    expect(result[0].fields[0].optionFilter?.hidden.has('b')).toBe(true);
    expect(result[0].fields[1].optionFilter).toBeUndefined();
    expect(applyRuleEffectsToSections(form, effects([hide], 'false'))).toBe(form);
  });

  it('reports unresolved group membership without suppressing valid actions', () => {
    const result = effects([{ id: 'g', programRuleActionType: 'SHOWOPTIONGROUP',
      optionGroup: { id: 'missing' } }, hide]);
    expect(result.issues[0].code).toBe('RULE_ACTION_NOT_APPLIED');
    expect(result.optionFilters?.get('de')?.shown).toBeUndefined();
    expect(result.optionFilters?.get('de')?.hidden.has('b')).toBe(true);
  });
});

describe('Capture advisory actions', () => {
  it('renders display actions and follow-up instructions without mutations', () => {
    const result = effects([
      { id: '1', programRuleActionType: 'DISPLAYTEXT', content: 'Review results' },
      { id: '2', programRuleActionType: 'DISPLAYKEYVALUEPAIR', content: 'Count', data: '0' },
      { id: '3', programRuleActionType: 'CREATEEVENT', programStage: { id: 'stage2' },
        content: 'Return in seven days' },
    ]);
    const view = render(<RuleNotices effects={result} />);
    expect(view.getByText('Review results')).toBeTruthy();
    expect(view.getByText('Count: 0')).toBeTruthy();
    expect(view.getByText(/stage2 .*not created.*Return in seven days/)).toBeTruthy();
    expect(result.warnings).toHaveLength(0);
    expect(result.assignedValues.size).toBe(0);
    view.rerender(<RuleNotices effects={effects([], 'false')} />);
    expect(view.queryByRole('status')).toBeNull();
  });

  it('does not display an unsupported expression as a calculated value', () => {
    const result = effects([{ id: '1', programRuleActionType: 'DISPLAYKEYVALUEPAIR',
      content: 'Count', data: 'd2:unknown()' }]);
    expect(result.notices).toHaveLength(0);
    expect(result.issues[0].code).toBe('RULE_ACTION_NOT_APPLIED');
  });
});

it('applies stage-specific actions only to the current stage', () => {
  const { rules } = parseProgramRules([{ id: 'r', condition: 'true',
    programStage: { id: 'visit' },
    programRuleActions: [{ ...hide, dataElement: { id: 'de' } }] }], []);
  expect(evaluateRules(rules, [], {}, 'visit').optionFilters?.has('de')).toBe(true);
  expect(evaluateRules(rules, [], {}, 'followUp').optionFilters?.has('de')).toBe(false);
});

it('keeps a restricted saved choice visible without allowing reselection', async () => {
  const api = { getOptionSet: async () => ({ id: 'saved',
    options: [{ id: 'b', code: 'B', displayName: 'Beta' }] }) } as unknown as CaptureApi;
  const change = vi.fn();
  const view = render(<SheetCell api={api} value="B" onChange={change}
    field={{ ...field, optionSetId: 'saved', optionFilter: effects([hide]).optionFilters?.get('de') }} />);
  const option = await view.findByText('Beta (no longer available)') as HTMLOptionElement;
  expect(option.selected).toBe(true);
  expect(option.disabled).toBe(true);
  expect(change).not.toHaveBeenCalled();
});
