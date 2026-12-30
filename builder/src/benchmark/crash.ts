/**
 * Breaks a real build on purpose and goes on with it, to see what a crash costs. The Studio runs as people get it, in a
 * process and a folder of its own. It is ended without a warning, as when the computer loses power, or its AI service
 * stops answering. Then it is started again, and the person taps "Go on". This costs money. Nobody's project is used,
 * only our briefs.
 *
 *   npm run crash -- <handed.json of a benchmark run> --model <id> --at "<words of a line>" [--nth 1] [--wait 0]
 *   npm run crash -- <handed.json> --model <id> --fail 6          the service answers 6 requests, and then no more
 *
 * --at can be given more than once: each ends the next start. --fail then holds for the start after them. --no-tests lets the builder write its tests whenever it likes.
 */
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { appendFile, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { parseArgs } from 'node:util';
import { PiAgent } from '../agent/pi.ts';
import { Ai } from '../ai/ai.ts';
import { readCheckpoint } from '../build/checkpoint.ts';
import { instructions } from '../app/kit.ts';
import { closeSandbox } from '../system/sandbox.ts';
import { Store, type Entry } from '../service/store.ts';
import { Studio } from '../service/studio.ts';
import { Versions } from '../deliver/versions.ts';
import { counted, templateApp } from './bench.ts';
import type { Handed } from './briefs.ts';

const ID = 'p_0000000000000000';
const {
  values,
  positionals: [brief],
} = parseArgs({
  allowPositionals: true,
  options: {
    model: { type: 'string' },
    at: { type: 'string', multiple: true, default: [] },
    nth: { type: 'string', default: '1' },
    wait: { type: 'string', default: '0' },
    fail: { type: 'string' },
    most: { type: 'string', default: '2' },
    label: { type: 'string', default: 'crash' },
    'no-tests': { type: 'boolean', default: false },
    serve: { type: 'string' },
  },
});

/** A project whose person has just agreed to the design. */
function agreedProject({ request, plan, design, html }: Handed): Entry {
  const now = new Date().toISOString(),
    picked = /\n\nThey picked the layout "([^"]*)": ([\s\S]*?)\n\nHTML:\n/.exec(request);
  if (plan.decision !== 'build' || !picked || !html || !design)
    throw new Error('This brief has no design that was agreed to.');
  const question = {
    id: 1,
    at: now,
    type: 'question',
    step: 'building',
    yourTurn: true,
    problem: 'Nothing was made yet.',
    question: 'Shall I build it?',
    stillWorks: null,
    choices: [{ id: 'start-over', label: 'Build it' }],
  };
  return {
    project: {
      id: ID,
      name: 'A crash test',
      step: 'building',
      running: false,
      openEventId: 1,
      lastEventId: 1,
      appId: null,
      version: null,
      createdAt: now,
      updatedAt: now,
    },
    events: [question as unknown as Entry['events'][number]],
    requests: {},
    work: {
      next: 'build',
      said: [{ text: request.slice(0, picked.index), photos: [] }],
      plan,
      design,
      layout: { name: picked[1]!, description: picked[2]!, html, css: '' },
      runs: 0,
      spentUsd: 0,
    },
  };
}

/** One life of the service: it starts, answers what is open, and works until there is nothing to do. */
async function serve(home: string, life: number) {
  if (values.fail && life === values.at.length + 1) {
    const real = globalThis.fetch;
    let left = Number(values.fail);
    const overloaded = () =>
      new Response('{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}', {
        status: 529,
        headers: { 'content-type': 'application/json' },
      });
    globalThis.fetch = async (...args) => (left-- > 0 ? real(...args) : overloaded());
  }
  const ai = counted(Ai.fromEnvironment(), (call) => {
    console.log(
      `reply: ${call.output} out, ${call.input + call.stored} in, ${call.cached} cached, ${call.seconds.toFixed(0)} s`,
    );
    void appendFile(join(home, 'calls.jsonl'), `${JSON.stringify({ life, ...call })}\n`);
  });
  const store = await Store.open(join(home, 'studio')),
    versions = new Versions(join(home, 'apps'));
  const studio = new Studio({
    store,
    versions,
    agent: new PiAgent(ai),
    guard: null,
    model: values.model!,
    instructions: { design: '', build: await instructions('AGENT.md') },
    template: await templateApp(),
    sign: async () => {
      throw new Error('Nothing is signed here.');
    },
    log: console.log,
    mostUsd: 5,
    ownWidget: true,
    testsFirst: !values['no-tests'],
  });
  await studio.resume();
  const { events, project } = store.get(ID),
    open = events.at(-1)!;
  if (!('choices' in open)) throw new Error(`Nothing can be gone on with: ${JSON.stringify(open)}`);
  if (life > 1)
    console.log(`asks: ${'problem' in open ? open.problem : ''} ${open.choices.map((c) => c.label).join(' / ')}`);
  const done = new Promise<void>((ended) => {
    store.follow(ID, events.length, (news) => {
      for (const event of news)
        console.log(
          event.type === 'progress'
            ? event.text
            : `event: ${event.type}${'text' in event ? ` ${event.text}` : 'problem' in event ? ` ${event.problem}` : ''}`,
        );
      if (!store.get(ID).project.running && news.some((e) => e.type !== 'progress' && e.type !== 'answered')) ended();
    });
  });
  await studio.choose(ID, { requestId: randomUUID(), eventId: project.openEventId!, choice: open.choices[0]!.id });
  await done;
  await studio.close();
  await closeSandbox();
}

/** Starts the service and shows what it says. With `at`, it is ended without a warning at that line. */
function start(number: number, home: string, at?: string): Promise<'broken off' | 'ended'> {
  const settings = process.argv.slice(2).filter((a) => a !== brief);
  const child = spawn(process.execPath, [import.meta.filename, home, ...settings, '--serve', String(number)], {
    detached: true,
    stdio: ['ignore', 'pipe', 'inherit'],
  });
  const end = () => {
    try {
      process.kill(-child.pid!, 'SIGKILL');
    } catch {
      /* It has ended by itself. */
    }
  };
  process.once('exit', end);
  let seen = 0,
    broken = false;
  createInterface(child.stdout!).on('line', (text) => {
    if (broken) return;
    const said = `${new Date().toTimeString().slice(0, 8)} ${number} ${text}`;
    console.log(said);
    void appendFile(join(home, 'log.txt'), `${said}\n`);
    if (at && text.includes(at) && ++seen === Number(values.nth))
      setTimeout(() => {
        broken = true;
        end();
      }, Number(values.wait) * 1000);
  });
  return new Promise((resolve, reject) => {
    child.once('exit', (code) => {
      process.off('exit', end);
      if (broken) resolve('broken off');
      else if (code) reject(new Error(`The service ended with ${code}.`));
      else resolve('ended');
    });
  });
}

/** Breaks it off as asked, and then goes on until there is an app or it has cost enough. */
async function breakAndGoOn(handed: string) {
  const home = join(
    import.meta.dirname,
    '../../.evals/crash',
    `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${values.label.replace(/[^a-z0-9]+/gi, '-')}`,
  );
  await mkdir(home, { recursive: true, mode: 0o700 });
  await (await Store.open(join(home, 'studio'))).create(
    agreedProject(JSON.parse(await readFile(handed, 'utf8')) as Handed),
  );
  const kept = join(home, 'studio/projects', ID);
  const now = async () => JSON.parse(await readFile(join(kept, 'project.json'), 'utf8')) as Entry;
  let number = 1;
  for (const at of values.at) {
    const how = await start(number, home, at),
      saved = await readCheckpoint(join(kept, 'runs', String(number)));
    const files = saved?.files ? [...saved.files.keys()].join(', ') : 'no files';
    console.log(
      `\nStart ${number}: ${how}. Saved: ${saved ? `${files}; ${saved.done ?? 'not done'}; ${saved.technical ? 'the plan' : 'no plan'}; ${saved.problems.length} problems; $${saved.spentUsd.toFixed(2)}` : 'nothing'}\n`,
    );
    number++;
    if (how === 'ended') break;
  }
  for (const last = number + 2; number < last; number++) {
    const { project, work } = await now();
    if (project.step === 'preview' || (work.totalUsd ?? 0) >= Number(values.most)) break;
    await start(number, home);
  }
  const { project, work } = await now();
  const calls = (await readFile(join(home, 'calls.jsonl'), 'utf8'))
    .trim()
    .split('\n')
    .map((l) => JSON.parse(l) as { seconds: number });
  const summary = {
    step: project.step,
    usd: work.totalUsd,
    starts: number - 1,
    calls: calls.length,
    secondsOfAi: Math.round(calls.reduce((sum, c) => sum + c.seconds, 0)),
  };
  await writeFile(join(home, 'summary.json'), JSON.stringify(summary, null, 1));
  console.log(`\n${JSON.stringify(summary)}\n${home}`);
}

for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.once(signal, () => process.exit(1));
try {
  if (!brief || !values.model || !(Number(values.most) > 0))
    throw new Error('Say which brief and which model. See the top of src/benchmark/crash.ts.');
  await (values.serve ? serve(brief, Number(values.serve)) : breakAndGoOn(brief));
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
}
