import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { Ajv2020, type ValidateFunction } from 'ajv/dist/2020.js';
import { z } from 'zod';
import { isOutside, outsideProblems, type Outside } from './catalog.ts';

export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
export type JsonObject = { [key: string]: Json };

/** The JSON Schema keywords the platform allows. */
export interface ValueSchema {
  type: 'object' | 'array' | 'string' | 'number' | 'integer' | 'boolean';
  title?: string;
  description?: string;
  default?: Json;
  /** For text only. The platform checks it on every save and lets the assistant search by it. */
  format?: 'date' | 'date-time';
  enum?: Json[];
  const?: Json;
  minimum?: number;
  maximum?: number;
  exclusiveMinimum?: number;
  exclusiveMaximum?: number;
  minLength?: number;
  maxLength?: number;
  minItems?: number;
  maxItems?: number;
  items?: ValueSchema;
  properties?: Record<string, ValueSchema>;
  required?: string[];
  additionalProperties?: boolean;
}

export type BasicAction = 'find' | 'add' | 'change' | 'delete';
/**
 * `basicTools` lists what the platform may offer for this data without running the app. All four by default.
 * `unique` names fields whose values, taken together, only one item may have.
 */
export interface DataType {
  name: string;
  title: string;
  schema: ValueSchema;
  basicTools?: BasicAction[];
  unique?: string[];
  /** Only in app.json: the block, or "web", whose last answer these items keep. Never in the manifest that is signed. */
  copyOf?: string;
  /** Other words for the item, for the assistant's search. */
  alsoCalled?: string[];
  /** Search words for each tool the platform offers for this data. */
  search?: Partial<Record<BasicAction, SearchWords>>;
}
/** How a person would ask for a tool. Only the assistant's search reads it, never the model. */
export interface SearchWords {
  when?: string;
  tags?: string[];
  asks?: string[];
}
export interface Tool {
  name: string;
  title?: string;
  description: string;
  search?: SearchWords;
  inputSchema: ValueSchema;
  annotations: {
    readOnlyHint: boolean;
    title?: string;
    destructiveHint?: boolean;
    idempotentHint?: boolean;
    openWorldHint?: boolean;
  };
}
export type Access = { capability: 'records'; reason: string } | Outside;
export interface Manifest {
  /** 2 only for an app that uses a block or a web address. */
  formatVersion: 1 | 2;
  id: string;
  name: string;
  version: string;
  versionCode: number;
  /** One sentence on what the app is for, for the assistant's search. */
  about?: string;
  access: Access[];
  dataTypes: DataType[];
  tools: Tool[];
}

/** What the agent writes in app.json. The builder alone chooses the ID and the version. */
export interface AppDescription {
  name: string;
  about?: string;
  recordsReason?: string;
  /** Blocks and web addresses the app uses. */
  access?: Outside[];
  dataTypes: DataType[];
  tools: Tool[];
  /** Realistic saved items for each data type, used only for testing. */
  examples: Record<string, JsonObject[]>;
}
export interface Identity {
  id: string;
  versionCode: number;
}

export const outsideShape = z.discriminatedUnion('capability', [
  z.strictObject({
    capability: z.literal('block'),
    name: z.string(),
    operations: z.array(z.string()),
    days: z.number().optional(),
    reason: z.string(),
  }),
  z.strictObject({ capability: z.literal('web'), addresses: z.array(z.string()), reason: z.string() }),
]);
const appShape = z.strictObject({
  name: z.string(),
  about: z.string().optional(),
  recordsReason: z.string().optional(),
  access: z.array(outsideShape).optional(),
  dataTypes: z.array(z.looseObject({ name: z.string() })),
  tools: z.array(z.looseObject({ name: z.string() })),
  examples: z.record(z.string(), z.array(z.record(z.string(), z.unknown()))),
});

/** The platform's own schema, which the Android app and the signing tool also use. */
export const schemaPath = join(import.meta.dirname, '../../../schema/manifest.schema.json');

/** A real day such as 2026-02-28. */
export const isDay = (text: string) =>
  /^\d{4}-\d{2}-\d{2}$/.test(text) &&
  Date.parse(`${text}T00:00:00Z`) > -Infinity &&
  new Date(`${text}T00:00:00Z`).toISOString().startsWith(text);
/** A time with its offset, such as 2026-01-31T09:00:00Z. The usual library, ajv-formats, also allows a space instead of the T. */
export const isMoment = (text: string) => {
  const parts = /^(\d{4}-\d{2}-\d{2})T([01]\d|2[0-3]):[0-5]\d:[0-5]\d(\.\d+)?(Z|[+-]([01]\d|2[0-3]):[0-5]\d)$/.exec(
    text,
  );
  return !!parts && isDay(parts[1]!);
};
const formats = { date: isDay, 'date-time': isMoment };

const ajv = new Ajv2020({ strict: false, allErrors: true });
const validateManifest = ajv.compile(JSON.parse(readFileSync(schemaPath, 'utf8')));
const compiled = new WeakMap<object, ValidateFunction>();

/** Describes the first problem, or returns undefined when `value` fits. */
export function firstProblem(schema: ValueSchema, value: unknown): string | undefined {
  let validate = compiled.get(schema);
  if (!validate) compiled.set(schema, (validate = new Ajv2020({ strict: false, formats }).compile(schema)));
  if (validate(value)) return undefined;
  return describe(validate);
}
const TITLE =
  "may have only letters, numbers, spaces and & ' . _ -, and starts with a letter or number. No brackets, commas, slashes or signs such as °.";
const describe = (validate: ValidateFunction) => {
  const error = validate.errors![0]!;
  const extra = error.params.additionalProperty ?? error.params.allowedValues;
  return `${error.instancePath || 'It'} ${error.message}${extra === undefined ? '' : `: ${[extra].flat().join(', ')}`}`;
};

/** Labels a person could take for each other. Follows VisibleText.kt. */
export function looksTwice(labels: string[]): boolean {
  const seen = labels.map((label) =>
    label
      .normalize('NFKC')
      .replace(/\p{Zs}/gu, ' ')
      .replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}⠀]/gu, '')
      .toLowerCase()
      .trim()
      .replace(/ +/g, ' '),
  );
  return new Set(seen).size !== seen.length;
}

export const toolLabel = (tool: Tool) => tool.title ?? tool.annotations.title ?? tool.name;

/** Turns app.json into a manifest, or explains what is wrong with it. */
export function describeApp(
  text: string,
  identity: Identity,
): { app?: AppDescription; manifest?: Manifest; problems: string[] } {
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch (error) {
    return { problems: [`app.json is not valid JSON: ${(error as Error).message}`] };
  }
  const shape = appShape.safeParse(raw);
  if (!shape.success) return { problems: shape.error.issues.map((i) => `app.json ${i.path.join('.')}: ${i.message}`) };
  const app = shape.data as unknown as AppDescription;

  const manifest: Manifest = {
    formatVersion: app.access?.length ? 2 : 1,
    id: identity.id,
    name: app.name,
    version: `1.${identity.versionCode - 1}`,
    versionCode: identity.versionCode,
    ...(app.about === undefined ? {} : { about: app.about }),
    access: [
      ...(app.dataTypes.length ? [{ capability: 'records' as const, reason: app.recordsReason ?? '' }] : []),
      ...(app.access ?? []),
    ],
    // `copyOf` is for the checks only. The phone knows nothing of it.
    dataTypes: app.dataTypes.map(({ copyOf: _, ...type }) => type),
    tools: app.tools,
  };
  // First, because these say what to do, and the schema only says what is wrong.
  const outside = accessProblems(manifest);
  if (outside.length) return { problems: outside.map((p) => `app.json access: ${p}`) };
  if (!validateManifest(manifest)) {
    return {
      problems: validateManifest
        .errors!.slice(0, 10)
        .map(
          (e) =>
            `app.json ${e.instancePath} ${e.keyword === 'pattern' && /\/(title|name)$/.test(e.instancePath) && /\\p\{L\}/.test(String(e.params.pattern)) ? TITLE : e.message}${e.params.additionalProperty === undefined ? '' : `, and "${e.params.additionalProperty}" is one`}`,
        ),
    };
  }

  const problems: string[] = [];
  const twice = (values: string[]) => new Set(values).size !== values.length;
  if (twice(app.tools.map((t) => t.name))) problems.push('Two tools have the same name.');
  if (twice(app.dataTypes.map((t) => t.name))) problems.push('Two data types have the same name.');
  if (looksTwice(app.tools.map(toolLabel))) problems.push('Two tools have titles that look the same.');
  if (looksTwice(app.dataTypes.map((t) => t.title))) problems.push('Two data types have titles that look the same.');
  problems.push(...copyProblems(app));
  for (const type of app.dataTypes) {
    problems.push(
      ...schemaProblems(type.schema, `Data type ${type.name}`),
      ...sizeProblems(type.schema, `Data type ${type.name}`),
    );
    const examples = app.examples[type.name] ?? [];
    for (const name of type.unique ?? []) {
      const field = Object.hasOwn(type.schema.properties ?? {}, name) ? type.schema.properties![name] : undefined;
      if (field?.type !== 'string' || field.format === 'date-time' || !type.schema.required?.includes(name)) {
        problems.push(
          `Data type ${type.name}: "${name}" can only be in "unique" if it is a required text field and not a date-time.`,
        );
      }
    }
    if (withoutDuplicates(type, examples).length < examples.length)
      problems.push(
        `examples.${type.name} has two items with the same ${type.unique!.join(' and ')}, which "unique" rules out.`,
      );
    if (!examples.length)
      problems.push(`examples.${type.name} needs a realistic item. Three or more, if there can be so many.`);
    examples.forEach((example, i) => {
      const problem = firstProblem(type.schema, example);
      if (problem) problems.push(`examples.${type.name}[${i}] does not fit its data type. ${problem}`);
      else if (jsonSize(example) > MAX_ITEM_BYTES)
        problems.push(`examples.${type.name}[${i}] is larger than 64 KB, so it could never be saved.`);
    });
  }
  for (const name of Object.keys(app.examples)) {
    if (!app.dataTypes.some((t) => t.name === name)) problems.push(`examples.${name} has no data type.`);
  }
  for (const tool of app.tools)
    problems.push(
      ...schemaProblems(tool.inputSchema, `Tool ${tool.name}`),
      ...sizeProblems(tool.inputSchema, `Tool ${tool.name}`),
    );
  problems.push(...wordProblems(app));
  return problems.length ? { problems } : { app, manifest, problems };
}

/** A data type that only keeps what a block or an address answered last. What the person wrote is never one of these. */
export const copiesIn = ({ dataTypes }: Pick<AppDescription, 'dataTypes'>): Set<string> =>
  new Set(dataTypes.filter((type) => type.copyOf !== undefined).map((type) => type.name));

function copyProblems({ dataTypes, access = [] }: AppDescription): string[] {
  const asked = access.filter(isOutside).map((a) => (a.capability === 'web' ? 'web' : a.name));
  return dataTypes
    .filter((type) => type.copyOf !== undefined)
    .flatMap((type) => [
      ...(asked.includes(type.copyOf!)
        ? []
        : [
            `Data type ${type.name}: "copyOf" names ${JSON.stringify(type.copyOf)}, which this app doesn't ask for under "access". ${asked.length ? `It asks for ${asked.join(', ')}.` : 'Leave "copyOf" out.'}`,
          ]),
      // What the person or the assistant can write is not only a copy.
      ...(type.basicTools?.every((action) => action === 'find' || action === 'delete')
        ? []
        : [
            `Data type ${type.name} is a copy of what a service said, so nobody adds or changes it by hand: give it "basicTools": ["find"].`,
          ]),
    ]);
}

/** The rules of format 2 that the schema can't tell. An app of format 1 was never held to them. */
export function accessProblems({ formatVersion, access }: Pick<Manifest, 'formatVersion' | 'access'>): string[] {
  if (formatVersion === 1) return [];
  return [
    ...outsideProblems(access.filter(isOutside)),
    ...access
      .filter(({ reason }) => !reason.trim() || UNSEEN.test(reason))
      .map(
        (a) => `The reason for ${a.capability === 'block' ? a.name : a.capability} must be one line that can be read.`,
      ),
  ];
}

const sizeProblems = (schema: ValueSchema, place: string) =>
  isTooLarge(schema) ? [`${place} asks for more than 64 KB in one item. Lower minItems or minLength.`] : [];

/** What no other item of this type may also have. Undefined without such a rule, or when a value is missing. */
export function uniqueKey(type: DataType, data: JsonObject | undefined): string | undefined {
  const values = (type.unique ?? []).map((name) => data?.[name]);
  return values.length && values.every((v) => typeof v === 'string') ? JSON.stringify(values) : undefined;
}

/** Keeps the first item of each unique value. */
export function withoutDuplicates(type: DataType, items: JsonObject[]): JsonObject[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    const key = uniqueKey(type, item);
    return key === undefined || (!seen.has(key) && !!seen.add(key));
  });
}

const MAX_ITEM_BYTES = 64 * 1024;
const jsonSize = (value: unknown) => Buffer.byteLength(JSON.stringify(value));

/** About how large a made-up value for this schema is. Lists inside lists multiply, so it is worked out and never built. */
export function sampleSize(schema: ValueSchema): number {
  if (schema.const !== undefined) return jsonSize(schema.const);
  if (schema.enum) return schema.enum.reduce<number>((most, value) => Math.max(most, jsonSize(value)), 1);
  switch (schema.type) {
    case 'string':
      return Math.max(schema.minLength ?? 0, 20);
    case 'array':
      return 2 + Math.max(schema.minItems ?? 0, 1) * (schema.items ? sampleSize(schema.items) : 20);
    case 'object':
      return Object.entries(schema.properties ?? {}).reduce(
        (sum, [name, child]) => sum + name.length + sampleSize(child),
        2,
      );
    default:
      return 20;
  }
}
export const isTooLarge = (schema: ValueSchema) => !(sampleSize(schema) <= MAX_ITEM_BYTES);

function schemaProblems(schema: ValueSchema, place: string): string[] {
  const problems: string[] = [];
  if (schema.format && schema.type !== 'string') problems.push(`${place}: only text can have a format.`);
  if (schema.type === 'object') {
    // Without this, a field added later could clash with something already saved under its name.
    if (schema.additionalProperties !== false) problems.push(`${place}: objects need "additionalProperties": false.`);
    for (const name of schema.required ?? []) {
      if (!Object.hasOwn(schema.properties ?? {}, name))
        problems.push(`${place}: "${name}" is required but not described.`);
    }
    for (const [name, child] of Object.entries(schema.properties ?? {}))
      problems.push(...schemaProblems(child, `${place}.${name}`));
  }
  if (schema.items) problems.push(...schemaProblems(schema.items, `${place}[]`));
  return problems;
}

const ACTIONS: BasicAction[] = ['find', 'add', 'change', 'delete'];
/** Line breaks, and characters nobody can see. Follows VisibleText.kt. */
export const UNSEEN = /[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}⠀]/u;
export const sameWords = (text: string) =>
  text
    .normalize('NFKC')
    .replace(/\p{Zs}/gu, ' ')
    .toLowerCase()
    .trim()
    .replace(/ +/g, ' ')
    .replace(/[.?!]+$/, '');

/** Every tool the assistant can find for this app, with its search words: the platform's own for each data type, then the app's. */
function searched({
  dataTypes,
  tools,
}: Pick<AppDescription, 'dataTypes' | 'tools'>): { place: string; words: SearchWords | undefined }[] {
  return [
    ...dataTypes.flatMap((type) =>
      (type.basicTools ?? ACTIONS).map((action) => ({
        place: `Data type ${type.name}, search.${action}`,
        words: type.search?.[action],
      })),
    ),
    ...tools.map((tool) => ({ place: `Tool ${tool.name}, search`, words: tool.search })),
  ];
}

/** The search words are data from an app: one line each, nothing hidden, nothing blank, and no request that stands for two tools. */
function wordProblems(app: AppDescription): string[] {
  const problems: string[] = [];
  const texts: [string, string][] = [
    ...(app.about === undefined ? [] : [['about', app.about] as [string, string]]),
    ...app.dataTypes.flatMap((type) => [
      ...(type.alsoCalled ?? []).map((text): [string, string] => [`Data type ${type.name}, alsoCalled`, text]),
      ...ACTIONS.flatMap((action) => wordsOf(`Data type ${type.name}, search.${action}`, type.search?.[action])),
    ]),
    ...app.tools.flatMap((tool) => wordsOf(`Tool ${tool.name}, search`, tool.search)),
  ];
  for (const [place, text] of texts) {
    if (UNSEEN.test(text))
      problems.push(
        `${place}: "${text.replace(UNSEEN, ' ').slice(0, 40)}" has a line break or a character that can't be seen. Each text is one plain line.`,
      );
    else if (!text.trim()) problems.push(`${place} has a blank text.`);
  }
  for (const type of app.dataTypes) {
    for (const action of ACTIONS)
      if (type.search?.[action] && !(type.basicTools ?? ACTIONS).includes(action))
        problems.push(`Data type ${type.name} has search words for "${action}", which is not in its basicTools.`);
  }
  const asked = new Map<string, string>();
  for (const { place, words } of searched(app)) {
    for (const ask of new Set((words?.asks ?? []).map(sameWords))) {
      const other = asked.get(ask);
      if (other)
        problems.push(
          `"${ask.slice(0, 60)}" is in the asks of two tools (${other} and ${place}). A request can only mean one of them.`,
        );
      else asked.set(ask, place);
    }
  }
  return problems;
}
const wordsOf = (place: string, words: SearchWords | undefined): [string, string][] =>
  [...(words?.when === undefined ? [] : [words.when]), ...(words?.tags ?? []), ...(words?.asks ?? [])].map((text) => [
    place,
    text,
  ]);

const MIN_ASKS = 3;
const VERBS: Record<BasicAction, string> = {
  find: 'find|list|get|search|show',
  add: 'add|create|new|save',
  change: 'change|update|edit',
  delete: 'delete|remove',
};

/**
 * Advice for a new app that can be checked. A change to an existing app is not held to it, because a field
 * that was saved without a format can't be given one later.
 */
export function newAppProblems(app: AppDescription): string[] {
  const { dataTypes, tools, examples } = app;
  const problems: string[] = [];
  // The assistant shows a small model only the few tools its search finds, so a new app must say how people ask for each.
  // An app without data or tools has nothing the assistant could look for.
  if (!app.about?.trim() && searched(app).length)
    problems.push('app.json needs "about": one sentence on what the app is for.');
  for (const { place, words } of searched(app)) {
    if (!words?.when?.trim() || (words.asks ?? []).length < MIN_ASKS)
      problems.push(`${place} needs "when" and at least ${MIN_ASKS} "asks": ways a person would ask for it.`);
  }
  for (const type of dataTypes) {
    for (const [name, field] of Object.entries(type.schema.properties ?? {})) {
      const values = (examples[type.name] ?? []).map((item) => item[name]).filter((v) => typeof v === 'string');
      if (field.type !== 'string' || field.format || !values.length) continue;
      const format = values.every(isDay) ? 'date' : values.every(isMoment) ? 'date-time' : undefined;
      if (format) problems.push(`Data type ${type.name}.${name} holds dates, so it needs "format": "${format}".`);
    }
    for (const action of type.basicTools ?? (Object.keys(VERBS) as BasicAction[])) {
      const same = tools.find((tool) => new RegExp(`^(${VERBS[action]})_${type.name}(s|es)?$`).test(tool.name));
      if (same)
        problems.push(
          `${same.name} does what the platform's own ${action} tool already does for ${type.name}. Remove it, or leave "${action}" out of basicTools if yours follows rules the platform can't know.`,
        );
    }
  }
  return problems;
}
