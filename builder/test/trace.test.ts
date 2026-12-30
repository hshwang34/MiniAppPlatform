// Traces of the real loops with prepared replies. Nothing leaves this computer and nothing costs money.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { chmod, mkdir, readdir, readFile, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import type { AssistantMessage } from '@earendil-works/pi-ai';
import {
  fauxAssistantMessage,
  fauxText,
  fauxThinking,
  fauxToolCall,
  type FauxResponseStep,
} from '@earendil-works/pi-ai/providers/faux';
import { PiAgent } from '../src/agent/pi.ts';
import { Ai } from '../src/ai/ai.ts';
import { GOOD } from '../src/benchmark/apps.ts';
import { makeApps, readRun, type Run } from '../src/benchmark/bench.ts';
import { BRIEFS } from '../src/benchmark/briefs.ts';
import { writeReport } from '../src/benchmark/report.ts';
import { build } from '../src/benchmark/selftest.ts';
import { Budget } from '../src/ai/budget.ts';
import type { Checker } from '../src/check/result.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import type { Source } from '../src/app/source.ts';
import { readSteps, shares, summarize } from '../src/trace/read.ts';
import {
  startTrace,
  Trace,
  type AnswerStep,
  type CheckStep,
  type RequestStep,
  type Setup,
  type Step,
  type ToolStep,
} from '../src/trace/trace.ts';
import { PNG, calls, openBrowser, standIn } from './fixtures.ts';
import { OWN_WIDGET, OWN_WORLD, tempFolder, template } from './helpers.ts';

after(() => closeSandbox());
const KEY = 'made-up-key-"1234567890';
const HOSTILE = '</pre><script>document.title = "taken"</script><img src=x onerror="document.title = \'taken\'">';
const DONE = fauxAssistantMessage('All done.');

function start(responses: FauxResponseStep[]) {
  const faux = standIn();
  const sent: string[] = [];
  faux.setResponses(
    responses.map((step) => (context, ...rest) => {
      sent.push(
        JSON.stringify(context.messages, (key, value) =>
          key === 'timestamp' || key === 'durationMs' ? undefined : value,
        ),
      );
      return typeof step === 'function' ? step(context, ...rest) : step;
    }),
  );
  return { ai: new Ai(new Map([['one', KEY]]), [faux.provider]), sent };
}
const setup: Setup = {
  kind: 'benchmark',
  models: { builder: 'one/m' },
  instructions: { builder: 'Be good.' },
  limitUsd: 3,
};
const quiet = () => assert.fail('nothing should go wrong');
const steps = async (file: string) => readSteps(await readFile(file, 'utf8')).steps;
const only = <T extends Step>(list: Step[], type: T['type']) => list.filter((s): s is T => s.type === type);

let good: ReturnType<typeof build> | undefined;
/** Takes the app when it says what it should, and shows a picture of it. */
async function checker(): Promise<Checker> {
  const app = await (good ??= GOOD.chores!().then(build));
  return {
    check: async (source: Source) =>
      source.get('src/App.tsx')!.toString().includes('right')
        ? { passed: true, problems: [], ran: ['rules'], shots: [{ name: 'First', png: PNG }], app: { source, ...app } }
        : { passed: false, problems: [{ group: 'types', message: `Broken. ${HOSTILE}` }], ran: ['types'], shots: [] },
  };
}
const RESPONSES = (): FauxResponseStep[] => [
  fauxAssistantMessage(
    [
      fauxThinking('I plan the file.'),
      fauxText(HOSTILE),
      fauxToolCall('write_file', { path: 'src/App.tsx', content: `wrong ${KEY}` }),
    ],
    { stopReason: 'toolUse' },
  ),
  fauxAssistantMessage([fauxText('Half')], {
    stopReason: 'error',
    errorMessage: `Refused: ${KEY} and sk-proj-${'*'.repeat(30)}abcd`,
  }),
  calls(['read_file', { path: '../secret' }], ['no_such_tool', {}], ['check_app', {}]),
  // It says it is done, and the final check sends it back into a new loop.
  DONE,
  calls(['write_file', { path: 'src/App.tsx', content: 'right' }], ['check_app', {}]),
  DONE,
  // Then its widget.
  calls(['choose_world', OWN_WORLD], ['write_file', { path: 'src/Widget.tsx', content: OWN_WIDGET['src/Widget.tsx'] }]),
  DONE,
];
const making = (): Run => ({
  label: 'x',
  at: 'now',
  agent: 'pi',
  model: 'one/m',
  code: 'c',
  limitUsd: 15,
  mostUsd: 3,
  briefs: ['chores'],
  rounds: 1,
  results: [],
});
async function benchmark(folder: string, run = making(), responses = RESPONSES(), more: { signal?: AbortSignal } = {}) {
  const { ai, sent } = start(responses),
    said: string[] = [],
    app = await checker();
  await makeApps({
    folder,
    run,
    briefs: BRIEFS,
    agent: (_, watch) => new PiAgent(watch(ai)),
    instructions: 'Be good.',
    template: await template(),
    checker: async () => app,
    say: (s) => said.push(s),
    ...more,
  });
  return { run, sent, said, file: join(folder, 'traces/chores-1.jsonl') };
}
async function everything(folder: string): Promise<Map<string, Buffer>> {
  const files = new Map<string, Buffer>();
  for (const e of await readdir(folder, { recursive: true, withFileTypes: true }))
    if (e.isFile()) files.set(join(e.parentPath, e.name), await readFile(join(e.parentPath, e.name)));
  return files;
}

test('every step of a build is written in order, with what it cost and nothing twice', async (t) => {
  const { run, file, sent } = await benchmark(await tempFolder(t)),
    all = await steps(file),
    result = run.results[0]!;
  assert.equal(result.outcome, 'ready', result.message);
  assert.deepEqual(
    all.map((s) => s.n),
    all.map((_, i) => i + 1),
  );
  assert.deepEqual(
    all.map((s) => (s.type === 'tool' ? s.tool : s.type)),
    [
      'start',
      'request',
      'answer',
      'write_file',
      'request',
      'answer',
      'request',
      'answer',
      'read_file',
      'no_such_tool',
      'check',
      'check_app',
      'request',
      'answer',
      'check',
      'request',
      'answer',
      'write_file',
      'check',
      'check_app',
      'request',
      'answer',
      'check',
      'request',
      'answer',
      'choose_world',
      'write_file',
      'request',
      'answer',
      'check',
      'outcome',
    ],
  );

  const requests = only<RequestStep>(all, 'request'),
    answers = only<AnswerStep>(all, 'answer'),
    tools = only<ToolStep>(all, 'tool'),
    checks = only<CheckStep>(all, 'check');
  assert.deepEqual(
    requests.map((r) => r.purpose),
    ['first version', 'first version', 'first version', 'repair', 'repair', 'last touches', 'widget', 'widget'],
  );
  assert.deepEqual(
    new Set(requests.map((r) => r.conversation)),
    new Set([2]),
    'a repair goes on with the conversation',
  );
  assert.deepEqual(
    requests.map((r) => !!r.again),
    [false, false, true, false, false, false, false, false],
  );
  assert.deepEqual(requests[0]!.settings, { thinking: 'medium', maxReply: 16384 });
  // The instructions and tools are there once, and what was sent before is only counted.
  const text = await readFile(file, 'utf8');
  assert.equal(text.split('host.ts\\n\\n').length - 1, 1);
  assert.deepEqual(requests[2]!.messages, [], 'the second try sends nothing new');
  assert.equal(requests[2]!.dropped, 1, 'the failed answer is taken out');
  // Kept, dropped and new add up to what was really sent.
  for (const [i, r] of requests.entries())
    assert.equal(r.kept + r.messages.length, (JSON.parse(sent[i]!) as unknown[]).length);
  assert.deepEqual(requests[1]!.messages, [{ role: 'toolResult', toolName: 'write_file', step: 4 }]);

  assert.deepEqual(
    answers[0]!.content.map((b) => b.type),
    ['thinking', 'text', 'toolCall'],
  );
  assert.deepEqual(
    answers.map((a) => a.stop),
    ['toolUse', 'error', 'toolUse', 'stop', 'toolUse', 'stop', 'toolUse', 'stop'],
  );
  assert.ok(answers.every((a) => a.seconds >= 0 && a.statuses.join() === '200'));
  assert.ok(Math.abs(answers.reduce((s, a) => s + a.usd, 0) - result.usd) < 1e-6, 'the parts add up to the whole');
  assert.deepEqual(
    tools.map((x) => [x.failed, x.ran]),
    [
      [false, true],
      [true, true],
      [true, false],
      [true, true],
      [false, true],
      [false, true],
      [false, true],
      [false, true],
    ],
  );
  assert.deepEqual(
    [tools[4]!.input, tools[4]!.output],
    [{ path: 'src/App.tsx', content: 'right' }, [{ type: 'text', text: 'Saved.' }]],
  );
  assert.deepEqual(
    checks.map((c) => [c.final, c.passed, c.repeated]),
    [
      [false, false, false],
      [true, false, false],
      [false, true, false],
      [true, true, true],
      [true, true, false],
    ],
  );
  assert.deepEqual(
    checks.map((c) => c.part),
    ['app', 'app', 'app', 'app', 'widget'],
  );
  assert.ok(checks[0]!.problems[0]!.includes('Broken.'));

  // One picture is one file, however often it was sent.
  const folder = join(file, '..');
  assert.equal((await readdir(join(folder, 'pictures'))).length, 1);
  assert.deepEqual(await readFile(join(folder, checks[2]!.pictures[0]!.file!)), PNG);
  assert.ok(!text.includes(PNG.toString('base64')));

  const first = all[0]!;
  assert.ok(
    first.type === 'start' &&
      first.format === 1 &&
      /^[0-9a-f]{40}$/.test(first.code.commit) &&
      typeof first.code.changed === 'boolean',
  );
  assert.equal(await readFile(join(folder, first.instructions.builder!.file), 'utf8'), 'Be good.');
});

test('a trace changes nothing about what the agent receives', async (t) => {
  const watched = await benchmark(await tempFolder(t)),
    { ai, sent } = start(RESPONSES()),
    app = await checker(),
    folder = await tempFolder(t);
  const handed = JSON.parse(await readFile(join(watched.file, '../../chores-1/handed.json'), 'utf8')) as {
    request: string;
    plan: never;
    design: string;
  };
  const from = new Map([...(await template()), ['src/design.css', Buffer.from(handed.design)] as const]);
  await runBuilder({
    guard: null,
    request: handed.request,
    plan: handed.plan,
    agent: new PiAgent(ai),
    model: 'one/m',
    instructions: 'Be good.',
    start: from,
    checker: app,
    accept: async () => {},
    keepIn: folder,
    limits: { costUsd: 3, reviewUsd: 0 },
  });
  const same = (list: string[]) => list.map((s) => s.replace(/"(toolCallId|id|api|responseId)":"[^"]*"/g, '')); // Made up anew each time.
  assert.equal(watched.sent.length, sent.length);
  same(sent).forEach((text, i) => {
    const other = same(watched.sent)[i]!,
      at = [...text].findIndex((c, j) => c !== other[j]);
    assert.ok(text === other, `request ${i + 1}: ${text.slice(at - 60, at + 60)} | ${other.slice(at - 60, at + 60)}`);
  });
  assert.ok(
    ![...(await everything(folder)).keys()].some((f) => /traces|\.jsonl/.test(f)),
    'without `watch` nothing is written',
  );
});

test("people's own apps are traced only when the owner asks for it", async () => {
  // Only the two paid trials may start a trace, and `again`, `qa` and the Studio's own work when the owner asks for it. Everything else has an AI that ignores what it is shown.
  const src = join(import.meta.dirname, '../src'),
    found: string[] = [],
    studio: string[] = [],
    asking: string[] = [];
  for (const [file, text] of await everything(src))
    if (/startTrace|new Trace\(/.test(text.toString())) found.push(file.slice(src.length + 1));
  for (const [file, text] of await everything(src))
    if (/Traces\.with\(|new Traces\(/.test(text.toString())) studio.push(file.slice(src.length + 1));
  for (const [file, text] of await everything(src))
    if (/realAgents\(|tracedUsd/.test(text.toString())) asking.push(file.slice(src.length + 1));
  assert.deepEqual(found.sort(), [
    'benchmark/again.ts',
    'benchmark/bench.ts',
    'evaluate/run.ts',
    'quality/run.ts',
    'service/traces.ts',
    'trace/trace.ts',
  ]);
  const again = await readFile(join(src, 'benchmark/again.ts'), 'utf8');
  assert.match(again, /trace: \{ type: 'boolean', default: false \}/);
  assert.equal(again.match(/startTrace\(/g)!.length, 1);
  assert.match(again, /values\.trace\s+\? await startTrace\(/);
  const qa = await readFile(join(src, 'quality/run.ts'), 'utf8');
  assert.match(qa, /trace: \{ type: 'boolean', default: false \}/);
  assert.equal(qa.match(/startTrace\(/g)!.length, 1);
  assert.match(
    qa,
    /values\.model && \(planted \|\| values\.trace\)\s+\? await startTrace\(/,
    'prepared apps always, those of people only when asked',
  );
  assert.deepEqual(studio.sort(), ['service/agents.ts', 'service/traces.ts']);
  assert.deepEqual(asking.sort(), ['make.ts', 'serve.ts', 'service/agents.ts'], 'nothing else can ask for one');
  const [serve, make, agents] = await Promise.all(
    ['serve.ts', 'make.ts', 'service/agents.ts'].map((file) => readFile(join(src, file), 'utf8')),
  );
  assert.match(serve!, /trace: \{ type: 'boolean', default: false \}/);
  for (const [text, asked] of [
    [serve!, /\.\.\.\(trace \? \{ tracedUsd: mostUsd \} : \{\}\)/],
    [make!, /\.\.\.\(settings\.trace \? \{ tracedUsd: settings\.mostUsd \} : \{\}\)/],
  ] as const) {
    assert.match(text, asked);
    assert.equal(text.match(/tracedUsd/g)!.length, 1);
    assert.equal(text.match(/realAgents\(/g)!.length, 1);
  }
  assert.match(agents!, /const traces =\s+tracedUsd !== undefined && draws\s+\? await Traces\.with\(/);
  assert.equal(agents!.match(/Traces\.with\(|new Traces\(/g)!.length, 1);
});

test('no key and no setting of this computer is in any file, and only the owner can read them', async (t) => {
  process.env.TRACE_TEST_SETTING = 'a-setting-nobody-should-see';
  t.after(() => {
    delete process.env.TRACE_TEST_SETTING;
  });
  const folder = await tempFolder(t),
    { run } = await benchmark(folder);
  await writeReport(folder, run);
  const traces = await everything(join(folder, 'traces'));
  assert.ok(traces.size >= 4);
  for (const [file, bytes] of traces) {
    const text = bytes.toString();
    for (const secret of [
      KEY,
      JSON.stringify(KEY).slice(1, -1),
      KEY.replace('"', '&quot;'),
      '1234567890',
      'sk-proj',
      'a-setting-nobody-should-see',
    ])
      assert.ok(!text.includes(secret), `${file} holds ${secret}`);
    assert.equal((await stat(file)).mode & 0o777, 0o600, file);
  }
  for (const path of ['traces', 'traces/pictures', 'traces/instructions'])
    assert.equal((await stat(join(folder, path))).mode & 0o777, 0o700, path);
  assert.match(traces.get(join(folder, 'traces/chores-1.jsonl'))!.toString(), /Refused: \[key\] and \[key\]/);
  // Exits with an error when git does not ignore it.
  for (const run of ['builder/x', 'x'])
    execFileSync('git', ['check-ignore', '-q', `../.evals/${run}/traces/a.jsonl`], { cwd: import.meta.dirname });
});

test('what was written stays after a crash, and a later try is added to it', async (t) => {
  const folder = await tempFolder(t),
    stop = new AbortController();
  const [first] = RESPONSES();
  const stopped = await benchmark(
    folder,
    making(),
    [
      first!,
      () => {
        stop.abort();
        return DONE;
      },
    ],
    { signal: stop.signal },
  );
  assert.equal(stopped.run.results.length, 0);
  const before = await readFile(stopped.file, 'utf8');
  assert.equal((await steps(stopped.file)).at(-1)!.type, 'outcome');
  // The computer stopped in the middle of a line.
  await writeFile(stopped.file, `${before}{"n":99,"type":"ans`);
  const { file, run } = await benchmark(folder, making());
  const text = await readFile(file, 'utf8'),
    { steps: all, unread } = readSteps(text);
  assert.ok(text.startsWith(before) && unread === 1);
  assert.equal(new Set(all.map((s) => s.n)).size, all.length, 'numbers stay unique');
  assert.equal(only(all, 'start').length, 2);
  assert.equal(run.results[0]!.trace!.requests, 8, 'only the try that made the app counts');
  const page = await readFile(file.replace('.jsonl', '.html'), 'utf8');
  assert.match(page, /1 line could not be read[\s\S]*Try 1 of 2[\s\S]*Try 2 of 2/);

  // A request without an answer says so.
  await writeFile(file, text.split('\n').slice(0, 2).join('\n'));
  await writeReport(folder, run);
  assert.match(
    await readFile(file.replace('.jsonl', '.html'), 'utf8'),
    /It broke off here[\s\S]*no answer was written down/,
  );
});

test('a disk that fails stops no build, and is told once', async (t) => {
  const folder = await tempFolder(t);
  await writeFile(join(folder, 'traces'), 'in the way');
  const { run, said } = await benchmark(folder);
  assert.equal(run.results[0]!.outcome, 'ready');
  assert.equal(run.results[0]!.trace, undefined);
  assert.equal(said.filter((s) => /trace is not complete/.test(s)).length, 1);
  assert.doesNotMatch(await readFile(await writeReport(folder, run), 'utf8'), /Every step/);

  // It fills up in the middle, and later there is room again.
  const heard: string[] = [],
    trace = await startTrace(join(folder, 'other'), 'a', setup, (s) => heard.push(s));
  await chmod(trace.file, 0o400);
  trace.outcome({ outcome: 'lost', message: '', usd: 0 });
  trace.outcome({ outcome: 'lost', message: '', usd: 0 });
  await chmod(trace.file, 0o600);
  trace.outcome({ outcome: 'kept', message: '', usd: 0 });
  assert.equal(heard.length, 1);
  assert.deepEqual(
    (await steps(trace.file)).map((s) => (s.type === 'outcome' ? s.outcome : s.type)),
    ['start', 'kept'],
  );
});

test('the report and --compare show where time and money went', async (t) => {
  const folder = await tempFolder(t),
    { run, file } = await benchmark(folder),
    summary = run.results[0]!.trace!;
  assert.deepEqual((await readRun(folder)).results[0]!.trace, JSON.parse(JSON.stringify(summarize(await steps(file)))));
  assert.deepEqual([summary.requests, summary.failedRequests, summary.sentBack], [8, 1, 2]);
  assert.deepEqual(
    summary.tools.map((x) => [x.name, x.times, x.failed]),
    [
      ['write_file', 3, 0],
      ['check_app', 2, 1],
      ['read_file', 1, 1],
      ['no_such_tool', 1, 1],
      ['choose_world', 1, 0],
    ],
  );
  assert.deepEqual(
    summary.phases.map((p) => p.name),
    ['first version', 'repair', 'last touches', 'widget', 'checks', 'other tools', 'the rest'],
  );
  for (const what of ['usd', 'seconds'] as const)
    assert.ok(Math.abs(shares(summary, what).reduce((s, p) => s + p.share, 0) - 1) < 1e-9);
  const { trace: _, ...old } = run.results[0]!;
  const html = await readFile(
    await writeReport(folder, run, { ...run, label: 'before traces', results: [old] }),
    'utf8',
  );
  assert.match(html, /<a href="traces\/chores-1\.html">Every step<\/a>/);
  assert.match(html, /write_file 3[\s\S]*Money: first version \d+%, repair \d+%/);
  assert.match(html, /Tool calls that failed<\/td><td>–<\/td><td><b>3\.0/);
});

test('the page runs and loads nothing, whatever an agent wrote', async (t) => {
  const { file } = await benchmark(await tempFolder(t)),
    html = await readFile(file.replace('.jsonl', '.html'), 'utf8');
  assert.ok(!/<script|<img src=x|<link|(?:src|href)="(?!data:|#)/i.test(html));
  assert.match(html, /Content-Security-Policy" content="default-src 'none'; img-src data:/);
  const browser = await openBrowser();
  t.after(() => browser.close());
  const page = await browser.newPage(),
    asked: string[] = [],
    problems: string[] = [];
  page.on('request', (r) => {
    if (!r.url().startsWith('data:')) asked.push(r.url());
  });
  page.on('console', (m) => problems.push(m.text()));
  await page.goto(`file://${file.replace('.jsonl', '.html')}`);
  await page.locator('.lanes a').last().click();
  assert.ok(await page.locator('.step[open]').count(), 'a bar opens its step');
  await page.evaluate(() =>
    document.querySelectorAll('details').forEach((d) => {
      d.open = true;
    }),
  );
  assert.equal(await page.title(), 'Trace of chores-1');
  assert.ok(await page.getByText('<script>document.title').count(), 'it is shown as text');
  assert.equal(await page.locator('script').count(), 0);
  assert.ok(
    await page
      .locator('figure img')
      .first()
      .evaluate((i: HTMLImageElement) => i.naturalWidth > 0),
  );
  assert.deepEqual([asked.length, problems], [1, []]);
});

test('instructions that come again in a new conversation are not written again', async (t) => {
  const { ai } = start([DONE, DONE]),
    folder = await tempFolder(t),
    trace = new Trace(folder, 'a', quiet);
  for (const request of ['One', 'Two']) {
    const work = join(await tempFolder(t), 'work');
    await mkdir(work);
    for await (const _ of new PiAgent(trace.watch(ai, 'person')).run(
      {
        folder: work,
        instructions: 'Same.',
        request,
        photos: [PNG],
        tools: [],
        model: 'one/m',
        limits: { turns: 5, costUsd: 1 },
        budget: new Budget(1),
      },
      new AbortController().signal,
    ));
  }
  const [one, two] = only<RequestStep>(await steps(trace.file), 'request');
  assert.notEqual(one!.conversation, two!.conversation);
  assert.deepEqual(two!.messages[0], { role: 'system', step: one!.n });
  assert.equal((two!.messages[1]!.content as { type: string }[])[1]!.type, 'picture');
  assert.ok(existsSync(join(folder, 'pictures')));
});

test('a request that the limit turned away costs nothing and is told apart', async (t) => {
  const { ai } = start([DONE]),
    trace = new Trace(await tempFolder(t), 'a', quiet),
    budget = new Budget(0.000001);
  const answer = (await (
    await trace.watch(ai, 'x').sender(budget)(ai.model('one/m'), {
      messages: [{ role: 'user', content: 'Hi', timestamp: 0 }],
    } as never)
  ).result()) as AssistantMessage;
  assert.equal(answer.errorMessage, 'The spending limit was reached.');
  await new Promise(setImmediate);
  const all = await steps(trace.file),
    said = only<AnswerStep>(all, 'answer')[0]!;
  assert.deepEqual([said.usd, said.error, said.statuses], [0, 'The spending limit was reached.', []]);
  assert.deepEqual([summarize(all).requests, summarize(all).failedRequests], [0, 1]);
});
