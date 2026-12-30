/**
 * Builds a request from the Studio once more, exactly as the person agreed to it, to compare builders on a real one.
 * It changes nothing in the project. This costs money. What people write to the Studio is private, so a trace is kept
 * only with --trace, for a project of your own.
 *
 *   npm run again -- <folder of a project in .studio> --model <id> [--tests] [--most 3] [--label <words>] [--trace]
 */
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { PiAgent } from '../agent/pi.ts';
import { Ai } from '../ai/ai.ts';
import { DESIGN } from '../check/agreed.ts';
import { instructions } from '../app/kit.ts';
import type { RunOptions } from '../build/options.ts';
import { runBuilder } from '../build/run.ts';
import { closeSandbox } from '../system/sandbox.ts';
import { requestText } from '../build/request.ts';
import type { Entry } from '../service/store.ts';
import { writeSource } from '../app/source.ts';
import { finishTrace } from '../trace/read.ts';
import { startTrace } from '../trace/trace.ts';
import { Versions, writeWeb } from '../deliver/versions.ts';
import { counted, templateApp, type Call } from './bench.ts';

const {
  values,
  positionals: [project],
} = parseArgs({
  allowPositionals: true,
  options: {
    model: { type: 'string' },
    most: { type: 'string', default: '3' },
    label: { type: 'string', default: 'again' },
    trace: { type: 'boolean', default: false },
    tests: { type: 'boolean', default: false },
  },
});
try {
  const mostUsd = Number(values.most);
  if (!project || !values.model || !(mostUsd > 0 && mostUsd <= 5))
    throw new Error(
      'Say which project and which model, such as: npm run again -- .studio/projects/p_1 --model anthropic/claude-opus-5-6. --most is at most 5.',
    );
  const ai = Ai.fromEnvironment();
  ai.model(values.model);
  const { work } = JSON.parse(await readFile(join(project, 'project.json'), 'utf8')) as Entry;
  if (!work.plan || !work.design) throw new Error('This project has no plan that was agreed to.');
  const { attempt: _, fix: __, ...asked } = work;
  const design = Buffer.from(work.design),
    kept = new Map([[DESIGN, design]]);
  const name = `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${values.label.replace(/[^a-z0-9]+/gi, '-')}`;
  const home = join(import.meta.dirname, '../../.evals/again', name),
    out = join(home, 'build');
  await mkdir(out, { recursive: true, mode: 0o700 });
  const text = await instructions('AGENT.md'),
    calls: Call[] = [];
  const trace = values.trace
    ? await startTrace(
        home,
        'build',
        { kind: 'benchmark', models: { builder: values.model }, instructions: { builder: text }, limitUsd: mostUsd },
        console.log,
      )
    : undefined;
  const checker = await new Versions(join(home, 'versions')).checker(
    'dev.miniapp.made.again',
    null,
    { css: work.design, ...(work.layout ? { html: work.layout.html } : {}) },
    work.said.map((s) => s.text),
  );
  const heard = counted(ai, (call) => calls.push(call)),
    watched = trace ? trace.watch(heard, () => 'build') : heard;
  const options: RunOptions = {
    request: requestText(asked, false),
    plan: work.plan,
    ...(work.uses ? { uses: work.uses } : {}),
    agent: new PiAgent(watched),
    model: values.model,
    instructions: text,
    start: new Map([...(await templateApp()), ...kept]),
    kept,
    checker,
    guard: null,
    ownWidget: true,
    testsFirst: values.tests,
    limits: { costUsd: mostUsd, reviewUsd: 0 },
    keepIn: out,
    onProgress: (line) => console.log(`${new Date().toTimeString().slice(0, 8)} ${line}`),
    onCheck: (check) => void trace?.check(check),
    accept: async (app, _report, shots) => {
      await writeSource(app.source, join(out, 'app'));
      await writeWeb(app.web, join(out, 'web'));
      await mkdir(join(out, 'shots'), { recursive: true });
      for (const { name: shot, png } of shots)
        await writeFile(join(out, 'shots', `${shot.replace(/[^\w -]/g, '_')}.png`), png);
    },
  };
  const report = await runBuilder(options);
  trace?.outcome({ outcome: report.outcome, message: report.message, usd: report.estimatedCostUsd });
  if (trace) await finishTrace(home, 'build');
  await writeFile(join(home, 'calls.json'), JSON.stringify(calls));
  console.log(
    `\n${report.outcome}: ${report.message}\n$${report.estimatedCostUsd.toFixed(2)}, ${report.seconds} s, ${report.checks.length} checks, ${report.checks.filter((c) => !c.passed).length} failed`,
  );
  for (const check of report.checks)
    console.log(
      `  ${check.passed ? 'passed' : 'failed'}${check.final ? ' (final)' : ''} ${check.problems.map((p) => p.slice(0, 220)).join(' | ')}`,
    );
  console.log(home);
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
} finally {
  await closeSandbox();
}
