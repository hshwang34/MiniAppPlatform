// The real agent program, sandbox and relay, with a scripted API. Nothing leaves this computer and nothing costs money.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { homedir, userInfo } from 'node:os';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { z } from 'zod';
import { CLAUDE_MODEL, ClaudeAgent, claudeFromEnvironment } from '../src/agent/claude.ts';
import { prepared } from '../src/agent/demo.ts';
import type { AgentEvent, AgentJob } from '../src/agent/types.ts';
import { Budget } from '../src/ai/budget.ts';
import { describeApp } from '../src/app/manifest.ts';
import type { Upstream } from '../src/agent/relay.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { tempFolder, template } from './helpers.ts';

after(() => closeSandbox());

/** The program reaches the relay through a local port, which the sandbox can open only on macOS. */
const sandboxed = { skip: process.platform !== 'darwin' && 'the sandbox opens a local port only on macOS' };

type Step = { name: string; input: object } | 'hang' | { status: number };
interface Sent {
  model: string;
  max_tokens: number;
  system: unknown;
  messages: { role: string; content: unknown }[];
  tools?: { name: string }[];
}

/** Plays one step for each tool result it has seen, then says it is done. */
function scripted(steps: (folder: string) => Step[], tokens = 1000) {
  const sent: Sent[] = [];
  let folder = '';
  const upstream: Upstream = async ({ url, body, signal }) => {
    if (url.includes('count_tokens')) return Response.json({ input_tokens: tokens });
    const request = JSON.parse(body.toString()) as Sent;
    sent.push(request);
    folder ||= /Your folder is (\S+)\. Use/.exec(JSON.stringify(request.system))?.[1] ?? '';
    const done = request.messages
      .flatMap((m) => (Array.isArray(m.content) ? m.content : []))
      .filter((c) => c.type === 'tool_result').length;
    const step = request.tools?.length ? steps(folder)[done] : undefined;
    if (step === 'hang')
      return new Promise((_, failed) => signal.addEventListener('abort', () => failed(signal.reason), { once: true }));
    if (step && 'status' in step)
      return Response.json(
        { type: 'error', error: { type: 'authentication_error', message: 'invalid x-api-key' } },
        { status: step.status },
      );
    const usage = { input_tokens: tokens, output_tokens: 10 };
    const stop_reason = step ? 'tool_use' : 'end_turn';
    const events = [
      [
        'message_start',
        {
          message: {
            id: `msg_${sent.length}`,
            type: 'message',
            role: 'assistant',
            model: request.model,
            content: [],
            stop_reason: null,
            stop_sequence: null,
            usage,
          },
        },
      ],
      [
        'content_block_start',
        {
          index: 0,
          content_block: step
            ? { type: 'tool_use', id: `toolu_${sent.length}`, name: step.name, input: {} }
            : { type: 'text', text: '' },
        },
      ],
      [
        'content_block_delta',
        {
          index: 0,
          delta: step
            ? { type: 'input_json_delta', partial_json: JSON.stringify(step.input) }
            : { type: 'text_delta', text: 'All done.' },
        },
      ],
      ['content_block_stop', { index: 0 }],
      ['message_delta', { delta: { stop_reason, stop_sequence: null }, usage }],
      ['message_stop', {}],
    ] as const;
    return new Response(
      events.map(([type, data]) => `event: ${type}\ndata: ${JSON.stringify({ type, ...data })}\n\n`).join(''),
      { headers: { 'content-type': 'text/event-stream' } },
    );
  };
  return { upstream, sent };
}

const PHOTO = Buffer.from(
  '/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAj/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFAEBAAAAAAAAAAAAAAAAAAAAAP/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AL+AD//Z',
  'base64',
);

async function job(t: TestContext, more: Partial<AgentJob> = {}): Promise<AgentJob> {
  const folder = join(await tempFolder(t), 'work');
  await mkdir(folder);
  return {
    folder,
    instructions: 'The instructions.',
    request: 'The request.',
    photos: [],
    tools: [],
    model: CLAUDE_MODEL,
    limits: { turns: 20, costUsd: 1 },
    budget: new Budget(1),
    ...more,
  };
}
async function play(agent: ClaudeAgent, work: AgentJob, signal = new AbortController().signal) {
  const events: AgentEvent[] = [];
  for await (const event of agent.run(work, signal)) events.push(event);
  const last = events.at(-1)!;
  assert.ok(last.type === 'finished' && events.filter((e) => e.type === 'finished').length === 1);
  return { events, last };
}
const programs = (work: AgentJob) =>
  execFileSync('/bin/ps', ['-axo', 'pid,command'], { encoding: 'utf8' })
    .split('\n')
    .filter((l) => l.includes(work.folder));

test(
  'Claude writes in its folder, uses the tools of the job, and goes on with an earlier session',
  sandboxed,
  async (t) => {
    const secret = join(await tempFolder(t), 'secret.txt');
    await writeFile(secret, 'STAND-IN-SECRET');
    const api = scripted((folder) => [
      { name: 'Write', input: { file_path: join(folder, 'src/App.tsx'), content: 'made by the agent' } },
      { name: 'mcp__host__look', input: { at: 'the screen' } },
      { name: 'Read', input: { file_path: secret } },
      { name: 'Bash', input: { command: 'echo hi' } },
    ]);
    const looked: unknown[] = [];
    const work = await job(t, {
      photos: [PHOTO],
      tools: [
        {
          name: 'look',
          description: 'Looks.',
          input: z.strictObject({ at: z.string() }),
          run: async (input) => {
            looked.push(input);
            return { text: 'Seen', images: [PHOTO] };
          },
        },
      ],
    });
    const agent = new ClaudeAgent(api.upstream);
    const { events, last } = await play(agent, work);
    assert.equal(last.type === 'finished' && last.reason, 'done', JSON.stringify(last));
    assert.equal(await readFile(join(work.folder, 'src/App.tsx'), 'utf8'), 'made by the agent');
    assert.deepEqual(looked, [{ at: 'the screen' }]);
    assert.deepEqual(events.slice(0, -1), [
      { type: 'progress', text: 'Working on the screen' },
      { type: 'progress', text: 'All done.' },
    ]);
    assert.deepEqual(programs(work), []);

    const all = JSON.stringify(api.sent);
    const first = JSON.stringify(api.sent[0]!.messages);
    assert.ok(first.includes(PHOTO.toString('base64')) && first.includes('The request.'));
    assert.match(JSON.stringify(api.sent[0]!.system), /The instructions\./);
    assert.deepEqual(api.sent[0]!.tools!.map((tool) => tool.name).sort(), [
      'Edit',
      'Glob',
      'Grep',
      'Read',
      'Write',
      'mcp__host__look',
    ]);
    for (const hidden of ['STAND-IN-SECRET', homedir(), userInfo().username])
      assert.ok(!all.includes(hidden), 'a request holds something personal');
    assert.ok(last.type === 'finished' && last.costUsd > 0 && last.costUsd === work.budget.spentUsd);

    const spent = work.budget.spentUsd;
    const again = await play(agent, {
      ...work,
      photos: [],
      request: 'Fix it.',
      resume: last.type === 'finished' ? last.session : '',
    });
    const latest = JSON.stringify(api.sent.at(-1)!.messages);
    assert.ok(latest.includes('The request.') && latest.includes('Fix it.'), 'the second round knows the first');
    assert.ok(again.last.type === 'finished' && again.last.reason === 'done');
    assert.ok(
      Math.abs(again.last.costUsd - (work.budget.spentUsd - spent)) < 1e-9,
      'each round reports only its own cost',
    );
  },
);

test('Claude is told the date where the person is, not the one in UTC', sandboxed, async (t) => {
  const before = process.env.TZ;
  t.after(() => {
    if (before === undefined) delete process.env.TZ;
    else process.env.TZ = before;
  });
  // At any moment, at least one of these has another date than UTC.
  for (const zone of ['Pacific/Kiritimati', 'Pacific/Pago_Pago']) {
    process.env.TZ = zone;
    const today = new Intl.DateTimeFormat('en-CA').format();
    const api = scripted(() => []);
    await play(new ClaudeAgent(api.upstream), await job(t));
    const sent = JSON.stringify(api.sent);
    assert.deepEqual([...new Set(sent.match(/Today's date is [\d-]+/g))], [`Today's date is ${today}`], zone);
    assert.ok(!sent.includes(zone), 'where the person lives is not sent');
  }
});

test('limits, a refused key and a stop end the program before the result is given', sandboxed, async (t) => {
  const write = (folder: string): Step[] =>
    Array.from({ length: 9 }, (_, i) => ({
      name: 'Write',
      input: { file_path: join(folder, `${i}.txt`), content: 'x' },
    }));
  const reason = async (api: ReturnType<typeof scripted>, more: Partial<AgentJob> = {}, signal?: AbortSignal) => {
    const work = await job(t, more);
    const { last } = await play(new ClaudeAgent(api.upstream), work, signal);
    assert.deepEqual(programs(work), []);
    return last.type === 'finished' ? last : undefined;
  };
  assert.equal((await reason(scripted(write), { limits: { turns: 2, costUsd: 1 } }))!.reason, 'turns');
  assert.equal((await reason(scripted(write, 50_000), { budget: new Budget(0.7) }))!.reason, 'cost');
  const refused = (await reason(scripted(() => [{ status: 401 }])))!;
  assert.deepEqual(
    [refused.reason, refused.detail],
    ['error', 'The AI key was refused'],
    'without minutes of trying again',
  );

  const api = scripted(() => ['hang']);
  const stop = new AbortController();
  const running = reason(api, {}, stop.signal);
  while (!api.sent.length) await new Promise((done) => setTimeout(done, 50));
  stop.abort();
  assert.equal((await running)!.reason, 'stopped');
  assert.equal((await reason(api, {}, AbortSignal.abort()))!.reason, 'stopped');
});

test('a whole run makes an app with Claude', sandboxed, async (t) => {
  const files = await prepared('books');
  const api = scripted((folder) => [
    {
      name: 'mcp__host__submit_plan',
      input: { decision: 'build', summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] },
    },
    ...Object.entries(files)
      .filter(([path]) => path.startsWith('src/books'))
      .map(([path, text]) => ({ name: 'Write', input: { file_path: join(folder, path), content: text.toString() } })),
    { name: 'mcp__host__check_app', input: {} },
  ]);
  const accepted: string[] = [];
  const report = await runBuilder({
    guard: null,
    request: 'A list of books',
    agent: new ClaudeAgent(api.upstream),
    model: CLAUDE_MODEL,
    instructions: 'x',
    start: await template(),
    widget: false,
    checker: {
      async check(source) {
        const { app, manifest } = describeApp(source.get('app.json')!.toString(), {
          id: 'dev.miniapp.made.test',
          versionCode: 1,
        });
        return {
          passed: true,
          problems: [],
          ran: ['rules'],
          shots: [],
          app: { source, description: app!, manifest: manifest!, web: new Map() },
        };
      },
    },
    accept: async (app) => void accepted.push(...app.source.keys()),
  });
  assert.equal(report.outcome, 'ready', report.message + JSON.stringify(report.checks));
  assert.ok(accepted.includes('src/books.ts'));
  assert.equal(report.checks.length, 2, 'its own check and the final one');
});

test('the key is taken out of the environment', () => {
  const env = { ANTHROPIC_API_KEY: 'stand-in' };
  claudeFromEnvironment(env);
  assert.deepEqual(env, {});
  assert.throws(() => claudeFromEnvironment(env), /is not set/);
});
