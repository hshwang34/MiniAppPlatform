import type { DataType } from '../app/manifest.ts';
import { withOtherWords } from '../app/samples.ts';
import type { AppPage, Look } from '../browser/browser.ts';
import { showStep, takeStep, type Scenario, type Step } from '../browser/scenario.ts';
import { EVENING, NEXT_DAY, OVER_MIDNIGHT_MS, PLACES, TODAY } from './places.ts';
import type { Seen } from './scenarios.ts';
import { doStep } from './tools.ts';
import type { Saved, Trial } from './trial.ts';

/** How many buttons of the first screen the checker taps by itself. */
const MAX_TAPS = 8;

/**
 * Three things the checker looks at itself, because a scenario can be written to pass without them: the screen
 * saves, what is saved is what is shown, and a save that fails is not passed over in silence.
 */
export async function savingProblems(trial: Trial, seen: Seen[]): Promise<string[]> {
  const steps = (scenario: Scenario) => scenario.steps;
  const touch = seen.findIndex(
    (s, i) =>
      s?.wroteAt !== undefined && steps(trial.list[i]!).some((step, at) => step.do === 'reload' && at > s.wroteAt!),
  );
  if (touch < 0) {
    return [
      'In every scenario the screen itself saves nothing before the reload: only a tool does, or nobody. Add or change an item by tapping and typing, then reload and expect to see it.',
    ];
  }
  return (
    await Promise.all([
      shows(trial, seen),
      failedSave(trial, seen, touch),
      untyped(trial),
      overnight(trial, seen, touch),
    ])
  ).flat();
}

/** The saved words are on the screen, and they are the saved ones: with other items, the other words show. */
async function shows(trial: Trial, seen: Seen[]): Promise<string[]> {
  const { saved, swaps } = withOtherWords(trial.own, trial.examples);
  const nothing = (example?: string) => [
    `Nothing that is saved is shown on any screen the checks reach${example ? `, not even ${example} from your examples` : ''}. The first screen is the same with one saved item fewer. Show the saved items. If they are on another screen, add a scenario with "data": "examples" that opens it.`,
  ];
  // Without words to look for, an app is only refused when its first screen never changes, whatever is saved.
  if (!swaps.size) return (await depends(trial, true)) ? [] : nothing();
  const [empty, first] = await Promise.all([
    trial.look({}, (app) => trial.textOf(app)),
    trial.look(trial.examples, (app) => trial.textOf(app)),
  ]);
  // What also shows with nothing saved is part of the app, not something saved.
  const own = (text: string) => [...swaps.keys()].filter((words) => has(text, words) && !has(empty ?? '', words));
  let where: { scenario?: number; until: number; words: string[] } | undefined = own(first ?? '').length
    ? { until: 0, words: own(first!) }
    : undefined;
  for (const [i, scenario] of trial.list.entries()) {
    if (where || scenario.data !== 'examples') continue;
    const at = seen[i]?.texts.findIndex((text) => own(text).length) ?? -1;
    if (at >= 0) where = { scenario: i, until: at, words: own(seen[i]!.texts[at]!) };
  }
  // An app may keep words that it never shows, such as a note for the assistant, and draw the rest as a picture.
  if (!where) return (await depends(trial, false)) ? [] : nothing(JSON.stringify([...swaps.keys()][0]));
  const place = where.scenario === undefined ? 'the first screen' : `"${trial.list[where.scenario]!.name}"`;
  const other = (step: Step) =>
    JSON.parse(
      [...swaps]
        .sort((a, b) => b[0].length - a[0].length)
        .reduce(
          (text, [from, to]) => text.replaceAll(JSON.stringify(from).slice(1, -1), JSON.stringify(to).slice(1, -1)),
          JSON.stringify(step),
        ),
    ) as Step;
  const { until, words } = where;
  const todo = where.scenario === undefined ? [] : trial.list[where.scenario]!.steps.slice(0, until).map(other);
  const found = await trial.look(
    saved,
    async (app, gateway) => {
      for (const [i, step] of todo.entries()) {
        const wrong = await doStep(trial, gateway, app, step, PLACES[0]!);
        if (wrong) return `step ${i + 1} (${showStep(step)}) fails: ${wrong}`;
      }
      const text = await trial.textOf(app);
      const still = words.find((w) => has(text, w));
      if (still) return `${place} still shows ${JSON.stringify(still)}, which is not saved any more.`;
      return words.some((w) => has(text, swaps.get(w)!))
        ? undefined
        : `${place} doesn't show ${JSON.stringify(swaps.get(words[0]!))}, which is saved in place of ${JSON.stringify(words[0])}.`;
    },
    where.scenario === undefined ? undefined : trial.list[where.scenario],
  );
  return found
    ? [
        `With other items saved, ${found} The screen must show what is saved, whatever it is, and never words that are written into the app.`,
      ]
    : [];
}

/** Whether the first screen changes when one of the saved items is taken away, or, if asked, when all are. */
async function depends(trial: Trial, orEmpty: boolean): Promise<boolean> {
  const items = Object.entries(trial.examples)
    .filter(([type]) => !trial.copies.has(type))
    .flatMap(([type, list]) => list.map((_, i) => [type, i] as const))
    .slice(0, 4);
  const without = items.map(([type, at]) => ({
    ...trial.examples,
    [type]: trial.examples[type]!.filter((_, i) => i !== at),
  }));
  const drawn = (saved: Saved) =>
    trial.look(saved, (app) =>
      app.page
        .locator('#root')
        .innerHTML({ timeout: 3000 })
        .catch(() => undefined),
    );
  const [whole, ...others] = await Promise.all([trial.examples, ...without, ...(orEmpty ? [{}] : [])].map(drawn));
  return whole === undefined || others.some((other) => other !== undefined && other !== whole);
}

/** Whether `text` holds these words. Long ones may be cut off on the screen. */
function has(text: string, words: string) {
  return text.includes(words.toLowerCase().slice(0, 20));
}

/** The step that saved by touch is done again while saving fails. */
async function failedSave(trial: Trial, seen: Seen[], index: number): Promise<string[]> {
  const scenario = trial.list[index]!,
    at = seen[index]!.wroteAt!;
  const saved = trial.savedFor(scenario);
  const found = await trial.look(
    saved,
    async (app, gateway) => {
      for (const step of scenario.steps.slice(0, at)) {
        if (await doStep(trial, gateway, app, step, PLACES[0]!)) return undefined;
      }
      const typed = scenario.steps.slice(0, at).filter((step) => step.do === 'type' && step.text.trim());
      const fields = typed.map((step) =>
        app.page.getByLabel((step as Extract<Step, { do: 'type' }>).label, { exact: true }).first(),
      );
      const before = await trial.textOf(app);
      app.session.failSaves = true;
      const step = scenario.steps[at]!;
      if (step.do !== 'callTool') await takeStep(app, step);
      if (!app.session.refusals.some((r) => r.reason === 'LIMIT_REACHED')) return undefined;
      const silent = (await trial.textOf(app)) === before;
      const values = await Promise.all(
        fields.map((field) => field.inputValue({ timeout: 1000 }).catch(() => undefined)),
      );
      const gone = values.length > 0 && values.every((value) => value === '');
      if (!silent && !gone) return undefined;
      return (
        `When saving fails, as when the phone has no room left, ${silent ? 'the screen says nothing' : ''}${silent && gone ? ' and ' : ''}${gone ? 'what was typed is gone' : ''}. ` +
        `Seen in "${scenario.name}", step ${at + 1} (${showStep(step)}). Say in words that it was not saved, and keep what the person typed.`
      );
    },
    scenario,
  );
  return found ? [found] : [];
}

/**
 * A mini-app stays open for days. One that reads the date once, when it starts, saves under yesterday after
 * midnight. The same taps are made in an app that was open over midnight and in one opened after it, and the
 * days they save must be the same.
 */
async function overnight(trial: Trial, seen: Seen[], index: number): Promise<string[]> {
  const scenario = trial.list[index]!;
  const steps = scenario.steps
    .slice(0, seen[index]!.wroteAt! + 1)
    .filter((step) => step.do === 'tap' || step.do === 'type' || step.do === 'choose' || step.do === 'answerAccess');
  const saved = trial.savedFor(scenario);
  const days = async (start: Look, waitMs: number) => {
    const gateway = trial.gateway(saved, start, trial.conditions(scenario));
    const app = await trial.browser.open(trial.web, gateway.openScreen(), start);
    try {
      if (app.problems.length) return undefined;
      if (waitMs) {
        gateway.outside.wait(waitMs / 1000);
        await app.page.clock.fastForward(waitMs);
        await app.settle();
      }
      for (const step of steps) if (await takeStep(app, step)) return undefined;
      await app.settle();
      const texts = (value: unknown): string[] =>
        typeof value === 'string'
          ? [value]
          : Array.isArray(value)
            ? value.flatMap(texts)
            : value && typeof value === 'object'
              ? Object.values(value).flatMap(texts)
              : [];
      return app.session.own
        .filter((change) => !trial.copies.has(change.type))
        .flatMap((change) => texts(change.after))
        .map((value) => /^\d{4}-\d{2}-\d{2}/.exec(value)?.[0])
        .filter((day) => day !== undefined)
        .sort();
    } finally {
      await app.close();
    }
  };
  // Steps that name a day can't be taken on another one. Then nothing is learned here, and nothing is claimed.
  const [stayed, opened] = await Promise.all([
    days(EVENING, OVER_MIDNIGHT_MS),
    days({ ...EVENING, now: `${NEXT_DAY}T00:20:00` }, 0),
  ]);
  if (!stayed || !opened || stayed.join() === opened.join() || !stayed.includes(TODAY) || !opened.includes(NEXT_DAY))
    return [];
  return [
    `"${scenario.name}": an app that stays open over midnight saves under ${TODAY}, and one that is opened after midnight saves under ${NEXT_DAY}. Read the date at the moment something is saved, not once when the app starts, and show the new day when the app is looked at again.`,
  ];
}

/**
 * Each button of the first screen is tapped once. A tap may change an item in any way the app likes, but an item
 * must not come out of it with less than it held: a detail that was saved and is gone without anyone deleting it.
 * Nor may taps write the same words over what different items held. Taking a detail away is fine where that is what the button is for. Two things show it: the button names the
 * detail, as "Clear note" does, or the next tap on it gives the detail back, as a switch does.
 */
async function untyped(trial: Trial): Promise<string[]> {
  const words = (text: string): string[] => text.toLowerCase().match(/[\p{L}\p{N}]{3,}/gu) ?? [];
  const optional = (type: DataType) =>
    Object.keys(type.schema.properties ?? {}).filter((name) => !type.schema.required?.includes(name));
  const types = trial.own;
  if (!types.length) return [];
  // Words that only a person can have written: text without a fixed set of values or a form such as a date.
  const typed = (type: DataType) =>
    Object.entries(type.schema.properties ?? {})
      .filter(([, field]) => field.type === 'string' && !field.enum && !field.format && field.const === undefined)
      .map(([name]) => name);
  const buttons = (app: AppPage) => app.page.getByRole('button').filter({ visible: true });
  const count = Math.min((await trial.look(trial.examples, (app) => buttons(app).count())) ?? 0, MAX_TAPS);
  const replaced: { name: string; item: string; type: DataType; field: string; was: string; now: string }[] = [];
  const found = await Promise.all(
    Array.from({ length: count }, (_, i) =>
      trial.look(trial.examples, async (app) => {
        const button = buttons(app).nth(i);
        const name = (
          (await button.getAttribute('aria-label').catch(() => null)) ?? (await button.innerText().catch(() => ''))
        )
          .trim()
          .slice(0, 80);
        if (!(await button.isEnabled().catch(() => false))) return undefined;
        await button.tap({ timeout: 2000 }).catch(() => {});
        await app.settle();
        const changes = [...app.session.own];
        let again: typeof changes | undefined;
        for (const change of changes) {
          const type = types.find((t) => t.name === change.type);
          if (change.kind !== 'update' || !type) continue;
          // The item's own words in a label, such as its title, say nothing about what the button does.
          const own = Object.values(change.before ?? {}).filter(
            (value): value is string => typeof value === 'string' && value.length > 0,
          );
          const label = words(own.reduce((text, value) => text.split(value).join(' '), name));
          const named = (field: string) => {
            const detail = words(
              `${field.replace(/([a-z\d])([A-Z])/g, '$1 $2')} ${type.schema.properties?.[field]?.title ?? ''}`,
            );
            return label.some((word) => detail.includes(word));
          };
          const secondTap = async () => {
            if (again) return again;
            await button.tap({ timeout: 2000 }).catch(() => {});
            await app.settle();
            return (again = app.session.own.slice(changes.length));
          };
          // A tap may add to an item's words, or put there what its own label says. Other new words are noted, and
          // judged below once every button was tapped.
          for (const field of typed(type)) {
            const was = change.before?.[field],
              now = change.after?.[field];
            if (
              typeof was !== 'string' ||
              typeof now !== 'string' ||
              !was.trim() ||
              !now.trim() ||
              now.includes(was) ||
              named(field)
            )
              continue;
            if (name.toLowerCase().includes(now.trim().toLowerCase())) continue;
            replaced.push({ name, item: change.id, type, field, was, now });
          }
          for (const field of optional(type)) {
            if (change.before?.[field] === undefined || change.after?.[field] !== undefined) continue;
            if (named(field)) continue;
            if (
              (await secondTap()).some(
                (next) =>
                  next.kind === 'update' &&
                  next.type === change.type &&
                  next.before?.[field] === undefined &&
                  next.after?.[field] !== undefined,
              )
            )
              continue;
            return (
              `Tapping "${name}" lost "${field}" of a saved ${type.title}: it held ${JSON.stringify(change.before[field]).slice(0, 80)} and holds nothing now. ` +
              'A change keeps everything else that the item held: records.update(item, { ...item.data, /* only what changed */ }). ' +
              'If taking it away is what this button is for, name that detail in its label.'
            );
          }
        }
        return undefined;
      }),
    ),
  );
  // An app may write an item's words itself, and change them at a tap. But when taps on two items put the same
  // words where each held its own, nothing of the items was kept: those were written over, by a change of
  // something else.
  const over = replaced
    .flatMap((one) =>
      replaced
        .filter(
          (other) =>
            other.item !== one.item &&
            other.type === one.type &&
            other.field === one.field &&
            other.now === one.now &&
            other.was !== one.was,
        )
        .slice(0, 1)
        .map(
          (other) =>
            `Tapping "${one.name}" changed "${one.field}" of a saved ${one.type.title} from ${JSON.stringify(one.was.slice(0, 60))} to ${JSON.stringify(one.now.slice(0, 60))}, and tapping "${other.name}" put the same words on another one, though nothing was typed. ` +
            'A change keeps everything else that the item held: records.update(item, { ...item.data, /* only what changed */ }). ' +
            'If this detail only ever holds one of a few fixed words, list them under "enum" in app.json, or say the word in the button\'s label.',
        ),
    )
    .slice(0, 1);
  return [...found.filter((p): p is string => !!p), ...over];
}
