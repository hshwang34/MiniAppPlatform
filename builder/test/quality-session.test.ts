// The whole of a session, with a prepared agent in place of the AI.
import assert from 'node:assert/strict';
import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { before, test } from 'node:test';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import { Budget } from '../src/ai/budget.ts';
import type { Subject } from '../src/quality/corpus.ts';
import { ALL, subjectOf } from '../src/quality/planted.ts';
import { keepResult, readResults, writeOverview } from '../src/quality/report.ts';
import { requestFor, tryApp } from '../src/quality/session.ts';
import { verdict } from '../src/quality/verdict.ts';
import type { Walk } from '../src/quality/walk.ts';
import { tempFolder } from './helpers.ts';

let water: Subject;
before(async () => {
  const good = ALL.find((p) => p.id === 'good-water')!;
  water = await subjectOf(good, await good.make());
});
const drink = { do: 'tap', role: 'button', name: 'Drink a glass' } as const;
const sees = (text: string) => ({ do: 'expectText', text }) as const;
const walk = (...steps: Walk['steps']): Walk => ({ data: 'examples', steps });
const PROOFS: Walk[] = [
  walk(drink, sees('6 glasses today')),
  walk(sees('5 glasses today')),
  walk({ do: 'moveClock', hours: 24 }, sees('0 glasses today')),
  walk(sees('2026-07-14: 3')),
  walk({ do: 'pressWidget', name: 'Drink a glass' }, { do: 'expectWidget', text: '6 glasses today' }),
];
const kept = PROOFS.map((_, i) => ({ number: i + 1, says: 'kept', why: 'Seen', walk: i + 1 }));
/** Does the walks that prove the five promises. They get the numbers 1 to 5. */
const prove = async (h: Hands) => {
  for (const w of PROOFS) assert.match((await h.call('use_app', w)).text, /^Walk \d/);
};
/** A session keeps what it has when its agent fails, so what fails in here is thrown again. */
async function run(
  use: (h: Hands) => Promise<void>,
  more: {
    reason?: 'cost';
    costUsd?: number;
    signal?: AbortSignal;
    read?: (h: Hands) => Promise<void>;
    budget?: Budget;
  } = {},
) {
  let failed: unknown;
  const { signal, read, budget, ...round } = more;
  const safe = (act: (h: Hands) => Promise<void>) => (h: Hands) =>
    act(h).catch((e) => {
      failed = e;
    });
  const session = await tryApp({
    subject: water,
    quick: true,
    ...(signal ? { signal } : {}),
    agent: {
      agent: new ScriptedAgent([{ act: safe(use), ...round }, ...(read ? [{ act: safe(read) }] : [])]),
      model: 'none',
      instructions: 'x',
      ...(budget ? { budget } : {}),
    },
  });
  if (failed) throw failed;
  return session;
}

test('the code stays closed until the first part is handed in, and nothing can be changed', async () => {
  const session = await run(
    async (h) => {
      assert.deepEqual(await readdir(h.job.folder), []);
      assert.doesNotMatch(h.job.request, /\bimport\b|useState|scenario/i);
      assert.deepEqual(
        h.job.tools.map((t) => t.name),
        ['use_app', 'hand_in_use'],
      );
      await prove(h);
      const seen = await h.call('use_app', { ...walk(sees('5 glasses today')), picture: true });
      assert.match(seen.text, /1\. .*done/);
      assert.ok(seen.images?.length);
      assert.equal(
        (await h.call('hand_in_use', { promises: [{ number: 9, says: 'kept', why: 'x' }], bugs: [], looks: [] }))
          .isError,
        true,
      );
      assert.deepEqual(await readdir(h.job.folder), [], 'a refused hand-in opens nothing');
      assert.match(
        (
          await h.call('hand_in_use', {
            promises: kept,
            bugs: [],
            looks: [{ question: 'calm', answer: 'yes', shows: 'One number' }],
          })
        ).text,
        /Every walk repeated/,
      );
      assert.deepEqual(await readdir(h.job.folder), [], 'whoever uses it never reads it');
      assert.equal(
        (await h.call('hand_in_use', { promises: [], bugs: [], looks: [] })).isError,
        true,
        'what was found by using it stays',
      );
    },
    {
      costUsd: 0.2,
      read: async (h) => {
        assert.deepEqual(
          h.job.tools.map((t) => t.name),
          ['use_app', 'report'],
        );
        for (const file of ['src/water.ts', 'src/App.tsx', 'scenario.json'])
          assert.ok(h.job.request.includes(`\n\n${file}:\n`), file);
        assert.doesNotMatch(h.job.request, /src\/kit\/\w+\.tsx?:\n/);
        assert.match(h.job.request, /Promise 1 is kept\. Walk 1: \{/);
        assert.match(await readFile(join(h.job.folder, 'src/App.tsx'), 'utf8'), /Drink a glass/);
        assert.match(String(h.job.mayWrite!('src/App.tsx')), /only read/);
        await h.call('report', {
          bugs: [],
          tests: [{ promise: 1, test: 'You can count a glass, and it stays', why: 'It taps' }],
          faults: [
            { promise: 1, what: 'It adds two.', path: 'src/water.ts', old: 'glasses: 1 }', new: 'glasses: 2 }' },
            {
              promise: 4,
              what: 'The list leaves out a day.',
              path: 'src/App.tsx',
              old: 'before.map(',
              new: 'before.slice(1).map(',
            },
            { promise: 2, what: 'Only a name.', path: 'src/water.ts', old: 'return { days: x }', new: '' },
          ],
        });
        assert.equal((await h.call('report', { bugs: [], tests: [], faults: [] })).isError, true);
      },
    },
  );
  assert.deepEqual(
    session.promises.map((p) => p.says),
    Array(5).fill('kept'),
  );
  assert.equal(verdict(session).verdict, 'works');
  // The first fault is only in a day with nothing yet, which this proof doesn't touch. So it is not held against the tests.
  assert.deepEqual(
    session.faults.map((f) => f.says),
    ['not real', 'missed', 'not real'],
  );
  assert.equal(session.walks, 6);
  assert.equal(session.unread, undefined);
});

test('what does not repeat is a note, and what names no reason is one too', async () => {
  const session = await run(async (h) => {
    const bug = { severity: 'serious', about: 'app' };
    for (const w of [
      PROOFS[0]!,
      walk(sees('77 glasses')),
      walk(sees('5 glasses today')),
      walk({ do: 'tap', role: 'button', name: 'Nothing' }, sees('x')),
    ])
      await h.call('use_app', w);
    const { text } = await h.call('hand_in_use', {
      looks: [],
      promises: [
        { number: 1, says: 'broken', why: 'x', walk: 1 },
        { number: 2, says: 'kept', why: 'x', walk: 2 },
        { number: 3, says: 'kept', why: 'x' },
      ],
      bugs: [
        { ...bug, title: 'It is not there', rule: 'true', walk: 3 },
        { ...bug, title: 'It has no reason', walk: 2 },
        { ...bug, title: 'The walk is wrong', rule: 'works', walk: 4 },
        { ...bug, title: 'It really fails', rule: 'works', walk: 2 },
        { ...bug, title: 'Never tried', rule: 'works', walk: 40 },
      ],
    });
    assert.match(text, /call hand_in_use once more/);
  });
  assert.deepEqual(
    session.promises.map((p) => p.says),
    Array(5).fill('could not tell'),
  );
  assert.deepEqual(
    session.bugs.map((b) => b.says),
    ['note', 'note', 'note', 'confirmed', 'note'],
  );
});

test('a stop in the middle of repeating keeps what was repeated', async () => {
  const stop = new AbortController();
  const session = await run(
    async (h) => {
      await prove(h);
      const slow = h.call('hand_in_use', { promises: kept, bugs: [], looks: [] });
      setTimeout(() => stop.abort(), 5000);
      await slow;
    },
    { signal: stop.signal },
  );
  assert.ok(session.unfinished);
  assert.equal(verdict(session).verdict, 'could not tell');
});

test('the agent is told to hand in while there is still money for it', async () => {
  const budget = new Budget(1);
  await run(
    async (h) => {
      assert.match((await h.call('use_app', PROOFS[0])).text, /100% of the money/);
      budget.reserve(0.46)!(0.46);
      const { isError, text } = await h.call('use_app', PROOFS[0]);
      assert.equal(isError, true);
      assert.match(text, /no money for more walks\. Call hand_in_use now/);
    },
    { budget },
  );
});

test('a session that ends early still gives a report', async (t) => {
  const session = await run(
    async (h) => {
      await h.call('use_app', walk());
    },
    { reason: 'cost', costUsd: 1 },
  );
  assert.equal(verdict(session).verdict, 'could not tell');
  assert.match(session.unfinished!, /money was used up/);
  const folder = await tempFolder(t);
  const result = await keepResult(folder, water, session, 'none');
  assert.equal((await readResults(folder))[0]!.verdict, 'could not tell');
  assert.match(await readFile(await writeOverview(folder, 'All'), 'utf8'), /Water/);
  assert.ok((await readFile(join(folder, result.pictures[0]!.png))).length > 1000);
});

test('without an agent nobody knows whether the promises are kept', async () => {
  const session = await tryApp({ subject: water, quick: true });
  assert.equal(verdict(session).verdict, 'could not tell');
  assert.ok(
    session.widget.length > 3 && session.widget.every((w) => w.says === 'agrees'),
    JSON.stringify(session.widget.map((w) => [w.state, w.says, w.why])),
  );
  assert.equal(session.usd, 0);
});

test('the agent is told nothing of the tests and the code before it has used the app', () => {
  const request = requestFor(water, {
    checks: { passed: false, group: 'scenario', problems: ['"You can count a glass": step 3'] },
    promises: [],
    bugs: [],
    faults: [],
    widget: [
      { state: 'After "You can count a glass"', says: 'differs', why: '5, 6' },
      { state: 'After "You can count a glass"', says: 'unclear', why: 'Step 2' },
    ],
  });
  assert.match(request, /1\. One tap adds a glass to today/);
  assert.match(request, /After some use: 5, 6/);
  assert.doesNotMatch(request, /You can count|step \d/i);
});
