/**
 * Shared helper for parsing a Quartz scheduled_job_run.detail JSON blob
 * into a safe Record. Used by every module that reads job detail: sync
 * activity shape, trigger summariser, queue entry counts, drilldown.
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */
export function parseDetailObject(detail: string | null | undefined): Record<string, unknown> {
  if (!detail) return {};
  try {
    const obj = JSON.parse(detail);
    return (obj && typeof obj === 'object') ? obj as Record<string, unknown> : {};
  } catch {
    return {};
  }
}
