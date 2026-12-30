import type { z } from 'zod';
import { change } from './change.ts';
import type { Limits } from './house.ts';
import { isLook, lookOf, THEMES, type ColorName, type ThemeName } from './looks.ts';
import { mistakes } from './mistakes.ts';
import { directionOf, tidied, type Direction, type Mockup, type Version } from './mockup.ts';
import { directionsShape, drawingShape } from './shapes.ts';

/** A mockup that is still being written: only what is whole so far. It may still change, and it is not a version yet. */
export type Preview = Pick<Mockup, 'name' | 'look' | 'screens' | 'css'> & { id: string; say: string };

/** Directions that are whole already, while the others are still being written. */
export interface Offering {
  say: string;
  directions: Direction[];
}

/** Who is told about an answer while it is still being written. */
export interface Eyes {
  onSay?: ((words: string) => void) | undefined;
  onShow?: ((preview: Preview) => void) | undefined;
  onOffer?: ((offering: Offering) => void) | undefined;
}

/** What the chat knows at this moment. */
export interface Now {
  /** New drawings will be refused, so they must not see any of them. */
  hidden: boolean;
  /** The number of the next version. */
  next: number;
  /** Ideas that were sent before, and are offered together with the new ones. */
  ideas: Direction[];
  limits: Limits;
  /** The draft that a change starts from. */
  base: (from: unknown, drawing: z.infer<typeof drawingShape>) => Version | undefined;
}

const DRAWING: string[] = Object.keys(drawingShape.shape);

/** What the person sees of an answer before it is whole. It can hold anything, so only what would be accepted is shown. */
export class Glimpse {
  private readonly eyes: Eyes;
  /** What was shown last, so that nothing is told twice. */
  private readonly shown = new Map<string, string>();

  constructor(eyes: Eyes) {
    this.eyes = eyes;
  }

  /**
   * Shows what is whole so far. A field is whole once the next one has begun, so the last one never counts. `ended`: this
   * is the whole answer.
   */
  look(tool: string, args: Record<string, unknown>, ended: boolean, now: Now) {
    const last = ended ? undefined : Object.keys(args).at(-1);
    const say = typeof args.say === 'string' && last !== 'say' ? args.say : undefined;
    if (say === undefined) return;
    // The words are there seconds before the drawing.
    if (this.shown.get('say') !== say) {
      this.shown.set('say', say);
      this.eyes.onSay?.(say);
    }
    // It will be refused, so they must not see any of it.
    if ((tool === 'offer_directions' || tool === 'show_mockups') && now.hidden) return;
    if (tool === 'offer_directions' && Array.isArray(args.directions)) {
      // The last one is still being written, unless the field after it has begun.
      const all = args.directions.slice(0, ended || last !== 'directions' ? undefined : -1);
      const read = directionsShape.shape.directions.element.array().safeParse(all);
      if (!read.success || !read.data.length || this.shown.get('directions') === String(all.length)) return;
      this.shown.set('directions', String(all.length));
      const names = new Set(read.data.map((d) => d.name.toLowerCase()));
      this.eyes.onOffer?.({
        say,
        directions: [...now.ideas.filter((d) => !names.has(d.name.toLowerCase())), ...read.data.map(directionOf)],
      });
    } else if (tool === 'show_mockups' && Array.isArray(args.mockups)) {
      this.mockups(say, args.mockups as (Partial<Mockup> | undefined)[], last !== 'mockups', now);
    } else if (tool === 'change_mockup' && DRAWING.some((field) => field in args) && !DRAWING.includes(last ?? '')) {
      const read = drawingShape.safeParse(args);
      const base = read.success ? now.base(args.from, read.data) : undefined;
      const changed = base && read.success ? change(base, { ...read.data, description: base.description }) : [];
      // Later fields may still bring the first real difference.
      const drawn = (m: Mockup) => JSON.stringify([m.screens, m.css, m.look]);
      if (!Array.isArray(changed) && drawn(changed) !== drawn(base!))
        this.show(now, { id: `v${now.next}`, say, ...changed });
    }
  }

  private mockups(say: string, mockups: (Partial<Mockup> | undefined)[], more: boolean, now: Now) {
    for (const [i, m] of mockups.entries()) {
      if (!m || typeof m.name !== 'string' || !Array.isArray(m.screens) || (m.css && typeof m.css !== 'string'))
        continue;
      const { theme, color } = m as { theme?: unknown; color?: unknown };
      const written = more || i < mockups.length - 1;
      const fields = Object.keys(m);
      // A name that is still being written is no theme yet, or the wrong one.
      const after = (field: string) => written || fields.indexOf(field) < fields.length - 1;
      // Without its style sheet, a design of its own looks like nothing.
      if (theme === undefined && !(m.css && after('css'))) continue;
      if (theme !== undefined && (!written || typeof theme !== 'string' || !Object.hasOwn(THEMES, theme))) continue;
      const look = lookOf(theme as ThemeName | undefined, color as ColorName | undefined);
      if (theme !== undefined && !isLook(look)) continue;
      this.show(now, {
        id: `v${now.next + i}`,
        say,
        name: m.name,
        look,
        screens: after('screens') ? m.screens : m.screens.slice(0, -1),
        ...(m.css && after('css') ? { css: m.css } : {}),
      });
    }
  }

  private show(now: Now, { id, say, name, look, screens: written, css: rules }: Preview) {
    if (
      !written.length ||
      !written.every((s) => typeof s?.id === 'string' && typeof s.title === 'string' && typeof s.html === 'string')
    )
      return;
    const { screens, css } = tidied({ screens: written, css: rules, look }, now.limits);
    if (mistakes({ screens, css, look }).length) return;
    const preview: Preview = { id, say, name, look, screens, ...(css ? { css } : {}) };
    const whole = JSON.stringify(preview);
    if (this.shown.get(id) === whole) return;
    this.shown.set(id, whole);
    this.eyes.onShow?.(preview);
  }
}
