import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { Inspector } from '../src/browser/layout.ts';
import { drawScreens } from '../src/browser/pictures.ts';
import { drawn, house, houseCss } from '../src/mockup/house.ts';
import { tidyHtml } from '../src/mockup/tidy.ts';
import { designerRules, dressed, OWN } from '../src/mockup/looks.ts';
import { numbered } from '../src/mockup/lines.ts';
import { mistakes } from '../src/mockup/mistakes.ts';
import { approved } from '../src/mockup/mockup.ts';
import { AppChecker } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { openBrowser } from './fixtures.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());

const screen = (html: string) => [{ id: 'home', title: 'Home', html }];

test('one file gives the values, the rules the designer reads, and the limits that are checked', async () => {
  const { values, limits, rules } = await house();
  assert.match(values, /--accent:\s*#[0-9A-F]{6}/i);
  assert.ok(limits.ownObjects >= 1 && limits.smallestText >= 12);
  const instructions = await designerRules();
  assert.ok(!instructions.includes('{{house}}'));
  assert.ok(
    instructions.includes(rules.split('\n').find((line) => line.startsWith('**'))!),
    'the designer reads the rules of DESIGN.md',
  );
  const css = await dressed({ css: '.x-hole{border-radius:50%}' }, OWN);
  assert.ok(css.includes(values.trim().split('\n')[1]!.trim()), 'a draft wears the values of DESIGN.md');
  assert.ok(css.indexOf('.x-hole') > css.indexOf('.tile{'), 'what an app adds comes after the parts');
  for (const name of ['Geist', 'Geist Mono', 'IBM Plex Serif', 'Doto'])
    assert.match((await houseCss()) + css, new RegExp(`font-family: '${name}'`), `${name} is loaded`);
});

test('an instrument is drawn from one line, exactly', () => {
  const dots = drawn('<figure data-draw="dots" data-of="30" data-done="12" data-mark="13"></figure>');
  assert.equal(dots.match(/<circle/g)?.length, 30);
  assert.equal(dots.match(/class="on"/g)?.length, 12);
  assert.equal(dots.match(/class="hot"/g)?.length, 1);
  assert.match(dots, /viewBox="0 0 70 50"/, 'thirty days stand in weeks');
  const ring = drawn(
    '<figure id="r" data-draw="ring" data-at="18" data-of="30"><span class="figure">12</span></figure>',
  );
  assert.match(
    ring,
    /^<figure id="r" data-draw="ring"[^>]*><svg[\s\S]*<div class="in"><span class="figure">12<\/span><\/div><\/figure>$/,
    'what was written inside stays, on top',
  );
  assert.equal(
    drawn('<figure data-draw="bars" data-values="3,0,6" data-mark="3"></figure>').match(/<rect/g)?.length,
    5,
    'an empty day has a track and no bar',
  );
  assert.equal(drawn('<figure data-draw="week" data-done="1,2" data-mark="3"></figure>').match(/<li/g)?.length, 7);
});

test("an instrument can't be made to draw without end, or to carry markup", () => {
  assert.equal(drawn('<figure data-draw="dots" data-of="999999"></figure>').match(/<circle/g)?.length, 400);
  assert.match(
    drawn('<figure data-draw="week" data-names="a&amp;b/,c"></figure>'),
    /<li>aam<\/li><li>c<\/li>/,
    'a name is up to three letters',
  );
  const plain = '<figure><img alt="" src="data:image/png;base64,AA"></figure><figure data-draw="pie"></figure>';
  assert.equal(drawn(plain), plain, 'other figures are left alone');
});

test('a drawing that leaves the house style is sent back with the reason', async () => {
  const { limits } = await house();
  const check = (css: string, html = '<main class="page"><h1 id="t">Home</h1></main>') =>
    mistakes({ screens: screen(html), css, look: OWN, limits });
  assert.deepEqual(
    check(
      '.x-ticket{border-radius:28px;background:var(--sheet)}.x-ticket-hole{border-radius:50%}:root{--accent:#2F6FED}',
    ),
    [],
  );
  assert.match(check('.tile{border-radius:0}')[0]!, /can't restyle "\.tile"/);
  assert.match(check('.x-a{color:red}.x-b{color:red}.x-c{color:red}.x-d{color:red}')[0]!, /4 objects/);
  assert.match(check('.x-a{background:#123456;color:#abcdef;border-color:#fedcba}')[0]!, /3 colors/);
  assert.match(check('.x-a{font-size:10px}')[0]!, /10px is too small/);
  assert.match(check('', '<figure data-draw="pie"></figure>')[0]!, /no instrument "pie"/);
  assert.match(
    check(
      '',
      '<i class="mark"></i><b class="tag hot">a</b><button class="hot">b</button><div class="tile accent"></div>',
    )[0]!,
    /color in more than/,
  );
  assert.deepEqual(
    mistakes({ screens: screen('<p>Hi</p>'), css: '.tile{border-radius:0}', look: OWN }),
    [],
    'without limits, as for an old conversation, nothing of this is checked',
  );
});

test('an icon is called by name, and the gallery shows every part without a mistake', async () => {
  const { gallery } = await import('../src/mockup/gallery.ts');
  assert.match(
    drawn('<button class="round"><i data-icon="plus" class="big" id="add"></i></button>'),
    /<svg class="icon big" id="add" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14"\/><\/svg>/,
  );
  assert.equal(drawn('<i data-icon="unicorn"></i>'), '<i data-icon="unicorn"></i>');
  assert.match(
    mistakes({
      screens: screen('<i data-icon="unicorn"></i>'),
      css: '',
      look: OWN,
      limits: (await house()).limits,
    })[0]!,
    /no icon "unicorn"/,
  );
  const limits = (await house()).limits,
    pots =
      '<div class="tile x-pot"></div><div class="tile x-jar"></div><button class="main x-go"></button><p class="x-a"></p><p class="x-b"></p><p class="x-c"></p>';
  assert.deepEqual(
    mistakes({
      screens: screen(pots),
      css: '.x-pot{border-radius:12px}.x-jar{gap:0}.x-go{min-height:64px}.x-a{gap:1px}.x-b{gap:1px}.x-c{gap:1px}',
      look: OWN,
      limits,
    }),
    [],
    'a part can be changed with a class of its own, besides three free objects',
  );
  assert.match(
    mistakes({ screens: screen(pots), css: '.tile{border-radius:12px}', look: OWN, limits })[0]!,
    /can't restyle/,
  );
  assert.match(
    mistakes({
      screens: screen(pots),
      css: '.x-pot input::-webkit-datetime-edit{opacity:0}',
      look: OWN,
      limits,
    }).join(),
    /inside the browser's own date field/,
  );
  assert.deepEqual(
    mistakes({ screens: screen(pots), css: '.x-pot::-webkit-slider-thumb{width:8px}', look: OWN, limits }),
    [],
    'a slider is drawn the same on the phone',
  );
  // One thing the app draws is one object, however many pieces it is made of.
  const pot =
    '<div class="x-pot"><i class="x-rim"></i><i class="x-soil"></i><i class="x-water"></i><svg class="x-leaf"><path class="x-stem"/></svg><span class="label">Fern</span></div>';
  const made = (names: string[]) => names.map((n) => `.x-${n}{gap:1px}`).join('');
  assert.deepEqual(
    mistakes({
      screens: screen(`${pot}<p class="x-shelf"></p><p class="x-sun"></p>`),
      css: made(['pot', 'rim', 'soil', 'water', 'leaf', 'stem', 'shelf', 'sun']),
      look: OWN,
      limits,
    }),
    [],
    'pieces inside an object belong to it',
  );
  assert.match(
    mistakes({
      screens: screen(`${pot}<p class="x-shelf"></p><p class="x-sun"></p><i class="x-rim"></i><p class="x-moon"></p>`),
      css: made(['pot', 'rim', 'shelf', 'sun', 'moon']),
      look: OWN,
      limits,
    })[0]!,
    /5 objects.*x-rim/,
    'a piece that also stands alone is an object',
  );
  assert.match(
    mistakes({
      screens: screen(
        `<div class="x-all">${'abcdefghijkl'
          .split('')
          .map((n) => `<i class="x-${n}"></i>`)
          .join('')}</div>`,
      ),
      css: made(['all', ...'abcdefghijkl'.split('')]),
      look: OWN,
      limits,
    })[0]!,
    /13 class names of its own.*At most 12/,
    'one wrapper around everything is no way around it',
  );
  const page = await gallery();
  assert.ok(
    !/data-icon="|<figure data-draw="[a-z]+"[^>]*><\/figure>/.test(page),
    'every icon and instrument in it is drawn',
  );
  const body = page.slice(page.indexOf('</style>'));
  assert.ok(!body.includes('NaN') && !body.includes('undefined'));
  assert.match(
    drawn('<figure data-draw="glyph" data-rows="X.X/.o./X.X"></figure>'),
    /(<circle class="on"[^>]*>){2}<circle class="hot"[^>]*>(<circle class="on"[^>]*>){2}<\/svg>/,
    'the designer can build its own picture from dots',
  );
});

test('every ready part passes what the finished app is checked for: size, names and contrast', async (t) => {
  const { gallery } = await import('../src/mockup/gallery.ts');
  const browser = await openBrowser();
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
  await page.setContent(await gallery());
  // The build may not change these parts, so it could never mend them.
  assert.deepEqual(await (await Inspector.open(page)).accessibility(), []);
  const small = await page.evaluate(() =>
    [...document.querySelectorAll<HTMLElement>('button, input, select, textarea, summary')]
      .filter((e) => e.checkVisibility())
      .flatMap((e) => {
        const target = e.closest('label') ?? e,
          { width, height } = target.getBoundingClientRect();
        return width < 47.5 || height < 47.5
          ? [
              `${target.parentElement!.className} > ${target.tagName}.${target.className} ${Math.round(width)}x${Math.round(height)}`,
            ]
          : [];
      }),
  );
  assert.deepEqual(small, []);
});

test('every kind of field has an edge that weak eyes can see, by day, by night and on a tile', async () => {
  const fields =
    '<label class="search"><i data-icon="search"></i><input placeholder="Search"></label><label class="field">What<input placeholder="Flowers"></label><label class="field">Kind<select><option>Novel</option></select></label><textarea aria-label="Notes" placeholder="Notes"></textarea>';
  const inside = '<label class="field">Now<input value="Tea"></label>';
  const css = await dressed({ css: '' }, OWN);
  const browser = await openBrowser();
  try {
    for (const kind of ['page', 'page dark']) {
      const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
      await page.setContent(
        `<style>*{box-sizing:border-box}${css}</style><main class="${kind}">${drawn(fields)}<div class="card">${inside}</div><div class="grid"><div class="tile accent">${inside}</div><div class="tile ink">${inside}</div><div class="tile paper">${inside}</div></div></main>`,
      );
      assert.deepEqual(
        (await (await Inspector.open(page)).measure(true)).filter((p) => /pale/.test(p)),
        [],
        kind,
      );
      await page.close();
    }
  } finally {
    await browser.close();
  }
});

test('a form in the agreed design, built exactly as it was drawn, passes the checks of a real app', async () => {
  const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
  const { design } = await approved(
    {
      id: 'v1',
      name: 'One',
      description: 'Plain.',
      look: OWN,
      screens: screen('<main class="page"><h1>Book shelf</h1></main>'),
      app: numbered({ summary: 'A list.', statements: ['a', 'b', 'c'], assumptions: [] }),
      pictures: [],
    },
    {},
  );
  const r = await new AppChecker({ identity: { id: 'dev.miniapp.made.books', versionCode: 1 } }).check(
    withFiles(books, {
      'src/design.css': design,
      'src/App.tsx': `import './design.css';
import { useEffect, useState } from 'react';
import { addBook, allBooks, type SavedBook } from './books';
import { onRecordsChanged } from './kit/host';
export function App() {
  const [books, setBooks] = useState<SavedBook[]>();
  const [title, setTitle] = useState('');
  const [problem, setProblem] = useState('');
  const load = () => allBooks().then(setBooks);
  useEffect(() => void load(), []);
  useEffect(() => onRecordsChanged(() => void load()), []);
  const add = async () => { try { await addBook(title.trim()); setTitle(''); setProblem(''); await load(); } catch (e) { setProblem((e as Error).message); } };
  return <main className="page"><header className="top"><h1>Book shelf</h1></header><label className="field">Title<input value={title} onChange={(e) => setTitle(e.target.value)} /></label>
    <button className="main long" onClick={() => void add()}>Add</button>{problem && <p role="alert">{problem}</p>}{books?.length ? <p>{books.length} books</p> : <p>No books yet.</p>}
    <ul className="card">{books?.map((b) => <li className="row" key={b.id}><div>{b.data.title}</div></li>)}</ul></main>;
}`,
      'scenario.json': books.get('scenario.json')!.toString().replace('Added 15 July', 'Small Rivers'),
    }),
  );
  assert.deepEqual(
    r.problems.map((p) => p.message),
    [],
  );
});

test('nothing that can be seen in the ready parts is lost on the way to the build', async () => {
  const { PARTS } = await import('../src/mockup/gallery.ts');
  // On one page, the bar at the bottom would cover the message that comes up there.
  const css = `${await dressed({ css: '' }, OWN)}.nav,.toast,.scrim{position:static!important}`;
  const words = (html: string) =>
    html
      .replace(/<[^>]*>/g, ' ')
      .split(/\s+/)
      .filter(Boolean)
      .sort();
  for (let i = 0; i < PARTS.length; i += 4) {
    const html = PARTS.slice(i, i + 4)
      .map(([, , part]) => tidyHtml(part, new Map()))
      .join('');
    const { seen, problems } = await drawScreens(
      [{ id: 'home', html: `<main class="page">${html}</main>` }],
      css,
      new AbortController().signal,
    );
    assert.deepEqual(problems, []);
    assert.deepEqual(words(seen[0]!), words(drawn(html)));
  }
});

test('a value that the kit and the house style both name is the same kind of thing in both', async () => {
  const values = (css: string) =>
    new Map(
      [...css.matchAll(/^\s*--([\w-]+):\s*([^;]+);/gm)].map(
        (m) => [m[1]!, /^(?:#|rgb|oklch|color|var\(--(?:ink|sheet|board))/.test(m[2]!) ? 'color' : 'other'] as const,
      ),
    );
  const read = (path: string) => readFile(join(import.meta.dirname, '../template', path), 'utf8');
  const kit = values(await read('src/kit/theme.css')),
    own = values(await read('DESIGN.md'));
  assert.ok(kit.size > 5 && own.size > 5);
  assert.deepEqual(
    [...own].filter(([name, kind]) => kit.has(name) && kit.get(name) !== kind).map(([name]) => name),
    [],
    'an app has both, and the house value wins',
  );
});

test('a design whose own rules take the edge off a field is sent back, by day and by night', async () => {
  const form = (id: string) => [
    {
      id,
      html: '<main class="page"><h1>Add a book</h1><label class="field x-form">Title<input class="x-in" placeholder="Moss"></label></main>',
    },
  ];
  const flaws = async (css: string) =>
    (await drawScreens(form('add'), await dressed({ css }, OWN), AbortSignal.timeout(60_000))).flaws!.join('\n');
  assert.equal(await flaws(''), '');
  for (const css of ['.x-in.x-in.x-in{border:0}', '.x-form input.x-in.x-in{border-color:#eee}'])
    assert.match(await flaws(css), /The edge of input .*is too pale/, css);
  assert.match(
    await flaws(
      '.x-in.x-in.x-in{border-color:#777}@media(prefers-color-scheme:dark){.x-in.x-in.x-in{border-color:#eee}}',
    ),
    /By night.*too pale/,
  );
});
