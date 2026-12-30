// An app that asks a web address, with every part of the platform switched on.
import './everything.ts';
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { ALL, subjectOf } from '../src/quality/planted.ts';
import { replay } from '../src/quality/replay.ts';
import { Stage, type Walk } from '../src/quality/walk.ts';

test('an address that nobody gave an answer for proves nothing about the app', async (t) => {
  const planted = ALL.find((p) => p.id === 'good-water')!,
    source = new Map(await planted.make()),
    url = 'https://api.example.org/v1/today';
  const app = JSON.parse(source.get('app.json')!.toString()) as Record<string, unknown>;
  source.set(
    'app.json',
    Buffer.from(
      JSON.stringify({
        ...app,
        access: [
          { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'Loads the tip of the day.' },
        ],
      }),
    ),
  );
  source.set(
    'src/App.tsx',
    Buffer.from(`import { useEffect, useState } from 'react';
import { web } from './kit/blocks';
export function App() {
  const [tip, setTip] = useState('Loading');
  useEffect(() => { web.get('${url}').then(({ data }) => setTip((data as { tip: string }).tip), (e: Error) => setTip(e.message)); }, []);
  return <p>{tip}</p>;
}`),
  );
  const { web, manifest, examples } = await subjectOf(planted, source);
  const expects: Walk = { data: 'examples', steps: [{ do: 'expectText', text: 'Drink before lunch' }] },
    answer = { [url]: { data: { tip: 'Drink before lunch' } } };
  const plain = new Stage(web, manifest, examples),
    known = new Stage(web, manifest, examples, answer);
  t.after(async () => {
    await plain.close();
    await known.close();
  });
  const silent = await replay(plain, expects);
  assert.equal(silent.says, 'unclear');
  assert.match(silent.why!, /asked for https:\/\/api\.example\.org\/v1\/today/);
  assert.equal((await replay(known, expects)).says, 'holds', 'the answers that came with the app are used');
  assert.equal(
    (await replay(known, { ...expects, web: { [url]: { data: { tip: 'Something else' } } } })).says,
    'breaks',
    'a walk can give its own',
  );
});
