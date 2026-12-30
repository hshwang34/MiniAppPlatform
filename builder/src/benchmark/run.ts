/**
 * Builds the same apps again and again, and tries them the way a person would, to find out whether a change made the app
 * builder better, cheaper or faster.
 *
 *   npm run benchmark -- --model <id> [--label <words>] [--briefs open] [--tests] [--rounds 1] [--limit 15] [--most 3] [--compare <run>]
 *   npm run benchmark -- --continue <run> [--limit <usd>]     builds what is missing
 *   npm run benchmark -- --grade <run> [--compare <run>]      tries the finished apps again, for free
 *   npm run benchmark -- --report <run> [--compare <run>]     only writes the report again
 *   npm run benchmark -- --self-test [names]                  tests the benchmark with prepared apps, for free
 */
import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { parseArgs, promisify } from 'node:util';
import { PiAgent } from '../agent/pi.ts';
import { Ai } from '../ai/ai.ts';
import { instructions } from '../app/kit.ts';
import { closeSandbox } from '../system/sandbox.ts';
import { counted, gradeApps, handedBy, locked, makeApps, readRun, saveRun, templateApp, type Run } from './bench.ts';
import { BRIEFS } from './briefs.ts';
import { doubts } from './compare.ts';
import { changed, table, writeReport } from './report.ts';
import { selfTest } from './selftest.ts';

const home = join(import.meta.dirname, '../../.evals/builder');
const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: {
    model: { type: 'string' },
    label: { type: 'string', default: 'run' },
    briefs: { type: 'string', default: 'open' },
    rounds: { type: 'string', default: '1' },
    /** US dollars for the whole run, and for one app. */
    limit: { type: 'string' },
    most: { type: 'string', default: '3' },
    compare: { type: 'string' },
    tests: { type: 'boolean', default: false },
    'same-briefs': { type: 'string' },
    continue: { type: 'string' },
    grade: { type: 'string' },
    report: { type: 'string' },
    'self-test': { type: 'boolean' },
  },
});

/** The files that decide what a check means. */
async function graderHash(): Promise<string> {
  const hash = createHash('sha256');
  for (const file of ['briefs.ts', 'grade.ts', 'hand.ts', 'listing.ts'])
    hash.update(await readFile(join(import.meta.dirname, file)));
  return hash.digest('hex').slice(0, 12);
}

const git = async (...args: string[]) =>
  (await promisify(execFile)('git', args, { cwd: import.meta.dirname })).stdout.trim();
const code = async () => {
  try {
    return `${await git('rev-parse', '--short', 'HEAD')}${(await git('status', '--porcelain', '--', '../..')) ? ' with changes' : ''}`;
  } catch {
    return 'unknown';
  }
};
const money = (text: string | undefined, name: string, otherwise: number) => {
  const usd = text === undefined ? otherwise : Number(text);
  if (!(usd > 0 && usd <= 100)) throw new Error(`${name} is in US dollars, more than 0 and at most 100.`);
  return usd;
};
const stop = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const)
  process.once(signal, () => {
    console.log('Stopping. Go on later with --continue.');
    stop.abort();
  });

try {
  // Read and taken out of the environment at once, also when nothing here needs it.
  let ai: Ai | undefined,
    noKey = '';
  try {
    ai = Ai.fromEnvironment();
  } catch (error) {
    noKey = (error as Error).message;
  }

  if (values['self-test']) {
    const trials = await selfTest(positionals, ({ name, ok, said }) =>
      console.log(`${ok ? 'ok ' : 'NOT'} ${name}\n      ${said}`),
    );
    const right = trials.filter((t) => t.ok).length;
    console.log(`\n${right} of ${trials.length} as they should be.`);
    if (right < trials.length || !right) process.exitCode = 1;
  } else {
    const existing = values.continue ?? values.grade ?? values.report;
    if (!existing && !values.model)
      throw new Error(
        'Say which model builds the apps, such as --model anthropic/claude-opus-5-6. This costs money. For a free try, use --self-test.',
      );
    const wanted = values.briefs.split(',');
    const chosen = BRIEFS.filter(
      (b) => wanted.includes('all') || wanted.includes(b.id) || wanted.includes(b.heldBack ? 'held-back' : 'open'),
    );
    const unknown = wanted.filter((w) => !['all', 'open', 'held-back'].includes(w) && !BRIEFS.some((b) => b.id === w));
    if (unknown.length)
      throw new Error(
        `There is no brief called ${unknown.join(', ')}. Use open, held-back, all, or: ${BRIEFS.map((b) => b.id).join(', ')}.`,
      );
    const rounds = Number(values.rounds);
    if (!Number.isInteger(rounds) || rounds < 1 || rounds > 5)
      throw new Error('--rounds is how often each brief is built, 1 to 5.');
    const earlier = values.compare ? await readRun(values.compare) : undefined;
    const folder =
      existing ??
      join(
        home,
        `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${values.label.replace(/[^a-z0-9]+/gi, '-')}`,
      );
    if (values.continue || !existing) {
      if (!ai) throw new Error(noKey);
      ai.model(existing ? (await readRun(folder)).model : values.model!); // Refuses one that can't be used, before anything is written.
    }
    await locked(folder, async () => {
      const run: Run = existing
        ? await readRun(folder)
        : {
            label: values.label,
            at: new Date().toISOString().slice(0, 16).replace('T', ' '),
            agent: 'pi',
            model: values.model!,
            code: await code(),
            limitUsd: money(values.limit, '--limit', 15),
            mostUsd: money(values.most, '--most', 3),
            briefs: chosen.map((b) => b.id),
            rounds,
            results: [],
          };
      if (values.continue || !existing) {
        // Half of its apps would come from another builder, and the report would not say so.
        if ('builder' in run)
          throw new Error(
            'This run was begun with the builder in steps, which is gone (D-118). It can still be graded and reported.',
          );
        if (values.continue && values.limit) run.limitUsd = money(values.limit, '--limit', run.limitUsd);
        if (values.continue && run.code !== (await code()))
          console.log(`Careful: the code is ${await code()} now and was ${run.code} when this run began.`);
        await saveRun(folder, run);
        console.log(
          `At most $${run.limitUsd} for ${run.briefs.length * run.rounds} apps, and $${run.mostUsd} for one. Everything is kept in ${join('.evals/builder', basename(folder))}.`,
        );
        const given = values['same-briefs'];
        await makeApps({
          folder,
          run,
          briefs: BRIEFS,
          agent: (note, watch) => new PiAgent(watch(counted(ai!, note))),
          instructions: await instructions('AGENT.md'),
          template: await templateApp(),
          ownWidget: true,
          testsFirst: values.tests,
          ...(given ? { handed: handedBy(given) } : {}),
          signal: stop.signal,
          say: console.log,
        });
      }
      if (!values.report)
        await gradeApps(folder, run, BRIEFS, await graderHash(), {
          again: !!values.grade,
          signal: stop.signal,
          say: console.log,
        });
      if (!run.results.length) throw new Error('No app was built yet.');
      for (const doubt of earlier ? doubts(earlier, run) : []) console.log(`Careful: ${doubt}`);
      for (const { app, says, was, is } of earlier ? changed(run, earlier) : [])
        console.log(`${app}: ${says}: ${was} → ${is}`);
      console.log(
        `\n${table(run, earlier)
          .map(
            (r) => `${r.name}: ${r.before ? `${r.before} → ` : ''}${r.now}${r.difference ? `. ${r.difference}` : ''}`,
          )
          .join('\n')}\n\n${await writeReport(folder, run, earlier)}`,
      );
    });
  }
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
} finally {
  await closeSandbox();
}
