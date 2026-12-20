import type { RuleEffectSet } from './ruleEngine';

/** Keep advisory messages separate from validation errors and save controls. */
export function RuleNotices({ effects }: { effects: RuleEffectSet }) {
  const notices = effects.notices ?? [];
  if (!notices.length && !effects.issues.length) return null;
  return (
    <div className="cap-strip cap-strip--info" role="status">
      {notices.map((text, i) => <div key={i}>{text}</div>)}
      {effects.issues.map((issue, i) => (
        <div key={issue.code + i}>Rule issue: {issue.message}</div>
      ))}
    </div>
  );
}
