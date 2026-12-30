import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import { fileTools } from '../src/agent/files.ts';
import { AppChecker } from '../src/check/checker.ts';
import { readCheckpoint } from '../src/build/checkpoint.ts';
import type { Checked, Checker, Step } from '../src/check/result.ts';
import type { RunOptions } from '../src/build/options.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect, type Source } from '../src/app/source.ts';
import { forWidget, tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const AGREED = {
  decision: 'build' as const,
  summary: 'A list.',
  assumptions: [],
  statements: [
    'You can add a thing to the list',
    'You can take a thing off the list',
    'It cannot remind you of anything',
  ],
};
const PLANNED = {
  saves: 'One thing with its name.',
  edges: ['Nothing saved yet: the screen says so.'],
  untestable: [{ statement: 3, why: 'It says what the app cannot do.' }],
};
const tests = (...names: string[]) =>
  JSON.stringify({
    scenarios: names.map((name) => ({ name, data: 'empty', steps: [{ do: 'expectText', text: name.slice(0, 5) }] })),
  });
const BOTH = tests(AGREED.statements[0]!, AGREED.statements[1]!);
const APP_JSON = '{"name":"List"}';

/** Passes when App.tsx says "good". What it was given is kept. */
function pretend(found: string[] = []) {
  const steps: (Step | undefined)[] = [],
    given: Source[] = [],
    empty: Source[] = [];
  const checker: Checker = {
    async tests(source) {
      empty.push(source);
      return found.splice(0);
    },
    async check(source, _signal, step): Promise<Checked> {
      steps.push(step);
      given.push(source);
      const app = {
        source,
        web: new Map([['index.html', Buffer.from('built')]]),
        manifest: {} as never,
        description: {} as never,
      };
      if (!source.get('src/App.tsx')!.includes('good'))
        return {
          passed: false,
          problems: [{ group: 'scenario', message: '"You can add a thing" at 08:00: it is not there.' }],
          ran: ['rules', 'scenario'],
          shots: [],
        };
      return step !== 'proof' && !source.has('listing.json')
        ? {
            passed: false,
            problems: [{ group: 'listing', message: 'There is no listing.json.' }],
            ran: ['rules', 'listing'],
            shots: [],
            app,
          }
        : { passed: true, problems: [], ran: ['rules'], shots: [], app };
    },
  };
  return { checker, steps, given, empty };
}
/** The file tools as an agent without a program of its own gets them. */
const saves = (h: Hands) => async (path: string, content: string) =>
  (
    await fileTools(h.job.folder, h.job.mayWrite)
      .find((tool) => tool.name === 'write_file')!
      .run({ path, content })
  ).text;

async function go(
  t: TestContext,
  rounds: Round[] | ((job: { request: string }) => Round),
  options: Partial<RunOptions> = {},
) {
  const accepted: Source[] = [],
    keepIn = join(await tempFolder(t), 'kept'),
    agent = new ScriptedAgent(rounds as Round[]);
  const report = await runBuilder({
    guard: null,
    request: 'Make a list',
    plan: AGREED,
    agent,
    model: 'test',
    instructions: 'Be good',
    start: await template(),
    checker: pretend().checker,
    testsFirst: true,
    ownWidget: true,
    keepIn,
    accept: async (app) => {
      accepted.push(app.source);
    },
    ...options,
  });
  return { report, accepted, agent, keepIn };
}
const handIn = async (h: Hands, scenario = BOTH) => {
  await saves(h)('app.json', APP_JSON);
  await saves(h)('scenario.json', scenario);
  return h.call('hand_in_tests', PLANNED);
};

test('no code is written, tried or checked before the tests are locked, and none of them after that', async (t) => {
  const { checker, empty, steps } = pretend(),
    told: string[] = [];
  const { report, agent, keepIn } = await go(
    t,
    [
      {
        reason: 'error',
        async act(h) {
          const save = saves(h);
          told.push(
            await save('src/App.tsx', 'good'),
            (await h.call('check_app')).text,
            (await handIn(h)).text,
            await save('scenario.json', BOTH),
            await save('app.json', '{}'),
            await save('listing.json', '{}'),
            await save('src/App.tsx', 'half'),
          );
          told.push((await h.call('hand_in_tests', PLANNED)).text);
        },
      },
    ],
    { checker },
  );
  for (const text of told.slice(0, 2)) assert.match(text, /^The tests come first/);
  assert.match(told[2]!, /^Locked\. 2 tests/);
  for (const text of told.slice(3, 5)) assert.match(text, /^This file is locked/);
  assert.match(told[5]!, /listing comes last/);
  assert.equal(told[6], 'Saved.');
  assert.match(told[7]!, /already locked/);
  assert.match(agent.jobs[0]!.instructions, /## The tests come first/);
  assert.equal(steps.length, 0);
  assert.match(empty[0]!.get('src/App.tsx')!.toString(), /Nothing here yet/, 'they are run on the empty app');
  assert.equal(empty[0]!.get('scenario.json')!.toString(), BOTH);

  // The build broke off. The next one has the same tests, still locked, and doesn't write them again.
  const saved = (await readCheckpoint(keepIn))!;
  assert.deepEqual([saved.technical!.untestable, saved.technical!.corrections], [PLANNED.untestable, []]);
  assert.deepEqual(report.technical, saved.technical);
  const again: string[] = [],
    next = pretend();
  const second = await go(
    t,
    (job) =>
      forWidget(job)
        ? { act: async () => {} }
        : {
            async act(h) {
              again.push(h.job.request, await saves(h)('scenario.json', '{}'), await saves(h)('src/App.tsx', 'good'));
            },
          },
    { checker: next.checker, start: saved.files!, technical: saved.technical!, finished: 'part' },
  );
  assert.match(again[0]!, /were locked in an earlier try/);
  assert.match(again[1]!, /^This file is locked/);
  assert.equal(next.empty.length, 0);
  assert.equal(second.report.outcome, 'ready');
});

test('tests are not locked while a statement has none, or while one passes on an empty app', async (t) => {
  const { checker } = pretend(['"You can add a thing to the list" passes on an empty app, so it shows nothing.']);
  await go(
    t,
    [
      {
        reason: 'error',
        async act(h) {
          const first = await handIn(h, tests(AGREED.statements[0]!));
          assert.ok(first.isError);
          assert.match(first.text, /these statements[\s\S]*- You can take a thing off/);
          assert.match(first.text, /passes on an empty app/);
          assert.doesNotMatch(first.text, /cannot remind/, 'one that no steps can show is said openly');
          await saves(h)('scenario.json', BOTH);
          assert.ok((await h.call('hand_in_tests', { ...PLANNED, untestable: [] })).isError);
          assert.ok(
            (await h.call('hand_in_tests', { ...PLANNED, untestable: [{ statement: 9, why: 'It is not there.' }] }))
              .isError,
          );
          assert.ok(!(await h.call('hand_in_tests', PLANNED)).isError);
        },
      },
    ],
    { checker },
  );
});

test('the app is checked without its listing, which is made with the widget', async (t) => {
  const { checker, steps } = pretend();
  const { report, accepted, agent } = await go(
    t,
    (job) =>
      forWidget(job)
        ? {
            async act(h) {
              assert.match(h.job.request, /Write listing\.json too/);
              assert.equal(await saves(h)('listing.json', '{}'), 'Saved.');
            },
          }
        : {
            async act(h) {
              await handIn(h);
              await saves(h)('src/App.tsx', 'good');
              assert.ok(!(await h.call('check_app')).isError);
            },
          },
    { checker },
  );
  assert.equal(steps[0], 'proof');
  assert.ok(agent.jobs.length >= 2);
  assert.equal(agent.jobs[1]!.resume, 'scripted', 'the same talk goes on');
  // This agent never makes a widget, so the app that works is handed over with what it lacks said openly.
  assert.equal(report.outcome, 'ready');
  assert.deepEqual([report.unlisted, report.withoutWidget?.length], [['It was not made.'], 1]);
  assert.equal(accepted.length, 1);
});

test('a widget that fails for good leaves the app its listing, unless the listing is wrong too', async (t) => {
  for (const wrong of [false, true]) {
    const { checker: usual } = pretend();
    const checker: Checker = {
      ...usual,
      async check(source, signal, step) {
        if (step === 'proof') return usual.check(source, signal, step);
        return {
          passed: false,
          ran: ['rules', 'types', 'widget'],
          shots: [],
          problems: [
            { group: 'widget', message: 'It is empty.' },
            ...(wrong ? [{ group: 'listing' as const, message: 'No tagline.' }] : []),
          ],
        };
      },
    };
    const { report, accepted } = await go(
      t,
      (job) => ({
        async act(h) {
          if (forWidget(job)) {
            await h.write({
              'src/Drawing.tsx': 'export const Jar = () => <p />;',
              'src/App.tsx': "import { Jar } from './Drawing';\ngood <Jar />",
              'src/Widget.tsx': "import { Jar } from './Drawing';\n<Jar />",
            });
            await saves(h)('listing.json', '{"tagline":"A list"}');
          } else if (!/final check found/.test(job.request)) {
            await handIn(h);
            await saves(h)('src/App.tsx', 'good');
          }
        },
      }),
      { checker },
    );
    assert.equal(report.outcome, 'ready');
    assert.deepEqual(
      report.withoutWidget,
      wrong ? ['[widget] It is empty.', '[listing] No tagline.'] : ['[widget] It is empty.'],
    );
    assert.equal(accepted[0]!.get('listing.json')?.toString(), wrong ? undefined : '{"tagline":"A list"}');
    assert.equal(!!report.unlisted, wrong);
  }
});

test('a file that was changed past the tools is put back, and a wrong test is corrected with a reason', async (t) => {
  const { checker, given } = pretend();
  const { report } = await go(
    t,
    (job) =>
      forWidget(job)
        ? { act: async () => {} }
        : {
            async act(h) {
              const wrong = {
                file: 'scenario.json',
                because: 'name',
                why: 'The button is called Remove in the agreed drawing.',
                edits: [{ old: '"text":"You c"', new: '"text":"Remove"' }],
              };
              assert.match((await h.call('correct_test', wrong)).text, /Nothing is locked/);
              await handIn(h);
              await h.write({ 'scenario.json': tests('Anything'), 'src/App.tsx': 'half' });
              assert.match((await h.call('check_app')).text, /scenario\.json was changed\. It is locked/);
              assert.equal(given.at(-1)!.get('scenario.json')!.toString(), BOTH);
              assert.match((await h.call('correct_test', wrong)).text, /there 2 times/);
              assert.match(
                (
                  await h.call('correct_test', {
                    ...wrong,
                    edits: [{ old: 'You can take a thing off the list', new: 'Something' }],
                  })
                ).text,
                /No scenario is named after/,
                'a statement keeps its test',
              );
              const right = {
                ...wrong,
                edits: [
                  {
                    old: '"You can take a thing off the list","data":"empty"',
                    new: '"You can take a thing off the list","data":"examples"',
                  },
                ],
              };
              assert.match((await h.call('correct_test', right)).text, /^Corrected.* 5 corrections/);
              await saves(h)('src/App.tsx', 'good');
              assert.ok(!(await h.call('check_app')).isError);
              assert.match(given.at(-1)!.get('scenario.json')!.toString(), /"examples"/);
            },
          },
    { checker },
  );
  assert.deepEqual(report.corrections, [
    {
      file: 'scenario.json',
      because: 'name',
      why: 'The button is called Remove in the agreed drawing.',
      tests: ['You can take a thing off the list'],
    },
  ]);
});

test('the app is written in a reply of its own, after the one that handed in the tests', async (t) => {
  await go(t, [
    {
      reason: 'error',
      async act(h) {
        h.job.budget.reserve(0.2)!(0.1);
        await handIn(h);
        assert.match(await saves(h)('src/App.tsx', 'good'), /in your next reply/);
        h.job.budget.reserve(0.2)!(0.1);
        assert.equal(await saves(h)('src/App.tsx', 'good'), 'Saved.');
      },
    },
  ]);
});

test('a change to an app, and a build without the switch, work as before', async (t) => {
  for (const options of [{ hasEarlier: true }, { testsFirst: false }]) {
    const { agent } = await go(
      t,
      (job) => (forWidget(job) ? { act: async () => {} } : { act: (h) => h.write({ 'src/App.tsx': 'good' }) }),
      options,
    );
    assert.ok(!agent.jobs[0]!.mayWrite && !agent.jobs[0]!.tools.some((tool) => tool.name === 'hand_in_tests'));
  }
});

test('an app from an earlier try is not handed over before its tests are locked', async (t) => {
  const start = withFiles(await template(), { 'src/App.tsx': 'good', 'scenario.json': tests('Anything') });
  const { checker, steps } = pretend();
  const never = await go(t, () => ({ act: async () => {} }), { checker, start, finished: 'part' });
  assert.notEqual(never.report.outcome, 'ready');
  assert.deepEqual([never.accepted.length, steps.length], [0, 0]);
  assert.match(never.agent.jobs[1]!.request, /The tests come first/, 'it is asked for them');
  // Once they are locked, the same files are checked and not refused from memory.
  const locks = await go(
    t,
    (job) =>
      /The tests come first\. Write/.test(job.request)
        ? {
            async act(h) {
              await handIn(h);
              assert.ok(!(await h.call('check_app')).isError);
            },
          }
        : { act: async () => {} },
    { start, finished: 'part' },
  );
  assert.equal(locks.report.outcome, 'ready', locks.report.message);
});

test('only the very files that were locked, for what is agreed now, are still locked in the next try', async (t) => {
  const { keepIn } = await go(t, [
    {
      reason: 'error',
      async act(h) {
        await handIn(h);
        await saves(h)('src/App.tsx', 'half');
      },
    },
  ]);
  const { files, technical } = (await readCheckpoint(keepIn))!;
  const old = { saves: 'A thing.', drawing: 'A jar.', files: [], edges: [], proofs: [] } as never;
  const cases: [string, Partial<RunOptions>, boolean][] = [
    ['the same', {}, true],
    [
      'tests that were written anew and not handed in',
      { start: withFiles(files!, { 'scenario.json': tests('Anything') }) },
      false,
    ],
    ['a part was left out', { plan: { ...AGREED, statements: AGREED.statements.slice(1) } }, false],
    ['a plan of the version before', { technical: old }, false],
  ];
  for (const [name, changed, locked] of cases) {
    await go(
      t,
      [
        {
          reason: 'error',
          async act(h) {
            assert.equal(/^This file is locked/.test(String(h.job.mayWrite!('scenario.json'))), locked, name);
          },
        },
      ],
      { start: files!, technical: technical!, finished: 'part', ...changed },
    );
  }
});

test('tests that were changed past the tools are saved as they were locked, and corrections still count in the next try', async (t) => {
  const correct = (h: Hands, from: string, to: string) =>
    h.call('correct_test', {
      file: 'scenario.json',
      because: 'mistake',
      why: 'The test began with the wrong examples.',
      edits: [
        {
          old: `"You can take a thing off the list","data":"${from}"`,
          new: `"You can take a thing off the list","data":"${to}"`,
        },
      ],
    });
  const { keepIn } = await go(t, [
    {
      reason: 'error',
      async act(h) {
        await handIn(h);
        await correct(h, 'empty', 'examples');
        await h.write({ 'scenario.json': tests('Anything'), 'src/App.tsx': 'half' });
        await h.call('check_app');
      },
    },
  ]);
  const { files, technical } = (await readCheckpoint(keepIn))!;
  assert.match(files!.get('scenario.json')!.toString(), /"examples"/);
  assert.equal(files!.get('src/App.tsx')!.toString(), 'half');
  const { report } = await go(
    t,
    [
      {
        reason: 'error',
        async act(h) {
          assert.match((await correct(h, 'examples', 'empty')).text, /4 corrections are left/);
        },
      },
    ],
    { start: files!, technical: technical!, finished: 'part' },
  );
  assert.equal(report.corrections?.length, 2);
});

test('the hand-in refuses what every later check would, and neither old code nor a broken browser gets in its way', async (t) => {
  const start = withFiles(await template(), { 'src/App.tsx': 'const sheet = new CSSStyleSheet();' });
  let broken = false;
  const usual = pretend().checker,
    checker: Checker = {
      ...usual,
      async tests(source, signal) {
        if (broken) throw new Error('No browser in /Users/somebody');
        return usual.tests!(source, signal);
      },
    };
  await go(
    t,
    [
      {
        reason: 'error',
        async act(h) {
          await saves(h)(
            'app.json',
            JSON.stringify({ name: 'List', access: [{ capability: 'photos', reason: 'To add one.' }] }),
          );
          await saves(h)(
            'scenario.json',
            JSON.stringify({ ...JSON.parse(BOTH), replaced: [{ name: 'Old', why: 'New' }] }),
          );
          const { text } = await h.call('hand_in_tests', PLANNED);
          assert.match(text, /app\.json access/);
          assert.match(text, /leave "replaced" out/);
          broken = true;
          const crashed = await handIn(h);
          assert.ok(crashed.isError);
          assert.doesNotMatch(crashed.text, /Users/);
          broken = false;
          assert.match((await handIn(h)).text, /^Locked/);
        },
      },
    ],
    { checker, start, finished: 'part' },
  );
});

test('with the real checks: the tests of a shelf fail on the empty app, and one that shows nothing is named', async () => {
  const { source: books } = await collect(join(import.meta.dirname, 'apps/books')),
    start = await template();
  const checker = new AppChecker({ identity: { id: 'dev.miniapp.made.books', versionCode: 1 } }),
    signal = new AbortController().signal;
  const empty = new Map([...books].filter(([path]) => ['app.json', 'scenario.json'].includes(path)));
  for (const path of ['src/App.tsx', 'src/tools.ts']) empty.set(path, start.get(path)!);
  assert.deepEqual(await checker.tests(empty, signal), []);
  const list = JSON.parse(books.get('scenario.json')!.toString()) as { scenarios: object[] };
  list.scenarios.push({
    name: 'No book is ever lost',
    data: 'examples',
    steps: [{ do: 'expectNoText', text: 'lost' }],
  });
  const found = await checker.tests(withFiles(empty, { 'scenario.json': JSON.stringify(list) }), signal);
  assert.equal(found.length, 1);
  assert.match(found[0]!, /"No book is ever lost" passes on an empty app/);
  assert.match((await checker.tests(withFiles(empty, { 'app.json': '{' }), signal)).join(), /app\.json/);
});
