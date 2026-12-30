import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { Ajv2020 } from 'ajv/dist/2020.js';
import { isMoment } from '../src/app/manifest.ts';

const read = (name: string) =>
  JSON.parse(readFileSync(join(import.meta.dirname, '../contract/studio-api', name), 'utf8'));
interface Part {
  is: string;
  body: unknown;
}
const examples = read('examples.json') as {
  exchanges: { name: string; body?: Part; response: Part }[];
  events: { id: number; type: string; eventId?: number }[];
  design: { id: number; type: string; eventId?: number }[];
  stream: string;
  invalid: Part[];
};
const ajv = new Ajv2020({ allowUnionTypes: true, formats: { 'date-time': isMoment } }).addSchema(
  read('schema.json'),
  'api',
);
const problem = ({ is, body }: Part) => (ajv.validate(`api#/$defs/${is}`, body) ? '' : ajv.errorsText());

test('every example of the Studio contract fits its schema', () => {
  for (const { name, body, response } of examples.exchanges)
    for (const part of [body, response]) if (part) assert.equal(problem(part), '', name);
  for (const event of [...examples.events, ...examples.design])
    assert.equal(problem({ is: 'event', body: event }), '', event.type);
  assert.deepEqual(
    examples.design.map((e) => e.id),
    examples.design.map((_, i) => i + 1),
  );
  for (const part of examples.invalid) assert.notEqual(problem(part), '', JSON.stringify(part));
  assert.deepEqual(
    examples.events.map((e) => e.id),
    examples.events.map((_, i) => i + 1),
  );
  assert.deepEqual(JSON.parse(/^data: (.*)$/m.exec(examples.stream)![1]!), examples.events[5]);
  const types = Object.keys(read('schema.json').$defs)
    .filter((k) => k.startsWith('event_'))
    .map((k) => k.slice(6));
  assert.deepEqual(
    [...new Set([...examples.events, ...examples.design].map((e) => e.type))].sort(),
    types.sort(),
    'there is an example of every event',
  );
});

test('a finished remix can say that it is one, and only by saying true', () => {
  const ready = [...examples.events, ...examples.design].find((e) => e.type === 'ready');
  assert.ok(ready);
  assert.equal(problem({ is: 'event', body: { ...ready, remix: true } }), '');
  for (const remix of [false, 'yes', 1, null]) {
    assert.notEqual(problem({ is: 'event', body: { ...ready, remix } }), '', JSON.stringify(remix));
  }
});

test('the preview says what the app would use, and the contract knows the field', () => {
  const previews = [...examples.events, ...examples.design].filter((e) => e.type === 'preview') as unknown as {
    uses?: string[];
  }[];
  const withUses = previews.find((e) => e.uses);
  assert.ok(withUses, 'an example of a preview with uses');
  assert.ok(
    previews.some((e) => !e.uses),
    'and one of an app that uses nothing',
  );
  assert.deepEqual(withUses.uses, ['Weather (Open-Meteo)', 'https://api.example.org/v1/']);
  // Left out when it is nothing, and never anything but lines of text.
  for (const uses of [[], [7], [''], ['x'.repeat(301)], 'Weather', Array.from({ length: 21 }, (_, i) => `line ${i}`)]) {
    assert.notEqual(problem({ is: 'event', body: { ...withUses, uses } }), '', JSON.stringify(uses));
  }
});
