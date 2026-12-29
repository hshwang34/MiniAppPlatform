import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { HostTool } from './agent/types.ts';
import { Budget } from './budget.ts';
import { NOTHING_OUTSIDE, usesLines } from './catalog.ts';
import { forget, keep, keyOf, latest, STEPS, type StepName } from './step-saves.ts';
import { firstScreens, type Checked, type CheckedApp, type Shot, type Step } from './checks.ts';
import { drawingProblems, widgetOfApp } from './drawing.ts';
import { explain, fixing, tried, untested } from './explain.ts';
import { DRAWING, jobInstructions, OWNS, type Role } from './jobs.ts';
import { readKit, TEMPLATE } from './kit.ts';
import { planTool, type Plan } from './plan.ts';
import { agreedUses, duration, LIMITS, line, notAgreed, refusalTools, safetyGate, Stop, usd, type Report, type RunOptions } from './run.ts';
import { appParts, planParts } from './safety/material.ts';
import { collectLive, hashes, KIT, LISTING_FILE, WIDGET, writeSource, type Problem, type Source } from './source.ts';
import { agreedText, technicalText, technicalTool, type Technical } from './technical.ts';

const TESTS = 'scenario.json';
/** How much of the money may be gone when a step ends, so that the early ones leave enough for the later ones. */
const SHARE: Record<StepName, number> = { plan: 0.2, app: 0.65, proof: 0.9, finish: 1 };
/** How often the technical plan is written anew, for one app. */
export const REWRITES = 2;
/** The most rounds in one step, whatever the problems are. */
const ROUNDS = 10;
/** How often the verifier is asked again about tests that fail without a finding. Then the builder looks at them. */
const ASKED_AGAIN = 2;
const TITLE: Record<StepName, string> = { plan: 'thinking it through', app: 'making the app', proof: 'proving that it works', finish: 'making its widget' };

const findingShape = z.strictObject({
  findings: z.array(z.strictObject({
    scenario: z.string().min(1).max(200).describe('The name of the scenario that fails because of it. Its steps show it.'),
    statement: z.int().min(1).optional().describe('The number of the statement of the agreed plan that is broken. Leave it out when none is.'),
    expected: z.string().min(1).max(400), happened: z.string().min(1).max(400),
  })).min(1).max(10),
});
type Finding = z.infer<typeof findingShape>['findings'][number];
const disputeShape = z.strictObject({ scenario: z.string().min(1).max(200), because: z.string().min(1).max(400).describe('What in the agreed plan the test goes against or goes beyond.') });

const nameIn = ({ message }: Problem) => /^"(.+?)" at /.exec(message)?.[1];
/** What a problem is about, without what differs from one check to the next. */
const about = (problem: Problem) => `${problem.group} ${nameIn(problem) ?? problem.message.replace(/"[^"]*"|\d+/g, '').slice(0, 60)}`;

/**
 * Sees when the work goes in circles. A problem is repaired twice. The third time, the technical plan is looked at
 * again. If the problem is there after that, the person is asked.
 */
export class Circles {
  private seen = new Map<string, number>();
  private readonly rethought = new Set<string>();
  private readonly repairs: number;

  constructor(repairs: number) {
    this.repairs = repairs;
  }

  next(problems: Problem[], canRethink: boolean): 'repair' | 'rethink' | 'ask' {
    const now = [...new Set(problems.map(about))];
    this.seen = new Map(now.map((key) => [key, (this.seen.get(key) ?? 0) + 1]));
    const stuck = now.filter((key) => this.seen.get(key)! > this.repairs);
    if (now.some((key) => this.rethought.has(key)) || (stuck.length && (!canRethink || !this.repairs))) return 'ask';
    if (!stuck.length) return 'repair';
    for (const key of stuck) this.rethought.add(key);
    this.seen.clear();
    return 'rethink';
  }
}

/** A folder of one agent, written from what is there when its job begins. */
interface Desk { role: Role; folder: string; base: Source; session?: string; calls: number }

/**
 * Builds an app in four steps. The order is fixed here, and no agent can change it: a step begins when the one before
 * has passed. After each step everything is kept, and a later try goes on from there. It takes the same options as
 * `runBuilder` and gives the same report, so either can be used. See docs/product/briefs/017-builder-in-steps.md.
 */
export async function runSteps(options: RunOptions): Promise<Report> {
  const limits = { ...LIMITS, ...options.limits };
  const started = Date.now();
  const kit = await readKit();
  const texts = Object.fromEntries(await Promise.all((Object.keys(OWNS) as Role[]).map(async (role) => [role, await jobInstructions(role, options.instructions, kit)] as const))) as Record<Role, string>;
  const report: Report = {
    outcome: 'agent-failed', message: '', request: options.request, agent: options.agent.name, model: options.model,
    instructions: createHash('sha256').update(Object.values(texts).join('\n')).digest('hex').slice(0, 12),
    ...(options.plan ? { plan: options.plan } : {}), checks: [], estimatedCostUsd: 0, startedAt: new Date(started).toISOString(), seconds: 0, steps: [],
  };
  // Outside the home folder, because the agents see these paths and they would hold the person's user name.
  const room = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-run-'));
  const time = AbortSignal.timeout(limits.timeMs);
  const refused = new AbortController();
  const signal = AbortSignal.any([time, refused.signal, ...(options.signal ? [options.signal] : [])]);
  const say = (text: string) => options.onProgress?.(text);
  const uses = agreedUses(options);
  const kept: Source = options.kept ?? new Map();
  const budget = new Budget(limits.costUsd - limits.reviewUsd);
  let agentUsd = 0, safetyUsd = 0;
  const mayGoOn = safetyGate(options, report, (paid) => { safetyUsd += paid; report.estimatedCostUsd += paid; });
  const interrupted = () => {
    if (options.signal?.aborted) throw new Stop('stopped', 'You stopped this run. Nothing was installed.');
    if (time.aborted) throw new Stop('limit', `I stopped at the ${duration(limits.timeMs)} limit before the app was ready. Nothing was installed.`);
  };

  // Where the app stands. Only a step that has passed changes `source`.
  const home = options.keepIn && join(options.keepIn, 'steps');
  const folders = [...(home ? [home] : []), ...options.earlier ?? []];
  const beginning: Source = new Map([...options.start, ...kept]);
  const starting = (await readFile(join(TEMPLATE, WIDGET))).toString();
  const key = keyOf(options.sameAs ?? options.request, options.plan ?? null, uses, hashes(kept), hashes(options.start));
  let source = beginning;
  let technical: Technical | undefined;
  let rewrites = 0;
  const notes: string[] = [];
  /** Tests that showed something true that breaks no statement. They are taken out, and it is noted. */
  const dropped = new Set<string>();
  let step: StepName = 'plan';
  let last: Desk | undefined;
  /** The app as it was last seen open, and its pictures. */
  let opened: { source: Source; shots: Shot[] } | undefined;
  /** The last app that passed its proof, and what it lacks. It is never lost to its widget or listing. */
  let working: { result: Checked & { app: CheckedApp }; lacks?: Problem[]; noWidget?: string[] } | undefined;

  const agreed = () => report.plan as Plan;
  const own = (files: Source) => JSON.stringify(hashes(new Map([...files].filter(([path]) => !path.startsWith(KIT)))));
  /** There is an app already. A wish that is only about its widget or listing leaves the rest as it is. */
  const improves = options.hasEarlier || options.start.has(DRAWING);
  const untouched = (files: Source) => { const but = (from: Source) => own(new Map([...from].filter(([path]) => path !== TESTS))); return but(files) === but(beginning); };
  const mine = (role: Role, path: string) => OWNS[role](path) && !kept.has(path);

  const desk = async (role: Role, base: Source): Promise<Desk> => {
    const folder = join(room, `${role}-${Math.random().toString(36).slice(2, 8)}`);
    await mkdir(folder);
    await writeSource(new Map([...base, ...kit]), folder);
    return last = { role, folder, base, calls: 0 };
  };

  /** Reads back only what belongs to this job. Everything else is as it was, whatever the agent did in its folder. */
  const takeBack = async ({ role, folder, base }: Desk, by = signal): Promise<{ source: Source; problems: Problem[]; strange: Problem[] }> => {
    const { source: found, problems } = await collectLive(folder, by, false);
    const whole: Source = new Map([...base].filter(([path]) => !mine(role, path)));
    const strange: Problem[] = [];
    for (const [path, bytes] of found) {
      if (mine(role, path)) whole.set(path, bytes);
      else if (!base.get(path)?.equals(bytes)) strange.push({ group: 'rules', message: `${path} is not part of your job, so your change to it does not count. The check used it as it was.` });
    }
    const tests = whole.get(TESTS);
    if (dropped.size && tests) whole.set(TESTS, without(tests, dropped));
    return { source: whole, problems, strange };
  };

  const known = new Map<string, Checked>();
  /** The newest files that passed each check. An agent that is cut off in the middle of a last touch loses only that. */
  const good = new Map<Step, Source>();
  /** Tests that were begun, and the app as it was repaired for them. The next try goes on from here when this one ends first. */
  let halfway: Source | undefined;
  /** Checks what is on a desk. A result that passed holds for the same files. One that failed is tried again when it counts. */
  const check = async (at: Desk, part: Step, final: boolean, extra: { fresh?: boolean; noWidget?: boolean; by?: AbortSignal } = {}) => {
    const from = Date.now(), by = extra.by ?? signal;
    const { source: whole, problems: unread, strange } = await takeBack(at, by);
    const files: Source = new Map([...whole].filter(([path]) => path !== WIDGET || (part === 'all' && !extra.noWidget)));
    const id = `${part} ${own(files)}`, before = known.get(id);
    const again = !extra.fresh && before && (before.passed || !final) ? before : undefined;
    const early = again ? [] : [...unread, ...notAgreed(uses, files), ...ruled(part, files, extra.noWidget)];
    const result: Checked = again ?? (early.length ? { passed: false, problems: early, ran: ['rules'], shots: [] } : await options.checker.check(files, by, part));
    if (!by.aborted) known.set(id, result);
    if (result.passed) good.set(part, whole);
    if (firstScreens(result.shots).light) opened = { source: files, shots: result.shots };
    const note = { final, passed: result.passed, ran: result.ran, problems: result.problems.map(line) };
    report.checks.push(note);
    options.onCheck?.({ ...note, part: part === 'all' ? 'widget' : 'app', repeated: !!again, seconds: (Date.now() - from) / 1000, shots: again ? [] : result.shots });
    return { result, whole, repeated: !!again, told: result.passed ? [] : [...strange, ...result.problems] };
  };
  /** What this way of building asks for beside the checks of every app. */
  const ruled = (part: Step, files: Source, noWidget = false): Problem[] => {
    if (part !== 'all') {
      if (!improves && own(files) === own(new Map([...beginning].filter(([path]) => path !== WIDGET)))) return [UNCHANGED];
      // An app from before there were steps has its drawing somewhere else.
      return options.hasEarlier && !options.start.has(DRAWING) ? [] : drawingProblems(files);
    }
    if (noWidget) return [];
    if (improves && untouched(files)) return [UNCHANGED];
    return !files.has(WIDGET) || files.get(WIDGET)?.toString() === starting ? [NO_WIDGET] : widgetOfApp(files, kit);
  };

  const checkTool = (at: () => Desk, part: Step, name: string, description: string, passed: (result: Checked) => string): HostTool => {
    let checking = false;
    return {
      name, description, input: z.strictObject({}),
      async run() {
        if (checking) return { isError: true, text: 'A check is already running.' };
        if (at().calls >= limits.checks) return { isError: true, text: 'No checks are left. Finish now. The final check runs by itself.' };
        at().calls++;
        checking = true;
        try {
          say(part === 'proof' ? 'Trying the app out' : part === 'all' ? 'Checking the widget' : 'Checking the app');
          const { result, whole, repeated, told } = await check(at(), part, false);
          if (part === 'proof' && ran(result)) halfway = whole;
          say(result.passed ? 'All checks passed' : fixing(result.problems));
          if (repeated) return { text: result.passed ? 'Nothing has changed since the last check, which passed. Stop now.' : `Nothing has changed since the last check, so it was not run again. These problems remain:\n${told.map(line).join('\n')}`, isError: !result.passed };
          return { text: result.passed ? passed(result) : told.map(line).join('\n'), images: pictures(result, part), isError: !result.passed };
        } catch (error) {
          if (signal.aborted) return { isError: true, text: 'The run was stopped.' };
          // An error can name folders on this computer, and this goes to the AI service. The full text stays in the report.
          report.checks.push({ final: false, passed: false, ran: [], problems: [String(error)], crashed: true });
          return { isError: true, text: 'The check itself failed. This is not a problem in the app. Try once more, then stop.' };
        } finally {
          checking = false;
        }
      },
    };
  };

  const overLimit = () => new Stop('limit', `I stopped before the app was ready, because the next step could have passed the limit of ${usd(limits.costUsd)}. ${usd(report.estimatedCostUsd)} was spent. Nothing was installed.`);

  /** Gives an agent its job, or goes on with it. `share` means that this step has used what it may, and the run goes on. */
  const ask = async (at: Desk, request: string, tools: HostTool[], photos: Uint8Array[] = []): Promise<'done' | 'share'> => {
    const left = budget.limitUsd * SHARE[step] - report.estimatedCostUsd;
    if (left <= 0) return 'share';
    let ended: 'done' | 'turns' | 'cost' | 'stopped' | 'error' = 'error', detail = '';
    for await (const event of options.agent.run({
      folder: at.folder, instructions: texts[at.role], request, photos, tools, model: options.model, ...(REPLY[at.role] ? { maxReply: REPLY[at.role]! } : {}), mayWrite: (path) => mine(at.role, path),
      limits: { turns: limits.turns, costUsd: left }, budget, ...(at.session ? { resume: at.session } : {}),
    }, signal)) {
      if (event.type === 'progress') { say(event.text); continue; }
      ended = event.reason;
      at.session = event.session;
      detail = event.detail ?? '';
      agentUsd += event.costUsd;
    }
    report.estimatedCostUsd = Math.max(agentUsd, budget.spentUsd) + safetyUsd;
    interrupted();
    const plan = report.plan as Plan | undefined;
    if (plan && plan.decision !== 'build') {
      throw new Stop(plan.decision === 'decline' ? 'declined' : 'not-possible', plan.decision === 'decline' ? plan.reason! : `${plan.reason} ${plan.summary} Shall I make that instead?`);
    }
    // Checks cost nothing, so what is there is still checked, and handed on when it passes.
    if (budget.refused || report.estimatedCostUsd >= limits.costUsd) return 'share';
    if (ended === 'error' || ended === 'stopped') throw new Stop('agent-failed', `The AI service stopped before the app was ready. Nothing was installed.${detail ? ` (${detail})` : ''}`);
    if (ended === 'turns') throw new Stop('limit', 'This took too many steps, so I stopped. Nothing was installed.');
    return ended === 'cost' ? 'share' : 'done';
  };

  const failedChecks = (problems: Problem[]) => {
    const decision = report.decision = explain(problems, { hasEarlier: options.hasEarlier });
    return new Stop('checks-failed', [decision.problem, 'Nothing was installed.', decision.stillWorks].filter(Boolean).join(' '));
  };
  const refusals = () => refusalTools(agreed, uses, (plan) => { report.plan = plan; refused.abort(); });
  const asksFor = usesLines(uses).length ? `"access" in app.json asks for exactly this, with a reason each: ${JSON.stringify(uses)}` : `The app uses ${NOTHING_OUTSIDE}, so app.json has no "access".`;
  // With a plan that came along, the request already tells it. The numbers of the statements are only here.
  const job = () => [`What the person asked for:\n${options.request}`, agreedText(agreed()), asksFor, technical ? technicalText(technical) : ''].filter(Boolean).join('\n\n');

  /** Step 1, and again when the tests found something that repairs didn't solve. */
  const think = async (from: Source, findings?: string) => {
    const at = await desk('planner', from);
    let made: Technical | undefined;
    const tools = [
      ...(report.plan ? refusals() : [planTool('Now call submit_technical_plan.', (plan) => {
        report.plan = plan;
        if (plan.decision !== 'build') return refused.abort();
        if (options.onPlan) return options.onPlan(plan);
        say(plan.summary);
      }, uses)]),
      technicalTool(() => report.plan, (plan) => { made = plan; }),
    ];
    const request = [
      report.plan ? job() : `${options.request}\n\n${asksFor}`,
      options.hasEarlier && !findings ? 'Your folder holds the app as it is now. The person wants it changed.' : '',
      findings ? `Your folder holds the app. It was built from this technical plan and repaired, and these problems are still there:\n${findings}\n\nWrite the technical plan anew.` : 'Think it through, and call submit_technical_plan.',
    ].filter(Boolean).join('\n\n');
    await ask(at, request, tools, findings ? [] : options.photos);
    if (!made) await ask(at, 'You have not handed over a technical plan yet. Call submit_technical_plan now.', tools);
    if (!made && !technical) throw new Stop('agent-failed', 'The agent did not make a plan. Nothing was installed.');
    technical = made ?? technical;
  };
  const rethink = async (from: Source, problems: Problem[]) => {
    rewrites++;
    say('Looking at the plan again');
    await think(from, problems.map(line).join('\n'));
  };

  const disputes = new Set<string>(), settled = new Set<string>();
  const builderTools = (at: Desk, part: Step): HostTool[] => [
    checkTool(() => at, part, 'check_app', part === 'app' ? 'Checks, builds and opens the app in your folder. Returns problems to fix, or screenshots.' : 'Checks the app in your folder and runs the tests. Returns problems to fix, or screenshots.',
      () => 'All checks passed. Look at the screenshots, fix anything that looks wrong, then stop.'),
    ...refusals(),
    ...(part === 'app' ? [] : [{
      name: 'dispute_test', description: 'Says that a failing test asks for something the agreed plan does not. The tester then names the statement it proves, or takes it back.', input: disputeShape,
      async run(input: unknown) {
        const read = disputeShape.safeParse(input);
        if (!read.success) return { isError: true, text: z.prettifyError(read.error) };
        const { scenario } = read.data;
        if (settled.has(scenario)) return { isError: true, text: 'The tester has looked at this test again and kept it. Make the app pass it.' };
        if (!namesOf(at.base).includes(scenario)) return { isError: true, text: `There is no test with that name. The tests are: ${namesOf(at.base).join('; ')}` };
        disputes.add(scenario);
        return { text: 'The tester will look at it again. Fix what else is left, then stop.' };
      },
    } satisfies HostTool]),
  ];

  const circles = new Circles(limits.repairs);
  const canRethink = () => rewrites < REWRITES;

  /** What is wrong with an app that an earlier try left. */
  let mend: Problem[] | undefined;
  /** Step 2. */
  const make = async () => {
    let at = await desk('builder', source), photos = options.photos ?? [];
    let request = `${job()}\n\n${improves ? 'Your folder holds the app as it is now. Change it as the person asks, and keep everything else. If all they ask is about the widget or the listing, change nothing and stop: that comes later.' : 'Write the app: first its logic, then its drawing, then its screen.'} Then call check_app.`;
    if (mend) request = `${job()}\n\nYour folder holds the app so far, with these problems:\n${mend.map(line).join('\n')}\n\nFix them, and call check_app.`;
    for (let round = 0; ; round++) {
      const ended = await ask(at, request, builderTools(at, 'app'), photos);
      photos = [];
      const { result, whole, told } = await check(at, 'app', true);
      interrupted();
      if (result.passed) return whole;
      const passed = good.get('app');
      if (ended === 'share' && passed) return passed;
      if (ended === 'share') throw overLimit();
      const next = round >= ROUNDS ? 'ask' : circles.next(result.problems, canRethink());
      if (next === 'ask') throw failedChecks(result.problems);
      say(fixing(result.problems));
      if (next === 'rethink') {
        await rethink(whole, result.problems);
        at = await desk('builder', whole);
        request = `${job()}\n\nYour folder holds the app so far. It was built from an earlier technical plan and has these problems:\n${told.map(line).join('\n')}\n\nBring it in line with the plan above.`;
      } else request = `The final check found problems. Fix them:\n${told.map(line).join('\n')}`;
    }
  };

  /** Step 3. The verifier writes the tests, the builder repairs the app, and neither can touch the other's files. */
  const prove = async () => {
    const before = source; // What passed step 2. A new plan starts from here, and not from repairs that went wrong.
    const found = new Map<string, Finding>();
    const { statements } = agreed();
    let at = await desk('verifier', source), asked = 0, reminded = false;
    const ofStatement = (scenario: string) => untested([scenario], statements).length < statements.length;
    const tools = (): HostTool[] => [
      checkTool(() => at, 'proof', 'run_tests', 'Runs scenario.json in the real app, in two places and at two times of day, with every fixed check. Returns what fails, or screenshots.', (result) => {
        const missing = untested(namesOf(result.app?.source), statements), looked = result.tried?.looked ?? [];
        return ['Everything passes.', missing.length ? `No test is named after these statements: ${missing.join('; ')}` : '', looked.length ? `These only look and try nothing: ${looked.join('; ')}` : '', missing.length || looked.length ? 'Improve that, then stop.' : 'Stop here.'].filter(Boolean).join('\n');
      }),
      {
        name: 'report_findings', description: 'Reports what the app does wrong. Each finding names a scenario in scenario.json that fails because of it. The tests are run again, and only what fails then counts.', input: findingShape,
        async run(input: unknown) {
          const read = findingShape.safeParse(input);
          if (!read.success) return { isError: true, text: z.prettifyError(read.error) };
          const { findings } = read.data;
          const unknown = findings.find((f) => (f.statement ?? 1) > statements.length);
          if (unknown) return { isError: true, text: `The agreed plan has ${statements.length} statements, so there is no number ${unknown.statement}.` };
          if (at.calls >= limits.checks) return { isError: true, text: 'No checks are left. Finish now. The final check runs by itself.' };
          at.calls++;
          say('Trying again what went wrong');
          const { result } = await check(at, 'proof', false, { fresh: true });
          const failing = new Set(result.problems.map(nameIn));
          const real = findings.filter((f) => failing.has(f.scenario)), not = findings.filter((f) => !failing.has(f.scenario));
          // Then no test ran at all, so this says nothing about the findings.
          const fixed = result.problems.find((p) => p.group !== 'scenario' && !ofTests(p));
          if (!real.length && fixed) return { isError: true, text: `The fixed checks already refuse this app, so the tests did not run: ${fixed.message.slice(0, 300)} Don't look into it. Finish now. The builder is told, and you see the app again after that.` };
          const unnumbered = real.filter((f) => !f.statement && ofStatement(f.scenario));
          if (unnumbered.length) return { isError: true, text: `These are named after a statement of the agreed plan. Report them again with its number: ${unnumbered.map((f) => f.scenario).join('; ')}.` };
          for (const finding of real) found.set(finding.scenario, finding);
          return {
            isError: !real.length,
            text: [real.length ? `Reported: ${real.map((f) => f.scenario).join('; ')}.` : '', not.length ? `These did not fail when the tests ran again, so they don't count: ${not.map((f) => f.scenario).join('; ')}. A finding needs a scenario of that name whose steps show it.` : ''].filter(Boolean).join('\n'),
          };
        },
      },
    ];
    /** A test that fails without a finding may be wrong itself. So may one that shows nothing. */
    const ofTests = (problem: Problem) => {
      const name = nameIn(problem);
      if (problem.group === 'rules') return problem.message.startsWith(TESTS);
      return problem.group === 'scenario' && (name ? !found.has(name) : /^In every scenario|add a scenario/i.test(problem.message));
    };
    const begun = !!source.get(TESTS) && !beginning.get(TESTS)?.equals(source.get(TESTS)!);
    const tests = () => (begun ? '\n\nscenario.json holds tests that were begun in a try before this one. Run them first, and go on from there.' : options.hasEarlier ? '\n\nscenario.json holds the tests of the version before. Keep those that still hold, and add what the change needs.' : '\n\nscenario.json only holds an example. Write it anew.');
    /** After a repair, somebody else tests it, who has read nothing yet. */
    const anew = () => (at.session ? '' : `${job()}\n\nYour folder holds the app and its tests.\n\n`);
    const passes = (files: Source) => {
      const result = known.get(`proof ${own(new Map([...files].filter(([path]) => path !== WIDGET)))}`)!;
      working = { result: { ...result, app: result.app! }, lacks: [{ group: 'listing', message: 'It was not made.' }], noWidget: ['It was not made.'] };
      return files;
    };
    let ended = await ask(at, `${job()}${tests()}\n\nWrite the tests, run them, and report what the app does wrong.`, tools());
    for (let round = 0; ; round++) {
      const { result, whole } = await check(at, 'proof', true);
      if (ran(result)) halfway = whole;
      interrupted();
      const passed = good.get('proof');
      if (!result.passed && ended === 'share' && passed) return passes(passed);
      if (result.passed && result.app) {
        const missing = untested(namesOf(whole), statements);
        if (!missing.length || reminded || ended === 'share') {
          return passes(whole);
        }
        reminded = true;
        ended = await ask(at, `${anew()}No test is named after these statements of the agreed plan. Add one for each that can be tried:\n${missing.map((s) => `- ${s}`).join('\n')}`, tools());
        continue;
      }
      if (round >= ROUNDS) throw failedChecks(result.problems);
      // What is wrong but breaks nothing that was agreed is written down, and its test goes.
      const harmless = result.problems.flatMap((p) => found.get(nameIn(p) ?? '') ?? []).filter((f) => !f.statement && !ofStatement(f.scenario));
      if (harmless.length) {
        for (const { scenario, happened } of new Set(harmless)) {
          dropped.add(scenario);
          found.delete(scenario);
          notes.push(`${scenario}: ${happened}`);
        }
        continue;
      }
      const theirs = result.problems.filter(ofTests);
      if (theirs.length && asked < ASKED_AGAIN && ended !== 'share') {
        asked++;
        ended = await ask(at, `${anew()}These still fail, and you reported no finding for them. If the test is wrong, fix it. If the app is wrong, call report_findings:\n${theirs.map(line).join('\n')}`, tools());
        continue;
      }
      if (theirs.some((p) => p.group === 'rules') || ended === 'share') throw ended === 'share' ? overLimit() : failedChecks(result.problems);

      const next = circles.next(result.problems, canRethink());
      if (next === 'ask') throw failedChecks(result.problems);
      say(fixing(result.problems));
      let base = whole;
      if (next === 'rethink') {
        await rethink(whole, result.problems);
        base = new Map([...before, [TESTS, whole.get(TESTS)!]]);
      }
      const maker = await desk('builder', base);
      const details = [...found.values()].filter((f) => result.problems.some((p) => nameIn(p) === f.scenario)).map((f) => `- "${f.scenario}" (statement ${f.statement}). Expected: ${f.expected} Happened: ${f.happened}`);
      ended = await ask(maker, `${job()}\n\nYour folder holds the app. The tests found problems:\n${result.problems.map(line).join('\n')}${details.length ? `\n\nWhat the tester saw:\n${details.join('\n')}` : ''}\n\nFind out why, fix it, and call check_app.`, builderTools(maker, 'proof'));
      source = (await takeBack(maker)).source;
      at = await desk('verifier', source);
      asked = 0;
      if (disputes.size) {
        const names = [...disputes];
        for (const name of names) { disputes.delete(name); settled.add(name); found.delete(name); }
        ended = await ask(at, `${job()}\n\nYour folder holds the app and the tests you wrote for it. These tests are disputed:\n${names.map((name) => `- ${name}`).join('\n')}\n\nRead the agreed plan again. For each one that proves a statement, run the tests and report it with the number of that statement. Change or take out the others.`, tools());
      }
    }
  };

  /** Step 4. A widget or listing that never passes doesn't cost the app. */
  const finish = async () => {
    let at = await desk('finisher', source);
    const picture = firstScreens(opened?.shots ?? []).light, had = options.start.get(WIDGET);
    const has = !!had && had.toString() !== starting;
    let request = `${job()}\n\nThe app is done and passed its tests. ${has ? 'Bring its widget and its listing up to date with it' : 'Make its widget and its listing'}, call check_app, look at the pictures of the widget, and stop.${picture ? " The picture is the app's first screen as it is now." : ''}`;
    const tools = [checkTool(() => at, 'all', 'check_app', 'Checks the widget and the listing, together with the whole app. Returns problems to fix, or pictures of the widget.', () => 'All checks passed. Look at the pictures of the widget, fix anything that looks wrong, then stop.')];
    let photos = picture ? [picture] : [];
    for (let round = 0; ; round++) {
      const ended = await ask(at, request, tools, photos);
      photos = [];
      const { result, whole, told } = await check(at, 'all', true);
      interrupted();
      if (result.app && (result.passed || result.problems.every((p) => p.group === 'listing'))) {
        working = { result: { ...result, app: result.app }, ...(result.passed ? {} : { lacks: result.problems }) };
        if (result.passed) return whole;
      }
      const passed = good.get('all'), before = passed && known.get(`all ${own(passed)}`);
      if (ended === 'share' && before?.app) {
        working = { result: { ...before, app: before.app } };
        return passed;
      }
      if (working!.noWidget) working!.noWidget = result.problems.map(line);
      if (round >= limits.repairs || ended === 'share') {
        // The version before is never handed over as if it were a new one.
        if (improves && untouched(source)) {
          working = undefined;
          throw failedChecks(result.problems);
        }
        return undefined;
      }
      say(fixing(result.problems));
      request = `The final check found problems. Fix them:\n${told.map(line).join('\n')}`;
    }
  };

  const handOver = async ({ result, lacks, noWidget }: NonNullable<typeof working>) => {
    // The one place that every finished app passes, whichever way it got here.
    await mayGoOn('app', appParts({ request: options.request, source: result.app.source, shots: result.shots }));
    say(tried(result.tried ?? { proven: namesOf(result.app.source), looked: [] }, result.tried ? agreed().statements : []));
    delete report.decision;
    Object.assign(report, {
      outcome: 'ready', message: `The app passed every check${lacks ? ', but its listing is not complete' : ''}.${noWidget ? ' It has no widget yet.' : ''}`,
      files: { source: hashes(result.app.source), web: hashes(result.app.web) }, ...(result.replaced ? { replaced: result.replaced } : {}),
      ...(lacks ? { unlisted: lacks.map((p) => p.message) } : {}), ...(noWidget ? { withoutWidget: noWidget } : {}),
    });
    report.seconds = Math.round((Date.now() - started) / 1000);
    await options.accept(result.app, report, result.shots);
  };
  /** An app that has everything but its widget still gets the listing that was written for it. */
  const withListing = async (app: NonNullable<typeof working>): Promise<NonNullable<typeof working>> => {
    if (!app.noWidget || last?.role !== 'finisher') return app;
    const by = AbortSignal.any([AbortSignal.timeout(LIMITS.timeMs / 4), ...(options.signal ? [options.signal] : [])]);
    const { result } = await check(last, 'all', true, { noWidget: true, by }).catch(() => ({ result: undefined }));
    if (!result?.app) return app;
    return { result: { ...result, app: result.app }, noWidget: app.noWidget, ...(result.passed ? {} : { lacks: result.problems }) };
  };

  const work: Record<StepName, () => Promise<Source | undefined>> = {
    plan: async () => { await think(source); return source; },
    app: make, proof: prove, finish,
  };
  try {
    await mkdir(room, { recursive: true });
    await mayGoOn('plan', planParts(options.request, options.photos));
    interrupted();
    const before = await latest(folders, key);
    let done = -1;
    if (before) {
      ({ source } = before);
      ({ technical, rewrites } = before.state);
      notes.push(...before.state.notes);
      if (before.state.plan) report.plan = before.state.plan;
      done = STEPS.indexOf(before.state.step);
      say(`Going on after step ${done + 1} of ${STEPS.length}`);
      // The files are kept and not the built app, so it is checked again. That costs no money.
      if (done === 1) {
        const at = await desk('builder', source);
        const { result, told } = await check(at, 'app', true);
        interrupted();
        // The builder mends it, and doesn't begin anew. Whoever tests it later could only say what is known already.
        if (!result.passed) [done, mend] = [0, told];
      }
      if (done >= 2) {
        const at = await desk('finisher', source), whole = done === 3;
        const { result } = await check(at, whole ? 'all' : 'proof', true);
        interrupted();
        if (result.passed && result.app) working = { result: { ...result, app: result.app }, ...(whole ? {} : { lacks: [{ group: 'listing' as const, message: 'It was not made.' }], noWidget: ['It was not made.'] }) };
        else done = 1; // The checks have changed since, so it is proven anew.
      }
      for (const name of STEPS.slice(0, done + 1)) report.steps!.push({ step: name, seconds: 0, usd: 0, from: 'earlier' });
    }
    for (const [i, name] of STEPS.entries()) {
      if (i <= done) continue;
      step = name;
      const from = Date.now(), spent = report.estimatedCostUsd;
      say(`Step ${i + 1} of ${STEPS.length}: ${TITLE[name]}`);
      let result: Source | undefined;
      try {
        result = await work[name]();
      } finally {
        report.steps!.push({ step: name, seconds: Math.round((Date.now() - from) / 1000), usd: report.estimatedCostUsd - spent });
      }
      if (!result) break;
      source = result;
      if (home) await keep(home, source, { key, step: name, technical: technical!, rewrites, notes, spentUsd: report.estimatedCostUsd, ...(options.plan ? {} : { plan: agreed() }) });
    }
    await handOver(await withListing(working!));
  } catch (error) {
    const barred = error instanceof Stop && (error.outcome === 'declined' || error.outcome === 'unchecked');
    let ended = error;
    // An app that was proven is handed over, whatever ended the work on its widget. Only the person's own stop hands over nothing.
    const handed = working && step === 'finish' && report.outcome !== 'ready' && !barred && !options.signal?.aborted
      && await withListing(working).then(handOver).then(() => true, (problem: unknown) => { if (problem instanceof Stop) ended = problem; return false; });
    if (!handed) {
      if (options.signal?.aborted && !(ended instanceof Stop)) ended = new Stop('stopped', 'You stopped this run. Nothing was installed.');
      report.outcome = ended instanceof Stop ? ended.outcome : 'agent-failed';
      report.message = ended instanceof Stop ? ended.message : 'Something went wrong while making the app. Nothing was installed.';
      delete report.files;
      if (!(ended instanceof Stop)) report.checks.push({ final: true, passed: false, ran: [], problems: [String(ended)], crashed: true });
      if (home && halfway && step === 'proof' && ['limit', 'checks-failed', 'agent-failed', 'stopped'].includes(report.outcome)) {
        await keep(home, halfway, { key, step: 'app', technical: technical!, rewrites, notes, spentUsd: report.estimatedCostUsd, ...(options.plan ? {} : { plan: agreed() }) }).catch(() => {});
      }
      if (opened && ['limit', 'checks-failed', 'agent-failed'].includes(report.outcome) && report.steps!.some((s) => s.step === 'proof') && options.onUnproven) {
        // Nobody sees an app that the safety check hasn't seen, finished or not.
        const refused = await mayGoOn('app', appParts({ request: options.request, ...opened })).then(() => undefined, (problem: unknown) => problem);
        if (!refused) {
          report.unproven = true;
          options.onUnproven(opened.shots);
        } else if (refused instanceof Stop && refused.outcome === 'declined') {
          report.outcome = refused.outcome;
          report.message = refused.message;
          delete report.decision;
        }
      }
      if (report.outcome === 'declined') await forget(folders);
    }
  } finally {
    refused.abort();
    report.seconds = Math.round((Date.now() - started) / 1000);
    if (technical) Object.assign(report, { technical, rewrites });
    if (notes.length) report.notes = notes;
    if (options.keepIn) {
      await mkdir(options.keepIn, { recursive: true });
      if (last) await cp(last.folder, join(options.keepIn, 'work'), { recursive: true, verbatimSymlinks: true });
      await writeFile(join(options.keepIn, 'report.json'), JSON.stringify(report, null, 2) + '\n');
    }
    await rm(room, { recursive: true, force: true });
  }
  return report;
}

function scenariosIn(bytes: Uint8Array | undefined): { scenarios: { name: string }[] } {
  try {
    const read = z.looseObject({ scenarios: z.array(z.looseObject({ name: z.string() })) }).safeParse(JSON.parse(Buffer.from(bytes ?? []).toString()));
    return read.success ? read.data : { scenarios: [] };
  } catch {
    return { scenarios: [] };
  }
}
const namesOf = (source: Source | undefined) => scenariosIn(source?.get(TESTS)).scenarios.map(({ name }) => name);
function without(tests: Buffer, names: Set<string>): Buffer {
  const read = scenariosIn(tests);
  return read.scenarios.some(({ name }) => names.has(name)) ? Buffer.from(JSON.stringify({ ...read, scenarios: read.scenarios.filter(({ name }) => !names.has(name)) }, null, 2) + '\n') : tests;
}

/** The finisher looks at its widget. The screens were looked at in the steps before. */
const pictures = ({ shots }: Checked, part: Step) => shots.filter(({ name }) => part !== 'all' || name.startsWith('Widget')).map(({ png }) => png);

/** The longest reply of whoever writes less than a whole app. The most a reply can cost is set aside before each request. */
const REPLY: Partial<Record<Role, number>> = { planner: 8_000, verifier: 12_000, finisher: 16_000 };

/** The app was opened and its tests were tried, whatever came of them. */
const ran = (result: Checked) => result.passed || result.ran.includes('scenario');

const UNCHANGED: Problem = { group: 'build', message: 'Nothing in the app has been changed yet. Write the app that the plan describes, then call check_app.' };
const NO_WIDGET: Problem = { group: 'widget', message: `${WIDGET} is still the one that every app starts with. Write this app's own widget from ${DRAWING}, and its ${LISTING_FILE}.` };
