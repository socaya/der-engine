import type { CaptureApi } from './types';
import { enrichRulesWithActions, parseProgramRules } from './rules';
import { evaluateRules, type RuleContext } from './ruleEngine';

/** Evaluate stage visibility using the current enrolment only. Existing
 * events remain readable when a stage is hidden. Keep metadata failures
 * explicit rather than assuming that a missing rule is false. */
export async function loadEnrollmentRuleContext(api: CaptureApi,
    enrollmentUid: string, attributes?: Readonly<Record<string, string>>): Promise<RuleContext> {
  const response = await api.listCaptureEnrollmentEvents(enrollmentUid);
  const history = await Promise.all(response.events.map(e => api.getCaptureEventDetail(e.eventUid)));
  if (history.some(e => e.enrollmentUid !== enrollmentUid)) throw new Error('Unexpected enrolment event');
  return { attributes, history };
}

export async function loadHiddenStages(api: CaptureApi, programUid: string,
    enrollmentUid: string, attributes: Readonly<Record<string, string>>) {
  const [rules, variables, actions, context] = await Promise.all([
    api.listProgramRules(programUid), api.listProgramRuleVariables(programUid),
    api.listProgramRuleActions(), loadEnrollmentRuleContext(api, enrollmentUid, attributes),
  ]);
  const parsed = parseProgramRules(enrichRulesWithActions(rules, actions), variables);
  const history = context.history ?? [];
  const latest = [...history].sort((a,b) => b.occurredAt.localeCompare(a.occurredAt)
    || b.eventUid.localeCompare(a.eventUid))[0];
  const effects = evaluateRules(parsed.rules, parsed.variables, latest?.dataValues ?? {},
    latest?.programStageUid ?? '', { ...context, occurredAt: latest?.occurredAt,
      currentEventUid: latest?.eventUid, currentStageUid: latest?.programStageUid });
  return { hidden: effects.hiddenStageIds ?? new Set<string>(),
    issues: [...parsed.issues, ...effects.issues] };
}

export async function loadStageEditorContext(api: CaptureApi, programUid: string,
    orgUnitUid: string, enrollmentUid: string, attributes?: Readonly<Record<string, string>>) {
  let resolved = attributes;
  if (!resolved) {
    const result = await api.listTrackerEntities(programUid, orgUnitUid, 500);
    for (const entity of result.trackedEntities ?? result.instances ?? []) {
      const uid = entity.trackedEntity ?? entity.trackedEntityInstance;
      if (!uid) continue;
      const enrollments = await api.listCaptureTeiEnrollments(uid, programUid);
      if (enrollments.enrollments.some(e => e.enrollmentUid === enrollmentUid)) {
        resolved = entity.attributes;
        break;
      }
    }
  }
  return loadEnrollmentRuleContext(api, enrollmentUid, resolved);
}
