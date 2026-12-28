// What a widget is drawn with. Everything is placed in the units of its Scene, which grows and shrinks with the box.
import type { CSSProperties, ReactNode } from 'react';
import './draw.css';

// How much larger the phone makes text. CSS alone can't tell, because a phone enlarges text after the sizes are worked out.
const probe = document.createElement('span');
probe.textContent = '0';
probe.style.cssText = 'position:absolute;visibility:hidden;font:100px/1 monospace';
document.body.append(probe);
document.documentElement.style.setProperty('--grown', String(probe.getBoundingClientRect().height / 100 || 1));
probe.remove();

const vars = (values: Record<string, string | number>) => values as CSSProperties;

/** The outermost element. `says` is the spoken description, `ground` the color from edge to edge. */
export const World = ({ says, ground, className = '', children }: { says: string; ground?: string; className?: string; children: ReactNode }) => (
  <div className={`world ${className}`} role="img" aria-label={says} style={ground ? { background: ground } : undefined}>{children}</div>
);

/**
 * A stage of `w` by `h` units, as large as fits, in the middle of the box. What is drawn past its edges still shows, up
 * to the edge of the widget: let grounds, strings, water and lines run far past it, to -500 and +500.
 */
export const Scene = ({ w = 170, h = 170, children }: { w?: number; h?: number; children: ReactNode }) => <div className="scene" style={vars({ '--w': w, '--h': h })}>{children}</div>;

/**
 * How large to make the scene so that it fills the box: 170 wide and 136 to 200 high in small, 360 wide and about 176
 * high in wide. Use it when something belongs to an edge or a corner. For one object in the middle, a square of 170 will do.
 */
export const boxOf = (size: 'small' | 'wide'): [w: number, h: number] => {
  const w = size === 'wide' ? 360 : 170;
  return [w, Math.round((w * innerHeight) / innerWidth) || (size === 'wide' ? 176 : 136)];
};

/** The drawing, in the units of the scene. */
export const Art = ({ w = 170, h = 170, children }: { w?: number; h?: number; children: ReactNode }) => <svg className="art" viewBox={`0 0 ${w} ${h}`} aria-hidden="true">{children}</svg>;

/**
 * Words or digits printed on the object. `x` and `y` are their middle, or their left or right end with `align`. They keep
 * their place when the phone enlarges text, and are never drawn under 12. Set the font and the color with `className`.
 */
export const Print = ({ x, y, size, align = 'middle', className = '', color, children }: { x: number; y: number; size: number; align?: 'left' | 'middle' | 'right'; className?: string; color?: string; children: ReactNode }) => (
  <span className={`print ${align} ${className}`} style={{ ...vars({ '--x': x, '--y': y, '--size': size }), ...(color ? { color } : {}) }} aria-hidden="true">{children}</span>
);

/** A button, with its middle at `x`, `y`. It is never under 48 by 48, also where what is drawn in it is smaller. `round` is for a circle or a pill. */
export const Press = ({ name, does, x, y, w = 48, h = 48, round, className = '', color, children }: { name: string; does: string; x: number; y: number; w?: number; h?: number; round?: boolean; className?: string; color?: string; children?: ReactNode }) => (
  <button data-press={name} aria-label={does} className={`press ${round ? 'round' : ''} ${className}`} style={{ ...vars({ '--x': x, '--y': y, '--bw': w, '--bh': h }), ...(color ? { background: color } : {}) }}>{children}</button>
);

/** The largest size, up to `most`, at which `text` fits in `room`. `wide` is how wide a letter is: about .6, and .72 for capitals. */
export const sized = (text: string, room: number, most: number, wide = 0.6) => Math.max(12, Math.min(most, Math.floor(room / (Math.max(1, [...text].length) * wide))));

/** At most `most` letters, ending in "…" when it was longer. */
export const brief = (text: string, most: number) => { const all = [...text.trim()]; return all.length <= most ? all.join('') : `${all.slice(0, most - 1).join('').trimEnd()}…`; };

const LIT: Record<string, string> = { 0: 'abcdef', 1: 'bc', 2: 'abdeg', 3: 'abcdg', 4: 'bcfg', 5: 'acdfg', 6: 'acdefg', 7: 'abc', 8: 'abcdefg', 9: 'abcdfg', '-': 'g', ' ': '' };

/** Digits of an LCD, with the parts that are off still faintly there. `x`, `y` is the left top, `w` and `h` one digit. A colon is a third as wide. */
export function Segments({ text, x, y, w, h, gap = w * 0.24, on, off }: { text: string; x: number; y: number; w: number; h: number; gap?: number; on: string; off?: string }) {
  const t = w * 0.2, half = h / 2, parts: ReactNode[] = [];
  let left = x;
  for (const [i, digit] of [...text].entries()) {
    if (digit === ':') {
      parts.push(<circle key={i} cx={left + w / 6} cy={y + h * 0.32} r={t * 0.6} fill={on} />, <circle key={`${i}b`} cx={left + w / 6} cy={y + h * 0.68} r={t * 0.6} fill={on} />);
      left += w / 3 + gap;
      continue;
    }
    const bars: Record<string, [number, number, number, number]> = {
      a: [left + t / 2, y, w - t, t], g: [left + t / 2, y + half - t / 2, w - t, t], d: [left + t / 2, y + h - t, w - t, t],
      f: [left, y + t / 2, t, half - t * 0.8], b: [left + w - t, y + t / 2, t, half - t * 0.8], e: [left, y + half + t * 0.3, t, half - t * 0.8], c: [left + w - t, y + half + t * 0.3, t, half - t * 0.8],
    };
    for (const [name, [bx, by, bw, bh]] of Object.entries(bars)) {
      const lit = (LIT[digit] ?? '').includes(name);
      if (lit || off) parts.push(<rect key={`${i}${name}`} x={bx} y={by} width={bw} height={bh} rx={t * 0.25} fill={lit ? on : off} />);
    }
    left += w + gap;
  }
  return <g>{parts}</g>;
}

/** How wide those digits are together. */
export const segmentsWide = (text: string, w: number, gap = w * 0.24) => [...text].reduce((sum, c) => sum + (c === ':' ? w / 3 : w) + gap, -gap);

const five = (rows: string): [number, number[]] => [5, rows.match(/../g)!.map((r) => parseInt(r, 16))];
const GLYPHS: Record<string, [wide: number, rows: number[]]> = {
  ' ': [3, [0, 0, 0, 0, 0, 0, 0]], ':': [1, [0, 0, 1, 0, 1, 0, 0]], '.': [1, [0, 0, 0, 0, 0, 0, 1]], '!': [1, [1, 1, 1, 1, 1, 0, 1]], "'": [1, [1, 1, 0, 0, 0, 0, 0]], '’': [1, [1, 1, 0, 0, 0, 0, 0]],
  ',': [2, [0, 0, 0, 0, 1, 1, 2]], '-': [3, [0, 0, 0, 7, 0, 0, 0]], '…': [5, [0, 0, 0, 0, 0, 0, 21]],
  ...Object.fromEntries(Object.entries({
    A: '0E11111F111111', B: '1E11111E11111E', C: '0E11101010110E', D: '1E11111111111E', E: '1F10101E10101F', F: '1F10101E101010', G: '0E11101711110F', H: '1111111F111111', I: '0E04040404040E', J: '0702020202120C', K: '11121418141211', L: '1010101010101F', M: '111B1515111111',
    N: '11191513111111', O: '0E11111111110E', P: '1E11111E101010', Q: '0E11111115120D', R: '1E11111E141211', S: '0F10100E01011E', T: '1F040404040404', U: '1111111111110E', V: '11111111110A04', W: '11111115151B11', X: '11110A040A1111', Y: '11110A04040404', Z: '1F01020408101F',
    0: '0E11111111110E', 1: '040C040404040E', 2: '0E11010608101F', 3: '1E01010E01011E', 4: '02060A121F0202', 5: '1F101E0101110E', 6: '0608101E11110E', 7: '1F010204080808', 8: '0E11110E11110E', 9: '0E11110F01020C',
    '&': '0C12140815120D', '?': '0E110102040004', '/': '01010204081010', '+': '0004041F040400', $: '040F140E051E04',
  }).map(([letter, rows]) => [letter, five(rows)])),
};
const plain = (text: string) => text.normalize('NFD').replace(/\p{M}/gu, '').toUpperCase();

/** False when a letter of the text can't be made of dots. Use Print for it then. */
export const inDots = (text: string) => [...plain(text)].every((letter) => letter in GLYPHS);

/** How many dots wide a text is. It is always seven high. */
export const dotsWide = (text: string) => [...plain(text)].reduce((sum, letter) => sum + (GLYPHS[letter]?.[0] ?? 3) + 1, -1);

/**
 * Capitals and digits made of round lamps, as on a sign, or with `square` of pixels, as in an old game. `y` is the middle
 * of the text and `x` its middle, or its left end with `align`. `pitch` is the distance between two lamps.
 */
export function DotText({ text, x, y, pitch, color, dot = pitch * 0.84, square, align }: { text: string; x: number; y: number; pitch: number; color: string; dot?: number; square?: boolean; align?: 'left' }) {
  let left = 0, d = '';
  const from = align ? x + pitch / 2 : x - ((dotsWide(text) - 1) / 2) * pitch;
  for (const letter of plain(text)) {
    const [wide, rows] = GLYPHS[letter] ?? GLYPHS[' ']!;
    rows.forEach((row, down) => { for (let i = 0; i < wide; i++) if (row >> (wide - 1 - i) & 1) d += `M${(from + (left + i) * pitch).toFixed(2)} ${(y + (down - 3) * pitch).toFixed(2)}h0`; });
    left += wide + 1;
  }
  return <path d={d} fill="none" stroke={color} strokeWidth={square ? pitch : dot} strokeLinecap={square ? 'square' : 'round'} />;
}

/** Round dots at any places, all in one color. */
export const Dots = ({ at, dot, color }: { at: readonly (readonly [number, number])[]; dot: number; color: string }) =>
  <path d={at.map(([x, y]) => `M${x.toFixed(1)} ${y.toFixed(1)}h0`).join('')} fill="none" stroke={color} strokeWidth={dot} strokeLinecap="round" />;

/** A picture in square pixels. Each row is a string, each letter in it a color of `colors`, and any other letter is empty. */
export const Pixels = ({ rows, x, y, pixel, colors }: { rows: readonly string[]; x: number; y: number; pixel: number; colors: Record<string, string> }) => (
  <g shapeRendering="crispEdges">
    {Object.entries(colors).map(([letter, color]) => <path key={letter} fill={color} d={rows.flatMap((row, down) => [...row].map((c, i) => (c === letter ? `M${x + i * pixel} ${y + down * pixel}h${pixel}v${pixel}h${-pixel}z` : ''))).join('')} />)}
  </g>
);

export const Plus = ({ x, y, size = 16, color, thick = 3 }: { x: number; y: number; size?: number; color: string; thick?: number }) => <path d={`M${x - size / 2} ${y}h${size}M${x} ${y - size / 2}v${size}`} fill="none" stroke={color} strokeWidth={thick} strokeLinecap="round" />;
export const Tick = ({ x, y, size = 16, color, thick = 3 }: { x: number; y: number; size?: number; color: string; thick?: number }) => <path d={`M${x - size / 2} ${y + size * 0.05}l${size * 0.35} ${size * 0.32}l${size * 0.65} ${-size * 0.7}`} fill="none" stroke={color} strokeWidth={thick} strokeLinecap="round" strokeLinejoin="round" />;
