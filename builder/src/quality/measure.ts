import { Stage, type Walk } from './walk.ts';
import type { Planted } from './planted.ts';
import { subjectOf } from './planted.ts';
import { replay } from './replay.ts';
import type { Session } from './session.ts';
import { tryPress } from './widget.ts';

export interface Measured {
  id: string;
  fault?: string /** For a broken app. */;
  found?: boolean;
  by?: string /** For a good app: what was said to be wrong and is not. */;
  falseBugs?: string[] /** It wasn't tried to the end, so it says nothing about false bugs. */;
  unfinished?: string;
}

/** Everything that the session counts as wrong, with the steps that show it. */
const claims = (s: Pick<Session, 'promises' | 'bugs'>) => [
  ...s.promises.flatMap((p) =>
    p.says === 'broken' && p.walk ? [{ title: `Not kept: ${p.promise}`, walk: p.walk }] : [],
  ),
  ...s.bugs.flatMap((b) => (b.says === 'confirmed' && b.walk ? [{ title: b.title, walk: b.walk }] : [])),
];

/**
 * Whether the known fault was found. A walk that breaks on the broken app and holds on the good one shows exactly the
 * difference between them, so nobody has to judge whether the right thing was meant.
 */
export async function measure(
  planted: Planted,
  session: Pick<Session, 'promises' | 'bugs' | 'widget' | 'unfinished'>,
  signal?: AbortSignal,
): Promise<Measured> {
  const all = claims(session),
    presses = session.widget.filter((w) => w.says === 'wrong'),
    open = session.unfinished ? { unfinished: session.unfinished } : {};
  if (!planted.fault)
    return {
      id: planted.id,
      falseBugs: [...all.map((c) => c.title), ...presses.map((w) => `${w.state}: ${w.why}`)],
      ...open,
    };
  const good = await subjectOf(planted, await planted.good());
  const stage = new Stage(good.web, good.manifest, good.examples);
  try {
    for (const { title, walk } of all)
      if ((await replay(stage, walk as Walk, signal)).says === 'holds')
        return { id: planted.id, fault: planted.fault, found: true, by: title };
    for (const { press, state } of presses)
      if (press && ['agrees', 'not comparable'].includes((await tryPress(stage, press, signal)).says))
        return { id: planted.id, fault: planted.fault, found: true, by: state };
    return { id: planted.id, fault: planted.fault, found: false, ...open };
  } finally {
    await stage.close();
  }
}

/** The mark of brief 019, for its 12 broken and 4 good apps. */
export function mark(all: Measured[]): {
  found: number;
  broken: number;
  falseBugs: number;
  good: number;
  reached: boolean;
} {
  const broken = all.filter((m) => m.fault),
    good = all.filter((m) => !m.fault && !m.unfinished);
  const found = broken.filter((m) => m.found).length,
    falseBugs = good.reduce((n, m) => n + m.falseBugs!.length, 0);
  return {
    found,
    broken: broken.length,
    falseBugs,
    good: good.length,
    reached: broken.length >= 12 && good.length >= 4 && found >= Math.ceil((broken.length * 10) / 12) && falseBugs <= 1,
  };
}
