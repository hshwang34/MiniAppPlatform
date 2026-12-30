// The real Pi loop and our own file tools, with prepared replies. Nothing leaves this computer and nothing costs money.
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { homedir, userInfo } from 'node:os';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import type { AssistantMessage } from '@earendil-works/pi-ai';
import {
  fauxAssistantMessage,
  fauxText,
  fauxToolCall,
  type FauxResponseStep,
} from '@earendil-works/pi-ai/providers/faux';
import { z } from 'zod';
import { ideasFor, prepared } from '../src/agent/demo.ts';
import { PiAgent } from '../src/agent/pi.ts';
import type { AgentEvent, AgentJob } from '../src/agent/types.ts';
import { Ai } from '../src/ai/ai.ts';
import { Budget } from '../src/ai/budget.ts';
import { AppChecker } from '../src/check/checker.ts';
import { describeApp } from '../src/app/manifest.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { call, standIn } from './fixtures.ts';
import { tempFolder, template } from './helpers.ts';

after(() => closeSandbox());
const PHOTO = Buffer.from('a stand-in photo');
const DONE = fauxAssistantMessage('All done.');

function start(responses: FauxResponseStep[]) {
  const faux = standIn();
  const sent: string[] = [];
  faux.setResponses(
    responses.map((step) => (context, ...rest) => {
      sent.push(JSON.stringify(context.messages));
      return typeof step === 'function' ? step(context, ...rest) : step;
    }),
  );
  return { agent: new PiAgent(new Ai(new Map([['one', 'secret-one']]), [faux.provider])), sent };
}
async function job(t: TestContext, more: Partial<AgentJob> = {}): Promise<AgentJob> {
  const folder = join(await tempFolder(t), 'work');
  await mkdir(join(folder, 'src/kit'), { recursive: true });
  await writeFile(join(folder, 'src/kit/host.ts'), 'the kit');
  return {
    folder,
    instructions: 'The instructions.',
    request: 'The request.',
    photos: [],
    tools: [],
    model: 'one/m',
    limits: { turns: 20, costUsd: 1 },
    budget: new Budget(1),
    ...more,
  };
}
async function play(agent: PiAgent, work: AgentJob, signal = new AbortController().signal) {
  const events: AgentEvent[] = [];
  for await (const event of agent.run(work, signal)) events.push(event);
  const last = events.at(-1)!;
  assert.ok(last.type === 'finished' && events.filter((e) => e.type === 'finished').length === 1);
  return { last, progress: events.flatMap((e) => (e.type === 'progress' ? [e.text] : [])) };
}
/** What the tool answered to each call. */
const answers = (sent: string[]) =>
  (JSON.parse(sent.at(-1)!) as { role: string; content: { text?: string }[] }[])
    .filter((m) => m.role === 'toolResult')
    .map((m) => m.content[0]!.text!);

test('Pi writes and changes files, uses the tools of the job, and goes on with an earlier session', async (t) => {
  const { agent, sent } = start([
    fauxAssistantMessage(
      [fauxText('Starting.'), fauxToolCall('write_file', { path: 'src/App.tsx', content: 'one two' })],
      { stopReason: 'toolUse' },
    ),
    call('edit_file', { path: 'src/App.tsx', edits: [{ old: 'two', new: '$& three' }] }),
    call('read_file', { path: 'src/App.tsx' }),
    call('list_files', {}),
    call('look', { at: 'the screen' }),
    DONE,
    fauxAssistantMessage('Fixed.'),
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
  const first = await play(agent, work);
  assert.equal(first.last.reason, 'done', JSON.stringify(first.last));
  assert.equal(await readFile(join(work.folder, 'src/App.tsx'), 'utf8'), 'one $& three');
  assert.deepEqual(answers(sent).slice(2), ['one $& three', 'src/App.tsx\nsrc/kit/host.ts', 'Seen']);
  assert.deepEqual(looked, [{ at: 'the screen' }]);
  assert.deepEqual(first.progress, ['Starting.', 'Working on the screen', 'Working on the screen', 'All done.']);
  assert.ok(first.last.costUsd > 0 && first.last.costUsd === work.budget.spentUsd);
  assert.ok(
    sent[0]!.includes(PHOTO.toString('base64')) &&
      sent[0]!.includes('The request.') &&
      sent[0]!.includes('The instructions.'),
  );
  assert.ok(
    sent[0]!.includes(new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })),
    'the model does not know the date by itself',
  );
  assert.match(sent[5]!, /image\/png/, 'pictures from a tool reach the model');
  for (const hidden of ['secret-one', work.folder, homedir(), userInfo().username])
    assert.ok(!sent.join().includes(hidden), 'a request holds something personal');

  const spent = work.budget.spentUsd;
  const again = await play(agent, { ...work, photos: [], request: 'Fix it.', resume: first.last.session });
  assert.equal(again.last.reason, 'done');
  assert.ok(
    sent.at(-1)!.startsWith(sent[5]!.slice(0, -1)),
    'what was sent before never changes, so the cache still helps',
  );
  assert.match(sent.at(-1)!, /Fix it\./);
  assert.ok(
    Math.abs(again.last.costUsd - (work.budget.spentUsd - spent)) < 1e-9,
    'each round reports only its own cost',
  );
});

test("the file tools reach only the app's own files", async (t) => {
  const secret = join(await tempFolder(t), 'secret.txt');
  await writeFile(secret, 'STAND-IN-SECRET');
  const bad = [
    secret,
    '../secret.txt',
    'src/../../secret.txt',
    'src/./App.tsx',
    '/etc/hosts',
    'package.json',
    'src/run.sh',
    '.env',
    'src',
    '',
  ];
  const { agent, sent } = start([
    ...bad.flatMap((path) => [
      call('read_file', { path }),
      call('write_file', { path, content: 'x' }),
      call('edit_file', { path, edits: [{ old: 'S', new: 'x' }] }),
    ]),
    call('write_file', { path: 'src/kit/host.ts', content: 'x' }),
    call('write_file', { path: 'src/photo.png', content: 'x' }),
    call('read_file', { path: 'src/kit/host.ts' }),
    call('read_file', { path: 'src/missing.ts' }),
    DONE,
  ]);
  const work = await job(t, { limits: { turns: 99, costUsd: 1 } });
  assert.equal((await play(agent, work)).last.reason, 'done');
  const said = answers(sent);
  for (const answer of said.slice(0, bad.length * 3)) assert.match(answer, /can't be used/);
  assert.match(said.at(-4)!, /supplied/);
  assert.match(said.at(-3)!, /can't be used/);
  assert.equal(said.at(-2), 'the kit', 'the supplied files can be read');
  assert.match(said.at(-1)!, /no file/);
  assert.ok(!sent.join().includes('STAND-IN-SECRET') && !sent.join().includes(work.folder));
  assert.equal(await readFile(secret, 'utf8'), 'STAND-IN-SECRET');
  assert.equal(await readFile(join(work.folder, 'src/kit/host.ts'), 'utf8'), 'the kit');
});

test('an edit that fits nowhere or twice changes nothing and says so', async (t) => {
  const { agent, sent } = start([
    call('write_file', { path: 'src/App.tsx', content: 'a b b' }),
    call('edit_file', {
      path: 'src/App.tsx',
      edits: [
        { old: 'a', new: 'z' },
        { old: 'b', new: 'c' },
        { old: 'q', new: 'c' },
      ],
    }),
    DONE,
  ]);
  const work = await job(t);
  await play(agent, work);
  assert.match(answers(sent)[1]!, /Edit 2.* 2 times[\s\S]*Edit 3.* 0 times/);
  assert.equal(await readFile(join(work.folder, 'src/App.tsx'), 'utf8'), 'a b b');
});

test("a name the computer can't save is answered without naming folders", async (t) => {
  const { agent, sent } = start([
    call('write_file', { path: 'src/a.ts', content: 'x' }),
    call('write_file', { path: 'src/a.ts/b.ts', content: 'x' }),
    call('write_file', { path: `src/${'a'.repeat(300)}.ts`, content: 'x' }),
    call('read_file', { path: 'src/a.ts/b.ts' }),
    DONE,
  ]);
  const work = await job(t);
  assert.equal((await play(agent, work)).last.reason, 'done');
  assert.deepEqual(answers(sent).slice(1), Array(3).fill('This file could not be used. Try another name.'));
  assert.ok(!sent.join().includes(work.folder));
});

test('the person hears about each file while a long reply is still being written', async (t) => {
  const { agent } = start([
    fauxAssistantMessage(
      ['src/look.css', 'src/App.tsx'].map((path) => fauxToolCall('write_file', { path, content: 'x'.repeat(4000) })),
      { stopReason: 'toolUse' },
    ),
    DONE,
  ]);
  const work = await job(t);
  const seen: [string, boolean][] = [];
  for await (const event of agent.run(work, new AbortController().signal)) {
    if (event.type === 'progress') seen.push([event.text, existsSync(join(work.folder, 'src/look.css'))]);
  }
  assert.deepEqual(
    seen.map(([text]) => text),
    ['Working on how it looks', 'Working on the screen', 'All done.'],
    'each file once',
  );
  assert.equal(seen[0]![1], false, 'before anything is saved');
});

test('every limit and a stop end the run with the right reason', async (t) => {
  const many = () => Array.from({ length: 9 }, (_, i) => call('write_file', { path: `src/f${i}.ts`, content: 'x' }));
  const turns = start(many());
  assert.equal((await play(turns.agent, await job(t, { limits: { turns: 2, costUsd: 1 } }))).last.reason, 'turns');
  assert.equal(turns.sent.length, 2);
  const budget = start(many());
  assert.equal((await play(budget.agent, await job(t, { budget: new Budget(0.01) }))).last.reason, 'cost');
  assert.equal(budget.sent.length, 0, 'a request that could pass the limit is never sent');
  // Enough for shorter replies only. They may go out, and all of them together stay within the limit.
  const little = new Budget(0.05);
  const short = start(many());
  assert.equal((await play(short.agent, await job(t, { budget: little }))).last.reason, 'cost');
  assert.ok(short.sent.length > 0, 'shorter replies go on');
  assert.ok(
    little.spentUsd > 0 && little.spentUsd <= little.limitUsd,
    `spent ${little.spentUsd} of ${little.limitUsd}`,
  );
  assert.equal(
    (await play(start(many()).agent, await job(t, { limits: { turns: 20, costUsd: 0.000001 } }))).last.reason,
    'cost',
  );

  const stop = new AbortController();
  const stopped = start([call('look', {}), DONE]);
  const work = await job(t, {
    tools: [
      {
        name: 'look',
        description: 'Looks.',
        input: z.strictObject({}),
        run: async () => {
          stop.abort();
          return { text: 'Seen' };
        },
      },
    ],
  });
  assert.equal((await play(stopped.agent, work, stop.signal)).last.reason, 'stopped');
  assert.equal(stopped.sent.length, 1);
  assert.equal((await play(stopped.agent, work, AbortSignal.abort())).last.reason, 'stopped');
});

test('a dropped reply is asked for again, and a cut off one goes on', async (t) => {
  const broken = fauxAssistantMessage([fauxText('Half')], { stopReason: 'error', errorMessage: 'socket closed' });
  const once = start([call('write_file', { path: 'src/App.tsx', content: 'x' }), broken, DONE]);
  assert.equal((await play(once.agent, await job(t))).last.reason, 'done');
  assert.equal(once.sent[2], once.sent[1], 'the broken reply is left out');

  const always = start(Array(9).fill(broken));
  const { last } = await play(always.agent, await job(t));
  assert.deepEqual([last.reason, last.detail], ['error', 'The AI service did not answer as it should']);
  assert.equal(always.sent.length, 3);

  const long = start([fauxAssistantMessage([fauxText('Thinking about it')], { stopReason: 'length' }), DONE]);
  assert.equal((await play(long.agent, await job(t))).last.reason, 'done');
  assert.match(long.sent[1]!, /cut off/);

  const refusal: AssistantMessage = {
    ...fauxAssistantMessage('', { stopReason: 'error', errorMessage: 'no' }),
    rawStopReason: 'refusal',
  };
  const declined = start([refusal, DONE]);
  assert.equal((await play(declined.agent, await job(t))).last.detail, 'It declined to go on');
  assert.equal(declined.sent.length, 1);
});

test('a service that is too busy is waited for longer than a reply that broke off, and not for ever', async (t) => {
  const body = '{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}';
  let busy = 0,
    asked = 0;
  t.mock.method(globalThis, 'fetch', async () =>
    asked++ < busy
      ? new Response(body, { status: 529, headers: { 'content-type': 'application/json' } })
      : new Response(SERVICES['anthropic/claude-opus-5-6'].reply(1), {
          headers: { 'content-type': 'text/event-stream' },
        }),
  );
  const run = async (turnedAway: number) => {
    busy = turnedAway;
    asked = 0;
    const budget = new Budget(5),
      agent = new PiAgent(new Ai(new Map([['anthropic', 'k']])), [1]);
    return { ...(await play(agent, await job(t, { model: 'anthropic/claude-opus-5-6', budget }))), budget };
  };
  // Each time, the service's own package asks three times.
  const late = await run(5);
  assert.equal(late.last.reason, 'done');
  assert.ok(late.budget.spentUsd < 0.01, 'being turned away costs nothing');
  assert.equal((await run(99)).last.reason, 'error');
  assert.equal(asked, 6);
});

test('a refused key or an empty account ends the run at once', async (t) => {
  const answer = { status: 401, body: '{"type":"error","error":{"type":"authentication_error","message":"no"}}' };
  const fetch = t.mock.method(
    globalThis,
    'fetch',
    async () => new Response(answer.body, { status: answer.status, headers: { 'content-type': 'application/json' } }),
  );
  const run = async () =>
    (
      await play(
        new PiAgent(new Ai(new Map([['anthropic', 'k']]))),
        await job(t, { model: 'anthropic/claude-opus-5-6', budget: new Budget(5) }),
      )
    ).last.detail;
  assert.equal(await run(), 'The AI key was refused');
  Object.assign(answer, {
    status: 400,
    body: '{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the API."}}',
  });
  assert.equal(await run(), 'The AI account is out of credit');
  assert.equal(fetch.mock.callCount(), 2);
});

/** The same steps in the words of each service, so that everything but the real model is tested. */
const SERVICES = {
  'anthropic/claude-opus-5-6': {
    host: 'api.anthropic.com',
    reply: (n: number, step?: Step) =>
      sse([
        [
          'message_start',
          {
            message: {
              id: `m${n}`,
              type: 'message',
              role: 'assistant',
              model: 'claude-opus-5-6',
              content: [],
              stop_reason: null,
              usage: { input_tokens: 100, output_tokens: 1 },
            },
          },
        ],
        [
          'content_block_start',
          {
            index: 0,
            content_block: step
              ? { type: 'tool_use', id: `t${n}`, name: step.name, input: {} }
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
        ['message_delta', { delta: { stop_reason: step ? 'tool_use' : 'end_turn' }, usage: { output_tokens: 20 } }],
        ['message_stop', {}],
      ]),
  },
  'openai/gpt-6-sol': {
    host: 'api.openai.com',
    reply: (n: number, step?: Step) => {
      const item = step
        ? {
            type: 'function_call',
            id: `fc_${n}`,
            call_id: `call_${n}`,
            name: step.name,
            arguments: JSON.stringify(step.input),
            status: 'completed',
          }
        : {
            type: 'message',
            id: `msg_${n}`,
            role: 'assistant',
            status: 'completed',
            content: [{ type: 'output_text', text: 'All done.', annotations: [] }],
          };
      return sse([
        ['response.created', { response: { id: `r${n}`, status: 'in_progress' } }],
        [
          'response.output_item.added',
          { output_index: 0, item: step ? { ...item, arguments: '' } : { ...item, content: [] } },
        ],
        ...(step
          ? [
              [
                'response.function_call_arguments.delta',
                { output_index: 0, item_id: item.id, delta: JSON.stringify(step.input) },
              ] as const,
            ]
          : []),
        ['response.output_item.done', { output_index: 0, item }],
        [
          'response.completed',
          {
            response: {
              id: `r${n}`,
              status: 'completed',
              output: [item],
              usage: {
                input_tokens: 100,
                output_tokens: 20,
                total_tokens: 120,
                input_tokens_details: { cached_tokens: 0 },
                output_tokens_details: { reasoning_tokens: 0 },
              },
            },
          },
        ],
      ]);
    },
  },
  'google/gemini-3.8-flash': {
    host: 'generativelanguage.googleapis.com',
    reply: (_: number, step?: Step) =>
      `data: ${JSON.stringify({
        candidates: [
          {
            index: 0,
            finishReason: 'STOP',
            content: {
              role: 'model',
              parts: [
                step
                  ? { functionCall: { name: step.name, args: step.input }, thoughtSignature: 'c2ln' }
                  : { text: 'All done.' },
              ],
            },
          },
        ],
        usageMetadata: { promptTokenCount: 100, candidatesTokenCount: 20, totalTokenCount: 120 },
      })}\n\n`,
  },
};
type Step = { name: string; input: object };
const sse = (events: (readonly [string, object])[]) =>
  events.map(([type, data]) => `event: ${type}\ndata: ${JSON.stringify({ type, ...data })}\n\n`).join('');

for (const [model, service] of Object.entries(SERVICES)) {
  test(`a whole run works in the message format of ${model.split('/')[0]}`, async (t) => {
    const steps: Step[] = [
      {
        name: 'submit_plan',
        input: { decision: 'build', summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] },
      },
      { name: 'write_file', input: { path: 'src/App.tsx', content: 'made by the agent' } },
      { name: 'edit_file', input: { path: 'src/App.tsx', edits: [{ old: 'made', new: 'changed' }] } },
      { name: 'check_app', input: {} },
    ];
    const bodies: string[] = [];
    t.mock.method(globalThis, 'fetch', async (input: string | URL | Request, init?: RequestInit) => {
      const request = new Request(input, init);
      assert.equal(new URL(request.url).host, service.host);
      bodies.push(await request.text());
      return new Response(service.reply(bodies.length, steps[bodies.length - 1]), {
        headers: { 'content-type': 'text/event-stream' },
      });
    });
    let built = '';
    const report = await runBuilder({
      guard: null,
      request: 'A list',
      agent: new PiAgent(new Ai(new Map([[model.split('/')[0]!, 'sk-k']]))),
      model,
      instructions: 'x',
      start: await template(),
      widget: false,
      checker: {
        async check(source) {
          built = source.get('src/App.tsx')!.toString();
          const { app, manifest } = describeApp(source.get('app.json')!.toString(), {
            id: 'dev.miniapp.made.test',
            versionCode: 1,
          });
          return {
            passed: true,
            problems: [],
            ran: ['rules'],
            shots: [{ name: 'home', png: PHOTO }],
            app: { source, description: app!, manifest: manifest!, web: new Map() },
          };
        },
      },
      accept: async () => {},
    });
    assert.equal(report.outcome, 'ready', report.message + JSON.stringify(report.checks));
    assert.equal(built, 'changed by the agent');
    assert.equal(bodies.length, 5);
    assert.ok(
      bodies[4]!.includes('Look at the screenshots') && bodies[4]!.includes(PHOTO.toString('base64')),
      'the model sees the result and the picture',
    );
    assert.ok(report.estimatedCostUsd > 0 && report.estimatedCostUsd < 0.05);
    assert.match(
      bodies[0]!,
      /"(max_tokens|max_output_tokens|maxOutputTokens)":32000/,
      'a real first reply with every file did not fit in 16,000',
    );
  });
}

test('a whole run makes an app with Pi that passes every real check', async () => {
  const files = await prepared('books');
  const app = start([
    call('submit_plan', { decision: 'build', summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] }),
    fauxAssistantMessage(
      Object.entries(files)
        .filter(([path]) => /\.(tsx?|css|json)$/.test(path))
        .map(([path, text]) => fauxToolCall('write_file', { path, content: text.toString() })),
      { stopReason: 'toolUse' },
    ),
    call('edit_file', { path: 'src/App.tsx', edits: [{ old: '<Page', new: '<Page data-broken={missing}' }] }),
    call('check_app', {}),
    call('edit_file', { path: 'src/App.tsx', edits: [{ old: ' data-broken={missing}', new: '' }] }),
    call('check_app', {}),
    DONE,
    // Then its widget, which this model wrote already.
    call('choose_world', ideasFor(files)),
    DONE,
  ]);
  const accepted: string[] = [];
  const report = await runBuilder({
    guard: null,
    request: 'A list of books',
    agent: app.agent,
    model: 'one/m',
    instructions: 'x',
    start: await template(),
    checker: new AppChecker({ identity: { id: 'dev.miniapp.made.test', versionCode: 1 } }),
    accept: async (made) => void accepted.push(...made.source.keys()),
  });
  assert.equal(report.outcome, 'ready', report.message + JSON.stringify(report.checks));
  assert.deepEqual(
    report.checks.map((c) => c.passed),
    [false, true, true, true],
    'the mistake was found, fixed and checked again, and then the widget was',
  );
  assert.ok(accepted.includes('src/books.ts'));
});
