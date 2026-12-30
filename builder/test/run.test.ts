import './everything.ts';
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { mkdir, readdir, readFile, symlink, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { after, test } from 'node:test';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import type { CodingAgent } from '../src/agent/types.ts';
import type { Checked, Checker } from '../src/check/result.ts';
import { explain, failedPart, fixing, tried } from '../src/build/explain.ts';
import { readCheckpoint } from '../src/build/checkpoint.ts';
import type { RunOptions } from '../src/build/options.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import type { Source } from '../src/app/source.ts';
import { tempFolder, template, withFiles, ownWidget } from './helpers.ts';

after(() => closeSandbox());
const PLAN = { decision: 'build', summary: 'A list.', assumptions: ['One list'], statements: ['a', 'b', 'c'] };
const pass = (source: Source): Checked => ({
  passed: true,
  problems: [],
  ran: ['rules'],
  shots: [{ name: 'home', png: new Uint8Array([1]) }],
  app: {
    source,
    web: new Map([['index.html', Buffer.from('built')]]),
    manifest: {} as never,
    description: {} as never,
  },
});
const fail: Checked = {
  passed: false,
  problems: [{ group: 'types', message: 'Broken.' }],
  ran: ['rules', 'types'],
  shots: [],
};
/** Passes only when App.tsx says "good". */
const checker: Checker = {
  check: async (source) => (source.get('src/App.tsx')!.includes('good') ? pass(source) : fail),
};

async function go(rounds: Round[], options: Partial<RunOptions> = {}) {
  const accepted: Source[] = [];
  const agent = new ScriptedAgent(rounds);
  const progress: string[] = [];
  const report = await runBuilder({
    guard: null,
    request: 'Make a list',
    agent,
    model: 'test',
    instructions: 'Be good',
    start: await template(),
    checker,
    widget: false,
    accept: async (app) => {
      accepted.push(app.source);
    },
    onProgress: (text) => progress.push(text),
    ...options,
  });
  return { report, accepted, agent, progress };
}
const good = async (h: Hands) => {
  await h.call('submit_plan', PLAN);
  await h.write({ 'src/App.tsx': 'good' });
};

test('a good run is accepted with exactly the files that were checked', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  let folder = '';
  const { report, accepted, progress } = await go(
    [
      {
        costUsd: 1.25,
        async act(h) {
          folder = h.job.folder;
          await good(h);
          const reply = await h.call('check_app');
          assert.ok(!reply.isError);
          assert.equal(reply.images?.length, 1);
        },
      },
    ],
    { keepIn },
  );
  assert.equal(report.outcome, 'ready');
  assert.equal(accepted.length, 1);
  assert.equal(accepted[0]!.get('src/App.tsx')!.toString(), 'good');
  assert.equal(report.estimatedCostUsd, 1.25);
  assert.deepEqual(
    report.checks.map((c) => c.final),
    [false, true],
  );
  assert.match(report.files!.source['src/App.tsx']!, /^[0-9a-f]{64}$/);
  assert.ok(progress.includes('Assuming: One list'));
  assert.deepEqual(JSON.parse(await readFile(join(keepIn, 'report.json'), 'utf8')), report);
  assert.ok(existsSync(join(keepIn, 'work/src/App.tsx')));
  assert.ok(!existsSync(folder), 'the run folder is removed');
  assert.ok(!folder.startsWith(process.env.HOME!), 'the agent never sees the user name');
});

test('an agent that only claims success gets nothing accepted', async () => {
  const { report, accepted, agent } = await go([
    {
      async act(h) {
        await h.call('submit_plan', PLAN);
        await h.write({ 'src/App.tsx': 'not what was asked for' });
      },
    },
  ]);
  assert.equal(report.outcome, 'checks-failed');
  assert.equal(report.message, "I couldn't finish building it. Nothing was installed.");
  assert.deepEqual(report.decision!.fixes, ['Try again', 'Make a simpler version']);
  assert.deepEqual(report.checks.at(-1)!.problems, ['[types] Broken.'], 'the detail stays in the report');
  assert.equal(accepted.length, 0);
  assert.equal(agent.jobs.length, 3, 'the first try and two repairs');
  assert.match(agent.jobs[1]!.request, /\[types\] Broken/);
  assert.equal(agent.jobs[1]!.resume, 'scripted');
});

test('a repair after the final check can still succeed, and costs add up', async () => {
  const { report, agent } = await go([
    {
      costUsd: 1,
      async act(h) {
        await h.call('submit_plan', PLAN);
      },
    },
    {
      costUsd: 0.5,
      async act(h) {
        await h.write({ 'src/App.tsx': 'good' });
      },
    },
  ]);
  assert.equal(report.outcome, 'ready');
  assert.equal(report.estimatedCostUsd, 1.5);
  assert.equal(agent.jobs[0]!.limits.costUsd, 4.5);
  assert.equal(agent.jobs[1]!.limits.costUsd, 3.5);
});

test('nothing can be checked before a plan, and a plan is accepted once', async () => {
  await go([
    {
      async act(h) {
        assert.match((await h.call('check_app')).text, /submit_plan first/);
        assert.ok((await h.call('submit_plan', { ...PLAN, statements: ['only one'] })).isError);
        assert.ok((await h.call('submit_plan', { ...PLAN, extra: 1 })).isError);
        await good(h);
        assert.ok((await h.call('submit_plan', PLAN)).isError);
      },
    },
  ]);
});

for (const [decision, outcome] of [
  ['decline', 'declined'],
  ['offer_alternative', 'not-possible'],
] as const) {
  test(`"${decision}" stops before any code is checked`, async () => {
    const { report, accepted } = await go([
      {
        async act(h) {
          await h.call('submit_plan', {
            decision,
            summary: 'A typed version.',
            assumptions: [],
            statements: [],
            reason: "Mini-apps can't use the camera yet.",
          });
          await new Promise(() => {}); // An agent that ignores the instruction to stop.
        },
      },
    ]);
    assert.equal(report.outcome, outcome);
    assert.match(report.message, /can't use the camera/);
    assert.equal(accepted.length + report.checks.length, 0);
  });
}

// What an app may use is what a person agreed to. The builder's own words in the same run never count.
const SLEEP = { capability: 'block', name: 'health', operations: ['sleep'], days: 30, reason: 'Shows your nights.' };
const WEB = { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'Reads your list.' };
const WEATHER = { capability: 'block', name: 'weather', operations: ['forecast'], reason: 'Shows tomorrow.' };
const asking = (...access: object[]) => ({
  'app.json': JSON.stringify({
    name: 'New app',
    ...(access.length ? { access } : {}),
    dataTypes: [],
    tools: [],
    examples: {},
  }),
});
const APPROVED = {
  ...PLAN,
  uses: { blocks: [{ name: 'health', operations: ['sleep'], days: 30 }] },
} as RunOptions['plan'];
/** Runs once without repairs, with an app that asks for `access`. */
const asks = async (access: object[], options: Partial<RunOptions>) => {
  const { report, accepted } = await go(
    [
      {
        async act(h) {
          if (!options.plan) await h.call('submit_plan', PLAN);
          await h.write({ 'src/App.tsx': 'good', ...asking(...access) });
        },
      },
    ],
    { ...options, limits: { repairs: 0 } },
  );
  assert.equal(accepted.length, report.outcome === 'ready' ? 1 : 0);
  return { outcome: report.outcome, problems: report.checks.at(-1)!.problems.join('\n'), plan: report.plan };
};

test('with a plan the person approved, the app asks for exactly what that plan names', async () => {
  const start = withFiles(await template(), asking(WEB)); // The plan counts, and not what the app had before.
  assert.equal((await asks([SLEEP], { plan: APPROVED, start })).outcome, 'ready');
  assert.match(
    (await asks([SLEEP, WEB], { plan: APPROVED, start })).problems,
    /asks for https:\/\/api\.example\.org\/v1\//,
  );
  assert.match((await asks([], { plan: APPROVED, start })).problems, /agreed that the app uses your sleep/);
  assert.equal(
    (await asks([WEB], { plan: PLAN as RunOptions['plan'], start })).outcome,
    'checks-failed',
    'a plan that names nothing means nothing',
  );
});

test('an app that is changed without a new plan keeps exactly what it had', async () => {
  const start = withFiles(await template(), asking(SLEEP, WEATHER));
  const same = await asks([SLEEP, WEATHER], { start });
  assert.equal(same.outcome, 'ready');
  assert.deepEqual(
    same.plan!.uses,
    {
      blocks: [
        { name: 'health', operations: ['sleep'], days: 30 },
        { name: 'weather', operations: ['forecast'] },
      ],
    },
    'the plan the person sees names it',
  );
  assert.match((await asks([SLEEP, WEATHER, WEB], { start })).problems, /asks for https:/);
  assert.match((await asks([SLEEP], { start })).problems, /agreed that the app uses Weather/);
  assert.match((await asks([{ ...SLEEP, days: 7 }, WEATHER], { start })).problems, /7 days/);
  assert.match(
    (await asks([SLEEP, { ...WEATHER, operations: ['forecast', 'past_days'] }], { start })).problems,
    /weather\.past_days/,
    'also when a person would read the same words',
  );
  // When the start is a failed try, the caller says what was agreed, and what the try asked for doesn't count.
  assert.equal((await asks([SLEEP, WEATHER], { start, uses: {} })).outcome, 'checks-failed');
  assert.equal((await asks([], { start, uses: {} })).outcome, 'ready');
});

test('a new app without an approved plan may use no block and no web address', async () => {
  assert.equal((await asks([], {})).outcome, 'ready');
  assert.match((await asks([SLEEP], {})).problems, /names nothing of the kind/);
  assert.match((await asks([WEB], {})).problems, /names nothing of the kind/);
});

test("the builder's own plan can't add anything to what the app may use", async () => {
  const wider = { addresses: ['https://api.example.org/v1/'] };
  const { report, accepted } = await go(
    [
      {
        async act(h) {
          const refused = await h.call('submit_plan', { ...PLAN, uses: wider });
          assert.ok(refused.isError && /can't say what the app uses/.test(refused.text), refused.text);
          assert.match((await h.call('check_app')).text, /submit_plan first/);
          assert.match((await h.call('submit_plan', PLAN)).text, /no block and no web address/);
          await h.write({ 'src/App.tsx': 'good', ...asking(WEB) });
        },
      },
    ],
    { limits: { repairs: 0 } },
  );
  assert.equal(report.outcome, 'checks-failed');
  assert.equal(accepted.length, 0);
  assert.equal(report.plan!.uses, undefined);

  const other = await go(
    [
      {
        async act(h) {
          const instead = { reason: "It can't.", summary: 'Only a list.', statements: ['a', 'b', 'c'] };
          const refused = await h.call('not_possible', { ...instead, uses: wider });
          assert.ok(refused.isError && /can't say what the app uses/.test(refused.text), refused.text);
          await h.call('not_possible', instead);
        },
      },
    ],
    { plan: APPROVED },
  );
  assert.equal(other.report.outcome, 'not-possible');
  assert.deepEqual(other.report.plan!.uses, APPROVED!.uses, 'what is offered instead uses what was agreed');
});

test('every limit stops the run with nothing accepted', async () => {
  const cases: [string, Round, Partial<RunOptions>, RegExp][] = [
    [
      'time',
      {
        async act(h) {
          await good(h);
          await new Promise(() => {});
        },
      },
      { limits: { timeMs: 100 } },
      /limit/,
    ],
    [
      'cost',
      { act: good, reason: 'cost', costUsd: 4.6 },
      {},
      /next step could have passed the limit of \$5\.00\. \$4\.60 was spent/,
    ],
    [
      'cost passed by the last reply',
      { act: good, costUsd: 5.2 },
      {},
      /it passed the limit of \$5\.00\. \$5\.20 was spent/,
    ],
    ['turns', { act: good, reason: 'turns' }, {}, /too many steps/],
  ];
  for (const [name, round, options, message] of cases) {
    const { report, accepted } = await go([round], options);
    assert.equal(report.outcome, 'limit', name);
    assert.match(report.message, message, name);
    assert.equal(accepted.length, 0, name);
  }
});

test('check_app has a limit of its own', async () => {
  await go(
    [
      {
        async act(h) {
          await good(h);
          await h.call('check_app');
          await h.call('check_app');
          assert.match((await h.call('check_app')).text, /No checks are left/);
        },
      },
    ],
    { limits: { checks: 2 } },
  );
});

test('cancelling stops the run, even in the middle of a check', async () => {
  const stop = new AbortController();
  const slow: Checker = {
    check: (source, signal) =>
      new Promise((done) => {
        signal.addEventListener('abort', () => done(pass(source)));
        stop.abort();
      }),
  };
  const { report, accepted } = await go([{ act: good }], { checker: slow, signal: stop.signal });
  assert.equal(report.outcome, 'stopped');
  assert.equal(accepted.length, 0);
});

test('a failing AI service or a link in the folder accepts nothing', async () => {
  const down = await go([{ act: good, reason: 'error' }]);
  assert.equal(down.report.outcome, 'agent-failed');
  assert.equal(down.accepted.length, 0);
  const linked = await go([
    {
      async act(h) {
        await good(h);
        await symlink('/etc/hosts', join(h.job.folder, 'src/hosts.ts'));
      },
    },
  ]);
  assert.equal(linked.report.outcome, 'checks-failed');
  assert.match(linked.report.checks.at(-1)!.problems.join(), /src\/hosts\.ts is a link/);
});

test('an error inside a check stays in the report and does not reach the agent', async () => {
  let reply = '';
  let broken = true;
  const breaks: Checker = {
    check: async (source) => {
      if (broken) throw new Error('EACCES: /Users/someone/secret');
      return pass(source);
    },
  };
  const { report } = await go(
    [
      {
        async act(h) {
          await good(h);
          reply = (await h.call('check_app')).text;
          broken = false;
        },
      },
    ],
    { checker: breaks },
  );
  assert.match(reply, /not a problem in your app/);
  assert.doesNotMatch(reply, /Users|EACCES/);
  assert.match(report.checks[0]!.problems[0]!, /EACCES/);
  assert.equal(report.outcome, 'ready');
});

test('repair rounds share one budget, and using it up ends the run at the limit', async () => {
  const spend = (h: Hands, usd: number) => h.job.budget.reserve(usd)?.();
  const { report, agent } = await go([
    {
      async act(h) {
        await h.call('submit_plan', PLAN);
        spend(h, 3);
      },
    },
    {
      reason: 'error',
      async act(h) {
        assert.equal(spend(h, 2), undefined);
      },
    },
  ]);
  assert.equal(agent.jobs[0]!.budget, agent.jobs[1]!.budget);
  assert.equal(agent.jobs[1]!.budget.limitUsd, 4.5, 'the review keeps its part');
  assert.equal(agent.jobs[1]!.limits.costUsd, 1.5);
  assert.equal(report.estimatedCostUsd, 3, 'what the relay saw counts, even when the agent reports nothing');
  assert.equal(report.outcome, 'limit');
});

test('the agent can read the supplied files, in its folder and in its instructions', async (t) => {
  let seen: string[] = [];
  const { report, agent } = await go([
    {
      act: async (hands) => {
        seen = (await readdir(join(hands.job.folder, 'src/kit'))).sort();
        await hands.write({ 'src/kit/host.ts': 'changed' });
        await good(hands);
      },
    },
  ]);
  assert.equal(report.outcome, 'ready');
  assert.deepEqual(seen, [
    'back.ts',
    'blocks.ts',
    'connections.ts',
    'draw.css',
    'draw.tsx',
    ...['dots', 'label', 'mono', 'pixel', 'round', 'sans', 'serif', 'title'].map((font) => `font-${font}.css`),
    'host.ts',
    'main.tsx',
    'style.css',
    'theme.css',
    'ui.tsx',
    'widget.css',
    'widget.tsx',
  ]);
  for (const name of ['host.ts', 'ui.tsx', 'draw.tsx']) {
    assert.ok(
      agent.jobs[0]!.instructions.includes(
        await readFile(join(import.meta.dirname, '../template/src/kit', name), 'utf8'),
      ),
      name,
    );
  }
  const css = agent.jobs[0]!.instructions.split('src/kit/theme.css\n').at(-1)!;
  assert.ok(
    css.includes('--on-accent: var(--sheet);') && !css.includes('/*'),
    'comments are refused in .css files, so none are shown',
  );
});

test('a change that breaks what the app already does is told as that, and not as a new part to leave out', () => {
  const gone = {
    group: 'scenario' as const,
    message:
      'What the app could do before is gone: "You can add a book" no longer works: step 2 (tap "button" "Add"): There is no such button. Keep it working. Only if the change the person asked for replaces it, name "You can add a book" under "replaced" in scenario.json, with the reason.',
  };
  const told = explain([gone], { hasEarlier: true });
  assert.equal(told.problem, 'This change would break something the app already does: You can add a book.');
  assert.deepEqual(told.fixes, ['Try again', 'Leave the app as it is']);
  assert.equal(failedPart([`[scenario] ${gone.message}`]), undefined, 'it is not a part of the new plan');
  // A part of the new plan that fails is still told as before.
  assert.deepEqual(
    explain([{ group: 'scenario', message: '"Moods can be changed" at 2026-07-15 08:00 in Auckland: step 1: no' }])
      .fixes,
    ['Try again', 'Leave that part out'],
  );
});

test('progress says in plain words what is being fixed and what was tried', () => {
  assert.equal(
    fixing([{ group: 'types', message: 'src/App.tsx(5,7): error TS2322' }]),
    'There is a mistake in the code. Fixing that now.',
  );
  assert.equal(
    fixing([{ group: 'layout', message: 'the button is not 48 by 48' }]),
    'Some buttons are too small to tap. Fixing that now.',
  );
  assert.equal(
    tried({ proven: ['You can add a book', 'The list stays.'], looked: [] }),
    'Tried in the app, and it works: You can add a book. The list stays.',
  );
  // Only what a try showed is called tried. The rest is said too, by what it is.
  assert.equal(
    tried({ proven: ['You can add a book'], looked: ['A full shelf'] }, [
      'You can add a book.',
      'It reminds you every evening.',
    ]),
    'Tried in the app, and it works: You can add a book. Only looked at, with nothing tried: A full shelf. Not tried at all: It reminds you every evening.',
  );
  assert.equal(
    tried({ proven: [], looked: ['A full shelf'] }),
    'Nothing was tried in the app. Only looked at: A full shelf.',
  );
  const long = tried({ proven: Array.from({ length: 9 }, (_, i) => `${i} ${'x'.repeat(60)}`), looked: [] });
  assert.ok(long.length <= 300 && / And \d more\.$/.test(long), long);
});

// The app first, then its widget.
const SHOT = new Uint8Array([0x89, 1]);
/** Remembers what it was given. The widget is right when it says "good". */
const chained = () => {
  const seen: Source[] = [];
  return {
    seen,
    checker: {
      check: async (source) => {
        seen.push(source);
        if (!source.get('src/App.tsx')!.includes('good')) return fail;
        const widget = source.get('src/Widget.tsx');
        if (widget && !widget.includes('good'))
          return { passed: false, problems: [{ group: 'widget', message: 'Blank.' }], ran: ['widget'], shots: [] };
        return { ...pass(source), shots: [{ name: 'First screen, light', png: SHOT }] };
      },
    } satisfies Checker,
  };
};
const WIDGET = 'src/Widget.tsx';
const GOOD = "export const world = 'a jar';\ngood";

test('the app is made first, and then its widget from a picture of it', async () => {
  const { seen, checker } = chained();
  const { report, accepted, agent, progress } = await go(
    [
      {
        costUsd: 1,
        async act(h) {
          await good(h);
          await h.write({ [WIDGET]: 'too early' });
          assert.ok(!(await h.call('check_app')).isError, 'the widget is left out while the app is made');
        },
      },
      {
        costUsd: 0.5,
        async act(h) {
          assert.match((await h.call('check_app')).text, /doesn't say what the widget is/);
          const idea = (world: string) => ({ world, shows: 'It fills up with every item.' });
          assert.match(
            (await h.call('choose_world', { ideas: ['a jar', 'A departure board', 'a drum'].map(idea), best: 2 })).text,
            /Another app of this person already is/,
          );
          assert.match(
            (await h.call('choose_world', { ideas: ['a jar', 'The jar', 'a drum'].map(idea), best: 1 })).text,
            /the same thing/,
          );
          assert.ok(
            !(await h.call('choose_world', { ideas: ['a jar', 'a kite', 'a drum'].map(idea), best: 1 })).isError,
          );
          await h.write({ [WIDGET]: "export const world = 'a drum';\ngood" });
          assert.match((await h.call('check_app')).text, /says it is a drum, and you chose a jar/);
          await h.write({ [WIDGET]: "export const world = 'a jar';" });
          assert.match((await h.call('check_app')).text, /Blank/);
          await h.write({ [WIDGET]: GOOD });
        },
      },
    ],
    { checker, widget: undefined, worlds: ['a departure board'] },
  );
  assert.equal(report.outcome, 'ready');
  assert.equal(report.world, 'a jar');
  assert.match(agent.jobs[1]!.request, /other widgets already are: a departure board/);
  assert.deepEqual(
    seen.map((source) => source.has(WIDGET)),
    [false, true, true],
  );
  assert.match(agent.jobs[1]!.request, /The app is done.*make its widget/);
  assert.deepEqual(agent.jobs[1]!.photos, [SHOT]);
  assert.equal(agent.jobs[1]!.resume, 'scripted', 'the same talk goes on');
  assert.equal(accepted.length, 1, 'handed over once, with both');
  assert.equal(accepted[0]!.get(WIDGET)!.toString(), GOOD);
  assert.equal(report.withoutWidget, undefined);
  assert.equal(report.estimatedCostUsd, 1.5);
  assert.ok(progress.includes('Making its widget'));
});

test('a widget of the app itself is made from its drawing, with nothing that the app does not have', async () => {
  const { checker } = chained();
  const drawing = {
    'src/Drawing.tsx': 'export const Jar = () => <p style={{ color: "#123456" }} />;',
    'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
  };
  const widget = (color = '#123456') => ({
    [WIDGET]: `import { Jar } from './Drawing';\ngood <Jar color="${color}" />`,
  });
  const { report, accepted, agent } = await go(
    [
      { act: good },
      {
        async act(h) {
          assert.ok(!h.job.tools.some((tool) => tool.name === 'choose_world'), 'there is no world to choose');
          await h.write({ [WIDGET]: 'good' });
          assert.match((await h.call('check_app')).text, /src\/Drawing.tsx is missing/);
          await h.write({ ...drawing, ...widget('#FF0000') });
          assert.match((await h.call('check_app')).text, /colors that the app doesn't: #FF0000/);
          await h.write(widget());
        },
      },
    ],
    { checker, widget: undefined, ownWidget: true },
  );
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(report.withoutWidget, undefined);
  assert.equal(accepted[0]!.get(WIDGET)!.toString(), widget()[WIDGET]);
  assert.match(agent.jobs[1]!.request, /The drawing people know the app by belongs in src\/Drawing.tsx/);
  const world = new Map([...(await template()), [WIDGET, Buffer.from(GOOD)]]);
  const change = await go(
    [
      { act: good },
      {
        async act(h) {
          assert.ok(
            h.job.tools.some((tool) => tool.name === 'choose_world'),
            'an app with a world of its own keeps it',
          );
        },
      },
    ],
    { checker, widget: undefined, ownWidget: true, start: world, hasEarlier: true },
  );
  assert.equal(change.report.outcome, 'ready', change.report.message);
});

test('a widget that broke off half made is still held to the drawing of its app', async () => {
  const drawing = {
    'src/Drawing.tsx': 'export const Jar = () => <p style={{ color: "#123456" }} />;',
    'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
  };
  const start = withFiles(await template(), { ...drawing, [WIDGET]: 'good, but not the drawing' });
  const { report, accepted, agent } = await go(
    [
      {
        async act(h) {
          assert.ok((await h.call('check_app')).isError, 'leaving it as it was is not enough');
          await h.write({ [WIDGET]: "import { Jar } from './Drawing';\ngood <Jar />" });
        },
      },
    ],
    { checker: chained().checker, widget: undefined, ownWidget: true, plan: AGREED, start, finished: 'app' },
  );
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(report.withoutWidget, undefined);
  assert.match(agent.jobs[0]!.request, /^Your folder holds a finished app/);
  assert.match(accepted[0]!.get(WIDGET)!.toString(), /Drawing/);
});

test('a widget that passed is handed over, although there was no money for a last word about it', async () => {
  const { checker } = chained();
  const make = async (h: Hands) => {
    await ownWidget(h);
    await h.write({ [WIDGET]: "export const world = 'a red button';\ngood" });
    assert.ok(!(await h.call('check_app')).isError);
  };
  const { report, accepted } = await go([{ act: good }, { reason: 'cost', costUsd: 0.5, act: make }], {
    checker,
    widget: undefined,
  });
  assert.deepEqual([report.outcome, report.withoutWidget], ['ready', undefined], report.message);
  assert.ok(accepted[0]!.has(WIDGET));
  const half = await go(
    [
      { act: good },
      {
        reason: 'cost',
        costUsd: 0.5,
        async act(h) {
          await make(h);
          await h.write({ [WIDGET]: 'half a wid' });
        },
      },
    ],
    { checker, widget: undefined },
  );
  assert.equal(half.report.outcome, 'ready');
  assert.ok(half.report.withoutWidget, 'what was changed after it passed is not trusted');
});

test('no widget is asked for before the app passes', async () => {
  const { checker } = chained();
  const { report, agent } = await go(
    [
      {
        async act(h) {
          await h.call('submit_plan', PLAN);
          await h.write({ 'src/App.tsx': 'bad', [WIDGET]: 'good' });
        },
      },
    ],
    { checker, widget: undefined },
  );
  assert.equal(report.outcome, 'checks-failed');
  assert.ok(agent.jobs.every(({ request }) => !/The app is done/.test(request)));
});

test('a widget that never passes does not cost the app, and the app has none', async () => {
  for (const [name, act] of [
    ['wrong', async (h: Hands) => h.write({ [WIDGET]: 'bad' })],
    ['never written', async () => {}],
    ['breaks the app', async (h: Hands) => h.write({ 'src/App.tsx': 'bad' })],
  ] as const) {
    const { checker } = chained();
    const { report, accepted, agent } = await go([{ act: good }, { act }], { checker, widget: undefined });
    assert.equal(report.outcome, 'ready', name);
    assert.equal(accepted.length, 1);
    assert.ok(!accepted[0]!.has(WIDGET), name);
    assert.equal(accepted[0]!.get('src/App.tsx')!.toString(), 'good', name);
    assert.ok(report.withoutWidget!.length, name);
    assert.equal(agent.jobs.length, 4, 'the app, the widget and its two repairs');
  }
});

test('a limit while the widget is made hands over the app, and the person stopping hands over nothing', async () => {
  const { report, accepted } = await go(
    [
      { costUsd: 1, act: good },
      { costUsd: 9, reason: 'cost', async act() {} },
    ],
    { checker: chained().checker, widget: undefined },
  );
  assert.equal(report.outcome, 'ready');
  assert.ok(!accepted[0]!.has(WIDGET));
  const stop = new AbortController();
  const stopped = await go(
    [
      { act: good },
      {
        async act() {
          stop.abort();
        },
      },
    ],
    { checker: chained().checker, widget: undefined, signal: stop.signal },
  );
  assert.equal(stopped.report.outcome, 'stopped');
  assert.equal(stopped.accepted.length, 0);
});

test('when an app is changed, a widget that is still right may stay as it is', async () => {
  const start = withFiles(await template(), { 'src/App.tsx': 'good before', [WIDGET]: 'good before' });
  const { report, accepted, agent } = await go([{ act: good }, { async act() {} }], {
    checker: chained().checker,
    widget: undefined,
    start,
    hasEarlier: true,
  });
  assert.equal(report.outcome, 'ready');
  assert.match(agent.jobs[1]!.request, /bring its widget up to date/);
  assert.equal(accepted[0]!.get(WIDGET)!.toString(), 'good before');
});

test('a widget that is brought up to date keeps its world, and needs three new ideas to become another', async () => {
  const start = withFiles(await template(), { 'src/App.tsx': 'good before', [WIDGET]: GOOD });
  const run = (text: string) =>
    go([{ act: good }, { act: (h) => h.write({ [WIDGET]: text }) }], {
      checker: chained().checker,
      widget: undefined,
      start,
      hasEarlier: true,
      worlds: [],
    });
  const kept = await run(`${GOOD} still`);
  assert.equal(kept.report.withoutWidget, undefined);
  assert.equal(kept.accepted[0]!.get(WIDGET)!.toString(), `${GOOD} still`);
  const other = await run("export const world = 'a kite';\ngood");
  assert.match(other.report.withoutWidget!.join(), /says it is a kite, and you chose a jar/);
});

const AGREED = { decision: 'build' as const, summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] };

test('a build that broke off is saved with its problems and its cost, and one that changed nothing is not', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  const { report } = await go(
    [
      {
        costUsd: 0.3,
        reason: 'error',
        async act(h) {
          await h.write({ 'src/App.tsx': 'half' });
          await h.call('check_app');
          await h.write({ 'src/App.tsx': 'more' });
        },
      },
    ],
    { plan: AGREED, keepIn },
  );
  assert.equal(report.outcome, 'agent-failed');
  assert.equal(report.saved, true);
  const saved = (await readCheckpoint(keepIn))!;
  assert.equal(saved.files!.get('src/App.tsx')!.toString(), 'more', 'also what was written after the last check');
  assert.deepEqual([saved.problems, saved.done, saved.spentUsd], [['[types] Broken.'], undefined, 0.3]);
  await writeFile(join(keepIn, 'checkpoint.json'), '{"files":{"../../x":""},"problems":[],"spentUsd":0}');
  assert.equal(await readCheckpoint(keepIn), undefined, 'a damaged one counts as none');
  const none = await go([{ reason: 'error', async act() {} }], {
    plan: AGREED,
    keepIn: join(await tempFolder(t), 'kept'),
  });
  assert.equal(none.report.saved, undefined);
});

test('a run folder that cannot be written loses neither the report nor what was spent, and leaves nothing behind', async (t) => {
  const folder = await tempFolder(t),
    left = ({ agent }: Awaited<ReturnType<typeof go>>) => existsSync(dirname(agent.jobs[0]!.folder));
  await writeFile(join(folder, 'taken'), 'a file, where the folder should be');
  await mkdir(join(folder, 'half/report.json'), { recursive: true });
  for (const keepIn of [join(folder, 'taken'), join(folder, 'half')]) {
    const ready = await go([{ costUsd: 0.1, act: (h) => h.write({ 'src/App.tsx': 'good' }) }], {
      plan: AGREED,
      keepIn,
    });
    assert.equal(ready.report.outcome, 'ready');
    assert.equal(ready.accepted.length, 1);
    assert.ok(ready.report.estimatedCostUsd >= 0.1);
    assert.equal(left(ready), false);
  }
  const broken = await go([{ costUsd: 0.1, reason: 'error', act: (h) => h.write({ 'src/App.tsx': 'half' }) }], {
    plan: AGREED,
    keepIn: join(folder, 'taken'),
  });
  assert.equal(broken.report.outcome, 'agent-failed');
  assert.ok(broken.report.estimatedCostUsd >= 0.1);
  assert.equal(
    broken.report.saved,
    undefined,
    'nothing was saved, so nobody is told that there is something to go on from',
  );
  assert.equal(left(broken), false);
});

test('a try from before the tests came first is still read, without the plan that nobody uses any more', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  await go([{ costUsd: 0.1, reason: 'error', act: (h) => h.write({ 'src/App.tsx': 'half' }) }], {
    plan: AGREED,
    keepIn,
  });
  const file = join(keepIn, 'checkpoint.json'),
    now = JSON.parse(await readFile(file, 'utf8')) as object;
  const technical = {
    saves: 'One item for each day.',
    drawing: 'The list.',
    files: [{ path: 'src/App.tsx', holds: 'The list.' }],
    edges: [],
    proofs: [{ statement: 1, how: 'Add one and see it.' }],
  };
  await writeFile(file, JSON.stringify({ ...now, technical }));
  const saved = (await readCheckpoint(keepIn))!;
  assert.equal(saved.files!.get('src/App.tsx')!.toString(), 'half');
  const next = await go([{ act: (h) => h.write({ 'src/App.tsx': 'good' }) }], {
    plan: AGREED,
    technical: saved.technical!,
    start: saved.files!,
    finished: 'part',
  });
  assert.equal(next.report.outcome, 'ready');
  assert.equal(next.agent.jobs[0]!.request, 'Make a list');
});

test('files are saved while they are written, long before the first check', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  const agent: CodingAgent = {
    name: 'slow',
    async *run(job) {
      await writeFile(join(job.folder, 'src/App.tsx'), 'good, not checked');
      job.budget.reserve(0.2)!(0.2);
      yield { type: 'progress', text: 'Working on the screen' };
      const saved = (await readCheckpoint(keepIn))!; // As a crash at this moment would leave it.
      assert.deepEqual(
        [saved.files!.get('src/App.tsx')!.toString(), saved.done, saved.problems, saved.spentUsd],
        ['good, not checked', undefined, [], 0.2],
      );
      yield { type: 'finished', reason: 'done', session: 's', costUsd: 0.2 };
    },
  };
  assert.equal((await go([], { plan: AGREED, keepIn, agent })).report.outcome, 'ready');
});

test('an app that was saved as right gets only its widget made, after it is checked again', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept'),
    stop = new AbortController();
  await go(
    [
      { act: good },
      {
        async act() {
          stop.abort();
        },
      },
    ],
    { checker: chained().checker, widget: undefined, keepIn, signal: stop.signal },
  );
  const saved = (await readCheckpoint(keepIn))!;
  assert.equal(saved.done, 'app');
  const start = saved.files!,
    { seen, checker } = chained();
  const widget = async (h: Hands) => {
    await h.call('choose_world', {
      ideas: ['a jar', 'a kite', 'a drum'].map((world) => ({ world, shows: 'It fills up with every item.' })),
      best: 1,
    });
    await h.write({ [WIDGET]: GOOD });
  };
  const { report, accepted, agent } = await go([{ act: widget }], {
    checker,
    widget: undefined,
    plan: AGREED,
    start,
    finished: 'app',
  });
  assert.equal(report.outcome, 'ready');
  assert.equal(agent.jobs.length, 1, 'the app was not made again');
  assert.match(agent.jobs[0]!.request, /^Your folder holds a finished app\. A list\.[\s\S]*make its widget/);
  assert.equal(seen.length, 2, 'the saved app was checked and not believed');
  assert.equal(accepted[0]!.get(WIDGET)!.toString(), GOOD);

  // What was saved doesn't pass any more.
  const worse = await go(
    [
      {
        act: async (h) => {
          await h.write({ 'src/App.tsx': 'good again' });
        },
      },
      { act: widget },
    ],
    {
      checker: chained().checker,
      widget: undefined,
      plan: AGREED,
      start: withFiles(start, { 'src/App.tsx': 'bad' }),
      finished: 'app',
    },
  );
  assert.equal(worse.report.outcome, 'ready');
  assert.deepEqual(
    worse.agent.jobs.map(({ request }) => /finished app|The app is done/.test(request)),
    [false, true],
    'first the app, then its widget',
  );
});

test('an unfinished try that turns out to be whole is taken without another change', async () => {
  const start = withFiles(await template(), { 'src/App.tsx': 'good' });
  assert.equal((await go([{ async act() {} }], { plan: AGREED, start, finished: 'part' })).report.outcome, 'ready');
  assert.equal(
    (await go([{ async act() {} }], { plan: AGREED, start })).report.outcome,
    'checks-failed',
    'control: an app that was not changed is no new app',
  );
  const barely = withFiles(await template(), { 'src/Drawing.tsx': 'good' });
  assert.equal(
    (await go([{ async act() {} }], { plan: AGREED, start: barely, finished: 'part' })).report.outcome,
    'checks-failed',
    'a try that never reached the screen is no app',
  );
});

test('nothing is saved of an app that is turned away', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  const { report } = await go(
    [
      {
        async act(h) {
          await h.write({ 'src/App.tsx': 'half' });
          await h.call('check_app');
          await h.call('decline', { reason: 'No.' });
        },
      },
    ],
    { plan: AGREED, keepIn },
  );
  assert.equal(report.outcome, 'declined');
  assert.equal(await readCheckpoint(keepIn), undefined);
});

test('a saved app is looked at by the safety check like any other', async () => {
  const start = withFiles(await template(), { 'src/App.tsx': 'good' }),
    stages: string[] = [];
  const guard = {
    model: 'x',
    look: async (stage: string) => {
      stages.push(stage);
      return { verdict: stage === 'app' ? { harm: 'spying' as const } : {}, costUsd: 0 };
    },
  };
  const { report, accepted } = await go([{ async act() {} }], {
    checker: chained().checker,
    widget: undefined,
    plan: AGREED,
    start,
    finished: 'app',
    guard,
  });
  assert.deepEqual([report.outcome, accepted.length, stages], ['declined', 0, ['plan', 'app']]);
});
