import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { z } from 'zod';
import { CATALOG, type Uses } from '../catalog.ts';
import { planShape, usesProblems, usesShape, type Plan } from '../plan.ts';
import { fieldInside } from '../source.ts';
import type { Part } from '../browser/pictures.ts';
import { shortened } from './fit.ts';
import { drawn, ICON_NAMES, INSTRUMENT_NAMES, type Limits } from './house.ts';
import { impossible } from './promises.ts';
import { compact, isWhole, ownClass, split, tidyHtml, without } from './tidy.ts';
import { COLORS, dressed, LETTERS, lookOf, THEMES, type ColorName, type Look, type ThemeName } from './looks.ts';

/** One screen of a mockup. `data-go="id"` on anything in it leads to another screen. An `id` makes it a part that can be changed alone. */
const screen = z.strictObject({
  id: z.string().regex(/^[a-z][a-z0-9-]{0,30}$/, 'Use small letters, digits and dashes.'),
  title: z.string().min(1).max(40),
  html: z.string().min(1).max(20_000).describe('The content of the page body, with realistic example text.'),
});
const css = z.string().max(20_000).describe('Only the rules for the app\'s own objects, whose class names begin with "x-". Empty when the parts are enough.');
const design = z.string().min(1).max(500).describe('Your idea, before you draw it, in a few words each: the one large thing, light or dark, which layout and instruments, the app\'s own objects if any (at most three), and what the mark of color means.');
const theme = z.enum(Object.keys(THEMES) as [ThemeName, ...ThemeName[]]).optional().describe('Leave it out. Your own `css` is the design.');
const color = z.enum(Object.keys(COLORS) as [ColorName, ...ColorName[]]).optional().describe('Only together with `theme`.');
const name = z.string().trim().min(1).max(40).describe('Two or three plain words, such as "Year first".');
const description = z.string().trim().min(1).max(300).describe('What is special about it as it is now, with one honest drawback.');
const say = z.string().trim().min(1).max(400).describe('One or two short sentences to the person.');

const app = z.strictObject({
  summary: planShape.shape.summary,
  statements: planShape.shape.statements.min(3).describe('3 to 8 things that will be true and can be checked by using the app. They become the lines s1, s2 and so on.'),
  assumptions: planShape.shape.assumptions.describe('They become the lines a1, a2 and so on.'),
  uses: usesShape.optional(),
});
/** The same as the AI writes it. One line that is too long must not send all of it back, so lengths are checked once it is kept. */
const wholeApp = z.strictObject({
  summary: z.string().min(1).describe('What the app is, in plain words for the person, in at most 600 characters.'),
  statements: z.array(z.string().min(1)).describe('3 to 8 things that will be true and can be checked by using the app, each in at most 200 characters. They become the lines s1, s2 and so on.'),
  assumptions: z.array(z.string().min(1)).describe('At most 8 guesses, each in at most 200 characters. They become the lines a1, a2 and so on.'),
  uses: usesShape.optional(),
}).describe('What the whole app will do. Send it when nothing is written down yet. After that, send only `lines` and `uses`.');

/** What the designer must know before a build. The person sees this list fill up. */
export const ABOUT = { for: 'What it\'s for', moment: 'When you use it', does: 'What you do in it', keeps: 'What it remembers', feel: 'How it feels' } as const;
export type About = keyof typeof ABOUT;
export type Brief = Partial<Record<About, { text: string; guess?: boolean }>>;
const learned = z.array(z.strictObject({
  about: z.enum(Object.keys(ABOUT) as [About, ...About[]]),
  text: z.string().trim().min(1).max(160).describe('One short line in plain words, such as "In bed, before sleeping".'),
  guess: z.boolean().optional().describe('True when they didn\'t say it and you filled it in.'),
})).max(5).describe('What is new or different since you last wrote it down. Leave out what stayed the same.');

const question = z.strictObject({
  question: z.string().trim().min(1).max(160).describe('One question, in everyday words, about one thing.'),
  options: z.array(z.strictObject({ label: z.string().trim().min(1).max(40), detail: z.string().max(90).optional().describe('What that would mean for the app.') })).min(2).max(4)
    .describe('Real alternatives that lead to different apps, the likeliest first. They can also type their own answer or let you choose, so don\'t add those.'),
  several: z.boolean().optional().describe('True if more than one can be picked.'),
});
/** More guesses than this don't fit into a plan. */
export const MOST_GUESSES = 8;
export const LONGEST_GUESS = 300;
export type Question = z.infer<typeof question>;
export const askShape = question.extend({ learned: learned.optional() });

// Models write fields in this order. The picture comes before what is said about it, so each can be shown early.
export const directionsShape = z.strictObject({
  say: say.describe('One short sentence that shows you understood, and asks which one is closest.'),
  directions: z.array(z.strictObject({
    name,
    idea: z.string().trim().min(1).max(110).describe('What you do in it and why someone would want it, in one short sentence.'),
    design,
    css: z.string().max(4000).describe('Only the rules for its own objects, whose class names begin with "x-". Often empty.'),
    html: z.string().min(1).max(4000).describe('The most telling part of its first screen, with their own words. Few elements, each one drawn well.'),
    theme, color,
  })).max(4).describe('They work differently and look different. Three are usually right, and two are the fewest. When some are kept already, only the others.'),
  learned: learned.optional(),
});
/** An idea for the app, small enough to choose from. Nothing in it can be tapped, and it is no draft yet. */
export interface Direction { name: string; look: Look; html: string; css?: string; idea: string }

const lines = z.array(z.strictObject({
  line: z.string().describe('"summary", a line such as "s3" or "a1", "new-statement" or "new-assumption".'),
  text: z.string().max(600).describe('The whole new line. Empty removes it.'),
})).max(20);

/** The app's name and words come from the Playground, so only what is compared is written here. */
export const offerShape = z.strictObject({
  say: say.describe('One short sentence: there is already an app like this.'),
  apps: z.array(z.strictObject({
    id: z.string().max(200).describe('Exactly as find_similar gave it.'),
    same: z.string().trim().min(1).max(120).describe('What it does that they asked for, in one short sentence.'),
    different: z.string().trim().min(1).max(120).describe('One real difference from what they asked for, in one short sentence.'),
  })).min(1).max(2),
  learned: learned.optional(),
});

export const buildShape = z.strictObject({
  say: say.describe('One or two short sentences that sum up what they are about to get.'),
  app: wholeApp.optional(),
  changes: z.array(z.string().min(1).max(200)).max(10).optional().describe('Only when the real app exists: everything that will be different in it, each in one short sentence.'),
  uses: usesShape.optional().describe('Only when what the app uses changes: all of it as it will be. An empty object when it uses nothing any more.'),
  lines: lines.optional().describe('What the list of the app still lacks, such as a guess about something that is open. Nothing that needs another drawing.'),
  learned: learned.optional(),
});

const ideas = z.array(z.string().trim().min(1).max(44)).min(1).max(3).optional()
  .describe('Two or three things they may want next, as they would say them, such as "Let it droop when it\'s thirsty". They tap one to get it.');

// The order matters. Models write fields in this order, and a draft is shown as soon as its drawing is whole.
export const showShape = z.strictObject({
  say,
  mockups: z.array(z.strictObject({ name, description, design, css, screens: z.array(screen).min(1).max(5), theme, color })).min(1).max(3),
  ideas,
  learned: learned.optional(),
});

const step = z.strictObject({
  screen: z.string().describe('The id of the screen.'),
  part: z.string().min(1).describe('The id of the element.'),
  do: z.enum(['replace', 'remove', 'before', 'after', 'end']).describe('"before", "after" and "end" (inside it, at the end) add something and keep the part.'),
  html: z.string().max(20_000).optional().describe('Not for "remove". When you replace a part, keep its id.'),
});

const drawing = {
  // Required, because models write required fields first. A draft can be seen as soon as this is whole.
  parts: z.array(step).max(40).describe('The smallest parts that do the job, one after the other. Empty if only the CSS changes.'),
  addScreens: z.array(screen).max(4).optional(),
  removeScreens: z.array(z.string()).max(4).optional(),
  css: css.optional().describe('Rules to add. They win over earlier ones, so never repeat what is there.'),
  wholeCss: css.optional().describe('Only when you were told that the css itself is wrong: all of it, in place of the old css.'),
  theme: theme.describe('Only for a version that wears a ready-made theme.'),
  color: color.describe('Only for a version that wears a ready-made theme.'),
};

export const changeShape = z.strictObject({
  from: z.string().describe('The version to change, such as "v2".'),
  say,
  ...drawing,
  name: name.optional().describe('Only when the old name no longer fits.'),
  description,
  ideas,
  learned: learned.optional(),
});
/** The part of a change that can be drawn before the rest has arrived. */
export const drawingShape = z.object(drawing);

export type Screen = z.infer<typeof screen>;
export interface Line { id: string; text: string }
/** What the app will do. The person agrees to this together with how it looks. */
export interface App {
  summary: string; statements: Line[]; assumptions: Line[]; uses?: Uses | undefined;
  /** Put together here, because the designer could not be asked. The designer writes it anew as soon as it can. */
  makeshift?: true;
}
export interface Mockup {
  name: string;
  description: string;
  screens: Screen[];
  look: Look;
  /** The idea behind how it looks, for whoever draws the next screen or builds it. */
  design?: string;
  /** The whole design, or what a ready-made look can't do. */
  css?: string;
}

/** One step of the conversation. Only its look can change, so going back is only looking at an older one. */
export interface Version extends Mockup {
  id: string;
  /** The version it was made from. */
  from?: string;
  /** For a new drawing: the version that was in front of them when they asked for it. */
  after?: string;
  /** Written when the person is ready to build, and never while drawing. A change keeps what was written for the version before. */
  app?: App;
  /** What the designer knew when it was the newest, so going back also goes back in that. */
  notes?: Brief;
  /** For each screen, the markup of what can be seen on it and nothing else. */
  seen?: string[];
  /** One picture for each screen, in the look it was drawn in. */
  pictures: Buffer[];
  /** The same pictures, sharper, for showing them to the person. Not kept when the conversation is saved. */
  sharp?: Buffer[];
  /** For each screen, what can be pointed at or tapped, in the sharp picture's pixels. */
  parts?: Part[][];
  /** The person put on another look since. */
  repainted?: boolean;
}

/** Applies a change, or says what is wrong with it. Everything it doesn't name stays exactly as it was. */
export function change(base: Mockup, { name = base.name, description, parts = [], addScreens = [], removeScreens = [], css, wholeCss, theme, color }: Omit<z.infer<typeof changeShape>, 'say' | 'from' | 'ideas' | 'learned'>): Mockup | string[] {
  const screens = new Map(base.screens.map((s) => [s.id, s]));
  const problems: string[] = [];
  for (const [i, step] of parts.entries()) {
    const on = screens.get(step.screen);
    const next = on ? place(on.html, step) : { problem: `there is no screen "${step.screen}"` };
    if ('problem' in next) problems.push(`Step ${i + 1}: ${next.problem}.`);
    else screens.set(step.screen, { ...on!, html: next.html });
  }
  for (const id of removeScreens) if (!screens.delete(id)) problems.push(`There is no screen "${id}" to remove.`);
  if (problems.length) return problems;
  // One that is there already was meant to take its place.
  for (const s of addScreens) screens.set(s.id, s);
  const now = [...screens.values()], worn = wornIn(now);
  // Rules only ever get added, so what nothing wears any more would fill the space for good.
  const left = wholeCss ?? without(base.css ?? '', new Set([...wornIn(base.screens)].filter((c) => !worn.has(c))));
  const all = [left, css].filter(Boolean).join('\n');
  const look = theme ? lookOf(theme, color) : { ...base.look, ...(color ? { color } : {}) };
  return { name, description, look, ...(base.design ? { design: base.design } : {}), screens: now, ...(all ? { css: all.length > LONG_CSS ? compact(all) : all } : {}) };
}

/** From this length on, a style sheet is written together. */
const LONG_CSS = 1500;
/** The app's own class names in these screens. */
const wornIn = (screens: { html: string }[]) => new Set(screens.flatMap((s) => [...s.html.matchAll(/\bclass\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/g)].flatMap((m) => (m[1] ?? m[2] ?? m[3])!.split(/\s+/))).filter((c) => c.startsWith('x-')));

/** A part that takes another's place without a name gets the old one, so it can be changed again. */
function named(html: string, id: string): string {
  const roots = parseFragment(html, { sourceCodeLocationInfo: true }).childNodes.filter((n) => 'attrs' in n);
  const has = (nodes: DefaultTreeAdapterTypes.ChildNode[]): boolean => nodes.some((n) => 'attrs' in n && (n.attrs.some((a) => a.name === 'id' && a.value === id) || has(n.childNodes)));
  const first = roots[0], at = first?.sourceCodeLocation?.startOffset;
  if (!first || at === undefined || has(roots) || first.attrs.some((a) => a.name === 'id')) return html;
  const after = at + 1 + first.tagName.length;
  return `${html.slice(0, after)} id="${id}"${html.slice(after)}`;
}

function place(html: string, { screen, part, do: how, html: text }: z.infer<typeof step>): { html: string } | { problem: string } {
  if (how !== 'remove' && !text?.trim()) return { problem: `"${how}" needs the new html, or "remove" was meant` };
  const found: DefaultTreeAdapterTypes.Element[] = [];
  const look = (nodes: DefaultTreeAdapterTypes.ChildNode[]) => {
    for (const node of nodes) {
      if (!('attrs' in node)) continue;
      if (node.attrs.some((a) => a.name === 'id' && a.value === part)) found.push(node);
      look(node.childNodes);
    }
  };
  look(parseFragment(html, { sourceCodeLocationInfo: true }).childNodes);
  if (found.length !== 1) return { problem: found.length ? `the screen "${screen}" has ${found.length} parts called "${part}"` : `there is no part "${part}" in the screen "${screen}"` };
  const at = found[0]!.sourceCodeLocation;
  if (!at) return { problem: `the part "${part}" can't be changed alone, so replace what is around it` };
  if (how === 'end' && !at.endTag) return { problem: `the part "${part}" can't hold anything, or its end tag is missing` };
  const [start, end] = {
    replace: [at.startOffset, at.endOffset], remove: [at.startOffset, at.endOffset],
    before: [at.startOffset, at.startOffset], after: [at.endOffset, at.endOffset], end: [at.endTag?.startOffset ?? 0, at.endTag?.startOffset ?? 0],
  }[how] as [number, number];
  return { html: html.slice(0, start) + (how === 'remove' ? '' : how === 'replace' ? named(text!, part) : text!) + html.slice(end) };
}

/** Leaves out "days" where a block has no such thing. It changes nothing, so it is no reason to ask the AI again. */
function meant(uses: Uses | undefined): Uses | undefined {
  if (!uses?.blocks) return uses;
  return { ...uses, blocks: uses.blocks.map((b) => {
    const { days: _, ...rest } = b, known = CATALOG.find((c) => c.name === b.name);
    return known && !known.maxDays ? rest : b;
  }) };
}
const kept = (uses: Uses | undefined) => (uses?.blocks?.length || uses?.addresses?.length ? { uses } : {});
export const numbered = ({ summary, statements, assumptions, uses }: z.infer<typeof wholeApp>): App => ({
  ...kept(meant(uses)),
  summary, statements: statements.map((text, i) => ({ id: `s${i + 1}`, text })), assumptions: assumptions.map((text, i) => ({ id: `a${i + 1}`, text })),
});
export const plain = ({ summary, statements, assumptions, uses }: App) => ({ ...kept(uses), summary, statements: statements.map((l) => l.text), assumptions: assumptions.map((l) => l.text) });

/** Changes single lines of what the app will do, or says what is wrong. */
export function changeLines(old: App, lines: { line: string; text: string }[], given: Uses | undefined = old.uses): App | string[] {
  const uses = meant(given);
  const next: App = { ...kept(uses), summary: old.summary, statements: [...old.statements], assumptions: [...old.assumptions] };
  const problems = usesProblems(uses);
  for (const { line, text } of lines) {
    if (line === 'summary') {
      next.summary = text;
    } else if (line === 'new-statement' || line === 'new-assumption') {
      const [list, letter] = line === 'new-statement' ? [next.statements, 's'] as const : [next.assumptions, 'a'] as const;
      // Sent again together with something else that was wrong.
      if (!list.some((l) => l.text === text)) list.push({ id: `${letter}${Math.max(0, ...list.map((l) => Number(l.id.slice(1)))) + 1}`, text });
    } else {
      const list = [next.statements, next.assumptions].find((l) => l.some(({ id }) => id === line));
      if (!list) problems.push(`There is no line "${line}".`);
      else if (text) list[list.findIndex(({ id }) => id === line)] = { id: line, text };
      else list.splice(list.findIndex(({ id }) => id === line), 1);
    }
  }
  if (problems.length) return problems;
  const read = app.safeParse(plain(next));
  if (read.success) return next;
  return next.statements.length < 3 || next.statements.length > 8 ? ['There must be 3 to 8 statements.'] : [z.prettifyError(read.error)];
}

/** The list for a build when the designer can't be asked: only what the draft and the notes say for sure. */
export function makeshift({ description, screens }: Mockup, brief: Brief): App {
  const known = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  const statements = [
    ...known.filter(([about, b]) => !b.guess && about !== 'feel').map(([about, b]) => `${ABOUT[about]}: ${b.text}`),
    ...screens.map((s) => `It has the screen “${s.title}”, as it was drawn.`),
    'It looks like the draft.', 'What you enter is still there after a restart.', 'You can change and remove what you enter.',
  ].map((line) => shortened(line, 200)).slice(0, 8);
  return { ...numbered({ summary: description, statements, assumptions: ['This list was made without the designer. The app gets nothing from outside, such as weather or your location. Press Finish again for the full list.'] }), makeshift: true };
}

const whole = z.looseObject({ id: z.string().min(1), html: z.string().min(1) });
/** What can be kept of a drawing whose form is wrong, or that broke off. `cut` leaves out the last screen, which was still being written. */
export function rescued(input: unknown, cut = false): Mockup | undefined {
  if (!input || typeof input !== 'object') return undefined;
  const m = input as Record<string, unknown>, text = (field: string) => (typeof m[field] === 'string' && m[field].trim() ? m[field].trim() : undefined);
  const list = Array.isArray(m.screens) ? (cut && Object.keys(m).at(-1) === 'screens' ? m.screens.slice(0, -1) : m.screens) : [];
  const read = list.flatMap((s) => { const one = whole.safeParse(s); return one.success ? [one.data] : []; });
  if (!read.length) return undefined;
  const plainId = (id: string) => screen.shape.id.safeParse(id).success ? id : `s-${id.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`.slice(0, 31);
  const html = (from: string) => from.replace(/(\bdata-go\s*=\s*)(["'])(.*?)\2/g, (_, start: string, quote: string, id: string) => start + quote + plainId(id) + quote);
  const theme = z.enum(Object.keys(THEMES) as [ThemeName, ...ThemeName[]]).safeParse(m.theme), color = z.enum(Object.keys(COLORS) as [ColorName, ...ColorName[]]).safeParse(m.color);
  const idea = text('design');
  return {
    name: shortened(text('name') ?? 'Draft', 40), description: shortened(text('description') ?? idea ?? 'A draft.', 300), ...(idea ? { design: shortened(idea, 500) } : {}), ...(text('css') ? { css: text('css')! } : {}),
    look: lookOf(theme.data, color.data), screens: read.map((s) => ({ id: plainId(s.id), title: shortened(typeof s.title === 'string' && s.title.trim() ? s.title.trim() : s.id, 40), html: html(s.html) })),
  };
}

/** Gives a name that is taken a number, so nothing has to be written again for it. */
export function apart<T>(list: T[], read: (item: T) => string, write: (item: T, name: string) => T, sign: string): T[] {
  const taken = new Set<string>();
  return list.map((item) => {
    const name = read(item);
    let now = name;
    for (let n = 2; taken.has(now.toLowerCase()); n++) now = `${name.slice(0, 36)}${sign}${n}`;
    taken.add(now.toLowerCase());
    return now === name ? item : write(item, now);
  });
}

/** Room for the rules of one more change. */
const CHANGE_CSS = 500;
/** Mistakes that can be found without drawing anything. What the version `before` has already is no reason to refuse a change to it. */
export function mistakes({ before, limits, ...now }: Pick<Mockup, 'screens' | 'css'> & { look?: Look; limits?: Limits; before?: Mockup }): string[] {
  if (!before || !limits) return found({ ...now, limits });
  const old = new Set(found({ ...before, limits }));
  return found({ ...now, limits: { ...limits, ownCss: Math.max(limits.ownCss, (before.css ?? '').length + CHANGE_CSS) } }).filter((p) => !old.has(p));
}

function found({ screens, css = '', look, limits }: Pick<Mockup, 'screens' | 'css'> & { look?: Look; limits?: Limits | undefined }): string[] {
  const own = look?.theme === 'own';
  const letters = own ? ['Instrument Sans', ...Object.values(LETTERS)] : [];
  // The phone doesn't have the fonts of this computer, so the app would look different from the draft.
  const strange = [...css.matchAll(own ? /[\s;{]font(?:-family)?\s*:\s*([^;}]+)/gi : /font-family\s*:\s*([^;}]+)/gi)].map((m) => m[1]!.trim())
    .filter((value) => !/\binherit\b|var\(/i.test(value) && !letters.some((name) => value.toLowerCase().includes(name.toLowerCase())));
  const ids = screens.map((s) => s.id);
  const inside = fieldInside(css);
  return [
    ...(screens.length ? [] : ['A mockup needs a screen.']),
    ...(isWhole(css) ? [] : ['The css is not whole: a bracket or a quote is missing. Send it again.']),
    ...(screens.length > 6 ? ['A mockup has at most 6 screens.'] : []),
    ...(css.length > 20_000 || screens.some((s) => s.html.length > 20_000) ? ['A screen or the CSS is longer than 20,000 characters.'] : []),
    ...(strange.length ? [own ? `The phone doesn't have the letters in "${strange[0]!.slice(0, 60)}". It has ${letters.join(', ')}. Name one of them in font-family.` : 'Leave out font-family. The phone only has the letters of the theme.'] : []),
    ...(/@(font-face|import)/i.test(css) ? ['The css can\'t load anything.'] : []),
    ...(inside ? [`The css styles ${inside}, a part inside the browser's own date field. The phone builds that field from other parts, so it would look different there. Leave a date field as it is, or draw the day as a row or button with your own words: the build puts the phone's date field over it.`] : []),
    ...(new Set(ids).size < ids.length ? ['Give each screen its own id.'] : []),
    ...(own && limits ? offHouse(screens, css, limits) : []),
  ];
}

/** The app's own class names that are only ever used inside another object of its own: pieces of that object. */
function pieces(screens: { html: string }[]): Set<string> {
  const alone = new Set<string>(), inside = new Set<string>();
  const walk = (nodes: DefaultTreeAdapterTypes.ChildNode[], within?: string) => {
    for (const node of nodes) {
      if (!('attrs' in node)) continue;
      const own = [...new Set((node.attrs.find((a) => a.name === 'class')?.value ?? '').split(/\s+/).map((c) => /^x-[a-z0-9]+/i.exec(c)?.[0]).filter(Boolean))] as string[];
      for (const name of own) if (name !== within) (within ? inside : alone).add(name);
      walk(node.childNodes, within ?? own[0]);
    }
  };
  for (const { html } of screens) walk(parseFragment(html).childNodes);
  return new Set([...inside].filter((name) => !alone.has(name)));
}

/** Where a drawing leaves the house style: more of its own than is allowed, or an instrument that doesn't exist. */
function offHouse(screens: { id: string; html: string }[], css: string, limits: Limits): string[] {
  const rules = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const selectors = [...rules.matchAll(/(?:^|})\s*([^{}@]+)\{/g)].flatMap((m) => split(m[1]!, ','));
  const foreign = selectors.filter((s) => !ownClass(s) && s !== ':root' && !/^(from|to|\d+%)$/.test(s));
  const named = new Set(selectors.map(ownClass).filter(Boolean)) as Set<string>;
  const worn = screens.flatMap((s) => [...s.html.matchAll(/class="([^"]*)"/g)].map((m) => m[1]!.split(/\s+/)));
  const onPart = (name: string) => { const uses = worn.filter((list) => list.some((c) => c === name || c.startsWith(`${name}-`))); return uses.length > 0 && uses.every((list) => list.some((c) => !c.startsWith('x-'))); };
  const parts = pieces(screens);
  const changed = [...named].filter((name) => !parts.has(name) && onPart(name)), objects = new Set([...named].filter((name) => !changed.includes(name) && !parts.has(name)));
  const colors = new Set((rules.match(/#[0-9a-f]{3,8}\b|\b(?:rgb|hsl|oklch)a?\([^)]*\)/gi) ?? []).map((c) => c.toLowerCase()));
  const small = [...rules.matchAll(/font(?:-size)?\s*:[^;}]*?\b(\d+(?:\.\d+)?)px/gi)].map((m) => Number(m[1])).filter((px) => px < limits.smallestText);
  const unknown = screens.flatMap((s) => [...s.html.matchAll(/data-draw="([^"]*)"/g)].map((m) => m[1]!)).filter((name) => !INSTRUMENT_NAMES.includes(name));
  const noIcon = screens.flatMap((s) => [...s.html.matchAll(/data-icon="([^"]*)"/g)].map((m) => m[1]!)).filter((name) => !ICON_NAMES.includes(name));
  const loud = screens.filter((s) => (s.html.match(/class="[^"]*\b(?:hot|accent|mark)\b/g) ?? []).length > limits.accentsOnScreen).map((s) => s.id);
  return [
    ...(foreign.length ? [`The css may only style the app's own objects, whose class names begin with "x-", and set --accent in :root. It can't restyle "${foreign[0]!.slice(0, 40)}". Use the parts as they are.`] : []),
    ...(objects.size > limits.ownObjects ? [`There are ${objects.size} objects of the app's own (${[...objects].join(', ')}). At most ${limits.ownObjects}. Something made of several pieces is one object when its pieces are inside it. Use the parts for the rest, or put your class on a part to change it.`] : []),
    ...(named.size > limits.ownNames ? [`The css styles ${named.size} class names of its own. At most ${limits.ownNames}, pieces included: the parts already do most of it.`] : []),
    ...(changed.length > limits.changedParts ? [`${changed.length} parts are changed (${changed.join(', ')}). At most ${limits.changedParts}: the app should still look like the house style.`] : []),
    ...(css.length > limits.ownCss ? [`The css is ${css.length} characters. At most ${limits.ownCss}: the parts already do most of it.`] : []),
    ...(colors.size > limits.ownColors ? [`The css names ${colors.size} colors (${[...colors].slice(0, 4).join(', ')}). At most ${limits.ownColors} besides the house style's own, which are var(--ink), var(--sheet), var(--sheet-2), var(--board), var(--accent) and var(--assist).`] : []),
    ...(small.length ? [`Text of ${small[0]}px is too small. Nothing under ${limits.smallestText}px.`] : []),
    ...(unknown.length ? [`There is no instrument "${unknown[0]}". There are ${INSTRUMENT_NAMES.join(', ')}.`] : []),
    ...(noIcon.length ? [`There is no icon "${noIcon[0]}". There are ${ICON_NAMES.join(', ')}. For anything else, draw a small svg with class="icon".`] : []),
    ...(loud.length ? [`Screen "${loud[0]}" has color in more than ${limits.accentsOnScreen} places. Color is a mark: keep the one that matters.`] : []),
  ];
}

/** What the app will do, line by line, as the AI reads it. */
export const listing = (app: App): string => `The app:\n${[{ id: 'summary', text: app.summary }, ...app.statements, ...app.assumptions].map((l) => `${l.id}: ${l.text}`).join('\n')}\nuses: ${app.uses ? JSON.stringify(app.uses) : 'nothing'}`;

/** Everything about one version, as the AI reads it. */
export function copy({ id, name, description, look, design, screens, css, app }: Version): string {
  return [
    `${id}, "${name}": ${description}\n${look.theme === 'own' ? `The design: ${design ?? 'its own'}` : `Theme "${look.theme}", color "${look.color}".`}`,
    ...screens.map((s) => `Screen "${s.id}", titled "${s.title}":\n${s.html}`),
    ...(css ? [`css:\n${css}`] : []),
    ...(app && !app.makeshift ? [listing(app)] : []),
  ].join('\n\n');
}

/** What the person agreed to, in the form that a full build starts from. */
export interface Approved {
  plan: Plan;
  layout: { name: string; description: string; html: string; css: string };
  /** The whole design as a file for the real app, so nobody has to draw it again from a description. */
  design: string;
}

/**
 * Everything that is not certain, as the person reads it before a build and as the build gets it. Nothing is left out:
 * when there are too many, short ones share a line. What an app here can't do is said too, if the AI still promises it.
 */
export function guessed(app: App, brief: Brief): string[] {
  const notes = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  const list = [
    ...impossible([app.summary, ...app.statements.map((l) => l.text), ...app.assumptions.map((l) => l.text), ...notes.map(([, b]) => b.text)], app.uses)
      .map(({ what, sentence }) => `An app here can't ${what}, so this holds only without that: “${shortened(sentence, 120)}”`),
    ...app.assumptions.map((l) => l.text), ...notes.filter(([, b]) => b.guess).map(([about, b]) => `${ABOUT[about]}: ${b.text}`),
  ];
  while (list.length > MOST_GUESSES) {
    const [a, b] = list.map((text, i) => ({ i, long: text.length })).sort((x, y) => x.long - y.long).slice(0, 2).map((x) => x.i).sort((x, y) => x - y) as [number, number];
    list.splice(a, 1, `${list[a]!.replace(/[^.!?”]$/, '$&.')} ${list[b]!}`);
    list.splice(b, 1);
  }
  return list;
}

/** For a build. A version that was drawn in a conversation always has `seen`; one that is written by hand is only tidied. */
export async function approved(version: Version, brief: Brief): Promise<Approved> {
  const html = version.screens.map((s, i) => `<!-- Screen "${s.id}": ${s.title.replaceAll('--', '')} -->\n${version.seen?.[i] ?? drawn(tidyHtml(s.html))}`).join('\n\n');
  const list = version.app ?? makeshift(version, brief), app = plain(list);
  const notes = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  return {
    plan: { decision: 'build', ...app, assumptions: guessed(list, brief) },
    layout: {
      name: version.name, html, css: '',
      description: [
        version.description,
        notes.length > 0 && `What the designer learned about it: ${notes.map(([about, b]) => `${ABOUT[about]}: ${b.text}${b.guess ? ' (a guess)' : ''}`).join(' | ')}.`,
        '`data-go="id"` on a part leads to the screen with that id. `data-draw` marks an instrument: its picture shows example values, and the app must draw it from its own data. Neither does anything by itself.',
        'All of its CSS is in src/design.css already.',
      ].filter(Boolean).join(' '),
    },
    design: await dressed(version, version.look, true),
  };
}
