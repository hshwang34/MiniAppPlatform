import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { formatHex, toGamut } from 'culori';
import { KIT_FOLDER } from '../browser/pictures.ts';
import { instructions } from '../app/kit.ts';
import { GLYPH_NAMES, house, houseCss, ICON_NAMES } from './house.ts';

/** Lightness from 0 to 1, how strong the color is, and how far its hue is from the chosen one. */
type Tone = readonly [light: number, strong: number, turn?: number];
interface Mode {
  board: Tone;
  sheet: Tone;
  ink: Tone;
  soft: Tone;
  line: Tone;
  control: Tone;
  accent: Tone;
  onAccent: Tone;
  /** Buttons that are only text. The accent, unless that can't be read on the board. */
  link?: Tone;
  /** The other end of a board that is not one flat color. */
  glow?: Tone;
  /** Six kinds of things that must look different, such as moods. */
  six: Tone;
}
interface Theme {
  name: string;
  /** How it feels and what it suits. The AI and the person both read this. */
  feels: string;
  suits: string;
  /** The color it has when nobody chooses one. */
  color: ColorName;
  corner: number;
  /** `font-<name>.css` in the kit. Without one, it uses the platform's own font. */
  font?: string;
  text?: string;
  light: Mode;
  dark: Mode;
  /** What gives it character. Only for the ready-made parts, so every mockup can wear every theme. */
  css: string;
}

/** Hues. Every theme can have every color, and keeps its own lightness, so it stays readable. */
export const COLORS = {
  gray: undefined,
  red: 27,
  orange: 52,
  yellow: 92,
  green: 150,
  teal: 195,
  blue: 255,
  violet: 295,
  pink: 350,
} as const;
export type ColorName = keyof typeof COLORS;

/** Ready-made designs to start from. Trying one on needs no AI, so it is instant and free. */
export const THEMES = {
  plain: {
    name: 'Plain',
    feels: 'Calm and neutral, like the phone itself.',
    suits: 'tools that should not draw attention to themselves',
    color: 'gray',
    corner: 16,
    light: {
      board: [0.905, 0.006],
      sheet: [0.978, 0.003],
      ink: [0.2, 0.012],
      soft: [0.43, 0.02],
      line: [0.8, 0.012],
      control: [0.57, 0.02],
      accent: [0.36, 0.16],
      onAccent: [0.98, 0],
      six: [0.86, 0.075],
    },
    dark: {
      board: [0.21, 0.008],
      sheet: [0.275, 0.009],
      ink: [0.965, 0.004],
      soft: [0.79, 0.012],
      line: [0.42, 0.014],
      control: [0.63, 0.018],
      accent: [0.86, 0.11],
      onAccent: [0.2, 0.02],
      six: [0.43, 0.075],
    },
    css: '',
  },
  signal: {
    name: 'Signal',
    feels: 'Black and white, dotted numbers, and one color for the thing that needs you now.',
    suits: 'counters, timers, trackers and anything read at a glance',
    color: 'red',
    corner: 28,
    font: 'dots',
    light: {
      board: [1, 0],
      sheet: [0.955, 0],
      ink: [0.17, 0],
      soft: [0.45, 0],
      line: [0.88, 0],
      control: [0.58, 0],
      accent: [0.17, 0],
      onAccent: [1, 0],
      link: [0.17, 0],
      six: [0.86, 0.07],
    },
    dark: {
      board: [0, 0],
      sheet: [0.2, 0],
      ink: [0.97, 0],
      soft: [0.74, 0],
      line: [0.32, 0],
      control: [0.6, 0],
      accent: [0.97, 0],
      onAccent: [0.15, 0],
      link: [0.97, 0],
      six: [0.42, 0.08],
    },
    css: `h1{font-size:22px;font-weight:500}
:root{--big:64px}.big{font-family:Doto,var(--text-font);font-weight:900;line-height:1.05;letter-spacing:-.03em}
.card{border:0;padding:20px}
.soft{font-size:14px}
.square{border-radius:50%}`,
  },
  frost: {
    name: 'Frost',
    feels: 'Light, layered and airy, like looking through frosted glass.',
    suits: 'calm things: weather, sleep, breathing, a look at the day',
    color: 'blue',
    corner: 22,
    light: {
      board: [0.93, 0.045],
      glow: [0.88, 0.085, 45],
      sheet: [0.985, 0.012],
      ink: [0.22, 0.04],
      soft: [0.41, 0.05],
      line: [0.86, 0.03],
      control: [0.53, 0.06],
      accent: [0.38, 0.13],
      onAccent: [0.99, 0],
      link: [0.36, 0.13],
      six: [0.87, 0.08],
    },
    dark: {
      board: [0.22, 0.05],
      glow: [0.31, 0.09, 45],
      sheet: [0.3, 0.045],
      ink: [0.98, 0.01],
      soft: [0.84, 0.03],
      line: [0.45, 0.05],
      control: [0.7, 0.05],
      accent: [0.92, 0.05],
      onAccent: [0.22, 0.05],
      link: [0.93, 0.05],
      six: [0.44, 0.09],
    },
    css: `body{min-height:100vh;background:linear-gradient(165deg,var(--board) 20%,var(--glow)) fixed}
h1{font-size:34px;font-weight:500;letter-spacing:-.03em}
:root{--big:52px}.big{font-weight:400;letter-spacing:-.04em;line-height:1}
.card,button:not(.main,.quiet,.back,.square){border:1px solid color-mix(in srgb,var(--sheet),transparent 30%);background:color-mix(in srgb,var(--sheet),transparent 42%)}
.card{padding:20px}
.card button:not(.main,.quiet,.back,.square){background:var(--sheet)}
.bar{background:none}.bar::before{content:none}`,
  },
  notebook: {
    name: 'Notebook',
    feels: 'Personal and unhurried, like ink on ruled paper.',
    suits: 'diaries, reading, letters, recipes and memories',
    color: 'blue',
    corner: 3,
    font: 'serif',
    text: 'Newsreader',
    light: {
      board: [0.985, 0.006],
      sheet: [0.985, 0.006],
      ink: [0.24, 0.05],
      soft: [0.45, 0.05],
      line: [0.87, 0.045],
      control: [0.56, 0.07],
      accent: [0.42, 0.15],
      onAccent: [0.99, 0],
      six: [0.88, 0.07],
    },
    dark: {
      board: [0.225, 0.022],
      sheet: [0.225, 0.022],
      ink: [0.95, 0.015],
      soft: [0.77, 0.03],
      line: [0.36, 0.035],
      control: [0.62, 0.05],
      accent: [0.84, 0.09],
      onAccent: [0.2, 0.03],
      six: [0.42, 0.075],
    },
    css: `body{min-height:100vh;font-size:19px;padding-left:44px}
body::after{position:fixed;z-index:1;inset:0 auto 0 29px;width:1px;background:var(--accent);content:"";pointer-events:none}
.bar{padding-left:44px}
h1{font-size:38px;font-weight:400;letter-spacing:-.02em;line-height:1.05}
:root{--big:46px}.big{font-weight:400;letter-spacing:-.02em}
.soft{font-size:17px;font-style:italic}
.card{padding:16px 0;border-width:0 0 1px;border-radius:0;background:none}
input:not([type=checkbox],[type=radio],[type=range]),textarea{border-width:0 0 1.5px;border-radius:0;padding-left:0;background:none}`,
  },
  poster: {
    name: 'Poster',
    feels: 'Loud, confident and flat, like a poster on a wall.',
    suits: 'countdowns, sport, events, challenges and one big number',
    color: 'orange',
    corner: 0,
    light: {
      board: [0.79, 0.17],
      sheet: [0.79, 0.17],
      ink: [0.17, 0.03],
      soft: [0.28, 0.05],
      line: [0.17, 0.03],
      control: [0.3, 0.05],
      accent: [0.17, 0.03],
      onAccent: [0.93, 0.06],
      link: [0.17, 0.03],
      six: [0.92, 0.05],
    },
    dark: {
      board: [0.18, 0.03],
      sheet: [0.18, 0.03],
      ink: [0.83, 0.16],
      soft: [0.76, 0.09],
      line: [0.83, 0.16],
      control: [0.7, 0.12],
      accent: [0.83, 0.16],
      onAccent: [0.17, 0.03],
      link: [0.83, 0.16],
      six: [0.36, 0.07],
    },
    css: `h1{font-size:60px;font-weight:700;font-stretch:75%;line-height:.88;letter-spacing:-.03em}
h2{font-size:30px;font-weight:700;font-stretch:75%;line-height:1}
:root{--big:104px}.big{font-weight:700;font-stretch:75%;line-height:1;letter-spacing:-.05em}
.card{padding:14px 0 18px;border-width:4px 0 0;background:none}
button{border-width:2px;font-weight:700}.main{min-height:68px;font-size:22px}
.tiles{gap:4px}`,
  },
  soft: {
    name: 'Soft',
    feels: 'Round, warm and friendly, with nothing sharp in it.',
    suits: 'pets, plants, children, habits and being kind to yourself',
    color: 'pink',
    corner: 28,
    font: 'round',
    text: 'Nunito',
    light: {
      board: [0.94, 0.045],
      sheet: [0.995, 0.006],
      ink: [0.27, 0.06],
      soft: [0.45, 0.07],
      line: [0.89, 0.045],
      control: [0.59, 0.1],
      accent: [0.49, 0.16],
      onAccent: [1, 0],
      link: [0.44, 0.15],
      six: [0.88, 0.085],
    },
    dark: {
      board: [0.23, 0.035],
      sheet: [0.3, 0.045],
      ink: [0.96, 0.015],
      soft: [0.81, 0.045],
      line: [0.4, 0.05],
      control: [0.68, 0.07],
      accent: [0.82, 0.12],
      onAccent: [0.22, 0.05],
      six: [0.46, 0.09],
    },
    css: `h1{font-size:32px;font-weight:900;letter-spacing:-.02em}
h2,.big,.main{font-weight:800}
:root{--big:44px}.big{line-height:1.05}
button{border-color:transparent;font-weight:700}
.main{min-height:62px;font-size:19px}
.card{padding:20px;border:0}
.card button:not(.main,.quiet,.back,.square){background:var(--board)}
.square{border-radius:42%}`,
  },
  arcade: {
    name: 'Arcade',
    feels: 'Playful and blocky, like a handheld game.',
    suits: 'games, points, streaks, collections and jokes',
    color: 'violet',
    corner: 0,
    font: 'pixel',
    light: {
      board: [0.86, 0.085],
      sheet: [0.985, 0.01],
      ink: [0.21, 0.07],
      soft: [0.38, 0.09],
      line: [0.21, 0.07],
      control: [0.21, 0.07],
      accent: [0.46, 0.19],
      onAccent: [1, 0],
      link: [0.35, 0.14],
      six: [0.84, 0.12],
    },
    dark: {
      board: [0.21, 0.065],
      sheet: [0.29, 0.08],
      ink: [0.96, 0.03],
      soft: [0.84, 0.06],
      line: [0.88, 0.07],
      control: [0.88, 0.07],
      accent: [0.87, 0.15],
      onAccent: [0.19, 0.06],
      six: [0.46, 0.12],
    },
    css: `h1,h2,.big,button{font-family:'Pixelify Sans',var(--text-font);font-weight:600}
h1{font-size:36px;line-height:1}:root{--big:60px}.big{line-height:.95}
button{font-size:19px}h1,h2,.big,button{font-variant-ligatures:none}
button:not(.quiet,.back,.list>*),.card{border:3px solid var(--line);box-shadow:4px 4px 0 var(--line)}
button:not(.quiet,.back):active{box-shadow:none;translate:4px 4px}
.card{margin-bottom:18px}
.square{box-shadow:none!important}`,
  },
  receipt: {
    name: 'Receipt',
    feels: 'Dry, exact and a little funny, like a till receipt.',
    suits: 'money, lists, trips, counting and keeping score between people',
    color: 'gray',
    corner: 0,
    font: 'mono',
    text: 'JetBrains Mono',
    light: {
      board: [0.84, 0.035],
      sheet: [0.985, 0.004],
      ink: [0.2, 0.015],
      soft: [0.42, 0.03],
      line: [0.62, 0.03],
      control: [0.5, 0.03],
      accent: [0.2, 0.03],
      onAccent: [0.98, 0],
      link: [0.2, 0.03],
      six: [0.87, 0.07],
    },
    dark: {
      board: [0.17, 0.02],
      sheet: [0.27, 0.015],
      ink: [0.95, 0.008],
      soft: [0.79, 0.02],
      line: [0.52, 0.03],
      control: [0.66, 0.03],
      accent: [0.93, 0.02],
      onAccent: [0.2, 0.02],
      six: [0.43, 0.075],
    },
    css: `body{font-size:15px}
h1{font-size:24px;font-weight:700;letter-spacing:-.04em}
h2{font-size:17px}.soft{font-size:14px}
:root{--big:42px}.big{font-weight:700;letter-spacing:-.07em}
.card{padding:18px 18px 28px;border:0;--teeth:conic-gradient(from -45deg at bottom,#0000,#000 1deg 89deg,#0000 90deg) 50%/14px 100%;mask:var(--teeth)}
.list>*,.card>.row+.row{border-bottom:0;border-top:1.5px dashed var(--line)}.list>:first-child{border-top:0}
.card>.row{padding:8px 0}`,
  },
} satisfies Record<string, Theme>;
export type ThemeName = keyof typeof THEMES;
/** `own` is a design made for one app. Its colors, letters and shapes are all in its own CSS. */
export interface Look {
  theme: ThemeName | 'own';
  color: ColorName;
}
export const OWN: Look = { theme: 'own', color: 'gray' };

/** The letters a design can use, by their file in the kit. The phone has these and no others. */
export const LETTERS = {
  sans: 'Geist',
  label: 'Geist Mono',
  title: 'IBM Plex Serif',
  dots: 'Doto',
  mono: 'JetBrains Mono',
  pixel: 'Pixelify Sans',
  round: 'Nunito',
  serif: 'Newsreader',
} as const;

/** The letters of every app with a design of its own. They stay the same from app to app; size and weight are free. */
export const OWN_LETTERS = [LETTERS.sans, LETTERS.label, LETTERS.title, LETTERS.dots];

/** The designer's instructions. */
export async function designerRules(): Promise<string> {
  const [text, { rules }] = await Promise.all([instructions('MOCKUP.md'), house()]);
  return text
    .replace('{{house}}', () => rules.replace(/^### Rules\n+/, '').trim())
    .replace('{{icons}}', ICON_NAMES.join(', '))
    .replace('{{glyphs}}', GLYPH_NAMES.join(', '));
}

/** One of the ready-made designs. */
export const isLook = (look: { theme: string; color: string }): look is { theme: ThemeName; color: ColorName } =>
  Object.hasOwn(THEMES, look.theme) && Object.hasOwn(COLORS, look.color);
export const lookOf = (theme?: ThemeName, color?: ColorName): Look =>
  theme ? { theme, color: color ?? THEMES[theme].color } : OWN;

/** All colors of a look, by the names that `theme.css` uses. */
export function paint(
  { theme, color }: { theme: ThemeName; color: ColorName },
  mode: 'light' | 'dark',
): Record<string, string> {
  const { six, soft, onAccent, link, glow, ...m }: Mode = THEMES[theme][mode];
  const hue: number | undefined = COLORS[color];
  const strongest = toGamut('rgb', 'oklch');
  const tone = ([l, c, turn = 0]: Tone, h = hue) =>
    formatHex(strongest({ mode: 'oklch', l, c: h === undefined ? 0 : c, h: ((h ?? 0) + turn) % 360 }));
  const night = mode === 'dark';
  return {
    ...Object.fromEntries(Object.entries(m).map(([name, t]) => [name, tone(t)])),
    'ink-soft': tone(soft),
    'on-accent': tone(onAccent),
    link: tone(link ?? m.accent),
    ...(glow ? { glow: tone(glow) } : {}),
    'sheet-inset': tone([m.sheet[0] + (night ? 0.04 : -0.03), m.sheet[1]]),
    // A warning, and the one thing that needs attention, keep their meaning in every color.
    danger: tone([m.board[0] > 0.6 ? Math.min(0.46, m.board[0] - 0.45) : 0.82, 0.16], 27),
    signal: tone([night ? 0.7 : 0.58, 0.2], hue ?? COLORS.red),
    ...Object.fromEntries([35, 92, 145, 222, 290, 348].map((h, i) => [`c${i + 1}`, tone(six, h)])),
  };
}

const values = (colors: Record<string, string>) =>
  Object.entries(colors)
    .map(([name, value]) => `--${name}:${value}`)
    .join(';');

/**
 * All the CSS that goes on top of `theme.css`. For the real app, the font is imported from the kit, because an app may
 * not bring its own.
 */
export async function dressed({ css = '' }: { css?: string }, look: Look, forApp = false): Promise<string> {
  const face = async (font: string) =>
    forApp ? `@import './kit/font-${font}.css';\n` : readFile(join(KIT_FOLDER, `font-${font}.css`), 'utf8');
  // In the real app these rules win over the kit's, and whatever the app adds wins over them. The order has to be named
  // here, because this file is read before the kit's own.
  const whole = (faces: string, rules: string) =>
    forApp
      ? `@layer theme, base, components, utilities;\n${faces}@layer components{\n${rules.replace(/\/\*[\s\S]*?\*\//g, '')}}\n`
      : faces + rules;
  if (!isLook(look)) {
    const base = await houseCss();
    const used = (Object.keys(LETTERS) as (keyof typeof LETTERS)[]).filter(
      (font) =>
        (base + css).toLowerCase().includes(`${LETTERS[font].toLowerCase()}'`) ||
        css.toLowerCase().includes(LETTERS[font].toLowerCase()),
    );
    return whole((await Promise.all(used.map(face))).join(''), `${base}${css}\n`);
  }
  const { corner, font, text, css: character }: Theme = THEMES[look.theme];
  const parts = (await readFile(join(import.meta.dirname, 'parts.css'), 'utf8')).replace(/\/\*[\s\S]*?\*\/\n?/g, '');
  const rules = `:root{${values(paint(look, 'light'))};--corner:${corner}px;--corner-card:${corner}px${text ? `;--text-font:'${text}','Noto Sans',sans-serif` : ''}}
@media (prefers-color-scheme:dark){:root{${values(paint(look, 'dark'))}}}
${parts}${character}\n${css}\n`;
  return whole(font ? await face(font) : '', rules);
}
