import type { Scenario } from '../browser/scenario.ts';
import { replay } from './replay.ts';
import { sayStep, type Stage, type Walk, type Walked, type WidgetSeen } from './walk.ts';

/** What code alone can say about a widget and its app. `differs` is a doubt: two numbers can be of two weeks. Only `wrong` is a bug. */
export interface Compared {
  state: string;
  says: 'agrees' | 'differs' | 'wrong' | 'unclear' | 'not comparable';
  why?: string;
  png?: Uint8Array /** The button that was pressed. */;
  press?: { name: string; label: string };
}

const LINKS = new Set([
  'the',
  'and',
  'for',
  'with',
  'from',
  'left',
  'more',
  'than',
  'about',
  'this',
  'last',
  'uhr',
  'und',
  'von',
  'jan',
  'feb',
  'mar',
  'apr',
  'may',
  'jun',
  'jul',
  'aug',
  'sep',
  'oct',
  'nov',
  'dec',
  'mon',
  'tue',
  'wed',
  'thu',
  'fri',
  'sat',
  'sun',
]);
const one = (word: string) => (word.length > 3 && word.endsWith('s') ? word.slice(0, -1) : word);
/** Each number with the word that says what it counts: "5 of 8 glasses today" gives glass: "5 of 8". Days and times count nothing. */
export function counts(text: string): Map<string, Set<string>> {
  const found = new Map<string, Set<string>>();
  for (const [, number, word] of text
    .toLowerCase()
    .matchAll(/(?<![\d.,:/-])(\d+(?:[.,]\d+)?(?:\s*(?:of|\/)\s*\d+(?:[.,]\d+)?)?)\s+(\p{L}{3,})/gu)) {
    const name = one(word!);
    if (/^(19|20)\d\d$/.test(number!)) continue; // A year.
    if (
      LINKS.has(name) ||
      /^(january|february|march|april|june|july|august|september|october|november|december)$/.test(word!)
    )
      continue;
    found.set(name, (found.get(name) ?? new Set()).add(number!.replace(/\s*(of|\/)\s*/, ' of ')));
  }
  return found;
}

/** Things that both name, with not one number in common. */
export function differences(widget: Pick<WidgetSeen, 'text' | 'label'>, screen: string): string[] {
  const mine = counts(`${widget.text}\n${widget.label}`),
    theirs = counts(screen);
  return [...mine].flatMap(([name, numbers]) => {
    const other = theirs.get(name);
    return !other || [...numbers].some((n) => other.has(n))
      ? []
      : [
          `The widget says ${[...numbers].join(' and ')} (${name}), and the first screen says ${[...other].join(' and ')}.`,
        ];
  });
}

const result = (widget: WidgetSeen, screen: string, more: string[] = []): Pick<Compared, 'says' | 'why' | 'png'> => {
  const wrong = [...differences(widget, screen), ...more],
    theirs = counts(screen),
    png = widget.png ? { png: widget.png } : {};
  if (wrong.length) return { says: 'differs', why: wrong.join(' '), ...png };
  if ([...counts(`${widget.text}\n${widget.label}`).keys()].some((name) => theirs.has(name)))
    return { says: 'agrees', ...png };
  return { says: 'not comparable', why: 'Widget and first screen have no number of the same thing.', ...png };
};
const settingsOf = ({ name: _, steps: __, ...rest }: Scenario) => rest;
/** The builder's own way to save something, without what it expects. Used only to get other data. */
const doing = (scenario: Scenario): Walk['steps'] =>
  scenario.steps.filter((s) => !s.do.startsWith('expect')).slice(0, 20);
const MOST_STATES = 4;

/** Looks at the widget and the first screen with the same saved items, in several states, and presses each button. */
export async function compareWidget(stage: Stage, scenarios: Scenario[], signal?: AbortSignal): Promise<Compared[]> {
  if (!stage.hasWidget) return [];
  const states: { name: string; walk: Walk }[] = [
    { name: 'With the examples', walk: { data: 'examples', steps: [] } },
    { name: 'With nothing saved', walk: { data: 'empty', steps: [] } },
    { name: 'With many items', walk: { data: 'many', steps: [] } },
    { name: 'The next day', walk: { data: 'examples', steps: [{ do: 'moveClock', hours: 24 }] } },
    ...scenarios
      .filter((s) => s.steps.some((step) => step.do === 'tap'))
      .slice(0, MOST_STATES)
      .map((s) => ({ name: `After "${s.name}"`, walk: { ...settingsOf(s), steps: doing(s) } as Walk })),
  ];
  const found: Compared[] = [];
  let buttons: WidgetSeen['buttons'] = [];
  const look = async (walk: Walk) => {
    const all: Walk = {
      ...walk,
      steps: [...walk.steps, { do: 'reload' }, { do: 'showWidget', size: 'wide' }, { do: 'showWidget', size: 'small' }],
    };
    return stage.walk(all, signal).catch(() => {
      signal?.throwIfAborted();
      return undefined;
    });
  };
  for (const { name, walk } of states) {
    const seen = await look(walk);
    if (!seen?.widget || seen.stopped) {
      // Whatever stops here is told in words, and the checks and the agent look into it.
      found.push({ state: name, says: 'unclear', why: seen?.stopped?.why ?? 'It could not be tried.' });
      continue;
    }
    if (!buttons.length) buttons = seen.widget.buttons;
    found.push({ state: name, ...result(seen.widget, seen.shows) });
  }
  for (const button of buttons) found.push(await tryPress(stage, button, signal));
  return found;
}

/** What is saved, without the moment, so that two walks can be compared. */
const kept = (walked: Walked | undefined) =>
  walked && !walked.stopped && walked.saved
    ? walked.saved
        .map((s) => JSON.stringify(s).replace(/(\d{4}-\d{2}-\d{2}T\d{2})[^"]*/g, '$1'))
        .sort()
        .join('\n')
    : undefined;

/** One press saves once. Two new items for one press is always wrong. A button of the app with the same words should save the same. */
export async function tryPress(
  stage: Stage,
  { name, label }: { name: string; label: string },
  signal?: AbortSignal,
): Promise<Compared> {
  const about = { state: `A press on "${label || name}"`, press: { name, label } };
  // A press that saves nothing or fails is the app's own error, so the walk needs no words to expect.
  const { says, why, last } = await replay(
    stage,
    {
      data: 'examples',
      steps: [
        { do: 'pressWidget', name },
        { do: 'expectNoWidget', text: 'undefined' },
      ],
    },
    signal,
  );
  if (says === 'breaks') return { ...about, says: 'wrong', why: why! };
  if (says === 'unclear') return { ...about, says: 'unclear', ...(why ? { why } : {}) };
  const twice = last?.pressed?.find(
    (c, i, all) =>
      c.kind === 'create' &&
      all.findIndex(
        (o) => o.kind === 'create' && o.type === c.type && JSON.stringify(o.after) === JSON.stringify(c.after),
      ) < i,
  );
  if (twice)
    return {
      ...about,
      says: 'wrong',
      why: `One press saved the same ${stage.manifest.dataTypes.find((t) => t.name === twice.type)?.title ?? twice.type} twice.`,
    };
  const tapped = kept(
    await stage
      .walk({ data: 'examples', steps: [{ do: 'tap', role: 'button', name: label || name }] }, signal)
      .catch(() => {
        signal?.throwIfAborted();
        return undefined;
      }),
  );
  const untouched = kept(
    await stage.walk({ data: 'examples', steps: [] }, signal).catch(() => {
      signal?.throwIfAborted();
      return undefined;
    }),
  );
  // A button of the app that only opens something saves nothing, so it says nothing about the press.
  const other =
    tapped !== undefined && tapped !== untouched && tapped !== kept(last)
      ? ['The button of the app with the same words saves something else.']
      : [];
  return { ...about, ...result(last!.widget!, last!.shows, other) };
}
export const sayWalk = (walk: Walk) => [
  `Start: ${walk.data === 'empty' ? 'nothing saved' : walk.data === 'many' ? '400 items' : 'the example items'}${walk.dark ? ', dark' : ''}`,
  ...walk.steps.map(sayStep),
];
