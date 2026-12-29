// The builder opens its unfinished app and does a few steps in it. Real builds and a real browser, no AI.
import assert from 'node:assert/strict';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import { AppChecker } from '../src/check.ts';
import type { Checker, Tryout } from '../src/checks.ts';
import { runBuilder, type RunOptions } from '../src/run.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect, type Source } from '../src/source.ts';
import { MOST_TRIES } from '../src/tryout.ts';
import { template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const app = books.get('src/App.tsx')!.toString();
const unfinished: Source = new Map([...books].filter(([path]) => !['scenario.json', 'listing.json', 'src/Widget.tsx'].includes(path)));
const identity = { id: 'dev.miniapp.made.books', versionCode: 1 };
const never = new AbortController().signal;
const ADD = [{ do: 'type' as const, label: 'Title', text: 'Emma' }, { do: 'tap' as const, role: 'button' as const, name: 'Add' }];

test('an app without scenarios, listing and widget is opened, used and shown', async () => {
  const checker = new AppChecker({ identity });
  const first = await checker.tryOut(unfinished, { data: 'empty', steps: [...ADD, { do: 'reload' }, { do: 'expectText', text: 'Emma' }] }, never);
  if (process.env.KEEP) await writeFile(process.env.KEEP, first.png!);
  assert.equal(first.wrong, false, first.text);
  assert.match(first.text, /1\. type "Title" "Emma": done\n2\. tap .*: done\n3\. reload: done\n4\. expectText "Emma": done\nThe screen now says:\n[\s\S]*Emma/);
  assert.deepEqual([...first.png!.slice(1, 4)], [...Buffer.from('PNG')]);

  // The same files again: no new build, and nothing that was saved before.
  const from = Date.now();
  const again = await checker.tryOut(unfinished, { data: 'empty', steps: [{ do: 'tap', role: 'button', name: 'Not there' }, { do: 'reload' }] }, never);
  assert.ok(Date.now() - from < 15_000);
  assert.equal(again.wrong, true);
  assert.match(again.text, /1\. tap "button" "Not there": There is no button named "Not there"[\s\S]*1 more step was not done/);
  assert.doesNotMatch(again.text, /Emma/);
});

test('what is wrong with the app or the request is said in words', async () => {
  const checker = new AppChecker({ identity });
  const broken = await checker.tryOut(withFiles(unfinished, { 'src/App.tsx': `${app}\nconst n: number = 'x';` }), { data: 'empty', steps: [] }, never);
  assert.equal(broken.wrong, true);
  assert.match(broken.text, /src\/App\.tsx.*not assignable/);
  const crashes = await checker.tryOut(withFiles(unfinished, { 'src/App.tsx': 'export const App = () => { throw new Error(\'No shelf\'); };' }), { data: 'examples', steps: [] }, never);
  assert.equal(crashes.wrong, true);
  assert.match(crashes.text, /Problem: .*No shelf/);
  assert.match((await checker.tryOut(unfinished, { data: 'empty', steps: [{ do: 'callTool', tool: 'nothing', input: {} }] }, never)).text, /^nothing is not in app\.json/);
});

const PLAN = { decision: 'build', summary: 'A list', assumptions: ['One list'], statements: ['You can add', 'It stays', 'It counts'] };
const fake = (tried: Source[]): Checker => ({
  check: async (source) => ({ passed: true, problems: [], ran: ['rules'], shots: [], app: { source, web: new Map(), manifest: {} as never, description: {} as never } }),
  tryOut: async (source): Promise<Tryout> => { tried.push(source); return { text: 'It works.', wrong: false, png: new Uint8Array([1]) }; },
});
const go = async (act: (h: Hands) => Promise<void>, options: Partial<RunOptions> = {}) => {
  const accepted: Source[] = [], agent = new ScriptedAgent([{ act }]);
  const report = await runBuilder({
    guard: null, request: 'Make a list', agent, model: 'test', instructions: 'Be good', start: await template(), checker: fake([]), widget: false, tryOut: true,
    accept: async (done) => void accepted.push(done.source), ...options,
  });
  return { report, accepted, agent };
};
const TRY = { data: 'empty', steps: [] };

test('trying is no check: it comes after the plan, is limited, and never passes an app', async () => {
  const tried: Source[] = [];
  const { report, accepted, agent } = await go(async (h) => {
    assert.match((await h.call('try_app', TRY)).text, /submit_plan first/);
    await h.call('submit_plan', PLAN);
    assert.equal((await h.call('try_app', { data: 'empty', steps: [{ do: 'run', code: 'x' }] })).isError, true);
    const both = await Promise.all([h.call('try_app', TRY), h.call('try_app', TRY)]);
    assert.deepEqual(both.map((r) => !!r.isError).sort(), [false, true]);
    assert.deepEqual(both.find((r) => !r.isError)!.images, [new Uint8Array([1])]);
    for (let i = 1; i < MOST_TRIES; i++) assert.ok(!(await h.call('try_app', TRY)).isError);
    assert.match((await h.call('try_app', TRY)).text, /No tries are left/);
  }, { checker: fake(tried) });
  assert.equal(tried.length, MOST_TRIES);
  assert.equal(report.tries, MOST_TRIES);
  // Nothing was written, so all those good tries must not become an app.
  assert.equal(report.outcome, 'checks-failed');
  assert.equal(accepted.length, 0);
  assert.match(agent.jobs[0]!.instructions, /## Trying one thing/);
});

test('a file the person agreed to is tried as it was agreed, and without the switch there is no such tool', async () => {
  const tried: Source[] = [];
  await go(async (h) => {
    await h.call('submit_plan', PLAN);
    await h.write({ 'src/App.tsx': 'good', 'src/design.css': 'mine' });
    await h.call('try_app', TRY);
  }, { checker: fake(tried), kept: new Map([['src/design.css', Buffer.from('agreed')]]) });
  assert.deepEqual([tried[0]!.get('src/design.css')!.toString(), tried[0]!.get('src/App.tsx')!.toString()], ['agreed', 'good']);

  const { agent } = await go(async (h) => { await h.call('submit_plan', PLAN); await h.write({ 'src/App.tsx': 'good' }); }, { tryOut: false });
  assert.ok(!agent.jobs[0]!.tools.some((tool) => tool.name === 'try_app'));
  assert.doesNotMatch(agent.jobs[0]!.instructions, /Trying one thing/);
});
