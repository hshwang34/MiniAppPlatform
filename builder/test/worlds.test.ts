// The library that widgets are drawn from: every example has to pass what is asked of any widget.
// After a change to one, take its pictures again: WRITE_PICTURES=1 node --test test/worlds.test.ts
import assert from 'node:assert/strict';
import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppChecker } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { WIDGET } from '../src/app/source.ts';
import { Versions } from '../src/deliver/versions.ts';
import { sameWorld, worldOf, WORLDS, worlds, worldTools, worldList } from '../src/app/worlds.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const examples = worlds().flatMap((world) => (world.example ? [world.example] : []));

test('every world says what it suits and how it is made, and names are never twice the same', async () => {
  assert.ok(worlds().length >= 30);
  for (const { name, suits, text } of worlds()) {
    assert.ok(suits.length > 15, name);
    for (const part of ['Ground', 'Lettering', 'Moves', 'Wide', 'Press'])
      assert.match(text, new RegExp(`^${part}: .{4,}$`, 'm'), `${name} says nothing about: ${part}`);
  }
  assert.equal(new Set(worlds().map((w) => w.name.toLowerCase())).size, worlds().length);
  const folders = (await readdir(WORLDS, { withFileTypes: true })).filter((e) => e.isDirectory()).map((e) => e.name);
  assert.deepEqual(folders.sort(), [...examples].sort());
});

test('a world is read from the widget, and two names of the same thing are the same', async (t) => {
  assert.equal(
    worldOf(new Map([[WIDGET, Buffer.from("import a from 'b';\nexport const world = 'a café stamp card';\n")]])),
    'a café stamp card',
  );
  assert.equal(worldOf(new Map([[WIDGET, Buffer.from('export const world = "Mia\'s jar"')]])), "Mia's jar");
  assert.equal(worldOf(await template()), undefined);
  assert.ok(sameWorld('A departure-board', 'the departure board') && !sameWorld('a jar', 'a jam jar'));
  assert.deepEqual(await new Versions(await tempFolder(t)).worlds(), [], 'nobody has made an app yet');
});

test('the agent can open worlds with their code and pictures', async () => {
  const [open] = worldTools([], () => {});
  const found = await open!.run({ names: ['departure board', 'Radar', 'Teapot'] });
  assert.equal(found.images?.length, 2, 'only one of them has an example');
  assert.match(found.text, /export function Widget/);
  assert.match(found.text, /## Radar/);
  assert.match(found.text, /Not in the library: Teapot/);
  assert.ok((await open!.run({ names: ['Teapot'] })).isError);
  assert.ok(worldList().includes('Departure board (with an example)'));
});

describe('the examples', { concurrency: 3 }, () => {
  const widgetChecks = async (items: object, dataTypes: Record<string, object>, files: Record<string, string>) => {
    const app = {
      name: 'Example',
      about: 'An app for one example of the library',
      recordsReason: 'To keep what is typed',
      tools: [],
      examples: items,
      dataTypes: Object.entries(dataTypes).map(([name, schema]) => ({ name, title: name, schema })),
    };
    const source = withFiles(await template(), { 'app.json': JSON.stringify(app), ...files });
    assert.ok(worldOf(source));
    const { problems, shots, ran } = await new AppChecker({
      identity: { id: 'dev.miniapp.example', versionCode: 1 },
      only: 'widget',
    }).check(source);
    assert.deepEqual(
      problems.filter((p) => p.group !== 'listing').map((p) => `[${p.group}] ${p.message}`),
      [],
    );
    assert.ok(ran.includes('widget'));
    return shots;
  };

  test('the example in the instructions passes them too', async () => {
    const guide = await readFile(join(import.meta.dirname, '../template/AGENT.md'), 'utf8');
    const code = /```tsx\n(import \{ format, subDays \}[\s\S]*?)```/.exec(guide)![1]!;
    const evening = {
      type: 'object',
      additionalProperties: false,
      required: ['day'],
      properties: { day: { type: 'string', title: 'Day', format: 'date' } },
    };
    const shots = await widgetChecks(
      { evening: ['2026-07-14', '2026-07-12', '2026-07-11'].map((day) => ({ day })) },
      { evening },
      { [WIDGET]: code },
    );
    if (process.env.PICTURES_IN)
      for (const { name, png } of shots)
        await writeFile(join(process.env.PICTURES_IN, `candle-${name.replace(/\W+/g, '-')}.png`), png);
  });

  for (const example of examples) {
    test(`${example} passes the checks of a widget`, async () => {
      const file = async (name: string) => readFile(join(WORLDS, example, name), 'utf8');
      const { dataTypes, examples: items } = JSON.parse(await file('data.json')) as {
        dataTypes: Record<string, object>;
        examples: object;
      };
      const shots = await widgetChecks(items, dataTypes, {
        'src/world.css': await file('world.css'),
        [WIDGET]: await file('Widget.tsx'),
      });
      if (process.env.WRITE_PICTURES)
        for (const size of ['small', 'wide'])
          await writeFile(
            join(WORLDS, example, `${size}.png`),
            shots.find((s) => s.name === `Widget, ${size}, with the examples`)!.png,
          );
      for (const size of ['small', 'wide'])
        assert.ok((await readFile(join(WORLDS, example, `${size}.png`))).length > 500);
    });
  }
});
