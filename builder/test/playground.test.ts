import assert from 'node:assert/strict';
import { test, type TestContext } from 'node:test';
import { FORM, type Card } from '../src/playground/card.ts';
import { openLocal, Playground, type Embedder, type Entry } from '../src/playground/playground.ts';

/** Closeness that a person can follow: each topic is one direction. */
const TOPICS = ['mood', 'plant', 'money'];
const embedder = (id = 'topics'): Embedder => ({
  id,
  embed: async (texts) => texts.map((t) => [...TOPICS.map((topic) => (t.toLowerCase().includes(topic) ? 1 : 0)), 0.1]),
});
const words = ['one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight'];
const card = (purpose: string, extra: Partial<Card> = {}): Card => ({
  purpose,
  action: 'Tap once each day',
  keeps: 'Days with a value',
  words,
  ...extra,
});
const entry = (id: string, purpose: string, extra: Partial<Entry> = {}): Entry => ({
  id,
  name: `App ${id}`,
  author: 'us',
  state: 'listed',
  mayRemix: true,
  version: 1,
  manifest: { id },
  statements: ['It works.'],
  sha256: 'a'.repeat(64),
  about: `About ${id}`,
  moment: 'Evening',
  feel: 'Calm',
  card: card(purpose),
  ...extra,
});
const wish = (purpose: string) => ({ purpose, action: 'Tap once each day', keeps: 'Days with a value' });

async function playground(t: TestContext, least = 0.5) {
  const db = await openLocal();
  t.after(() => db.close());
  return { db, store: new Playground(db, embedder(), least) };
}
const names = (found: { id: string }[]) => found.map((f) => f.id);

test('the app with the closest card comes first, and one that is not close is left out', async (t) => {
  const { store } = await playground(t);
  await store.submit(entry('wall', 'See your mood'));
  await store.submit(entry('fern', 'Water a plant'));
  const found = await store.similar(wish('Track my mood'));
  assert.deepEqual(names(found), ['wall']);
  assert.ok(found[0]!.closeness > 0.99);
  assert.equal(found[0]!.about, 'About wall');
  assert.equal(found[0]!.mayRemix, true);
  assert.deepEqual(names(await store.similar(wish('Tune a guitar'))), []);
});

test('between two apps that are equally close, the words of the wish decide', async (t) => {
  const { store } = await playground(t);
  await store.submit(entry('a', 'See your mood'));
  await store.submit(
    entry('b', 'See your mood', { card: card('See your mood', { words: ['journal', ...words.slice(1)] }) }),
  );
  assert.deepEqual(names(await store.similar({ ...wish('Track my mood'), keeps: 'Something like journals' })), [
    'b',
    'a',
  ]);
});

test('a word that few cards have counts more than one that many have', async (t) => {
  const { store } = await playground(t);
  const having = (word: string) => card('See your mood', { words: [word, ...words.slice(1)] });
  for (const id of ['a', 'b', 'c']) await store.submit(entry(id, 'See your mood', { card: having('daily') }));
  await store.submit(entry('d', 'See your mood', { card: having('dreams') }));
  assert.equal(names(await store.similar({ ...wish('Track my mood'), keeps: 'Daily dreams' }))[0], 'd');
});

test('apps that wait or are hidden are never returned, and at most five are', async (t) => {
  const { store } = await playground(t);
  await store.submit(entry('waits', 'See your mood', { state: 'waiting' }));
  await store.submit(entry('hidden', 'See your mood', { state: 'hidden' }));
  assert.deepEqual(await store.similar(wish('mood')), []);
  for (let i = 0; i < 7; i++) await store.submit(entry(`m${i}`, 'See your mood'));
  assert.equal((await store.similar(wish('mood'))).length, 5);
});

test("a new version replaces the card, and an older one or someone else's is refused", async (t) => {
  const { store } = await playground(t);
  await store.submit(entry('x', 'See your mood'));
  await store.submit(entry('x', 'Save money', { version: 2 }));
  assert.deepEqual(await store.similar(wish('mood')), []);
  assert.deepEqual(names(await store.similar(wish('money'))), ['x']);
  await assert.rejects(store.submit(entry('x', 'See your mood', { version: 2 })), /version 3 or later/);
  await assert.rejects(store.submit(entry('x', 'See your mood', { version: 3, author: 'someone' })), /someone else/);
  assert.deepEqual(names(await store.similar(wish('money'))), ['x'], 'a refused version changes nothing');
});

test('a card outside the form is refused before anything is saved', async (t) => {
  const { db, store } = await playground(t);
  await assert.rejects(store.submit(entry('x', 'A wall of moods')), /start with a verb/);
  await assert.rejects(store.similar(wish('A wall of moods')), /start with a verb/);
  assert.deepEqual(await db.query('select id from apps', []), []);
});

test('cards from another embedding model or an older form are never compared', async (t) => {
  const { db, store } = await playground(t);
  await store.submit(entry('x', 'See your mood'));
  assert.deepEqual(await new Playground(db, embedder('other'), 0.5).similar(wish('mood')), []);
  await db.query('update cards set form = $1', [FORM + 1]);
  assert.deepEqual(await store.similar(wish('mood')), []);
});

test('a request can hold any text without breaking the search', async (t) => {
  const { store } = await playground(t);
  await store.submit(entry('x', 'See your mood'));
  for (const keeps of ["'; drop table apps; --", 'a & | ! ( :*', 'the of and'])
    assert.deepEqual(names(await store.similar({ ...wish('mood'), keeps })), ['x'], keeps);
});

test('the key that is in an app can neither read the tables nor write to them', async (t) => {
  const { db, store } = await playground(t);
  await store.submit(entry('x', 'See your mood'));
  for (const role of ['anon', 'authenticated']) {
    await db.query(`set role ${role}`, []);
    for (const sql of [
      'select * from apps',
      'select * from versions',
      'select * from cards',
      'delete from apps',
      "select submit_app('{}'::jsonb)",
      "select * from similar_apps('x', '[1,0,0,0.1]', 'topics', 1, 0, 5)",
    ]) {
      await assert.rejects(db.query(sql, []), /permission denied/, `${role}: ${sql}`);
    }
    await db.query('reset role', []);
  }
  await db.query('set role service_role', []);
  assert.deepEqual(names(await store.similar(wish('mood'))), ['x'], 'our own server can');
  await store.submit(entry('y', 'See your mood'));
  await db.query('reset role', []);
});
