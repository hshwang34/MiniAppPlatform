import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

interface Colors { board: string; sheet: string; ink: string; inkSoft: string; line: string; control: string; accent: string; onAccent: string }
interface Look { name: string; corner: number; light: Colors; dark: Colors }

/** Finished looks to choose from. Trying one on only changes these values, so it is instant and needs no AI. */
export const LOOKS = {
  plain: {
    name: 'Plain', corner: 16,
    light: { board: '#DCE0E2', sheet: '#F7F8F8', ink: '#14181A', inkSoft: '#495156', line: '#B9C1C5', control: '#6E797E', accent: '#14181A', onAccent: '#F7F8F8' },
    dark: { board: '#171B1D', sheet: '#24292C', ink: '#F1F4F5', inkSoft: '#B1BABF', line: '#434C51', control: '#7F8B91', accent: '#F1F4F5', onAccent: '#171B1D' },
  },
  market: {
    name: 'Market', corner: 14,
    light: { board: '#F4F1E8', sheet: '#FFFDF7', ink: '#20302A', inkSoft: '#56625B', line: '#DCD8CA', control: '#7A8279', accent: '#1F6B4A', onAccent: '#FFFFFF' },
    dark: { board: '#141C18', sheet: '#202B25', ink: '#EEF3EC', inkSoft: '#B2BFB5', line: '#3A4840', control: '#7D8C82', accent: '#86D3AC', onAccent: '#0E2418' },
  },
  citrus: {
    name: 'Citrus', corner: 28,
    light: { board: '#FBE7A1', sheet: '#FFFBEC', ink: '#33260A', inkSoft: '#61501F', line: '#E3CB7C', control: '#8A7328', accent: '#A8330A', onAccent: '#FFFFFF' },
    dark: { board: '#211A08', sheet: '#332912', ink: '#FFF4D2', inkSoft: '#D6C48E', line: '#5A4A20', control: '#A08B4B', accent: '#FFB07C', onAccent: '#3A1502' },
  },
  plum: {
    name: 'Plum', corner: 8,
    light: { board: '#E9E4F4', sheet: '#FBF9FF', ink: '#251C3D', inkSoft: '#564C73', line: '#CDC4E2', control: '#7B70A0', accent: '#6A2C86', onAccent: '#FFFFFF' },
    dark: { board: '#1D1A2B', sheet: '#2A2640', ink: '#F3F0FF', inkSoft: '#BDB6D8', line: '#443E61', control: '#8C83B3', accent: '#BDEB74', onAccent: '#1B2408' },
  },
} satisfies Record<string, Look>;
export type LookName = keyof typeof LOOKS;
export const isLook = (name: string): name is LookName => Object.hasOwn(LOOKS, name);

const values = (c: Colors) => `--board:${c.board};--sheet:${c.sheet};--ink:${c.ink};--ink-soft:${c.inkSoft};--line:${c.line};--control:${c.control};--accent:${c.accent};--on-accent:${c.onAccent}`;

/** All the CSS that goes on top of `theme.css`: a blue draft, or one of the looks. */
export async function dressed({ css = '', style = '' }: { css?: string; style?: string }, look: LookName | undefined): Promise<string> {
  const parts = await readFile(join(import.meta.dirname, 'parts.css'), 'utf8');
  if (!look) return `${parts}${await readFile(join(import.meta.dirname, 'draft.css'), 'utf8')}${css}`;
  const { corner, light, dark } = LOOKS[look];
  return `${parts}:root{${values(light)};--corner:${corner}px;--corner-card:${corner + 4}px}\n@media (prefers-color-scheme:dark){:root{${values(dark)}}}\n${css}\n${style}`;
}
