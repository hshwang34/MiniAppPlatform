import assert from 'node:assert/strict';
import { test } from 'node:test';
import { tempFolder } from './helpers.ts';
import { GTE_LEAST, gteSmall, hasGte } from '../src/playground/gte.ts';
import { openLocal, Playground } from '../src/playground/playground.ts';

const app = (id: string, purpose: string, action: string, keeps: string) => ({
  id,
  name: `App ${id}`,
  author: 'us',
  state: 'listed' as const,
  mayRemix: true,
  version: 1,
  manifest: {},
  statements: [],
  sha256: '0'.repeat(64),
  about: '',
  moment: '',
  feel: '',
  card: { purpose, action, keeps, words: ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'] },
});

test('with the real model, the same idea in other words is found, a far one is not, and it is still there next time', {
  skip: hasGte() ? false : 'The model is not on this computer.',
}, async (t) => {
  const folder = await tempFolder(t);
  const embedder = await gteSmall();
  assert.equal((await embedder.embed(['Water a plant']))[0]!.length, 384);
  const first = await openLocal(folder);
  const store = new Playground(first, embedder, GTE_LEAST);
  await store.submit(
    app(
      'wall',
      'See how your days felt over a whole year',
      'Pick how the day was and add a short note',
      "Each day's mood rating and note",
    ),
  );
  await store.submit(
    app('fern', 'Know which plants need water today', 'Mark a plant as watered', 'Each plant with its last watering'),
  );
  await first.close();
  const again = await openLocal(folder);
  t.after(() => again.close());
  const later = new Playground(again, embedder, GTE_LEAST);
  const found = async (purpose: string, action: string, keeps: string) =>
    (await later.similar({ purpose, action, keeps })).map((a) => a.id);
  assert.deepEqual(
    await found(
      'See your mood across the whole year',
      "Choose a color for each day's mood",
      'Daily moods with date and color',
    ),
    ['wall'],
  );
  assert.deepEqual(
    await found('Get an instrument in tune', 'Play a string and adjust it', 'Nothing, or a few settings'),
    [],
  );
});
