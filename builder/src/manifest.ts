import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { Ajv2020, type ValidateFunction } from 'ajv/dist/2020.js';
import { z } from 'zod';

export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
export type JsonObject = { [key: string]: Json };

/** The JSON Schema keywords stage 1 allows. */
export interface ValueSchema {
  type: 'object' | 'array' | 'string' | 'number' | 'integer' | 'boolean';
  title?: string;
  description?: string;
  default?: Json;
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

export interface DataType { name: string; title: string; schema: ValueSchema }
export interface Tool {
  name: string;
  title?: string;
  description: string;
  inputSchema: ValueSchema;
  annotations: { readOnlyHint: boolean; title?: string; destructiveHint?: boolean; idempotentHint?: boolean; openWorldHint?: boolean };
}
export interface Manifest {
  formatVersion: 1;
  id: string;
  name: string;
  version: string;
  versionCode: number;
  access: { capability: 'records'; reason: string }[];
  dataTypes: DataType[];
  tools: Tool[];
}

/** What the agent writes in app.json. The builder alone chooses the ID and the version. */
export interface AppDescription {
  name: string;
  recordsReason?: string;
  dataTypes: DataType[];
  tools: Tool[];
  /** Realistic saved items for each data type, used only for testing. */
  examples: Record<string, JsonObject[]>;
}
export interface Identity { id: string; versionCode: number }

const appShape = z.strictObject({
  name: z.string(),
  recordsReason: z.string().optional(),
  dataTypes: z.array(z.looseObject({ name: z.string() })),
  tools: z.array(z.looseObject({ name: z.string() })),
  examples: z.record(z.string(), z.array(z.record(z.string(), z.unknown()))),
});

const provisional = join(import.meta.dirname, '../contract/stage1');
const shared = join(import.meta.dirname, '../../schema/manifest.schema.json');
/** The platform's own schema once it is in this repository, and until then a copy of stage 1's draft. */
export const schemaPath = existsSync(shared) ? shared : join(provisional, 'manifest.schema.json');

const ajv = new Ajv2020({ strict: false, allErrors: true });
const validateManifest = ajv.compile(JSON.parse(readFileSync(schemaPath, 'utf8')));
const compiled = new WeakMap<object, ValidateFunction>();

/** Describes the first problem, or returns undefined when `value` fits. */
export function firstProblem(schema: ValueSchema, value: unknown): string | undefined {
  let validate = compiled.get(schema);
  if (!validate) compiled.set(schema, validate = new Ajv2020({ strict: false }).compile(schema));
  if (validate(value)) return undefined;
  return describe(validate);
}
const describe = (validate: ValidateFunction) => {
  const error = validate.errors![0]!;
  const extra = error.params.additionalProperty ?? error.params.allowedValues;
  return `${error.instancePath || 'It'} ${error.message}${extra === undefined ? '' : `: ${[extra].flat().join(', ')}`}`;
};

/** Labels a person could take for each other. Follows stage 1's `looksTwice`. */
export function looksTwice(labels: string[]): boolean {
  const seen = labels.map((label) => label.normalize('NFKC')
    .replace(/\p{Zs}/gu, ' ').replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}⠀]/gu, '')
    .toLowerCase().trim().replace(/ +/g, ' '));
  return new Set(seen).size !== seen.length;
}

export const toolLabel = (tool: Tool) => tool.title ?? tool.annotations.title ?? tool.name;

/** Turns app.json into a manifest, or explains what is wrong with it. */
export function describeApp(text: string, identity: Identity): { app?: AppDescription; manifest?: Manifest; problems: string[] } {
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
    formatVersion: 1,
    id: identity.id,
    name: app.name,
    version: `1.${identity.versionCode - 1}`,
    versionCode: identity.versionCode,
    access: app.dataTypes.length ? [{ capability: 'records', reason: app.recordsReason ?? '' }] : [],
    dataTypes: app.dataTypes,
    tools: app.tools,
  };
  if (!validateManifest(manifest)) {
    return { problems: validateManifest.errors!.slice(0, 10).map((e) => `app.json ${e.instancePath} ${e.message}`) };
  }

  const problems: string[] = [];
  const twice = (values: string[]) => new Set(values).size !== values.length;
  if (twice(app.tools.map((t) => t.name))) problems.push('Two tools have the same name.');
  if (twice(app.dataTypes.map((t) => t.name))) problems.push('Two data types have the same name.');
  if (looksTwice(app.tools.map(toolLabel))) problems.push('Two tools have titles that look the same.');
  if (looksTwice(app.dataTypes.map((t) => t.title))) problems.push('Two data types have titles that look the same.');
  for (const type of app.dataTypes) {
    problems.push(...schemaProblems(type.schema, `Data type ${type.name}`));
    const examples = app.examples[type.name] ?? [];
    if (examples.length < 3) problems.push(`examples.${type.name} needs at least 3 realistic items.`);
    examples.forEach((example, i) => {
      const problem = firstProblem(type.schema, example);
      if (problem) problems.push(`examples.${type.name}[${i}] does not fit its data type. ${problem}`);
    });
  }
  for (const name of Object.keys(app.examples)) {
    if (!app.dataTypes.some((t) => t.name === name)) problems.push(`examples.${name} has no data type.`);
  }
  for (const tool of app.tools) problems.push(...schemaProblems(tool.inputSchema, `Tool ${tool.name}`));
  return problems.length ? { problems } : { app, manifest, problems };
}

function schemaProblems(schema: ValueSchema, place: string): string[] {
  const problems: string[] = [];
  if (schema.type === 'object') {
    // Without this, a field added later could clash with something already saved under its name.
    if (schema.additionalProperties !== false) problems.push(`${place}: objects need "additionalProperties": false.`);
    for (const name of schema.required ?? []) {
      if (!Object.hasOwn(schema.properties ?? {}, name)) problems.push(`${place}: "${name}" is required but not described.`);
    }
    for (const [name, child] of Object.entries(schema.properties ?? {})) problems.push(...schemaProblems(child, `${place}.${name}`));
  }
  if (schema.items) problems.push(...schemaProblems(schema.items, `${place}[]`));
  return problems;
}
