import type { Scenario } from '../browser/scenario.ts';
import { replay } from './replay.ts';
import { sayStep, type Stage, type Walk, type WidgetSeen } from './walk.ts';

/** What code alone can say about a widget and its app. `differs` is a doubt: two numbers can be of two weeks. Only `wrong` is a bug. */
export interface Compared { state: string; says: 'agrees' | 'differs' | 'wrong' | 'unclear'; why?: string; png?: Uint8Array }

const LINKS = new Set(['the', 'and', 'for', 'with', 'from', 'left', 'more', 'than', 'about', 'this', 'last', 'uhr', 'und', 'von', 'jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec', 'mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun']);
const one = (word: string) => (word.length > 3 && word.endsWith('s') ? word.slice(0, -1) : word);
/** Each number with the word that says what it counts: "5 of 8 glasses today" gives glass: "5 of 8". Days and times count nothing. */
export function counts(text: string): Map<string, Set<string>> {
  const found = new Map<string, Set<string>>();
  for (const [, number, word] of text.toLowerCase().matchAll(/(?<![\d.,:/-])(\d+(?:[.,]\d+)?(?:\s*(?:of|\/)\s*\d+(?:[.,]\d+)?)?)\s+(\p{L}{3,})/gu)) {
    const name = one(word!);
    if (/^(19|20)\d\d$/.test(number!)) continue; // A year.
    if (LINKS.has(name) || /^(january|february|march|april|june|july|august|september|october|november|december)$/.test(word!)) continue;
    found.set(name, (found.get(name) ?? new Set()).add(number!.replace(/\s*(of|\/)\s*/, ' of ')));
  }
  return found;
}

/** Things that both name, with not one number in common. */
export function differences(widget: Pick<WidgetSeen, 'text' | 'label'>, screen: string): string[] {
  const mine = counts(`${widget.text}\n${widget.label}`), theirs = counts(screen);
  return [...mine].flatMap(([name, numbers]) => {
    const other = theirs.get(name);
    return !other || [...numbers].some((n) => other.has(n)) ? [] : [`The widget says ${[...numbers].join(' and ')} (${name}), and the first screen says ${[...other].join(' and ')}.`];
  });
}

const settingsOf = ({ name: _, steps: __, ...rest }: Scenario) => rest;
/** The builder's own way to save something, without what it expects. Used only to get other data. */
const doing = (scenario: Scenario): Walk['steps'] => scenario.steps.filter((s) => !s.do.startsWith('expect')).slice(0, 20);
const MOST_STATES = 4;

/** Looks at the widget and the first screen with the same saved items, in several states, and presses each button. */
export async function compareWidget(stage: Stage, scenarios: Scenario[], signal?: AbortSignal): Promise<Compared[]> {
  if (!stage.hasWidget) return [];
  const states: { name: string; walk: Walk }[] = [
    { name: 'With the examples', walk: { data: 'examples', steps: [] } },
    { name: 'With nothing saved', walk: { data: 'empty', steps: [] } },
    { name: 'With many items', walk: { data: 'many', steps: [] } },
    { name: 'The next day', walk: { data: 'examples', steps: [{ do: 'moveClock', hours: 24 }] } },
    ...scenarios.filter((s) => s.steps.some((step) => step.do === 'tap')).slice(0, MOST_STATES)
      .map((s) => ({ name: `After "${s.name}"`, walk: { ...settingsOf(s), steps: doing(s) } as Walk })),
  ];
  const found: Compared[] = [];
  let buttons: WidgetSeen['buttons'] = [];
  const look = async (walk: Walk) => {
    const all: Walk = { ...walk, steps: [...walk.steps, { do: 'reload' }, { do: 'showWidget', size: 'wide' }, { do: 'showWidget', size: 'small' }] };
    return stage.walk(all, signal).catch(() => { signal?.throwIfAborted(); return undefined; });
  };
  for (const { name, walk } of states) {
    const seen = await look(walk);
    if (!seen?.widget || seen.stopped) {
      // Whatever stops here is told in words, and the checks and the agent look into it.
      found.push({ state: name, says: 'unclear', why: seen?.stopped?.why ?? 'It could not be tried.' });
      continue;
    }
    if (!buttons.length) buttons = seen.widget.buttons;
    const wrong = differences(seen.widget, seen.shows);
    found.push({ state: name, says: wrong.length ? 'differs' : 'agrees', ...(wrong.length ? { why: wrong.join(' ') } : {}), ...(seen.widget.png ? { png: seen.widget.png } : {}) });
  }
  for (const button of buttons) found.push(await tryPress(stage, button, signal));
  return found;
}

/** One press saves once. Two new items for one press is always wrong. */
async function tryPress(stage: Stage, { name, label }: { name: string; label: string }, signal?: AbortSignal): Promise<Compared> {
  const state = `A press on "${label || name}"`;
  // A press that saves nothing or fails is the app's own error, so the walk needs no words to expect.
  const { says, why, last } = await replay(stage, { data: 'examples', steps: [{ do: 'pressWidget', name }, { do: 'expectNoWidget', text: 'undefined' }] }, signal);
  if (says === 'breaks') return { state, says: 'wrong', why: why! };
  if (says === 'unclear') return { state, says: 'unclear', ...(why ? { why } : {}) };
  const twice = last?.pressed?.find((c, i, all) => c.kind === 'create' && all.findIndex((o) => o.kind === 'create' && o.type === c.type && JSON.stringify(o.after) === JSON.stringify(c.after)) < i);
  if (twice) return { state, says: 'wrong', why: `One press saved the same ${stage.manifest.dataTypes.find((t) => t.name === twice.type)?.title ?? twice.type} twice.` };
  const wrong = last?.widget ? differences(last.widget, last.shows) : [];
  return { state, says: wrong.length ? 'differs' : 'agrees', ...(wrong.length ? { why: wrong.join(' ') } : {}), ...(last?.widget?.png ? { png: last.widget.png } : {}) };
}
export const sayWalk = (walk: Walk) => [`Start: ${walk.data === 'empty' ? 'nothing saved' : walk.data === 'many' ? '400 items' : 'the example items'}${walk.dark ? ', dark' : ''}`, ...walk.steps.map(sayStep)];
