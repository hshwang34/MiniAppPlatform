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
    area: (x, y, w, h, title, note, fill = c.board) => rect(x, y, w, h, fill, 'none', 20)
      + text(x + 16, y + 28, title, { size: 17, weight: 650, fill: c.ink, anchor: 'start' })
      + (note ? text(x + 16, y + 48, note, { size: 14, anchor: 'start' }) : ''),
    /** A part: a name, and one or more short lines. `strong` is for the one part that decides. */
    box(x, y, w, h, title, lines = [], strong = false) {
      const top = y + h / 2 - (lines.length * 20) / 2 + 6;
      return rect(x, y, w, h, strong ? c.draftFill : c.sheet, strong ? c.draftLine : c.control, 12)
        + text(x + w / 2, top, title, { size: 17, weight: 650, fill: strong ? c.onDraft : c.ink })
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

function overview({ c, area, box, arrow, label, wrap }) {
  const H = 84, row = (i) => 88 + i * 128, mid = (i) => row(i) + H / 2;
  return wrap(1000, 588, 'The designer and the builder run on your computer. The phone app has an online part and an offline part, and everything in the offline part goes through the gateway.', [
    area(0, 0, 236, 448, 'Your computer'),
    area(300, 0, 700, 588, 'Your phone: MiniApps'),
    area(316, 44, 208, 528, 'Online part', '', c.sheetInset),
    area(580, 44, 404, 528, 'Offline part: no internet', '', c.sheetInset),

    box(16, row(0), 204, H, '1. Designer', ['asks and draws']),
    box(16, row(1), 204, H, '2. Builder', ['writes the app']),
    box(16, row(2), 204, H, 'Checks, signing', ['signed if you approve']),
    box(16, row(3), 204, H, 'Outside services', ['such as the weather']),
    box(332, row(0), 176, row(2) + H - row(0), 'Studio', ['the chat where', 'you make apps']),
    box(332, row(3), 176, H, 'Fetching', ['gets information']),
    box(596, row(0), 124, row(3) + H - row(0), 'Gateway', ['access', 'limits', 'history', 'undo'], true),
    box(804, row(0), 164, H, 'LFM3 1.7B', ['the model']),
    box(804, row(1), 164, H, '3. Assistant', ['search, checks']),
    box(804, row(2), 164, H, 'Mini-apps', ['in a sandbox']),
    box(804, row(3), 164, H, 'Saved items', ['only on the phone']),

    arrow([[332, mid(0) - 12], [220, mid(0) - 12]]), label(268, mid(0) - 20, 'wishes'),
    arrow([[220, mid(0) + 12], [332, mid(0) + 12]]), label(268, mid(0) + 30, 'drafts'),
    arrow([[118, row(0) + H], [118, row(1)]]), label(128, row(0) + H + 27, 'agreed plan', 'start'),
    arrow([[106, row(1) + H], [106, row(2)]]), label(96, row(1) + H + 27, 'files', 'end'),
    arrow([[130, row(2)], [130, row(1) + H]]), label(140, row(1) + H + 27, 'problems', 'start'),
    arrow([[220, mid(2)], [332, mid(2)]]), label(268, mid(2) - 26, 'signed'), label(268, mid(2) - 9, 'app'),
    arrow([[508, mid(2)], [596, mid(2)]]), label(552, mid(2) - 9, 'install'),
    arrow([[332, mid(3)], [220, mid(3)]], true), label(268, mid(3) - 9, 'internet'),
    arrow([[596, mid(3)], [508, mid(3)]], true), label(552, mid(3) - 26, 'if you'), label(552, mid(3) - 9, 'allow it'),
    arrow([[886, row(0) + H], [886, row(1)]], true),
    arrow([[804, mid(1)], [720, mid(1)]], true), label(762, mid(1) - 9, 'tool calls'),
    arrow([[804, mid(2)], [720, mid(2)]], true), label(762, mid(2) - 9, 'requests'),
    arrow([[720, mid(3)], [804, mid(3)]], true), label(762, mid(3) - 9, 'read, save'),
  ]);
}

function builder({ box, arrow, label, wrap }) {
  const W = 168, x = (i) => i * 208, H = 96;
  const steps = [['Plan and tests', ['a test for each', 'agreed statement']], ['App and tools', ['tests are locked', 'before any code']], ['Widget, listing', ['from the', 'finished app']], ['Safety', ['another AI', 'reads it all']], ['You approve', ['then it', 'is signed']]];
  return wrap(1000, 268, 'The builder works in three steps. Code checks each step and sends problems back. Then another AI checks for harm, and you approve.', [
    ...steps.map(([title, lines], i) => box(x(i), 0, W, H, title, lines)),
    ...[0, 1, 2, 3].map((i) => arrow([[x(i) + W, H / 2], [x(i + 1), H / 2]])),
    ...[0, 1, 2].flatMap((i) => [
      arrow([[x(i) + W / 2 - 14, H], [x(i) + W / 2 - 14, 184]]), label(x(i) + W / 2 - 24, 145, 'hands in', 'end'),
      arrow([[x(i) + W / 2 + 14, 184], [x(i) + W / 2 + 14, H]]), label(x(i) + W / 2 + 24, 145, 'problems', 'start'),
    ]),
    box(0, 184, x(2) + W, 84, 'Checks, in code', ['A step is done only when it passes. New tests must first fail on an empty app.'], true),
  ]);
}

function assistant({ box, arrow, label, wrap }) {
  const W = 140, x = (i) => i * 172, Y = 100, H = 88, mid = Y + H / 2;
  const steps = [['You type', ['a request']], ['Tool search', ['finds up to', '8 tools']], ['Model', ['proposes', 'one call']], ['Checks', ['in code']], ['Gateway', ['access, limits'], true], ['Saved', ['and shown,', 'with Undo']]];
  const top = (i) => x(i) + W / 2;
  return wrap(1000, 324, 'A request goes through the tool search, the model, the checks and the gateway. A wrong call goes back to the model once, and an unclear one becomes a question to you.', [
    ...steps.map(([title, lines, strong], i) => box(x(i), Y, W, H, title, lines, strong)),
    ...[0, 1, 2, 3, 4].map((i) => arrow([[x(i) + W, mid], [x(i + 1), mid]])),
    arrow([[top(3), Y], [top(3), 64], [top(2) + 20, 64], [top(2) + 20, Y]]), label((top(2) + 20 + top(3)) / 2, 55, 'wrong: one retry'),
    arrow([[top(4), Y], [top(4), 24], [top(2) - 20, 24], [top(2) - 20, Y]]), label((top(2) + top(4)) / 2, 15, 'only when the model has to read an item first'),
    arrow([[top(3), Y + H], [top(3), 248]]), label(top(3) + 12, 223, 'unclear, or two items fit', 'start'),
    box(x(3), 248, W, 72, 'Asks you', ['one question']),
  ]);
}

for (const [name, draw] of Object.entries({ overview, builder, assistant })) {
  for (const mode of ['light', 'dark']) writeFileSync(new URL(`${name}-${mode}.svg`, import.meta.url), draw(sheet(mode)));
}
