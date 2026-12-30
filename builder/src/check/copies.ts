import type { AppPage } from '../browser/browser.ts';
import type { Scenario, Step } from '../browser/scenario.ts';
import type { Change } from '../gateway/fake.ts';
import type { Conditions } from '../gateway/outside.ts';
import { PLACES } from './places.ts';
import type { Seen } from './scenarios.ts';
import { doStep } from './tools.ts';
import type { Saved, Trial } from './trial.ts';

/** How many scenarios are gone through again with every service refused, to see that a copy is only a copy. */
const MOST_COPY_TRIES = 4;

/**
 * An app can say that a data type is only a copy of what a service said. Then the rules for what a person saves
 * leave it out, so this makes sure that it is true: it is saved when the service answers, never while the person
 * says no to the service, and it never holds words that were typed.
 */
export async function copyProblems(trial: Trial, seen: Seen[]): Promise<string[]> {
  if (!trial.copies.size) return [];
  const usual = trial.usual,
    off: Conditions = {
      ...usual,
      grants: Object.fromEntries(Object.keys(usual.grants ?? {}).map((name) => [name, 'off' as const])),
    };
  const wrote = (app: AppPage) =>
    app.session.own.filter((change) => change.kind !== 'delete' && trial.copies.has(change.type));
  const says = (change: Change) => change.type;
  const tries = trial.list.slice(0, MOST_COPY_TRIES);
  const opened = async (conditions: Conditions, saved: Saved, steps: Step[]) => {
    const gateway = trial.gateway(saved, PLACES[0]!, conditions),
      app = await trial.browser.open(trial.web, gateway.openScreen(), PLACES[0]!);
    try {
      // A step that can't be taken here ends the way, and what was saved until then still counts.
      for (const step of steps) if (await doStep(trial, gateway, app, step, PLACES[0]!)) break;
      await app.settle();
      return wrote(app);
    } finally {
      await app.close();
    }
  };
  const acts = (scenario: Scenario) =>
    scenario.steps.filter((step) => !step.do.startsWith('expect') && step.do !== 'answerAccess');
  const [first, ...refused] = await Promise.all([
    opened(usual, {}, []),
    opened(off, {}, []),
    ...tries.map((scenario) => opened(off, trial.savedFor(scenario), acts(scenario))),
  ]);
  const sneaked = refused.flat()[0];
  if (sneaked)
    return [
      `Data type ${says(sneaked)} is marked as a copy, but it is saved while the person says no to the service. Then it is something of the app's own: leave "copyOf" out.`,
    ];
  const typed = trial.list.flatMap((scenario) =>
    scenario.steps.flatMap((step) => (step.do === 'type' && step.text.trim().length > 2 ? [step.text.trim()] : [])),
  );
  const quoted = (text: string) => JSON.stringify(text).slice(1, -1),
    heard = seen.flatMap((seen) => seen?.heard ?? []);
  const texts = (value: unknown): string[] =>
    typeof value === 'string' ? [value] : value && typeof value === 'object' ? Object.values(value).flatMap(texts) : [];
  const holdsWord = (all: string[], text: string) =>
    all.some((one) =>
      new RegExp(`(?<![\\p{L}\\p{N}])${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\p{L}\\p{N}])`, 'u').test(one),
    );
  const kept = [...first!, ...seen.flatMap((seen) => seen?.copied ?? [])];
  const holds = kept.find((change) =>
    typed.some(
      (text) =>
        holdsWord(texts(change.after), text) &&
        // A town that was searched for by its name comes back from the service with the same name.
        !heard.some((answer) => answer.includes(quoted(text))),
    ),
  );
  if (holds)
    return [
      `Data type ${says(holds)} is marked as a copy, but it holds words that were typed. Save those in a data type of their own, without "copyOf".`,
    ];
  const never = [...trial.copies].find((name) => !kept.some((change) => change.type === name));
  return never
    ? [
        `Data type ${never} is marked as a copy, but nothing saves it when the service answers. Save it when the answer comes, or add a scenario with "data": "empty" that goes to the screen where that happens.`,
      ]
    : [];
}
