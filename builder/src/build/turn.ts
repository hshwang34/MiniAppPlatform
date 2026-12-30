import type { AgentEvent, HostTool } from '../agent/types.ts';
import type { AppCheck } from './app-check.ts';
import type { Costs } from './costs.ts';
import type { Limits, RunOptions } from './options.ts';
import { Stop, usd, type Report } from './report.ts';
import type { RunFolder } from './run-folder.ts';
import type { TestsFirst } from './tests-first.ts';

interface About {
  options: RunOptions;
  limits: Limits;
  instructions: string;
  tools: HostTool[];
  report: Report;
  costs: Costs;
  folder: RunFolder;
  check: AppCheck;
  first: TestsFirst | undefined;
  signal: AbortSignal;
  /** Throws when the person or the clock has ended the run. */
  interrupted: () => void;
}

type Ended = Extract<AgentEvent, { type: 'finished' }>;

/** The talk with the agent. It keeps its thread, so a repair needs no word about what was said before. */
export class Talk {
  private session: string | undefined;
  private readonly about: About;

  constructor(about: About) {
    this.about = about;
  }

  /**
   * One request and everything the agent does about it. Throws when nothing can come of it any more. `unpaid`: the
   * money ran out after a check had passed. The final check costs nothing, so what passed is not lost for want of a last
   * word about it. This is what to throw if that check fails.
   */
  async turn(request: string, photos: Uint8Array[]): Promise<{ unpaid?: Stop }> {
    const { costs, report, check, limits } = this.about;
    const { reason, detail } = await this.ask(request, photos);
    this.about.interrupted();
    const { plan } = report;
    if (plan && plan.decision !== 'build') throw refused(plan);
    const ended = reason === 'error' && costs.budget.refused ? 'cost' : reason;
    if (ended === 'error' || ended === 'stopped') {
      throw new Stop(
        'agent-failed',
        `The AI service stopped before the app was ready. Nothing was installed.${detail ? ` (${detail})` : ''}`,
      );
    }
    if (ended === 'cost' || costs.totalUsd > limits.costUsd) {
      const over = overLimit(costs.totalUsd, limits.costUsd);
      if (ended === 'cost' && costs.totalUsd <= limits.costUsd && plan && check.lastPassed) return { unpaid: over };
      throw over;
    }
    if (ended === 'turns') throw new Stop('limit', 'This took too many steps, so I stopped. Nothing was installed.');
    if (!plan) throw new Stop('agent-failed', 'The agent did not make a plan. Nothing was installed.');
    return {};
  }

  private async ask(request: string, photos: Uint8Array[]): Promise<Pick<Ended, 'reason' | 'detail'>> {
    const { options, limits, instructions, tools, costs, folder, first, signal } = this.about;
    let ended: Pick<Ended, 'reason' | 'detail'> = { reason: 'error' };
    for await (const event of options.agent.run(
      {
        folder: folder.work,
        instructions,
        request,
        photos,
        tools,
        model: options.model,
        limits: { turns: limits.turns, costUsd: costs.leftUsd },
        budget: costs.budget,
        ...(this.session ? { resume: this.session } : {}),
        ...(first ? { mayWrite: (path: string) => first.mayWrite(path) } : {}),
      },
      signal,
    )) {
      if (event.type === 'progress') {
        options.onProgress?.(event.text);
        await folder.saveIfPaid();
        continue;
      }
      ended = event;
      this.session = event.session;
      costs.agentUsd += event.costUsd;
    }
    return ended;
  }
}

const refused = ({ decision, reason, summary }: NonNullable<Report['plan']>) =>
  decision === 'decline'
    ? new Stop('declined', reason!)
    : new Stop('not-possible', `${reason} ${summary} Shall I make that instead?`);

const overLimit = (spentUsd: number, limitUsd: number) =>
  new Stop(
    'limit',
    `I stopped before the app was ready, because ${spentUsd > limitUsd ? 'it passed' : 'the next step could have passed'} the limit of ${usd(limitUsd)}. ${usd(spentUsd)} was spent. Nothing was installed.`,
  );
