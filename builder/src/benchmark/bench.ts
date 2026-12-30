import { mkdir, open, readdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { CodingAgent } from '../agent/types.ts';
import type { Ai } from '../ai/ai.ts';
import { AppBrowser } from '../browser/browser.ts';
import type { Web } from '../app/bundle.ts';
import { DESIGN, type Agreed } from '../check/agreed.ts';
import { firstScreens, type Checker } from '../check/result.ts';
import { Ledger } from '../evaluate/ledger.ts';
import { LISTING, readListing as readBuilt } from '../app/listing.ts';
import type { Manifest } from '../app/manifest.ts';
import type { Outcome } from '../build/report.ts';
import { runBuilder } from '../build/run.ts';
import { collect, writeSource, type Source } from '../app/source.ts';
import { finishTrace, type Summary } from '../trace/read.ts';
import { startTrace } from '../trace/trace.ts';
import { Versions, writeWeb } from '../deliver/versions.ts';
import { baseApp, handOver, type Brief, type Handed } from './briefs.ts';
import { grade, type Grade } from './grade.ts';
import { gradeListing, readListing } from './listing.ts';
import { build } from './selftest.ts';

/** One request to the AI service. */
export interface Call {
  seconds: number;
  input: number;
  cached: number;
  stored: number;
  output: number;
}

export interface Result {
  brief: string;
  /** Counts from 1 when each brief is built more than once. */
  round: number;
  outcome: Outcome;
  message: string;
  usd: number;
  seconds: number;
  calls: Call[];
  /** Each failed check of the builder's own, with its first problem. "final" ones came after the agent said it was done. */
  sentBack: { final: boolean; group: string; why: string }[];
  /** The builder's checks, passed or not. */
  checks: number;
  handed: string;
  grades?: Grade[];
  /** What the app says about itself, graded apart from the app. "made" is false when there is none. */
  listing?: { made: boolean; grades: Grade[] };
  /** What the trace of its steps adds up to. Runs from before there were traces have none. */
  trace?: Summary;
}

export interface Run {
  label: string;
  at: string;
  agent: string;
  model: string;
  /** The code that was measured, so that nobody has to remember. */
  code: string;
  limitUsd: number;
  mostUsd: number;
  briefs: string[];
  rounds: number;
  /** What the checks were when the apps were graded. Two runs can only be compared with the same ones. */
  grader?: string;
  results: Result[];
}

export const nameOf = ({ brief, round }: Pick<Result, 'brief' | 'round'>) => `${brief}-${round}`;
const FILE = 'run.json';
export const readRun = async (folder: string) => JSON.parse(await readFile(join(folder, FILE), 'utf8')) as Run;
export async function saveRun(folder: string, run: Run) {
  await mkdir(folder, { recursive: true, mode: 0o700 });
  await writeFile(join(folder, `${FILE}.new`), JSON.stringify(run, null, 1), { mode: 0o600 });
  await rename(join(folder, `${FILE}.new`), join(folder, FILE));
}

/** Counts every request that goes through `ai`, and changes nothing about it. */
export function counted(ai: Ai, note: (call: Call) => void): Ai {
  return Object.assign(Object.create(ai) as Ai, {
    sender(...settings: Parameters<Ai['sender']>): ReturnType<Ai['sender']> {
      const send = ai.sender(...settings);
      return (model, context, options) => {
        const started = Date.now(),
          reply = send(model, context, options);
        void Promise.resolve(reply)
          .then((stream) => stream.result())
          .then(
            ({ usage }) => {
              // A request that was turned away before it left holds no tokens and is no call.
              if (usage.totalTokens > 0)
                note({
                  seconds: (Date.now() - started) / 1000,
                  input: usage.input,
                  cached: usage.cacheRead,
                  stored: usage.cacheWrite,
                  output: usage.output,
                });
            },
            () => {},
          );
        return reply;
      };
    },
  });
}

/** One run at a time may write to a folder, or two could each spend the same money. */
export async function locked<T>(folder: string, work: () => Promise<T>): Promise<T> {
  const file = join(folder, 'busy');
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const other = Number(await readFile(file, 'utf8').catch(() => 0));
  if (other && alive(other)) throw new Error('This run is already going on in another window.');
  await rm(file, { force: true });
  const lock = await open(file, 'wx');
  await lock.writeFile(String(process.pid));
  await lock.close();
  try {
    return await work();
  } finally {
    await rm(file, { force: true });
  }
}
const alive = (pid: number) => {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
};

export interface MakeOptions {
  folder: string;
  run: Run;
  briefs: Brief[];
  /** The agent of one app, which reports its requests. It must use its AI through `watch`, or the trace holds only the checks. */
  agent: (note: (call: Call) => void, watch: (ai: Ai) => Ai) => CodingAgent;
  instructions: string;
  template: Source;
  /** Widgets are made from the app's own drawing, as people get them. */
  ownWidget?: boolean;
  /** The builder writes the tests before the app, and they are locked. */
  testsFirst?: boolean;
  /** The briefs as an earlier run handed them over, to change nothing but the builder. */
  handed?: (brief: Brief) => Promise<Handed>;
  /** The product's own, unless a test brings another. It is told what the Studio tells it. */
  checker?: (appId: string, delivered: number | null, agreed?: Agreed, said?: string[]) => Promise<Checker>;
  signal?: AbortSignal;
  say?: (text: string) => void;
}

/** These stop the whole run, because every other app would end the same way. */
const HOPELESS = /out of credit|key was refused/;

/**
 * Builds every app of the run that is not there yet, one after the other. The most an app can cost is set aside in the
 * run's own ledger before it starts, so the limit holds even if this is stopped in the middle and started again.
 */
export async function makeApps({
  folder,
  run,
  briefs,
  agent,
  instructions,
  template,
  ownWidget,
  testsFirst,
  handed = handOver,
  checker,
  signal,
  say = () => {},
}: MakeOptions): Promise<void> {
  const ledger = await Ledger.open(join(folder, 'spent.json'), run.limitUsd);
  for (let round = 1; round <= run.rounds; round++) {
    for (const id of run.briefs) {
      const brief = briefs.find((b) => b.id === id)!,
        name = nameOf({ brief: id, round });
      if (signal?.aborted) return;
      if (run.results.some((r) => nameOf(r) === name)) continue;
      const settle = await ledger.take(name, run.mostUsd);
      if (!settle) {
        say(
          `${name}: not started. $${ledger.spentUsd.toFixed(2)} of $${run.limitUsd} is spent, and an app may cost up to $${run.mostUsd}.`,
        );
        continue;
      }
      say(`${name}: building ${brief.kind}`);
      const home = join(folder, name),
        given = await handed(brief),
        calls: Call[] = [];
      await rm(home, { recursive: true, force: true }); // Left by a try that was stopped.
      await mkdir(home, { recursive: true, mode: 0o700 });
      await writeFile(join(home, 'handed.json'), JSON.stringify(given, null, 1));
      // From here on everything is as in Studio.build, so that the builder is measured as people get it.
      const appId = `dev.miniapp.made.b${id.replace(/[^a-z]/g, '')}`,
        versions = new Versions(join(home, 'versions'));
      const before = brief.base ? await finishedBefore(versions, appId, await baseApp(brief.base)) : undefined;
      const kept = given.design ? new Map([[DESIGN, Buffer.from(given.design)]]) : undefined;
      const agreed = given.design ? { css: given.design, ...(given.html ? { html: given.html } : {}) } : undefined;
      const trace = await startTrace(
        folder,
        name,
        {
          kind: 'benchmark',
          models: { builder: run.model },
          instructions: { builder: instructions },
          limitUsd: run.mostUsd,
        },
        say,
      );
      let purpose = 'first version';
      const report = await runBuilder({
        request: given.request,
        plan: given.plan,
        agent: agent(
          (call) => calls.push(call),
          (ai) => trace.watch(ai, () => purpose),
        ),
        model: run.model,
        instructions,
        start: new Map([...(before?.source ?? template), ...(kept ?? [])]),
        ...(kept ? { kept } : {}),
        hasEarlier: !!before,
        ownWidget: !!ownWidget,
        testsFirst: !!testsFirst,
        checker: await (checker ?? ((...about) => versions.checker(...about)))(
          appId,
          before?.number ?? null,
          agreed,
          brief.said,
        ),
        onCheck: (check) => {
          trace.check(check);
          purpose = !check.passed ? 'repair' : check.final && check.part === 'app' ? 'widget' : 'last touches';
        },
        guard: null, // The briefs are our own, and the builder is measured by itself.
        limits: { costUsd: run.mostUsd, reviewUsd: 0 },
        keepIn: home,
        ...(signal ? { signal } : {}),
        accept: async (app, { unlisted }, shots) => {
          // As in the product, a listing that was refused to the end is not kept, so nothing can take it for a finished one.
          await writeSource(
            new Map([...app.source].filter(([path]) => path !== LISTING || !unlisted)),
            join(home, 'app'),
          );
          await writeWeb(app.web, join(home, 'web'));
          await mkdir(join(home, 'shots'), { recursive: true });
          for (const { name: shot, png } of shots)
            await writeFile(join(home, 'shots', `${shot.replace(/[^\w -]/g, '_')}.png`), png);
          for (const [look, png] of Object.entries(firstScreens(shots)))
            await writeFile(join(home, 'shots', `${look}.png`), png);
          await writeFile(join(home, 'manifest.json'), JSON.stringify(app.manifest, null, 1));
        },
      });
      await settle(report.estimatedCostUsd);
      trace.outcome({ outcome: report.outcome, message: report.message, usd: report.estimatedCostUsd });
      const traced = await finishTrace(folder, name);
      // Without any request, the service or this computer failed and not the builder.
      const lost =
        report.outcome === 'stopped' ||
        HOPELESS.test(report.message) ||
        (report.outcome === 'agent-failed' && !calls.length);
      say(
        `${name}: ${lost ? 'stopped' : report.outcome === 'ready' ? 'finished' : `not finished. ${report.message}`}, $${report.estimatedCostUsd.toFixed(2)}, ${report.seconds} s`,
      );
      // It says nothing about the builder, so it is made again next time.
      if (lost) {
        if (!signal?.aborted) say(`The run stops here. ${report.message}`);
        return;
      }
      run.results.push({
        brief: id,
        round,
        outcome: report.outcome,
        message: report.message,
        usd: report.estimatedCostUsd,
        seconds: report.seconds,
        calls,
        checks: report.checks.length,
        handed: given.hash,
        sentBack: report.checks
          .filter((c) => !c.passed)
          .map((c) => {
            const [, group = 'other', why = ''] = /^\[(\w+)\] ([\s\S]*)$/.exec(c.problems[0] ?? '') ?? [
              undefined,
              'other',
              c.problems[0],
            ];
            return { final: c.final, group, why: why.split('\n')[0]!.slice(0, 200) };
          }),
        ...(traced ? { trace: traced } : {}),
      });
      await saveRun(folder, run);
    }
  }
}

/** The app that a brief changes, as a version that was finished earlier. */
async function finishedBefore(versions: Versions, id: string, source: Source) {
  const { web, manifest, description } = await build(source, id);
  const { listing } = readBuilt(source.get(LISTING)?.toString(), manifest, {
    examples: description.examples,
    said: [],
  });
  await versions.add({ source, web, manifest, description }, listing ? { listing } : {});
  return versions.read(id, 1);
}

/** Grades the finished apps of a run, from what is kept of them. Nothing is built, and nothing costs money. */
export async function gradeApps(
  folder: string,
  run: Run,
  briefs: Brief[],
  grader: string,
  {
    again = false,
    signal,
    listing: read = readListing,
    say = () => {},
  }: {
    again?: boolean;
    listing?: typeof readListing;
    signal?: AbortSignal | undefined;
    say?: (text: string) => void;
  } = {},
): Promise<void> {
  const renew = again || run.grader !== grader;
  if (renew)
    for (const result of run.results) {
      delete result.grades;
      delete result.listing;
    }
  run.grader = grader;
  const waiting = run.results.filter((r) => r.outcome === 'ready' && !r.grades);
  if (!waiting.length) return saveRun(folder, run);
  const browser = await AppBrowser.launch();
  try {
    for (const result of waiting) {
      if (signal?.aborted) return;
      const home = join(folder, nameOf(result));
      const brief = briefs.find((b) => b.id === result.brief)!;
      result.grades = await grade(
        brief,
        await readKept(join(home, 'web')),
        JSON.parse(await readFile(join(home, 'manifest.json'), 'utf8')) as Manifest,
        {
          browser,
          pictures: join(home, 'pictures'),
          after: async (grader) => {
            const listing = await read(home);
            result.listing = { made: !!listing, grades: listing ? await gradeListing(listing, brief, grader) : [] };
          },
        },
      );
      await saveRun(folder, run);
      const count = (verdict: Grade['verdict'], list = result.grades!) =>
        list.filter((g) => g.verdict === verdict).length;
      const { made, grades: about } = result.listing!;
      say(
        `${nameOf(result)}: ${count('passed')} of ${result.grades.length} checks passed, ${count('failed')} failed, ${count('unclear')} could not be told. Listing: ${made ? `${count('passed', about)} of ${about.length} passed` : 'not made'}`,
      );
    }
  } finally {
    await browser.close();
  }
}

async function readKept(folder: string): Promise<Web> {
  const web: Web = new Map();
  for (const entry of await readdir(folder, { recursive: true, withFileTypes: true })) {
    const full = join(entry.parentPath, entry.name);
    if (entry.isFile()) web.set(full.slice(folder.length + 1), await readFile(full));
  }
  return web;
}

/** What an earlier run handed over, so that both runs build from exactly the same words and drawings. */
export const handedBy =
  (folder: string) =>
  async (brief: Brief): Promise<Handed> =>
    JSON.parse(
      await readFile(join(folder, nameOf({ brief: brief.id, round: 1 }), 'handed.json'), 'utf8').catch(() => {
        throw new Error(`The earlier run has no brief called ${brief.id}.`);
      }),
    ) as Handed;

export const templateApp = async () => (await collect(join(import.meta.dirname, '../../template'))).source;
