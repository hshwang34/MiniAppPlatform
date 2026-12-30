import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import type { FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { Ai } from '../src/ai/ai.ts';
import { Budget } from '../src/ai/budget.ts';
import { CHECKS, measure } from '../src/evaluate/checks.ts';
import { judge } from '../src/evaluate/judge.ts';
import { Ledger } from '../src/evaluate/ledger.ts';
import { PEOPLE } from '../src/evaluate/people.ts';
import { writeReport } from '../src/evaluate/report.ts';
import { play } from '../src/evaluate/session.ts';
import { finishTrace, readSteps } from '../src/trace/read.ts';
import { startTrace } from '../src/trace/trace.ts';
import { call, openBrowser, standIn } from './fixtures.ts';
import { tempFolder } from './helpers.ts';

const provider = (id: string, responses: FauxResponseStep[]) => {
  const faux = standIn(id);
  faux.setResponses(responses);
  return faux.provider;
};

test('money is written down before it is spent, and the limit holds across runs', async (t) => {
  const file = join(await tempFolder(t), 'deep/spent.json');
  const first = await Ledger.open(file, 1);
  const settle = await first.take('a', 0.6);
  assert.equal(await first.take('b', 0.6), undefined);
  // Another run that starts now, or after a crash, sees the whole amount.
  assert.equal((await Ledger.open(file, 1)).spentUsd, 0.6);
  await settle!(0.1);
  const later = await Ledger.open(file, 1);
  assert.equal(later.spentUsd, 0.1);
  assert.ok(await later.take('b', 0.6));
});

test('times, questions and failures are counted against the goals', () => {
  const ask = { question: 'Which plants?', options: [{ label: 'A' }, { label: 'B' }] };
  const m = measure([
    { who: 'you', text: 'x' },
    { who: 'ai', text: '', ask, seconds: 7, usd: 0.01 },
    { who: 'you', text: 'A' },
    { who: 'ai', text: '', ask, seconds: 3, usd: 0.01 },
    { who: 'you', text: 'A' },
    { who: 'ai', text: '', versions: ['v1', 'v2'], firstSeconds: 5, seconds: 20, usd: 0.05 },
    { who: 'you', text: 'bigger' },
    { who: 'ai', text: '', versions: ['v3'], firstSeconds: 6, seconds: 9 },
    { who: 'you', text: 'more' },
    { who: 'ai', text: '', problem: true, seconds: 1 },
  ]);
  assert.deepEqual(
    [m.react, m.draft, m.untilDraft, m.changes, m.questions, m.failed, m.messages],
    [7, 5, 15, [6], 2, 1, 5],
  );
  assert.equal(m.missed.length, 4, m.missed.join('\n'));
  assert.match(
    m.missed.join('\n'),
    /reaction took 7 s[\s\S]*change took 6 s[\s\S]*Asked twice: which plants\?[\s\S]*1 failed/,
  );
});

test("someone who isn't real uses the real page, and is judged", async (t) => {
  const folder = await tempFolder(t);
  const person = PEOPLE.find((p) => p.id === 'groceries')!;
  const APP = {
    summary: 'Groceries.',
    statements: ['A purchase can be added.', 'Each has a payer.', 'The balance is on top.'],
    assumptions: ['Three people.'],
  };
  let photos = 0;
  const designer = provider('one', [
    (context) => {
      photos = JSON.stringify(context.messages).split('image/jpeg').length - 1;
      return call('show_mockups', {
        say: 'Like your drawing.',
        mockups: [
          {
            name: 'Receipt',
            design: 'A shelf.',
            css: '',
            theme: 'receipt',
            screens: [
              {
                id: 'home',
                title: 'Home',
                html: '<h1 id="title">Groceries</h1><b class="big">18.40</b><button id="add" data-go="new">Add</button>',
              },
              {
                id: 'new',
                title: 'New',
                html: '<h1 id="t">New purchase</h1><button id="b" data-go="home">Back</button>',
              },
            ],
            description: 'Short.',
          },
        ],
      });
    },
    call('propose_build', {
      say: 'Ready.',
      app: APP,
      learned: ['for', 'moment', 'does', 'keeps', 'feel'].map((about) => ({ about, text: 'Known.' })),
    }),
  ]);
  const seen: string[] = [];
  /** Reads what can be tapped the way a person would, and picks by name. */
  const tap =
    (name: RegExp): FauxResponseStep =>
    (context) => {
      const text = JSON.stringify(context.messages.at(-1));
      seen.push(text);
      const number = text
        .split('\\n')
        .find((l) => name.test(l))
        ?.match(/^\d+/)?.[0];
      return call('answer', { thinks: 'Hm.', mood: 3, does: 'tap', number: Number(number ?? 99) });
    };
  const user = provider('two', [
    tap(/^\d+\. App/),
    tap(/In the draft: Add/),
    tap(/In the draft: Back/),
    tap(/Ready to build/),
    tap(/Build it/),
    call('answer', { rating: 4, best: 'Fast.', worst: 'Small text.', missing: 'Sound.' }),
    call('answer', {
      checks: Object.keys(CHECKS).map((check) => ({ check, proof: 'Seen.', answer: 'yes' })),
      needs: person.needs.map((need) => ({ need, proof: 'Seen.', met: true })),
      fixes: [],
    }),
  ]);
  const ai = new Ai(
    new Map([
      ['one', 'k'],
      ['two', 'k'],
    ]),
    [designer, user],
  );
  const browser = await openBrowser();
  t.after(() => browser.close());
  const budget = new Budget(1);
  const into = join(folder, person.id);
  const trace = await startTrace(
    folder,
    person.id,
    { kind: 'evaluation', models: { designer: 'one/m' }, instructions: {}, limitUsd: 1 },
    assert.fail,
  );
  const session = await play({
    watch: (from, who) => trace.watch(from, who),
    ai,
    browser,
    person,
    folder: into,
    draftModel: 'one/m',
    personModel: 'two/m',
    budget,
    draftLimitUsd: 1,
  });
  assert.equal(session.problem, undefined, session.moments.map((m) => m.did).join(' / ') + seen.at(-1)?.slice(-1500));
  assert.equal(session.outcome, 'agreed', JSON.stringify(session.moments));
  assert.equal(photos, 1);
  assert.ok(!seen.join('').includes('Really wants'));
  assert.deepEqual(
    session.log.map((l) => l.who),
    ['you', 'ai', 'you', 'ai'],
    'nothing was built',
  );
  assert.equal(session.pictures.length, 3, 'two screens by day and one by night');
  const measured = measure(session.log, true);
  const judged = await judge({
    ai: trace.watch(ai, 'judge'),
    budget,
    model: 'two/m',
    person,
    session,
    measured,
    folder: into,
    experience: 'x',
  });
  const steps = readSteps(await readFile(trace.file, 'utf8')).steps;
  assert.deepEqual(
    steps.flatMap((s) => (s.type === 'request' ? [s.purpose] : [])),
    ['designer', 'person', 'person', 'person', 'person', 'designer', 'person', 'person', 'judge'],
  );
  assert.deepEqual(
    steps.flatMap((s) => (s.type === 'tool' ? [s.tool] : [])).filter((tool) => tool !== 'answer'),
    ['show_mockups', 'propose_build'],
  );
  const summary = (await finishTrace(folder, person.id))!;
  assert.deepEqual(
    summary.phases.slice(0, 3).map((p) => p.name),
    ['designer', 'person', 'judge'],
  );
  const file = await writeReport(folder, {
    label: 'a <b>',
    at: 'now',
    models: { designer: 'one', person: 'two', judge: 'two' },
    results: [{ session, measured, judged, usd: 0, trace: summary }],
  });
  const html = await readFile(file, 'utf8');
  assert.match(html, /a &lt;b>/);
  assert.match(html, /traces\/groceries\.html[\s\S]*Money: designer \d+%, person \d+%, judge \d+%/);
  assert.match(html, /Checks passed<\/td><td><b>100%/);
});

test('the judge must answer every check once and every need, and a proof that is too long is only shortened', async (t) => {
  const person = PEOPLE.find((p) => !p.photo)!;
  const checks = Object.keys(CHECKS).map((check) => ({
    check,
    proof: 'Seen in the picture. '.repeat(30),
    answer: 'yes',
  }));
  const needs = person.needs.map((need) => ({ need, proof: 'Seen.', met: true }));
  const sent: string[] = [];
  const say =
    (input: object): FauxResponseStep =>
    (context) => {
      sent.push(JSON.stringify(context.messages.at(-1)));
      return call('answer', input);
    };
  const ai = new Ai(new Map([['one', 'k']]), [
    provider('one', [
      say({ checks: checks.map((c, i) => (i ? c : checks[1])), needs, fixes: [] }),
      say({ checks, needs: needs.slice(1), fixes: [] }),
      say({ checks, needs, fixes: [] }),
    ]),
  ]);
  const session = {
    person: person.id,
    outcome: 'agreed' as const,
    moments: [],
    log: [],
    versions: [],
    brief: [],
    pictures: [],
  };
  const judged = await judge({
    ai,
    budget: new Budget(1),
    model: 'one/m',
    person,
    session,
    measured: measure([], false),
    folder: await tempFolder(t),
    experience: 'x',
  });
  assert.deepEqual([judged.checks.length, judged.needs.length], [checks.length, needs.length]);
  assert.match(sent[1]!, /every check once/);
  assert.match(sent[2]!, new RegExp(`all ${needs.length} needs`));
});
