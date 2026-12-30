import type { Compared } from './widget.ts';
import type { FaultResult } from './faults.ts';
import type { Walk } from './walk.ts';

/** What every app has to do, whatever was agreed. A bug names one of these or a promise. */
export const RULES = {
  kept: 'What was saved is still there later, and nothing is lost or mixed up.',
  true: 'What is shown is true: numbers, days, names and totals fit what is saved.',
  works: 'Every control does what its words say.',
  goes_on: 'The app never crashes, hangs or shows an error to nobody.',
  says_so: 'When something fails or is empty, the app says so in plain words.',
  widget: 'The widget shows the same truth as the app, and a press counts once.',
  readable: 'Everything can be read and reached on a phone.',
} as const;
export type Rule = keyof typeof RULES;

export const LOOKS = {
  glance: 'The most important thing on the first screen is clearly the largest and is understood in a second.',
  crafted: 'Nothing is cut off, squeezed, overlapping or empty for no reason.',
  calm: 'The screen is calm: few things, clear groups, enough space.',
  words: 'All texts are short, plain and right, without technical terms or filler.',
  own: 'The app has a picture or an idea of its own that fits its subject.',
  family: 'App and widget look like one thing: the same shapes, colors and lettering.',
  widget_glance: 'The widget says its one thing in a second, without the app.',
  empty: 'With nothing saved, app and widget still look finished and say what to do.',
} as const;
export type Look = keyof typeof LOOKS;

export interface PromiseResult {
  promise: string;
  says: 'kept' | 'broken' | 'could not tell';
  why?: string;
  walk?: Walk;
  png?: Uint8Array;
}
export interface Bug {
  title: string;
  severity: 'serious' | 'small';
  about: 'app' | 'widget';
  because: string;
  /** `confirmed` broke twice in a replay. All else is only a note. */
  says: 'confirmed' | 'note';
  found: 'by using it' | 'by reading it' | 'by code';
  why?: string;
  walk?: Walk;
  png?: Uint8Array;
}
export interface Judged {
  /** The first problem of today's checks. `made before`: a rule that says nothing about whether the app works. */
  checks: { passed: boolean; group?: string; problems: string[] };
  promises: PromiseResult[];
  bugs: Bug[];
  widget: Compared[];
  faults: (FaultResult & { promise: string })[];
  /** Not everything was tried: there was no agent, or it stopped early. */
  unfinished?: string;
}
export type Verdict = 'works' | 'works with problems' | 'broken' | 'could not tell';

/** Checks that show a fault in the app when they fail. The others are about how an app has to be written today. */
const ABOUT_USE = new Set(['start', 'data', 'tools', 'scenario', 'access', 'layout', 'widget']);
export const failsInUse = ({ passed, group }: Judged['checks']) => !passed && ABOUT_USE.has(group ?? '');

/** Decided by code from what was repeated. No opinion of an agent goes in here. */
export function verdict(j: Judged): { verdict: Verdict; because: string } {
  const broken = j.promises.filter((p) => p.says === 'broken'),
    confirmed = j.bugs.filter((b) => b.says === 'confirmed');
  const serious = confirmed.filter((b) => b.severity === 'serious' && b.about === 'app');
  const starts = !j.checks.passed && j.checks.group === 'start';
  if (broken.length || serious.length || starts) {
    return {
      verdict: 'broken',
      because: broken.length
        ? `A promise is not kept: ${broken[0]!.promise}`
        : serious.length
          ? serious[0]!.title
          : j.checks.problems[0]!,
    };
  }
  // A promise nobody could try is never counted as kept, so an app with one can't get a better word than this.
  const open = j.promises.filter((p) => p.says === 'could not tell');
  if (j.unfinished || open.length || !j.promises.length)
    return {
      verdict: 'could not tell',
      because:
        j.unfinished ?? (open.length ? `Could not be tried: ${open[0]!.promise}` : 'Nobody knows what was promised.'),
    };
  const wrong = j.widget.find((w) => w.says === 'wrong');
  if (confirmed.length || wrong || failsInUse(j.checks)) {
    return {
      verdict: 'works with problems',
      because: confirmed[0]?.title ?? (wrong ? `${wrong.state}: ${wrong.why}` : j.checks.problems[0]!),
    };
  }
  return { verdict: 'works', because: `All ${j.promises.length} promises are kept, and no bug was confirmed.` };
}
