import type { Look } from '../browser/browser.ts';
import type { Stage, Walk, Walked } from './walk.ts';

export interface Replayed {
  /** `breaks`: it went wrong twice at the same place, where something was expected or the app itself failed. `unclear` proves nothing either way. */
  says: 'holds' | 'breaks' | 'unclear';
  why?: string;
  last?: Walked;
}

/** Does a walk twice from the start, with nothing of the first left for the second. */
export async function replay(stage: Stage, walk: Walk, signal?: AbortSignal, place?: Look): Promise<Replayed> {
  const seen: Walked[] = [];
  for (let i = 0; i < 2; i++) {
    try {
      seen.push(await stage.walk(walk, signal, place));
    } catch {
      signal?.throwIfAborted();
      return { says: 'unclear', why: 'The browser failed, so this could not be tried.' };
    }
  }
  return judge(seen[0]!, seen[1]!, walk);
}

export function judge(first: Walked, last: Walked, walk: Walk): Replayed {
  const [a, b] = [first.stopped, last.stopped];
  if (!a && !b) return walk.steps.some((s) => s.do.startsWith('expect') || s.do === 'callTool') ? { says: 'holds', last } : { says: 'unclear', why: 'It expects nothing, so it proves nothing.', last };
  if (!a || !b || a.step !== b.step || a.kind !== b.kind) return { says: 'unclear', why: `It went differently the second time. ${(a ?? b)!.why}`, last };
  return a.kind === 'do' ? { says: 'unclear', why: `Step ${a.step} could not be done. ${a.why}`, last } : { says: 'breaks', why: a.why, last };
}
