import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { readdir, readFile, symlink } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import type { Checked, Checker } from '../src/checks.ts';
import { explain, failedPart, fixing, tried } from '../src/explain.ts';
import { runBuilder, type RunOptions } from '../src/run.ts';
import { closeSandbox } from '../src/sandbox.ts';
import type { Source } from '../src/source.ts';
import { tempFolder, template } from './helpers.ts';

after(closeSandbox);
const PLAN = { decision: 'build', summary: 'A list.', assumptions: ['One list'], statements: ['a', 'b', 'c'] };
const pass = (source: Source): Checked => ({
  passed: true, problems: [], ran: ['rules'], shots: [{ name: 'home', png: new Uint8Array([1]) }],
  app: { source, web: new Map([['index.html', Buffer.from('built')]]), manifest: {} as never, description: {} as never },
});
const fail: Checked = { passed: false, problems: [{ group: 'types', message: 'Broken.' }], ran: ['rules', 'types'], shots: [] };
/** Passes only when App.tsx says "good". */
const checker: Checker = { check: async (source) => (source.get('src/App.tsx')!.includes('good') ? pass(source) : fail) };

async function go(rounds: Round[], options: Partial<RunOptions> = {}) {
  const accepted: Source[] = [];
  const agent = new ScriptedAgent(rounds);
  const progress: string[] = [];
  const report = await runBuilder({
    request: 'Make a list', agent, model: 'test', instructions: 'Be good', start: await template(), checker,
    accept: async (app) => { accepted.push(app.source); }, onProgress: (text) => progress.push(text), ...options,
  });
  return { report, accepted, agent, progress };
}
const good = async (h: Hands) => { await h.call('submit_plan', PLAN); await h.write({ 'src/App.tsx': 'good' }); };

test('a good run is accepted with exactly the files that were checked', async (t) => {
  const keepIn = join(await tempFolder(t), 'kept');
  let folder = '';
  const { report, accepted, progress } = await go([{
    costUsd: 1.25,
    async act(h) {
      folder = h.job.folder;
      await good(h);
      const reply = await h.call('check_app');
      assert.ok(!reply.isError);
      assert.equal(reply.images?.length, 1);
    },
  }], { keepIn });
  assert.equal(report.outcome, 'ready');
  assert.equal(accepted.length, 1);
  assert.equal(accepted[0]!.get('src/App.tsx')!.toString(), 'good');
  assert.equal(report.estimatedCostUsd, 1.25);
  assert.deepEqual(report.checks.map((c) => c.final), [false, true]);
  assert.match(report.files!.source['src/App.tsx']!, /^[0-9a-f]{64}$/);
  assert.ok(progress.includes('Assuming: One list'));
  assert.deepEqual(JSON.parse(await readFile(join(keepIn, 'report.json'), 'utf8')), report);
  assert.ok(existsSync(join(keepIn, 'work/src/App.tsx')));
  assert.ok(!existsSync(folder), 'the run folder is removed');
  assert.ok(!folder.startsWith(process.env.HOME!), 'the agent never sees the user name');
});

test('an agent that only claims success gets nothing accepted', async () => {
  const { report, accepted, agent } = await go([{ async act(h) { await h.call('submit_plan', PLAN); await h.write({ 'src/App.tsx': 'not what was asked for' }); } }]);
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
    { costUsd: 1, async act(h) { await h.call('submit_plan', PLAN); } },
    { costUsd: 0.5, async act(h) { await h.write({ 'src/App.tsx': 'good' }); } },
  ]);
  assert.equal(report.outcome, 'ready');
  assert.equal(report.estimatedCostUsd, 1.5);
  assert.equal(agent.jobs[0]!.limits.costUsd, 4.5);
  assert.equal(agent.jobs[1]!.limits.costUsd, 3.5);
});

test('nothing can be checked before a plan, and a plan is accepted once', async () => {
  await go([{
    async act(h) {
      assert.match((await h.call('check_app')).text, /submit_plan first/);
      assert.ok((await h.call('submit_plan', { ...PLAN, statements: ['only one'] })).isError);
      assert.ok((await h.call('submit_plan', { ...PLAN, extra: 1 })).isError);
      await good(h);
      assert.ok((await h.call('submit_plan', PLAN)).isError);
    },
  }]);
});

for (const [decision, outcome] of [['decline', 'declined'], ['offer_alternative', 'not-possible']] as const) {
  test(`"${decision}" stops before any code is checked`, async () => {
    const { report, accepted } = await go([{
      async act(h) {
        await h.call('submit_plan', { decision, summary: 'A typed version.', assumptions: [], statements: [], reason: "Mini-apps can't use the camera yet." });
        await new Promise(() => {}); // An agent that ignores the instruction to stop.
      },
    }]);
    assert.equal(report.outcome, outcome);
    assert.match(report.message, /can't use the camera/);
    assert.equal(accepted.length + report.checks.length, 0);
  });
}

test('every limit stops the run with nothing accepted', async () => {
  const cases: [string, Round, Partial<RunOptions>, RegExp][] = [
    ['time', { async act(h) { await good(h); await new Promise(() => {}); } }, { limits: { timeMs: 100 } }, /limit/],
    ['cost', { act: good, reason: 'cost', costUsd: 4.6 }, {}, /\$5\.00 limit/],
    ['cost passed by the last reply', { act: good, costUsd: 5.2 }, {}, /\$5\.00 limit/],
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
  await go([{
    async act(h) {
      await good(h);
      await h.call('check_app');
      await h.call('check_app');
      assert.match((await h.call('check_app')).text, /No checks are left/);
    },
  }], { limits: { checks: 2 } });
});

test('cancelling stops the run, even in the middle of a check', async () => {
  const stop = new AbortController();
  const slow: Checker = {
    check: (source, signal) => new Promise((done) => { signal.addEventListener('abort', () => done(pass(source))); stop.abort(); }),
  };
  const { report, accepted } = await go([{ act: good }], { checker: slow, signal: stop.signal });
  assert.equal(report.outcome, 'stopped');
  assert.equal(accepted.length, 0);
});

test('a failing AI service or a link in the folder accepts nothing', async () => {
  const down = await go([{ act: good, reason: 'error' }]);
  assert.equal(down.report.outcome, 'agent-failed');
  assert.equal(down.accepted.length, 0);
  const linked = await go([{ async act(h) { await good(h); await symlink('/etc/hosts', join(h.job.folder, 'src/hosts.ts')); } }]);
  assert.equal(linked.report.outcome, 'checks-failed');
  assert.match(linked.report.checks.at(-1)!.problems.join(), /src\/hosts\.ts is a link/);
});

test('an error inside a check stays in the report and does not reach the agent', async () => {
  let reply = '';
  let broken = true;
  const breaks: Checker = { check: async (source) => { if (broken) throw new Error('EACCES: /Users/someone/secret'); return pass(source); } };
  const { report } = await go([{ async act(h) { await good(h); reply = (await h.call('check_app')).text; broken = false; } }], { checker: breaks });
  assert.match(reply, /not a problem in your app/);
  assert.doesNotMatch(reply, /Users|EACCES/);
  assert.match(report.checks[0]!.problems[0]!, /EACCES/);
  assert.equal(report.outcome, 'ready');
});

test('repair rounds share one budget, and using it up ends the run at the limit', async () => {
  const spend = (h: Hands, usd: number) => h.job.budget.reserve(usd)?.();
  const { report, agent } = await go([
    { async act(h) { await h.call('submit_plan', PLAN); spend(h, 3); } },
    { reason: 'error', async act(h) { assert.equal(spend(h, 2), undefined); } },
  ]);
  assert.equal(agent.jobs[0]!.budget, agent.jobs[1]!.budget);
  assert.equal(agent.jobs[1]!.budget.limitUsd, 4.5, 'the review keeps its part');
  assert.equal(agent.jobs[1]!.limits.costUsd, 1.5);
  assert.equal(report.estimatedCostUsd, 3, 'what the relay saw counts, even when the agent reports nothing');
  assert.equal(report.outcome, 'limit');
});

test('the agent can read the supplied files, in its folder and in its instructions', async (t) => {
  let seen: string[] = [];
  const { report, agent } = await go([{ act: async (hands) => {
    seen = (await readdir(join(hands.job.folder, 'src/kit'))).sort();
    await hands.write({ 'src/kit/host.ts': 'changed' });
    await good(hands);
  } }]);
  assert.equal(report.outcome, 'ready');
  assert.deepEqual(seen, ['back.ts', 'blocks.ts', 'connections.ts', ...['dots', 'label', 'mono', 'pixel', 'round', 'sans', 'serif', 'title'].map((font) => `font-${font}.css`), 'host.ts', 'main.tsx', 'style.css', 'theme.css', 'ui.tsx']);
  for (const name of ['host.ts', 'ui.tsx']) {
    assert.ok(agent.jobs[0]!.instructions.includes(await readFile(join(import.meta.dirname, '../template/src/kit', name), 'utf8')), name);
  }
  const css = agent.jobs[0]!.instructions.split('src/kit/theme.css\n').at(-1)!;
  assert.ok(css.includes('--on-accent: var(--sheet);') && !css.includes('/*'), 'comments are refused in .css files, so none are shown');
});

test('a change that breaks what the app already does is told as that, and not as a new part to leave out', () => {
  const gone = { group: 'scenario' as const, message: 'What the app could do before is gone: "You can add a book" no longer works: step 2 (tap "button" "Add"): There is no such button. Keep it working. Only if the change the person asked for replaces it, name "You can add a book" under "replaced" in scenario.json, with the reason.' };
  const told = explain([gone], { hasEarlier: true });
  assert.equal(told.problem, 'This change would break something the app already does: You can add a book.');
  assert.deepEqual(told.fixes, ['Try again', 'Leave the app as it is']);
  assert.equal(failedPart([`[scenario] ${gone.message}`]), undefined, 'it is not a part of the new plan');
  // A part of the new plan that fails is still told as before.
  assert.deepEqual(explain([{ group: 'scenario', message: '"Moods can be changed" at 2026-07-15 08:00 in Auckland: step 1: no' }]).fixes, ['Try again', 'Leave that part out']);
});

test('progress says in plain words what is being fixed and what was tried', () => {
  assert.equal(fixing([{ group: 'types', message: 'src/App.tsx(5,7): error TS2322' }]), 'There is a mistake in the code. Fixing that now.');
  assert.equal(fixing([{ group: 'layout', message: 'the button is not 48 by 48' }]), 'Some buttons are too small to tap. Fixing that now.');
  assert.equal(tried({ proven: ['You can add a book', 'The list stays.'], looked: [] }), 'Tried in the app, and it works: You can add a book. The list stays.');
  // Only what a try showed is called tried. The rest is said too, by what it is.
  assert.equal(tried({ proven: ['You can add a book'], looked: ['A full shelf'] }, ['You can add a book.', 'It reminds you every evening.']),
    'Tried in the app, and it works: You can add a book. Only looked at, with nothing tried: A full shelf. Not tried at all: It reminds you every evening.');
  assert.equal(tried({ proven: [], looked: ['A full shelf'] }), 'Nothing was tried in the app. Only looked at: A full shelf.');
  const long = tried({ proven: Array.from({ length: 9 }, (_, i) => `${i} ${'x'.repeat(60)}`), looked: [] });
  assert.ok(long.length <= 300 && / And \d more\.$/.test(long), long);
});
