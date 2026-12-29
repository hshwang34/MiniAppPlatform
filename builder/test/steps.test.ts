// The builder that works in steps (docs/product/briefs/017-builder-in-steps.md), with agents that play back prepared work.
import './everything.ts';
import assert from 'node:assert/strict';
import { readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import type { AgentJob } from '../src/agent/types.ts';
import type { Checked, Checker, Step } from '../src/checks.ts';
import { widgetProblems } from '../src/check.ts';
import { drawingProblems, widgetOfApp } from '../src/drawing.ts';
import { jobInstructions } from '../src/jobs.ts';
import { instructions, readKit } from '../src/kit.ts';
import type { RunOptions } from '../src/run.ts';
import { Unchecked, type Guard, type Verdict } from '../src/safety/guard.ts';
import { closeSandbox } from '../src/sandbox.ts';
import type { Source } from '../src/source.ts';
import { Circles, runSteps } from '../src/steps.ts';
import { fileTools } from '../src/agent/files.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const PLAN = { decision: 'build' as const, summary: 'A list of books.', assumptions: ['One list'], statements: ['You can add a book', 'A book stays after a restart', 'You can take a book away'] };
const TECHNICAL = { saves: 'Books with a title.', drawing: 'The shelf.', edges: ['Two books with one title both stay.'], proofs: [1, 2, 3].map((statement) => ({ statement, how: 'Do it and look.' })) };
const APP = { 'src/App.tsx': "import { Shelf } from './Drawing';\nexport const App = () => <Shelf books={3} />;", 'src/Drawing.tsx': 'export const Shelf = ({ books }: { books: number }) => <p style={{ color: "#123456" }}>{books}</p>;' };
const WIDGET = { 'src/Widget.tsx': "import { Shelf } from './Drawing';\nexport const Widget = () => <Shelf books={3} />;", 'listing.json': '{"tagline":"Book list"}' };
const testsFor = (...names: string[]) => ({ 'scenario.json': JSON.stringify({ scenarios: names.map((name) => ({ name, data: 'empty', steps: [{ do: 'reload' }] })) }) });
const TESTS = testsFor(...PLAN.statements);

type Who = 'planner' | 'builder' | 'verifier' | 'finisher';
const who = (job: AgentJob): Who => {
  const has = (name: string) => job.tools.some((t) => t.name === name);
  return has('submit_technical_plan') ? 'planner' : has('run_tests') ? 'verifier' : has('not_possible') ? 'builder' : 'finisher';
};
/** An app breaks a test when App.tsx says "breaks <name>", and never opens when it says "closed". */
const checker = (seen: [Step, Source][] = []): Checker => ({
  async check(source, _signal, step = 'all'): Promise<Checked> {
    seen.push([step, source]);
    const app = source.get('src/App.tsx')!.toString(), png = new Uint8Array([1]);
    const names = (JSON.parse(source.get('scenario.json')!.toString()) as { scenarios: { name: string }[] }).scenarios.map((s) => s.name);
    const wrong: Checked['problems'] = app.includes('closed') ? [{ group: 'start', message: 'It does not open.' }]
      : step === 'app' ? [] : names.filter((name) => app.includes(`breaks ${name};`)).map((name) => ({ group: 'scenario' as const, message: `"${name}" at 08:00 in Auckland: step 1 fails.` }));
    if (!wrong.length && step === 'all' && source.get('src/Widget.tsx')?.toString().includes('ugly')) wrong.push({ group: 'widget', message: 'Widget: it is blank.' });
    if (wrong.length) return { passed: false, problems: wrong, ran: ['rules'], shots: [{ name: 'First screen, light', png }] };
    const unlisted = step === 'all' && !source.has('listing.json');
    return {
      passed: !unlisted, problems: unlisted ? [{ group: 'listing', message: 'No listing.' }] : [], ran: ['rules'], shots: [{ name: 'First screen, light', png }, { name: 'Widget, small', png }],
      tried: { proven: names, looked: [] }, app: { source, web: new Map([['index.html', Buffer.from('x')]]), manifest: {} as never, description: {} as never },
    };
  },
});

type Play = Partial<Record<Who, ((h: Hands, time: number) => Promise<void>) | undefined>>;
async function go(play: Play = {}, options: Partial<RunOptions> = {}, round: Partial<Round> | ((name: Who, time: number) => Partial<Round>) = {}) {
  const seen: [Step, Source][] = [], accepted: Source[] = [], order: Who[] = [], unproven: number[] = [], progress: string[] = [];
  const usual: Required<Play> = {
    planner: async (h) => void await h.call('submit_technical_plan', TECHNICAL),
    builder: (h) => h.write(APP), verifier: (h) => h.write(TESTS), finisher: (h) => h.write(WIDGET),
  };
  const agent = new ScriptedAgent((job) => {
    const name = who(job), time = order.filter((o) => o === name).length;
    order.push(name);
    return { act: (h) => (play[name] ?? usual[name]!)(h, time), ...(typeof round === 'function' ? round(name, time) : round) };
  });
  const report = await runSteps({
    guard: null, request: 'My books', plan: PLAN, agent, model: 'test', instructions: await instructions('AGENT.md'), start: await template(), checker: checker(seen),
    accept: async (app) => void accepted.push(app.source), onUnproven: (shots) => void unproven.push(shots.length), onProgress: (text) => void progress.push(text), ...options,
  });
  return { report, seen, accepted, order, agent, unproven, progress };
}
const text = (source: Source | undefined, path: string) => source?.get(path)?.toString();
const breaks = (name: string) => ({ ...APP, 'src/App.tsx': `${APP['src/App.tsx']}\n// breaks ${name};` });
const finding = (scenario: string, statement?: number) => ({ findings: [{ scenario, ...(statement ? { statement } : {}), expected: 'It works.', happened: 'It does not.' }] });

test('the four steps run in their order, and each is checked for what is there', async () => {
  const { report, seen, accepted, order, progress } = await go();
  assert.equal(report.outcome, 'ready', report.message);
  assert.deepEqual(order, ['planner', 'builder', 'verifier', 'finisher']);
  assert.deepEqual(seen.map(([step]) => step), ['app', 'proof', 'all']);
  assert.deepEqual(report.steps!.map((s) => s.step), ['plan', 'app', 'proof', 'finish']);
  assert.ok(!seen[1]![1].has('src/Widget.tsx'), 'the widget that every app starts with is not checked');
  assert.equal(text(accepted[0], 'src/Widget.tsx'), WIDGET['src/Widget.tsx']);
  assert.deepEqual(progress.filter((line) => /^Step/.test(line)), ['Step 1 of 4: thinking it through', 'Step 2 of 4: making the app', 'Step 3 of 4: proving that it works', 'Step 4 of 4: making its widget']);
  assert.ok(!report.unproven);
});

test('a step never begins before the one before it has passed', async () => {
  const none = await go({ planner: async () => {} });
  assert.deepEqual([none.report.outcome, new Set(none.order)], ['agent-failed', new Set(['planner'])]);
  const closed = await go({ builder: (h) => h.write({ ...APP, 'src/App.tsx': `${APP['src/App.tsx']} // closed` }) });
  assert.equal(closed.report.outcome, 'checks-failed');
  assert.ok(!closed.order.includes('verifier') && !closed.accepted.length);
  const broken = await go({ builder: (h) => h.write(breaks('You can add a book')), verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('You can add a book', 1)); } });
  assert.equal(broken.report.outcome, 'checks-failed');
  assert.ok(!broken.order.includes('finisher') && !broken.accepted.length);
  assert.deepEqual(broken.unproven, [1], 'the person can look at an app that opens');
  assert.ok(broken.report.unproven);
});

test('nobody sees pictures of an unproven app that the safety check did not let through', async () => {
  const stuck: Play = { builder: (h) => h.write(breaks('You can add a book')), verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('You can add a book', 1)); } };
  const guard = (atEnd: () => never | Verdict): Guard => ({ model: 'x', look: async (stage) => ({ verdict: stage === 'app' ? atEnd() : {}, costUsd: 0.01 }) });
  const harmful = await go(stuck, { guard: guard(() => ({ harm: 'deceive' })) });
  assert.deepEqual([harmful.report.outcome, harmful.unproven, harmful.report.unproven], ['declined', [], undefined]);
  const down = await go(stuck, { guard: guard(() => { throw new Unchecked(0); }) });
  assert.deepEqual([down.report.outcome, down.unproven], ['checks-failed', []]);
  assert.deepEqual((await go(stuck, { guard: guard(() => ({})) })).unproven, [1]);
});

test('the technical plan has to cover every statement', async () => {
  await go({ planner: async (h) => {
    const missing = await h.call('submit_technical_plan', { ...TECHNICAL, proofs: [{ statement: 1, how: 'Look.' }] });
    assert.ok(missing.isError);
    assert.match(missing.text, /2\. A book stays after a restart/);
    assert.match((await h.call('submit_technical_plan', { ...TECHNICAL, proofs: [...TECHNICAL.proofs, { statement: 9, how: 'Look.' }] })).text, /no number 9/);
    assert.ok(!(await h.call('submit_technical_plan', TECHNICAL)).isError);
  } });
});

test('nobody can change a file that is not theirs, whatever they write', async () => {
  const { report, seen, accepted } = await go({
    builder: (h) => h.write({ ...APP, 'scenario.json': 'the builder was here', 'listing.json': 'here too' }),
    verifier: (h) => h.write({ ...TESTS, 'src/App.tsx': 'the verifier was here', 'src/new.ts': 'export {};' }),
    finisher: (h) => h.write({ ...WIDGET, 'src/Drawing.tsx': 'the finisher was here' }),
  });
  assert.equal(report.outcome, 'ready', report.message);
  for (const [, source] of seen) assert.ok(![...source.values()].some((bytes) => /was here|here too/.test(bytes.toString())));
  assert.equal(text(accepted[0], 'src/App.tsx'), APP['src/App.tsx']);
  assert.ok(!accepted[0]!.has('src/new.ts'));
});

test('the file tools refuse what is not part of the job', async (t) => {
  const folder = await tempFolder(t);
  await writeFile(join(folder, 'app.json'), '{}');
  const tools = fileTools(folder, (path) => path === 'scenario.json');
  const write = tools.find((tool) => tool.name === 'write_file')!;
  assert.ok(!(await write.run({ path: 'scenario.json', content: '{}' })).isError);
  assert.match((await write.run({ path: 'app.json', content: 'x' })).text, /not part of your job/);
  assert.match((await tools.find((tool) => tool.name === 'edit_file')!.run({ path: 'app.json', edits: [{ old: '{', new: 'x' }] })).text, /not part of your job/);
  assert.equal(await readFile(join(folder, 'app.json'), 'utf8'), '{}');
});

test('the verifier hears nothing from the builder, not even when a test is disputed', async () => {
  const SECRET = 'I am sure that this is right';
  const { agent, report } = await go({
    builder: async (h, time) => {
      await h.write(time ? APP : breaks('You can add a book'));
      if (time) await h.call('dispute_test', { scenario: 'You can take a book away', because: SECRET });
    },
    verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('You can add a book', 1)); },
  });
  assert.equal(report.outcome, 'ready', report.message);
  const jobs = agent.jobs.filter((job) => who(job) === 'verifier');
  assert.equal(jobs.length, 2);
  assert.match(jobs[1]!.request, /These tests are disputed:\n- You can take a book away/);
  for (const job of jobs) assert.ok(!job.request.includes(SECRET) && !job.resume);
  assert.equal(new Set(agent.jobs.map((job) => job.folder)).size, agent.jobs.length, 'each works in a folder of its own');
});

test('a verifier whose tests could not run is told so, and not that it was wrong', async () => {
  let said = '';
  const usual = checker(), small = { group: 'layout' as const, message: 'button "Add" is 20 by 20.' };
  await go({ verifier: async (h) => { await h.write(TESTS); said ||= (await h.call('report_findings', finding('You can add a book', 1))).text; } }, {
    checker: { check: async (source, signal, step) => (step === 'proof' ? { passed: false, problems: [small], ran: ['rules'], shots: [] } : usual.check(source, signal, step)) },
  });
  assert.doesNotMatch(said, /did not fail/);
  assert.match(said, /The fixed checks already refuse this app.*20 by 20/);
});

test('a finding counts only when it fails again, and one that breaks no statement holds nothing up', async () => {
  const { report, order, accepted } = await go({
    builder: (h) => h.write(breaks('The title is centered')),
    verifier: async (h) => {
      await h.write(testsFor(...PLAN.statements, 'The title is centered'));
      const made = await h.call('report_findings', finding('You can add a book', 1));
      assert.ok(made.isError);
      assert.match(made.text, /did not fail when the tests ran again/);
      assert.ok(!(await h.call('report_findings', finding('The title is centered'))).isError);
      assert.match((await h.call('report_findings', finding('The title is centered', 7))).text, /no number 7/);
    },
  });
  assert.equal(report.outcome, 'ready', report.message);
  assert.ok(order.filter((name) => name === 'builder').length === 1, 'nothing was repaired');
  assert.deepEqual(report.notes, ['The title is centered: It does not.']);
  assert.doesNotMatch(text(accepted[0], 'scenario.json')!, /centered/);
});

test('a finding goes to the builder with what was seen, and the same tests then judge the repair', async () => {
  const { report, agent, order } = await go({
    builder: (h, time) => h.write(time ? APP : breaks('A book stays after a restart')),
    verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('A book stays after a restart', 2)); },
  });
  assert.equal(report.outcome, 'ready', report.message);
  assert.deepEqual(order, ['planner', 'builder', 'verifier', 'builder', 'finisher']);
  assert.match(agent.jobs[3]!.request, /"A book stays after a restart" \(statement 2\)\. Expected: It works\./);
});

test('a test that fails without a finding is asked about before the builder is', async () => {
  const { report, order, agent } = await go({
    builder: (h) => h.write(breaks('Wrong button')),
    verifier: (h, time) => h.write(time ? TESTS : testsFor(...PLAN.statements, 'Wrong button')),
  });
  assert.equal(report.outcome, 'ready', report.message);
  assert.deepEqual(order, ['planner', 'builder', 'verifier', 'verifier', 'finisher']);
  assert.match(agent.jobs[3]!.request, /reported no finding/);
});

test('after two repairs of the same problem the technical plan is written anew, and the agreed plan stays word for word', async () => {
  const agreed = JSON.stringify(PLAN);
  const { report, order, agent } = await go({
    planner: async (h, time) => void await h.call('submit_technical_plan', { ...TECHNICAL, saves: time ? 'Another way.' : 'The first way.' }),
    builder: async (h) => h.write(h.job.request.includes('Another way.') ? APP : breaks('You can add a book')),
    verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('You can add a book', 1)); },
  });
  assert.equal(report.outcome, 'ready', report.message);
  assert.deepEqual(order, ['planner', 'builder', 'verifier', 'builder', 'builder', 'planner', 'builder', 'finisher']);
  assert.match(agent.jobs[5]!.request, /these problems are still there:\n\[scenario\] "You can add a book"/);
  assert.equal(report.rewrites, 1);
  assert.equal(JSON.stringify(report.plan), agreed);
});

test('a problem that a new plan does not solve is asked about, and is never repaired more than twice in a row', () => {
  const problem = [{ group: 'scenario' as const, message: '"A" at 08:00: step 3 fails.' }], other = [{ group: 'layout' as const, message: 'Too pale.' }];
  const circles = new Circles(2);
  assert.deepEqual([1, 2, 3, 4].map(() => circles.next(problem, true)), ['repair', 'repair', 'rethink', 'ask']);
  const changing = new Circles(2);
  assert.deepEqual([problem, other, problem, other].map((p) => changing.next(p, true)), ['repair', 'repair', 'repair', 'repair']);
  const spent = new Circles(2);
  assert.deepEqual([1, 2, 3].map(() => spent.next(problem, false)), ['repair', 'repair', 'ask']);
});

/** Runs until the limit in one step, then again, as a person's next try does. */
async function twice(t: TestContext, stopsAt: Who, change: Partial<RunOptions> = {}) {
  const home = await tempFolder(t), run = (n: number) => join(home, String(n));
  const first = await go({}, { keepIn: run(1) }, (name) => (name === stopsAt ? { reason: 'error', costUsd: 1 } : { costUsd: 0.1 }));
  const second = await go({}, { keepIn: run(2), earlier: [join(run(1), 'steps')], ...change }, { costUsd: 0.1 });
  return { first, second, home };
}

test('after a stop in any step, the next try goes on from the last checkpoint and pays for nothing twice', async (t) => {
  const all: Who[] = ['planner', 'builder', 'verifier', 'finisher'];
  for (const [i, name] of all.slice(0, 3).entries()) {
    const { first, second } = await twice(t, name);
    assert.equal(first.report.outcome, 'agent-failed');
    assert.equal(second.report.outcome, 'ready', second.report.message);
    assert.deepEqual(second.order, all.slice(i), `after a stop in ${name}`);
    assert.equal(second.report.steps!.filter((s) => s.from === 'earlier').length, i);
    assert.ok(second.report.estimatedCostUsd <= 0.1 * (4 - i) + 1e-9);
  }
  // An app that is proven is not lost to a stop while its widget is made.
  const { first } = await twice(t, 'finisher');
  assert.equal(first.report.outcome, 'ready');
  assert.ok(first.report.withoutWidget && first.accepted.length === 1);
});

test('a checkpoint is only gone on from for the same request, and never when it was damaged or the app was turned away', async (t) => {
  const other = await twice(t, 'verifier', { request: 'My records' });
  assert.deepEqual(other.second.order, ['planner', 'builder', 'verifier', 'finisher']);
  const { home } = await twice(t, 'verifier'), steps = join(home, '1/steps');
  const [, newest] = (await readdir(steps)).sort();
  await writeFile(join(steps, newest!, 'source/src/App.tsx'), 'changed by hand');
  const damaged = await go({}, { earlier: [steps] });
  assert.deepEqual(damaged.order, ['builder', 'verifier', 'finisher'], 'it goes on from the one before');
  await writeFile(join(steps, 'void'), '');
  assert.equal((await go({}, { earlier: [steps] })).order.length, 4);
  await rm(join(steps, 'void'));
});

test('an app from an earlier try that no longer passes is mended by the builder, and not written anew', async (t) => {
  const { home } = await twice(t, 'verifier');
  const strict: Checker = { async check(source, signal, step) {
    const result = await checker().check(source, signal, step);
    return text(source, 'src/App.tsx')!.includes('mended') ? result : { passed: false, problems: [{ group: 'rules', message: 'Something new is asked for.' }], ran: ['rules'], shots: [] };
  } };
  const { report, agent, order } = await go({ builder: (h) => h.write({ 'src/App.tsx': `${APP['src/App.tsx']} // mended` }) }, { earlier: [join(home, '1/steps')], checker: strict });
  assert.equal(report.outcome, 'ready', report.message);
  assert.deepEqual(order, ['builder', 'verifier', 'finisher']);
  assert.match(agent.jobs[0]!.request, /with these problems:\n\[rules\] Something new is asked for/);
});

test('an app that is turned away leaves nothing to go on from', async (t) => {
  const home = await tempFolder(t), keepIn = join(home, '1');
  const { report } = await go({ builder: async (h) => { await h.call('decline', { reason: 'That is not something I make.' }); await new Promise(() => {}); } }, { keepIn });
  assert.equal(report.outcome, 'declined');
  assert.equal((await go({}, { earlier: [join(keepIn, 'steps')] })).order.length, 4);
});

test('when the agreed plan cannot be kept, the person is asked', async () => {
  const { report, accepted } = await go({ planner: async (h) => { await h.call('not_possible', { reason: 'It can’t ring.', summary: 'A quiet list.', statements: ['a', 'b', 'c'] }); await new Promise(() => {}); } });
  assert.equal(report.outcome, 'not-possible');
  assert.match(report.message, /can’t ring.*A quiet list\. Shall I make that instead/);
  assert.equal(accepted.length, 0);
});

test('no step can spend what a later one needs, and the whole stays within the limit', async () => {
  const { agent } = await go({}, { limits: { costUsd: 3.5, reviewUsd: 0.5 } }, { costUsd: 0.2 });
  const given = agent.jobs.map((job) => Math.round(job.limits.costUsd * 100) / 100);
  assert.deepEqual(given, [0.6, 1.75, 2.3, 2.4]);
  const dear = await go({}, { limits: { costUsd: 1.5, reviewUsd: 0.5 } }, { costUsd: 0.65, reason: 'cost' });
  assert.equal(dear.report.outcome, 'limit');
  assert.ok(dear.report.estimatedCostUsd <= 1.5);
});

test('an agent that is cut off in the middle of a last touch loses only that touch', async () => {
  const { report, accepted } = await go({ builder: async (h) => { await h.write(APP); await h.call('check_app'); await h.write({ 'src/App.tsx': `${APP['src/App.tsx']} // closed` }); } }, {}, (name) => (name === 'builder' ? { reason: 'cost', costUsd: 0.5 } : {}));
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(text(accepted[0], 'src/App.tsx'), APP['src/App.tsx']);
});

test('what passed before the money ran out is handed over: the widget, and the tests', async () => {
  const cut = (at: Who) => go({
    finisher: async (h) => { await h.write(WIDGET); await h.call('check_app'); if (at === 'finisher') await h.write({ 'src/Widget.tsx': 'half a wid' }); },
    verifier: async (h) => { await h.write(TESTS); await h.call('run_tests'); if (at === 'verifier') await h.write(testsFor('Half a test')); },
    builder: (h) => h.write(breaks('Half a test')),
  }, {}, (name) => (name === at ? { reason: 'cost', costUsd: 0.4 } : {}));
  const widget = await cut('finisher');
  assert.deepEqual([widget.report.outcome, widget.report.withoutWidget, widget.report.unlisted], ['ready', undefined, undefined], widget.report.message);
  assert.equal(text(widget.accepted[0], 'src/Widget.tsx'), WIDGET['src/Widget.tsx']);
  const tests = await cut('verifier');
  assert.equal(tests.report.outcome, 'ready', tests.report.message);
  assert.equal(text(tests.accepted[0], 'scenario.json'), TESTS['scenario.json']);
});

test('a widget or listing that never passes does not cost the app', async () => {
  const ugly = await go({ finisher: (h) => h.write({ ...WIDGET, 'src/Widget.tsx': `${WIDGET['src/Widget.tsx']} // ugly` }) });
  assert.equal(ugly.report.outcome, 'ready');
  assert.ok(ugly.report.withoutWidget && !ugly.report.unlisted, 'its listing is kept');
  assert.ok(!ugly.accepted[0]!.has('src/Widget.tsx') && ugly.accepted[0]!.has('listing.json'));
  const unlisted = await go({ finisher: (h) => h.write({ 'src/Widget.tsx': WIDGET['src/Widget.tsx'] }) });
  assert.equal(unlisted.report.outcome, 'ready');
  assert.ok(unlisted.report.unlisted && !unlisted.report.withoutWidget && unlisted.accepted[0]!.has('src/Widget.tsx'));
});

test('the drawing is shared: the screen and the widget use it, and the widget brings no color or font of its own', async () => {
  const kit = await readKit(), base = withFiles(await template(), { ...APP, ...WIDGET });
  const said = (files: Record<string, string>) => [...drawingProblems(withFiles(base, files)), ...widgetOfApp(withFiles(base, files), kit)].map((p) => p.message).join('\n');
  assert.equal(said({}), '');
  assert.equal(said({ 'src/Drawing.tsx': 'export const Shelf = ({ records }: { records: number }) => <p>{records} blocks</p>;', 'src/App.tsx': APP['src/App.tsx'].replace('books', 'records'), 'src/Widget.tsx': WIDGET['src/Widget.tsx'].replace('books', 'records') }), '', 'a word is no call');
  assert.match(said({ 'src/App.tsx': 'export const App = () => null;' }), /No part of the screen uses/);
  assert.match(said({ 'src/Drawing.tsx': "import { useState } from 'react';\nexport const Shelf = () => { useState(1); return null; };" }), /uses useState/);
  assert.match(said({ 'src/Widget.tsx': 'export const Widget = () => <p>3</p>;' }), /doesn't use the app's drawing/);
  assert.match(widgetProblems(base, { dataTypes: [{}] } as never).join(), /reads nothing that is saved/, 'the drawing alone reads nothing');
  assert.equal(said({ 'src/widget.css': '.w { fill: url(#face); mask: url("#bed"); }' }), '', 'the name of a part of a picture is no color');
  assert.match(said({ 'src/widget.css': '.w { color: #ff0000; font-family: Papyrus; }' }), /#ff0000[\s\S]*papyrus/);
  assert.equal(said({ 'src/widget.css': '.w { color: #123456; font-family: var(--text-font); }' }), '');
});

test('each agent reads its own job and only the parts it needs', async () => {
  const all = await instructions('AGENT.md'), kit = await readKit();
  const of = Object.fromEntries(await Promise.all((['planner', 'builder', 'verifier', 'finisher'] as const).map(async (role) => [role, await jobInstructions(role, all, kit)] as const)));
  assert.match(of.builder!, /## The screen\n/);
  assert.doesNotMatch(of.builder!, /## (scenario|listing)\.json|## The widget|## Order of work/);
  assert.match(of.verifier!, /## scenario\.json\n/);
  assert.match(of.finisher!, /## The widget\n[\s\S]*## listing\.json/);
  assert.doesNotMatch(of.finisher!, /Find the world|call `choose_world`/);
  for (const text of Object.values(of)) {
    assert.ok(text.length < all.length);
    assert.doesNotMatch(text, /\{\{(?:blocks|widget|safety|own|text|#|\/)/);
  }
});

test('whoever tests an app after a repair knows the agreed plan', async () => {
  const { report, agent } = await go({
    // The repair breaks something else, which no finding covers.
    builder: (h, time) => h.write(breaks(time ? 'You can take a book away' : 'You can add a book')),
    verifier: async (h, time) => { await h.write(TESTS); if (!time) await h.call('report_findings', finding('You can add a book', 1)); },
  });
  assert.equal(report.outcome, 'checks-failed');
  const jobs = agent.jobs.filter((job) => who(job) === 'verifier');
  assert.ok(jobs.length >= 2);
  for (const job of jobs) assert.ok(job.resume || PLAN.statements.every((statement) => job.request.includes(statement)), job.request);
});

test('the test of an agreed statement is never dropped, also when its number was forgotten', async () => {
  const { report, accepted } = await go({
    builder: (h) => h.write(breaks('You can add a book')),
    verifier: async (h) => {
      await h.write(TESTS);
      const told = await h.call('report_findings', finding('You can add a book'));
      assert.match(told.text, /with its number/);
    },
  });
  assert.deepEqual([report.outcome, accepted.length], ['checks-failed', 0]);
});

test('a wish that is only about the widget leaves the app as it is, and no version is made when nothing changed', async () => {
  const before = withFiles(await template(), { ...APP, ...TESTS, 'src/Widget.tsx': `${WIDGET['src/Widget.tsx']} // the old one` });
  const change = { start: before, hasEarlier: true };
  const { report, accepted } = await go({ builder: async () => {}, verifier: async () => {} }, change);
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(text(accepted[0], 'src/App.tsx'), APP['src/App.tsx']);
  assert.equal(text(accepted[0], 'src/Widget.tsx'), WIDGET['src/Widget.tsx']);
  const nothing = await go({ builder: async () => {}, verifier: async () => {}, finisher: async () => {} }, change);
  assert.deepEqual([nothing.report.outcome, nothing.accepted.length], ['checks-failed', 0]);
});

test('tests that were begun when the money ran out are gone on with, together with the repairs made for them', async (t) => {
  const home = await tempFolder(t);
  const first = await go({
    builder: async (h, time) => { await h.write(time ? { ...APP, 'src/App.tsx': `${APP['src/App.tsx']} // repaired` } : breaks('You can add a book')); if (time) await h.call('check_app'); },
    verifier: async (h) => { await h.write(TESTS); await h.call('report_findings', finding('You can add a book', 1)); },
  }, { keepIn: join(home, '1') }, (name, time) => (name === 'builder' && time ? { reason: 'error' } : {}));
  assert.equal(first.report.outcome, 'agent-failed');
  const second = await go({ verifier: async () => {} }, { earlier: [join(home, '1/steps')] });
  assert.equal(second.report.outcome, 'ready', second.report.message);
  assert.deepEqual(second.order, ['verifier', 'finisher']);
  assert.match(second.agent.jobs[0]!.request, /tests that were begun in a try before/);
  assert.match(text(second.accepted[0], 'src/App.tsx')!, /repaired/);
});
