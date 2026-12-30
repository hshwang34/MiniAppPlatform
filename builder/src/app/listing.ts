// The listing of an app: everything the platform shows, finds and suggests about it. The agent that builds the app
// writes it as listing.json in the same run. It is text from an AI, so it is only ever data: every part has a length
// limit, nothing unseen may be in it, and it never decides what an app may do.
import { z } from 'zod';
import { usesOf } from './catalog.ts';
import { cardProblems, wishShape, type Card } from '../playground/card.ts';
import { sameWords, UNSEEN, type BasicAction, type JsonObject, type Manifest, type SearchWords } from './manifest.ts';
import { wordFields } from './samples.ts';

const count = (text: string) => text.trim().split(/\s+/).length;
export const LISTING = 'listing.json';
/** A request to the assistant, with the tool it should lead to: a tool of the app, or "<data type>.<find|add|change|delete>". */
export interface Ask {
  ask: string;
  tool: string;
}
export interface Listing {
  /** What kind of app it is, in two or three words, in the person's language. */
  tagline: string;
  /** How the app is found. Always English, in the form of card.ts. */
  card: Card;
  /** One general sentence that someone could type to get such an app. */
  wish: string;
  /** Three things to ask the assistant, each naming the app. */
  asks: Ask[];
  /** What the app uses besides saving, for people to read. It comes from the manifest and is never written by the AI. */
  uses?: string[];
}
/** The file as the AI writes it, for the next change to start from. */
export const listingFile = ({ uses: _, ...listing }: Listing) => JSON.stringify(listing, null, 2) + '\n';
/** What the listing is checked against. `said` is what the person wrote, which must not come back in it. */
export interface Known {
  examples: Record<string, JsonObject[]>;
  said: string[];
}

const ASKS = 3;
const TAGLINE = { words: 4, letters: 40 };
const WISH = { least: 3, most: 30 };
/** A run of this many words taken over from the person is their sentence and not a general one. */
const COPIED = 8;
/** In a short line, this many of the person's words in a row are theirs and not the app's. */
const SHORT_RUN = 4;

const shape = z.strictObject({
  tagline: z.string().max(120),
  // The card's form and its checks live in playground/card.ts alone. Here the search words only get a size, because this is data from an AI.
  card: wishShape.extend({ words: z.array(z.string().max(60)).max(40) }),
  wish: z.string().max(200),
  asks: z.array(z.strictObject({ ask: z.string().max(120), tool: z.string().max(80) })).max(6),
});

const EXAMPLE = `{ "tagline": "Plant care", "card": { "purpose": "Know which plants need water today", "action": "Mark a plant as watered", "keeps": "Each plant with how often it needs water and its last watering", "words": ["watering", "houseplants", "plant care", "garden", "water reminder", "which plant is thirsty", "plants", "watering schedule"] }, "wish": "A list of my plants that shows which ones need water today", "asks": [{ "ask": "Which plants in Leafy need water?", "tool": "plant.find" }, { "ask": "Tell Leafy I watered the fern", "tool": "water_plant" }, { "ask": "Add a cactus to Leafy", "tool": "plant.add" }] }`;

function plain(place: string, text: string): string | undefined {
  if (!text.trim()) return `${place} is empty.`;
  if (UNSEEN.test(text)) return `${place} has a line break or a character that can't be seen. Write one plain line.`;
  return undefined;
}
// Many languages write no spaces between words, or build a letter from several signs. The platform's own word
// breaking knows them. Splitting at spaces and letters would count one word, or many, where a reader sees a few.
const WORDS = new Intl.Segmenter(undefined, { granularity: 'word' });
const tokens = (text: string) =>
  [...WORDS.segment(text.normalize('NFKC').toLowerCase())]
    .filter((part) => part.isWordLike)
    .map((part) => part.segment);
const SMALL = new Set(
  'a an the to my in on of is are am i me it and or for what which how do does did have has with at from this that please app can you your'.split(
    ' ',
  ),
);
/** The words that carry meaning, without a plural s, so that "books" finds "book". */
const meaning = (text: string) =>
  new Set(
    tokens(text)
      .filter((w) => (w.length > 2 || !LATIN.test(w)) && !SMALL.has(w))
      .map((w) => w.replace(/(?<=.{3})e?s$/, '')),
  );
const LATIN = /^[\p{Script=Latin}\p{N}]+$/u;
/** In writing without Latin letters a word often carries an ending, so two letters in common at the start are enough. */
const sameWord = (a: string, b: string) =>
  a === b || (!LATIN.test(a) && !LATIN.test(b) && a.length > 1 && b.length > 1 && a.slice(0, 2) === b.slice(0, 2));
const named = (name: string) =>
  new RegExp(
    `(?<![\\p{L}\\p{N}])${name
      .trim()
      .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
      .replace(/\s+/g, '\\s+')}(?![\\p{L}\\p{N}])`,
    'iu',
  );

/** Every tool the assistant has for this app, by the name a listing uses, with all words that say what it is for. */
export function toolWords(manifest: Pick<Manifest, 'dataTypes' | 'tools'>): Map<string, string> {
  const words = ({ when, tags, asks }: SearchWords = {}) => [when ?? '', ...(tags ?? []), ...(asks ?? [])];
  const all: BasicAction[] = ['find', 'add', 'change', 'delete'];
  return new Map([
    ...manifest.tools.map((tool): [string, string] => [
      tool.name,
      [tool.name.replace(/_/g, ' '), tool.title ?? '', tool.description, ...words(tool.search)].join(' '),
    ]),
    ...manifest.dataTypes.flatMap((type) =>
      (type.basicTools ?? all).map((action): [string, string] => [
        `${type.name}.${action}`,
        [
          action,
          type.name.replace(/_/g, ' '),
          type.title,
          ...(type.alsoCalled ?? []),
          ...words(type.search?.[action]),
        ].join(' '),
      ]),
    ),
  ]);
}

function wishProblems(wish: string, said: string[]): string[] {
  const unclear = plain('wish', wish);
  if (unclear) return [unclear];
  const problems: string[] = [];
  const words = tokens(wish);
  if (words.length < WISH.least || words.length > WISH.most || /[.!?]\s+\S/.test(wish.trim()))
    problems.push(
      `wish has to be one sentence of ${WISH.least} to ${WISH.most} words that someone could type to get such an app.`,
    );
  if (/\d|@|\/\/|www\./i.test(wish))
    problems.push(
      'wish has an address or a number in it. Write one general sentence, with nothing that belongs to one person.',
    );
  for (const message of said) {
    if (sameWords(message) === sameWords(wish))
      problems.push(
        "wish is the person's own message. Their words can hold private details, and an app can be shared. Write a general sentence of your own.",
      );
  }
  return [...new Set(problems)];
}

function askProblems(asks: Ask[], manifest: Manifest, known: Known): string[] {
  const tools = toolWords(manifest);
  if (!tools.size)
    return asks.length
      ? ['This app has no tools, so there is nothing to ask the assistant. Make asks an empty list.']
      : [];
  if (asks.length !== ASKS)
    return [`asks has to hold three things to ask the assistant, one tool each. There are ${asks.length}.`];
  const problems: string[] = [];
  // Many languages add an ending to a name, so the name only has to be in the request.
  const name = new RegExp(
    manifest.name
      .trim()
      .normalize('NFKC')
      .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
      .replace(/\s+/g, '\\s+'),
    'iu',
  );
  const saved = manifest.dataTypes
    .flatMap((type) =>
      (known.examples[type.name] ?? []).flatMap((item) => wordFields(type).map((field) => item[field])),
    )
    .filter((value): value is string => typeof value === 'string' && value.trim().length > 2);
  const seen = new Set<string>();
  for (const { ask, tool } of asks) {
    const short = `"${ask.replace(UNSEEN, ' ').slice(0, 60)}"`;
    const unclear = plain('An ask', ask);
    if (unclear) {
      problems.push(unclear);
      continue;
    }
    if (seen.has(sameWords(ask))) problems.push(`${short} is asked twice. Write three different requests.`);
    seen.add(sameWords(ask));
    if (!name.test(ask.normalize('NFKC')))
      problems.push(
        `${short} doesn't name the app. Each of the three says "${manifest.name}", because the assistant is asked across all apps.`,
      );
    // Someone who has saved nothing can still add something by its name.
    const taken = /\.add$/.test(tool) ? undefined : saved.find((value) => named(value).test(ask));
    if (taken)
      problems.push(
        `${short} names "${taken.slice(0, 40)}", which is one of your examples. Someone who has just added the app has saved nothing yet, so ask for something that needs no saved item by name.`,
      );
    const words = tools.get(tool);
    if (words === undefined) {
      problems.push(`${tool.slice(0, 60)} is not a tool of this app. Its tools are ${[...tools.keys()].join(', ')}.`);
      continue;
    }
    const asked = [...meaning(ask.normalize('NFKC').replace(name, ' '))];
    const fits = [...meaning(words)];
    if (!asked.some((word) => fits.some((other) => sameWord(word, other))))
      problems.push(
        `${short} doesn't fit ${tool}: no word of it is in what that tool says about itself. Ask for what the tool does, in the words of its "when" and "asks".`,
      );
  }
  return problems;
}

/** An address, or three digits or more, also when they are written apart or in other forms of the same signs. */
const ADDRESS = /@|\/\/|www\.|[\p{L}\p{N}-]{2,}\.[a-z]{2,}(?![\p{L}])|\d(?:[\s().\-\/]*\d){2,}/iu;

/**
 * An app can be shared and what the person wrote can't, so no text of the listing may carry it out: no address, no
 * long number, no number the person wrote, and no word that they wrote with a capital in the middle of a sentence,
 * which is how a name looks. Words of the app's own description are not names: other languages write every noun
 * large, and what the app says about itself is shared with it anyway. A name at the start of a sentence can't be
 * told from any other word, so only the rule against repeating the person's words covers it.
 */
/** A short word with a large letter and a full stop, as in "Dr. Hale": what follows it is a name, not a new sentence. */
const TITLED = /(?<![\p{L}\p{N}])\p{Lu}\p{L}{0,3}\.\s+(\p{Lu}\p{L}+)/gu;
const INSIDE = /(?<=[\p{L}\p{N},;:]\s+["'(]?)\p{Lu}\p{L}+/gu;
/** The commonest small words of German, which no other language shares two of in one message. */
const GERMAN = new Set('der die das und für mit ein eine einen einer ich nicht ist den dem auf von zu'.split(' '));
/**
 * The words of a message that may be names: written large inside a sentence, or after a title. German writes every
 * noun large, so there a large letter says nothing, and no safe sign of a name is left but a title before it. What
 * else is private in a German message is caught only as a run of the person's words, like in every language.
 */
function namesIn(message: string): string[] {
  const titled = [...message.matchAll(TITLED)].map((found) => found[1]!);
  const german = new Set(tokens(message).filter((word) => GERMAN.has(word))).size >= 2;
  return german ? titled : [...titled, ...(message.match(INSIDE) ?? [])];
}

function privateProblems(listing: Listing, manifest: Manifest, said: string[]): string[] {
  const problems: string[] = [];
  const texts: [string, string][] = [
    ['tagline', listing.tagline],
    ['purpose', listing.card.purpose],
    ['action', listing.card.action],
    ['keeps', listing.card.keeps],
    ...listing.card.words.map((word): [string, string] => ['A search word', word]),
    ['wish', listing.wish],
    ...listing.asks.map(({ ask }): [string, string] => ['An ask', ask]),
  ];
  const fields = manifest.dataTypes.flatMap((type) =>
    Object.entries(type.schema.properties ?? {}).flatMap(([name, field]) => [name, field.title ?? '']),
  );
  const own = new Set(tokens([manifest.name, ...toolWords(manifest).values(), ...fields].join(' ')));
  const theirs = said.map((message) => message.normalize('NFKC'));
  const names = new Set(theirs.flatMap(namesIn).filter((word) => !own.has(word.toLowerCase())));
  const numbers = new Set(
    theirs.flatMap((message) => message.match(/\d[\d\s().\-\/]*\d/g) ?? []).map((number) => number.replace(/\D/g, '')),
  );
  for (const [place, written] of texts) {
    const text = written.normalize('NFKC');
    if (ADDRESS.test(text))
      problems.push(
        `${place} has an address or a long number in it. Nothing that belongs to one person goes into a listing.`,
      );
    const number = (text.match(/\d[\d\s().\-\/]*\d/g) ?? [])
      .map((found) => found.replace(/\D/g, ''))
      .find((digits) => numbers.has(digits));
    if (number)
      problems.push(
        `${place} has the number ${number} from the person's message in it. Nothing that belongs to one person goes into a listing.`,
      );
    // Their own turn of phrase can hold what is private without a name or a number in it. Single words and short
    // turns that any such app needs stay allowed: a line may not hold four of their words in a row, and a text of
    // three words may not be theirs as a whole. One or two words, like "reading list", are nobody's own.
    const words = tokens(text);
    const run = place === 'wish' ? COPIED : Math.min(SHORT_RUN, Math.max(SHORT_RUN - 1, words.length));
    const copied = said.some((message) => {
      const heard = ` ${tokens(message).join(' ')} `;
      return words.some(
        (_, at) => at + run <= words.length && heard.includes(` ${words.slice(at, at + run).join(' ')} `),
      );
    });
    if (copied)
      problems.push(
        `${place} repeats the person's own words. Their words can hold private details, and an app can be shared. Say it in general words of your own.`,
      );
    const name = [...names].find((word) => new RegExp(`(?<![\\p{L}\\p{N}])${word}(?![\\p{L}\\p{N}])`, 'u').test(text));
    if (name)
      problems.push(`${place} has "${name}" from the person's message in it, which may be a name. Use a general word.`);
  }
  return problems;
}

/** Reads listing.json. A listing is only kept whole: with any problem there is none. */
export function readListing(
  text: string | undefined,
  manifest: Manifest,
  known: Known,
): { listing?: Listing; problems: string[] } {
  if (text === undefined)
    return {
      problems: [
        `${LISTING} is missing. It says how the app is shown and found. Write it beside app.json, like this: ${EXAMPLE}`,
      ],
    };
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch (error) {
    return { problems: [`${LISTING} is not valid JSON: ${(error as Error).message}`] };
  }
  const read = shape.safeParse(raw);
  if (!read.success)
    return {
      problems: read.error.issues.map((i) => `${LISTING}${i.path.length ? ` ${i.path.join('.')}` : ''}: ${i.message}`),
    };
  const listing: Listing = read.data,
    uses = usesOf(manifest.access);

  const problems: string[] = [];
  const tagline = plain('tagline', listing.tagline);
  if (tagline) problems.push(tagline);
  else if (sameWords(listing.tagline) === sameWords(manifest.name))
    problems.push('tagline is the name of the app. Say what kind of app it is, such as "Sleep tracking".');
  else if (count(listing.tagline) > TAGLINE.words || listing.tagline.length > TAGLINE.letters)
    problems.push(
      `tagline has ${count(listing.tagline)} words. Say what kind of app it is in two or three words, such as "Sleep tracking".`,
    );
  problems.push(
    ...cardProblems(listing.card, manifest),
    ...wishProblems(listing.wish, known.said),
    ...askProblems(listing.asks, manifest, known),
    ...privateProblems(listing, manifest, known.said),
  );
  return problems.length
    ? { problems: problems.map((p) => `${LISTING}: ${p}`) }
    : { listing: { ...listing, ...(uses.length ? { uses } : {}) }, problems };
}
