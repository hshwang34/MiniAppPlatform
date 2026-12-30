import assert from 'node:assert/strict';
import { test } from 'node:test';
import { ScriptedAgent, type Hands, type Round } from '../src/agent/scripted.ts';
import { BadPhoto, cleanPhotos, pngSize } from '../src/browser/pictures.ts';
import { designApp } from '../src/mockup/design.ts';
import { PNG } from './fixtures.ts';

const PLAN = { decision: 'build', summary: 'A list.', assumptions: [], statements: ['a', 'b', 'c'] };
const sketch = (name: string, html = `<h1>${name}</h1>`) => ({
  name,
  description: 'Different.',
  html,
  css: 'h1{color:var(--accent)}',
});
const go = (act: (h: Hands) => Promise<void>, more: Partial<Round> = {}, signal?: AbortSignal) =>
  designApp({
    request: 'A list',
    agent: new ScriptedAgent([{ act, ...more }]),
    model: 'test',
    instructions: '',
    signal,
  });

test('a plan and different layouts become pictures', async () => {
  const design = await go(
    async (h) => {
      assert.ok(
        (await h.call('offer_layouts', { layouts: [sketch('One'), sketch('Two')] })).isError,
        'the plan comes first',
      );
      await h.call('submit_plan', PLAN);
      assert.match((await h.call('offer_layouts', { layouts: [sketch('One')] })).text, /2/);
      assert.match((await h.call('offer_layouts', { layouts: [sketch('One'), sketch('one')] })).text, /own name/);
      assert.match(
        (await h.call('offer_layouts', { layouts: [sketch('One'), sketch('Two', '<h1>One</h1>')] })).text,
        /same drawing/,
      );
      const reply = await h.call('offer_layouts', { layouts: [sketch('One'), sketch('Two')] });
      assert.equal(reply.images?.length, 2, reply.text);
    },
    { costUsd: 0.2 },
  );
  assert.equal(design.outcome, 'ready');
  assert.deepEqual(
    design.layouts.map((l) => l.name),
    ['One', 'Two'],
  );
  assert.deepEqual(pngSize(design.layouts[0]!.png), { width: 412, height: 915 });
  assert.equal(design.costUsd, 0.2);
});

test('a sketch that reaches out, runs code or is empty is not shown', async () => {
  const replies: string[] = [];
  const design = await go(async (h) => {
    await h.call('submit_plan', PLAN);
    for (const bad of [
      'Hi<img src="https://other.example/x.png">',
      'Hi<script>document.title = "x"</script>',
      '<div></div>',
    ]) {
      const reply = await h.call('offer_layouts', { layouts: [sketch('Good'), sketch('Bad', bad)] });
      assert.ok(reply.isError, bad);
      replies.push(reply.text);
    }
  });
  assert.equal(design.outcome, 'agent-failed');
  assert.match(replies[0]!, /^Bad: .*(no internet|Content Security Policy)/);
  assert.match(replies[2]!, /no text/);
});

test('other plans, limits and a stop show no layouts', async () => {
  const plan = (decision: string) => async (h: Hands) =>
    void (await h.call('submit_plan', { ...PLAN, decision, reason: 'Because.' }));
  assert.equal((await go(plan('decline'))).outcome, 'declined');
  assert.equal((await go(plan('offer_alternative'))).outcome, 'not-possible');
  assert.equal((await go(plan('build'), { reason: 'turns' })).outcome, 'limit');
  assert.equal((await go(plan('build'), {}, AbortSignal.abort())).outcome, 'stopped');
});

// One pixel. The test adds a location to it, as a phone's camera would.
const signal = new AbortController().signal;

test('a photo is drawn again without anything hidden in it', async () => {
  const [first] = await cleanPhotos([{ type: 'image/png', bytes: PNG }], signal);
  const secret = Buffer.from('Exif\0\0GPS 51.5007 N 0.1246 W');
  const length = Buffer.alloc(2);
  length.writeUInt16BE(secret.length + 2);
  // The hidden part goes right after the start of a JPEG, and more is added after its end.
  const tagged = Buffer.concat([
    first!.jpeg.subarray(0, 2),
    Buffer.from([0xff, 0xe1]),
    length,
    secret,
    first!.jpeg.subarray(2),
    Buffer.from('HIDDEN AT THE END'),
  ]);
  const [clean] = await cleanPhotos([{ type: 'image/jpeg', bytes: tagged }], signal);
  assert.deepEqual([clean!.width, clean!.height], [1, 1]);
  assert.ok(tagged.includes('GPS') && tagged.includes('HIDDEN'));
  assert.ok(!clean!.jpeg.includes('GPS') && !clean!.jpeg.includes('Exif') && !clean!.jpeg.includes('HIDDEN'));
});

test('something that is not a photo is refused', async () => {
  for (const bytes of [
    Buffer.from('<svg xmlns="http://www.w3.org/2000/svg"><script/></svg>'),
    Buffer.from('GIF89a'),
    PNG.subarray(0, 30),
  ]) {
    await assert.rejects(cleanPhotos([{ type: 'image/png', bytes }], signal), BadPhoto);
  }
});
