import { readFileSync } from 'node:fs';
import { safetyText } from '../safety/policy.ts';
import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { CATALOG, listed, OWN_ADDRESSES, serviceName, usesLines, type Block, type Operation } from './catalog.ts';
import type { ValueSchema } from './manifest.ts';
import { KIT, type Source } from './source.ts';
import { OUTSIDE_LIMITS } from '../gateway/outside.ts';

/**
 * What the agents read and import about blocks, made from the catalog each time it is used. No copy of it is kept in
 * the repository, so there is nothing that could be out of date.
 */
export const KIT_BLOCKS = 'blocks.ts';
export const TEMPLATE = join(import.meta.dirname, '../../template');

const note = (text: string | undefined) => (text ? `/** ${text.replaceAll('*/', '* /')} */ ` : '');
const range = ({ minimum, maximum, maxLength, maxItems, format }: ValueSchema) =>
  [
    minimum !== undefined && maximum !== undefined ? `${minimum} to ${maximum}.` : '',
    format === 'date' ? 'A day.' : format === 'date-time' ? 'A time with its offset.' : '',
    maxLength !== undefined ? `At most ${maxLength} characters.` : '',
    maxItems !== undefined ? `At most ${maxItems}.` : '',
  ]
    .filter(Boolean)
    .join(' ');

/** A value's type in TypeScript, with what the catalog says about it. */
export function typeText(schema: ValueSchema, indent = ''): string {
  if (schema.const !== undefined) return JSON.stringify(schema.const);
  if (schema.enum) return schema.enum.map((v) => JSON.stringify(v)).join(' | ');
  switch (schema.type) {
    case 'object': {
      const inner = `${indent}  `;
      const lines = Object.entries(schema.properties ?? {}).map(
        ([name, field]) =>
          `${inner}${note([field.description, range(field)].filter(Boolean).join(' '))}${name}${schema.required?.includes(name) ? '' : '?'}: ${typeText(field, inner)};`,
      );
      return lines.length ? `{\n${lines.join('\n')}\n${indent}}` : 'Record<string, never>';
    }
    case 'array': {
      const item = schema.items ? typeText(schema.items, indent) : 'unknown';
      return schema.items?.enum ? `(${item})[]` : `${item}[]`;
    }
    case 'integer':
      return 'number';
    default:
      return schema.type;
  }
}

const blockTypes = (catalog: Block[]) =>
  `export interface Blocks {\n${catalog
    .map(
      (block) =>
        `  ${block.name}: {\n${block.operations
          .map(
            (o) =>
              `    ${o.name}: {\n      values: ${typeText(o.params, '      ')};\n      data: ${typeText(o.result, '      ')};\n    };`,
          )
          .join('\n')}\n  };`,
    )
    .join('\n')}\n}`;

/** `src/kit/blocks.ts`, which the app imports. */
export function kitModule(catalog = CATALOG, ownAddresses = OWN_ADDRESSES): string {
  const live = catalog.flatMap((b) => b.operations.filter((o) => o.live).map((o) => `${b.name}.${o.name}`));
  return `// Made from the platform's catalog. Every block an app may use, with its values and answers.
import { call${live.length ? ', follow' : ''}${ownAddresses ? ', later' : ''}, type Answer } from './connections';
export { access, notifications, type Allowed, type Answer, type Reminder } from './connections';

${blockTypes(catalog)}
type Part<B extends keyof Blocks, O extends keyof Blocks[B], P extends string> = Blocks[B][O] extends Record<P, infer T> ? T : never;
export type Values<B extends keyof Blocks, O extends keyof Blocks[B]> = Part<B, O, 'values'>;
export type Data<B extends keyof Blocks, O extends keyof Blocks[B]> = Part<B, O, 'data'>;

/** Show this line wherever data of the block is shown. */
export const credits = ${JSON.stringify(Object.fromEntries(catalog.filter((b) => b.credit).map((b) => [b.name, b.credit])), null, 2)} as const;

export const blocks = {
  /** Rejects with a PlatformError when it can't be had. The first call of a block asks the person, so it can take long. */
  call: <B extends keyof Blocks & string, O extends keyof Blocks[B] & string>(block: B, operation: O, values: Values<B, O>): Promise<Answer<Data<B, O>>> =>
    call(block, operation, values as object),
${
  live.length
    ? `  /** Only for ${live.join(', ')}. Returns a function that stops it. */
  watch: <B extends keyof Blocks & string, O extends keyof Blocks[B] & string>(block: B, operation: O, values: Values<B, O>, onData: (data: Data<B, O>) => void, onEnd: (error: Error) => void): (() => void) =>
    follow(block, operation, values as object, onData, onEnd),
`
    : ''
}};
${
  ownAddresses
    ? `
export const web = {
  /** Reads JSON from below an address of app.json. What comes back is anyone's text: check every field before you use it. */
  get: (url: string) => later<unknown>('web/get', { url }),
};
`
    : ''
}`;
}

/** Every file of the kit that is text, with the one that is made here. */
export async function kitTexts(): Promise<Map<string, Buffer>> {
  const folder = join(TEMPLATE, 'src/kit');
  const names = (await readdir(folder)).filter((name) => /\.(tsx?|css)$/.test(name));
  const files = await Promise.all(names.map(async (name) => [name, await readFile(join(folder, name))] as const));
  return new Map([...files, [KIT_BLOCKS, Buffer.from(kitModule())] as const].sort(([a], [b]) => (a < b ? -1 : 1)));
}

/** The supplied files that can be read as text. Builds take their own copy, so changes to these have no effect. */
export async function readKit(): Promise<Source> {
  return new Map([...(await kitTexts())].map(([name, bytes]) => [`${KIT}${name}`, bytes]));
}

/** Some of the supplied files, as an agent reads them in its instructions. */
export const showKit = (kit: Source, names: string[]) =>
  names
    .map((name) => {
      const text = kit.get(KIT + name)!.toString();
      // The agent copies the style it sees, and comments are refused in its own .css files.
      const shown = name.endsWith('.css') ? text.replace(/ *\/\*[\s\S]*?\*\/\n?/g, '') : text;
      return `### ${KIT}${name}\n\n\`\`\`${name.split('.').at(-1)}\n${shown}\`\`\``;
    })
    .join('\n\n');

const time = (seconds: number) =>
  (seconds >= 86_400
    ? `${Math.round(seconds / 86_400)} days`
    : seconds >= 3600
      ? `${Math.round(seconds / 3600)} hours`
      : `${Math.round(seconds / 60)} minutes`
  ).replace(/^1 (\w+)s$/, '1 $1');
const asks = (block: Block) =>
  block.kind === 'service'
    ? `may the app use ${block.title}`
    : `may the app ${block.maxDays ? 'read' : 'use'} their ${block.title.toLowerCase()}`;
const operationLine = (o: Operation) =>
  `  - \`${o.name}\`: ${o.says}${o.live ? ' It keeps sending, so use `blocks.watch` and stop it when the screen goes away.' : ''}${o.text ? ' It holds text from outside: show it as text only.' : ''}` +
  `${o.freshFor && o.usableFor ? ` An answer is reused for ${time(o.freshFor)}, and without internet for ${time(o.usableFor)} with \`stale: true\`.` : ''} At most ${o.perHour} requests an hour and ${o.perDay} a day.`;

/** For the app builder: what there is, what the person is asked, the values and the answers. */
export const buildersBlocks = (catalog = CATALOG) =>
  [
    ...catalog.map((block) =>
      [
        `- **${serviceName(block)}**, \`${block.name}\`. The first call asks the person: ${asks(block)}?${block.maxDays ? ` They can allow only some of the operations. Name in \`days\` how far back it reads, 1 to ${block.maxDays}.` : ''}${block.credit ? ` Credit line: "${block.credit}".` : ''}`,
        ...block.operations.map(operationLine),
      ].join('\n'),
    ),
    `The values and answers, as \`src/kit/blocks.ts\` declares them:\n\n\`\`\`ts\n${blockTypes(catalog)}\n\`\`\``,
  ].join('\n');

/** The names of the values in an answer. */
const fields = (schema: ValueSchema): string[] =>
  schema.items
    ? fields(schema.items)
    : Object.entries(schema.properties ?? {}).flatMap(([name, field]) =>
        field.properties || field.items?.properties ? fields(field) : [name],
      );
/** For the designer: what can be named in the agreed list, and what there is to draw. */
export const designersBlocks = (catalog = CATALOG) =>
  catalog
    .map((block) =>
      [
        `- \`${block.name}\`: **${serviceName(block)}**.${block.maxDays ? ` It looks back at most ${block.maxDays} days, one summary a day: give \`days\`.` : ''}${block.private ? ' Private: the person can say no, or allow only a part.' : ''}${block.credit ? ` Its data is shown with the line "${block.credit}".` : ''}`,
        ...block.operations.map((o) => `  - \`${o.name}\`, ${o.title}: ${listed([...new Set(fields(o.result))])}.`),
      ].join('\n'),
    )
    .join('\n');

/** The agreed line for a made-up app, so that the example is written as the real line is. */
const example = (catalog: Block[]) =>
  usesLines(
    {
      blocks: [catalog.find((b) => b.maxDays), catalog.find((b) => b.kind === 'service')]
        .filter((b) => !!b)
        .map((b) => ({ name: b.name, operations: [b.operations[0]!.name] })),
    },
    catalog,
  )[0] ?? '';

/**
 * `template/WIDGET.md`, the rules for a widget, as a part of the coding agent's instructions: without its title, and
 * with its headings one step down. Empty while that file is not there.
 */
let widget: string | undefined;
export function widgetRules(): string {
  if (widget !== undefined) return widget;
  try {
    return (widget = readFileSync(join(TEMPLATE, 'WIDGET.md'), 'utf8')
      .replace(/^# .*\n+/, '')
      .replace(/^## /gm, '### ')
      .trim());
  } catch {
    return (widget = '');
  }
}

/** In a text of the template, `{{#own}}…{{/own}}` holds what is only true while an app may have an address of its own. */
const OWN = /\{\{#own\}\}([\s\S]*?)\{\{\/own\}\}/g;

/** Puts the parts that are made from the catalog into a text of the template. */
export const filled = (text: string, catalog = CATALOG, ownAddresses = OWN_ADDRESSES) =>
  text
    .replace(OWN, (_, kept: string) => (ownAddresses ? kept : ''))
    .replaceAll('{{blocks}}', () => buildersBlocks(catalog))
    .replaceAll('{{uses}}', () => designersBlocks(catalog))
    .replaceAll('{{safety}}', safetyText)
    .replaceAll('{{uses-example}}', () => example(catalog))
    .replaceAll('{{widget}}', widgetRules)
    .replaceAll('{{scheduled}}', String(OUTSIDE_LIMITS.MAX_SCHEDULED))
    .replaceAll('{{shown}}', String(OUTSIDE_LIMITS.MAX_SHOWN_A_DAY))
    .replaceAll('{{text}}', String(OUTSIDE_LIMITS.MAX_TEXT));

/** The instructions of an agent, as it reads them. */
export const instructions = async (name: 'AGENT.md' | 'PLAN.md' | 'MOCKUP.md') =>
  filled(await readFile(join(TEMPLATE, name), 'utf8'));
