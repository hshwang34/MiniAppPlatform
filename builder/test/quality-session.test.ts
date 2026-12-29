// The whole of a session, with a prepared agent in place of the AI.
import assert from 'node:assert/strict';
import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { before, test } from 'node:test';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import type { Subject } from '../src/quality/corpus.ts';
import { tryFault } from '../src/quality/faults.ts';
import { ALL, subjectOf } from '../src/quality/planted.ts';
import { keepResult, readResults, writeOverview } from '../src/quality/report.ts';
import { requestFor, tryApp } from '../src/quality/session.ts';
import { verdict } from '../src/quality/verdict.ts';
import { Stage, type Walk } from '../src/quality/walk.ts';
import { readScenarios } from '../src/browser/scenario.ts';
import { tempFolder } from './helpers.ts';

let water: Subject;
before(async () => { const good = ALL.find((p) => p.id === 'good-water')!; water = await subjectOf(good, await good.make()); });
const drink = { do: 'tap', role: 'button', name: 'Drink a glass' } as const;
const sees = (text: string) => ({ do: 'expectText', text }) as const;
const walk = (...steps: Walk['steps']): Walk => ({ data: 'examples', steps });
const PROOFS: Walk[] = [
  walk(drink, sees('6 glasses today')), walk(sees('5 glasses today')), walk({ do: 'moveClock', hours: 24 }, { do: 'reload' }, sees('0 glasses today')),
  walk(sees('2026-07-14: 3')), walk({ do: 'pressWidget', name: 'Drink a glass' }, { do: 'expectWidget', text: '6 glasses today' }),
];
const kept = PROOFS.map((w, i) => ({ number: i + 1, says: 'kept', why: 'Seen', walk: w }));
const run = (act: (h: Hands) => Promise<void>, more: { reason?: 'cost'; costUsd?: number } = {}) =>
  tryApp({ subject: water, quick: true, agent: { agent: new ScriptedAgent([{ act, ...more }]), model: 'none', instructions: 'x' } });

test('the code stays closed until the first part is handed in, and nothing can be changed', async () => {
  const session = await run(async (h) => {
    assert.deepEqual(await readdir(h.job.folder), []);
    assert.doesNotMatch(h.job.request, /\bimport\b|useState|scenario/i);
    assert.equal((await h.call('report', { bugs: [], tests: [], faults: [] })).isError, true);
    const seen = await h.call('use_app', walk(sees('5 glasses today')));
    assert.match(seen.text, /1\. .*done/);
    assert.ok(seen.images?.length);
    assert.equal((await h.call('hand_in_use', { promises: [{ number: 9, says: 'kept', why: 'x' }], bugs: [], looks: [] })).isError, true);
    assert.deepEqual(await readdir(h.job.folder), [], 'a refused hand-in opens nothing');
    assert.match((await h.call('hand_in_use', { promises: kept, bugs: [], looks: [{ question: 'calm', answer: 'yes', shows: 'One number' }] })).text, /Every walk repeated/);
    assert.match(await readFile(join(h.job.folder, 'src/App.tsx'), 'utf8'), /Drink a glass/);
    assert.match(String(h.job.mayWrite!('src/App.tsx')), /only read/);
    await h.call('report', { bugs: [], tests: [{ promise: 1, test: 'You can count a glass, and it stays', why: 'It taps' }], faults: [
      { promise: 1, what: 'It adds two.', path: 'src/water.ts', old: 'glasses: 1 }', new: 'glasses: 2 }' },
      { promise: 4, what: 'The list leaves out a day.', path: 'src/App.tsx', old: 'before.map(', new: 'before.slice(1).map(' },
      { promise: 2, what: 'Only a name.', path: 'src/water.ts', old: "return { days: x }", new: '' },
    ] });
    assert.equal((await h.call('report', { bugs: [], tests: [], faults: [] })).isError, true);
    assert.equal((await h.call('hand_in_use', { promises: [], bugs: [], looks: [] })).isError, true, 'what was found by using it stays');
  }, { costUsd: 0.2 });
  assert.deepEqual(session.promises.map((p) => p.says), Array(5).fill('kept'));
  assert.equal(verdict(session).verdict, 'works');
  // The first fault is only in a day with nothing yet, which this proof doesn't touch. So it is not held against the tests.
  assert.deepEqual(session.faults.map((f) => f.says), ['not real', 'missed', 'not real']);
  assert.equal(session.walks, 1);
});

test('what does not repeat is a note, and what names no reason is one too', async () => {
  const session = await run(async (h) => {
    const bug = { severity: 'serious', about: 'app' };
    const { text } = await h.call('hand_in_use', { looks: [], promises: [{ number: 1, says: 'broken', why: 'x', walk: PROOFS[0] }, { number: 2, says: 'kept', why: 'x', walk: walk(sees('77 glasses')) }, { number: 3, says: 'kept', why: 'x' }], bugs: [
      { ...bug, title: 'It is not there', rule: 'true', walk: walk(sees('5 glasses today')) },
      { ...bug, title: 'It has no reason', walk: walk(sees('77 glasses')) },
      { ...bug, title: 'The walk is wrong', rule: 'works', walk: walk({ do: 'tap', role: 'button', name: 'Nothing' }, sees('x')) },
      { ...bug, title: 'It really fails', rule: 'works', walk: walk(sees('77 glasses')) },
    ] });
    assert.match(text, /You may call hand_in_use once more/);
  });
  assert.deepEqual(session.promises.map((p) => p.says), Array(5).fill('could not tell'));
  assert.deepEqual(session.bugs.map((b) => b.says), ['note', 'note', 'note', 'confirmed']);
});

test('a session that ends early still gives a report', async (t) => {
  const session = await run(async (h) => { await h.call('use_app', walk()); }, { reason: 'cost', costUsd: 1 });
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
  assert.ok(session.widget.length > 3 && session.widget.every((w) => w.says === 'agrees'), JSON.stringify(session.widget.map((w) => [w.state, w.says, w.why])));
  assert.equal(session.usd, 0);
});

test('the app\'s own tests notice a fault that they look at', async () => {
  const stage = new Stage(water.web, water.manifest, water.examples);
  try {
    const { source } = water, { scenarios } = readScenarios(source.get('scenario.json')!.toString(), water.manifest);
    const fault = { path: 'src/water.ts', old: 'glasses: 1 }', new: 'glasses: 2 }' };
    const proof: Walk = { data: 'empty', steps: [drink, sees('1 glasses today')] };
    const says = async (more = {}) => (await tryFault({ source, stage, fault, proof, scenarios, ...more })).says;
    assert.equal(await says(), 'noticed');
    assert.equal(await says({ fault: { ...fault, new: 'glasses: }' } }), 'not real', 'it does not compile');
    assert.equal(await says({ scenarios: [{ ...scenarios[0]!, steps: [sees('Never there')] }] }), 'unclear', 'a test that fails anyway notices nothing');
    assert.equal(await says({ scenarios: [] }), 'unclear');
  } finally {
    await stage.close();
  }
  assert.match(requestFor(water, { checks: { passed: true, problems: [] }, promises: [], bugs: [], widget: [], faults: [] }), /1\. One tap adds a glass to today/);
});
