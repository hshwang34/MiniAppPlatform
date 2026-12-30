import { accessChecks, savedTexts, type Reached } from '../browser/access.ts';
import { PLACES } from './places.ts';
import { doStep } from './tools.ts';
import type { Trial } from './trial.ts';

/** What the app does when the person says no, when the internet is gone, and so on. */
export async function outsideProblems(trial: Trial, reached: Reached[]): Promise<string[]> {
  return accessChecks(
    {
      manifest: trial.manifest,
      usual: (scenario) => ({ ...trial.conditions(scenario), notifications: 'on' }),
      savedWords: (scenario) => savedTexts(trial.savedFor(scenario)),
      open: async (scenario, conditions, work) => {
        const done: Awaited<ReturnType<typeof work>>[] = [];
        const problems = await trial.screen(
          trial.gateway(trial.savedFor(scenario), PLACES[0]!, conditions),
          PLACES[0]!,
          async (app) => {
            done.push(await work(app, app.session.gateway));
            return [];
          },
        );
        return { ...(done.length ? { result: done[0]! } : {}), problems };
      },
      step: (app, gateway, step) => doStep(trial, gateway, app, step, PLACES[0]!),
      textOf: (app) => trial.textOf(app),
    },
    reached,
  );
}
