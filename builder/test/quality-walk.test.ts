// Finished apps are opened in a browser and used, with their widgets. No AI.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { ALL, subjectOf } from '../src/quality/planted.ts';
import { replay } from '../src/quality/replay.ts';
import { measure } from '../src/quality/measure.ts';
import { Stage, walkProblems, type Walk } from '../src/quality/walk.ts';
import { compareWidget } from '../src/quality/widget.ts';

const stages = new Map<string, Stage>();
const open = async (id: string) => {
  const planted = ALL.find((p) => p.id === id)!;
  const { web, manifest, examples } = await subjectOf(planted, await planted.make());
  const stage = new Stage(web, manifest, examples);
  stages.set(id, stage);
  return stage;
};
let good: Stage;
before(async () => {
  good = await open('good-water');
});
after(async () => {
  for (const s of stages.values()) await s.close();
});
const walk = (steps: Walk['steps'], data: Walk['data'] = 'examples'): Walk => ({ data, steps });
const drink = { do: 'tap', role: 'button', name: 'Drink a glass' } as const;
const press = { do: 'pressWidget', name: 'Drink a glass' } as const;
const widget = (text: string) => ({ do: 'expectWidget', text }) as const;

test('a walk uses the app and its widget with the same saved items', async () => {
  const seen = await good.walk(
    walk([
      { do: 'expectText', text: '5 glasses today' },
      widget('5 glasses today'),
      drink,
      widget('6 glasses today'),
      press,
      { do: 'expectText', text: '7 glasses today' },
      widget('7 glasses today'),
      { do: 'expectSaved', type: 'day', count: 3 },
    ]),
  );
  assert.equal(seen.stopped, undefined, JSON.stringify(seen.steps));
  assert.ok(seen.png && seen.widget?.png);
  assert.deepEqual(
    seen.pressed?.map((c) => c.kind),
    ['update'],
  );
  const again = await good.walk(walk([{ do: 'expectText', text: '5 glasses today' }]));
  assert.equal(again.stopped, undefined, 'nothing is left of the walk before');
});

test('the clock moves for the app, its widget and what is saved', async () => {
  const seen = await good.walk(
    walk([
      { do: 'moveClock', hours: 24 },
      { do: 'expectText', text: '0 glasses today' },
      widget('0 glasses today'),
      press,
      { do: 'expectSaved', type: 'day', count: 4 },
      widget('1 glasses today'),
    ]),
  );
  assert.equal(seen.stopped, undefined, JSON.stringify(seen.steps));
});

test('a walk says whether the app or the walk was wrong', async () => {
  const kind = async (w: Walk) => {
    const r = await replay(good, w);
    return r.says;
  };
  assert.equal(await kind(walk([{ do: 'expectText', text: '9 glasses today' }])), 'breaks');
  assert.equal(
    await kind(
      walk([
        { do: 'tap', role: 'button', name: 'No such button' },
        { do: 'expectText', text: '5' },
      ]),
    ),
    'unclear',
  );
  assert.equal(await kind(walk([{ do: 'pressWidget', name: 'No such button' }, widget('5')])), 'unclear');
  assert.match(
    walkProblems(walk([{ do: 'expectSaved', type: 'book', count: 1 }]), good.manifest, true)[0]!,
    /no data type called book/,
  );
  assert.match(walkProblems(walk([widget('5')]), good.manifest, false)[0]!, /no widget/);
});

test('code alone finds a widget that shows another number than its app', async () => {
  const says = async (stage: Stage) => (await compareWidget(stage, [])).map((c) => c.says);
  assert.deepEqual([...new Set(await says(good))], ['agrees']);
  assert.ok((await says(await open('widget-yesterday'))).includes('differs'));
  const press = (await compareWidget(await open('widget-twice'), [])).at(-1)!;
  assert.match(press.why ?? '', /same words saves something else/, 'a press that counts twice');
});

test('a press that counts twice is shown by steps, and is the known fault', async () => {
  const planted = ALL.find((p) => p.id === 'widget-twice')!,
    twice = stages.get('widget-twice') ?? (await open('widget-twice'));
  const proof = walk([press, widget('6 glasses today')]);
  assert.equal((await replay(twice, proof)).says, 'breaks');
  const bug = {
    title: 'One press adds two',
    severity: 'serious',
    about: 'widget',
    because: 'x',
    says: 'confirmed',
    found: 'by using it',
  } as const;
  assert.equal((await measure(planted, { widget: [], promises: [], bugs: [{ ...bug, walk: proof }] })).found, true);
  // It fails on the good app too, so it is not about this fault.
  assert.equal(
    (await measure(planted, { widget: [], promises: [], bugs: [{ ...bug, walk: walk([widget('99 glasses')]) }] }))
      .found,
    false,
  );
});
