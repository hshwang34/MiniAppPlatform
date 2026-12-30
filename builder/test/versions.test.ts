import assert from 'node:assert/strict';
import { readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { ScriptedAgent } from '../src/agent/scripted.ts';
import type { CheckedApp } from '../src/check/result.ts';
import { incompatibilities, resetsAssistantAccess } from '../src/app/compat.ts';
import {
  describeApp,
  type AppDescription,
  type BasicAction,
  type DataType,
  type ValueSchema,
} from '../src/app/manifest.ts';
import { runBuilder } from '../src/build/run.ts';
import { manyFrom, sampleValue } from '../src/app/samples.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { newAppId, Versions } from '../src/deliver/versions.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const description = JSON.parse(books.get('app.json')!.toString()) as AppDescription;

test('data types may only grow', () => {
  const type = (schema: Partial<ValueSchema>): DataType[] => [
    {
      name: 't',
      title: 'T',
      schema: {
        type: 'object',
        additionalProperties: false,
        properties: { v: { type: 'string', ...schema } as ValueSchema },
      },
    },
  ];
  const allowed: [Partial<ValueSchema>, Partial<ValueSchema>][] = [
    [{ maxLength: 5 }, { maxLength: 6 }],
    [{ minLength: 2 }, {}],
    [{ enum: ['a'] }, { enum: ['b', 'a'] }],
    [{ enum: ['a'] }, {}],
    [{ const: 'a' }, { enum: ['a', 'b'] }],
    [{ type: 'integer' }, { type: 'number' }],
    [
      { type: 'integer', minimum: 1, maximum: 5 },
      { type: 'integer', minimum: 0, maximum: 9 },
    ],
    [
      { type: 'integer', exclusiveMinimum: 0 },
      { type: 'integer', minimum: 0 },
    ],
    [{ title: 'A' }, { title: 'B' }],
    [{ format: 'date' }, {}],
  ];
  for (const [a, b] of allowed) assert.deepEqual(incompatibilities(type(a), type(b)), [], JSON.stringify([a, b]));
  const refused: [Partial<ValueSchema>, Partial<ValueSchema>][] = [
    [{}, { maxLength: 6 }],
    [{ maxLength: 6 }, { maxLength: 5 }],
    [{ minLength: 1 }, { minLength: 2 }],
    [{}, { enum: ['a'] }],
    [{ enum: ['a', 'b'] }, { enum: ['a'] }],
    [{ enum: ['a', 'b'] }, { const: 'a' }],
    [{ type: 'number' }, { type: 'integer' }],
    [{}, { type: 'boolean' }],
    [{ type: 'integer' }, { type: 'string' }],
    [
      { type: 'integer', minimum: 0 },
      { type: 'integer', minimum: 1 },
    ],
    [
      { type: 'integer', minimum: 0 },
      { type: 'integer', exclusiveMinimum: 0 },
    ],
    [
      { type: 'number', maximum: 5 },
      { type: 'number', maximum: 4 },
    ],
    [{ type: 'array' }, { type: 'array', items: { type: 'string' } }],
    [
      { type: 'array', items: { type: 'string' } },
      { type: 'array', items: { type: 'string', maxLength: 3 } },
    ],
    [{ type: 'array' }, { type: 'array', maxItems: 3 }],
    [{}, { format: 'date' }],
    [{ format: 'date' }, { format: 'date-time' }],
  ];
  for (const [a, b] of refused) assert.equal(incompatibilities(type(a), type(b)).length, 1, JSON.stringify([a, b]));

  const whole = (schema: Partial<ValueSchema>): DataType[] => [
    {
      name: 't',
      title: 'T',
      schema: {
        type: 'object',
        additionalProperties: false,
        properties: { a: { type: 'string' } },
        ...schema,
      } as ValueSchema,
    },
  ];
  assert.deepEqual(
    incompatibilities(whole({}), [
      ...whole({ properties: { a: { type: 'string' }, b: { type: 'string' } } }),
      { ...whole({})[0]!, name: 'u' },
    ]),
    [],
  );
  assert.equal(incompatibilities(whole({}), []).length, 1, 'a removed type');
  assert.equal(incompatibilities(whole({}), whole({ properties: {} })).length, 1, 'a removed field');
  assert.equal(incompatibilities(whole({}), whole({ required: ['a'] })).length, 1, 'a newly required field');
  assert.equal(
    incompatibilities(
      whole({ properties: { constructor: { type: 'string' } } as unknown as Record<string, ValueSchema> }),
      whole({ properties: {} }),
    ).length,
    1,
    'a name every object has',
  );
});

test('the person hears when assistant access will turn off', () => {
  const manifest = describeApp(JSON.stringify(description), { id: 'dev.miniapp.made.a', versionCode: 1 }).manifest!;
  assert.equal(
    resetsAssistantAccess(manifest, { ...manifest, versionCode: 2, version: '1.1', name: 'New name' }),
    false,
  );
  assert.equal(resetsAssistantAccess(manifest, { ...manifest, tools: manifest.tools.slice(1) }), true);
  const offering = (basicTools?: BasicAction[]) => ({
    ...manifest,
    dataTypes: manifest.dataTypes.map(({ basicTools: _, ...t }) => ({ ...t, ...(basicTools ? { basicTools } : {}) })),
  });
  const only = (unique?: string[]) => ({
    ...manifest,
    dataTypes: manifest.dataTypes.map((t) => ({ ...t, ...(unique ? { unique } : {}) })),
  });
  assert.equal(resetsAssistantAccess(only(), only(['a'])), true, 'a rule about what may be saved');
  assert.equal(resetsAssistantAccess(only(['a', 'b']), only(['b', 'a'])), false, 'the same rule');
  assert.equal(resetsAssistantAccess(offering(), offering(['find'])), true);
  assert.equal(
    resetsAssistantAccess(offering(), offering(['delete', 'find', 'add', 'change'])),
    false,
    'all four is what an app gets anyway',
  );
});

test('a schema that asks for huge items is refused before any are made', () => {
  const problems = (field: object) =>
    describeApp(
      JSON.stringify({
        name: 'A',
        recordsReason: 'r',
        examples: { a: [{}, {}, {}] },
        dataTypes: [
          { name: 'a', title: 'A', schema: { type: 'object', additionalProperties: false, properties: { f: field } } },
        ],
        tools: [
          {
            name: 't',
            description: 't',
            annotations: { readOnlyHint: true },
            inputSchema: { type: 'object', additionalProperties: false, properties: { f: field } },
          },
        ],
      }),
      { id: 'dev.miniapp.made.a', versionCode: 1 },
    ).problems;
  const list = (minItems: number, items: object) => ({ type: 'array', minItems, items });
  const text = { type: 'string' };
  for (const huge of [
    { type: 'string', minLength: 1e9 },
    list(1e9, text),
    list(1e300, list(1e300, text)),
    [1, 2, 3, 4, 5, 6].reduce<object>((inner) => list(100, inner), text),
    list(1000, { type: 'string', enum: ['x'.repeat(1000)] }),
    list(1000, { type: 'string', const: 'x'.repeat(1000) }),
  ]) {
    const found = problems(huge);
    assert.equal(found.filter((p) => /more than 64 KB/.test(p)).length, 2, JSON.stringify(found).slice(0, 300));
    assert.throws(() => sampleValue(huge as ValueSchema), /too large/);
  }
  assert.deepEqual(problems(list(7, { type: 'string', minLength: 10, maxLength: 5000 })), []);
});

test('a unique rule is checked, in the examples too, and the test data follows it', () => {
  const made = (unique: string[], items = ['Dune', 'Emma', 'Ulysses']) =>
    describeApp(
      JSON.stringify({
        name: 'Books',
        recordsReason: 'r',
        tools: [],
        examples: { book: items.map((title) => ({ title, at: '2026-07-15T09:00:00Z', pages: 1 })) },
        dataTypes: [
          {
            name: 'book',
            title: 'Book',
            unique,
            schema: {
              type: 'object',
              additionalProperties: false,
              required: ['title', 'at', 'pages'],
              properties: {
                title: { type: 'string', maxLength: 20 },
                at: { type: 'string', format: 'date-time' },
                pages: { type: 'integer' },
                note: { type: 'string' },
              },
            },
          },
        ],
      }),
      { id: 'dev.miniapp.made.a', versionCode: 1 },
    );
  const { manifest, app, problems } = made(['title']);
  assert.deepEqual(problems, []);
  for (const wrong of ['at', 'pages', 'note', 'author', 'constructor'])
    assert.match(made([wrong]).problems[0]!, /can only be in "unique"/, wrong);
  assert.match(made(['title'], ['Dune', 'Emma', 'Dune']).problems.join(), /two items with the same title/);
  const many = manyFrom(app!.examples.book!, manifest!.dataTypes[0]);
  assert.equal(new Set(many.map((b) => b.title)).size, 400);
  assert.equal(many.length, 400);
});

const finished = (id: string, versionCode: number): CheckedApp => {
  const { app, manifest } = describeApp(JSON.stringify(description), { id, versionCode });
  return { source: books, description: app!, manifest: manifest!, web: new Map([['assets/a.js', Buffer.from('x')]]) };
};

test('versions are numbered, whole, and never replaced', async (t) => {
  const folder = await tempFolder(t);
  const versions = new Versions(folder);
  const id = newAppId();
  assert.match(id, /^dev\.miniapp\.made\.a[0-9a-f]{12}$/);
  await versions.add(finished(id, 1));
  const two = await Promise.allSettled([versions.add(finished(id, 2)), versions.add(finished(id, 2))]);
  assert.equal(two.filter((r) => r.status === 'fulfilled').length, 1, 'only one of two at once');
  await assert.rejects(versions.add(finished(id, 2)), /finished first/);
  await assert.rejects(versions.add(finished(id, 4)), /finished first/);
  assert.deepEqual((await readdir(join(folder, id))).sort(), ['1', '2'], 'no drafts are left');
  // A listing that nobody approved is not kept with the version, in any form.
  assert.ok(books.has('listing.json'));
  assert.deepEqual(
    (await versions.read(id, 1)).source,
    new Map([...books].filter(([path]) => path !== 'listing.json')),
  );
  await assert.rejects(versions.numbers('../../outside'), /Not an app ID/);
});

test("the worlds of the person's other widgets are known, from the newest version of each app", async (t) => {
  const folder = await tempFolder(t),
    versions = new Versions(folder),
    [one, two, three] = [newAppId(), newAppId(), newAppId()];
  const drawn = (id: string, n: number, world: string) => {
    const app = finished(id, n);
    return {
      ...app,
      source: withFiles(app.source, { 'src/Widget.tsx': world && `export const world = '${world}';\n` }),
    };
  };
  await versions.add(drawn(one, 1, 'a jar'));
  await versions.add(drawn(one, 2, 'a kite'));
  await versions.add(drawn(two, 1, 'a drum'));
  await versions.add(drawn(three, 1, ''));
  assert.deepEqual(await versions.worlds(), ['a drum', 'a kite'], 'an app from before there were worlds has none');
  assert.deepEqual(await versions.worlds(two), ['a kite'], 'an app may keep its own');
});

test('a version can follow an earlier one than the latest', async (t) => {
  const versions = new Versions(await tempFolder(t));
  const id = newAppId();
  const version = (n: number, status: string) => {
    const app = finished(id, n);
    return {
      ...app,
      description: { ...app.description, examples: { book: [{ title: 'x', added: '2026-07-12', status }] } },
    };
  };
  await versions.add(version(1, 'reading'));
  await versions.add(version(2, 'stopped'));
  await versions.add(version(3, 'finished'), { after: 1 });
  const statuses = async (n: number) => (await versions.read(id, n)).samples.book!.map((b) => b.status);
  assert.deepEqual(await statuses(3), ['reading', 'finished'], 'nobody ever had version 2');
  await versions.add(version(4, 'x'), { after: null });
  assert.deepEqual(await statuses(4), ['x']);
});

test('make an app, change it, then go back without losing anything saved since', async (t) => {
  const versions = new Versions(join(await tempFolder(t), 'apps'));
  const id = newAppId();
  const files = (source: Map<string, Buffer>) => Object.fromEntries([...source].map(([k, v]) => [k, v.toString()]));
  const PLAN = { decision: 'build', summary: 'Books', assumptions: [], statements: ['a', 'b', 'c'] };
  const make = async (request: string, write: Record<string, string>, start = books) => {
    const report = await runBuilder({
      guard: null,
      request,
      model: 'test',
      instructions: '',
      start,
      checker: await versions.checker(id),
      agent: new ScriptedAgent([
        {
          async act(h) {
            await h.call('submit_plan', PLAN);
            await h.write(write);
          },
        },
      ]),
      accept: async (app) => void (await versions.add(app)),
      limits: { repairs: 0 },
    });
    assert.equal(report.outcome, 'ready', `${report.message} ${JSON.stringify(report.checks.at(-1))}`);
  };
  await make('A book list', files(books), await template());

  // Version 2 adds a rating and one more status.
  const next = structuredClone(description);
  const { properties } = next.dataTypes[0]!.schema;
  properties!.rating = { type: 'integer', title: 'Rating', minimum: 1, maximum: 5 };
  properties!.status!.enum!.push('stopped');
  next.examples.book = [
    ...next.examples.book!,
    { title: 'Glass Harbour', added: '2026-07-12', status: 'stopped', rating: 4 },
  ];
  await make(
    'Add ratings',
    {
      'app.json': JSON.stringify(next),
      'src/books.ts': books
        .get('src/books.ts')!
        .toString()
        .replace("'done' }", "'done' | 'stopped'; rating?: number }"),
      'src/App.tsx': books
        .get('src/App.tsx')!
        .toString()
        .replace('<br />', '{b.data.rating ? ` ${b.data.rating} of 5` : null}<br />'),
    },
    (await versions.latest(id))!.source,
  );

  const { checked, version } = await versions.goBack(id, 1);
  assert.deepEqual(checked.problems, []);
  assert.equal(version!.number, 3);
  assert.equal(version!.bringsBack, 1);
  assert.equal(version!.resetsAccess, false, 'the same tools and data types as version 2');
  assert.deepEqual(version!.manifest.dataTypes, next.dataTypes, 'the data types of version 2 stay');
  assert.equal(
    version!.source.get('src/App.tsx')!.toString(),
    books.get('src/App.tsx')!.toString(),
    'the screen of version 1',
  );
  assert.ok(
    version!.samples.book!.some((b) => b.rating === 4),
    'samples from every version are kept',
  );
  assert.deepEqual(await versions.numbers(id), [1, 2, 3]);
});

test('a version that was stored before a rule for new code existed can still be read', async (t) => {
  const folder = await tempFolder(t);
  const versions = new Versions(folder);
  const id = newAppId();
  const old = withFiles(books, {
    'src/App.tsx':
      books.get('src/App.tsx')!.toString() +
      '\nexport const sheet = () => document.styleSheets[0]?.insertRule(".a { color: red }");\n',
    'src/old.css': 'input::-webkit-calendar-picker-indicator { opacity: 0.5; }\n',
  });
  await versions.add({ ...finished(id, 1), source: old });
  const read = await versions.read(id, 1);
  assert.match(read.source.get('src/App.tsx')!.toString(), /insertRule/);
  // The same files, written by an agent now, are refused.
  const { problems } = await collect(join(folder, id, '1', 'source'));
  assert.match(problems.map((p) => p.message).join('\n'), /makes a style sheet in code/);
});

test('a listing that was cut off while it was written does not make the version unreadable, and can be written again', async (t) => {
  const folder = await tempFolder(t);
  const versions = new Versions(folder);
  const id = newAppId();
  await versions.add(finished(id, 1));
  const home = join(folder, id, '1');
  await writeFile(join(home, 'listing.json'), '{ "tagline": "Read');
  assert.equal((await versions.read(id, 1)).listing, undefined);
  const listing = books.get('listing.json')!.toString();
  assert.deepEqual((await versions.complete(id, 1, listing, [])).problems, []);
  assert.deepEqual((await versions.read(id, 1)).listing, JSON.parse(listing));
  assert.match((await versions.complete(id, 1, listing, [])).problems.join(), /already has its listing/);
  assert.deepEqual(
    (await readdir(home)).filter((name) => name.includes('listing')),
    ['listing.json'],
    'nothing half-written is left',
  );
});

test('going back works past a feature that was added later, and with a version that replaced something itself', async (t) => {
  const versions = new Versions(join(await tempFolder(t), 'apps'));
  const id = newAppId();
  await versions.add(finished(id, 1));
  const own = (JSON.parse(books.get('scenario.json')!.toString()) as { scenarios: { name: string }[] }).scenarios;
  // Version 2 gives up one thing version 1 did, and says so.
  const second = {
    scenarios: own.filter((s) => s.name !== 'A full shelf'),
    replaced: [{ scenario: 'A full shelf', because: 'The count is shown in another way now.' }],
  };
  await versions.add({ ...finished(id, 2), source: withFiles(books, { 'scenario.json': JSON.stringify(second) }) });
  // Version 3 adds something, with a scenario for it.
  const app = books.get('src/App.tsx')!.toString();
  assert.ok(app.includes('      <Card>'));
  const third = {
    scenarios: [
      ...second.scenarios,
      { name: 'It greets you', data: 'examples', steps: [{ do: 'expectText', text: 'Shelf of wonders' }] },
    ],
  };
  await versions.add({
    ...finished(id, 3),
    source: withFiles(books, {
      'scenario.json': JSON.stringify(third),
      'src/App.tsx': app.replace('      <Card>', () => '      <p>Shelf of wonders</p>\n      <Card>'),
    }),
  });

  const { checked, version } = await versions.goBack(id, 2);
  assert.deepEqual(checked.problems, []);
  assert.equal(version!.number, 4);
  assert.equal(version!.bringsBack, 2);
});

test('going back stops if the old screen cannot show newer items', async (t) => {
  const versions = new Versions(join(await tempFolder(t), 'apps'));
  const id = newAppId();
  // Version 1 crashes on any status it does not know.
  const strict = withFiles(books, {
    'src/App.tsx': books
      .get('src/App.tsx')!
      .toString()
      .replace('<br />', ' {{ want: "Want", reading: "Reading", done: "Done" }[b.data.status].toUpperCase()}<br />'),
  });
  await versions.add({ ...finished(id, 1), source: strict });
  const next = structuredClone(description);
  next.dataTypes[0]!.schema.properties!.status!.enum!.push('stopped');
  next.examples.book = [...next.examples.book!, { title: 'Glass Harbour', added: '2026-07-12', status: 'stopped' }];
  const { app, manifest } = describeApp(JSON.stringify(next), { id, versionCode: 2 });
  await versions.add({
    ...finished(id, 2),
    source: withFiles(books, { 'app.json': JSON.stringify(next) }),
    description: app!,
    manifest: manifest!,
  });
  const { checked, version } = await versions.goBack(id, 1);
  assert.equal(version, undefined);
  assert.match(
    checked.problems.map((p) => `[${p.group}] ${p.message}`).join(),
    /\[data\] With items from earlier versions/,
  );
  assert.deepEqual(await versions.numbers(id), [1, 2]);
});
