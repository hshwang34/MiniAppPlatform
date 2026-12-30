import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { fauxAssistantMessage } from '@earendil-works/pi-ai/providers/faux';
import { PiAgent } from '../src/agent/pi.ts';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import { Ai } from '../src/ai/ai.ts';
import { BROKEN, GOOD } from '../src/benchmark/apps.ts';
import {
  counted,
  gradeApps,
  handedBy,
  locked,
  makeApps,
  readRun,
  saveRun,
  type Call,
  type Result,
  type Run,
} from '../src/benchmark/bench.ts';
import { BRIEFS, handOver, SHELF, type Brief } from '../src/benchmark/briefs.ts';
import { gradeListing, readListing, type Listing } from '../src/benchmark/listing.ts';
import { compare, doubts, MEASURES, sayDifference, spread } from '../src/benchmark/compare.ts';
import { grade, type Grader } from '../src/benchmark/grade.ts';
import { changed, reasons, table, writeReport } from '../src/benchmark/report.ts';
import { build, selfTest } from '../src/benchmark/selftest.ts';
import { Budget } from '../src/ai/budget.ts';
import type { Checked, Checker } from '../src/check/result.ts';
import { collect, type Source } from '../src/app/source.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { standIn } from './fixtures.ts';
import { forWidget, ownWidget, tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const chores = BRIEFS.find((b) => b.id === 'chores')!;
const cost = MEASURES.find((m) => m.name === 'Cost')!;
const passed = MEASURES.find((m) => m.name === 'Checks passed')!;

test('twelve briefs are handed over as the designer would, and four are held back', async () => {
  assert.equal(BRIEFS.length, 12);
  assert.equal(BRIEFS.filter((b) => b.heldBack).length, 4);
  assert.equal(new Set(BRIEFS.map((b) => b.id)).size, 12);
  for (const brief of BRIEFS) {
    const handed = await handOver(brief); // This also refuses a draft that breaks the house style.
    for (const text of brief.plan.statements) assert.ok(handed.request.includes(text), `${brief.id}: ${text}`);
    assert.equal(!!handed.design, !brief.base, `${brief.id}: a new app comes with a drawing`);
    assert.equal(handed.hash, (await handOver(brief)).hash, `${brief.id} is the same every time`);
  }
  assert.ok(BROKEN.every(({ brief, caughtBy }) => [...BRIEFS, SHELF].some((b) => b.id === brief) && caughtBy));
  assert.deepEqual(
    Object.keys(GOOD).sort(),
    [...BRIEFS, SHELF].map((b) => b.id).sort(),
    'every brief has a prepared good app',
  );
});

test('good apps pass however they are made, and broken ones are caught by the right check', async () => {
  const trials = await selfTest(['chores', 'shelf']);
  assert.deepEqual(
    trials.filter((t) => !t.ok).map((t) => `${t.name}: ${t.said}`),
    [],
  );
  assert.equal(trials.filter((t) => t.name.startsWith('good')).length, 7);
  assert.ok(trials.length >= 28);
});

test('an app the benchmark cannot find its way through is not called broken', async () => {
  const app = new Map(await GOOD.chores!()),
    file = 'src/App.tsx';
  const text = app.get(file)!.toString(),
    strange = text
      .replaceAll(/label="Add[^"]*"/g, 'label="Zebra"')
      .replace(/<TextField label="[^"]*"/, '<TextField label="Giraffe" /><TextField label="Quagga"');
  assert.notEqual(strange, text);
  const { web, manifest } = await build(app.set(file, Buffer.from(strange)));
  const [touch] = await grade(chores, web, manifest, { only: [], again: false });
  assert.equal(touch!.verdict, 'unclear', touch!.why);
  assert.match(touch!.why!, /There are: .*(Zebra|Quagga)/);
});

const result = (brief: string, more: Partial<Result> = {}): Result => ({
  brief,
  round: 1,
  outcome: 'ready',
  message: '',
  usd: 1,
  seconds: 60,
  calls: [],
  sentBack: [],
  checks: 1,
  handed: 'h',
  grades: [{ id: 'a', says: 'A', verdict: 'passed' }],
  ...more,
});
const run = (results: Result[], more: Partial<Run> = {}): Run => ({
  label: 'x',
  at: 'now',
  agent: 'pi',
  model: 'm',
  code: 'c',
  limitUsd: 15,
  mostUsd: 3,
  briefs: [...new Set(results.map((r) => r.brief))],
  rounds: 1,
  grader: 'g',
  results,
  ...more,
});
const costs = (list: number[]) => run(list.map((usd, i) => result(`b${i}`, { usd })));

test('a difference counts only when chance would rarely give it', () => {
  const before = costs([1, 1.1, 0.9, 1.2, 0.8, 1, 1.05, 0.95]);
  // Up and down: the average falls a little, and that means nothing.
  const mixed = compare(before, costs([0.6, 1.4, 0.7, 1.4, 0.5, 1.2, 1.3, 0.6]), cost)!;
  assert.equal(mixed.verdict, 'nothing');
  assert.match(sayDifference(mixed), /Too small to mean anything/);
  assert.ok(mixed.visible! > Math.abs(mixed.now - mixed.before));
  // Every app is cheaper: only 2 of the 256 ways round are as large.
  const cheaper = compare(before, costs([0.8, 0.9, 0.6, 1, 0.7, 0.8, 0.9, 0.8]), cost)!;
  assert.equal(cheaper.verdict, 'better');
  assert.equal(cheaper.chance, 2 / 256);
  assert.equal(compare(costs([0.8, 0.9, 0.6, 1, 0.7, 0.8, 0.9, 0.8]), before, cost)!.verdict, 'worse');
  assert.equal(compare(before, before, cost)!.verdict, 'same');
  assert.equal(compare(costs([1, 1, 1, 1, 1]), costs([9, 9, 9, 9, 9]), cost)!.verdict, 'too few');
  assert.equal(compare(before, run([result('other')]), cost), undefined);
});

test('rounds of one brief count once, and an unfinished app passes nothing', () => {
  const twice = run([
    result('a', { usd: 1 }),
    result('a', { round: 2, usd: 3 }),
    result('b', { usd: 6, outcome: 'limit' }),
  ]);
  assert.deepEqual(spread(twice, cost), { mean: 4, low: 2, high: 6, of: 2, again: 2 });
  assert.equal(spread(twice, passed)!.mean, 0.5);
});

test('runs that should not be compared say so', () => {
  const a = run([result('a')]);
  assert.deepEqual(doubts(a, run([result('a')])), []);
  const all = doubts(
    a,
    run([result('a', { handed: 'other', outcome: 'agent-failed' }), result('b')], {
      model: 'n',
      grader: 'new',
      mostUsd: 5,
    }),
  ).join('\n');
  assert.match(
    all,
    /checks changed[\s\S]*not the same for a[\s\S]*model was not the same[\s\S]*\$3 before and \$5 now[\s\S]*service stopped while it made a[\s\S]*Only one of the runs has b/,
  );
});

test('the report shows both runs, why apps were sent back, and nothing an app wrote as markup', async (t) => {
  const folder = await tempFolder(t);
  const now = run(
    [
      result('chores', {
        sentBack: [
          { final: false, group: 'types', why: '<img src=x onerror=alert(1)>' },
          { final: true, group: 'types', why: 'second' },
        ],
        grades: [{ id: 'touch', says: 'Task', verdict: 'failed', why: '<script>1</script>', picture: 'touch.png' }],
      }),
    ],
    { label: '<b>new' },
  );
  assert.deepEqual(reasons(now), [{ group: 'types', times: 2, apps: 1, example: '<img src=x onerror=alert(1)>' }]);
  assert.match(table(now, run([result('chores')])).find((r) => r.name === 'Cost')!.difference!, /The same/);
  assert.deepEqual(
    changed(now, run([result('chores', { grades: [{ id: 'touch', says: 'Task', verdict: 'passed' }] })])),
    [{ app: 'chores-1', says: 'Task', was: 'passed', is: 'failed' }],
  );
  const html = await readFile(await writeReport(folder, now, run([result('chores')], { grader: 'old' })), 'utf8');
  assert.ok(!/<script>|<img src=x|<b>new/.test(html));
  assert.match(
    html,
    /Read this first[\s\S]*The checks changed[\s\S]*chores-1\/pictures\/touch\.png[\s\S]*What this can't tell/,
  );
});

// The whole way for free: a scripted agent instead of the AI, and a checker that takes what it wrote.
const PLAN_ONLY = 'the code';
const briefs: Brief[] = ['a', 'b', 'c'].map((id) => ({ ...chores, id }));
const settings = async (folder: string, making: Run, act: (hands: Hands) => Promise<void> = async () => {}) => {
  const agent = new ScriptedAgent((job) =>
    forWidget(job)
      ? { act: ownWidget }
      : {
          costUsd: 0.5,
          act: async (h) => {
            await h.write({ 'src/App.tsx': PLAN_ONLY });
            await act(h);
          },
        },
  );
  const apps = () => agent.jobs.filter((job) => !forWidget(job)).length;
  const app = await finished();
  const checker = async (): Promise<Checker> => ({
    check: async (source: Source) =>
      source.get('src/App.tsx')!.toString() === PLAN_ONLY
        ? { passed: true, problems: [], ran: ['rules'], shots: [], app: { source, ...app } }
        : {
            passed: false,
            problems: [{ group: 'types', message: 'Broken here.\nAnd there.' }],
            ran: ['types'],
            shots: [],
          },
  });
  const said: string[] = [];
  return {
    agent,
    apps,
    said,
    options: {
      folder,
      run: making,
      briefs,
      agent: () => agent,
      instructions: 'Be good',
      template: await template(),
      checker,
      say: (s: string) => said.push(s),
    },
  };
};
let built: ReturnType<typeof build> | undefined;
const finished = () => (built ??= GOOD.chores!().then(build));
const fresh = (more: Partial<Run> = {}): Run => ({ ...run([]), briefs: ['a', 'b', 'c'], ...more });

test('the limit holds for the whole run, and it can go on later with more', async (t) => {
  const folder = await tempFolder(t),
    making = fresh({ limitUsd: 3.6 });
  const first = await settings(folder, making);
  await makeApps(first.options);
  // Each app may cost $3, so after two apps of $0.50 there is not enough left to set aside.
  assert.deepEqual(
    making.results.map((r) => [r.brief, r.outcome, r.usd]),
    [
      ['a', 'ready', 0.5],
      ['b', 'ready', 0.5],
    ],
  );
  assert.match(first.said.join('\n'), /c-1: not started\. \$1\.00 of \$3\.6 is spent/);

  const later = await readRun(folder);
  assert.deepEqual(later, making, 'everything is on the disk');
  const second = await settings(folder, { ...later, limitUsd: 4 });
  await makeApps(second.options);
  assert.equal(second.apps(), 1, 'only the missing app is made');
  assert.equal(second.options.run.results.length, 3);
  assert.deepEqual(await handedBy(folder)(briefs[0]!), await handOver(briefs[0]!));
});

test('money that was set aside when the computer stopped counts as spent', async (t) => {
  const folder = await tempFolder(t);
  await writeFile(join(folder, 'spent.json'), JSON.stringify([{ what: 'a-1', usd: 3, open: true }]));
  const { agent, options } = await settings(folder, fresh({ limitUsd: 5 }));
  await makeApps(options);
  assert.equal(agent.jobs.length, 0);
});

test('an app that was stopped in the middle is made again, and repairs are counted with their reason', async (t) => {
  const folder = await tempFolder(t),
    making = fresh(),
    stop = new AbortController();
  const first = await settings(folder, making, async (h) => {
    if (first.apps() === 2) stop.abort();
    if (first.apps() > 1) return;
    await h.write({ 'src/App.tsx': 'wrong' });
    await h.call('check_app');
    await h.write({ 'src/App.tsx': PLAN_ONLY });
  });
  await makeApps({ ...first.options, signal: stop.signal });
  assert.deepEqual(
    making.results.map((r) => r.brief),
    ['a'],
  );
  assert.deepEqual(making.results[0]!.sentBack, [{ final: false, group: 'types', why: 'Broken here.' }]);
  assert.equal(making.results[0]!.checks, 3, 'one that failed, the app and its widget');
  assert.match(first.said.at(-1)!, /b-1: stopped/);

  const second = await settings(folder, await readRun(folder));
  await makeApps(second.options);
  assert.deepEqual(
    second.options.run.results.map((r) => r.brief),
    ['a', 'b', 'c'],
  );
});

test('a service that never answers stops the run instead of failing every app', async (t) => {
  const folder = await tempFolder(t),
    making = fresh();
  const { options, said } = await settings(folder, making);
  let tried = 0;
  await makeApps({
    ...options,
    agent: () =>
      new ScriptedAgent(() => {
        tried++;
        return { act: async () => {}, reason: 'error' };
      }),
  });
  assert.equal(tried, 1);
  assert.equal(making.results.length, 0);
  assert.match(said.at(-1)!, /The run stops here/);
});

test('finished apps are graded from what was kept, and again only when the checks changed', async (t) => {
  const folder = await tempFolder(t),
    making = fresh({ briefs: ['a'], grader: undefined as never });
  await makeApps((await settings(folder, making)).options);
  await rm(join(folder, 'a-1/work'), { recursive: true });
  const small = [{ ...briefs[0]!, own: [], many: 60 }];
  await gradeApps(folder, making, small, 'one');
  const { grades } = making.results[0]!;
  assert.ok(grades!.length > 8);
  assert.deepEqual(making.results[0]!.listing, { made: false, grades: [] });
  assert.deepEqual(
    grades!.filter((g) => g.verdict !== 'passed'),
    [],
  );
  assert.deepEqual((await readRun(folder)).results[0]!.grades, grades);

  await gradeApps(folder, making, small, 'one');
  assert.equal(making.results[0]!.grades, grades, 'nothing was done again');
  making.results[0]!.grades = [];
  await gradeApps(folder, making, small, 'two', {
    listing: async (home) => (assert.ok(existsSync(join(home, 'app/src/App.tsx'))), LISTING),
  });
  const { listing } = (await readRun(folder)).results[0]!;
  assert.deepEqual([listing!.made, listing!.grades.filter((g) => g.verdict !== 'passed')], [true, []]);
  assert.deepEqual(
    making.results[0]!.grades!.map((g) => g.id),
    grades!.map((g) => g.id),
  );
});

test('requests to the AI are counted with their tokens, and nothing about them changes', async (t) => {
  const faux = standIn();
  faux.setResponses([fauxAssistantMessage('Done.')]);
  const calls: Call[] = [];
  const agent = new PiAgent(counted(new Ai(new Map([['one', 'k']]), [faux.provider]), (call) => calls.push(call)));
  const work = async (budget: Budget) => {
    const events = [];
    for await (const event of agent.run(
      {
        folder: await tempFolder(t),
        instructions: 'I',
        request: 'R',
        photos: [],
        tools: [],
        model: 'one/m',
        limits: { turns: 5, costUsd: 1 },
        budget,
      },
      new AbortController().signal,
    ))
      events.push(event);
    return events.at(-1)!;
  };
  const last = await work(new Budget(1));
  assert.ok(last.type === 'finished' && last.reason === 'done' && last.costUsd > 0);
  assert.equal(calls.length, 1);
  assert.ok(calls[0]!.input + calls[0]!.stored > 0 && calls[0]!.output > 0);
  await work(new Budget(0.000001));
  assert.equal(calls.length, 1, 'a request that the limit turned away was never sent');
});

test('two windows cannot spend the money of one run', async (t) => {
  const folder = await tempFolder(t);
  await locked(folder, () =>
    assert.rejects(
      locked(folder, async () => {}),
      /already going on/,
    ),
  );
  assert.ok(!existsSync(join(folder, 'busy')));
  await writeFile(join(folder, 'busy'), '999999999'); // Left by a program that no longer runs.
  await locked(folder, async () => saveRun(folder, fresh()));
});

const PNG = Buffer.from('89504e470d0a1a0a', 'hex');
const LISTING: Listing = {
  tagline: 'Shared chores',
  wish: 'A list of chores for people who live together, with a filter for each person.',
  card: {
    purpose: 'See who does what at home.',
    action: 'Add a chore',
    keeps: 'chores, who does them and whether they are done',
    searchWords: ['housework', 'cleaning'],
  },
  requests: ['Add a chore to clean the oven', 'Mark a chore as done', 'Which chores are left?'],
  pictures: { light: PNG, dark: PNG },
};

test('a listing is graded apart from the app, and each kind of weak listing is caught', async () => {
  const { web, manifest } = await finished();
  // The app was tried by touch once, and that is all a listing is compared with.
  let grader!: Grader;
  await grade(chores, web, manifest, {
    only: [],
    again: false,
    after: async (g) => {
      grader = g;
    },
  });
  const verdicts = async (change: Partial<Listing>) =>
    Object.fromEntries((await gradeListing({ ...LISTING, ...change }, chores, grader)).map((g) => [g.id, g.verdict]));
  const card = (change: Partial<Listing['card']>) => ({ card: { ...LISTING.card, ...change } });
  const good = {
    complete: 'passed',
    keeps: 'passed',
    'request-1': 'passed',
    'request-2': 'passed',
    'request-3': 'passed',
    general: 'passed',
  };
  assert.deepEqual(await verdicts({}), good);
  assert.deepEqual(
    await verdicts({
      tagline: 'Putzplan',
      requests: ['Tell Chores I cleaned the oven', 'In Chores, mark one as done', 'Which are left in Chores?'],
      tools: ['chore.add', 'chore.change', 'chore.find'],
    }),
    good,
    'as the builder writes it',
  );
  const weak: [string, Partial<Listing>, Record<string, string>][] = [
    ['a long tagline', { tagline: 'All of your shared chores in one place' }, { complete: 'failed' }],
    ['no dark picture', { pictures: { light: PNG } }, { complete: 'failed' }],
    ['two wishes', { wish: 'A list of chores. It has a filter.' }, { complete: 'failed' }],
    ['something it never saves', card({ keeps: 'chores and photos of the rooms' }), { keeps: 'failed' }],
    ['another app', card({ keeps: ['blood pressure', 'medicine'] }), { keeps: 'failed' }],
    ['perhaps another word for it', card({ keeps: ['chores', 'deadlines'] }), { keeps: 'unclear' }],
    [
      'a request that no tool can do',
      { requests: ['Remind me of my chores', LISTING.requests[1]!, LISTING.requests[2]!] },
      { 'request-1': 'failed' },
    ],
    [
      'a request about something else',
      { requests: ['Show the weather tomorrow', LISTING.requests[1]!, LISTING.requests[2]!] },
      { 'request-1': 'unclear' },
    ],
    [
      'a request for a tool that is not there',
      { tools: ['chore.add', 'tick_chore', 'chore.find'] },
      { 'request-2': 'failed' },
    ],
    ['a name', { wish: 'A list of chores for Mia and the others.' }, { general: 'failed' }],
    ["the person's own words", { wish: 'I want to see who does what and tick it off.' }, { general: 'failed' }],
  ];
  for (const [what, change, wrong] of weak) assert.deepEqual(await verdicts(change), { ...good, ...wrong }, what);
  // Nothing about the app itself changes, and without a delete tool a request to delete can't be done.
  const without = {
    ...manifest,
    dataTypes: manifest.dataTypes.map((type) => ({
      ...type,
      basicTools: ['find', 'add', 'change'] as ('find' | 'add' | 'change')[],
    })),
  };
  const about = { manifest: without, saved: grader.saved, works: async () => {} } as unknown as Grader;
  assert.equal(
    (
      await gradeListing({ ...LISTING, requests: ['Delete a chore', 'Add a chore', 'Show my chores'] }, chores, about)
    ).find((g) => g.id === 'request-1')!.verdict,
    'failed',
  );
});

const books = async () => (await collect(join(import.meta.dirname, 'apps/books'))).source;
const shelfFix = { ...BRIEFS.find((b) => b.id === 'book-notes')!, own: [], many: 60 };

test('a change is checked as the product checks it, and its listing is read with both pictures', async (t) => {
  const folder = await tempFolder(t),
    making = fresh({ briefs: ['book-notes'] });
  const app = (await books()).get('src/App.tsx')!.toString();
  const agent = new ScriptedAgent(() => ({
    costUsd: 0.1,
    act: async (h) => h.write({ 'src/App.tsx': `${app}\n// Changed\n` }),
  }));
  // No checker is given, so this is the product's own, which knows the version before with its scenarios.
  await makeApps({
    folder,
    run: making,
    briefs: [shelfFix],
    agent: () => agent,
    instructions: 'I',
    template: await template(),
  });
  const home = join(folder, 'book-notes-1');
  assert.deepEqual([making.results[0]!.outcome, making.results[0]!.sentBack], ['ready', []]);
  assert.equal(
    (JSON.parse(await readFile(join(home, 'manifest.json'), 'utf8')) as { versionCode: number }).versionCode,
    2,
  );
  const listing = (await readListing(home))!;
  assert.deepEqual([listing.tagline, listing.tools], ['Reading list', ['add_book', 'count_books', 'book.find']]);
  assert.ok(listing.pictures.light!.length > 1000 && listing.pictures.dark!.length > 1000);
  assert.deepEqual(
    (
      await gradeListing(listing, shelfFix, {
        manifest: JSON.parse(await readFile(join(home, 'manifest.json'), 'utf8')),
        saved: [],
        works: async () => {},
      } as unknown as Grader)
    ).filter((g) => g.verdict === 'failed'),
    [],
  );
});

test('the checker is told what the Studio tells it, and the agreed design is put back', async (t) => {
  const folder = await tempFolder(t),
    making = fresh({ briefs: ['a'] }),
    told: unknown[][] = [];
  const { options } = await settings(folder, making, (h) => h.write({ 'src/design.css': 'body { color: red }' }));
  const { checker } = options;
  await makeApps({
    ...options,
    checker: async (...about: unknown[]) => {
      told.push(about);
      return checker();
    },
  });
  const given = await handOver(briefs[0]!);
  assert.deepEqual(told, [['dev.miniapp.made.ba', null, { css: given.design, html: given.html }, chores.said]]);
  assert.match(given.html!, /<main/);
  assert.equal(await readFile(join(folder, 'a-1/app/src/design.css'), 'utf8'), given.design);
});

test('a listing that was refused after every repair is not kept, and counts as not made', async (t) => {
  const folder = await tempFolder(t),
    making = fresh({ briefs: ['a'], grader: undefined as never });
  const listed = (await books()).get('listing.json')!.toString(),
    app = await finished();
  const { options } = await settings(folder, making, (h) => h.write({ 'listing.json': listed }));
  let checks = 0;
  const refuses = async (source: Source): Promise<Checked> => {
    checks++;
    return {
      passed: false,
      problems: [{ group: 'listing', message: 'listing.json: wish has "Kim" in it.' }],
      ran: ['rules', 'listing'],
      shots: [],
      app: { source: withFiles(source, { 'scenario.json': '{ "scenarios": [] }' }), ...app },
    };
  };
  await makeApps({ ...options, checker: async () => ({ check: refuses }) });
  assert.ok(checks > 0);
  const home = join(folder, 'a-1');
  assert.equal(making.results[0]!.outcome, 'ready');
  assert.ok(existsSync(join(home, 'work/listing.json')) && !existsSync(join(home, 'app/listing.json')));
  assert.equal(await readListing(home), undefined);
  await gradeApps(folder, making, [{ ...briefs[0]!, own: [], many: 60 }], 'one');
  assert.deepEqual(making.results[0]!.listing, { made: false, grades: [] });
  // One that is there and no longer passes is not taken for a finished one either.
  await writeFile(join(home, 'app/listing.json'), '{ "tagline": "Chores" }');
  assert.equal(await readListing(home), undefined);
});

test('an app without a listing counts as not made, and never as broken', () => {
  const made = MEASURES.find((m) => m.name === 'Listing made')!,
    about = MEASURES.find((m) => m.name === 'Listing checks passed')!;
  const now = run([
    result('a', { listing: { made: false, grades: [] } }),
    result('b', { listing: { made: true, grades: [{ id: 'keeps', says: 'K', verdict: 'failed' }] } }),
  ]);
  assert.equal(spread(now, passed)!.mean, 1);
  assert.equal(spread(now, made)!.mean, 0.5);
  assert.deepEqual(spread(now, about), { mean: 0, low: 0, high: 0, of: 1 });
});
