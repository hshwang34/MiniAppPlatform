import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

/** What a drawing of its own may add to the house style, and the smallest text. Read from DESIGN.md. */
export interface Limits {
  ownObjects: number;
  ownNames: number;
  changedParts: number;
  ownCss: number;
  ownColors: number;
  smallestText: number;
  accentsOnScreen: number;
}
export interface House {
  values: string;
  limits: Limits;
  rules: string;
}

let read: Promise<House> | undefined;

/** `template/DESIGN.md`, taken apart: the values as CSS, the limits, and the rules as the designer reads them. */
export function house(): Promise<House> {
  return (read ??= readFile(join(import.meta.dirname, '../../template/DESIGN.md'), 'utf8').then((text) => {
    const values = /```css\n([\s\S]*?)```/.exec(text)?.[1];
    const limits = /```json\n([\s\S]*?)```/.exec(text)?.[1];
    const rules = text.slice(text.indexOf('## Rules'));
    if (!values || !limits || !rules.startsWith('## Rules'))
      throw new Error('DESIGN.md needs a css block of values, a json block of limits and a "## Rules" part.');
    return {
      values: values.replace(/\/\*[\s\S]*?\*\//g, ''),
      limits: JSON.parse(limits) as Limits,
      rules: rules.replace(/^## /gm, '### '),
    };
  }));
}

/** The whole style sheet of the house style: the values, then the parts. */
export async function houseCss(): Promise<string> {
  const [{ values }, parts] = await Promise.all([house(), readFile(join(import.meta.dirname, 'house.css'), 'utf8')]);
  return `${values}${parts.replace(/\/\*[\s\S]*?\*\/\n?/g, '')}`;
}

const INSTRUMENTS = [
  'dots',
  'ring',
  'bars',
  'dial',
  'track',
  'week',
  'month',
  'wave',
  'line',
  'steps',
  'clock',
  'split',
  'curve',
  'compass',
  'level',
  'fan',
  'glyph',
  'dome',
  'reel',
  'range',
  'half',
  'ticks',
  'columns',
] as const;
type Instrument = (typeof INSTRUMENTS)[number];
const num = (text: string | undefined, most: number, least = 0) => Math.min(most, Math.max(least, Number(text) || 0));
const list = (text: string | undefined, most: number) =>
  (text ?? '')
    .split(/[\s,]+/)
    .filter(Boolean)
    .slice(0, most)
    .map(Number)
    .filter(Number.isFinite);
const share = (get: (name: string) => string | undefined) => {
  const of = Number(get('of'));
  return num(get('at'), of > 0 ? of : 1) / (of > 0 ? of : 1);
};
const r2 = (n: number) => Math.round(n * 100) / 100;
const svg = (width: number, height: number, inside: string) =>
  `<svg viewBox="0 0 ${width} ${height}" aria-hidden="true" focusable="false">${inside}</svg>`;

const DRAW: Record<Instrument, (get: (name: string) => string | undefined) => string> = {
  /** A grid of dots: `data-of` in all, `data-done` filled, `data-mark` the one in color. */
  dots(get) {
    const of = num(get('of'), 400, 1),
      done = num(get('done'), of),
      mark = Number(get('mark'));
    const columns = num(get('columns'), 40) || (of <= 35 ? 7 : of <= 120 ? 10 : 20);
    const cells = Array.from(
      { length: of },
      (_, i) =>
        `<circle class="${i + 1 === mark ? 'hot' : i < done ? 'on' : 'off'}" cx="${(i % columns) * 10 + 5}" cy="${Math.floor(i / columns) * 10 + 5}" r="${i + 1 === mark ? 4.2 : 3.3}" stroke="none"/>`,
    );
    return svg(columns * 10, Math.ceil(of / columns) * 10, cells.join(''));
  },
  /** A thin ring with a dot on it at `data-at` of `data-of`. */
  ring(get) {
    const at = share(get),
      angle = at * Math.PI * 2 - Math.PI / 2;
    const arc =
      at >= 0.999
        ? '<circle class="l-on" cx="50" cy="50" r="46" fill="none" stroke-width="1.5"/>'
        : `<path class="l-on" fill="none" stroke-width="1.5" stroke-linecap="round" d="M50 4A46 46 0 ${at > 0.5 ? 1 : 0} 1 ${r2(50 + 46 * Math.cos(angle))} ${r2(50 + 46 * Math.sin(angle))}"/>`;
    return svg(
      100,
      100,
      `<circle class="l-off" cx="50" cy="50" r="46" fill="none" stroke-width="1"/>${at > 0 ? arc : ''}<circle class="hot" cx="${r2(50 + 46 * Math.cos(angle))}" cy="${r2(50 + 46 * Math.sin(angle))}" r="3" stroke="none"/>`,
    );
  },
  /** Upright pills on their tracks: `data-values`, with `data-mark` the one in color. */
  bars(get) {
    const values = list(get('values'), 31),
      most = Math.max(Number(get('of')) || 0, ...values, 1),
      mark = Number(get('mark'));
    const step = 200 / Math.max(values.length, 1),
      wide = Math.min(step * 0.56, 14);
    return svg(
      200,
      80,
      values
        .map((value, i) => {
          const x = r2(i * step + (step - wide) / 2),
            tall = r2(Math.max(wide, (Math.max(value, 0) / most) * 80));
          return `<rect class="off" x="${x}" y="0" width="${r2(wide)}" height="80" rx="${r2(wide / 2)}" stroke="none"/>${value > 0 ? `<rect class="${i + 1 === mark ? 'hot' : 'on'}" x="${x}" y="${r2(80 - tall)}" width="${r2(wide)}" height="${tall}" rx="${r2(wide / 2)}" stroke="none"/>` : ''}`;
        })
        .join(''),
    );
  },
  /** Half a circle of ticks with a pointer at `data-at` of `data-of`. */
  dial(get) {
    const at = share(get),
      ticks = 41,
      here = Math.round(at * (ticks - 1));
    return svg(
      200,
      108,
      Array.from({ length: ticks }, (_, i) => {
        const a = Math.PI + (i / (ticks - 1)) * Math.PI,
          long = i === here ? 22 : 10;
        const p = (r: number) => `${r2(100 + r * Math.cos(a))}" y${r === 96 ? 1 : 2}="${r2(102 + r * Math.sin(a))}`;
        return `<line class="${i === here ? 'l-hot' : i < here ? 'l-on' : 'l-faint'}" x1="${p(96)}" x2="${p(96 - long)}" stroke-width="${i === here ? 2 : 1}" stroke-linecap="round"/>`;
      }).join(''),
    );
  },
  /** A line with a dot on it at `data-at` of `data-of`. */
  track(get) {
    const x = r2(8 + share(get) * 284);
    return svg(
      300,
      16,
      `<line class="l-off" x1="8" y1="8" x2="292" y2="8" stroke-width="1.5" stroke-linecap="round"/><line class="l-on" x1="8" y1="8" x2="${x}" y2="8" stroke-width="1.5" stroke-linecap="round"/><circle class="hot" cx="${x}" cy="8" r="5" stroke="none"/>`,
    );
  },
  /** Seven days: `data-done` are the filled ones, `data-mark` is today. Counted from 1. */
  week(get) {
    const done = new Set(list(get('done'), 7)),
      mark = Number(get('mark'));
    const names = (get('names') ?? 'M T W T F S S')
      .split(/[\s,]+/)
      .slice(0, 7)
      .map((n) => n.replace(/[^\p{L}\p{N}]/gu, '').slice(0, 3));
    return `<ol class="week">${names.map((name, i) => `<li${i + 1 === mark ? ' class="hot"' : done.has(i + 1) ? ' class="on"' : ''}>${name}</li>`).join('')}</ol>`;
  } /** A month: `data-days` long, starting on weekday `data-start` (1 is Monday). `data-done` are marked, `data-hot` in color, `data-mark` is today. */,
  month(get) {
    const days = num(get('days'), 31, 28) || 30,
      start = num(get('start'), 7, 1) || 1,
      done = new Set(list(get('done'), 31)),
      hot = new Set(list(get('hot'), 31)),
      mark = Number(get('mark'));
    const cells = Array.from(
      { length: days },
      (_, i) =>
        `<li${i + 1 === mark ? ' class="today"' : hot.has(i + 1) ? ' class="hot"' : done.has(i + 1) ? ' class="on"' : ''}>${i + 1}</li>`,
    );
    return `<ol class="month">${[...'MTWTFSS'].map((d) => `<li class="name">${d}</li>`).join('')}${'<li></li>'.repeat(start - 1)}${cells.join('')}</ol>`;
  },
  /** Sound as upright lines: `data-values`, or `data-of` lines that look like speech. Played up to `data-at` (0 to 1). */
  wave(get) {
    const given = list(get('values'), 64),
      of = get('of') === undefined ? 48 : num(get('of'), 64, 8);
    // The same lines every time, so a draft doesn't change between two looks at it.
    const values = given.length
      ? given
      : Array.from({ length: of }, (_, i) => 0.25 + 0.75 * Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.37 + 1)));
    const most = Math.max(...values, 0.001),
      step = 200 / values.length,
      here = Math.round(num(get('at'), 1) * (values.length - 1)),
      played = get('at') !== undefined;
    return svg(
      200,
      48,
      values
        .map((value, i) => {
          const tall = Math.max(3, (Math.max(value, 0) / most) * 44),
            x = r2(i * step + step / 2);
          return `<line class="${played && i === here ? 'l-hot' : !played || i < here ? 'l-on' : 'l-off'}" x1="${x}" y1="${r2(24 - tall / 2)}" x2="${x}" y2="${r2(24 + tall / 2)}" stroke-width="${r2(Math.min(step * 0.5, 3))}" stroke-linecap="round"/>`;
        })
        .join(''),
    );
  },
  /** A line through `data-values`, with a dot on the last one or on `data-mark`. */
  line(get) {
    const values = list(get('values'), 60),
      low = Math.min(...values),
      high = Math.max(...values),
      mark = num(get('mark'), values.length) || values.length;
    if (values.length < 2) return svg(200, 60, '');
    const at = (value: number, i: number) => [
      r2(6 + (i / (values.length - 1)) * 188),
      r2(54 - ((value - low) / (high - low || 1)) * 48),
    ];
    const [x, y] = at(values[mark - 1]!, mark - 1);
    const points = values.map(at),
      smooth = points
        .slice(1)
        .map(([px, py], i) => {
          const [qx, qy] = points[i]!,
            mid = r2((qx! + px!) / 2);
          return `C${mid} ${qy} ${mid} ${py} ${px} ${py}`;
        })
        .join('');
    return svg(
      200,
      60,
      `<path class="l-on" fill="none" stroke-width="1.25" stroke-linecap="round" d="M${points[0]!.join(' ')}${smooth}"/><circle class="hot" cx="${x}" cy="${y}" r="3"/>`,
    );
  },
  /** A row of `data-of` short pieces, `data-at` of them filled, the last filled one in color. */
  steps(get) {
    const of = num(get('of'), 24, 1),
      at = num(get('at'), of),
      wide = (200 - (of - 1) * 4) / of;
    return svg(
      200,
      10,
      Array.from(
        { length: of },
        (_, i) =>
          `<rect class="${i + 1 === at ? 'hot' : i < at ? 'on' : 'off'}" x="${r2(i * (wide + 4))}" y="0" width="${r2(wide)}" height="10" rx="5"/>`,
      ).join(''),
    );
  },
  /** A clock face at `data-time`, such as "10:10". */
  clock(get) {
    const [hours = 10, minutes = 10] = (get('time') ?? '').split(':').map(Number);
    const hand = (turn: number, long: number) =>
      `x2="${r2(50 + long * Math.sin(turn * Math.PI * 2))}" y2="${r2(50 - long * Math.cos(turn * Math.PI * 2))}"`;
    const ticks = Array.from(
      { length: 12 },
      (_, i) =>
        `<line class="${i % 3 ? 'l-off' : 'l-faint'}" x1="50" y1="5" x2="50" y2="${i % 3 ? 9 : 12}" stroke-width="1.5" stroke-linecap="round" transform="rotate(${i * 30} 50 50)"/>`,
    ).join('');
    const m = (Number.isFinite(minutes) ? minutes : 10) / 60,
      h = (((Number.isFinite(hours) ? hours : 10) % 12) + m) / 12;
    return svg(
      100,
      100,
      `${ticks}<line class="l-on" x1="50" y1="50" ${hand(h, 24)} stroke-width="3.5" stroke-linecap="round"/><line class="l-on" x1="50" y1="50" ${hand(m, 36)} stroke-width="2" stroke-linecap="round"/><circle class="hot" cx="50" cy="50" r="3"/>`,
    );
  },
  /** One bar in parts, as large as `data-values`. `data-mark` is the part in color. */
  split(get) {
    const values = list(get('values'), 8).map((v) => Math.max(v, 0)),
      all = values.reduce((a, b) => a + b, 0) || 1,
      mark = Number(get('mark')),
      room = 200 - (values.length - 1) * 4;
    let x = 0;
    return svg(
      200,
      14,
      values
        .map((value, i) => {
          const wide = Math.max(14, (value / all) * room),
            part = `<rect class="${i + 1 === mark ? 'hot' : i === 0 ? 'on' : i === 1 ? 'faint' : 'off'}" x="${r2(x)}" y="0" width="${r2(wide)}" height="14" rx="7"/>`;
          x += wide + 4;
          return part;
        })
        .join(''),
    );
  },
  /** A day's arc with a dot on it at `data-at` (0 to 1), such as the sun between rising and setting. */
  curve(get) {
    const at = share(get),
      y = (t: number) => r2(50 - 38 * Math.sin(Math.PI * t) ** 2);
    const points = Array.from({ length: 41 }, (_, i) => `${r2(6 + (i / 40) * 188)},${y(i / 40)}`).join(' ');
    return svg(
      200,
      60,
      `<line class="dash" x1="6" y1="38" x2="194" y2="38" stroke-width="1"/><polyline class="l-on" fill="none" stroke-width="1" stroke-linejoin="round" points="${points}"/><circle class="hot" cx="${r2(6 + at * 188)}" cy="${y(at)}" r="4"/>`,
    );
  },
  /** A circle with a needle pointing at `data-at` degrees, where 0 is up. */
  compass(get) {
    const turn = (num(get('at'), 360) * Math.PI) / 180;
    return svg(
      100,
      100,
      `<circle class="l-on" cx="50" cy="50" r="44" fill="none" stroke-width="1"/><line class="l-hot" x1="${r2(50 + 14 * Math.sin(turn))}" y1="${r2(50 - 14 * Math.cos(turn))}" x2="${r2(50 + 44 * Math.sin(turn))}" y2="${r2(50 - 44 * Math.cos(turn))}" stroke-width="1.25" stroke-linecap="round"/>`,
    );
  },
  /** A glass cylinder, full up to `data-at` of `data-of`. */
  level(get) {
    const y = r2(82 - share(get) * 62);
    return svg(
      100,
      100,
      `<ellipse class="l-on" cx="50" cy="20" rx="30" ry="8" fill="none" stroke-width="1"/><path class="l-on" fill="none" stroke-width="1" d="M20 20v62a30 8 0 0 0 60 0V20"/><ellipse class="l-hot" cx="50" cy="${y}" rx="30" ry="8" fill="none" stroke-width="1"/>`,
    );
  },
  /** A fan of `data-of` arcs, such as how far one can see. The first `data-at` are bright, the rest dim. */
  fan(get) {
    const of = num(get('of'), 8, 2) || 5,
      at = num(get('at'), of),
      edge = (0.36 * 180) / Math.PI;
    const ray = (sign: number) =>
      `<line class="l-on" x1="10" y1="50" x2="${r2(10 + 180 * Math.cos(0.36))}" y2="${r2(50 + sign * 180 * Math.sin(0.36))}" stroke-width="1"/>`;
    const arcs = Array.from({ length: of }, (_, i) => {
      const r = 60 + ((i + 1) / of) * 120,
        dx = r2(10 + r * Math.cos(0.36)),
        dy = r2(r * Math.sin(0.36));
      return `<path class="${i + 1 === at ? 'l-hot' : i < at ? 'l-on' : 'l-faint'}" fill="none" stroke-width="1" d="M${dx} ${r2(50 - dy)}A${r2(r)} ${r2(r)} 0 0 1 ${dx} ${r2(50 + dy)}"/>`;
    });
    void edge;
    return svg(200, 128, `<g transform="translate(0 14)">${ray(-1)}${ray(1)}${arcs.join('')}</g>`);
  },
  /** A dome of stacked rings, as tall as `data-at` of `data-of`. For strength that builds up. */
  dome(get) {
    const rings = Math.max(1, Math.round(share(get) * 5));
    return svg(
      100,
      80,
      `${Array.from({ length: rings }, (_, i) => `<path class="l-on" fill="none" stroke-width="1" d="M16 62A34 ${12 + (i + 1) * 9} 0 0 1 84 62"/>`).join('')}<ellipse class="l-on" cx="50" cy="62" rx="34" ry="9" fill="none" stroke-width="1.5"/><ellipse class="l-faint" cx="50" cy="68" rx="34" ry="9" fill="none" stroke-width="1"/>`,
    );
  },
  /** A reel: a thin circle with three marks inside and a hub with a dot in color. For recording or playing. `data-at` turns it, in degrees. */
  reel(get) {
    const turn = num(get('at'), 360);
    const mark = (angle: number) =>
      `<line class="l-on" x1="50" y1="8" x2="50" y2="17" stroke-width="1" transform="rotate(${angle + turn} 50 50)"/>`;
    return svg(
      100,
      100,
      `<circle class="l-on" cx="50" cy="50" r="46" fill="none" stroke-width="1"/>${mark(20)}${mark(150)}${mark(250)}<circle class="off" cx="50" cy="50" r="13"/><circle class="hot" cx="50" cy="50" r="4.5"/>`,
    );
  },
  /** A range on a line: from `data-from` to `data-to` out of `data-of`, with a tick in color at `data-at`. For low and high, with now. */
  range(get) {
    const of = num(get('of'), 100000, 1) || 100,
      x = (key: string, fallback: number) =>
        r2(4 + (Math.min(get(key) === undefined ? fallback : num(get(key), of), of) / of) * 192);
    return svg(
      200,
      16,
      `<line class="l-off" x1="4" y1="8" x2="196" y2="8" stroke-width="1" stroke-linecap="round"/><line class="l-on" x1="${x('from', 0)}" y1="8" x2="${x('to', of)}" y2="8" stroke-width="3" stroke-linecap="round"/><line class="l-hot" x1="${x('at', of / 2)}" y1="2" x2="${x('at', of / 2)}" y2="14" stroke-width="1.5"/>`,
    );
  },
  /** Half of a large ring, filled to `data-at` of `data-of`, with a dotted line under it. What you put inside sits on that line. */
  half(get) {
    const at = share(get),
      angle = Math.PI * (1 - at);
    return svg(
      200,
      108,
      `<path class="l-off" fill="none" stroke-width="6" stroke-linecap="round" d="M12 100A88 88 0 0 1 188 100"/>${at > 0 ? `<path class="l-on" fill="none" stroke-width="6" stroke-linecap="round" d="M12 100A88 88 0 0 1 ${r2(100 + 88 * Math.cos(angle))} ${r2(100 - 88 * Math.sin(angle))}"/>` : ''}<line class="dash" x1="4" y1="104" x2="196" y2="104" stroke-width="1"/>`,
    );
  },
  /** A ring of sixty short ticks, the first `data-at` of `data-of` bold, with a dot in color where they end. For time that is set or left. */
  ticks(get) {
    const set = Math.round(share(get) * 60),
      end = (set / 60) * Math.PI * 2;
    return svg(
      100,
      100,
      `${Array.from({ length: 60 }, (_, i) => `<line class="${i < set ? 'l-on' : 'l-faint'}" x1="50" y1="${i < set ? 5 : 7}" x2="50" y2="13" stroke-width="${i < set ? 1.75 : 1}" transform="rotate(${i * 6} 50 50)"/>`).join('')}<circle class="hot" cx="${r2(50 + 41 * Math.sin(end))}" cy="${r2(50 - 41 * Math.cos(end))}" r="3"/>`,
    );
  },
  /** Columns of dots: `data-values`, each filled from the bottom, out of `data-of` dots high (12 at most). Dots above `data-goal` are in color. */
  columns(get) {
    const values = list(get('values'), 14),
      high = Math.min(num(get('of'), 12, 3) || Math.max(...values, 3), 12),
      goal = get('goal') === undefined ? high : num(get('goal'), high);
    return svg(
      values.length * 14,
      high * 10,
      values
        .flatMap((value, x) =>
          Array.from({ length: high }, (_, row) => {
            const level = high - row;
            return `<circle class="${level > value ? 'off' : level > goal ? 'hot' : 'on'}" cx="${x * 14 + 7}" cy="${row * 10 + 5}" r="3.2"/>`;
          }),
        )
        .join(''),
    );
  },
  /** A picture built from dots: one by `data-name`, or the designer's own as `data-rows`, where X is a dot and o is the one in color. */
  glyph(get) {
    const own = get('rows')
      ?.split(/[/|]/)
      .slice(0, 16)
      .map((row) => row.slice(0, 16));
    const rows = own?.length ? own : (GLYPHS[get('name') ?? ''] ?? GLYPHS.sun!);
    const wide = Math.max(...rows.map((row) => row.length), 1),
      size = Math.max(wide, rows.length);
    const left = (size - wide) / 2,
      top = (size - rows.length) / 2;
    return svg(
      size * 10,
      size * 10,
      rows
        .flatMap((row, y) =>
          [...row].map((dot, x) =>
            /[Xx#o]/.test(dot)
              ? `<circle class="${dot === 'o' ? 'hot' : 'on'}" cx="${r2((x + left) * 10 + 5)}" cy="${r2((y + top) * 10 + 5)}" r="4.4"/>`
              : '',
          ),
        )
        .join(''),
    );
  },
};

/** Pictures of nine to eleven dots across. */
const GLYPHS: Record<string, string[]> = {
  sun: [
    '.....X.....',
    '.X.......X.',
    '....XXX....',
    '...XXXXX...',
    '..XXXXXXX..',
    'X.XXXXXXX.X',
    '..XXXXXXX..',
    '...XXXXX...',
    '....XXX....',
    '.X.......X.',
    '.....X.....',
  ],
  moon: [
    '...XXX...',
    '.XXX.....',
    '.XX......',
    'XXX......',
    'XXX......',
    'XXX......',
    '.XXX....X',
    '.XXXXXXX.',
    '...XXXX..',
  ],
  cloud: ['...XXX...', '..XXXXX..', '.XXXXXXX.', 'XXXXXXXXX', 'XXXXXXXXX', '.XXXXXXX.'],
  rain: ['...XXX...', '..XXXXX..', '.XXXXXXX.', 'XXXXXXXXX', '.XXXXXXX.', '.........', '.X..X..X.', 'X..X..X..'],
  heart: ['.XX...XX.', 'XXXX.XXXX', 'XXXXXXXXX', 'XXXXXXXXX', '.XXXXXXX.', '..XXXXX..', '...XXX...', '....X....'],
  star: [
    '....X....',
    '....X....',
    '...XXX...',
    'XXXXXXXXX',
    '.XXXXXXX.',
    '..XXXXX..',
    '..XXXXX..',
    '.XX...XX.',
    '.X.....X.',
  ],
  check: ['........X', '.......XX', '......XX.', 'X....XX..', 'XX..XX...', '.XXXX....', '..XX.....'],
  bolt: ['.....XX..', '....XX...', '...XX....', '..XXXXXX.', '.....XX..', '....XX...', '...XX....', '..XX.....'],
  drop: [
    '....X....',
    '...XXX...',
    '...XXX...',
    '..XXXXX..',
    '.XXXXXXX.',
    '.XXXXXXX.',
    '.XXXXXXX.',
    '..XXXXX..',
    '...XXX...',
  ],
  smile: ['..XXXXX..', '.X.....X.', 'X.X...X.X', 'X.......X', 'X.X...X.X', 'X..XXX..X', '.X.....X.', '..XXXXX..'],
  note: ['....XXXXX', '....X...X', '....X...X', '....X...X', '.XXXX.XXX', 'XXXXXXXXX', '.XXX..XXX'],
  cup: ['XXXXXXX..', 'XXXXXXXXX', 'XXXXXXX.X', 'XXXXXXXXX', 'XXXXXXX..', '.XXXXX...', '.........', 'XXXXXXXXX'],
  flame: ['....X....', '...XX....', '...XXX...', '..XXXXX..', '.XXXXXXX.', '.XXX.XXX.', '.XX...XX.', '..XX.XX..'],
  leaf: ['......XXX', '....XXXXX', '...XXXXXX', '..XXXXXX.', '..XXXXX..', '.XXXXX...', '.XXX.....', 'X........'],
};
export const GLYPH_NAMES: readonly string[] = Object.keys(GLYPHS);

/** Line icons, each on a square of 24. The designer names one and never draws its own version of these. */
const ICONS: Record<string, string> = {
  plus: 'M12 5v14M5 12h14',
  minus: 'M5 12h14',
  close: 'M6 6l12 12M18 6L6 18',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  back: 'M14.5 5.5L8 12l6.5 6.5',
  forward: 'M9.5 5.5L16 12l-6.5 6.5',
  up: 'M5.5 14.5L12 8l6.5 6.5',
  down: 'M5.5 9.5L12 16l6.5-6.5',
  menu: 'M5 8h14M5 16h14',
  more: 'M6 12h.01M12 12h.01M18 12h.01',
  search: 'M11 18a7 7 0 1 0 0-14a7 7 0 0 0 0 14zM16.2 16.2L20 20',
  settings: 'M5 8h9M18 8h1M5 16h1M10 16h9M16 6a2 2 0 1 0 0 4a2 2 0 0 0 0-4zM8 14a2 2 0 1 0 0 4a2 2 0 0 0 0-4z',
  edit: 'M5 19l1-4L16.5 4.5l3 3L9 18l-4 1z',
  trash: 'M5 7h14M10 7V5h4v2M7 7l1 12h8l1-12',
  share: 'M12 15V4M8 8l4-4l4 4M6 12v7h12v-7',
  heart: 'M12 19.5S4.5 15 4.5 9.5A3.75 3.75 0 0 1 12 7.6a3.75 3.75 0 0 1 7.5 1.9C19.5 15 12 19.5 12 19.5z',
  star: 'M12 4.5l2.3 4.9l5.2.7l-3.8 3.7l.9 5.3L12 16.6l-4.6 2.5l.9-5.3l-3.8-3.7l5.2-.7z',
  play: 'M8 5.5v13l10.5-6.5z',
  pause: 'M8.5 5.5v13M15.5 5.5v13',
  stop: 'M7 7h10v10H7z',
  mic: 'M12 4a2.5 2.5 0 0 0-2.5 2.5v5a2.5 2.5 0 0 0 5 0v-5A2.5 2.5 0 0 0 12 4zM6.5 11.5a5.5 5.5 0 0 0 11 0M12 17v3',
  camera: 'M4.5 8h3l1.5-2h6l1.5 2h3v10.5h-15zM12 16a3 3 0 1 0 0-6a3 3 0 0 0 0 6z',
  photo: 'M4.5 5.5h15v13h-15zM4.5 15l4.5-4l4 3.5l2.5-2l4 3.5',
  clock: 'M12 20a8 8 0 1 0 0-16a8 8 0 0 0 0 16zM12 8v4.5l3 1.5',
  calendar: 'M5 6.5h14v12.5H5zM5 10.5h14M9 4.5v3M15 4.5v3',
  bell: 'M7 16.5v-5a5 5 0 0 1 10 0v5l1.5 1.5h-13zM10.5 20h3',
  home: 'M5 11l7-6l7 6v8h-5v-5h-4v5H5z',
  user: 'M12 12a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7zM5.5 19.5a6.5 6.5 0 0 1 13 0',
  pin: 'M12 20.5s6-5.5 6-10a6 6 0 0 0-12 0c0 4.5 6 10 6 10zM12 12.5a2 2 0 1 0 0-4a2 2 0 0 0 0 4z',
  sun: 'M12 15.5a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7zM12 4v1.5M12 18.5V20M4 12h1.5M18.5 12H20M6.3 6.3l1.1 1.1M16.6 16.6l1.1 1.1M6.3 17.7l1.1-1.1M16.6 7.4l1.1-1.1',
  moon: 'M19 14.5A7.5 7.5 0 0 1 9.5 5a7.5 7.5 0 1 0 9.5 9.5z',
  bolt: 'M13 4L6.5 13.5H12L11 20l6.5-9.5H12z',
  drop: 'M12 4.5S6.5 10.5 6.5 14.5a5.5 5.5 0 0 0 11 0C17.5 10.5 12 4.5 12 4.5z',
  list: 'M9 7h10M9 12h10M9 17h10M5 7h.01M5 12h.01M5 17h.01',
  grid: 'M5 5h6v6H5zM13 5h6v6h-6zM5 13h6v6H5zM13 13h6v6h-6z',
  note: 'M6.5 4.5h8l3 3v12h-11zM9.5 11h5M9.5 15h5',
  link: 'M10 14a4 4 0 0 0 5.7 0l2.8-2.8a4 4 0 0 0-5.7-5.7L11.5 6.8M14 10a4 4 0 0 0-5.7 0l-2.8 2.8a4 4 0 0 0 5.7 5.7l1.3-1.3',
  spark: 'M12 4l1.8 6.2L20 12l-6.2 1.8L12 20l-1.8-6.2L4 12l6.2-1.8z',
  refresh: 'M18.5 8A7.5 7.5 0 1 0 19.5 12M18.5 4v4h-4',
  send: 'M4.5 11.5l15-7l-6 15l-2.5-6.5z',
  flag: 'M6 20V5h11l-2 4l2 4H6',
  lock: 'M7 11h10v8.5H7zM9 11V8a3 3 0 0 1 6 0v3',
  info: 'M12 20a8 8 0 1 0 0-16a8 8 0 0 0 0 16zM12 11v5M12 8h.01',
};
export const ICON_NAMES: readonly string[] = Object.keys(ICONS);

export const INSTRUMENT_NAMES: readonly string[] = INSTRUMENTS;

/**
 * Draws the instruments. The designer writes one short line, such as `<figure data-draw="dots" data-of="365" data-done="102">`,
 * and this puts the drawing inside. What the designer wrote inside stays, on top and in the middle.
 */
export function drawn(html: string): string {
  const icons = html.replace(/<i\b([^>]*)><\/i>/g, (whole, attributes: string) => {
    const name = /\bdata-icon="([a-z]+)"/.exec(attributes)?.[1],
      more = /\bclass="([a-z ]*)"/.exec(attributes)?.[1],
      id = /\bid="([^"]*)"/.exec(attributes)?.[1];
    return name && Object.hasOwn(ICONS, name)
      ? `<svg class="icon${more ? ` ${more}` : ''}"${id ? ` id="${id}"` : ''} viewBox="0 0 24 24" aria-hidden="true"><path d="${ICONS[name]}"/></svg>`
      : whole;
  });
  // The dot letters draw a colon and a point as crosses, so those two are drawn as single dots.
  const readings = icons.replace(
    /(<(\w+)\b[^>]*\bclass="reading\b[^"]*"[^>]*>)([^<]*)(?=<\/\2>)/g,
    (_, open: string, __: string, text: string) =>
      open + text.replace(/[:.]/g, (mark) => `<i class="${mark === ':' ? 'colon' : 'point'}"></i>`),
  );
  return readings.replace(/<figure\b([^>]*)>([\s\S]*?)<\/figure>/g, (whole, attributes: string, inside: string) => {
    const get = (name: string) => new RegExp(`\\bdata-${name}="([^"]*)"`).exec(attributes)?.[1];
    const kind = get('draw') as Instrument | undefined;
    if (!kind || !Object.hasOwn(DRAW, kind)) return whole;
    return `<figure${attributes}>${DRAW[kind](get)}${inside.trim() ? `<div class="in">${inside}</div>` : ''}</figure>`;
  });
}
