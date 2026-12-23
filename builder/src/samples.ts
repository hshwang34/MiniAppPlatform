import type { Json, JsonObject, ValueSchema } from './manifest.ts';

const DAY = /^\d{4}-\d{2}-\d{2}$/;
export const MANY = 400;

/** Makes a valid value. The same schema and index always give the same value. */
export function sampleValue(schema: ValueSchema, index = 0): Json {
  if (schema.const !== undefined) return schema.const;
  if (schema.enum) return schema.enum[index % schema.enum.length]!;
  switch (schema.type) {
    case 'boolean': return index % 2 === 0;
    case 'integer':
    case 'number': return sampleNumber(schema, index);
    case 'string': {
      const text = `Sample ${index + 1}`;
      const least = schema.minLength ?? 0, most = schema.maxLength ?? 200;
      if (least === 10 && most === 10) return shiftDay('2026-07-15', -index);
      return text.padEnd(least, ' text').slice(0, most);
    }
    case 'array': return Array.from({ length: Math.max(schema.minItems ?? 0, Math.min(1, schema.maxItems ?? 1)) }, (_, i) => sampleValue(schema.items ?? { type: 'string' }, index + i));
    case 'object': return Object.fromEntries(Object.entries(schema.properties ?? {}).map(([name, child]) => [name, sampleValue(child, index)]));
  }
}

function sampleNumber(schema: ValueSchema, index: number): number {
  const step = schema.type === 'integer' ? 1 : 0.5;
  const low = Math.max(schema.minimum ?? -Infinity, schema.exclusiveMinimum !== undefined ? schema.exclusiveMinimum + step : -Infinity);
  const high = Math.min(schema.maximum ?? Infinity, schema.exclusiveMaximum !== undefined ? schema.exclusiveMaximum - step : Infinity);
  const from = Number.isFinite(low) ? low : Number.isFinite(high) ? high - 10 : 1;
  const first = schema.type === 'integer' ? Math.ceil(from) : from;
  const room = Number.isFinite(high) ? Math.floor(high - first) : 1000;
  return first + (room > 0 ? index % (room + 1) : 0);
}

export function shiftDay(day: string, by: number): string {
  return new Date(Date.parse(`${day}T00:00:00Z`) + by * 86_400_000).toISOString().slice(0, 10);
}

/** Repeats the agent's examples. Plain dates move back a day each time, so there is one item a day. */
export function manyFrom(examples: JsonObject[], count = MANY): JsonObject[] {
  if (!examples.length) return [];
  return Array.from({ length: count }, (_, i) => {
    const day = count - 1 - i; // Oldest first, as they would have been saved.
    return Object.fromEntries(Object.entries(examples[i % examples.length]!).map(([key, value]) =>
      [key, typeof value === 'string' && DAY.test(value) ? shiftDay('2026-07-15', -day) : value]));
  });
}

/** A valid input for a tool. Values come from saved items where a name matches, so the tool finds something. */
export function toolInput(schema: ValueSchema, saved: { id: string; data: JsonObject }[], onlyRequired: boolean): JsonObject {
  const input: JsonObject = {};
  for (const [name, child] of Object.entries(schema.properties ?? {})) {
    if (onlyRequired && !schema.required?.includes(name)) continue;
    const known = /(^|_)id$|Id$/.test(name) ? saved[0]?.id : saved.find((item) => name in item.data)?.data[name];
    input[name] = known !== undefined && fits(child, known) ? known : sampleValue(child);
  }
  return input;
}

const fits = (schema: ValueSchema, value: Json) => (schema.enum ? schema.enum.includes(value as never)
  : schema.type === 'integer' ? Number.isInteger(value) && inRange(schema, value as number)
  : schema.type === 'number' ? typeof value === 'number' && inRange(schema, value)
  : schema.type === 'string' && typeof value === 'string' && value.length >= (schema.minLength ?? 0) && value.length <= (schema.maxLength ?? Infinity));
const inRange = (s: ValueSchema, v: number) => v >= (s.minimum ?? -Infinity) && v <= (s.maximum ?? Infinity)
  && v > (s.exclusiveMinimum ?? -Infinity) && v < (s.exclusiveMaximum ?? Infinity);
