/**
 * Tries finished apps and says what works, what is broken, and how sure that is.
 *
 *   npm run qa -- <app folder> ...                                       the free part: today's checks, and the widget beside its app
 *   npm run qa -- <app folder> ... --model <id> [--limit 3] [--most 1] [--trace]   an agent uses and reads each app. This costs money
 *   npm run qa -- .evals/builder/<run>                                   every app of a benchmark run that was finished
 *   npm run qa -- --measure practice|full --model <id> --limit <usd>     how many known faults the agent finds. This costs money
 *   npm run qa -- --report <run>                                         only writes the table again
 */
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { parseArgs } from 'node:util';
import { PiAgent } from '../agent/pi.ts';
import { Ai } from '../ai/ai.ts';
import { locked } from '../benchmark/bench.ts';
import { Budget } from '../ai/budget.ts';
import { Ledger } from '../evaluate/ledger.ts';
import { closeSandbox } from '../system/sandbox.ts';
import { finishTrace } from '../trace/read.ts';
import { startTrace } from '../trace/trace.ts';
import { appsIn, findApp, type Subject } from './corpus.ts';
import { mark, measure, type Measured } from './measure.ts';
import { ALL, MEASURED, PRACTICE, subjectOf } from './planted.ts';
import { keepResult, numbers, readResults, writeOverview } from './report.ts';
import { LIMITS, tryApp } from './session.ts';

const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: {
    model: { type: 'string' },
    label: { type: 'string', default: 'apps' },
    measure: { type: 'string' },
    report: { type: 'string' },
    into: { type: 'string' },
    /** US dollars for the whole run, and for one app. */
    limit: { type: 'string', default: '3' },
    most: { type: 'string', default: String(LIMITS.usd) },
    /** Where the agreed plan of a single app is, when it is not beside it. */
    plan: { type: 'string' },
    /** Another `builder` folder, whose projects hold the agreed plans of apps that were copied from there. */
    plans: { type: 'string' },
    /** Keeps every request of the agent. What people agreed to is private, so for their apps only when asked. */
    trace: { type: 'boolean', default: false },
  },
});
const money = (text: string, name: string, highest: number) => {
  const usd = Number(text);
  if (!(usd > 0 && usd <= highest)) throw new Error(`${name} is in US dollars, more than 0 and at most ${highest}.`);
  return usd;
};
const stop = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const)
  process.once(signal, () => {
    console.log('Stopping. What is done is kept.');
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
  if (values.report) console.log(await writeOverview(values.report, basename(values.report)));
  else {
    const ids =
      values.measure === 'practice' ? PRACTICE : values.measure === 'full' ? MEASURED : values.measure?.split(',');
    const unknown = ids?.filter((id) => !ALL.some((p) => p.id === id)) ?? [];
    if (unknown.length)
      throw new Error(
        `There is no prepared app called ${unknown.join(', ')}. Use practice, full, or: ${ALL.map((p) => p.id).join(', ')}.`,
      );
    if (!ids && !positionals.length)
      throw new Error('Name the folder of an app, such as .apps/<id>. Without --model it is free.');
    if (ids && !values.model) throw new Error('Measuring the agent needs --model, and costs money.');
    if (values.plan && positionals.length !== 1) throw new Error('--plan belongs to one app.');
    const limitUsd = money(values.limit, '--limit', 50),
      mostUsd = money(values.most, '--most', 5);
    if (values.model && !ai) throw new Error(noKey);
    if (values.model) ai!.model(values.model); // Refuses one that can't be used, before anything is written.

    const folder =
      values.into ??
      join(
        import.meta.dirname,
        '../../.evals/quality',
        `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${(ids ? `measure-${values.measure}` : values.label).replace(/[^a-z0-9]+/gi, '-').slice(0, 60)}`,
      );
    const work: { name: string; get: () => Promise<Subject>; planted?: (typeof ALL)[number] }[] = ids
      ? ids.map((id) => {
          const planted = ALL.find((p) => p.id === id)!;
          return { name: id, planted, get: async () => subjectOf(planted, await planted.make()) };
        })
      : (await Promise.all(positionals.map(appsIn)))
          .flat()
          .map((path) => ({ name: path, get: () => findApp(path, { plan: values.plan, plans: values.plans }) }));
    await locked(folder, async () => {
      const ledger = await Ledger.open(join(folder, 'spent.json'), limitUsd);
      const before = values.into ? new Set((await readResults(folder)).map((r) => r.id)) : new Set<string>();
      const measuredFile = join(folder, 'measured.json');
      const measured = JSON.parse(await readFile(measuredFile, 'utf8').catch(() => '[]')) as Measured[];
      const text = values.model ? await readFile(join(import.meta.dirname, '../../template/QUALITY.md'), 'utf8') : '';
      if (values.model) console.log(`At most $${limitUsd} in all, and $${mostUsd} for one app.`);
      await mkdir(folder, { recursive: true, mode: 0o700 });
      let failed = 0;
      for (const { name, get, planted } of work) {
        if (stop.signal.aborted) break;
        let settle: ((usd: number) => Promise<void>) | undefined, budget: Budget | undefined;
        try {
          const subject = await get();
          if (before.has(subject.id)) {
            console.log(`${subject.id}: done before`);
            continue;
          }
          console.log(`\n${subject.name} (${subject.id})`);
          if (values.model) {
            // Set aside before anything is sent, so a crash can't make a run look cheaper than it was.
            settle = await ledger.take(subject.id, mostUsd);
            if (!settle) {
              console.log(`Not started: less than $${mostUsd} of the $${limitUsd} is left.`);
              break;
            }
          }
          budget = new Budget(mostUsd);
          const trace =
            values.model && (planted || values.trace)
              ? await startTrace(
                  folder,
                  subject.id,
                  {
                    kind: 'quality',
                    models: { tester: values.model },
                    instructions: { tester: text },
                    limitUsd: mostUsd,
                  },
                  console.log,
                )
              : undefined;
          let part = 'using it';
          const session = await tryApp({
            subject,
            signal: stop.signal,
            say: (line) => {
              if (/planted/.test(line)) part = 'reading it';
              console.log(`  ${line}`);
            },
            ...(values.model
              ? {
                  agent: {
                    agent: new PiAgent(trace ? trace.watch(ai!, () => part) : ai!),
                    model: values.model!,
                    instructions: text,
                    budget,
                  },
                }
              : {}),
          });
          const result = await keepResult(folder, subject, session, values.model);
          trace?.outcome({ outcome: result.verdict, message: result.because, usd: session.usd });
          if (trace) await finishTrace(folder, subject.id);
          const n = numbers(result);
          console.log(
            `  ${result.verdict.toUpperCase()}: ${result.because}\n  Promises ${n.promises}. Bugs ${n.bugs}. Widget ${n.widget}. Own tests ${n.tests}. Looks ${n.looks}. ${n.usd}, ${session.seconds} s.`,
          );
          if (planted && !stop.signal.aborted) {
            const m = await measure(planted, session, stop.signal);
            measured.push(m);
            await writeFile(measuredFile, JSON.stringify(measured, null, 1), { mode: 0o600 });
            console.log(
              `  ${m.fault ? `The fault (${m.fault}) was ${m.found ? `found: ${m.by}` : 'NOT found'}.` : `${m.falseBugs!.length} false bugs${m.falseBugs!.length ? `: ${m.falseBugs!.join('; ')}` : ''}.`}`,
            );
          }
        } catch (error) {
          if (stop.signal.aborted) break;
          failed++;
          console.error(`${name}: ${(error as Error).message}`);
        } finally {
          await settle?.(budget?.spentUsd ?? 0);
        }
      }
      if (ids && measured.length) {
        const m = mark(measured);
        console.log(
          `\n${m.found} of ${m.broken} faults found, ${m.falseBugs} false bugs in ${m.good} good apps.${values.measure === 'full' ? ` The mark is ${m.reached ? '' : 'not '}reached.` : ''}`,
        );
      }
      if (failed) process.exitCode = 1;
      console.log(`\n${await writeOverview(folder, ids ? 'Apps with known faults' : `Quality of ${values.label}`)}`);
    });
  }
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
} finally {
  await closeSandbox();
}
