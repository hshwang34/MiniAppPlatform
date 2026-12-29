// The design the person agreed to wins: the app keeps its file, uses it, and shows what the draft showed.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { AppChecker, type CheckerOptions } from '../src/check.ts';
import { OWN } from '../src/mockup/looks.ts';
import { approved, numbered, type Version } from '../src/mockup/mockup.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect } from '../src/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const version = (...screens: [string, string][]): Version => ({
  id: 'v1', name: 'One', description: 'Plain.', look: OWN, screens: screens.map(([title, html], i) => ({ id: `s${i}`, title, html })),
  app: numbered({ summary: 'A list.', statements: ['a', 'b', 'c'], assumptions: [] }), pictures: [],
});
const HOME = '<main class="page"><header class="top"><h1>Book shelf</h1></header><button class="main long">Add</button><ul class="card"><li class="row"><div>Night Trains</div></li></ul></main>';
const { design, layout } = await approved(version(['Home', HOME]), {});
const agreed = { css: design, html: layout.html };

/** The books app without its field, built from the parts of the draft and from nothing else. */
const app = (more = '', kind = 'page') => `import './design.css';
import { useEffect, useState } from 'react';
import { addBook, allBooks, type SavedBook } from './books';
import { onRecordsChanged } from './kit/host';
export function App() {
  const [books, setBooks] = useState<SavedBook[]>();
  const [problem, setProblem] = useState('');
  const load = () => allBooks().then(setBooks);
  useEffect(() => void load(), []);
  useEffect(() => onRecordsChanged(() => void load()), []);
  return <main className="${kind}"><header className="top"><h1>Book shelf</h1></header>
    {problem && <p role="alert">{problem}</p>}<button className="main long" onClick={() => void addBook('Small Rivers').then(load, (e: Error) => setProblem(e.message))}>Add</button>${more}
    {books?.length ? <p>{books.length} books</p> : <p>No books yet.</p>}
    <ul className="card">{books?.map((b) => <li className="row" key={b.id}><div>{b.data.title}</div></li>)}</ul></main>;
}`;
const scenario = (() => {
  const s = JSON.parse(books.get('scenario.json')!.toString().replace('Added 15 July', 'Small Rivers')) as { scenarios: { steps: { do: string }[] }[] };
  s.scenarios[0]!.steps = s.scenarios[0]!.steps.filter((x) => x.do !== 'type');
  return JSON.stringify(s);
})();
async function check(files: Record<string, string>, options: Partial<CheckerOptions> = { agreed }) {
  const r = await new AppChecker({ identity: { id: 'dev.miniapp.made.books', versionCode: 1 }, ...options })
    .check(withFiles(books, { 'src/design.css': design, 'src/App.tsx': app(), 'scenario.json': scenario, ...files }));
  return { ...r, text: r.problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}
const refused = async (files: Record<string, string>, problem: RegExp, options?: Partial<CheckerOptions>) => {
  const r = await check(files, options);
  assert.ok(!r.passed, 'passed every check');
  assert.match(r.text, problem);
};

test('an app built as drawn passes, also when the agreed design has one look by day and by night', async () => {
  const r = await check({});
  assert.ok(r.passed, r.text);
  await refused({}, /dark mode/, {});
});

test('an agreed design that does change at night must still get darker', async () => {
  await refused({ 'src/own.css': '@media (prefers-color-scheme: dark) { .page { background: #fff; color: #111; } }\n@media (prefers-color-scheme: light) { .page { background: #ddd; color: #111; } }', 'src/App.tsx': app().replace("import './design.css';", "import './design.css';\nimport './own.css';") }, /dark mode/);
});

test('the file of the agreed design can\'t be another one', async () => {
  await refused({ 'src/design.css': '.page { padding: 1px; }' }, /src\/design\.css is not the design the person agreed to/);
});

test('an app that never uses the agreed design is refused', async () => {
  await refused({ 'src/App.tsx': books.get('src/App.tsx')!.toString(), 'scenario.json': books.get('scenario.json')!.toString() }, /agreed design is not used/);
  await refused({ 'src/App.tsx': app().replaceAll(/className="[^"$]*"/g, '') }, /agreed design is not used/);
});

test('an app that leaves out what the draft shows is refused, and says what is missing', async () => {
  const drawn = await approved(version(
    ['Home', HOME.replace('</main>', '<button class="quiet">Sort by author</button><button class="quiet">Reading goals</button></main>')],
    ['Goals', '<main class="page"><header class="top"><h1>Reading goals</h1></header><button class="main long">Set a goal</button></main>'],
  ), {});
  const with2 = { agreed: { css: drawn.design, html: drawn.layout.html } };
  await refused({ 'src/design.css': drawn.design }, /draft.*"Goals".*Reading goals.*Set a goal/s, with2);
  // Reached by a scenario, the second screen counts.
  const goals = `{goals ? <section><h2>Reading goals</h2><button className="main long">Set a goal</button></section> : <button className="quiet" onClick={() => setGoals(true)}>Reading goals</button>}<button className="quiet">Sort by author</button>`;
  const whole = app(goals).replace("const [problem, setProblem] = useState('');", "const [problem, setProblem] = useState('');\n  const [goals, setGoals] = useState(false);");
  const s = JSON.parse(scenario) as { scenarios: object[] };
  s.scenarios.push({ name: 'The goals open', data: 'examples', steps: [{ do: 'tap', role: 'button', name: 'Reading goals' }, { do: 'expectText', text: 'Set a goal' }] });
  const r = await check({ 'src/design.css': drawn.design, 'src/App.tsx': whole, 'scenario.json': JSON.stringify(s) }, with2);
  assert.ok(r.passed, r.text);
});

// A draft is made of house parts, and the app must pass the layout checks. So every part must pass them by itself,
// or an app built exactly as drawn would be refused.
async function partProblems(t: TestContext): Promise<string[]> {
  const { chromium } = await import('playwright');
  const { readFile } = await import('node:fs/promises');
  const { gallery } = await import('../src/mockup/gallery.ts');
  const { Inspector } = await import('../src/browser/layout.ts');
  const { KIT_FOLDER } = await import('../src/browser/pictures.ts');
  // As in a built app: the kit's values come first, and the design's rules win over them.
  const theme = await readFile(join(KIT_FOLDER, 'theme.css'), 'utf8');
  const page = await gallery();
  const parts = [...page.matchAll(/<h3>(.*?) <em>.*?<\/em><\/h3><main class="page">([\s\S]*?)<\/main><main class="page dark">/g)].map((m) => [m[1]!, m[2]!] as const);
  assert.ok(parts.length > 15, 'the gallery lists the parts');
  const browser = await chromium.launch(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' });
  t.after(() => browser.close());
  const found: string[] = [];
  for (const dark of [false, true]) {
    const context = await browser.newContext({ viewport: { width: 360, height: 800 }, colorScheme: dark ? 'dark' : 'light', hasTouch: true });
    const tab = await context.newPage();
    for (const [name, html] of parts) {
      // Shown alone, the parts that float over a screen stand in the page, as in the gallery.
      await tab.setContent(`<!doctype html><html lang="en"><head><meta name="viewport" content="width=device-width"><title>Part</title><style>@layer theme, base, components, utilities;@layer theme{${theme}}@layer base{*{box-sizing:border-box}body{margin:0}}</style><style>${design.replace(/@import [^;]+;\n/g, '')}.scrim,.nav,.toast{position:static}</style></head><body><div id="root"><main class="page">${html}</main></div></body></html>`);
      const inspector = await Inspector.open(tab);
      for (const problem of [...await inspector.measure(), ...await inspector.accessibility()]) found.push(`${name}, ${dark ? 'dark' : 'light'}: ${problem}`);
    }
    await context.close();
  }
  // A button with only an icon and a field get their names from the app that uses them, not from the style.
  return found.filter((p) => !/Buttons must have discernible text|Form elements must have labels/.test(p));
}

test('every part of the house style passes all layout checks of an app, by day and by night', async (t) => {
  assert.deepEqual(await partProblems(t), []);
});

test('every field has an edge that can be seen in the design.css a builder is given: in all benchmark drawings and in every look', async (t) => {
  const { chromium } = await import('playwright');
  const { readFile } = await import('node:fs/promises');
  const { BRIEFS, handOver } = await import('../src/benchmark/briefs.ts');
  const { Inspector } = await import('../src/browser/layout.ts');
  const { KIT_FOLDER } = await import('../src/browser/pictures.ts');
  const { dressed, lookOf, THEMES } = await import('../src/mockup/looks.ts');
  const theme = await readFile(join(KIT_FOLDER, 'theme.css'), 'utf8');
  const fields = '<label>Title<input></label><label>Kind<select><option>Novel</option></select></label><textarea aria-label="Notes"></textarea>';
  const designs: [name: string, css: string, screens: string[]][] = [];
  for (const brief of BRIEFS) if (brief.draft) designs.push([brief.id, (await handOver(brief)).design!, brief.draft.screens.map((s) => s.html)]);
  assert.ok(designs.length >= 10 && designs.some(([, , screens]) => /<input|<textarea|<select/.test(screens.join())), 'there are drawings with fields');
  for (const name of Object.keys(THEMES) as (keyof typeof THEMES)[]) designs.push([name, await dressed({}, lookOf(name), true), [`<main><h1>Book shelf</h1>${fields}<div class="card">${fields}</div></main>`]]);
  // The app may put a form beside the page, such as in a dialog of its own.
  designs.push(['beside the page', design, [`<main class="page"><h1>Book shelf</h1></main><dialog open style="position:static">${fields}</dialog>`]]);
  const browser = await chromium.launch(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' });
  t.after(() => browser.close());
  const pale: string[] = [];
  for (const colorScheme of ['light', 'dark'] as const) {
    const context = await browser.newContext({ viewport: { width: 360, height: 800 }, colorScheme, hasTouch: true });
    const tab = await context.newPage();
    for (const [name, css, screens] of designs) for (const html of screens) {
      await tab.setContent(`<!doctype html><html lang="en"><head><meta name="viewport" content="width=device-width"><title>Screen</title><style>@layer theme, base, components, utilities;@layer theme{${theme}}@layer base{*{box-sizing:border-box}body{margin:0}}</style><style>${css.replace(/@import [^;]+;\n/g, '')}</style></head><body><div id="root">${html}</div></body></html>`);
      for (const problem of await (await Inspector.open(tab)).measure()) if (/too pale/.test(problem)) pale.push(`${name}, ${colorScheme}: ${problem}`);
    }
    await context.close();
  }
  assert.deepEqual(pale, []);
});
