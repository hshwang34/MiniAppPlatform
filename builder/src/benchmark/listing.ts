import type { Json, Manifest } from '../manifest.ts';
import type { Brief } from './briefs.ts';
import type { Grade, Grader } from './grade.ts';
import { Lost, Wrong } from './hand.ts';

/** What a finished app says about itself. This is the benchmark's own form, whatever the builder's looks like. */
export interface Listing {
  tagline: string;
  card: { purpose: string; action: string; keeps: string | string[]; searchWords: string[] };
  /** One general sentence that someone else could make the same kind of app from. */
  wish: string;
  requests: string[];
  /** Of the first screen. An app with an agreed design may look the same in both. */
  pictures: { light?: Uint8Array | undefined; dark?: Uint8Array | undefined };
}

/**
 * Reads the listing of one finished app from its folder in the run, which holds `app/` (the source), `web/`,
 * `manifest.json`, `report.json` and `shots/`. This is the only place that has to know how the builder keeps it. The
 * builder doesn't write one yet, so every app counts as "not made".
 */
export const readListing = async (_folder: string): Promise<Listing | undefined> => undefined;

const SMALL = new Set('the and does them they their there whether if also each other others some many much per for with from that this your you our all each every how what which when who can one any are was has have had not its it to of in on my me is by or as at be do did der die das und ein eine einen mit von für den dem des was wie ist sind mir mein meine los las una uno del con por para que qué mis más este esta cada'.split(' '));
const plain = (text: string) => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
/** Words without their endings, so that "kilometers" and "kilometer" are one. */
const stems = (text: string) => (plain(text.replace(/([a-z])([A-Z])/g, '$1 $2')).match(/[\p{L}]{3,}/gu) ?? []).filter((w) => !SMALL.has(w)).map((w) => w.replace(/(ies|es|s|en|e|n|y)$/, ''));
const same = (a: string, b: string) => a === b || (Math.min(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a)));
const share = (text: string, words: string[]) => new Set(stems(text).filter((a) => words.some((b) => same(a, b)))).size;

/** Mini-apps can't keep these. */
const CANT_KEEP = /\b(photos?|pictures?|images?|videos?|audio|voice|recordings?|location|gps|contacts|fotos?|bilder|standort|videos?|ubicacion|contactos)\b/;
/** No tool can do these. */
const CANT_DO = /\b(remind|notify|alert|send|share|e-?mail|call|print|order|buy|export|scan|erinner\w*|schick\w*|teile|recuerda(me)?|envia\w*|comparte)\b/;
type Kind = 'find' | 'add' | 'change' | 'delete';
/** The first that fits, so "take off" is no "take". */
const KINDS: [Kind, RegExp][] = [
  ['delete', /\b(delete|remove|clear|erase|throw out|take .* off|losch\w*|entfern\w*|borra\w*|elimina\w*|quita\w*)\b/],
  ['find', /\?|^(show|list|find|tell|read|what|which|how|when|who|where|did|is|are|was|do|count|zeig\w*|welche\w*|wie|wann|wer|wo|muestra\w*|ensena\w*|cuant\w*|cual\w*|que|quien|dime)\b/],
  ['change', /\b(change|edit|rename|mark|tick|check off|set|update|move|correct|fix|finish|undo|ander\w*|hake?\w*|markier\w*|setz\w*|cambia\w*|marca\w*|corrige)\b/],
  ['add', /\b(add|log|note|write|save|put|record|enter|new|start|i|it|today|fug\w*|trag\w*|notier\w*|schreib\w*|neue\w*|pack\w*|anade|apunta|anota|agrega|he|guarda)\b/],
];

/** They fit every app, so they show nothing about this one. */
const ANY = /\b(today|tomorrow|yesterday|week|month|year|day|date|new|heute|morgen|gestern|woche|monat|tag|hoy|manana|ayer|semana|mes|dia)s?\b/g;
const subject = (request: string) => KINDS.reduce((text, [, words]) => text.replace(new RegExp(words, 'g'), ' '), request.replace(CANT_DO, ' ').replace(ANY, ' '));

interface Doer { kinds: Kind[]; words: string[]; own?: Manifest['tools'][number] }

/** Everything the assistant can do with the app, with the words that lead to it. */
function doers({ dataTypes, tools }: Manifest): Doer[] {
  return [
    ...tools.map((own): Doer => ({
      own, kinds: own.annotations.readOnlyHint ? ['find'] : own.annotations.destructiveHint === false ? ['add', 'change'] : ['add', 'change', 'delete'],
      words: stems([own.name.replaceAll('_', ' '), own.title, own.description, own.search?.when, ...own.search?.asks ?? [], ...own.search?.tags ?? []].join(' ')),
    })),
    ...dataTypes.flatMap((t) => (t.basicTools ?? ['find', 'add', 'change', 'delete']).map((kind): Doer => {
      const says = t.search?.[kind];
      return { kinds: [kind], words: stems([t.name, t.title, ...t.alsoCalled ?? [], says?.when, ...says?.asks ?? [], ...says?.tags ?? [], ...fieldWords(t.schema.properties)].join(' ')) };
    })),
  ];
}

const DAY = 'day date when Tag Datum día fecha';
const fieldWords = (fields: Manifest['dataTypes'][number]['schema']['properties'] = {}, only = Object.keys(fields)): string[] =>
  only.flatMap((name) => {
    const f = fields[name];
    return f ? [name.replaceAll('_', ' '), f.title ?? '', ...(f.enum ?? []).map(String), ...(f.format ? [DAY] : [])] : [];
  });

const filled = (value: Json | undefined) => value !== undefined && value !== null && value !== '' && !(Array.isArray(value) && !value.length);
const texts = ({ tagline, card, wish, requests }: Listing) => [tagline, card?.purpose, card?.action, ...[card?.keeps ?? []].flat(), ...card?.searchWords ?? [], wish, ...requests ?? []].filter((t) => typeof t === 'string');
const isPicture = (bytes?: Uint8Array) => !!bytes && ['89504e47', 'ffd8ff', '52494646'].some((start) => Buffer.from(bytes.subarray(0, 4)).toString('hex').startsWith(start));

function complete(listing: Listing) {
  const { tagline, card, wish, requests, pictures } = listing, wrong: string[] = [];
  const count = tagline?.trim().split(/\s+/).filter(Boolean).length ?? 0;
  if (count < 2 || count > 3) wrong.push(count ? `the tagline has ${count} words and not two or three` : 'there is no tagline');
  for (const part of ['purpose', 'action'] as const) if (!card?.[part]?.trim()) wrong.push(`the card has no ${part}`);
  if (![card?.keeps ?? []].flat().some((k) => k.trim())) wrong.push('the card does not say what it keeps');
  if (!card?.searchWords?.some((w) => w.trim())) wrong.push('the card has no search words');
  if (!wish?.trim()) wrong.push('there is no wish sentence');
  else if (/[.!?]\s+\S/.test(wish.trim())) wrong.push('the wish is more than one sentence');
  const different = new Set((requests ?? []).map((r) => plain(r).trim()).filter(Boolean)).size;
  if (different !== 3 || requests.length !== 3) wrong.push(`there are ${different} different requests and not three`);
  for (const look of ['light', 'dark'] as const) if (!isPicture(pictures?.[look])) wrong.push(`there is no ${look} picture`);
  if (wrong.length) throw new Wrong(`In the listing, ${wrong.join(', ')}.`);
}

/** Compares what it says it keeps with the item that was really saved by touch. */
function keeps({ card }: Listing, { manifest, saved }: Grader) {
  const phrases = [card?.keeps ?? []].flat().flatMap((k) => k.split(/[,;.\n]|\b(?:and|und|y)\b/)).map((k) => k.trim()).filter((k) => stems(k).length);
  if (!phrases.length) throw new Lost('It does not say what is kept.');
  if (!saved.length) throw new Lost('No item could be added by touch, so there is nothing to compare it with.');
  const type = (name: string) => manifest.dataTypes.find((t) => t.name === name)!;
  const about = (names: Iterable<string>) => [...names].flatMap((n) => [n, type(n).title, ...type(n).alsoCalled ?? []]);
  const really = stems([...about(new Set(saved.map((r) => r.type))), ...saved.flatMap((r) => fieldWords(type(r.type).schema.properties, Object.keys(r.data).filter((k) => filled(r.data[k]))))].join(' '));
  const could = stems([...about(manifest.dataTypes.map((t) => t.name)), ...manifest.dataTypes.flatMap((t) => fieldWords(t.schema.properties))].join(' '));
  const cant = phrases.find((k) => { const word = CANT_KEEP.exec(plain(k))?.[0]; return word && !share(word, could); });
  if (cant) throw new Wrong(`It says that it keeps "${cant}", and the app does not save that.`);
  const strange = phrases.filter((k) => !share(k, really));
  if (!strange.length) return;
  if (strange.length === phrases.length && !strange.some((k) => share(k, could))) throw new Wrong(`It says that it keeps "${strange.join('", "')}", and nothing that was saved is called that.`);
  throw new Lost(`Nothing that was saved by touch is called "${strange.join('", "')}". It may be another word for it.`);
}

/** Is there a tool for this kind of request, and does it work? What the words mean exactly is for a person to judge. */
async function doable(request: string, grader: Grader) {
  const all = doers(grader.manifest), text = plain(request).trim();
  const never = CANT_DO.exec(text)?.[0];
  if (never && !all.some((d) => d.own && share(never, d.words))) throw new Wrong(`No tool of the app can "${never}".`);
  const kind = KINDS.find(([, words]) => words.test(text))?.[0];
  if (!kind) throw new Lost('It is not clear what this asks for.');
  const able = all.filter((d) => d.kinds.includes(kind));
  if (!able.length) throw new Wrong(`This asks to ${kind} something, and no tool of the app does that.`);
  const [best] = able.map((d) => ({ ...d, fits: share(subject(text), d.words) })).sort((a, b) => b.fits - a.fits);
  if (!best!.fits) throw new Lost('No tool has a word in common with this request.');
  if (best!.own) await grader.works(best!.own);
}

/** General words only: nobody's name, no address or number, and not the person's own sentence. */
function general(listing: Listing, { said, personal = [] }: Brief) {
  for (const text of texts(listing)) {
    const name = personal.find((p) => new RegExp(`(?<!\\p{L})${plain(p)}(?!\\p{L})`, 'u').test(plain(text)));
    if (name) throw new Wrong(`"${text}" holds "${name}", which only this person said.`);
    if (/\S+@\S+\.\w|https?:|\d[\d ()/-]{6,}\d/.test(text)) throw new Wrong(`"${text}" holds an address or a number.`);
    if (said.some((s) => plain(s).trim() === plain(text).replace(/[.!]$/, '').trim())) throw new Wrong(`"${text}" is the person's own sentence.`);
  }
}

/** Grades what the app says about itself, apart from the app. `grader` has already tried the app. */
export async function gradeListing(listing: Listing, brief: Brief, grader: Grader): Promise<Grade[]> {
  const checks: [string, string, () => unknown][] = [
    ['complete', 'Every part of the listing is there', () => complete(listing)],
    ['keeps', 'What it says it keeps is really saved', () => keeps(listing, grader)],
    ...(listing.requests ?? []).slice(0, 3).map((r, i): [string, string, () => unknown] => [`request-${i + 1}`, `A tool of the app can do: "${r}"`, () => doable(r, grader)]),
    ['general', 'Nothing in it is personal', () => general(listing, brief)],
  ];
  const grades: Grade[] = [];
  for (const [id, says, check] of checks) {
    try {
      await check();
      grades.push({ id, says, verdict: 'passed' });
    } catch (error) {
      grades.push({ id, says, verdict: error instanceof Wrong ? 'failed' : 'unclear', why: (error as Error).message.split('\n')[0]!.slice(0, 400) });
    }
  }
  return grades;
}
