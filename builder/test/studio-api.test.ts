import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { Ajv2020 } from 'ajv/dist/2020.js';
import { isMoment } from '../src/manifest.ts';

const read = (name: string) => JSON.parse(readFileSync(join(import.meta.dirname, '../contract/studio-api', name), 'utf8'));
interface Part { is: string; body: unknown }
const examples = read('examples.json') as {
  exchanges: { name: string; body?: Part; response: Part }[]; events: { id: number; type: string; eventId?: number }[]; design: { id: number; type: string; eventId?: number }[]; stream: string; invalid: Part[];
};
const ajv = new Ajv2020({ allowUnionTypes: true, formats: { 'date-time': isMoment } }).addSchema(read('schema.json'), 'api');
const problem = ({ is, body }: Part) => (ajv.validate(`api#/$defs/${is}`, body) ? '' : ajv.errorsText());

test('every example of the Studio contract fits its schema', () => {
  for (const { name, body, response } of examples.exchanges) for (const part of [body, response]) if (part) assert.equal(problem(part), '', name);
  for (const event of [...examples.events, ...examples.design]) assert.equal(problem({ is: 'event', body: event }), '', event.type);
  assert.deepEqual(examples.design.map((e) => e.id), examples.design.map((_, i) => i + 1));
  for (const part of examples.invalid) assert.notEqual(problem(part), '', JSON.stringify(part));
  assert.deepEqual(examples.events.map((e) => e.id), examples.events.map((_, i) => i + 1));
  assert.deepEqual(JSON.parse(/^data: (.*)$/m.exec(examples.stream)![1]!), examples.events[5]);
  const types = Object.keys(read('schema.json').$defs).filter((k) => k.startsWith('event_')).map((k) => k.slice(6));
  assert.deepEqual([...new Set([...examples.events, ...examples.design].map((e) => e.type))].sort(), types.sort(), 'there is an example of every event');
});
