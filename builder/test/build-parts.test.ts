// Each part of a build by itself. test/run.test.ts tries them together.
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { test, type TestContext } from 'node:test';
import type { AgentEvent, CodingAgent } from '../src/agent/types.ts';
import { readKit } from '../src/app/kit.ts';
import { WIDGET, type Source } from '../src/app/source.ts';
import { AppCheck, readStarter } from '../src/build/app-check.ts';
import { readCheckpoint } from '../src/build/checkpoint.ts';
import { Costs } from '../src/build/costs.ts';
import { HandOver, type Working } from '../src/build/hand-over.ts';
import { LIMITS, type RunOptions } from '../src/build/options.ts';
import { Stop, type Report } from '../src/build/report.ts';
import { RunFolder } from '../src/build/run-folder.ts';
import { buildTools } from '../src/build/tools.ts';
import { Talk } from '../src/build/turn.ts';
import type { Checked } from '../src/check/result.ts';
import type { Guard } from '../src/safety/guard.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

const PLAN = { decision: 'build' as const, summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] };
const newReport = (): Report => ({
  outcome: 'agent-failed',
  message: '',
  request: 'A list',
  agent: 'none',
  model: 'test',
  instructions: '',
  plan: PLAN,
  checks: [],
  estimatedCostUsd: 0,
  startedAt: new Date().toISOString(),
  seconds: 0,
});
const passed = (source: Source): Checked & { app: NonNullable<Checked['app']> } => ({
  passed: true,
  problems: [],
  ran: ['rules'],
  shots: [],
  app: { source, web: new Map(), manifest: {} as never, description: {} as never },
});
const silent: CodingAgent = { name: 'none', async *run() {} };

async function desk(t: TestContext, options: Partial<RunOptions> = {}) {
  const start = await template(),
    report = newReport(),
    costs = new Costs({ ...LIMITS, costUsd: 1, reviewUsd: 0 });
  const keepIn = join(await tempFolder(t), 'kept'),
    looked: Source[] = [],
    accepted: Source[] = [];
  const all: RunOptions = {
    request: 'A list',
    agent: silent,
    model: 'test',
    instructions: '',
    start,
    guard: null,
    plan: PLAN,
    checker: {
      async check(source) {
        looked.push(source);
        return passed(source);
      },
    },
    accept: async (app) => void accepted.push(app.source),
    ...options,
  };
  const folder = await RunFolder.create({ start, keepIn, report, costs, locked: () => undefined });
  t.after(() => folder.close().catch(() => {})); // Some tests have closed it.
  await mkdir(folder.work);
  await folder.fill(await readKit());
  const signal = new AbortController().signal;
  const check = new AppCheck({
    options: all,
    report,
    uses: {},
    kit: await readKit(),
    starter: await readStarter(),
    folder,
    first: undefined,
    ownWidget: true,
    signal,
    onResult() {},
  });
  return { options: all, start, report, costs, keepIn, folder, check, signal, looked, accepted };
}
const write = (d: { folder: RunFolder }, path: string, text: string) => writeFile(join(d.folder.work, path), text);

test('the folder saves what was written once it cost something, and is gone at the end', async (t) => {
  const d = await desk(t);
  await d.folder.saveIfPaid();
  assert.equal(await readCheckpoint(d.keepIn), undefined, 'nothing was paid for yet');
  await write(d, 'src/App.tsx', 'half');
  d.costs.budget.reserve(0.2)!(0.2);
  await d.folder.saveIfPaid();
  const saved = (await readCheckpoint(d.keepIn))!;
  assert.equal(saved.files!.get('src/App.tsx')!.toString(), 'half');
  assert.equal(saved.spentUsd, 0.2);
  await d.folder.close();
  assert.ok(!existsSync(dirname(d.folder.work)));
  assert.equal(d.report.saved, true);
  assert.equal(await readFile(join(d.keepIn, 'work/src/App.tsx'), 'utf8'), 'half');
});

test('what a build cost is the larger of the two counts, and the safety check comes on top', () => {
  const costs = new Costs({ ...LIMITS, costUsd: 5, reviewUsd: 1 });
  costs.budget.reserve(2)!(2);
  costs.agentUsd = 1.5;
  costs.safetyUsd = 0.25;
  assert.equal(costs.totalUsd, 2.25);
  assert.equal(costs.leftUsd, 1.75);
});

test('a check leaves the widget out while the app is made, and is not run twice for the same files', async (t) => {
  const d = await desk(t);
  assert.match((await d.check.run(false)).problems[0]!.message, /^Nothing in the app has been changed/);
  assert.equal(d.looked.length, 0);
  await write(d, 'src/App.tsx', 'mine');
  assert.ok((await d.check.run(false)).passed);
  assert.ok(!d.looked[0]!.has(WIDGET));
  assert.equal((await d.check.run(true)).repeated, true);
  assert.equal(d.looked.length, 1);
  d.check.toWidget();
  assert.match((await d.check.run(true)).problems[0]!.message, /is still the one that every app starts with/);
  assert.deepEqual(
    d.report.checks.map((c) => c.passed),
    [false, true, true, false],
  );
});

test('a kept file is put back in the copy that is checked', async (t) => {
  const kept: Source = new Map([['src/theme.css', Buffer.from('agreed')]]);
  const d = await desk(t, { kept });
  await write(d, 'src/App.tsx', 'mine');
  await write(d, 'src/theme.css', 'changed');
  const seen = await d.check.run(true);
  assert.ok(seen.passed);
  assert.equal(d.looked[0]!.get('src/theme.css')!.toString(), 'agreed');
});

test('check_app stops answering when its checks are used up, and a new part has its own', async (t) => {
  const d = await desk(t);
  await write(d, 'src/App.tsx', 'mine');
  const tools = buildTools({
    options: d.options,
    report: d.report,
    uses: {},
    check: d.check,
    checks: 1,
    first: undefined,
    ownWidget: true,
    signal: d.signal,
    stop() {},
  });
  assert.deepEqual(
    tools.map((tool) => tool.name),
    ['not_possible', 'decline', 'check_app'],
  );
  const checkApp = tools.at(-1)!;
  assert.match((await checkApp.run({})).text, /^All checks passed/);
  assert.match((await checkApp.run({})).text, /^No checks are left/);
  d.check.toWidget();
  assert.doesNotMatch((await checkApp.run({})).text, /^No checks are left/);
});

test('a turn that ran out of money is only an end when no check had passed', async (t) => {
  const ending = (event: Partial<Extract<AgentEvent, { type: 'finished' }>>): CodingAgent => ({
    name: 'ends',
    async *run() {
      yield { type: 'finished', reason: 'done', session: 's', costUsd: 0.1, ...event };
    },
  });
  const talk = async (agent: CodingAgent, looks: boolean) => {
    const d = await desk(t, { agent });
    await write(d, 'src/App.tsx', 'mine');
    if (looks) await d.check.run(false);
    return new Talk({
      ...d,
      limits: { ...LIMITS, costUsd: 1 },
      instructions: '',
      tools: [],
      first: undefined,
      interrupted() {},
    }).turn('Go', []);
  };
  assert.deepEqual(await talk(ending({}), false), {});
  assert.equal((await talk(ending({ reason: 'cost' }), true)).unpaid?.outcome, 'limit');
  await assert.rejects(talk(ending({ reason: 'cost' }), false), (e) => e instanceof Stop && e.outcome === 'limit');
  await assert.rejects(talk(ending({ costUsd: 2 }), true), /it passed the limit of \$1\.00\. \$2\.00 was spent/);
  await assert.rejects(
    talk(ending({ reason: 'error', detail: 'line dead' }), true),
    /The AI service stopped.*\(line dead\)/,
  );
});

test('no app gets out without its safety check, and its listing outlives a widget that fails', async (t) => {
  const looks = (harm: 'violence' | undefined): Guard =>
    ({
      model: 'g',
      look: async () => ({ verdict: harm ? { harm, instead: null } : {}, costUsd: 0.01 }),
    }) as unknown as Guard;
  const d = await desk(t),
    source = withFiles(d.start, { 'listing.json': 'new' });
  const working: Working = {
    result: passed(d.start),
    plan: PLAN,
    lacks: [{ group: 'listing', message: 'None.' }],
    noWidget: ['None.'],
  };
  const turned = new HandOver({ ...d.options, guard: looks('violence') }, d.report, d.costs);
  turned.working = working;
  await assert.rejects(turned.now(), (e) => e instanceof Stop && e.outcome === 'declined');
  assert.equal(d.accepted.length, 0);
  assert.equal(d.costs.safetyUsd, 0.01, 'also a look that says no is paid for');
  const out = new HandOver({ ...d.options, guard: looks(undefined) }, d.report, d.costs);
  out.working = working;
  out.takeListing(source, {
    passed: false,
    problems: [{ group: 'listing', message: 'Too long.' }],
    ran: ['rules', 'widget'],
    shots: [],
  });
  assert.ok(out.working.lacks, 'a listing with a problem is not taken');
  out.takeListing(source, {
    passed: false,
    problems: [{ group: 'widget', message: 'Blank.' }],
    ran: ['rules', 'widget'],
    shots: [],
  });
  await out.now();
  assert.equal(d.accepted[0]!.get('listing.json')!.toString(), 'new');
  assert.equal(d.report.message, 'The app passed every check. It has no widget yet.');
});
