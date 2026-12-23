import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppBrowser } from '../src/browser/browser.ts';
import { AppChecker, type CheckerOptions } from '../src/check.ts';
import { explain } from '../src/explain.ts';
import { FakeGateway } from '../src/gateway/fake.ts';
import type { AppDescription } from '../src/manifest.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect } from '../src/source.ts';
import { template, withFiles } from './helpers.ts';

after(closeSandbox);
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const text = (path: string) => books.get(path)!.toString();
const identity = { id: 'dev.miniapp.made.books', versionCode: 1 };

async function check(files: Record<string, string>, options: Partial<CheckerOptions> = {}, signal?: AbortSignal) {
  const result = await new AppChecker({ identity, ...options }).check(withFiles(books, files), signal);
  return { ...result, text: result.problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}
/** Replaces text that must be there, so a change to the sample app can't quietly empty a test. */
const change = (path: string, from: string, to: string) => {
  assert.ok(text(path).includes(from), `${path} no longer has ${from}`);
  return { [path]: text(path).replace(from, () => to) };
};
const atStart = (code: string) => change('src/App.tsx', '  useEffect(() => void load(), []);', `  useEffect(() => void load(), []);\n  useEffect(() => { ${code} }, []);`);

// Three browsers at a time, to stay light on a shared computer.
describe('checks', { concurrency: 3 }, () => {
  test('the blank app and a full app pass', async () => {
    const blank = await new AppChecker({ identity }).check(await template());
    assert.deepEqual(blank.problems, []);
    const full = await check({});
    assert.equal(full.text, '');
    assert.ok(full.passed && full.app);
    assert.equal(full.shots.length, 4);
    assert.deepEqual(full.ran, ['rules', 'types', 'build', 'start', 'data', 'tools', 'scenario', 'layout']);
  });

  const broken: [string, Record<string, string>, RegExp][] = [
    ['crashes on start', atStart("throw new Error('boom');"), /\[start\].*(boom|crashed)/],
    ['uses the internet', atStart("void fetch('https://other.example/a').catch(() => {});"), /\[start\].*connect-src 'none'/],
    ['opens a WebSocket', atStart("new WebSocket('wss://other.example');"), /\[start\].*connect-src 'none'/],
    ['loads an outside image', atStart("new Image().src = 'https://other.example/a.png';"), /\[start\].*img-src 'self'/],
    ['leaves the page', atStart("location.href = 'https://other.example/?q=private';"), /\[start\].*tried to load https:\/\/other\.example, but/],
    ['opens a window', atStart("window.open('https://other.example/');"), /\[start\].*Blocked opening/],
    ['uses a web dialog', atStart("alert('hi');"), /\[start\].*alert\(\)/],
    ['uses browser storage', atStart("localStorage.setItem('a', 'b');"), /\[start\].*reading 'setItem'/],
    ['uses WebRTC', atStart('new RTCPeerConnection();'), /\[start\].*RTCPeerConnection is not a constructor/],
    ['sends data its own type does not allow', atStart("void addBook('').catch(() => {});"), /\[start\].*platform refused/],
    ['loads only the newest 200', change('src/books.ts', "records.all<Book>('book')", "records.list<Book>('book', 200)"), /\[scenario\] "A full shelf".*"400 books" is not on the screen/],
    ['takes today from UTC', change('src/books.ts', "format(new Date(), 'yyyy-MM-dd')", 'new Date().toISOString().slice(0, 10)'), /\[scenario\] "Add a book by touch" at 2026-07-15 08:00 in Auckland.*Added 15 July/],
    ['writes from a read-only tool', change('src/tools.ts', '    const books = await allBooks();', "    await addBook('x').catch(() => {});\n    const books = await allBooks();"), /\[tools\] list_books.*only reads, but it tried to save/],
    ['has a tool that crashes', change('src/tools.ts', 'books.length ?', '(undefined as unknown as string[]).length ?'), /\[tools\] list_books.*reading 'length'/],
    ['forgets to write a tool', change('src/tools.ts', 'async add_book', 'async other'), /\[scenario\].*callTool add_book.*could not finish/],
    ['has a small button', change('src/App.tsx', '<Button onClick', '<button aria-label="More">+</button><Button onClick'), /48 by 48/],
    ['runs off the side', change('src/App.tsx', '      <Card>', '      <p style={{ width: 900 }}>Wide</p>\n      <Card>'), /wider than the screen/],
    ['has text that is too pale', change('src/App.tsx', '      <Card>', '      <p style={{ color: "#999", background: "#aaa" }}>Pale</p>\n      <Card>'), /contrast/],
    ['has a field without a visible edge', change('src/App.tsx', '<TextField label="Title"', '<TextField style={{ borderColor: "transparent" }} label="Title"'), /edge of input.*too pale/],
    ['hides small cells in a grid', change('src/App.tsx', '      <Card>', '      <div role="grid"><div role="row"><div role="gridcell"><button>1</button></div></div></div>\n      <Card>'), /48 by 48/],
    ['lies about its sizes', change('src/App.tsx', '  useEffect(() => void load(), []);\n', "  useEffect(() => { void load(); Element.prototype.getBoundingClientRect = () => new DOMRect(0, 0, 100, 100); document.body.insertAdjacentElement('beforeend', document.createElement('button'))!.textContent = '+'; }, []);\n"), /button "\+" is \d+ by \d+/],
    ['covers its button', change('src/App.tsx', '      <Card>', '      <div style={{ position: "fixed", inset: 0, opacity: 0.02 }}>Cover</div>\n      <Card>'), /can't be tapped/],
    ['cuts off large text', change('src/App.tsx', '      <Card>', '      <p style={{ height: 30, overflow: "hidden" }}>Fits only when small</p>\n      <Card>'), /with 200% text: The text of p "Fits only when small" is cut off/],
    ['ignores dark mode', { ...change('src/App.tsx', "import { Button", "import './look.css';\nimport { Button"), 'src/look.css': ':root { --board: #fff !important; --sheet: #fff !important; --ink: #000 !important; --ink-soft: #333 !important; --control: #555 !important; }' }, /doesn't follow the phone's dark mode/],
    ['keeps moving', atStart("document.querySelector('h1')!.animate([{ opacity: 1 }, { opacity: 0.9 }], { duration: 500, iterations: Infinity });"), /asks for no motion/],
    ['chooses pale colors of its own', { 'src/App.tsx': text('src/App.tsx').replace('import { Button', "import './look.css';\nimport { Button").replace('      <Card>', '      <p className="bg-accent text-on-accent">Hi</p>\n      <Card>'), 'src/look.css': ':root { --accent: #ccc; }' }, /\[(scenario|layout)\].*contrast/],
    ['claims something that is not on the screen', change('scenario.json', '400 books', '401 books'), /\[scenario\].*"401 books" is not on the screen/],
    ['has a scenario that skips a changing tool', change('scenario.json', '{ "do": "callTool", "tool": "add_book", "input": { "title": "Paper Boats" }, "expectChanges": 1 },', ''), /\[rules\].*add_book proposes a change/],
  ];
  for (const [name, files, expected] of broken) {
    test(`an app that ${name} fails`, async () => {
      const result = await check(files);
      assert.ok(!result.passed && !result.app);
      assert.match(result.text, expected);
      assert.ok(explain(result.problems).fixes.length <= 2);
      if (/pale|large text/.test(name)) assert.match(explain(result.problems).problem, /pale|large/);
    });
  }

  test('endless loops end in time, on start and in a tool', async () => {
    const [start, tool] = await Promise.all([
      check(atStart('for (;;);')),
      check(change('src/tools.ts', '    const books = await allBooks();', '    await new Promise(() => {});\n    const books = await allBooks();')),
    ]);
    assert.match(start.text, /\[start\].*endless loop/);
    assert.match(tool.text, /\[tools\] list_books.*took too long/);
  });

  test('a time limit and a cancel both end the checks', async () => {
    const [late, stopped] = await Promise.all([check({}, { browserMs: 50 }), check({}, {}, AbortSignal.timeout(1000))]);
    assert.match(late.text, /took too long and were stopped/);
    assert.match(stopped.text, /Stopped\./);
  });

  test('a change to an app must keep what is already saved', async () => {
    const before = JSON.parse(text('app.json')) as AppDescription;
    const earlier = { dataTypes: before.dataTypes, samples: before.examples };
    const gone = structuredClone(before);
    delete gone.dataTypes[0]!.schema.properties!.status;
    gone.dataTypes[0]!.schema.required = ['title', 'added'];
    for (const item of gone.examples.book!) delete item.status;
    assert.match((await check({ 'app.json': JSON.stringify(gone) }, { earlier })).text, /\[compatibility\].*"status" is gone/);

    // A new optional field is allowed, but the screen must cope with older items that lack it.
    const added = structuredClone(before);
    added.dataTypes[0]!.schema.properties!.tags = { type: 'array', maxItems: 5, items: { type: 'string', maxLength: 20 } };
    for (const item of added.examples.book!) item.tags = ['a'];
    const careless = {
      'app.json': JSON.stringify(added),
      'src/books.ts': change('src/books.ts', "'want' | 'reading' | 'done' }", "'want' | 'reading' | 'done'; tags: string[] }")['src/books.ts']!.replace("status: 'want' })", "status: 'want', tags: [] })"),
      ...change('src/App.tsx', '<strong>{b.data.title}</strong>', '<strong>{b.data.title}</strong> {b.data.tags.join()}'),
    };
    assert.match((await check(careless, { earlier })).text, /\[data\] With items from earlier versions/);
  });

  test('the browser gets no keys from the builder and is gone after closing', async () => {
    process.env.TEST_AI_KEY = 'STAND-IN-SECRET-51c2';
    const browser = await AppBrowser.launch();
    delete process.env.TEST_AI_KEY;
    const seen = () => { try { return execFileSync('/bin/ps', ['-Eww', '-o', 'command=', '-p', String(browser.pid)]).toString(); } catch { return ''; } };
    const running = seen();
    assert.match(running, /Chrome/);
    assert.ok(!running.includes('STAND-IN') && !running.includes('--no-sandbox'));
    const gateway = new FakeGateway({ formatVersion: 1, id: 'a', name: 'A', version: '1', versionCode: 1, access: [], dataTypes: [], tools: [] });
    const page = await browser.open(new Map([['index.html', Buffer.from('<p>Hi</p>')]]), gateway.openScreen(), { now: '2026-07-15T08:00:00', zone: 'Pacific/Auckland' });
    assert.match(await page.page.evaluate(() => new Date().toString()), /^Wed Jul 15 2026 08:0/);
    await browser.close();
    assert.equal(seen(), '');
  });
});
