import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { Json, JsonObject, ValueSchema } from './manifest.ts';

/**
 * What an app may ask to use besides saving, read from the platform's own catalog. Nothing here names a block, so a new
 * entry in the catalog needs no change in the builder.
 */
export interface Operation {
  name: string;
  title: string;
  /** The platform's sentence for its question: what is read or sent. */
  says: string;
  params: ValueSchema;
  result: ValueSchema;
  /** Values that are a position, with the decimals they are rounded to. */
  positions?: Record<string, number>;
  /** The answer holds text from outside. */
  text: boolean;
  /** It keeps sending until it is stopped. */
  live: boolean;
  /** Seconds. Only a service has them, because nothing of the phone is ever cached. */
  freshFor?: number;
  usableFor?: number;
  perHour: number;
  perDay: number;
}
export interface Block {
  name: string;
  kind: 'service' | 'phone';
  title: string;
  service?: string;
  hosts?: string[];
  credit?: string;
  auth?: string;
  /** Where the credit leads. Only the platform's access screen shows it as a link: an app shows the credit as plain text. */
  creditUrl?: string;
  /** Health, location and other things that belong to the person. */
  private: boolean;
  consent: number;
  maxDays?: number;
  /** False until it is finished and tested. `CATALOG` leaves it out until then. */
  released?: boolean;
  operations: Operation[];
}

const SCHEMAS = join(import.meta.dirname, '../../../schema');
const FILE = JSON.parse(readFileSync(join(SCHEMAS, 'catalog.json'), 'utf8')) as {
  ownAddresses: boolean;
  blocks: Block[];
};
/**
 * Only tests set this, see `test/everything.ts`. It switches on what the catalog holds back, so that the rules for it
 * stay tested. It reaches no phone: the platform reads the catalog itself and refuses what is not released.
 */
const EVERYTHING = process.env.MINIAPP_CATALOG === 'everything';
/** The blocks that are released. One that is not is, for the designer, the builder and every check, not there. */
export const CATALOG = FILE.blocks.filter((b) => EVERYTHING || b.released);
/** Whether an app may have a web address of its own. While not, none is offered, accepted or named anywhere. */
export const OWN_ADDRESSES = EVERYTHING || FILE.ownAddresses;

export interface BlockAccess {
  capability: 'block';
  name: string;
  operations: string[];
  days?: number;
  reason: string;
}
export interface WebAccess {
  capability: 'web';
  addresses: string[];
  reason: string;
}
export type Outside = BlockAccess | WebAccess;
/** What the designer and the person agree on: the same without the app's reasons. */
export interface Uses {
  blocks?: { name: string; operations: string[]; days?: number }[];
  addresses?: string[];
}

export const asOutside = ({ blocks = [], addresses = [] }: Uses): Outside[] => [
  ...blocks.map((b): Outside => ({ capability: 'block', reason: '', ...b })),
  ...(addresses.length ? [{ capability: 'web' as const, addresses, reason: '' }] : []),
];
/** What an app asks for, as a list a person could have agreed to. */
export function usesFrom(access: Outside[] = []): Uses {
  const blocks = access.flatMap((a) =>
    a.capability === 'block'
      ? [{ name: a.name, operations: a.operations, ...(a.days === undefined ? {} : { days: a.days }) }]
      : [],
  );
  const addresses = access.flatMap((a) => (a.capability === 'web' ? a.addresses : []));
  return { ...(blocks.length ? { blocks } : {}), ...(addresses.length ? { addresses } : {}) };
}
export const isOutside = (item: { capability: string }): item is Outside => item.capability !== 'records';

/** For a sentence to an agent about an app that uses nothing outside. It names an address only while there can be one. */
export const NOTHING_OUTSIDE = OWN_ADDRESSES ? 'no block and no web address' : 'no block';
/** The end of a list of what an agent can name. */
export const OR_ADDRESS = OWN_ADDRESSES ? ' or the address' : '';

/** "a", "a and b", "a, b and c". */
export const listed = (words: string[]) =>
  words.length < 2 ? words.join('') : `${words.slice(0, -1).join(', ')} and ${words.at(-1)}`;
const small = (title: string) => title.charAt(0).toLowerCase() + title.slice(1);
export const serviceName = ({ title, service }: Block) => (service ? `${title} (${service})` : title);
export const operationKey = (block: string, operation: string) => `${block}.${operation}`;

/**
 * What an app uses, each in the words a person reads: "your sleep (30 days)", "Weather (Open-Meteo)" or a whole address.
 * What belongs to the person comes first, and then the catalog's order, so that two lists of the same things are the same.
 */
export function usesOf(access: { capability: string }[], catalog = CATALOG): string[] {
  const asked = access.filter(isOutside);
  return [
    ...[...catalog.filter((b) => b.kind === 'phone'), ...catalog.filter((b) => b.kind !== 'phone')].flatMap((block) => {
      const item = asked.find((a): a is BlockAccess => a.capability === 'block' && a.name === block.name);
      if (!item) return [];
      if (block.kind === 'service') return [serviceName(block)];
      if (!block.maxDays) return [`your ${small(block.title)}`];
      const days = item.days ?? block.maxDays;
      return [
        `your ${listed(block.operations.filter((o) => item.operations.includes(o.name)).map((o) => small(o.title)))} (${days} ${days === 1 ? 'day' : 'days'})`,
      ];
    }),
    ...asked.flatMap((a) => (a.capability === 'web' ? [...a.addresses].sort() : [])),
  ];
}

/** The lines of the agreed list. They are written here and never by the AI, so the list and the manifest can be compared. */
export function usesLines(uses: Uses | undefined, catalog = CATALOG): string[] {
  const outside = asOutside(uses ?? {});
  const blocks = usesOf(
    outside.filter((a) => a.capability === 'block'),
    catalog,
  );
  return [
    ...(blocks.length ? [`Uses ${listed(blocks)}.`] : []),
    ...usesOf(
      outside.filter((a) => a.capability === 'web'),
      catalog,
    ).map((address) => `Connects to ${address}`),
  ];
}

const HOST =
  /^(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]([a-z0-9-]{0,61}[a-z0-9])?$/;
export const MAX_ADDRESSES = 3;

/** Follows WebAddress.kt: one plain form, so that what the person is shown is exactly what is asked later. */
export function addressProblem(address: string): string | undefined {
  const parts = /^https:\/\/([^/?#]*)(\/.*)$/.exec(address);
  if (!parts) return 'must be https://, a host name and a path that ends with /';
  const [, host, path] = parts as unknown as [string, string, string];
  if (!HOST.test(host)) return 'needs a host name in small letters with a dot, and no number, port or user name';
  if (
    !path.endsWith('/') ||
    path
      .split('/')
      .slice(1, -1)
      .some((part) => part === '.' || part === '..' || !/^[A-Za-z0-9._~-]+$/.test(part))
  ) {
    return 'must end with /, and its path may only have plain letters and digits, with no query and no ".."';
  }
  return undefined;
}

/** What the platform would refuse in a list of blocks and addresses. The reasons are checked with the manifest. */
export function outsideProblems(items: Outside[], catalog = CATALOG, ownAddresses = OWN_ADDRESSES): string[] {
  const problems: string[] = [];
  if (!ownAddresses && items.some((i) => i.capability === 'web'))
    return ['An app can\'t use "web". It can use only what your instructions name.'];
  const blocks = items.filter((i) => i.capability === 'block');
  const twice = (values: string[]) => values.find((v, i) => values.indexOf(v) !== i);
  const again = twice(blocks.map((b) => b.name));
  if (again) problems.push(`"${again}" is asked for twice. Name it once, with all its operations.`);
  if (items.filter((i) => i.capability === 'web').length > 1)
    problems.push('"web" is asked for twice. Name it once, with all its addresses.');
  for (const item of items) {
    if (item.capability === 'web') {
      if (!item.addresses.length || item.addresses.length > MAX_ADDRESSES)
        problems.push(`There are ${item.addresses.length} addresses. An app has 1 to ${MAX_ADDRESSES}.`);
      if (twice(item.addresses)) problems.push(`The address ${twice(item.addresses)} is there twice.`);
      for (const address of item.addresses) {
        const wrong = addressProblem(address);
        if (wrong) problems.push(`The address ${JSON.stringify(address.slice(0, 200))} ${wrong}.`);
      }
      continue;
    }
    const block = catalog.find((b) => b.name === item.name);
    if (!block) {
      problems.push(`There is no block "${item.name}". There are ${catalog.map((b) => b.name).join(', ')}.`);
      continue;
    }
    if (!item.operations.length) problems.push(`"${block.name}" needs at least one operation.`);
    if (twice(item.operations)) problems.push(`"${block.name}" names "${twice(item.operations)}" twice.`);
    for (const name of item.operations) {
      if (!block.operations.some((o) => o.name === name))
        problems.push(
          `"${block.name}" has no operation "${name}". It has ${block.operations.map((o) => o.name).join(', ')}.`,
        );
    }
    if (item.days !== undefined && !block.maxDays) problems.push(`"${block.name}" has no "days".`);
    else if (item.days !== undefined && !(Number.isInteger(item.days) && item.days >= 1 && item.days <= block.maxDays!))
      problems.push(`"${block.name}" can look back 1 to ${block.maxDays} days.`);
  }
  return problems;
}

/** A question of the platform. Every word of it is the platform's, except the name of the app and what the app says. */
export interface Question {
  /** The block, or "web" for an address of the app's own. */
  about: string;
  /** The separate question about private data and an own address. */
  sending?: true;
  title: string;
  /** What can be ticked, all on at first. */
  ticks: { operation: string; title: string }[];
  addresses: string[];
  lines: string[];
  says?: string;
  yes: string;
  no: string;
  main: 'yes' | 'no';
}
interface Asking {
  name: string;
  access: { capability: string }[];
}

const dataName = (block: Block) => (block.maxDays ? `${small(block.title)} data` : small(block.title));
const thisAddress = (many: boolean) => (many ? 'these addresses' : 'this address');

/**
 * @param reads the names of the private blocks the app was allowed before, for a service that is asked about after
 * them. The platform adds what the app has held by its mark, which only it knows.
 */
export function questionAbout(app: Asking, about: string, catalog = CATALOG, reads: string[] = []): Question {
  const asked = app.access.filter(isOutside);
  const web = asked.find((a) => a.capability === 'web');
  const base = { about, ticks: [], addresses: [], yes: 'Allow', no: 'Not now', main: 'yes' as const };
  if (about === 'web') {
    return {
      ...base,
      title: `Let ${app.name} connect to ${thisAddress(web!.addresses.length > 1)}?`,
      addresses: web!.addresses,
      yes: 'Connect',
      lines: ["Anything you save in this app can be sent there. We don't know who runs it or what they do with it."],
    };
  }
  const block = catalog.find((b) => b.name === about)!;
  const item = asked.find((a): a is BlockAccess => a.capability === 'block' && a.name === about)!;
  const operations = block.operations.filter((o) => item.operations.includes(o.name));
  if (block.kind === 'service') {
    const held = catalog.filter((b) => b.private && reads.includes(b.name)).map(dataName);
    return {
      ...base,
      title: `Let ${app.name} use ${block.title}?`,
      lines: [
        [...operations.map((o) => o.says), `${block.service} also sees your internet address.`].join(' '),
        // What the app read before it had this service can go there from now on.
        ...(held.length ? [`This app also reads your ${listed(held)}. It can be sent there.`] : []),
      ],
    };
  }
  const services = asked
    .flatMap((a) => (a.capability === 'block' ? catalog.filter((b) => b.name === a.name && b.kind === 'service') : []))
    .map(serviceName);
  const where = web
    ? []
    : services.length
      ? [`This app also uses ${listed(services)}. What it reads can be sent there.`]
      : ['This app has no way to send it anywhere.'];
  const days = item.days ?? block.maxDays;
  return {
    ...base,
    title: `Let ${app.name} ${block.maxDays ? 'read' : 'use'} your ${dataName(block)}?`,
    says: item.reason,
    ticks: block.maxDays ? operations.map((o) => ({ operation: o.name, title: o.title })) : [],
    lines: [
      block.maxDays
        ? `It gets a summary for each day: the last ${days} days, and new days when you open the app.`
        : 'Only while the app is open.',
      ...where,
    ],
  };
}

/** Asked on its own when an app has both a private block and an address of its own. */
export function questionAboutSending(app: Asking, about: string, catalog = CATALOG): Question {
  const asked = app.access.filter(isOutside);
  const { addresses } = asked.find((a) => a.capability === 'web')!;
  const held = catalog
    .filter((b) => b.private)
    .flatMap((block) => {
      const item = asked.find((a): a is BlockAccess => a.capability === 'block' && a.name === block.name);
      return item
        ? [
            {
              block,
              reads: block.maxDays
                ? block.operations.filter((o) => item.operations.includes(o.name)).map((o) => `your ${small(o.title)}`)
                : [`your ${small(block.title)}`],
            },
          ]
        : [];
    });
  return {
    about,
    sending: true,
    title: `Let ${app.name} send your ${listed(held.map((h) => dataName(h.block)))} to ${thisAddress(addresses.length > 1)}?`,
    ticks: [],
    addresses,
    lines: [
      `This app can read ${listed(held.flatMap((h) => h.reads))}. It may have saved copies, and those can be sent too.`,
      `We don't know who runs ${thisAddress(addresses.length > 1)}. What was sent can't be taken back.`,
    ],
    yes: 'Allow sending',
    no: 'Keep them apart',
    main: 'no',
  };
}

// Unassigned characters count as hidden here, also the few in emoji ranges that OneLine.kt lets through for newer emoji.
const HIDDEN =
  // biome-ignore lint/suspicious/noMisleadingCharacterClass: Each of these signs is looked for alone.
  /[\p{Cc}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Cn}\u034f\u115f\u1160\u17b4\u17b5\u180b-\u180f\u2800\u3164\ufe00-\ufe0f\uffa0\u{e0000}-\u{e0fff}]|(?![\u200c\u200d])\p{Cf}/u;
/**
 * One line that can be read. Follows OneLine.kt: nothing hidden, also what is invisible without being a format
 * character, and the two joiners that some scripts need stay allowed but are not a text alone.
 */
export const isOneLine = (text: string) => !!text.replace(/[\u200c\u200d]/g, '').trim() && !HIDDEN.test(text);
/** The first text among an app's values that is not one readable line. A schema of the catalog can't say this, and the text is sent to a service. */
export function textProblem(operation: Operation, values: JsonObject): string | undefined {
  for (const [name, value] of Object.entries(values)) {
    const schema = operation.params.properties?.[name];
    const free = schema?.type === 'string' && !schema.format && !schema.enum && schema.const === undefined;
    if (free && typeof value === 'string' && !isOneLine(value))
      return `"${name}" must be one line of text that can be read.`;
  }
  return undefined;
}

export type StandInCase = { data: JsonObject } | { refusal: string; retryAfterSeconds?: number };
const STAND_INS = new Map(
  readdirSync(join(SCHEMAS, 'stand-ins'))
    .filter((f) => f.endsWith('.json'))
    .flatMap((file) => {
      const { block, operation, cases } = JSON.parse(readFileSync(join(SCHEMAS, 'stand-ins', file), 'utf8')) as {
        block: string;
        operation: string;
        cases: Record<string, StandInCase>;
      };
      return CATALOG.some((b) => b.name === block) ? [[operationKey(block, operation), cases] as const] : [];
    }),
);
/** The usual answer with one day of it. A phone often holds fewer days than an app asks for. */
export const SHORT = 'short';
/** Every case that any stand-in has, for naming them in a scenario. */
export const CASES = [SHORT, ...new Set([...STAND_INS.values()].flatMap(Object.keys))].sort();
const shorter = (value: Json): Json =>
  Array.isArray(value)
    ? value.slice(-1)
    : value && typeof value === 'object'
      ? Object.fromEntries(Object.entries(value).map(([k, v]) => [k, shorter(v)]))
      : value;

/** The made-up answer of an operation, with its days filled in. A case that an operation doesn't have is its usual answer. */
export function standIn(block: string, operation: string, name: string, today: string): StandInCase {
  const cases = STAND_INS.get(operationKey(block, operation));
  if (!cases?.ok) throw new Error(`There is no stand-in for ${operationKey(block, operation)}.`);
  return withDays(
    name === SHORT ? shorter(cases.ok as unknown as Json) : (cases[name] ?? cases.ok),
    today,
  ) as unknown as StandInCase;
}

const plusDays = (day: string, days: number) =>
  new Date(Date.parse(`${day}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);
/** Writes real days in place of `$today`, `$today-1` and `$today+1`, also at the start of a time. */
export function withDays(value: unknown, today: string): Json {
  if (typeof value === 'string')
    return value.replace(/^\$today([+-]\d+)?/, (_, days?: string) => plusDays(today, Number(days ?? 0)));
  if (Array.isArray(value)) return value.map((v) => withDays(v, today));
  if (value && typeof value === 'object')
    return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, withDays(v, today)]));
  return value as Json;
}
