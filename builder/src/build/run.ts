import { createHash } from 'node:crypto';
import { mkdir } from 'node:fs/promises';
import type { Uses } from '../app/catalog.ts';
import { readKit } from '../app/kit.ts';
import { collectLive, WIDGET, type Problem, type Source } from '../app/source.ts';
import { worldOf } from '../app/worlds.ts';
import { firstScreens } from '../check/result.ts';
import { planParts } from '../safety/material.ts';
import { agreedUses, notAgreed } from './agreed.ts';
import { AppCheck, readStarter, type Seen, type Starter } from './app-check.ts';
import { Costs } from './costs.ts';
import { explain, fixing } from './explain.ts';
import { HandOver, secondsSince } from './hand-over.ts';
import {
  DRAWING,
  instructionsFor,
  ownWidgetRequest,
  repairRequest,
  requestAfterTests,
  widgetRequest,
} from './instructions.ts';
import { LIMITS, type Limits, type RunOptions } from './options.ts';
import { line, Stop, type Report } from './report.ts';
import { RunFolder } from './run-folder.ts';
import type { Locked } from './technical.ts';
import { stillLocked, TestsFirst } from './tests-first.ts';
import { buildTools } from './tools.ts';
import { Talk } from './turn.ts';

/** One build. Everything here lives as long as the run. */
interface Build {
  options: RunOptions;
  limits: Limits;
  report: Report;
  costs: Costs;
  folder: RunFolder;
  kit: Source;
  starter: Starter;
  /** Only when the tests come first. */
  first: TestsFirst | undefined;
  /** What an earlier try had handed in, when the tests are still the same. */
  handedIn: Locked | undefined;
  ownWidget: boolean;
  check: AppCheck;
  talk: Talk;
  out: HandOver;
  say: (text: string) => void;
  /** Throws when the person or the clock has ended the run. */
  interrupted: () => void;
}

/** Makes one app, or changes one: the app, then its widget, and hands it over. */
export async function runBuilder(options: RunOptions): Promise<Report> {
  const ends = new AbortController();
  const build = await prepare(options, ends);
  const { report, folder, out, costs, say, interrupted } = build;
  try {
    await mkdir(folder.work); // First, because it is copied at the end whatever happens.
    await out.mayGoOn('plan', planParts(options.request, options.photos));
    interrupted();
    await folder.fill(build.kit);
    if (!(await handOverAgain(build))) {
      await makeApp(build);
      await out.now();
    }
  } catch (error) {
    await endedBy(error, build);
  } finally {
    ends.abort();
    report.estimatedCostUsd = costs.totalUsd;
    report.seconds = secondsSince(report.startedAt);
    // What was spent and what came of it matters more than a copy on the disk, which may be full.
    await folder.close().catch(() => say('The files of this build could not be kept'));
  }
  return report;
}

async function prepare(options: RunOptions, ends: AbortController): Promise<Build> {
  const { plan, start } = options,
    limits = { ...LIMITS, ...options.limits },
    startedAt = new Date().toISOString();
  const [kit, starter] = [await readKit(), await readStarter()];
  const ownWidget = !!options.ownWidget && (start.has(DRAWING) || !worldOf(start));
  // Only the very files that were locked count. Others were left by a try that broke off before it handed them in.
  const before = stillLocked(options.technical, start, plan) ? options.technical : undefined;
  const testsFirst =
    !!options.testsFirst &&
    !options.hasEarlier &&
    !!plan &&
    options.widget !== false &&
    (!!before || !options.finished || options.finished === 'part');
  const handedIn = testsFirst ? before : undefined;
  const instructions = await instructionsFor(options.instructions, kit, { ownWidget, testsFirst });
  const report: Report = {
    outcome: 'agent-failed',
    message: '',
    request: options.request,
    agent: options.agent.name,
    model: options.model,
    instructions: createHash('sha256').update(instructions).digest('hex').slice(0, 12),
    ...(plan ? { plan } : {}),
    ...(handedIn ? { technical: handedIn } : {}),
    ...(handedIn?.corrections.length ? { corrections: handedIn.corrections } : {}),
    checks: [],
    estimatedCostUsd: 0,
    startedAt,
    seconds: 0,
  };
  const time = AbortSignal.timeout(limits.timeMs);
  const signal = AbortSignal.any([time, ends.signal, ...(options.signal ? [options.signal] : [])]);
  const say = (text: string) => options.onProgress?.(text);
  const interrupted = () => {
    if (options.signal?.aborted) throw stopped();
    if (time.aborted)
      throw new Stop(
        'limit',
        `I stopped at the ${duration(limits.timeMs)} limit before the app was ready. Nothing was installed.`,
      );
  };

  const uses = agreedUses(options),
    costs = new Costs(limits),
    out = new HandOver(options, report, costs);
  const folder = await RunFolder.create({ start, keepIn: options.keepIn, report, costs, locked: () => first?.files });
  const first: TestsFirst | undefined = testsFirst
    ? testsBefore({ options, report, uses, starter, folder, costs, signal, handedIn, check: () => check })
    : undefined;
  const check: AppCheck = new AppCheck({
    options,
    report,
    uses,
    kit,
    starter,
    folder,
    first,
    ownWidget,
    signal,
    onResult: (source, result) => {
      if (first && check.part === 'widget') out.takeListing(source, result);
    },
  });
  const tools = buildTools({
    options,
    report,
    uses,
    check,
    checks: limits.checks,
    first,
    ownWidget,
    signal,
    stop: () => ends.abort(),
  });
  const talk = new Talk({
    options,
    limits,
    instructions,
    tools,
    report,
    costs,
    folder,
    check,
    first,
    signal,
    interrupted,
  });
  return {
    options,
    limits,
    report,
    costs,
    folder,
    kit,
    starter,
    first,
    handedIn,
    ownWidget,
    check,
    talk,
    out,
    say,
    interrupted,
  };
}

/** The lock that keeps the tests before the code. */
function testsBefore({
  options,
  report,
  uses,
  starter,
  folder,
  costs,
  signal,
  handedIn,
  check,
}: Pick<Build, 'options' | 'report' | 'starter' | 'folder' | 'costs' | 'handedIn'> & {
  uses: Uses;
  signal: AbortSignal /** It needs the lock itself, so it is made after it. */;
  check: () => AppCheck;
}): TestsFirst {
  return new TestsFirst(
    {
      checker: options.checker,
      signal,
      plan: options.plan!,
      folder: folder.work,
      say: (text) => options.onProgress?.(text),
      finishing: () => check().part !== 'app',
      spentUsd: () => costs.budget.spentUsd,
      async collect() {
        const { source, problems } = await collectLive(folder.work, signal, false);
        return { source, problems: problems.map(line) };
      },
      onEmptyApp: (tests) =>
        new Map([...tests, ['src/App.tsx', Buffer.from(starter.app)], ['src/tools.ts', starter.tools]]),
      notAgreed: (tests) => notAgreed(uses, tests).map(line),
      async onLock(technical) {
        report.technical = technical;
        if (technical.corrections.length) report.corrections = technical.corrections;
        check().forget();
        await folder.saveLocked();
      },
    },
    handedIn ? { technical: handedIn, source: options.start } : undefined,
  );
}

/** An app that was finished before, and only its safety check is missing. Building it again would only cost more. */
async function handOverAgain({ options, report, starter, check, out, interrupted }: Build): Promise<boolean> {
  const { plan } = report;
  if (options.finished !== 'same' || !plan) return false;
  const part = check.part,
    widget = options.start.get(WIDGET)?.toString();
  // It may have been finished without a widget. Then the file holds the one that every app starts with.
  if (widget && widget !== starter.widget) check.part = 'both';
  const result = await check.run(true);
  interrupted();
  const { app } = result;
  if (result.passed && app) {
    await out.now({ result: { ...result, app }, plan, ...(check.part === 'app' ? { noWidget: [NOT_MADE] } : {}) });
    return true;
  }
  check.part = part;
  return false;
}

/** The app until it passes, and then its widget. */
async function makeApp(build: Build): Promise<void> {
  const { options, limits, report, folder, check, first, handedIn } = build;
  // The app may have been right already, with only its widget missing. A check costs nothing, so that is seen first.
  const wasDone =
    options.finished === 'app' && !!report.plan && options.widget !== false
      ? await finalCheck(build, { last: !limits.repairs })
      : undefined;
  if (wasDone && !wasDone.done) folder.notDone();
  const app = wasDone?.done
    ? wasDone.seen
    : await work(
        build,
        first && handedIn ? requestAfterTests(options.request, handedIn) : options.request,
        options.photos ?? [],
      );
  if (check.part === 'app') await makeWidget(build, app, !!wasDone?.done);
}

/** From the picture of the app as it is, with checks and repairs of its own. `newTalk`: the agent knows nothing of the app yet. */
async function makeWidget(build: Build, app: Seen, newTalk: boolean): Promise<void> {
  const { options, report, starter, first, ownWidget, check, say } = build;
  check.toWidget();
  const picture = firstScreens(app.shots).light;
  const has = options.start.has(WIDGET) && options.start.get(WIDGET)!.toString() !== starter.widget;
  let request = ownWidget ? ownWidgetRequest(has) : widgetRequest(has, !!picture, options.worlds ?? []);
  if (first)
    request = `${request}\nWrite listing.json too, as "listing.json" in your instructions says, from the app as it is now.`;
  if (newTalk)
    request = `Your folder holds a finished app. ${report.plan!.summary}\nRead its files first.\n\n${request}`;
  say('Making its widget');
  await work(build, request, picture ? [picture] : [], !app.passed && !first);
}

/** Lets the agent work until its part passes, with at most so many repairs. `unlisted`: the listing was given up on, so nothing is held up by it. */
async function work(build: Build, request: string, photos: Uint8Array[], unlisted = false): Promise<Seen> {
  const { options, limits, report, check, talk, out, say } = build;
  let before: { files: string | undefined; problems: string } | undefined;
  for (let round = 0; ; round++) {
    const { unpaid } = await talk.turn(request, round ? [] : photos);
    const { seen, done, spent } = await finalCheck(build, { last: round >= limits.repairs, unlisted });
    if (done) return seen;
    const problems = seen.problems.map(line).join('\n');
    if (check.part === 'widget' && out.working?.noWidget) out.working.noWidget = seen.problems.map(line);
    if (unpaid) throw unpaid;
    if (spent) {
      const decision = (report.decision = explain(seen.problems, { hasEarlier: options.hasEarlier }));
      throw new Stop(
        'checks-failed',
        [decision.problem, 'Nothing was installed.', decision.stillWorks].filter(Boolean).join(' '),
      );
    }
    say(fixing(seen.problems));
    const again =
      before?.files === check.lastFiles
        ? 'Nothing in the app has changed since the last final check, so the same problems are still there. '
        : before?.problems === problems
          ? 'Your changes did not fix anything: these are exactly the same problems as before. Read the files they name again before you change them. '
          : '';
    before = { files: check.lastFiles, problems };
    request = repairRequest(problems, again);
  }
}

/**
 * Our own check at the end of a turn. An app that works is kept from here on, also when its listing is not right.
 * `last`: there are no more repairs. Then an app that lacks only its listing is done without one.
 */
async function finalCheck(
  { report, costs, folder, first, check, out, say, interrupted }: Build,
  { last = false, unlisted = false },
): Promise<{ seen: Seen; done: boolean; spent: boolean }> {
  say('Running the final checks');
  const seen = await check.run(true);
  interrupted();
  const { app, passed, found } = seen,
    isApp = check.part === 'app',
    spent = last || costs.leftUsd <= 0;
  const onlyListing = !passed && found.length > 0 && found.every((p) => p.group === 'listing');
  if (!app || !(passed || onlyListing)) return { seen, done: false, spent };
  const lacks = !passed ? found : first && isApp ? [NOT_LISTED] : undefined;
  out.working = {
    result: { ...seen, app },
    plan: report.plan!,
    ...(lacks ? { lacks } : {}),
    ...(isApp ? { noWidget: [NOT_MADE] } : {}),
  };
  if (passed) await folder.save({ done: isApp ? 'app' : 'whole' });
  return { seen, done: passed || spent || unlisted, spent };
}

/**
 * Whatever ended the work on the listing or the widget, a limit, the AI service or a repair that broke the app: what
 * worked before is handed over. Only the person's own stop hands over nothing, and so does an app that the safety check
 * or the builder itself has turned away.
 */
async function endedBy(error: unknown, { options, report, out }: Build): Promise<void> {
  const barred = error instanceof Stop && (error.outcome === 'declined' || error.outcome === 'unchecked');
  let why = error;
  if (out.working && !barred && !options.signal?.aborted) {
    try {
      return await out.now();
    } catch (problem) {
      if (problem instanceof Stop) why = problem;
    }
  }
  if (options.signal?.aborted && !(why instanceof Stop)) why = stopped();
  report.outcome = why instanceof Stop ? why.outcome : 'agent-failed';
  report.message =
    why instanceof Stop ? why.message : 'Something went wrong while making the app. Nothing was installed.';
  delete report.files;
  if (!(why instanceof Stop))
    report.checks.push({ final: true, passed: false, ran: [], problems: [String(why)], crashed: true });
}

const stopped = () => new Stop('stopped', 'You stopped this run. Nothing was installed.');
const duration = (ms: number) => (ms >= 60_000 ? `${Math.round(ms / 60_000)} minute` : `${ms / 1000} second`);

const NOT_MADE = 'It was not made.';
const NOT_LISTED: Problem = { group: 'listing', message: NOT_MADE };
