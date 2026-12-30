import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { KIT_FOLDER } from '../browser/pictures.ts';
import { drawn, GLYPH_NAMES, house, ICON_NAMES } from './house.ts';
import { dressed, OWN } from './looks.ts';
import { withFonts } from './tap.ts';
import { tidyHtml } from './tidy.ts';

/**
 * Every part of the house style on one page, by day and by night: `node src/mockup/gallery.ts out.html`. It is drawn from
 * the same style sheet and the same code as a draft, so what is here is what the designer can use.
 */
const icon = (name: string) => `<i data-icon="${name}"></i>`;
/** Where each group comes from: studied in the reference screens, or made up by us from the rules. */
const FROM: Record<string, string> = {
  'The four voices': 'seen',
  'Key figures': 'seen',
  'By name': 'imagined from the rules',
  'Buttons': 'seen',
  'Bar and stepper': 'bar seen, stepper imagined',
  'Segments, chips, picks': 'segments and picks seen, chips imagined',
  'Switch, tick, one of many, rating, slider': 'switch and slider seen, the rest imagined',
  'Fields': 'search seen, the rest imagined',
  'Tiles': 'seen',
  'Card of rows': 'seen',
  'Fold-out, notice, empty': 'notice seen, the rest imagined',
  'Sheet and dialog': 'sheet seen, dialog imagined',
  'People, pictures, time': 'imagined from the rules',
  'Top, tabs, pages, nav, toast': 'top and nav seen, the rest imagined',
  'Dots, ring, dial': 'seen',
  'Bars, line, wave': 'seen',
  'Track, steps, split, week': 'week and track seen, the rest imagined',
  'A panel of thin-line drawings': 'seen',
  'Dome, tick ring, dot columns, range, half ring, reel': 'seen',
  'Pictures built from dots': 'seen, pictures our own',
  'Month and clock': 'clock seen, month imagined',
};

export const PARTS: [group: string, name: string, html: string][] = [
  [
    'Words',
    'The four voices',
    '<h1>Sister\'s wedding</h1><h2>Book the band</h2><p>Body text is the sans, at 16. It carries sentences, rows and buttons.</p><p class="soft">Second-rank words are gray.</p><span class="label">a label says what something is</span><span class="figure">263</span><span class="reading">18:40</span><blockquote>A quiet instrument.</blockquote>',
  ],
  [
    'Words',
    'Key figures',
    '<div class="stats"><div class="stat"><b>12</b><span>rides</span></div><div class="stat"><b>7</b><span>best</span></div><div class="stat"><b>4</b><span>in a row</span></div></div>',
  ],
  [
    'Icons',
    'By name',
    `<div class="chips">${ICON_NAMES.map((n) => `<span class="x-g-icon">${icon(n)}<span class="label">${n}</span></span>`).join('')}</div>`,
  ],
  [
    'Actions',
    'Buttons',
    `<button class="main long">Add it</button><div class="between"><button>Plain</button><button class="quiet">Quiet</button><button class="hot">Record</button></div><div class="between"><button class="text">Skip for now</button><button class="round">${icon('plus')}</button><button class="round main">${icon('check')}</button><button class="round big hot">${icon('mic')}</button></div><button class="main long" disabled>Not yet</button>`,
  ],
  [
    'Actions',
    'Bar and stepper',
    `<div class="stepper"><button class="round quiet">${icon('minus')}</button><span class="figure">3</span><button class="round quiet">${icon('plus')}</button></div><footer class="bar"><button class="round">${icon('close')}</button><button class="main">Save</button></footer>`,
  ],
  [
    'Choosing',
    'Segments, chips, picks',
    '<fieldset class="seg"><label><input type="radio" name="s" checked>Day</label><label><input type="radio" name="s">Week</label><label><input type="radio" name="s">Year</label></fieldset><div class="chips"><label class="chip"><input type="checkbox" checked>Bus</label><label class="chip"><input type="checkbox">Train</label><label class="chip"><input type="checkbox">On foot</label></div><fieldset class="picks"><label class="pick"><input type="radio" name="p" checked>Calm</label><label class="pick"><input type="radio" name="p">Fine</label><label class="pick"><input type="radio" name="p">Rough</label></fieldset>',
  ],
  [
    'Choosing',
    'Switch, tick, one of many, rating, slider',
    '<div class="card"><label class="row">Remind me<input type="checkbox" checked></label><label class="row">Share it<input type="checkbox"></label><label class="row">Done<input type="checkbox" class="check" checked></label><label class="row">Morning<input type="radio" name="r" checked></label><label class="row">Evening<input type="radio" name="r"></label></div><fieldset class="stars"><label><input type="radio" name="st"></label><label><input type="radio" name="st"></label><label><input type="radio" name="st" checked></label><label><input type="radio" name="st"></label><label><input type="radio" name="st"></label></fieldset><input type="range" value="60" aria-label="How full">',
  ],
  [
    'Filling in',
    'Fields',
    `<label class="search">${icon('search')}<input placeholder="Search your notes"></label><label class="field">What<input placeholder="Order the flowers"></label><label class="field">Notes<textarea placeholder="Anything to remember"></textarea></label><label class="field">By when<input class="wrong" value="31 June"><span class="error">June has 30 days</span></label>`,
  ],
  [
    'Containers',
    'Tiles',
    '<div class="grid"><div class="tile"><span class="label">steps</span><span class="figure">8.2k</span><i class="mark"></i></div><div class="tile ink"><span class="label">sleep</span><span class="figure">7h</span></div><div class="tile accent"><span class="label">now</span><h2>Bus in 4 min</h2></div><div class="tile small">A</div><div class="tile small">B</div><div class="tile wide"><span class="label">this week</span><figure data-draw="week" data-done="1,2,3" data-mark="4"></figure></div></div>',
  ],
  [
    'Containers',
    'Card of rows',
    `<div class="section">To do<button>All 6</button></div><ul class="card"><li class="row"><div>Book the dress fitting<span class="label">by 15 Jan</span></div><input type="checkbox" class="check"></li><li class="row"><span class="avatar">MK</span><div>Mina<span class="label">bride</span></div><span class="badge hot">2</span></li><li class="row"><div>Speech</div><span class="tag">draft</span><span class="tag ok">safe</span>${icon('forward')}</li></ul>`,
  ],
  [
    'Containers',
    'Fold-out, notice, empty',
    `<details open><summary>What counts as a bingo?</summary><p class="soft">Three in a row, any direction.</p></details><div class="note"><span>Saved on this phone only.</span></div><div class="note assist"><span>Suggested: add the florist</span><button class="text">Add</button></div><div class="empty">${'<i data-icon="note" class="big"></i>'}<h2>Nothing here yet</h2><p>Add the first thing to do.</p><button class="main">Add one</button></div>`,
  ],
  [
    'Containers',
    'Sheet and dialog',
    '<div class="sheet"><h2>New ride</h2><label class="field">Line<input placeholder="38"></label><button class="main long">Start</button></div><div class="dialog"><h2>Delete this card?</h2><p class="soft">It can\'t be brought back.</p><div class="between"><button class="quiet">Keep</button><button class="hot">Delete</button></div></div>',
  ],
  [
    'Display',
    'People, pictures, time',
    '<div class="between"><div class="avatars"><span class="avatar">MK</span><span class="avatar">JH</span><span class="avatar">+3</span></div><span class="avatar big">MK</span></div><div class="columns"><div class="photo square">photo</div><div class="photo square">photo</div></div><ol class="timeline"><li class="on">Dress fitting<span class="label">15 Jan</span></li><li class="hot">Hen weekend<span class="label">1 Apr, next</span></li><li>Speech<span class="label">1 Aug</span></li></ol>',
  ],
  [
    'Moving',
    'Top, tabs, pages, nav, toast',
    `<header class="top"><button class="round">${icon('back')}</button><button class="round">${icon('more')}</button></header><div class="tabs"><button class="on">Cards</button><button>Rides</button><button>Wins</button></div><div class="pages"><i class="on"></i><i></i><i></i></div><div class="toast">Saved<button class="text">Undo</button></div><nav class="nav"><button class="on">Today</button><button>Past</button><button>You</button></nav>`,
  ],
  [
    'Instruments',
    'Dots, ring, dial',
    '<figure data-draw="dots" data-of="120" data-done="46" data-mark="47"></figure><div class="columns"><figure data-draw="ring" data-at="18" data-of="30"><span class="figure">12</span><span class="label">days left</span></figure><figure data-draw="dial" data-at="62" data-of="100"><span class="figure">62</span></figure></div>',
  ],
  [
    'Instruments',
    'Bars, line, wave',
    '<figure data-draw="bars" data-values="3,5,2,8,6,0,4" data-mark="7"></figure><figure data-draw="line" data-values="3,4,3,6,5,8,7,9"></figure><figure data-draw="wave" data-at="0.4"></figure>',
  ],
  [
    'Instruments',
    'Track, steps, split, week',
    '<figure data-draw="track" data-at="3" data-of="8"></figure><figure data-draw="steps" data-of="8" data-at="3"></figure><figure data-draw="split" data-values="5,3,2"></figure><figure data-draw="week" data-done="1,2,4" data-mark="5"></figure>',
  ],
  [
    'Instruments',
    'A panel of thin-line drawings',
    '<div class="grid"><div class="tile round paper"><span class="label">feels like</span><span class="reading">18</span></div><div class="tile"><div><h2>Humidity</h2><span class="label">84%</span></div><figure data-draw="level" data-at="84" data-of="100"></figure></div><div class="tile"><div><h2>Wind</h2><span class="label">24 km/h, south-west</span></div><figure data-draw="compass" data-at="225"></figure></div><div class="tile"><div><h2>Visibility</h2><span class="label">2, poor</span></div><figure data-draw="fan" data-at="2" data-of="5"></figure></div><div class="tile"><div><h2>Daylight</h2><span class="label">8 h 31 min</span></div><figure data-draw="curve" data-at="0.7"></figure></div><div class="tile round"><figure data-draw="ring" data-at="980" data-of="1100"><span class="reading">980</span><span class="label">mb</span></figure></div></div>',
  ],
  [
    'Instruments',
    'Dome, tick ring, dot columns, range, half ring, reel',
    '<div class="grid"><div class="tile"><div><h2>UV index</h2><span class="label">6, high</span></div><figure data-draw="dome" data-at="6" data-of="11"></figure></div><div class="tile"><div><h2>Timer</h2><span class="label">10 of 25 min</span></div><figure data-draw="ticks" data-at="10" data-of="25"></figure></div><div class="tile"><div><h2>This week</h2><span class="label">goal 7 km</span></div><figure data-draw="columns" data-values="3,7,9,4,0,8,5" data-of="10" data-goal="7"></figure></div><div class="tile"><div><h2>Today</h2><span class="label">18 to 27</span></div><figure data-draw="range" data-from="18" data-to="27" data-at="23" data-of="40"></figure></div></div><div class="center"><figure data-draw="half" data-at="17" data-of="100"><span class="figure">17%</span></figure><span class="label">apps optimised</span></div><div class="center"><figure data-draw="reel" data-at="30"></figure><span class="reading">00:05.09</span></div><figure data-draw="wave" data-at="0.6"></figure>',
  ],
  [
    'Instruments',
    'Pictures built from dots',
    `<div class="center"><figure data-draw="glyph" data-name="sun"></figure></div><div class="grid">${GLYPH_NAMES.filter(
      (n) => n !== 'sun',
    )
      .slice(0, 12)
      .map((n) => `<div class="tile small"><figure data-draw="glyph" data-name="${n}"></figure></div>`)
      .join(
        '',
      )}</div><div class="center"><figure data-draw="glyph" data-rows=".XXXXX./X.....X/X.X.o.X/X.....X/.XXXXX."></figure><span class="label">the designer's own, from a grid of dots</span></div>`,
  ],
  [
    'Instruments',
    'Month and clock',
    '<figure data-draw="month" data-days="31" data-start="2" data-done="1,2,5,8,9" data-hot="12" data-mark="23"></figure><figure data-draw="clock" data-time="10:10"></figure>',
  ],
];

export async function gallery(): Promise<string> {
  const [style, theme] = await Promise.all([
    dressed({ css: '.x-g-icon{display:inline-flex;flex-direction:column;align-items:center;gap:6px;width:64px}' }, OWN),
    readFile(join(KIT_FOLDER, 'theme.css'), 'utf8'),
    house(),
  ]);
  const css = await withFonts(`${theme}*{box-sizing:border-box}${style}
body{margin:0;background:#D9D9D9;font-family:var(--sans)}.g{max-width:1320px;margin:0 auto;padding:48px 24px}.g>h1{font-size:44px}.g>h2{margin:56px 0 4px;font:300 28px/1.2 var(--title)}.g>p{max-width:70ch;margin:8px 0 0;color:#444}
.g-row{display:grid;grid-template-columns:repeat(auto-fill,minmax(380px,412px));gap:20px;align-items:start;margin-top:16px}.g-row h3 em{font-style:normal;margin-left:8px;padding:2px 8px;border-radius:999px;background:#0001}.g-row h3{grid-column:1/-1;margin:16px 0 -8px;font:400 13px var(--label);color:#444}
.g .page{min-height:0;border-radius:28px}.g .scrim{position:static}.g .nav,.g .toast{position:static}`);
  const groups = [...new Set(PARTS.map(([group]) => group))];
  const body = groups
    .map(
      (group) =>
        `<h2>${group}</h2>${PARTS.filter(([g]) => g === group)
          .map(([, name, written]) => {
            const html = tidyHtml(written, new Map());
            return `<div class="g-row"><h3>${name} <em>${FROM[name] ?? 'imagined from the rules'}</em></h3><main class="page">${drawn(html)}</main><main class="page dark">${drawn(html).replaceAll(' name="', ' name="night-')}</main></div>`;
          })
          .join('')}`,
    )
    .join('');
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>The house style: every part</title><style>${css.replaceAll('</', '<\\/')}</style></head>
<body><div class="g"><h1>The ready parts</h1><p>Every part a designer can use, in the values they start from, by day and by night, drawn by the same code as a draft. The values and rules are in <code>template/DESIGN.md</code>. Each app sets the values again and draws what is its own.</p>${body}</div></body></html>`;
}

if (import.meta.main) {
  await writeFile(process.argv[2] ?? 'gallery.html', await gallery());
}
