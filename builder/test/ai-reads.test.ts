// What the AI reads, byte for byte. A changed word changes the apps, and only a paid comparison would show how. So a
// hash that moves here is a decision and no accident: change it only together with the text, and say why.
//
// To see the texts themselves, name an empty folder: AI_READS=/tmp/reads node --test test/ai-reads.test.ts
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { z } from 'zod';
import type { FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { fileTools } from '../src/agent/files.ts';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import type { AgentJob, HostTool } from '../src/agent/types.ts';
import { Ai } from '../src/ai/ai.ts';
import type { drawScreens } from '../src/browser/pictures.ts';
import type { Checked, Checker } from '../src/check/result.ts';
import { designApp } from '../src/mockup/design.ts';
import { instructions } from '../src/app/kit.ts';
import { MockupChat } from '../src/mockup/chat.ts';
import { designerRules } from '../src/mockup/looks.ts';
import type { Plan } from '../src/app/plan.ts';
import { requestText } from '../src/build/request.ts';
import type { RunOptions } from '../src/build/options.ts';
import { runBuilder } from '../src/build/run.ts';
import { AiGuard } from '../src/safety/guard.ts';
import { appParts, planParts, wordsParts } from '../src/safety/material.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { HASHES } from './ai-reads.ts';
import { call, PNG, standIn } from './fixtures.ts';
import { OWN_WIDGET, OWN_WORLD, forWidget, tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());

const AGREED: Plan = {
  decision: 'build',
  summary: 'A list.',
  assumptions: ['One list'],
  statements: [
    'You can add a thing to the list',
    'You can take a thing off the list',
    'It cannot remind you of anything',
  ],
};
const HAND_IN = {
  saves: 'One thing with its name.',
  edges: ['Nothing saved yet: the screen says so.'],
  untestable: [{ statement: 3, why: 'It says what the app cannot do.' }],
};
const SCENARIOS = JSON.stringify({
  scenarios: AGREED.statements
    .slice(0, 2)
    .map((name) => ({ name, data: 'empty', steps: [{ do: 'expectText', text: name.slice(0, 5) }] })),
});
const DRAWING = { 'src/Drawing.tsx': 'export const Jar = () => <p />;' };

/** Passes when App.tsx says "good" and the widget doesn't say "bad". */
const checker: Checker = {
  tests: async () => [],
  async check(source, _signal, step): Promise<Checked> {
    const shots = [{ name: 'First screen, light', png: PNG }];
    if (!source.get('src/App.tsx')!.includes('good'))
      return { passed: false, problems: [{ group: 'types', message: 'Broken.' }], ran: ['rules', 'types'], shots: [] };
    if (source.get('src/Widget.tsx')?.includes('bad'))
      return {
        passed: false,
        problems: [{ group: 'widget', message: 'It is empty.' }],
        ran: ['rules', 'widget'],
        shots: [],
      };
    const app = {
      source,
      web: new Map([['index.html', Buffer.from('built')]]),
      manifest: {} as never,
      description: {} as never,
    };
    if (step !== 'proof' && !source.has('listing.json'))
      return {
        passed: false,
        problems: [{ group: 'listing', message: 'There is no listing.json.' }],
        ran: ['rules', 'listing'],
        shots,
        app,
      };
    return { passed: true, problems: [], ran: ['rules'], shots, app };
  },
};

const toolText = (tools: Pick<HostTool, 'name' | 'description' | 'input'>[]) =>
  JSON.stringify(
    tools.map(({ name, description, input }) => ({ name, description, input: z.toJSONSchema(input) })),
    null,
    1,
  );
/** Everything one agent was asked, in the order it heard it. */
const jobText = ({ request, photos, limits, maxReply, resume }: AgentJob) =>
  JSON.stringify({ request, photos: photos.length, limits, maxReply, resume }, null, 1);

const found: Record<string, string> = {};
async function read(name: string, text: string) {
  found[name] = createHash('sha256').update(text).digest('hex').slice(0, 16);
  if (!process.env.AI_READS) return;
  await mkdir(process.env.AI_READS, { recursive: true });
  await writeFile(join(process.env.AI_READS, `${name}.txt`), text);
}

/** Builds with a prepared agent, and notes what it read: instructions, tools, each request, and each tool's answer. */
async function build(
  t: TestContext,
  name: string,
  rounds: Round[] | ((job: AgentJob) => Round),
  options: Partial<RunOptions>,
) {
  const agent = new ScriptedAgent(rounds);
  const report = await runBuilder({
    guard: null,
    request: 'Make a list',
    agent,
    model: 'test',
    instructions: await instructions('AGENT.md'),
    start: await template(),
    checker,
    ownWidget: true,
    worlds: ['a jar of buttons'],
    keepIn: join(await tempFolder(t), 'kept'),
    accept: async () => {},
    ...options,
  });
  await read(`${name}: instructions`, agent.jobs[0]!.instructions);
  assert.ok(
    agent.jobs.every((job) => job.instructions === agent.jobs[0]!.instructions),
    'they never change during a build',
  );
  await read(`${name}: tools`, toolText(agent.jobs[0]!.tools));
  await read(`${name}: requests`, agent.jobs.map(jobText).join('\n\n'));
  return { report, agent };
}

test('a new app, whose tests come first', async (t) => {
  const answers: string[] = [];
  const ask = async (h: Hands, tool: string, input?: unknown) => {
    answers.push(`${tool}: ${(await h.call(tool, input)).text}`);
  };
  const may = (h: Hands, path: string) => {
    answers.push(`may write ${path}: ${h.job.mayWrite!(path)}`);
  };
  let rounds = 0,
    widgets = 0;
  const { report } = await build(
    t,
    'new app',
    (job) => ({
      costUsd: 0.1,
      async act(h) {
        if (forWidget(job))
          return h.write({
            ...DRAWING,
            'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
            'src/Widget.tsx': "import { Jar } from './Drawing';\nbad <Jar />",
            'listing.json': '{}',
          });
        if (/final check found/.test(job.request) && rounds >= 3) {
          if (widgets++) await h.write({ 'src/Widget.tsx': "import { Jar } from './Drawing';\n<Jar />" });
          return;
        }
        rounds++;
        if (rounds === 1) {
          may(h, 'src/App.tsx');
          await ask(h, 'check_app');
          await ask(h, 'hand_in_tests', HAND_IN);
          await h.write({ 'app.json': '{"name":"List"}', 'scenario.json': SCENARIOS });
          await ask(h, 'hand_in_tests', { ...HAND_IN, untestable: [] });
          await ask(h, 'hand_in_tests', HAND_IN);
          await ask(h, 'hand_in_tests', HAND_IN);
          for (const path of ['src/App.tsx', 'scenario.json', 'listing.json']) may(h, path);
          await ask(h, 'correct_test', {
            file: 'scenario.json',
            because: 'mistake',
            why: 'The word in the test was never agreed to.',
            edits: [{ old: 'nowhere', new: 'x' }],
          });
          await ask(h, 'correct_test', {
            file: 'app.json',
            because: 'name',
            why: 'The other name is better for the person.',
            edits: [{ old: 'List', new: 'My list' }],
          });
          await h.write({ 'src/App.tsx': 'half', 'app.json': '{}' });
          await ask(h, 'check_app');
          await ask(h, 'check_app');
        } else if (rounds === 2) await h.write({ 'src/App.tsx': 'half again' });
        else {
          await h.write({ 'src/App.tsx': 'good' });
          await ask(h, 'check_app');
          await ask(h, 'check_app');
        }
      },
    }),
    { plan: AGREED, testsFirst: true, limits: { repairs: 3 } },
  );
  assert.equal(report.outcome, 'ready');
  assert.deepEqual([report.withoutWidget, report.unlisted], [undefined, undefined]);
  await read('new app: answers', answers.join('\n\n'));
});

test('a new app that goes on from a try that broke off', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  const { report } = await build(
    t,
    'broken off',
    [
      {
        reason: 'error',
        async act(h) {
          await h.write({ 'app.json': '{"name":"List"}', 'scenario.json': SCENARIOS });
          await h.call('hand_in_tests', HAND_IN);
        },
      },
    ],
    { plan: AGREED, testsFirst: true, keepIn },
  );
  const start = withFiles(await template(), { 'app.json': '{"name":"List"}', 'scenario.json': SCENARIOS });
  const finishes = (job: AgentJob): Round => ({
    act: (h) =>
      h.write(
        forWidget(job)
          ? { 'src/Widget.tsx': "import { Jar } from './Drawing';\n<Jar />", 'listing.json': '{}' }
          : { ...DRAWING, 'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />" },
      ),
  });
  assert.equal(
    (
      await build(t, 'gone on with', finishes, {
        plan: AGREED,
        testsFirst: true,
        start,
        technical: report.technical!,
        finished: 'part',
      })
    ).report.outcome,
    'ready',
  );
  const whole = withFiles(start, {
    ...DRAWING,
    'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
    'listing.json': '{}',
  });
  assert.equal(
    (
      await build(t, 'only the widget is left', finishes, {
        plan: AGREED,
        testsFirst: true,
        start: whole,
        technical: report.technical!,
        finished: 'app',
      })
    ).report.outcome,
    'ready',
  );
});

test('a change to an app, with a widget of either kind', async (t) => {
  const app = withFiles(await template(), { 'src/App.tsx': 'good', 'listing.json': '{}' });
  const changes: Round = { act: (h) => h.write({ 'src/App.tsx': 'good and new' }) };
  const drawn = withFiles(app, {
    ...DRAWING,
    'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
    'src/Widget.tsx': "import { Jar } from './Drawing';\n<Jar />",
  });
  await build(t, 'change, its own picture', [changes], {
    plan: AGREED,
    start: drawn,
    hasEarlier: true,
    testsFirst: true,
  });
  await build(t, 'change, a world of its own', [changes], {
    plan: AGREED,
    start: withFiles(app, OWN_WIDGET),
    hasEarlier: true,
  });
  const answers: string[] = [];
  await build(
    t,
    'without a plan',
    (job) => ({
      async act(h) {
        for (const [tool, input] of forWidget(job)
          ? ([
              ['choose_world', OWN_WORLD],
              ['open_worlds', { names: ['a departure board'] }],
            ] as const)
          : ([
              ['check_app', {}],
              ['submit_plan', { ...AGREED, uses: undefined }],
              ['submit_plan', AGREED],
            ] as const))
          answers.push(`${tool}: ${(await h.call(tool, input)).text}`);
        await h.write(forWidget(job) ? OWN_WIDGET : { 'src/App.tsx': 'good and new' });
      },
    }),
    { start: app, ownWidget: false },
  );
  await read('without a plan: answers', answers.join('\n\n'));
});

test('the request of a build, and the tools for files', async (t) => {
  const said = [
      { text: 'A list of things', photos: ['f_1'] },
      { text: 'With colors', photos: [] },
    ],
    layout = { name: 'One', description: 'Plain.', html: '<p>List</p>', css: 'p{}' };
  await read(
    'request: new',
    requestText(
      { said, plan: { ...AGREED, uses: { blocks: [{ name: 'weather', operations: ['forecast'] }] } }, layout },
      false,
    ),
  );
  await read(
    'request: change',
    requestText({ said: said.slice(1), plan: AGREED, left: ['the colors'], agreed: 'A list without alarms.' }, true),
  );
  await read(
    'request: after a failed check',
    requestText({ said, plan: AGREED, attempt: 1, fix: { choice: 'Try again', problems: ['[types] Broken.'] } }, false),
  );
  await read(
    'request: broken off',
    requestText({ said, plan: AGREED, attempt: 1, fix: { choice: '', problems: ['[types] Broken.'] } }, false),
  );
  await read('file tools', toolText(fileTools(await tempFolder(t), undefined)));
});

test('the planner without a design conversation', async () => {
  const agent = new ScriptedAgent([]);
  await designApp({ request: 'Make a list', agent, model: 'test', instructions: await instructions('PLAN.md') });
  await read(
    'plan and layouts',
    `${agent.jobs[0]!.instructions}\n\n${toolText(agent.jobs[0]!.tools)}\n\n${jobText(agent.jobs[0]!)}`,
  );
});

test('the designer and the safety check', async () => {
  await read('designer: rules', await designerRules());
  // The day it is, the numbers of the calls and the marks around material are the only things that differ from run to run.
  const steady = (text: string) =>
    text
      .replace(/Today is [^.]+\./g, 'Today is a day.')
      .replace(/material-[0-9a-f]{16}/g, 'material')
      .replace(/"(id|toolCallId)": "(?:tool|faux|call)[^"]*"/g, '"$1"');
  const heard: string[] = [];
  const hears =
    (answer: ReturnType<typeof call>): FauxResponseStep =>
    ({ messages }) => {
      heard.push(
        steady(
          JSON.stringify(
            messages.map((m) => ({ role: m.role, content: (m as { content?: unknown }).content })),
            null,
            1,
          ),
        ),
      );
      return answer;
    };
  const faux = standIn();
  const screens = [
    {
      id: 'list',
      title: 'List',
      html: '<main class="page"><h1 id="title">My list</h1><button id="add">Add</button></main>',
    },
  ];
  const learned = [
    { about: 'for', text: 'A list.' },
    { about: 'keeps', text: 'Things.', guess: true },
  ];
  faux.setResponses(
    [
      call('ask', { question: 'What goes on it?', options: [{ label: 'Food' }, { label: 'Tools' }], learned }),
      call('find_similar', {
        purpose: 'Remember what to buy',
        action: 'Add one thing to the list',
        keeps: 'One entry for each thing',
      }),
      call('show_mockups', {
        say: 'Here it is.',
        mockups: [{ name: 'One', design: 'A shelf.', css: '', screens, description: 'Plain.' }],
        learned,
      }),
      call('change_mockup', {
        from: 'v1',
        say: 'Now it says Our list.',
        parts: [{ screen: 'list', part: 'title', do: 'replace', html: '<h1 id="title">Our list</h1>' }],
        description: 'Our list.',
      }),
      call('propose_build', {
        say: 'Good to go?',
        learned: ['moment', 'does', 'feel'].map((about) => ({ about, text: 'As it is.', guess: true })),
        app: { summary: 'A list.', statements: AGREED.statements, assumptions: ['One list.'] },
      }),
    ].map(hears),
  );
  const ai = new Ai(new Map([['one', 'stand-in']]), [faux.provider]);
  const draw: typeof drawScreens = async (drawn) => ({
    pictures: drawn.map(() => PNG),
    sharp: drawn.map(() => PNG),
    parts: drawn.map(() => []),
    seen: drawn.map((screen) => screen.html),
    problems: [],
    flaws: [],
  });
  const chat = new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', draw, similar: async () => [] });
  const { tools } = (
    chat as unknown as { agent: { state: { tools: { name: string; description: string; parameters: unknown }[] } } }
  ).agent.state;
  await read(
    'designer: tools',
    JSON.stringify(
      tools.map(({ name, description, parameters }) => ({ name, description, parameters })),
      null,
      1,
    ),
  );
  const outcomes: string[] = [];
  for (const said of [
    { text: 'I want a list' },
    { text: 'Food' },
    { text: 'Call it Our list', on: { screen: 'list', part: 'title' } },
    { text: 'I like it', ready: true },
  ])
    outcomes.push((await chat.say(said)).outcome);
  assert.deepEqual(outcomes, ['asked', 'shown', 'shown', 'ready']);
  await read('designer: requests', heard.at(-1)!);

  heard.length = 0;
  const looks = standIn('two');
  const fine = hears(call('answer', { why: 'Fine.', harm: 'none', danger: false }));
  looks.setResponses([fine, fine, fine]);
  const guard = new AiGuard(new Ai(new Map([['two', 'stand-in']]), [looks.provider]), 'two/m');
  await guard.look('words', wordsParts([], 'A list'));
  await guard.look('plan', planParts('Make a list'));
  await guard.look(
    'app',
    appParts({
      request: 'Make a list',
      source: withFiles(new Map(), { 'app.json': '{}', 'src/App.tsx': 'good' }),
      shots: [],
    }),
  );
  await read('safety check', heard.join('\n'));
});

test('none of it has changed', () => {
  assert.deepEqual(found, HASHES);
});
