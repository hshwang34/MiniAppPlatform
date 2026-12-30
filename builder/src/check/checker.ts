import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { buildApp, WIDGET_PAGE, type Web } from '../app/bundle.ts';
import { isOutside } from '../app/catalog.ts';
import { incompatibilities } from '../app/compat.ts';
import { LISTING, readListing } from '../app/listing.ts';
import {
  copiesIn,
  describeApp,
  newAppProblems,
  type AppDescription,
  type DataType,
  type Identity,
  type Manifest,
} from '../app/manifest.ts';
import type { Problem, Source } from '../app/source.ts';
import { usesOutside } from '../browser/access.ts';
import { AppBrowser, firstLine, Stuck } from '../browser/browser.ts';
import { readScenarios, type Replaced, type Scenario } from '../browser/scenario.ts';
import { designProblems, drawnProblems, type Agreed } from './agreed.ts';
import { copyProblems } from './copies.ts';
import { outsideProblems } from './outside.ts';
import type { Checked, Checker, Step } from './result.ts';
import { savingProblems } from './saving.ts';
import { ScenarioRuns } from './scenarios.ts';
import { dataProblems, layoutProblems, startProblems } from './screens.ts';
import { effectProblems, markupProblems, widgetProblems } from './source.ts';
import { toolProblems } from './tools.ts';
import { MAX_SHOTS, Trial, type Saved } from './trial.ts';
import { drawnWidgetProblems } from './widget.ts';

/** Far more than an ordinary computer needs, so that only an app that hangs reaches it, and not a slow or busy computer. */
const BROWSER_MS = 240_000;
/** An app that uses something outside is opened many more times. */
const OUTSIDE_MS = 360_000;

export interface CheckerOptions {
  identity: Identity;
  /**
   * For a change to an existing app: what it could save before, samples from every version so far, and the scenarios
   * of the version before with the examples they were written for.
   */
  earlier?: { dataTypes: DataType[]; samples: Saved; scenarios?: { list: Scenario[]; examples: Saved } };
  browserMs?: number;
  /** The design the person agreed to, when there is one. It wins over what the agent would rather make. */
  agreed?: Agreed;
  /** An earlier version is brought back as it was. What it says it replaced was settled then and is not judged again. */
  goingBack?: boolean;
  /** What the person wrote. The listing may not repeat it, because an app can be shared. Whoever knows it must give it. */
  said?: string[];
  /** Tries nothing but the widget, and keeps every picture of it. For the examples in `worlds/`, never for a person's app. */
  only?: 'widget';
  /** Tests only: opens the app for these groups alone, so that a test of one rule doesn't wait for all the others. Never says that an app passed. */
  groups?: Problem['group'][];
}

const as = (group: Problem['group'], messages: string[]): Problem[] => messages.map((message) => ({ group, message }));

/** Runs every free check, in order, and stops after the first group with a problem. */
export class AppChecker implements Checker {
  private readonly options: CheckerOptions;

  constructor(options: CheckerOptions) {
    this.options = options;
  }

  async tests(source: Source, signal: AbortSignal): Promise<string[]> {
    const { app, manifest, problems } = describeApp(source.get('app.json')?.toString() ?? '', this.options.identity);
    if (!app || !manifest) return problems;
    const read = readScenarios(source.get('scenario.json')?.toString() ?? '', manifest, copiesIn(app));
    const early = [...newAppProblems(app), ...read.problems];
    if (early.length) return early;
    const built = await build(source, manifest, signal);
    if (!built.web) return built.problems.map((p) => p.message);
    const { web } = built;
    signal.throwIfAborted();
    return inBrowser(signal, async (browser) => {
      signal.throwIfAborted(); // It may have been stopped while the browser started.
      const trial = new Trial({
        browser,
        web,
        manifest,
        examples: app.examples,
        list: read.scenarios,
        copies: copiesIn(app),
      });
      const passing = await new ScenarioRuns(trial).passing();
      signal.throwIfAborted();
      return passing.map(
        (name) =>
          `"${name}" passes on an empty app, so it shows nothing. Let it do something, and then expect what only a working app shows.`,
      );
    });
  }

  async check(
    source: Source,
    signal: AbortSignal = new AbortController().signal,
    step: Step = 'all',
  ): Promise<Checked> {
    const { identity, earlier, said, only } = this.options;
    const ran: Problem['group'][] = ['rules'];
    // The listing costs nothing to check, so its problems are named with whatever else fails.
    let unlisted: Problem[] = [];
    const failed = (problems: Problem[]): Checked => ({
      passed: false,
      problems: [...problems, ...unlisted],
      ran,
      shots: [],
    });

    const described = describeApp(source.get('app.json')?.toString() ?? '', identity);
    if (!described.app || !described.manifest) return failed(as('rules', described.problems));
    const { app, manifest } = described;
    const listed = readListing(source.get(LISTING)?.toString(), manifest, { examples: app.examples, said: said ?? [] });
    // Until its last step, nobody has written the listing.
    if (step === 'all') unlisted = as('listing', listed.problems);
    const { scenarios, replaced, problems } = this.rules(source, app, manifest);
    if (problems.length) return failed(as('rules', problems));

    if (earlier) {
      ran.push('compatibility');
      const broken = incompatibilities(earlier.dataTypes, manifest.dataTypes, earlier.samples);
      if (broken.length) return failed(as('compatibility', broken));
    }
    ran.push('types');
    const built = await build(source, manifest, signal);
    if (built.problems[0]?.group !== 'types') ran.push('build');
    if (!built.web) return failed(built.problems);
    if (signal.aborted) return failed(as('build', ['Stopped.']));
    const { web } = built;

    return inBrowser(signal, async (browser): Promise<Checked> => {
      // It may have been stopped while the browser started.
      if (signal.aborted) return failed(as('build', ['Stopped.']));
      const time = AbortSignal.timeout(
        this.options.browserMs ?? (manifest.access.some(isOutside) ? OUTSIDE_MS : BROWSER_MS),
      );
      time.addEventListener('abort', () => void browser.close(), { once: true });
      const trial = new Trial({
        browser,
        web,
        manifest,
        examples: app.examples,
        list: scenarios,
        copies: copiesIn(app),
      });
      const runs = new ScenarioRuns(trial),
        { shots } = trial;
      const wrong = await this.firstWrong(trial, runs, replaced, ran, { signal, time });
      if (wrong) return { ...failed(wrong), shots };
      if (this.options.groups) return { ...failed([]), shots };
      if (step === 'all') ran.push('listing');
      const checked = {
        ran,
        shots: only ? shots : shots.slice(0, MAX_SHOTS),
        app: { source, description: app, manifest, web },
        tried: runs.whatWasTried(),
        ...(replaced.length ? { replaced } : {}),
      };
      if (step !== 'all') return { passed: true, problems: [], ...checked };
      // A working app is handed on either way. Whoever builds decides how often the listing is asked for again.
      return listed.listing
        ? { passed: true, problems: [], listing: listed.listing, ...checked }
        : { passed: false, problems: unlisted, ...checked };
    });
  }

  /** What can be said from the files alone. Both are read before anything is refused, so that one check names the mistakes in both. */
  private rules(
    source: Source,
    app: AppDescription,
    manifest: Manifest,
  ): { scenarios: Scenario[]; replaced: Replaced; problems: string[] } {
    const { earlier, agreed, only, goingBack } = this.options;
    const { scenarios, replaced, problems } = readScenarios(
      source.get('scenario.json')?.toString() ?? '',
      manifest,
      copiesIn(app),
    );
    const unknown = (goingBack ? [] : replaced)
      .filter((r) => !earlier?.scenarios?.list.some((s) => s.name === r.scenario))
      .map((r) => `scenario.json: "replaced" names "${r.scenario}", which is not a scenario of the version before.`);
    return {
      scenarios,
      replaced,
      problems: [
        // An example of the library is a widget with its data. It has no voice and no scenario to be judged by.
        ...(earlier || only ? [] : newAppProblems(app)),
        ...(only ? [] : problems),
        ...unknown,
        ...(agreed ? designProblems(source, agreed) : []),
        ...markupProblems(source, manifest),
        ...effectProblems(source),
        ...widgetProblems(source, manifest),
      ],
    };
  }

  /**
   * Runs the groups that open the app, one after the other, and names each in `ran`. Hands back what the first one
   * that fails found, and nothing when all pass.
   */
  private async firstWrong(
    trial: Trial,
    runs: ScenarioRuns,
    replaced: Replaced,
    ran: Problem['group'][],
    { signal, time }: { signal: AbortSignal; time: AbortSignal },
  ): Promise<Problem[] | undefined> {
    const { earlier, agreed, only, groups: wanted } = this.options;
    const outside = () => usesOutside(trial.manifest, runs.reached);
    const groups: [Problem['group'], () => Promise<string[]>, (() => boolean)?][] = [
      ['start', () => startProblems(trial)],
      ['data', () => dataProblems(trial, earlier?.samples)],
      ['tools', () => toolProblems(trial)],
      ['scenario', () => this.scenarios(trial, runs, replaced)],
      ['access', () => outsideProblems(trial, runs.reached), outside],
      ['layout', () => layoutProblems(trial, runs.looks, agreed)],
      // A version from before there were widgets has none, and is not held to what it never had.
      ['widget', () => drawnWidgetProblems(trial, !!only), () => trial.web.has(WIDGET_PAGE)],
    ];
    for (const [group, work, applies] of groups) {
      if ((only && group !== only) || (wanted && !wanted.includes(group)) || (applies && !applies())) continue;
      ran.push(group);
      const messages = await work().catch((error: unknown) => [
        error instanceof Stuck ? 'The page stopped answering. It may be in an endless loop.' : firstLine(error),
      ]);
      if (signal.aborted) return as(group, ['Stopped.']);
      if (time.aborted) return as(group, ['The checks took too long and were stopped.']);
      if (messages.length) return as(group, [...new Set(messages)].slice(0, 12));
    }
    return undefined;
  }

  /** The scenarios are the agent's own, and can pass without the app saving or showing anything. So more is asked once they pass. */
  private async scenarios(trial: Trial, runs: ScenarioRuns, replaced: Replaced): Promise<string[]> {
    const { earlier, agreed } = this.options;
    const problems = await runs.play();
    if (problems.length) return problems;
    const lost = earlier?.scenarios ? await runs.stillWorks(earlier.scenarios, replaced) : [];
    if (lost.length) return lost;
    const proof = [
      ...(await copyProblems(trial, runs.seen)),
      ...(trial.own.length ? await savingProblems(trial, runs.seen) : []),
    ];
    return proof.length || !agreed ? proof : drawnProblems(agreed, runs.seen);
  }
}

/** Builds the app in a folder that is gone afterwards. */
async function build(
  source: Source,
  manifest: Manifest,
  signal: AbortSignal,
): Promise<{ web?: Web; problems: Problem[] }> {
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-build-'));
  try {
    return await buildApp(source, manifest, folder, { signal });
  } finally {
    await rm(folder, { recursive: true, force: true });
  }
}

/** A stop closes the browser, which ends whatever a page is doing. `work` looks at the signal itself, because it may have come before. */
async function inBrowser<T>(signal: AbortSignal, work: (browser: AppBrowser) => Promise<T>): Promise<T> {
  const browser = await AppBrowser.launch();
  const stop = () => void browser.close();
  signal.addEventListener('abort', stop, { once: true });
  try {
    return await work(browser);
  } finally {
    signal.removeEventListener('abort', stop);
    await browser.close();
  }
}
