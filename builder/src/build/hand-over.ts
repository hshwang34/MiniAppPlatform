import type { Plan } from '../app/plan.ts';
import { hashes, LISTING_FILE, type Problem, type Source } from '../app/source.ts';
import type { Part } from '../ai/ask.ts';
import type { Checked, CheckedApp } from '../check/result.ts';
import { refusal, Unchecked, UNCHECKED, type Stage } from '../safety/guard.ts';
import { appParts } from '../safety/material.ts';
import type { Costs } from './costs.ts';
import { tried } from './explain.ts';
import type { RunOptions } from './options.ts';
import { Stop, type Report } from './report.ts';

/** An app that works, and what it lacks: some of its listing, its widget. */
export interface Working {
  result: Checked & { app: CheckedApp };
  plan: Plan;
  lacks?: Problem[];
  noWidget?: string[];
}

/** The one place that every finished app passes, whichever way it got here. */
export class HandOver {
  /** The last app that works. It is never lost to a listing or a widget that fails later. */
  working: Working | undefined;
  private readonly options: RunOptions;
  private readonly report: Report;
  private readonly costs: Costs;

  constructor(options: RunOptions, report: Report, costs: Costs) {
    [this.options, this.report, this.costs] = [options, report, costs];
  }

  /**
   * Asks the safety check, and throws unless the work may go on. It isn't tied to the time limit, because an app that
   * is kept at the limit needs its look too.
   */
  async mayGoOn(stage: Stage, parts: Part[]): Promise<void> {
    const { guard, onProgress, signal } = this.options;
    if (!guard) return;
    onProgress?.(stage === 'plan' ? 'Checking that it is safe to make' : 'Checking that the finished app is safe');
    try {
      const { verdict, costUsd } = await guard.look(stage, parts, signal);
      this.costs.safetyUsd += costUsd;
      const { harm, danger, refused } = verdict;
      (this.report.safety ??= []).push({
        stage,
        ...(harm ? { harm } : {}),
        ...(danger ? { danger: true } : {}),
        ...(refused ? { refused: true } : {}),
      });
      const no = refusal(verdict);
      if (no) throw new Stop('declined', no);
    } catch (error) {
      if (!(error instanceof Unchecked)) throw error;
      this.costs.safetyUsd += error.costUsd;
      throw new Stop('unchecked', UNCHECKED);
    }
  }

  /**
   * The listing is made with the widget. It speaks of the app only, so a widget that fails must not take it along.
   * The checker names its problems with whatever else fails, so when it names none there is nothing wrong with it.
   */
  takeListing(source: Source, result: Checked): void {
    const listing = source.get(LISTING_FILE);
    if (!listing || !this.working?.lacks || result.passed || result.ran.length <= 1) return;
    if (result.problems.some((p) => p.group === 'listing')) return;
    const { lacks: _, ...rest } = this.working,
      { app } = rest.result;
    this.working = {
      ...rest,
      result: { ...rest.result, app: { ...app, source: new Map([...app.source, [LISTING_FILE, listing]]) } },
    };
  }

  /** Hands over the app that works. One given here is not kept as `working`, so it isn't tried again when this fails. */
  async now(app: Working = this.working!): Promise<void> {
    const { result, plan, lacks, noWidget } = app,
      { report, options } = this;
    await this.mayGoOn('app', appParts({ request: options.request, source: result.app.source, shots: result.shots }));
    if (result.ran.includes('scenario')) {
      // A checker that doesn't say what its scenarios showed is taken at its word that they passed.
      const { scenarios } = JSON.parse(result.app.source.get('scenario.json')!.toString()) as {
        scenarios: { name: string }[];
      };
      const found = result.tried ?? { proven: scenarios.map(({ name }) => name), looked: [] };
      options.onProgress?.(tried(found, result.tried ? plan.statements : []));
    }
    delete report.decision;
    Object.assign(report, {
      outcome: 'ready',
      message: `The app passed every check${lacks ? ', but its listing is not complete' : ''}.${noWidget ? ' It has no widget yet.' : ''}`,
      files: { source: hashes(result.app.source), web: hashes(result.app.web) },
      ...(result.replaced ? { replaced: result.replaced } : {}),
      ...(lacks ? { unlisted: lacks.map((p) => p.message) } : {}),
      ...(noWidget ? { withoutWidget: noWidget } : {}),
      estimatedCostUsd: this.costs.totalUsd,
      seconds: secondsSince(report.startedAt),
    });
    await options.accept(result.app, report, result.shots);
  }
}

export const secondsSince = (startedAt: string) => Math.round((Date.now() - Date.parse(startedAt)) / 1000);
