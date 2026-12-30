import type { Reached } from '../browser/access.ts';
import type { AppPage, Look } from '../browser/browser.ts';
import { conditionsOf, innerScreens, pressBack, showStep, type Replaced, type Scenario } from '../browser/scenario.ts';
import type { Change } from '../gateway/fake.ts';
import { place, PLACES, utcDay } from './places.ts';
import type { Tried } from './result.ts';
import { inspect } from './screens.ts';
import { doStep } from './tools.ts';
import { MAX_SHOTS, type Saved, type Trial } from './trial.ts';

/** How many tests run at a time on the empty app, each in a page of its own. */
const TRIED_AT_ONCE = 3;

/**
 * What the scenarios did, as far as it can be seen from outside the app. `texts` starts with the screen before
 * the first step, then holds it after each step. `names` are the labels that only a screen reader says.
 */
export interface Seen {
  wroteAt?: number;
  texts: string[];
  names: string[];
  at: Map<string, number>;
  copied: Change[];
  heard: string[];
}

/** Plays the scenarios of an app, and remembers what they showed. */
export class ScenarioRuns {
  readonly seen: Seen[] = [];
  /** Layout problems on screens that the scenarios reached. */
  readonly looks: string[] = [];
  private readonly trial: Trial;

  constructor(trial: Trial) {
    this.trial = trial;
  }

  /** Every scenario runs in both places, because "today" is where apps most often go wrong. */
  async play(): Promise<string[]> {
    const problems: string[] = [];
    for (const [i, scenario] of this.trial.list.entries()) {
      const results = await Promise.all(
        PLACES.map((look, at) =>
          this.runScenario(
            scenario,
            { ...look, dark: at === 1, ...(at === 1 ? { width: 360 } : {}) },
            i === 0 && at === 0,
            at === 0 ? i : undefined,
          ),
        ),
      );
      const failed = results.findIndex((found) => found.length),
        passes = results.findIndex((found) => !found.length);
      // What goes wrong the same way in both places is said once.
      const same = (problem: string) =>
        problem.replace(/^(".*?") at [^:]*:\d\d in [^:]*:/, '$1').split(' The screen shows:')[0]!;
      const once = results
        .flat()
        .filter((problem, at, all) => all.findIndex((other) => same(other) === same(problem)) === at);
      problems.push(
        ...once.map((problem) =>
          failed >= 0 && passes >= 0
            ? `${problem} ${this.onlyThere(scenario, PLACES[failed]!, PLACES[passes]!)}`
            : problem,
        ),
      );
    }
    return problems;
  }

  /** The names of the scenarios whose steps all go well. Asked of an app that does nothing. */
  async passing(): Promise<string[]> {
    const names: string[] = [];
    for (let i = 0; i < this.trial.list.length; i += TRIED_AT_ONCE) {
      const some = this.trial.list.slice(i, i + TRIED_AT_ONCE);
      const found = await Promise.all(some.map((scenario) => this.runScenario(scenario, PLACES[0]!, false)));
      names.push(...some.flatMap((scenario, at) => (found[at]!.length ? [] : [scenario.name])));
    }
    return names;
  }

  /**
   * A change must not take away what the app could do. The scenarios of the version before run once more, with the
   * examples they were written for, except those that are still in scenario.json as they were, which have just run,
   * and those that the change says it replaces.
   */
  async stillWorks(before: { list: Scenario[]; examples: Saved }, replaced: Replaced): Promise<string[]> {
    const same = (old: Scenario) => this.trial.list.some((now) => JSON.stringify(now) === JSON.stringify(old));
    const again = before.list.filter((old) => !same(old) && !replaced.some((r) => r.scenario === old.name));
    const found = await Promise.all(
      again.map((old) => this.runScenario(old, PLACES[0]!, false, undefined, before.examples)),
    );
    return found.flatMap((problems, i) =>
      problems
        .slice(0, 1)
        .map(
          (problem) =>
            `What the app could do before is gone: ${problem.replace(/ at [^:]*:/, ' no longer works:')} ` +
            `Keep it working. Only if the change the person asked for replaces it, name "${again[i]!.name}" under "replaced" in scenario.json, with the reason.`,
        ),
    );
  }

  /**
   * A scenario's name is a claim, and its steps may show nothing of it. One counts as a try when something it did
   * changed what it then expects: words that were not on the screen before a tap or a tool call and are there
   * after it, or a tool call that changed what is saved. Whether the steps fit the name is not judged here.
   */
  whatWasTried(): Tried {
    const tried: Tried = { proven: [], looked: [] };
    for (const [i, scenario] of this.trial.list.entries()) {
      const texts = this.seen[i]?.texts ?? [];
      const acts = scenario.steps.flatMap((step, at) =>
        ['tap', 'type', 'choose', 'callTool', 'back', 'answerAccess', 'moveTo'].includes(step.do) ? [at] : [],
      );
      const proven = scenario.steps.some((step, at) => {
        if (step.do === 'callTool') return (step.expectChanges ?? 0) > 0;
        const after = texts[at + 1];
        if (after === undefined) return false;
        // The screen before each earlier act: `texts` starts before the first step.
        return acts
          .filter((act) => act < at)
          .some((act) => {
            const before = texts[act] ?? '';
            if (step.do === 'expectText')
              return !before.includes(step.text.toLowerCase()) && after.includes(step.text.toLowerCase());
            if (step.do === 'expectNoText')
              return before.includes(step.text.toLowerCase()) && !after.includes(step.text.toLowerCase());
            return step.do === 'expectCount' && before !== after;
          });
      });
      (proven ? tried.proven : tried.looked).push(scenario.name);
    }
    return tried;
  }

  /** For the checks of what comes from outside: which scenarios got an answer, and where. */
  get reached(): Reached[] {
    // Only where all is allowed and works does a scenario show the way to a screen that has its data.
    return this.trial.list.flatMap((scenario, i) => {
      const { grants = {}, standIns = {}, notifications = 'on' } = conditionsOf(scenario, this.trial.manifest);
      const seen = this.seen[i];
      return seen && !Object.values(grants).includes('off') && !Object.keys(standIns).length && notifications === 'on'
        ? [{ scenario, at: seen.at, texts: seen.texts }]
        : [];
    });
  }

  /**
   * The same steps pass in one place and fail in the other. The clock is the only thing that differs, so this says
   * what day it is in both, and on which days the examples stand.
   */
  private onlyThere(scenario: Scenario, failed: Look, passes: Look): string {
    const days =
      scenario.data !== 'examples'
        ? []
        : [
            ...new Set(
              Object.values(this.trial.examples)
                .flat()
                .flatMap((item) => Object.values(item))
                .flatMap((value) => (typeof value === 'string' ? (/^\d{4}-\d{2}-\d{2}(?=$|T)/.exec(value) ?? []) : [])),
            ),
          ].sort();
    const hour = (look: Look) => look.now.slice(11, 16);
    return (
      `(The same steps pass at ${place(passes)}. Only the clock and the time zone differ: it is ${hour(failed)} where it fails and ${hour(passes)} where it passes, and UTC is on ${utcDay(failed)} for the first and ${utcDay(passes)} for the second.` +
      `${days.length ? ` The examples hold the days ${days.slice(-4).join(', ')}.` : ''} Look for a moment that falls on another day there, or for an answer that depends on the hour.)`
    );
  }

  private async runScenario(scenario: Scenario, look: Look, keep: boolean, note?: number, examples?: Saved) {
    const saved = scenario.data === 'examples' && examples ? examples : this.trial.savedFor(scenario);
    const gateway = this.trial.gateway(saved, look, this.trial.conditions(scenario));
    const seen: Seen = { texts: [], names: [], at: new Map(), copied: [], heard: [] };
    const reach = (steps: number) => {
      for (const { what, answered } of gateway.outside.calls)
        if (answered && !seen.at.has(what)) seen.at.set(what, steps);
    };
    if (note !== undefined) this.seen[note] = seen;
    const record = async (page: AppPage) => {
      seen.texts.push(await this.trial.textOf(page));
      const names = await page.page
        .locator('#root [aria-label]')
        .evaluateAll((all) => all.map((e) => e.getAttribute('aria-label') ?? ''))
        .catch(() => []);
      for (const name of names) if (!seen.names.includes(name.toLowerCase())) seen.names.push(name.toLowerCase());
    };
    const problems = await this.trial.screen(gateway, look, async (page) => {
      if (note !== undefined) await record(page);
      reach(0);
      for (const [i, step] of scenario.steps.entries()) {
        const wrong = await doStep(this.trial, gateway, page, step, look);
        reach(i + 1);
        if (note !== undefined && !wrong) {
          if (seen.wroteAt === undefined && page.session.own.some((change) => !this.trial.copies.has(change.type)))
            seen.wroteAt = i;
          await record(page);
        }
        if (wrong || page.problems.length) {
          if (this.trial.shots.length < MAX_SHOTS) await this.trial.shoot(page, `${scenario.name}, step ${i + 1}`);
          return wrong ? [`step ${i + 1} (${showStep(step)}): ${wrong}`] : [];
        }
      }
      seen.heard.push(...page.session.gateway.outside.heard);
      seen.copied.push(
        ...page.session.own.filter((change) => this.trial.copies.has(change.type) && change.kind !== 'delete'),
      );
      if (keep) await this.trial.shoot(page, scenario.name);
      // An earlier scenario ends on a screen that the new ones reach too, or that is gone.
      if (!examples) this.looks.push(...(await inspect(page)).map((p) => `At the end of "${scenario.name}": ${p}`));
      // Where a scenario ends on an inner screen, the phone's Back must close it. The checks press it themselves.
      for (let inner = await innerScreens(page); note !== undefined && inner > 0; inner = await innerScreens(page)) {
        const shown = await this.trial.textOf(page);
        await pressBack(page);
        if (page.problems.length) return [];
        if ((await innerScreens(page)) >= inner || (await this.trial.textOf(page)) === shown)
          return [
            "After the last step, the phone's Back still shows the same screen. With useBack(open, close), close has to take that screen away.",
          ];
      }
      return [];
    });
    return problems.map((p) => `"${scenario.name}" at ${place(look)}: ${p}`);
  }
}
