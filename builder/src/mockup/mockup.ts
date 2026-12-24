import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { z } from 'zod';
import { planShape, type Plan } from '../plan.ts';
import { dressed, LOOKS, type LookName } from './looks.ts';

/** One screen of a mockup. `data-go="id"` on anything in it leads to another screen. An `id` makes it a part that can be changed alone. */
const screen = z.strictObject({
  id: z.string().regex(/^[a-z][a-z0-9-]{0,30}$/, 'Use small letters, digits and dashes.'),
  title: z.string().min(1).max(40),
  html: z.string().min(1).max(20_000).describe('The content of the page body, with realistic example text.'),
});
const css = z.string().max(20_000).describe('Only for an arrangement the ready-made classes can\'t do. No colors or fonts. Shared by all screens.');
const style = z.string().max(20_000).describe('Only when they ask for a special look. It is not shown on a blue draft.');
const name = z.string().min(1).max(40).describe('Two or three plain words, such as "Year first".');
const description = z.string().min(1).max(300).describe('What is special about it as it is now, with one honest drawback.');
const say = z.string().min(1).max(400).describe('One or two short sentences to the person.');

const app = z.strictObject({
  summary: planShape.shape.summary,
  statements: planShape.shape.statements.min(3).describe('3 to 8 things that will be true and can be checked by using the app. They become the lines s1, s2 and so on.'),
  assumptions: planShape.shape.assumptions.describe('They become the lines a1, a2 and so on.'),
}).describe('What the whole app will do.');

// The order matters. Models write fields in this order, and a draft is shown as soon as its drawing is whole.
export const showShape = z.strictObject({
  say,
  mockups: z.array(z.strictObject({ name, screens: z.array(screen).min(1).max(5), css: css.optional(), style: style.optional(), description })).min(1).max(3),
  app,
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
  style: style.optional().describe('Rules to add for a special look they asked for. They win over earlier ones.'),
};

export const changeShape = z.strictObject({
  from: z.string().describe('The version to change, such as "v2".'),
  say,
  ...drawing,
  name: name.optional().describe('Only when the old name no longer fits.'),
  description,
  lines: z.array(z.strictObject({
    line: z.string().describe('"summary", a line such as "s3" or "a1", "new-statement" or "new-assumption".'),
    text: z.string().max(600).describe('The whole new line. Empty removes it.'),
  })).max(20).optional().describe('Only the lines about the app that are different now. Leave it out if what the app does stays the same.'),
});
/** The part of a change that can be drawn before the rest has arrived. */
export const drawingShape = z.object(drawing);

export type Screen = z.infer<typeof screen>;
export interface Line { id: string; text: string }
/** What the app will do. The person agrees to this together with how it looks. */
export interface App { summary: string; statements: Line[]; assumptions: Line[] }
export interface Mockup {
  name: string;
  description: string;
  screens: Screen[];
  /** How things are arranged. Always shown. */
  css?: string;
  /** A special look someone asked for. A blue draft leaves it out. */
  style?: string;
}

/** One step of the conversation. A version never changes, so going back is only looking at an older one. */
export interface Version extends Mockup {
  id: string;
  /** The version it was made from. */
  from?: string;
  app: App;
  /** One picture for each screen. */
  pictures: Buffer[];
}

/** Applies a change, or says what is wrong with it. Everything it doesn't name stays exactly as it was. */
export function change(base: Mockup, { name = base.name, description, parts = [], addScreens = [], removeScreens = [], css, style }: Omit<z.infer<typeof changeShape>, 'say' | 'from' | 'lines'>): Mockup | string[] {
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
  const all = { css: joined(base.css, css), style: joined(base.style, style) };
  return { name, description, screens: [...screens.values(), ...addScreens], ...(all.css ? { css: all.css } : {}), ...(all.style ? { style: all.style } : {}) };
}

const joined = (old = '', more = '') => [old, more].filter(Boolean).join('\n');

function place(html: string, { screen, part, do: how, html: text = '' }: z.infer<typeof step>): { html: string } | { problem: string } {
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
  return { html: html.slice(0, start) + (how === 'remove' ? '' : text) + html.slice(end) };
}

export const numbered = ({ summary, statements, assumptions }: z.infer<typeof app>): App => ({
  summary, statements: statements.map((text, i) => ({ id: `s${i + 1}`, text })), assumptions: assumptions.map((text, i) => ({ id: `a${i + 1}`, text })),
});
export const plain = ({ summary, statements, assumptions }: App) => ({ summary, statements: statements.map((l) => l.text), assumptions: assumptions.map((l) => l.text) });

/** Changes single lines of what the app will do, or says what is wrong. */
export function changeLines(old: App, lines: { line: string; text: string }[]): App | string[] {
  const next: App = { summary: old.summary, statements: [...old.statements], assumptions: [...old.assumptions] };
  const problems: string[] = [];
  for (const { line, text } of lines) {
    if (line === 'summary') {
      next.summary = text;
    } else if (line === 'new-statement' || line === 'new-assumption') {
      const [list, letter] = line === 'new-statement' ? [next.statements, 's'] as const : [next.assumptions, 'a'] as const;
      list.push({ id: `${letter}${Math.max(0, ...list.map((l) => Number(l.id.slice(1)))) + 1}`, text });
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

/** Mistakes that can be found without drawing anything. */
export function mistakes({ screens, css = '', style = '' }: Pick<Mockup, 'screens' | 'css' | 'style'>): string[] {
  const ids = screens.map((s) => s.id);
  return [
    ...(screens.length ? [] : ['A mockup needs a screen.']),
    ...(screens.length > 6 ? ['A mockup has at most 6 screens.'] : []),
    ...(css.length > 20_000 || style.length > 20_000 || screens.some((s) => s.html.length > 20_000) ? ['A screen or the CSS is longer than 20,000 characters.'] : []),
    ...(new Set(ids).size < ids.length ? ['Give each screen its own id.'] : []),
  ];
}

/** Everything about one version, as the AI reads it. */
export function copy({ id, name, description, screens, css, style, app }: Version): string {
  return [
    `${id}, "${name}": ${description}`,
    ...screens.map((s) => `Screen "${s.id}", titled "${s.title}":\n${s.html}`),
    ...(css ? [`css:\n${css}`] : []), ...(style ? [`style:\n${style}`] : []),
    `The app:\n${[{ id: 'summary', text: app.summary }, ...app.statements, ...app.assumptions].map((l) => `${l.id}: ${l.text}`).join('\n')}`,
  ].join('\n\n');
}

/** What the person agreed to, in the form that a full build starts from. */
export interface Approved { plan: Plan; layout: { name: string; description: string; html: string; css: string } }

export async function approved(version: Version, look: LookName = 'plain'): Promise<Approved> {
  const html = version.screens.map((s) => `<!-- Screen "${s.id}": ${s.title.replaceAll('--', '')} -->\n${s.html}`).join('\n\n');
  return {
    plan: { decision: 'build', ...plain(version.app) },
    layout: { name: version.name, description: `${version.description} They chose the look "${LOOKS[look].name}".`, html, css: await dressed(version, look) },
  };
}
