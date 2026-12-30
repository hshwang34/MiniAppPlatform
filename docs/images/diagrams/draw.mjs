// Draws the README's diagrams, each for a light and a dark page: node docs/images/diagrams/draw.mjs
// The colors come from the design system. GitHub shows an SVG as a picture, so it can't load our font.
import { readFileSync, writeFileSync } from 'node:fs';

const tokens = JSON.parse(readFileSync(new URL('../../design/tokens.json', import.meta.url))).color;
const FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', 'Noto Sans', Helvetica, Arial, sans-serif";
const escape = (text) => text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;');

function sheet(mode) {
  const c = Object.fromEntries(Object.entries(tokens).filter(([, v]) => v[mode]).map(([name, v]) => [name, v[mode]]));
  const text = (x, y, words, { size = 15, weight = 400, fill = c.inkSoft, anchor = 'middle' } = {}) =>
    `<text x="${x}" y="${y}" font-size="${size}" font-weight="${weight}" fill="${fill}" text-anchor="${anchor}">${escape(words)}</text>`;
  const rect = (x, y, w, h, fill, stroke, r) => `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}" fill="${fill}" stroke="${stroke}" stroke-width="1.5"/>`;
  return {
    c, text,
    /** An area with a name at its top left. */
    area: (x, y, w, h, title, note, inset) => rect(x, y, w, h, inset ? c.sheetInset : c.board, 'none', 20)
      + text(x + 16, y + 28, title, { size: 17, weight: 650, fill: c.ink, anchor: 'start' })
      + (note ? text(x + 16, y + 48, note, { size: 14, anchor: 'start' }) : ''),
    /** A part: a name, and one or more short lines. `strong` is for the one part that decides. */
    box(x, y, w, h, title, lines = [], strong = false) {
      const top = y + h / 2 - (lines.length * 20) / 2 + 6;
      return rect(x, y, w, h, strong ? c.draftFill : c.sheet, strong ? c.draftLine : c.control, 12)
        + text(x + w / 2, top, title, { size: 18, weight: 650, fill: strong ? c.onDraft : c.ink })
        + lines.map((line, i) => text(x + w / 2, top + 21 + i * 20, line, { fill: strong ? c.onDraft : c.inkSoft })).join('');
    },
    /** A line through points, with a head at its end, or at both. */
    arrow: (points, both = false) => `<polyline points="${points.map((p) => p.join()).join(' ')}" fill="none" stroke="${c.ink}" stroke-width="1.75" stroke-linejoin="round" marker-end="url(#head)"${both ? ' marker-start="url(#head)"' : ''}/>`,
    label: (x, y, words, anchor = 'middle') => text(x, y, words, { size: 14, weight: 500, fill: c.draftText, anchor }),
    wrap: (w, h, title, parts) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="-1 -1 ${w + 2} ${h + 2}" width="${w + 2}" height="${h + 2}" role="img" font-family="${FONT}">
<title>${escape(title)}</title>
<defs><marker id="head" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0 10 5 0 10z" fill="${c.ink}"/></marker></defs>
${parts.join('\n')}
</svg>
`,
  };
}

function overview({ area, box, arrow, label, wrap }) {
  const H = 64, row = (i) => 92 + i * 96, mid = (i) => row(i) + H / 2, all = row(2) + H - row(0);
  return wrap(1000, 384, 'The designer and the builder run on your computer. On the phone, Studio is in the online part. The assistant, the mini-apps and the saved items are in the offline part, behind the gateway.', [
    area(0, 0, 232, 384, 'Your computer'),
    area(316, 0, 684, 384, 'Your phone'),
    area(332, 44, 192, 324, 'Online', '', true),
    area(604, 44, 380, 324, 'Offline', '', true),
    box(16, row(0), 200, H, 'Designer'),
    box(16, row(2), 200, H, 'Builder'),
    box(348, row(0), 160, all, 'Studio', ['make an app']),
    box(620, row(0), 128, all, 'Gateway', ['checks every', 'request'], true),
    box(816, row(0), 152, H, 'Assistant'),
    box(816, row(1), 152, H, 'Mini-apps'),
    box(816, row(2), 152, H, 'Saved items'),
    arrow([[348, mid(0)], [216, mid(0)]], true), label(274, mid(0) - 10, 'drafts'),
    arrow([[116, row(0) + H], [116, row(2)]]), label(128, mid(1) + 5, 'agreed plan', 'start'),
    arrow([[216, mid(2)], [348, mid(2)]]), label(274, mid(2) - 10, 'new app'),
    arrow([[508, mid(2)], [620, mid(2)]]), label(564, mid(2) - 10, 'install'),
    ...[0, 1, 2].map((i) => arrow([[816, mid(i)], [748, mid(i)]], true)),
  ]);
}

function builder({ box, arrow, label, wrap }) {
  const W = 168, x = (i) => i * 208, H = 64;
  return wrap(1000, 200, 'The builder writes the tests, then the app, then the widget. Code checks each step and sends problems back. Then a safety check follows, and you approve.', [
    ...['Tests', 'App', 'Widget', 'Safety check', 'You approve'].map((title, i) => box(x(i), 0, W, H, title)),
    ...[0, 1, 2, 3].map((i) => arrow([[x(i) + W, H / 2], [x(i + 1), H / 2]])),
    ...[0, 1, 2].map((i) => arrow([[x(i) + W / 2, H], [x(i) + W / 2, 136]], true)),
    label(x(1) + W / 2 + 14, 105, 'problems go back', 'start'),
    box(0, 136, x(2) + W, 64, 'Checks, in code', [], true),
  ]);
}

function assistant({ box, arrow, label, wrap }) {
  const W = 140, x = (i) => i * 172, Y = 56, H = 64, mid = Y + H / 2, top = (i) => x(i) + W / 2;
  return wrap(1000, 120, 'A request goes through the tool search, the model, the checks and the gateway, and is saved. A wrong call goes back to the model once.', [
    ...['You type', 'Tool search', 'Model', 'Checks', 'Gateway', 'Saved'].map((title, i) => box(x(i), Y, W, H, title, [], i === 4)),
    ...[0, 1, 2, 3, 4].map((i) => arrow([[x(i) + W, mid], [x(i + 1), mid]])),
    arrow([[top(3), Y], [top(3), 24], [top(2), 24], [top(2), Y]]), label((top(2) + top(3)) / 2, 15, 'wrong: one retry'),
  ]);
}

for (const [name, draw] of Object.entries({ overview, builder, assistant })) {
  for (const mode of ['light', 'dark']) writeFileSync(new URL(`${name}-${mode}.svg`, import.meta.url), draw(sheet(mode)));
}
