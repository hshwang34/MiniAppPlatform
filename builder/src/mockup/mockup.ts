import { z } from 'zod';
import type { Uses } from '../app/catalog.ts';
import type { Plan } from '../app/plan.ts';
import type { Part } from '../browser/pictures.ts';
import { shortened } from './fit.ts';
import { drawn, type Limits } from './house.ts';
import { guessed, listing, makeshift, plain } from './lines.ts';
import { COLORS, dressed, lookOf, THEMES, type ColorName, type Look, type ThemeName } from './looks.ts';
import { ABOUT, screen, type About, type Brief, type directionsShape } from './shapes.ts';
import { tidyCss, tidyHtml } from './tidy.ts';

/** An idea for the app, small enough to choose from. Nothing in it can be tapped, and it is no draft yet. */
export interface Direction {
  name: string;
  look: Look;
  html: string;
  css?: string;
  idea: string;
}

export type Screen = z.infer<typeof screen>;
export interface Line {
  id: string;
  text: string;
}
/** What the app will do. The person agrees to this together with how it looks. */
export interface App {
  summary: string;
  statements: Line[];
  assumptions: Line[];
  uses?: Uses | undefined;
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

const whole = z.looseObject({ id: z.string().min(1), html: z.string().min(1) });
/** What can be kept of a drawing whose form is wrong, or that broke off. `cut` leaves out the last screen, which was still being written. */
export function rescued(input: unknown, cut = false): Mockup | undefined {
  if (!input || typeof input !== 'object') return undefined;
  const m = input as Record<string, unknown>,
    text = (field: string) => (typeof m[field] === 'string' && m[field].trim() ? m[field].trim() : undefined);
  const list = Array.isArray(m.screens)
    ? cut && Object.keys(m).at(-1) === 'screens'
      ? m.screens.slice(0, -1)
      : m.screens
    : [];
  const read = list.flatMap((s) => {
    const one = whole.safeParse(s);
    return one.success ? [one.data] : [];
  });
  if (!read.length) return undefined;
  const plainId = (id: string) =>
    screen.shape.id.safeParse(id).success ? id : `s-${id.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`.slice(0, 31);
  const html = (from: string) =>
    from.replace(
      /(\bdata-go\s*=\s*)(["'])(.*?)\2/g,
      (_, start: string, quote: string, id: string) => start + quote + plainId(id) + quote,
    );
  const theme = z.enum(Object.keys(THEMES) as [ThemeName, ...ThemeName[]]).safeParse(m.theme),
    color = z.enum(Object.keys(COLORS) as [ColorName, ...ColorName[]]).safeParse(m.color);
  const idea = text('design');
  return {
    name: shortened(text('name') ?? 'Draft', 40),
    description: shortened(text('description') ?? idea ?? 'A draft.', 300),
    ...(idea ? { design: shortened(idea, 500) } : {}),
    ...(text('css') ? { css: text('css')! } : {}),
    look: lookOf(theme.data, color.data),
    screens: read.map((s) => ({
      id: plainId(s.id),
      title: shortened(typeof s.title === 'string' && s.title.trim() ? s.title.trim() : s.id, 40),
      html: html(s.html),
    })),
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

/** For a build. A version that was drawn in a conversation always has `seen`; one that is written by hand is only tidied. */
export async function approved(version: Version, brief: Brief): Promise<Approved> {
  const html = version.screens
    .map(
      (s, i) =>
        `<!-- Screen "${s.id}": ${s.title.replaceAll('--', '')} -->\n${version.seen?.[i] ?? drawn(tidyHtml(s.html))}`,
    )
    .join('\n\n');
  const list = version.app ?? makeshift(version, brief),
    app = plain(list);
  const notes = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  return {
    plan: { decision: 'build', ...app, assumptions: guessed(list, brief) },
    layout: {
      name: version.name,
      html,
      css: '',
      description: [
        version.description,
        notes.length > 0 &&
          `What the designer learned about it: ${notes.map(([about, b]) => `${ABOUT[about]}: ${b.text}${b.guess ? ' (a guess)' : ''}`).join(' | ')}.`,
        '`data-go="id"` on a part leads to the screen with that id. `data-draw` marks an instrument: its picture shows example values, and the app must draw it from its own data. Neither does anything by itself.',
        'All of its CSS is in src/design.css already. It is a sketch: keep its idea, colors, screens and words, and improve how well it is made.',
      ]
        .filter(Boolean)
        .join(' '),
    },
    design: await dressed(version, version.look, true),
  };
}

/** Mends what can only be meant in one way. A screen that was fine stays the same one. */
export function tidied<M extends Pick<Mockup, 'screens' | 'css' | 'look'>>(m: M, limits: Limits): M {
  const titles = new Map(m.screens.map((s) => [s.id, s.title]));
  const taps = new Set(
    m.screens.flatMap((s) =>
      [...s.html.matchAll(/<button\b[^>]*\bclass="([^"]*)"/g)].flatMap((b) => b[1]!.split(/\s+/)),
    ),
  );
  const css = m.css && tidyCss(m.css, m.look.theme === 'own', limits, taps);
  const screens = m.screens.map((s) => {
    const html = tidyHtml(s.html, titles);
    return html === s.html ? s : { ...s, html };
  });
  return { ...m, screens, ...(css === undefined ? {} : { css }) };
}

/** An idea as the AI wrote it, with a look that exists. */
export const directionOf = ({
  theme,
  color,
  name,
  html,
  css,
  idea,
}: z.infer<typeof directionsShape>['directions'][number]): Direction => ({
  name,
  look: lookOf(theme, color),
  html,
  css,
  idea,
});
