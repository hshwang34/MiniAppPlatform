import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent, HostTool } from './agent/types.ts';
import { Budget } from './budget.ts';
import { explain, type Decision } from './explain.ts';
import type { Checked, CheckedApp, Checker } from './checks.ts';
import { collectLive, hashes, writeSource, type Source } from './source.ts';

export const LIMITS = {
  /** The relay turns away any request that could pass this. The spend limit on the AI account is a second stop. */
  costUsd: 5,
  /** Kept back from the agent for the review that follows. */
  reviewUsd: 0.5,
  turns: 80,
  timeMs: 20 * 60_000,
  checks: 12,
  repairs: 2,
};
export type Limits = typeof LIMITS;

const planShape = z.strictObject({
  decision: z.enum(['build', 'offer_alternative', 'decline']),
  summary: z.string().min(1).max(600).describe('What you will make, in plain words for the person.'),
  assumptions: z.array(z.string().min(1).max(200)).max(8),
  statements: z.array(z.string().min(1).max(200)).max(8).describe('For "build": 3 to 8 things that will be true and can be checked by using the app.'),
  reason: z.string().max(400).optional().describe('For the other decisions: what is not possible or not allowed, in plain words.'),
}).refine((p) => p.decision !== 'build' || p.statements.length >= 3, 'A plan to build needs at least 3 statements.')
  .refine((p) => p.decision === 'build' || p.reason, 'Say why in "reason".');
export type Plan = z.infer<typeof planShape>;

export type Outcome = 'ready' | 'not-possible' | 'declined' | 'checks-failed' | 'limit' | 'stopped' | 'agent-failed';

export interface Report {
  outcome: Outcome;
  /** Written for the person. */
  message: string;
  /** Only when the checks failed. */
  decision?: Decision;
  request: string;
  agent: string;
  model: string;
  instructions: string;
  plan?: Plan;
  checks: { final: boolean; passed: boolean; ran: string[]; problems: string[] }[];
  estimatedCostUsd: number;
  startedAt: string;
  seconds: number;
  /** SHA-256 of what the agent wrote and what was built from it. */
  files?: { source: Record<string, string>; web: Record<string, string> };
}

export interface RunOptions {
  request: string;
  agent: CodingAgent;
  model: string;
  instructions: string;
  /** What the agent starts from: the template, or an app's latest version. */
  start: Source;
  checker: Checker;
  /** True when this changes an app the person already has. */
  hasEarlier?: boolean;
  limits?: Partial<Limits>;
  signal?: AbortSignal;
  onProgress?: (text: string) => void;
  /** Receives the app only after the final checks pass. Signing and delivery belong here. */
  accept: (app: CheckedApp, report: Report) => Promise<void>;
  /** Where to keep the report and the agent's files. */
  keepIn?: string;
}

class Stop extends Error {
  readonly outcome: Outcome;
  constructor(outcome: Outcome, message: string) {
    super(message);
    this.outcome = outcome;
  }
}

export async function runBuilder(options: RunOptions): Promise<Report> {
  const limits = { ...LIMITS, ...options.limits };
  const started = Date.now();
  const report: Report = {
    outcome: 'agent-failed', message: '', request: options.request, agent: options.agent.name, model: options.model,
    instructions: createHash('sha256').update(options.instructions).digest('hex').slice(0, 12),
    checks: [], estimatedCostUsd: 0, startedAt: new Date(started).toISOString(), seconds: 0,
  };
  // Outside the home folder, because the agent sees this path and it would hold the person's user name.
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-run-'));
  const work = join(folder, 'work');
  const time = AbortSignal.timeout(limits.timeMs);
  const planned = new AbortController();
  const signal = AbortSignal.any([time, planned.signal, ...(options.signal ? [options.signal] : [])]);
  const say = (text: string) => options.onProgress?.(text);

  // One for the whole run, so that repair rounds share what is left.
  const budget = new Budget(limits.costUsd - limits.reviewUsd);

  const interrupted = () => {
    if (options.signal?.aborted) throw new Stop('stopped', 'You stopped this run. Nothing was installed.');
    if (time.aborted) throw new Stop('limit', `I stopped at the ${duration(limits.timeMs)} limit before the app was ready. Nothing was installed.`);
  };
  const check = async (final: boolean): Promise<Checked> => {
    const { source, problems } = await collectLive(work, signal);
    const result: Checked = problems.length
      ? { passed: false, problems, ran: ['rules'], shots: [] }
      : await options.checker.check(source, signal);
    report.checks.push({ final, passed: result.passed, ran: result.ran, problems: result.problems.map(line) });
    return result;
  };

  let calls = 0;
  let checking = false;
  const tools: HostTool[] = [{
    name: 'submit_plan',
    description: 'Call this once, before writing any code.',
    input: planShape,
    async run(input) {
      if (report.plan) return { isError: true, text: 'The plan was already accepted.' };
      const plan = planShape.safeParse(input);
      if (!plan.success) return { isError: true, text: z.prettifyError(plan.error) };
      report.plan = plan.data;
      if (plan.data.decision !== 'build') {
        planned.abort();
        return { text: 'The person will be asked. Stop here.' };
      }
      say(plan.data.summary);
      for (const assumption of plan.data.assumptions) say(`Assuming: ${assumption}`);
      return { text: 'Accepted. Write the app, then call check_app.' };
    },
  }, {
    name: 'check_app',
    description: 'Checks, builds and tries out the app in your folder. Returns problems to fix, or screenshots.',
    input: z.strictObject({}),
    async run() {
      if (report.plan?.decision !== 'build') return { isError: true, text: 'Call submit_plan first.' };
      if (checking) return { isError: true, text: 'A check is already running.' };
      if (calls >= limits.checks) return { isError: true, text: 'No checks are left. Finish now. The final check runs by itself.' };
      calls++;
      checking = true;
      try {
        say('Checking the app');
        const result = await check(false);
        say(result.passed ? 'All checks passed' : 'Fixing a problem');
        return {
          text: result.passed ? 'All checks passed. Look at the screenshots, fix anything that looks wrong, then stop.' : result.problems.map(line).join('\n'),
          images: result.shots.map((s) => s.png), isError: !result.passed,
        };
      } catch (error) {
        // This goes to the AI service, and an error can name folders on this computer. The full text stays in the report.
        if (signal.aborted) return { isError: true, text: 'The run was stopped.' };
        report.checks.push({ final: false, passed: false, ran: [], problems: [String(error)] });
        return { isError: true, text: 'The check itself failed. This is not a problem in your app. Try once more, then stop.' };
      } finally {
        checking = false;
      }
    },
  }];

  try {
    await writeSource(options.start, work);
    let request = options.request;
    let session: string | undefined;
    let agentUsd = 0;
    for (let round = 0; ; round++) {
      const left = budget.limitUsd - report.estimatedCostUsd;
      let ended: 'done' | 'turns' | 'cost' | 'stopped' | 'error' = 'error';
      let detail = '';
      for await (const event of options.agent.run({
        folder: work, instructions: options.instructions, request, tools, model: options.model,
        limits: { turns: limits.turns, costUsd: left }, budget, ...(session ? { resume: session } : {}),
      }, signal)) {
        if (event.type === 'progress') { say(event.text); continue; }
        ({ reason: ended, session } = event);
        detail = event.detail ?? '';
        agentUsd += event.costUsd;
      }
      // The relay also counts replies that were cut off, which the agent may not know about.
      report.estimatedCostUsd = Math.max(agentUsd, budget.spentUsd);
      interrupted();
      const plan = report.plan as Plan | undefined;
      if (plan && plan.decision !== 'build') {
        throw new Stop(plan.decision === 'decline' ? 'declined' : 'not-possible',
          plan.decision === 'decline' ? plan.reason! : `${plan.reason} ${plan.summary} Shall I make that instead?`);
      }
      if (ended === 'error' && budget.refused) ended = 'cost';
      if (ended === 'error' || ended === 'stopped') {
        throw new Stop('agent-failed', `The AI service stopped before the app was ready. Nothing was installed.${detail ? ` (${detail})` : ''}`);
      }
      if (ended === 'cost' || report.estimatedCostUsd > limits.costUsd) {
        throw new Stop('limit', `I stopped at the $${limits.costUsd} limit before the app was ready. Nothing was installed.`);
      }
      if (ended === 'turns') throw new Stop('limit', 'This took too many steps, so I stopped. Nothing was installed.');
      if (!plan) throw new Stop('agent-failed', 'The agent did not make a plan. Nothing was installed.');

      say('Running the final checks');
      const result = await check(true);
      interrupted();
      if (result.passed && result.app) {
        Object.assign(report, { outcome: 'ready', message: 'The app passed every check.', files: { source: hashes(result.app.source), web: hashes(result.app.web) } });
        report.seconds = Math.round((Date.now() - started) / 1000);
        await options.accept(result.app, report);
        break;
      }
      if (round >= limits.repairs || report.estimatedCostUsd >= budget.limitUsd) {
        const decision = report.decision = explain(result.problems, { hasEarlier: options.hasEarlier });
        throw new Stop('checks-failed', [decision.problem, 'Nothing was installed.', decision.stillWorks].filter(Boolean).join(' '));
      }
      request = `The final check found problems. Fix them:\n${result.problems.map(line).join('\n')}`;
    }
  } catch (error) {
    report.outcome = error instanceof Stop ? error.outcome : 'agent-failed';
    report.message = error instanceof Stop ? error.message : 'Something went wrong while making the app. Nothing was installed.';
    delete report.files;
    if (!(error instanceof Stop)) report.checks.push({ final: true, passed: false, ran: [], problems: [String(error)] });
  } finally {
    planned.abort();
    report.seconds = Math.round((Date.now() - started) / 1000);
    if (options.keepIn) {
      await mkdir(options.keepIn, { recursive: true });
      await cp(work, join(options.keepIn, 'work'), { recursive: true, verbatimSymlinks: true });
      await writeFile(join(options.keepIn, 'report.json'), JSON.stringify(report, null, 2) + '\n');
    }
    await rm(folder, { recursive: true, force: true });
  }
  return report;
}

const line = (problem: { group: string; message: string }) => `[${problem.group}] ${problem.message}`;
const duration = (ms: number) => (ms >= 60_000 ? `${Math.round(ms / 60_000)} minute` : `${ms / 1000} second`);
