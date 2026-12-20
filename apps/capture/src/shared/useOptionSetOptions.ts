import { useEffect, useState } from 'react';
import type { CaptureField } from './model';
import type { CaptureApi } from './types';

interface Choice {
  id?: string;
  code: string;
  displayName: string;
  sortOrder: number;
  restricted?: boolean;
}

// Cache only metadata. Each form or row applies its own rule effects.
const optionSetCache = new Map<string, Promise<readonly Choice[]>>();

export function useOptionSetOptions(
  api: CaptureApi, field: CaptureField, value: string, multiple = false,
): readonly Choice[] | null {
  const uid = field.optionSetId!;
  const [options, setOptions] = useState<readonly Choice[] | null>(null);
  useEffect(() => {
    let cancelled = false;
    let p = optionSetCache.get(uid);
    if (!p) {
      p = (async () => {
        const r = await api.getOptionSet(uid);
        if (!r) return [];
        return (r.options ?? [])
          .map((o, i) => ({
            id: o.id, code: o.code ?? o.id ?? '',
            displayName: o.displayName ?? o.name ?? o.code ?? '',
            sortOrder: o.sortOrder ?? i,
          }))
          .sort((a, b) => a.sortOrder - b.sortOrder);
      })();
      optionSetCache.set(uid, p);
    }
    p.then((opts) => { if (!cancelled) setOptions(opts); })
      .catch(() => { if (!cancelled) setOptions([]); });
    return () => { cancelled = true; };
  }, [uid, api]);
  const filter = field.optionFilter;
  if (!options || !filter) return options;
  // Preserve the operator's existing value when another answer changes
  // visibility. Never display a blank choice while saving a non-empty code.
  const current = new Set(multiple ? value.split(',').map(v => v.trim()) : [value]);
  const visible: Choice[] = [];
  for (const option of options) {
    if (option.id && !filter.hidden.has(option.id)
        && (!filter.shown || filter.shown.has(option.id))) {
      visible.push(option);
    } else if (current.has(option.code)) {
      visible.push({ ...option, restricted: true,
        displayName: option.displayName + ' (no longer available)' });
    }
  }
  return visible;
}
