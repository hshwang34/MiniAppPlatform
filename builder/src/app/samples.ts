import {
  firstProblem,
  isDay,
  isMoment,
  isTooLarge,
  withoutDuplicates,
  type DataType,
  type Json,
  type JsonObject,
  type ValueSchema,
} from './manifest.ts';

export const MANY = 400;

/** Makes a valid value. The same schema and index always give the same value. */
export function sampleValue(schema: ValueSchema, index = 0): Json {
  // The manifest rules refuse such a schema first. This holds for any other caller.
  if (isTooLarge(schema)) throw new Error('The schema asks for a value that is too large.');
  return make(schema, index);
}

function make(schema: ValueSchema, index: number): Json {
  if (schema.const !== undefined) return schema.const;
  if (schema.enum) return schema.enum[index % schema.enum.length]!;
  switch (schema.type) {
    case 'boolean':
      return index % 2 === 0;
    case 'integer':
    case 'number':
      return sampleNumber(schema, index);
    case 'string': {
      const day = shiftDay('2026-07-15', -index);
      if (schema.format) return schema.format === 'date' ? day : `${day}T09:00:00Z`;
      const text = `Sample ${index + 1}`;
      const least = schema.minLength ?? 0,
        most = schema.maxLength ?? 200;
      return text.padEnd(least, ' text').slice(0, most);
    }
    case 'array':
      return Array.from({ length: Math.max(schema.minItems ?? 0, Math.min(1, schema.maxItems ?? 1)) }, (_, i) =>
        make(schema.items ?? { type: 'string' }, index + i),
      );
    case 'object':
      return Object.fromEntries(
        Object.entries(schema.properties ?? {}).map(([name, child]) => [name, make(child, index)]),
      );
  }
}

function sampleNumber(schema: ValueSchema, index: number): number {
  const step = schema.type === 'integer' ? 1 : 0.5;
  const low = Math.max(
    schema.minimum ?? -Infinity,
    schema.exclusiveMinimum !== undefined ? schema.exclusiveMinimum + step : -Infinity,
  );
  const high = Math.min(
    schema.maximum ?? Infinity,
    schema.exclusiveMaximum !== undefined ? schema.exclusiveMaximum - step : Infinity,
  );
  const from = Number.isFinite(low) ? low : Number.isFinite(high) ? high - 10 : 1;
  const first = schema.type === 'integer' ? Math.ceil(from) : from;
  const room = Number.isFinite(high) ? Math.floor(high - first) : 1000;
  return first + (room > 0 ? index % (room + 1) : 0);
}

/** The fields of an item that hold a person's own words: text without a fixed set of values or a form. */
export const wordFields = (type: DataType): string[] =>
  Object.entries(type.schema.properties ?? {})
    .filter(([, field]) => field.type === 'string' && !field.format && !field.enum && field.const === undefined)
    .map(([name]) => name);

const SOUNDS = ['ba', 'de', 'fi', 'go', 'ku', 'la', 'me', 'ni', 'po', 'ru', 'sa', 'te', 'vi', 'zo', 'ha', 'ye'];

/**
 * The same items with other words in them, which nobody could have written into the app beforehand: they are made
 * anew each time. `swaps` says which words replaced which.
 */
export function withOtherWords(
  types: DataType[],
  saved: Record<string, JsonObject[]>,
  random: () => number = Math.random,
): { saved: Record<string, JsonObject[]>; swaps: Map<string, string> } {
  const swaps = new Map<string, string>();
  const word = (length: number) => {
    const made = Array.from(
      { length: Math.ceil(length / 2) },
      () => SOUNDS[Math.floor(random() * SOUNDS.length)]!,
    ).join('');
    return made[0]!.toUpperCase() + made.slice(1);
  };
  const other = Object.fromEntries(
    Object.entries(saved).map(([name, items]) => {
      const type = types.find((t) => t.name === name);
      const fields = type ? wordFields(type) : [];
      return [
        name,
        items.map((item) =>
          Object.fromEntries(
            Object.entries(item).map(([key, value]) => {
              if (!fields.includes(key) || typeof value !== 'string' || value.trim().length < 3) return [key, value];
              const field = type!.schema.properties![key]!;
              const made = swaps.get(value) ?? `${word(6)} ${word(6)}`.slice(0, Math.max(field.maxLength ?? 13, 3));
              if (firstProblem(field, made) || made.trim().length < 3) return [key, value];
              swaps.set(value, made);
              return [key, made];
            }),
          ),
        ),
      ];
    }),
  );
  return { saved: other, swaps };
}

export function shiftDay(day: string, by: number): string {
  return new Date(Date.parse(`${day}T00:00:00Z`) + by * 86_400_000).toISOString().slice(0, 10);
}

/** Moves every date in an item by some days. */
export function moveDays<T extends Json>(value: T, by: number): T {
  return JSON.parse(JSON.stringify(value), (_, v: Json) =>
    typeof v === 'string' && (isDay(v) || isMoment(v)) ? shiftDay(v.slice(0, 10), by) + v.slice(10) : v,
  ) as T;
}

/** The smallest item the platform's own Add tool could save. */
export const leastItem = (schema: ValueSchema): JsonObject =>
  Object.fromEntries((schema.required ?? []).map((name) => [name, sampleValue(schema.properties![name]!)]));

/** Repeats the agent's examples. Dates move back a day each time, so there is one item a day. */
export function manyFrom(examples: JsonObject[], type?: DataType, count = MANY): JsonObject[] {
  if (!examples.length) return [];
  const items = Array.from({ length: count }, (_, i) => {
    const day = count - 1 - i; // Oldest first, as they would have been saved.
    const moved = (value: Json) =>
      typeof value !== 'string'
        ? value
        : isDay(value) || isMoment(value)
          ? shiftDay('2026-07-15', -day) + value.slice(10)
          : value;
    return Object.fromEntries(
      Object.entries(examples[i % examples.length]!).map(([key, value]) => {
        const field = type?.schema.properties?.[key];
        // Two books can't have the same title when titles are unique, so they get a number.
        const numbered =
          type?.unique?.includes(key) && field && !field.format && !field.enum && i >= examples.length
            ? `${value} ${i}`
            : undefined;
        return [key, numbered && !firstProblem(field!, numbered) ? numbered : moved(value)];
      }),
    );
  });
  return type ? withoutDuplicates(type, items) : items;
}

/** A valid input for a tool. Values come from saved items where a name matches, so the tool finds something. */
export function toolInput(
  schema: ValueSchema,
  saved: { id: string; data: JsonObject }[],
  onlyRequired: boolean,
): JsonObject {
  const input: JsonObject = {};
  for (const [name, child] of Object.entries(schema.properties ?? {})) {
    if (onlyRequired && !schema.required?.includes(name)) continue;
    const known = /(^|_)id$|Id$/.test(name) ? saved[0]?.id : saved.find((item) => name in item.data)?.data[name];
    input[name] = known !== undefined && !firstProblem(child, known) ? known : sampleValue(child);
  }
  return input;
}
