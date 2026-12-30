import type { AgentMessage } from '@earendil-works/pi-agent-core';
import { z } from 'zod';
import type { Similar } from '../playground/playground.ts';
import type { App, Direction, Version } from './mockup.ts';
import type { Brief } from './shapes.ts';

// A conversation as it is kept between two rounds, or between two starts of the computer.

export interface Talk {
  who: 'person' | 'you';
  text: string;
  /** The question this answers. */
  to?: string;
  /** The version in front of them, if there was one. */
  at?: string;
  /** The versions that this led to. */
  made?: string[];
  photos?: string[];
  /** Only the press of a button, which asks for nothing. */
  ready?: boolean;
  /** Led to something that was refused, so it is not passed on to a build. */
  left?: boolean;
}
/** What the search for similar apps brought. It runs once for each new app. */
export interface Looked {
  found: Similar[];
  failed?: true;
  offered?: true;
}

/** A draft the person agreed to, how much had been said by then, and its lines at that moment. */
export interface Submit {
  from: string;
  said: number;
  app?: App;
}
/** The finished app: its number, the version it was made from, and how much had been said by then. */
export interface Built {
  number: number;
  from: string;
  said: number;
  app?: App;
}

/** What was said in a round that failed. */
export interface Waiting {
  text: string;
  photos: Buffer[];
  names?: string[];
}

/**
 * What was made in a round that broke off, and nobody has seen. The next round goes on from it, so nothing whole is
 * ever written twice.
 */
export interface Checkpoint {
  drawing?: Version;
  plan?: App;
  ideas?: Direction[];
  wrong: string[];
  facts: Brief;
}

export interface Saved {
  format: 4;
  model: string;
  messages: AgentMessage[];
  versions: (Omit<Version, 'pictures'> & { pictures: string[] })[];
  current?: string;
  brief: Brief;
  /** Questions before the first draft. */
  questions: number;
  built?: Built;
  /** How much had been said when the person started a build that isn't finished. */
  submitted?: number;
  submittedApp?: App;
  /** The same for every draft they agreed to since the last build, because an earlier one can still be approved. */
  submits?: Submit[];
  asked?: string;
  /** Everything said so far, in short. */
  talk: Talk[];
  known: string[];
  looked?: Looked;
  /** The ideas they can choose from, until there is a draft. */
  offered?: Direction[];
  /** Changes since the AI last read a whole version. */
  changes: number;
  waiting: { text: string; photos: string[]; names?: string[] }[];
  /** Without pictures, because the drawing is drawn again. */
  checkpoint?: Checkpoint;
  spentUsd: number;
}

const count = z.number().int().nonnegative();
/** What a saved conversation needs to go on. The rest is only read back. */
const savedShape = z.looseObject({
  model: z.string(),
  messages: z.array(z.looseObject({ role: z.string() })),
  current: z.string().optional(),
  brief: z.record(z.string(), z.looseObject({ text: z.string() })),
  versions: z.array(
    z.looseObject({
      id: z.string(),
      name: z.string(),
      description: z.string(),
      look: z.looseObject({ theme: z.string() }),
      pictures: z.array(z.string()),
      screens: z.array(z.looseObject({ id: z.string(), html: z.string() })),
      app: z.looseObject({ statements: z.array(z.unknown()), assumptions: z.array(z.unknown()) }).optional(),
    }),
  ),
  checkpoint: z
    .looseObject({
      wrong: z.array(z.string()),
      facts: z.looseObject({}),
      drawing: z
        .looseObject({ id: z.string(), screens: z.array(z.looseObject({ id: z.string(), html: z.string() })) })
        .optional(),
    })
    .optional(),
  questions: count,
  changes: count,
  spentUsd: z.number().nonnegative(),
  known: z.array(z.string()),
  submitted: count.optional(),
  submits: z
    .array(
      z.looseObject({
        from: z.string(),
        said: count,
        app: z.looseObject({ statements: z.array(z.unknown()) }).optional(),
      }),
    )
    .optional(),
  looked: z.looseObject({ found: z.array(z.looseObject({ id: z.string() })) }).optional(),
  offered: z.array(z.looseObject({ name: z.string(), html: z.string(), idea: z.string() })).optional(),
  talk: z.array(z.looseObject({ who: z.enum(['person', 'you']), text: z.string() })),
  waiting: z.array(z.looseObject({ text: z.string(), photos: z.array(z.string()) })),
});
export function opened(saved: string): Saved {
  let old: unknown;
  try {
    old = JSON.parse(saved);
  } catch {
    /* It is told below. */
  }
  if (old && typeof old === 'object' && 'format' in old && old.format !== 4)
    throw new Error('This conversation was saved by another version of the builder.');
  if (!savedShape.safeParse(old).success) throw new Error('This saved conversation is damaged.');
  return old as Saved;
}

/** Pictures are bytes here and text in what is saved. The sharp ones are made again when they are needed. */
export const packed = {
  versions: (versions: Version[]): Saved['versions'] =>
    versions.map(({ sharp: _, ...v }) => ({ ...v, pictures: v.pictures.map((p) => p.toString('base64')) })),
  waiting: (waiting: Waiting[]): Saved['waiting'] =>
    waiting.map((w) => ({ ...w, photos: w.photos.map((p) => p.toString('base64')) })),
};
export const unpacked = {
  versions: (versions: Saved['versions']): Version[] =>
    versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => Buffer.from(p, 'base64')) })),
  waiting: (waiting: Saved['waiting']): Waiting[] =>
    waiting.map((w) => ({ ...w, photos: w.photos.map((p) => Buffer.from(p, 'base64')) })),
  /** Saved before more than one was kept. */
  submits: (old: Saved): Submit[] =>
    old.submits ??
    (old.submitted !== undefined && old.current
      ? [{ from: old.current, said: old.submitted, ...(old.submittedApp ? { app: old.submittedApp } : {}) }]
      : []),
};
