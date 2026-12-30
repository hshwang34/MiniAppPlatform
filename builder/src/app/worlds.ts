import { readFileSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { z } from 'zod';
import type { HostTool, ToolReply } from '../agent/types.ts';
import { WIDGET, type Source } from './source.ts';

/**
 * The library a widget is drawn from. A world is a thing a widget can be, with its own material, lettering and colors,
 * described in `worlds/WORLDS.md`. Some have a finished example in `worlds/<example>/`: its code and two pictures, all
 * made by this project and tried by the widget checks (test/worlds.test.ts).
 */
export const WORLDS = join(import.meta.dirname, '../../worlds');

export interface World {
  name: string;
  suits: string;
  example?: string;
  text: string;
}

let library: World[] | undefined;
export function worlds(): World[] {
  return (library ??= readFileSync(join(WORLDS, 'WORLDS.md'), 'utf8')
    .split(/^## /m)
    .slice(1)
    .map((part) => {
      const [name = '', ...rest] = part.split('\n');
      const text = rest.join('\n').trim(),
        line = (key: string) => new RegExp(`^${key}: (.*)$`, 'm').exec(text)?.[1]?.trim();
      const example = line('Example');
      return {
        name: name.trim(),
        suits: line('For') ?? '',
        ...(example ? { example } : {}),
        text: text.replace(/^Example: .*\n/m, ''),
      };
    }));
}

const key = (name: string) =>
  name
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .replace(/^(?:an?|the) /, '');
export const sameWorld = (a: string, b: string) => key(a) === key(b);
const find = (name: string) => worlds().find((world) => sameWorld(world.name, name));

/** What the widget of an app is, in its own words: `export const world = '…'` in src/Widget.tsx. */
export function worldOf(source: Source): string | undefined {
  const [, , name] =
    /^export const world(?:: string)? = (['"`])(.{2,80}?)\1;?\s*$/m.exec(source.get(WIDGET)?.toString() ?? '') ?? [];
  return name?.trim() || undefined;
}

/** The library as a list to choose from, one line for each world. */
export const worldList = () =>
  worlds()
    .map(({ name, suits, example }) => `- ${name}${example ? ' (with an example)' : ''}. ${suits}`)
    .join('\n');

const FENCE = '```';
async function opened(world: World): Promise<ToolReply> {
  const about = `## ${world.name}\n\n${world.text}`;
  if (!world.example) return { text: about };
  const file = (name: string) => readFile(join(WORLDS, world.example!, name));
  const [code, css, small, wide] = await Promise.all([
    file('Widget.tsx'),
    file('world.css'),
    file('small.png'),
    file('wide.png'),
  ]);
  return {
    text: `${about}\n\nThe example, small and wide. Learn from it how a drawing is built and how few parts it needs. Don't copy it.\n\nsrc/Widget.tsx\n\n${FENCE}tsx\n${code}${FENCE}\n\nsrc/world.css\n\n${FENCE}css\n${css}${FENCE}`,
    images: [small, wide],
  };
}

const names = z.strictObject({
  names: z.array(z.string().min(1).max(80)).min(1).max(3).describe('One to three names from the list of worlds.'),
});
const ideas = z.strictObject({
  ideas: z
    .array(
      z.strictObject({
        world: z
          .string()
          .min(2)
          .max(80)
          .describe(
            'The thing the widget would be, such as "a departure board". From the list, or better, one of your own that only this app could have.',
          ),
        shows: z
          .string()
          .min(10)
          .max(300)
          .describe('What changes in it when something is saved, and what a press does in it, if anything.'),
      }),
    )
    .length(3)
    .describe('Three worlds that have nothing in common: not in material, lettering, color or layout.'),
  best: z.int().min(1).max(3).describe('The number of the one to draw: the one that could belong to no other app.'),
});

/** What the agent works with once its app is done. `taken` are the worlds of the person's other apps. */
export function worldTools(taken: string[], onChoice: (world: string) => void): HostTool[] {
  return [
    {
      name: 'open_worlds',
      description:
        'For the widget: opens up to three worlds of the library, with their notes, and with the code and pictures of those that have an example.',
      input: names,
      async run(input) {
        const read = names.safeParse(input);
        if (!read.success) return { isError: true, text: z.prettifyError(read.error) };
        const found = read.data.names.map((name) => ({ name, world: find(name) })),
          missing = found.filter((f) => !f.world).map((f) => f.name);
        const replies = await Promise.all([...new Set(found.flatMap((f) => f.world ?? []))].map(opened));
        if (!replies.length)
          return { isError: true, text: `There is no such world in the library. It has:\n${worldList()}` };
        return {
          text: [
            ...replies.map((r) => r.text),
            ...(missing.length ? [`Not in the library: ${missing.join(', ')}.`] : []),
          ].join('\n\n'),
          images: replies.flatMap((r) => r.images ?? []),
        };
      },
    },
    {
      name: 'choose_world',
      description:
        'For the widget: names three ideas for what it could be, and the one you will draw. Call it before you write src/Widget.tsx.',
      input: ideas,
      async run(input) {
        const read = ideas.safeParse(input);
        if (!read.success) return { isError: true, text: z.prettifyError(read.error) };
        const all = read.data.ideas.map((i) => i.world.trim()),
          chosen = all[read.data.best - 1]!;
        if (all.some((a, i) => all.slice(i + 1).some((b) => sameWorld(a, b))))
          return {
            isError: true,
            text: 'Two of the three are the same thing. Name three worlds that have nothing in common.',
          };
        const other = taken.find((t) => sameWorld(t, chosen));
        if (other)
          return {
            isError: true,
            text: `Another app of this person already is ${other}. On their home screen the two would look alike. Choose another one.`,
          };
        onChoice(chosen);
        return {
          text: `Write it into src/Widget.tsx as it is: export const world = ${JSON.stringify(chosen)};\nThen draw it. Everything in the widget comes from that world, and nothing in it is a card with an object on it.`,
        };
      },
    },
  ];
}
