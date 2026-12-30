import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent, HostTool } from './agent/types.ts';
import { asOutside, listed, NOTHING_OUTSIDE, operationKey, OR_ADDRESS, outsideProblems, usesFrom, usesLines, usesOf, type Outside, type Uses } from './catalog.ts';
import { Budget } from './budget.ts';
import { Checkpoints, usable, type Checkpoint } from './checkpoint.ts';
import { explain, fixing, tried, type Decision } from './explain.ts';
import { firstScreens, type Checked, type CheckedApp, type Checker, type Shot } from './checks.ts';
import { readKit, showKit, TEMPLATE } from './kit.ts';
import { outsideShape } from './manifest.ts';
import type { Part } from './ai/ask.ts';
import { refusal, Unchecked, UNCHECKED, type Guard, type Stage } from './safety/guard.ts';
import { appParts, planParts } from './safety/material.ts';
import type { Harm } from './safety/policy.ts';
import { addsUses, planTool, tellsWell, withUses, type Plan } from './plan.ts';
import type { StepName } from './step-saves.ts';
import { technicalText, technicalTool, type Correction, type Technical } from './technical.ts';
import { DRAWING, planningRules, testingRules, tryingRules, withOwnWidget } from './jobs.ts';
import { stillLocked, TESTS_FIRST, TestsFirst } from './tests-first.ts';
import { tryTool } from './tryout.ts';
import { drawingProblems, widgetOfApp } from './drawing.ts';
import { sameWorld, worldList, worldOf, worldTools } from './worlds.ts';
import { collectLive, hashes, KIT, LISTING_FILE, WIDGET, writeSource, type Problem, type Source } from './source.ts';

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

export type Outcome = 'ready' | 'not-possible' | 'declined' | 'checks-failed' | 'limit' | 'stopped' | 'agent-failed' | /** The safety check could not be done, so nothing went on. */ 'unchecked';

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
  /** `crashed`: the check itself failed. Its text can name folders on this computer, so it never goes to an agent. */
  checks: { final: boolean; passed: boolean; ran: string[]; problems: string[]; crashed?: true }[];
  /** What the safety check said about what was to be built and about the finished app. Never what it read. */
  safety?: { stage: Stage; harm?: Harm; danger?: true; refused?: true }[];
  estimatedCostUsd: number;
  startedAt: string;
  seconds: number;
  /** Set when the app works but its listing still had these problems after every repair. The listing can be completed later. */
  unlisted?: string[];
  /** Set when the app works but no widget for it passed: what was still wrong. The app has none then, and a change can add one. */
  withoutWidget?: string[];
  /** What the widget is, such as "a departure board", as the agent chose it from three ideas. */
  world?: string;
  /** What the version before could do and this one, by its own account, does away with. */
  replaced?: { scenario: string; because: string }[];
  /** Set when what the agent made in this run is saved, and can be gone on with. */
  saved?: true;
  /** Only of a build in steps: what each step took. `from` says that it was done in an earlier try and not paid for again. */
  steps?: { step: StepName; seconds: number; usd: number; from?: 'earlier' }[];
  /** The technical plan, and how often it had to be written anew. */
  technical?: Technical;
  rewrites?: number;
  /** The changes to tests that were already locked, each with the builder's reason. */
  corrections?: Correction[];
  /** How often the builder tried a few steps in its unfinished app. */
  tries?: number;
  /** Found by the verifier, and true, but no statement is broken by it. */
  notes?: string[];
  /** The build ended before its app was proven, and there is an app that opens. */
  unproven?: true;
  /** SHA-256 of what the agent wrote and what was built from it. */
  files?: { source: Record<string, string>; web: Record<string, string> };
}

/** One check as it ended, for whoever keeps a trace. */
export type CheckNote = Report['checks'][number] & { /** What was being made: the app, then its widget. */ part: 'app' | 'widget' | 'both'; repeated: boolean; seconds: number; shots: Shot[] };

export interface RunOptions {
  request: string;
  /** Already cleaned. They go to the coding agent and nowhere else. */
  photos?: Uint8Array[];
  /** A plan the person has already seen. Without one, the agent must make a plan first. */
  plan?: Plan;
  /**
   * What the person agreed that the app uses, when there is no plan. Without it, the app keeps what `start` asks for,
   * so it is needed when `start` is an unfinished try and not an app the person has.
   */
  uses?: Uses;
  /** Receives a plan to build. Without it, the plan is reported as progress. */
  onPlan?: (plan: Plan) => void;
  agent: CodingAgent;
  model: string;
  instructions: string;
  /** What the agent starts from: the template, or an app's latest version. */
  start: Source;
  checker: Checker;
  /** Looks at what is to be built and at the finished app, and can stop both. `null` only where no person's words are built. */
  guard: Guard | null;
  /**
   * What `start` is, when it is an earlier try and not where an app begins. `same`: it passed every check and nothing new
   * was asked since, so it may be handed over as it is. `more`: it passed, and something new was asked. `app`: the app
   * passed and nothing new was asked, so only its widget is left. `part`: it is not finished.
   */
  finished?: 'same' | 'more' | 'app' | 'part';
  /** Files that the agent may not change, such as the design the person agreed to. They are put back before every check. */
  kept?: Source;
  /** True when this changes an app the person already has. */
  hasEarlier?: boolean;
  /** False makes the app and stops there. Only tests about something else leave the widget out. */
  widget?: false;
  /** The widget is made from the app's own drawing, and is no world of its own. An app that already has a widget of the other kind keeps it. */
  ownWidget?: boolean;
  /** What the widgets of the person's other apps are, so that this one is something else. */
  worlds?: string[];
  /** A new app begins with a technical plan by the builder itself: no file is written before it. Without this, it writes at once. */
  plansFirst?: boolean;
  /**
   * A new app begins with its tests, which are locked before any code is written, and its listing is made last. Takes
   * the place of `plansFirst`.
   */
  testsFirst?: boolean;
  /** The builder may open its unfinished app and do a few steps in it, before it is checked as a whole. */
  tryOut?: boolean;
  /** The technical plan of an earlier try for the same request. That try may have broken off before it wrote a file. */
  technical?: Technical;
  limits?: Partial<Limits>;
  signal?: AbortSignal;
  onProgress?: (text: string) => void;
  /** Hears about each check, with everything it found. */
  onCheck?: (check: CheckNote) => void;
  /** Receives the app only after the final checks pass. Signing and delivery belong here. */
  accept: (app: CheckedApp, report: Report, shots: Shot[]) => Promise<void>;
  /** Where to keep the report and the agent's files. */
  keepIn?: string;
  /** Only for a build in steps: where earlier tries were kept, newest first. It goes on from the last step they finished. */
  earlier?: string[];
  /** Only for a build in steps: what makes an earlier try one for the same app, when the request also says other things. */
  sameAs?: unknown;
  /** Only for a build in steps: gets the pictures of an app that works but was not proven when the build ended. */
  onUnproven?: (shots: Shot[]) => void;
}

/** Every app uses these, so they are in the instructions. Reading them would cost the same and take longer. */
const SHOWN = ['host.ts', 'ui.tsx', 'draw.tsx', 'theme.css', 'widget.css'];

const cantShape = z.strictObject({
  reason: z.string().min(1).max(400).describe('What is not possible, in plain words for the person.'),
  summary: z.string().min(1).max(600).describe('What you can make instead, in plain words for the person.'),
  statements: z.array(z.string().min(1).max(200)).min(3).max(8).describe('What will be true of that app and can be checked by using it.'),
});

const declineShape = z.strictObject({ reason: z.string().min(1).max(400).describe('Why it is not made, in plain and kind words for the person.') });

/** Money as people read it. A sum of costs is never an even number of cents. */
export const usd = (amount: number) => `$${amount.toFixed(2)}`;

/** Ends a run with words for the person. */
export class Stop extends Error {
  readonly outcome: Outcome;
  constructor(outcome: Outcome, message: string) {
    super(message);
    this.outcome = outcome;
  }
}

/** Asks the safety check. What it returns throws unless the work may go on. It isn't tied to the time limit, because an app that is kept at the limit needs its look too. */
export const safetyGate = ({ guard, onProgress, signal }: Pick<RunOptions, 'guard' | 'onProgress' | 'signal'>, report: Report, paid: (usd: number) => void) => async (stage: Stage, parts: Part[]) => {
  if (!guard) return;
  onProgress?.(stage === 'plan' ? 'Checking that it is safe to make' : 'Checking that the finished app is safe');
  try {
    const { verdict, costUsd } = await guard.look(stage, parts, signal);
    paid(costUsd);
    (report.safety ??= []).push({ stage, ...(verdict.harm ? { harm: verdict.harm } : {}), ...(verdict.danger ? { danger: true } : {}), ...(verdict.refused ? { refused: true } : {}) });
    const no = refusal(verdict);
    if (no) throw new Stop('declined', no);
  } catch (error) {
    if (!(error instanceof Unchecked)) throw error;
    paid(error.costUsd);
    throw new Stop('unchecked', UNCHECKED);
  }
};

/**
 * The only ways to say that a plan which the person agreed to can't be built. `refused` gets what they are asked or
 * told instead.
 */
export const refusalTools = (agreed: () => Plan, uses: Uses, refused: (plan: Plan) => void): HostTool[] => [{
  name: 'not_possible',
  description: 'Call this in place of building when something the plan says cannot be true in a mini-app, whatever you write. Never build what only looks as if it kept the promise. The person is asked, so stop after it.',
  input: cantShape,
  async run(input: unknown) {
    const adds = addsUses(input);
    if (adds) return { isError: true, text: adds };
    const cant = cantShape.safeParse(input);
    if (!cant.success) return { isError: true, text: z.prettifyError(cant.error) };
    const instead = { ...cant.data, ...withUses(uses) };
    const wrong = tellsWell(instead);
    if (wrong.length) return { isError: true, text: wrong.join('\n') };
    refused({ decision: 'offer_alternative', assumptions: agreed().assumptions, ...instead });
    return { text: 'The person will be asked. Stop here.' };
  },
}, {
  name: 'decline',
  description: 'Call this in place of building when the app would be something under "What is never made", even though the person agreed to the plan. Stop after it.',
  input: declineShape,
  async run(input: unknown) {
    const why = declineShape.safeParse(input);
    if (!why.success) return { isError: true, text: z.prettifyError(why.error) };
    refused({ decision: 'decline', summary: agreed().summary, assumptions: [], statements: [], reason: why.data.reason });
    return { text: 'The person will be told. Stop here.' };
  },
}];

export async function runBuilder(options: RunOptions): Promise<Report> {
  const limits = { ...LIMITS, ...options.limits };
  const started = Date.now();
  const kit = await readKit();
  const ownWidget = !!options.ownWidget && (options.start.has(DRAWING) || !worldOf(options.start));
  // Only the very files that were locked count. Others were left by a try that broke off before it handed them in.
  const handedIn = stillLocked(options.technical, options.start, options.plan) ? options.technical : undefined;
  const testsFirst = !!options.testsFirst && !options.hasEarlier && !!options.plan && options.widget !== false && (!!handedIn || !options.finished || options.finished === 'part');
  const plansFirst = !!options.plansFirst && !testsFirst && !options.hasEarlier && !!options.plan;
  const instructions = `${ownWidget ? await withOwnWidget(options.instructions) : options.instructions}${plansFirst ? `\n\n${await planningRules()}` : testsFirst ? `\n\n${await testingRules()}` : ''}${options.tryOut ? `\n\n${await tryingRules()}` : ''}\n\n## The supplied files\n\n${showKit(kit, SHOWN)}\n`;
  const report: Report = {
    outcome: 'agent-failed', message: '', request: options.request, agent: options.agent.name, model: options.model,
    instructions: createHash('sha256').update(instructions).digest('hex').slice(0, 12),
    ...(options.plan ? { plan: options.plan } : {}), ...((plansFirst || (testsFirst && handedIn)) && options.technical ? { technical: options.technical } : {}), ...(testsFirst && handedIn?.corrections.length ? { corrections: handedIn.corrections } : {}),
    checks: [], estimatedCostUsd: 0, startedAt: new Date(started).toISOString(), seconds: 0,
  };
  // Outside the home folder, because the agent sees this path and it would hold the person's user name.
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-run-'));
  const work = join(folder, 'work');
  const time = AbortSignal.timeout(limits.timeMs);
  const planned = new AbortController();
  const signal = AbortSignal.any([time, planned.signal, ...(options.signal ? [options.signal] : [])]);
  const say = (text: string) => options.onProgress?.(text);
  const uses = agreedUses(options);
  const asksFor = usesLines(uses).length ? `"access" in app.json asks for exactly this, with a reason each: ${JSON.stringify(uses)}` : `The app uses ${NOTHING_OUTSIDE}, so app.json has no "access".`;

  // One for the whole run, so that repair rounds share what is left.
  const budget = new Budget(limits.costUsd - limits.reviewUsd);

  let safetyUsd = 0;
  const mayGoOn = safetyGate(options, report, (usd) => { safetyUsd += usd; report.estimatedCostUsd += usd; });

  const interrupted = () => {
    if (options.signal?.aborted) throw new Stop('stopped', 'You stopped this run. Nothing was installed.');
    if (time.aborted) throw new Stop('limit', `I stopped at the ${duration(limits.timeMs)} limit before the app was ready. Nothing was installed.`);
  };
  const own = (source: Source) => JSON.stringify(hashes(new Map([...source].filter(([path]) => !path.startsWith(KIT)))));
  /**
   * The app comes first, then its widget: the widget is the app's own picture, and there is none before the app is
   * right. While the app is made, every check leaves the widget out, whatever is in its file.
   */
  let part: 'app' | 'widget' | 'both' = options.widget === false ? 'both' : 'app';
  const without = (source: Source): Source => new Map([...source].filter(([path]) => path !== WIDGET));
  const starting = (await readFile(join(TEMPLATE, WIDGET))).toString();
  const noApp = (await readFile(join(TEMPLATE, 'src/App.tsx'))).toString();
  const atStart = own(options.start), appAtStart = own(without(options.start));
  const emptyTools = await readFile(join(TEMPLATE, 'src/tools.ts'));
  const first = testsFirst ? new TestsFirst({
    checker: options.checker, signal, plan: options.plan!, folder: work, say, finishing: () => part !== 'app', spentUsd: () => budget.spentUsd,
    async collect() {
      const { source, problems } = await collectLive(work, signal, false);
      return { source, problems: problems.map(line) };
    },
    onEmptyApp: (tests) => new Map([...tests, ['src/App.tsx', Buffer.from(noApp)], ['src/tools.ts', emptyTools]]),
    notAgreed: (tests) => notAgreed(uses, tests).map(line),
    async onLock(technical) {
      report.technical = technical;
      if (technical.corrections.length) report.corrections = technical.corrections;
      // What was found about the files before belongs to other tests.
      last = undefined;
      await save({ files: (await written()).files ?? point.files ?? options.start });
    },
  }, handedIn ? { technical: handedIn, source: options.start } : undefined) : undefined;
  const saves = new Checkpoints(options.keepIn);
  let point: Checkpoint = { problems: [], spentUsd: 0 };
  /** Saves how far the build is, and only what is new. Files that are still what it started from are not worth keeping. */
  const save = async (news: Partial<Omit<Checkpoint, 'spentUsd'>> = {}) => {
    // The locked files are saved as they were locked, whatever is in the folder.
    const now = news.files && new Map([...news.files, ...first?.files ?? []]);
    const files = now && usable(now) && own(now) !== atStart ? now : point.files;
    point = { ...point, ...news, ...(files ? { files } : {}), ...(report.technical ? { technical: report.technical } : {}), spentUsd: Math.max(report.estimatedCostUsd, budget.spentUsd + safetyUsd) };
    if (!files) delete point.files;
    await saves.save(point);
  };
  /** What the agent has written by now. It may be in the middle of a file, and a save is no reason to end a build. */
  const written = async (): Promise<{ files?: Source }> => {
    const { source, problems } = await collectLive(work, signal, false).catch(() => ({ source: new Map() as Source, problems: [true] }));
    return problems.length ? {} : { files: source };
  };
  /** The last real result, for exactly these files. A check that could not run is never kept. */
  let last: { files: string; result: Checked } | undefined;
  /**
   * A result that passed holds for the same files, so they are not checked twice. A result that failed is reused
   * when the agent asks again, but the final check always runs, because a check can fail once by chance.
   */
  const check = async (final: boolean): Promise<Checked & { repeated?: boolean; found: Problem[] }> => {
    const putBack: Problem[] = [];
    const checked = await checkNow(final, putBack);
    // `found` is what the check itself found. A file that was put back is told to the agent, and is no fault of the app.
    return { ...checked, found: checked.problems, ...(checked.passed || !putBack.length ? {} : { problems: [...putBack, ...checked.problems] }) };
  };
  /** The last app that works, and what it lacks: some of its listing, its widget. A working app is never lost to either. */
  let working: { result: Checked & { app: CheckedApp }; plan: Plan; lacks?: Problem[]; noWidget?: string[] } | undefined;
  const handOver = async ({ result, plan, lacks, noWidget }: NonNullable<typeof working>) => {
    // The one place that every finished app passes, whichever way it got here.
    await mayGoOn('app', appParts({ request: options.request, source: result.app.source, shots: result.shots }));
    // A checker that doesn't say what its scenarios showed is taken at its word that they passed.
    const names = (JSON.parse(result.app.source.get('scenario.json')!.toString()) as { scenarios: { name: string }[] }).scenarios.map(({ name }) => name);
    if (result.ran.includes('scenario')) say(tried(result.tried ?? { proven: names, looked: [] }, result.tried ? plan.statements : []));
    delete report.decision;
    Object.assign(report, {
      outcome: 'ready', message: `The app passed every check${lacks ? ', but its listing is not complete' : ''}.${noWidget ? ' It has no widget yet.' : ''}`,
      files: { source: hashes(result.app.source), web: hashes(result.app.web) }, ...(result.replaced ? { replaced: result.replaced } : {}),
      ...(lacks ? { unlisted: lacks.map((p) => p.message) } : {}), ...(noWidget ? { withoutWidget: noWidget } : {}),
    });
    report.seconds = Math.round((Date.now() - started) / 1000);
    await options.accept(result.app, report, result.shots);
  };
  const noted = (check: Report['checks'][number], from: number, repeated = false, shots: Shot[] = []) => {
    report.checks.push(check);
    options.onCheck?.({ ...check, part, repeated, seconds: (Date.now() - from) / 1000, shots });
  };
  const checkNow = async (final: boolean, putBack: Problem[]): Promise<Checked & { repeated?: boolean }> => {
    const from = Date.now();
    const { source, problems } = await collectLive(work, signal, part !== 'app');
    const asWritten = new Map(source);
    if (part === 'app') source.delete(WIDGET);
    // Kept files are put back in the copy that is checked and delivered. Nothing is written into the agent's folder
    // from here, because the agent could have made a link of any part of it.
    for (const [path, bytes] of options.kept ?? []) {
      if (source.get(path)?.equals(bytes)) continue;
      source.set(path, bytes);
      putBack.push({ group: 'rules', message: `${path} was changed. The person agreed to that file, so it is put back as it was for every check and for the finished app. Put what you need into a file of your own.` });
    }
    for (const [path, bytes] of first?.files ?? []) {
      if (source.get(path)?.equals(bytes)) continue;
      source.set(path, bytes);
      putBack.push({ group: 'rules', message: `${path} was changed. It is locked with the tests, so it is put back as it was. Use correct_test if the test itself is wrong.` });
    }
    const files = own(source);
    const unlike = notAgreed(uses, source);
    const known = last?.files === files && (last.result.passed || !final) ? last.result : undefined;
    const result: Checked = known ?? (first && !first.files ? { passed: false, problems: [{ group: 'rules', message: TESTS_FIRST }], ran: [], shots: [] }
      : problems.length ? { passed: false, problems, ran: ['rules'], shots: [] }
      // The start passes every check, so only this says that no app was made.
      : files === (part === 'app' ? appAtStart : atStart) && part !== 'widget' && !options.finished ? { passed: false, problems: [UNCHANGED], ran: [], shots: [] }
      // A try that broke off before it reached the screen would pass too, with the screen that every app starts with.
      : options.finished === 'part' && !options.hasEarlier && source.get('src/App.tsx')?.toString() === noApp ? { passed: false, problems: [UNCHANGED], ran: [], shots: [] }
      : unlike.length ? { passed: false, problems: unlike, ran: ['rules'], shots: [] }
      : part === 'widget' && source.get(WIDGET)?.toString() === starting ? { passed: false, problems: [NO_WIDGET], ran: ['rules'], shots: [] }
      : part === 'widget' && unnamed(source) ? { passed: false, problems: unnamed(source)!, ran: ['rules'], shots: [] }
      // While the app is made, nobody has written its listing yet.
      : await options.checker.check(source, signal, ...(first && part === 'app' ? ['proof'] as const : [])));
    // The listing is made with the widget. It speaks of the app only, so a widget that fails must not take it along.
    // The checker names its problems with whatever else fails, so when it names none there is nothing wrong with it.
    if (first && part === 'widget' && working?.lacks && !result.passed && result.ran.length > 1 && !result.problems.some((p) => p.group === 'listing')) {
      const listing = source.get(LISTING_FILE), { app } = working.result;
      if (listing) {
        const { lacks: _, ...rest } = working;
        working = { ...rest, result: { ...working.result, app: { ...app, source: new Map([...app.source, [LISTING_FILE, listing]]) } } };
      }
    }
    if (!signal.aborted) {
      last = { files, result };
      await save({ files: asWritten, problems: result.problems.map(line) });
    }
    noted({ final, passed: result.passed, ran: result.ran, problems: result.problems.map(line) }, from, !!known, known ? [] : result.shots);
    return known ? { ...result, repeated: true } : result;
  };

  /** A new widget is the world that was chosen for it from three. One that is left as it was is not asked, and one that is only brought up to date keeps its own. */
  const unnamed = (source: Source): Problem[] | undefined => {
    // A widget that broke off while it was made never passed, so it is not one to leave as it was.
    const halfMade = ownWidget && options.finished === 'app' && (!options.hasEarlier || options.start.has(DRAWING));
    if (!halfMade && options.start.get(WIDGET)?.toString() === source.get(WIDGET)?.toString()) return undefined;
    if (ownWidget) {
      const wrong = [...drawingProblems(source), ...widgetOfApp(source, kit)];
      return wrong.length ? wrong : undefined;
    }
    const world = worldOf(source), chosen = report.world ?? worldOf(options.start);
    if (!world || !chosen) return [{ group: 'widget', message: `${WIDGET} doesn't say what the widget is, or it was never chosen. Call choose_world with three ideas, and write the one you draw into the file: export const world = 'a departure board';` }];
    return !sameWorld(world, chosen) ? [{ group: 'widget', message: `The widget says it is ${world}, and you chose ${chosen}. Draw what you chose, or choose again with choose_world.` }] : undefined;
  };

  let calls = 0;
  /** True once the app's listing was given up on, so the widget isn't held up by it. */
  let unlisted = false;
  let checking = false;
  const tools: HostTool[] = [...(options.plan ? [] : [planTool(`${asksFor} Write the app, then call check_app.`, (plan) => {
    report.plan = plan;
    if (plan.decision !== 'build') return planned.abort();
    if (options.onPlan) return options.onPlan(plan);
    say(plan.summary);
    for (const assumption of plan.assumptions) say(`Assuming: ${assumption}`);
  }, uses)]), // With a plan that the person has agreed to, these are the only ways to say that it promises too much.
    ...(plansFirst ? [technicalTool(() => report.plan, (technical) => {
      if (report.technical) report.rewrites = (report.rewrites ?? 0) + 1;
      report.technical = technical;
    }, () => !report.technical || !!last && !last.result.passed)] : []),
    ...(first?.tools ?? []),
    ...(options.plan ? refusalTools(() => options.plan!, uses, (plan) => { report.plan = plan; planned.abort(); }) : []), {
    name: 'check_app',
    description: 'Checks, builds and tries out the app in your folder. Returns problems to fix, or screenshots.',
    input: z.strictObject({}),
    async run() {
      if (report.plan?.decision !== 'build') return { isError: true, text: 'Call submit_plan first.' };
      if (plansFirst && !report.technical) return { isError: true, text: PLAN_FIRST };
      if (first && !first.files) return { isError: true, text: TESTS_FIRST };
      if (checking) return { isError: true, text: 'A check is already running.' };
      if (calls >= limits.checks) return { isError: true, text: 'No checks are left. Finish now. The final check runs by itself.' };
      calls++;
      checking = true;
      const from = Date.now();
      try {
        say('Checking the app');
        const result = await check(false);
        say(result.passed ? 'All checks passed' : fixing(result.problems));
        // The pictures of a result the agent has already seen would only be paid for again.
        if (result.repeated) {
          return {
            text: result.passed ? 'Nothing has changed since the last check, which passed. It was not run again. Stop now.'
              : `Nothing has changed since the last check, so it was not run again. Change the app first. These problems remain:\n${result.problems.map(line).join('\n')}`,
            isError: !result.passed,
          };
        }
        return {
          text: result.passed ? 'All checks passed. Look at the screenshots, fix anything that looks wrong, then stop.' : result.problems.map(line).join('\n'),
          images: result.shots.map((s) => s.png), isError: !result.passed,
        };
      } catch (error) {
        // This goes to the AI service, and an error can name folders on this computer. The full text stays in the report.
        if (signal.aborted) return { isError: true, text: 'The run was stopped.' };
        noted({ final: false, passed: false, ran: [], problems: [String(error)], crashed: true }, from);
        return { isError: true, text: 'The check itself failed. This is not a problem in your app. Try once more, then stop.' };
      } finally {
        checking = false;
      }
    },
  }, ...(options.tryOut ? tryTool({
    checker: options.checker, signal,
    notNow: () => (report.plan?.decision !== 'build' ? 'Call submit_plan first.' : plansFirst && !report.technical ? PLAN_FIRST : first && !first.files ? TESTS_FIRST : undefined),
    async collect() {
      const { source, problems } = await collectLive(work, signal, false);
      if (problems.length) return problems.map(line).join('\n');
      for (const [path, bytes] of [...options.kept ?? [], ...first?.files ?? []]) source.set(path, bytes);
      return without(source);
    },
    alone(tried) {
      if (checking) return undefined;
      checking = true;
      say('Trying it out');
      return tried().finally(() => { checking = false; });
    },
    onTry: (count) => { report.tries = count; },
  }) : []), ...(options.widget === false || ownWidget ? [] : worldTools(options.worlds ?? [], (world) => { report.world = world; }))];

  const failed = async (error: unknown) => {
    report.outcome = error instanceof Stop ? error.outcome : 'agent-failed';
    report.message = error instanceof Stop ? error.message : 'Something went wrong while making the app. Nothing was installed.';
    delete report.files;
    if (!(error instanceof Stop)) report.checks.push({ final: true, passed: false, ran: [], problems: [String(error)], crashed: true });
  };
  try {
    await mkdir(work); // First, because it is copied at the end whatever happens.
    await mayGoOn('plan', planParts(options.request, options.photos));
    interrupted();
    await writeSource(new Map([...options.start, ...kit]), work); // An app's own source never holds the kit.
    let request = first && handedIn ? `${options.request}\n\nThe tests for this were locked in an earlier try that broke off. Read app.json and scenario.json, list the files, see which are written, and go on from there.\n${technicalText(options.technical!)}` : plansFirst && options.technical ? `${options.request}\n\nThis was planned for an earlier try that broke off. It is accepted, so don't hand in another one. List the files, see which are written, and go on from there.\n${technicalText(options.technical)}` : options.request;
    let session: string | undefined;
    let agentUsd = 0;
    let before: { files: string | undefined; problems: string } | undefined;
    let photos = options.photos ?? [];
    // It was finished before, and only its safety check is missing. Building it again would only cost more.
    let whole = false;
    if (options.finished === 'same' && report.plan) {
      const first = part, widget = options.start.get(WIDGET)?.toString();
      // It may have been finished without a widget. Then the file holds the one that every app starts with.
      if (widget && widget !== starting) part = 'both';
      const result = await check(true);
      interrupted();
      if (result.passed && result.app) {
        await handOver({ result: { ...result, app: result.app }, plan: report.plan, ...(part === 'app' ? { noWidget: ['It was not made.'] } : {}) });
        whole = true;
      }
      part = first;
    }
    // The app was right and its widget was not made yet. A check costs nothing, and the agent is asked only for the rest.
    let ready = options.finished === 'app' && !!report.plan && options.widget !== false;
    for (let round = 0; !whole; round++) {
      const left = budget.limitUsd - report.estimatedCostUsd;
      let ended: 'done' | 'turns' | 'cost' | 'stopped' | 'error' = 'error';
      let detail = '';
      const goesOn = ready;
      ready = false;
      if (goesOn) ended = 'done';
      else for await (const event of options.agent.run({
        folder: work, instructions, request, photos, tools, model: options.model,
        limits: { turns: limits.turns, costUsd: left }, budget, ...(session ? { resume: session } : {}), ...(first ? { mayWrite: (path: string) => first.mayWrite(path) } : plansFirst ? { mayWrite: () => !!report.technical || PLAN_FIRST } : {}),
      }, signal)) {
        if (event.type === 'progress') {
          say(event.text);
          // A crash must not make what was paid for look free, nor lose what was written since the last check.
          if (budget.spentUsd + safetyUsd > point.spentUsd) await save(await written());
          continue;
        }
        ({ reason: ended, session } = event);
        detail = event.detail ?? '';
        agentUsd += event.costUsd;
      }
      if (!goesOn) photos = [];
      // The relay also counts replies that were cut off, which the agent may not know about.
      report.estimatedCostUsd = Math.max(agentUsd, budget.spentUsd) + safetyUsd;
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
      const over = () => new Stop('limit', `I stopped before the app was ready, because ${report.estimatedCostUsd > limits.costUsd ? 'it passed' : 'the next step could have passed'} the limit of ${usd(limits.costUsd)}. ${usd(report.estimatedCostUsd)} was spent. Nothing was installed.`);
      // The final check costs nothing. So what passed before the money ran out is not lost for want of a last word about it.
      const unpaid = ended === 'cost' && report.estimatedCostUsd <= limits.costUsd && !!plan && !!last?.result.passed;
      if (!unpaid && (ended === 'cost' || report.estimatedCostUsd > limits.costUsd)) throw over();
      if (ended === 'turns') throw new Stop('limit', 'This took too many steps, so I stopped. Nothing was installed.');
      if (!plan) throw new Stop('agent-failed', 'The agent did not make a plan. Nothing was installed.');

      say('Running the final checks');
      const result = await check(true);
      interrupted();
      const spent = round >= limits.repairs || report.estimatedCostUsd >= budget.limitUsd;
      const app = result.app;
      const onlyListing = !result.passed && !!app && result.found.length > 0 && result.found.every((p) => p.group === 'listing');
      const lacks = !result.passed ? result.found : first && part === 'app' ? [NOT_LISTED] : undefined;
      const noWidget = part === 'app' ? ['It was not made.'] : undefined;
      if (app && (result.passed || onlyListing)) working = { result: { ...result, app }, plan, ...(lacks ? { lacks } : {}), ...(noWidget ? { noWidget } : {}) };
      // Once the repairs are used up, an app that lacks only its listing is handed over without one. So is one whose
      // listing was given up on before its widget was made.
      if (working && app && (result.passed || (onlyListing && (spent || unlisted)))) {
        if (result.passed) await save({ done: part === 'app' ? 'app' : 'whole' });
        if (part !== 'app') {
          await handOver(working);
          break;
        }
        // The app is done. Now its widget, from the picture of the app as it is, with its own checks and repairs.
        part = 'widget';
        unlisted = !!lacks && !first;
        calls = 0;
        round = -1;
        before = undefined;
        const picture = firstScreens(result.shots).light;
        photos = picture ? [picture] : [];
        const has = options.start.has(WIDGET) && options.start.get(WIDGET)!.toString() !== starting;
        request = ownWidget ? ownWidgetRequest(has) : widgetRequest(has, photos.length > 0, options.worlds ?? []);
        if (first) request = `${request}\nWrite listing.json too, as "listing.json" in your instructions says, from the app as it is now.`;
        // A new talk knows nothing of the app yet.
        if (goesOn) request = `Your folder holds a finished app. ${plan.summary}\nRead its files first.\n\n${request}`;
        say('Making its widget');
        continue;
      }
      // It was right when it was saved and is not now, so it is gone on with like any unfinished try.
      if (goesOn) {
        delete point.done;
        round = -1;
        continue;
      }
      if (part === 'widget' && working?.noWidget) working.noWidget = result.problems.map(line);
      if (unpaid) throw over();
      if (spent) {
        const decision = report.decision = explain(result.problems, { hasEarlier: options.hasEarlier });
        throw new Stop('checks-failed', [decision.problem, 'Nothing was installed.', decision.stillWorks].filter(Boolean).join(' '));
      }
      say(fixing(result.problems));
      const problems = result.problems.map(line).join('\n');
      const again = before?.files === last?.files ? 'Nothing in the app has changed since the last final check, so the same problems are still there. '
        : before?.problems === problems ? 'Your changes did not fix anything: these are exactly the same problems as before. Read the files they name again before you change them. ' : '';
      before = { files: last?.files, problems };
      request = `${again}The final check found problems. Fix them:\n${problems}`;
    }
  } catch (error) {
    // Whatever ended the work on the listing or the widget, a limit, the AI service or a repair that broke the app: what worked
    // before is handed over. Only the person's own stop hands over nothing.
    // An app that the safety check or the builder itself has turned away is never handed over.
    const barred = error instanceof Stop && (error.outcome === 'declined' || error.outcome === 'unchecked');
    const kept = working && !barred && !options.signal?.aborted ? working : undefined;
    let ended = error;
    const handed = kept && await handOver(kept).then(() => true, (problem: unknown) => {
      if (problem instanceof Stop) ended = problem;
      return false;
    });
    if (!handed) await failed(options.signal?.aborted && !(ended instanceof Stop) ? new Stop('stopped', 'You stopped this run. Nothing was installed.') : ended);
  } finally {
    planned.abort();
    report.seconds = Math.round((Date.now() - started) / 1000);
    if (options.keepIn) {
      await mkdir(options.keepIn, { recursive: true });
      if (report.outcome === 'declined' || report.outcome === 'not-possible') await saves.forget();
      else {
        // The agent may have written more since the last check, and nothing writes there any more.
        const { source } = await collectLive(work, undefined, false).catch(() => ({ source: new Map() as Source }));
        await save({ files: source });
        if (point.files) report.saved = true;
      }
      await cp(work, join(options.keepIn, 'work'), { recursive: true, verbatimSymlinks: true });
      await writeFile(join(options.keepIn, 'report.json'), JSON.stringify(report, null, 2) + '\n');
    }
    await rm(folder, { recursive: true, force: true });
  }
  return report;
}

/** What `app.json` asks for, or nothing when that can't be read or is not allowed. The checker says what is wrong with it. */
function accessOf(source: Source): Outside[] | undefined {
  try {
    const items = z.array(outsideShape).safeParse((JSON.parse(source.get('app.json')?.toString() ?? '') as { access?: unknown }).access ?? []);
    return items.success && !outsideProblems(items.data).length ? items.data : undefined;
  } catch {
    return undefined;
  }
}

export const usesOfApp = (source: Source): Uses => usesFrom(accessOf(source));

/**
 * What a person agreed that the app uses: the plan they approved, or else what they already have. Never anything the
 * builder wrote in this run. A new app without an approved plan starts from the template, so it may use nothing.
 */
export const agreedUses = ({ plan, uses, start }: RunOptions): Uses => (plan ? plan.uses ?? {} : uses ?? usesOfApp(start));

/** The app uses what was agreed, no more and no less: by the words a person reads, and by the operations behind them. */
export function notAgreed(uses: Uses, source: Source): Problem[] {
  const access = accessOf(source);
  if (!access) return [];
  const was = asOutside(uses);
  const unlike = (names: (items: Outside[]) => string[]) => {
    const [agreed, asked] = [names(was), names(access)];
    return { agreed, more: asked.filter((a) => !agreed.includes(a)), less: agreed.filter((a) => !asked.includes(a)) };
  };
  const words = unlike(usesOf);
  const { agreed, more, less } = words.more.length || words.less.length ? words
    : unlike((items) => items.flatMap((a) => (a.capability === 'block' ? a.operations.map((o) => operationKey(a.name, o)) : [])));
  const problem = (message: string): Problem => ({ group: 'rules', message: `app.json access: ${message}` });
  return [
    ...(more.length ? [problem(`It asks for ${listed(more)}, and the list the person agreed to ${agreed.length ? `says ${listed(agreed)}` : 'names nothing of the kind'}. Ask for exactly what was agreed.`)] : []),
    ...(less.length ? [problem(`The person agreed that the app uses ${listed(less)}, and app.json doesn't ask for that. Name the block, the same operations and the same days${OR_ADDRESS && ','}${OR_ADDRESS}.`)] : []),
  ];
}

const PLAN_FIRST = 'Hand in your technical plan with submit_technical_plan first. No file can be written before it.';

const NOT_LISTED: Problem = { group: 'listing', message: 'It was not made.' };

const NO_WIDGET: Problem = { group: 'widget', message: `${WIDGET} is still the one that every app starts with. Write this app's own widget, as "The widget" in your instructions says, then call check_app.` };

/** What the agent is asked for once the app is done. */
const widgetRequest = (has: boolean, picture: boolean, taken: string[]) => [
  `The app is done and passed every check. Now ${has ? 'bring its widget up to date with it' : 'make its widget'}, in ${WIDGET}, as "The widget" in your instructions says.`,
  picture ? "The picture is the app's first screen as it is now. The widget is not that screen made small. It shows the same one answer, as a thing of its own." : '',
  has ? 'If the widget is still right, leave it as it is and stop. If only its data changed, keep its world.' : '',
  `First find its world. This is the library:\n${worldList()}`,
  taken.length ? `This person's other widgets already are: ${taken.join(', ')}. Choose something that looks like none of them.` : '',
  "Open two or three of these with open_worlds, at least one with an example, to see how a good one is drawn. Then think of three ideas for this app, far apart from each other, and call choose_world. An idea of your own that could belong to no other app is better than one from the list.",
  "Then write the widget, call check_app, look at its three pictures as the guide says, fix what looks wrong, and stop. Leave the app as it is. You may only move its drawing into a file that the app and the widget share, and the app must look the same afterwards.",
].filter(Boolean).join('\n');

/** The same for a widget that is the app's own picture. */
const ownWidgetRequest = (has: boolean) => [
  `The app is done and passed every check. Now ${has ? 'bring its widget up to date with it' : 'make its widget'}, in ${WIDGET}, as "The widget" in your instructions says.${has ? ' If the widget is still right, leave it as it is and stop.' : ''}`,
  `The picture is the app's first screen as it is now. The drawing people know the app by belongs in ${DRAWING}: a component that only draws, and gets everything it shows as props. If it isn't there yet, move it there with its styles, and let the screen import it. The app must look the same afterwards. Change nothing else in the app.`,
  'Then draw the widget from it, call check_app, look at its three pictures, fix what looks wrong, and stop.',
].join('\n');

const UNCHANGED: Problem = { group: 'build', message: 'Nothing in the app has been changed yet. Write the app that the plan describes, then call check_app.' };
export const line = (problem: { group: string; message: string }) => `[${problem.group}] ${problem.message}`;
export const duration = (ms: number) => (ms >= 60_000 ? `${Math.round(ms / 60_000)} minute` : `${ms / 1000} second`);
