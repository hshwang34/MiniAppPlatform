// Small faults are planted in copies of an app, to see whether its own tests notice. No AI.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readScenarios } from '../src/browser/scenario.ts';
import { tryFault } from '../src/quality/faults.ts';
import { ALL, subjectOf } from '../src/quality/planted.ts';
import { Stage, type Walk } from '../src/quality/walk.ts';

const good = ALL.find((p) => p.id === 'good-water')!;
const drink = { do: 'tap', role: 'button', name: 'Drink a glass' } as const;
const sees = (text: string) => ({ do: 'expectText', text }) as const;

test("the app's own tests notice a fault that they look at", async () => {
  const water = await subjectOf(good, await good.make());
  const stage = new Stage(water.web, water.manifest, water.examples);
  try {
    const { source } = water,
      { scenarios } = readScenarios(source.get('scenario.json')!.toString(), water.manifest);
    const fault = { path: 'src/water.ts', old: 'glasses: 1 }', new: 'glasses: 2 }' };
    const proof: Walk = { data: 'empty', steps: [drink, sees('1 glasses today')] };
    const says = async (more = {}) => (await tryFault({ source, stage, fault, proof, scenarios, ...more })).says;
    assert.equal(await says(), 'noticed');
    assert.equal(await says({ fault: { ...fault, new: 'glasses: }' } }), 'not real', 'it does not compile');
    assert.equal(
      await says({ scenarios: [{ ...scenarios[0]!, steps: [sees('Never there')] }] }),
      'unclear',
      'a test that fails anyway notices nothing',
    );
    assert.equal(
      await says({ proof: { data: 'empty', steps: [sees('Never there')] } }),
      'unclear',
      'steps that fail on the app itself show no fault',
    );
    assert.equal(await says({ scenarios: [] }), 'unclear');
  } finally {
    await stage.close();
  }
});
