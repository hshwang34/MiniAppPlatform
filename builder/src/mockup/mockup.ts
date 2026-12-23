import { z } from 'zod';
import { planShape, type Plan } from '../plan.ts';

/** One screen of a mockup. `data-go="id"` on anything in it leads to another screen. */
const screen = z.strictObject({
  id: z.string().regex(/^[a-z][a-z0-9-]{0,30}$/, 'Use small letters, digits and dashes.'),
  title: z.string().min(1).max(40),
  html: z.string().min(1).max(20_000).describe('The content of the page body, with realistic example text.'),
});
const css = z.string().max(20_000).describe('Shared by all screens.');
const name = z.string().min(1).max(40).describe('Two or three plain words, such as "Year first".');
const description = z.string().min(1).max(300).describe('What is special about it as it is now, with one honest drawback.');
const say = z.string().min(1).max(400).describe('One or two short sentences to the person.');

/** What the app will do. The person agrees to this together with how it looks. */
const app = z.strictObject({
  summary: planShape.shape.summary,
  statements: planShape.shape.statements.min(3).describe('3 to 8 things that will be true and can be checked by using the app.'),
  assumptions: planShape.shape.assumptions,
}).describe('What the whole app will do, always complete, also when only one thing changed.');

export const showShape = z.strictObject({
  say,
  mockups: z.array(z.strictObject({
    name,
    description,
    screens: z.array(screen).min(1).max(5),
    css,
  })).min(1).max(3),
  app,
});

export const changeShape = z.strictObject({
  say,
  from: z.string().describe('The version to change, such as "v2".'),
  name: name.optional().describe('Only when the old name no longer fits.'),
  description,
  edits: z.array(z.strictObject({
    in: z.string().describe('The id of a screen, or "css".'),
    old: z.string().min(1).describe('Text that is there exactly once.'),
    new: z.string(),
  })).max(40),
  addScreens: z.array(screen).max(4).optional(),
  removeScreens: z.array(z.string()).max(4).optional(),
  app,
});

export type Screen = z.infer<typeof screen>;
export type App = z.infer<typeof app>;
export interface Mockup { name: string; description: string; screens: Screen[]; css: string }

/** One step of the conversation. A version never changes, so going back is only looking at an older one. */
export interface Version extends Mockup {
  id: string;
  /** The version it was made from. */
  from?: string;
  app: App;
  /** One picture for each screen. */
  pictures: Buffer[];
}

/** Applies a change, or says what is wrong with it. */
export function change(base: Mockup, { name = base.name, description, edits, addScreens = [], removeScreens = [] }: Omit<z.infer<typeof changeShape>, 'say' | 'from' | 'app'>): Mockup | string[] {
  const parts = new Map(base.screens.map((s) => [s.id, s.html]));
  const problems: string[] = [];
  let style = base.css;
  for (const [i, edit] of edits.entries()) {
    const text = edit.in === 'css' ? style : parts.get(edit.in);
    const found = text === undefined ? -1 : text.split(edit.old).length - 1;
    if (found !== 1) {
      problems.push(`Edit ${i + 1}: ${found < 0 ? `there is no screen "${edit.in}"` : `the old text is in "${edit.in}" ${found} times. It must be there exactly once`}.`);
      continue;
    }
    // A function, because "$&" in the new text would otherwise mean something.
    const next = text!.replace(edit.old, () => edit.new);
    if (edit.in === 'css') style = next;
    else parts.set(edit.in, next);
  }
  for (const id of removeScreens) if (!parts.has(id)) problems.push(`There is no screen "${id}" to remove.`);
  if (problems.length) return problems;
  const screens = [...base.screens.filter((s) => !removeScreens.includes(s.id)).map((s) => ({ ...s, html: parts.get(s.id)! })), ...addScreens];
  return { name, description, screens, css: style };
}

/** Mistakes that can be found without drawing anything. */
export function mistakes({ screens, css }: Mockup): string[] {
  const ids = screens.map((s) => s.id);
  return [
    ...(screens.length ? [] : ['A mockup needs a screen.']),
    ...(screens.length > 6 ? ['A mockup has at most 6 screens.'] : []),
    ...(css.length > 20_000 || screens.some((s) => s.html.length > 20_000) ? ['A screen or the CSS is longer than 20,000 characters.'] : []),
    ...(new Set(ids).size < ids.length || ids.includes('css') ? ['Give each screen its own id. "css" can\'t be one.'] : []),
  ];
}

/** What the person agreed to, in the form that a full build starts from. */
export interface Approved { plan: Plan; layout: { name: string; description: string; html: string; css: string } }

export function approved({ name, description, screens, css, app }: Version): Approved {
  const html = screens.map((s) => `<!-- Screen "${s.id}": ${s.title.replaceAll('--', '')} -->\n${s.html}`).join('\n\n');
  return { plan: { decision: 'build', ...app }, layout: { name, description, html, css } };
}
