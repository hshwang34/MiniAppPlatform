import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppBrowser } from '../src/browser/browser.ts';
import { AppChecker, type CheckerOptions } from '../src/check/checker.ts';
import { explain } from '../src/build/explain.ts';
import { FakeGateway } from '../src/gateway/fake.ts';
import type { AppDescription } from '../src/app/manifest.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect, WIDGET, writeSource } from '../src/app/source.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const { source: rain } = await collect(join(import.meta.dirname, 'apps/rain'));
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
const tagged = JSON.parse(text('app.json')) as AppDescription;
tagged.dataTypes[0]!.schema.properties!.tags = { type: 'array', maxItems: 5, items: { type: 'string', maxLength: 20 } };
for (const item of tagged.examples.book!) item.tags = ['a'];
const withTags = JSON.stringify(tagged);
const atStart = (code: string) =>
  change(
    'src/App.tsx',
    '  useEffect(() => void load(), []);',
    `  useEffect(() => void load(), []);\n  useEffect(() => { ${code} }, []);`,
  );

// Three browsers at a time, to stay light on a shared computer.
describe('checks', { concurrency: 3 }, () => {
  test('the blank app and a full app pass', async () => {
    // The blank app is no app yet, so it has no listing. Everything else about it passes.
    const blank = await new AppChecker({ identity }).check(await template());
    assert.deepEqual(
      blank.problems.map((p) => p.group),
      ['listing'],
    );
    assert.ok(blank.app);
    const full = await check({});
    assert.equal(full.text, '');
    assert.ok(full.passed && full.app);
    assert.deepEqual(blank.ran.slice(-3), ['layout', 'widget', 'listing']);
    assert.ok(blank.app.web.has('widget.html'));
    assert.equal(full.shots.length, 7);
    assert.deepEqual(
      full.shots.slice(-3).map((shot) => shot.name),
      ['Widget, small', 'Widget, wide', 'Widget, tall'],
    );
    assert.deepEqual(full.ran, [
      'rules',
      'types',
      'build',
      'start',
      'data',
      'tools',
      'scenario',
      'layout',
      'widget',
      'listing',
    ]);
  });

  test('a day in the words of the app passes every check, and the field under them still takes a day', async () => {
    const scenario = JSON.parse(text('scenario.json')) as { scenarios: { steps: object[] }[] };
    scenario.scenarios[0]!.steps.unshift(
      { do: 'expectText', text: 'Pick a day' },
      { do: 'type', label: 'Since', text: '2026-07-10' },
      { do: 'expectText', text: 'Since Friday, 10 July' },
    );
    const day = await check({
      'scenario.json': JSON.stringify(scenario),
      'src/App.tsx': text('src/App.tsx')
        .replace("Notice, Page, TextField } from './kit/ui';", "DayField, Notice, Page, TextField } from './kit/ui';")
        .replace(
          "const [title, setTitle] = useState('');",
          "const [title, setTitle] = useState('');\n  const [day, setDay] = useState('');",
        )
        .replace(
          '        <Button onClick',
          "        <DayField label=\"Since\" value={day} onChange={setDay} shown={day ? `Since ${format(parseISO(day), 'EEEE, d MMMM')}` : 'Pick a day'} />\n        <Button onClick",
        ),
    });
    assert.equal(day.text, '');
    assert.ok(day.passed);
  });

  test('a year of days passes as a picture of months, with every day read and named', async () => {
    const result = await new AppChecker({ identity }).check(rain);
    assert.deepEqual(result.problems, []);
    // The same days as buttons of their own are too small, so the rule still holds.
    const source = rain.get('src/App.tsx')!.toString();
    const cell = '<Fill key={day.getDate()} amount={days.get(iso(day))?.data.amount} className="h-2.5" />';
    assert.ok(source.includes(cell));
    const tiny = source.replace(
      cell,
      '<i key={day.getDate()} role="button" tabIndex={0} aria-label={iso(day)} className="h-2.5 bg-accent" />',
    );
    const small = await new AppChecker({ identity }).check(withFiles(rain, { 'src/App.tsx': tiny }));
    assert.match(small.problems.map((p) => p.message).join(), /48 by 48/);
  });

  const broken: [string, Record<string, string>, RegExp][] = [
    ['crashes on start', atStart("throw new Error('boom');"), /\[start\].*(boom|crashed)/],
    [
      'uses the internet',
      atStart("void fetch('https://other.example/a').catch(() => {});"),
      /\[start\].*connect-src 'none'/,
    ],
    ['opens a WebSocket', atStart("new WebSocket('wss://other.example');"), /\[start\].*connect-src 'none'/],
    [
      'loads an outside image',
      atStart("new Image().src = 'https://other.example/a.png';"),
      /\[start\].*img-src 'self'/,
    ],
    [
      'leaves the page',
      atStart("location.href = 'https://other.example/?q=private';"),
      /\[start\].*tried to load https:\/\/other\.example, but/,
    ],
    ['opens a window', atStart("window.open('https://other.example/');"), /\[start\].*Blocked opening/],
    ['uses a web dialog', atStart("alert('hi');"), /\[start\].*alert\(\)/],
    ['uses browser storage', atStart("localStorage.setItem('a', 'b');"), /\[start\].*reading 'setItem'/],
    ['uses WebRTC', atStart('new RTCPeerConnection();'), /\[start\].*RTCPeerConnection is not a constructor/],
    [
      'sends data its own type does not allow',
      atStart("void addBook('').catch(() => {});"),
      /\[start\].*platform refused/,
    ],
    [
      'loads only the newest 200',
      change('src/books.ts', "records.all<Book>('book')", "records.list<Book>('book', 200)"),
      /\[scenario\] "A full shelf".*"400 books" is not on the screen/,
    ],
    [
      'ignores what the assistant changed',
      {
        'src/App.tsx': text('src/App.tsx')
          .replace("import { onRecordsChanged } from './kit/host';\n", '')
          .replace('  useEffect(() => onRecordsChanged(() => void load()), []);\n', ''),
      },
      /\[data\].*keeps showing old data/,
    ],
    [
      'breaks on an item without its optional field',
      {
        ...change(
          'src/App.tsx',
          '<strong>{b.data.title}</strong>',
          '<strong>{b.data.title}</strong>{b.data.tags!.join()}',
        ),
        ...change(
          'src/books.ts',
          "status: 'want' | 'reading' | 'done' }",
          "status: 'want' | 'reading' | 'done'; tags?: string[] }",
        ),
        'app.json': withTags,
      },
      /\[data\] With items added by the assistant/,
    ],
    [
      'repeats a basic tool',
      change('app.json', ', "basicTools": ["find", "change", "delete"]', ''),
      /\[rules\] add_book does what the platform's own add tool/,
    ],
    [
      'does not say that a field holds dates',
      change('app.json', ', "format": "date"', ''),
      /\[rules\] Data type book\.added holds dates/,
    ],
    [
      'uses a hyphen in a tool name',
      change('app.json', '"name": "add_book"', '"name": "add-book"'),
      /\[rules\].*tools\/1\/name/,
    ],
    [
      'takes today from UTC',
      change('src/books.ts', "format(new Date(), 'yyyy-MM-dd')", 'new Date().toISOString().slice(0, 10)'),
      /\[scenario\] "Add a book by touch" at 2026-07-15 08:00 in Auckland.*Added 15 July/,
    ],
    [
      'writes from a read-only tool',
      change(
        'src/tools.ts',
        '    const books = await allBooks();',
        "    await addBook('x').catch(() => {});\n    const books = await allBooks();",
      ),
      /\[tools\] count_books.*only reads, but it tried to save/,
    ],
    [
      'has a tool that crashes',
      change('src/tools.ts', 'books.length ?', '(undefined as unknown as string[]).length ?'),
      /\[tools\] count_books.*reading 'length'/,
    ],
    [
      'forgets to write a tool',
      change('src/tools.ts', 'async add_book', 'async other'),
      /\[scenario\].*callTool add_book.*could not finish/,
    ],
    [
      'has a small button',
      change('src/App.tsx', '<Button onClick', '<button aria-label="More">+</button><Button onClick'),
      /\[layout\].*48 by 48/,
    ],
    [
      'runs off the side',
      change('src/App.tsx', '      <Card>', '      <p style={{ width: 900 }}>Wide</p>\n      <Card>'),
      /\[layout\].*wider than the screen/,
    ],
    [
      'has text that is too pale',
      change(
        'src/App.tsx',
        '      <Card>',
        '      <p style={{ color: "#999", background: "#aaa" }}>Pale</p>\n      <Card>',
      ),
      /\[layout\].*can hardly be read/,
    ],
    [
      'hides small cells in a grid',
      change(
        'src/App.tsx',
        '      <Card>',
        '      <div role="grid"><div role="row"><div role="gridcell"><button>1</button></div></div></div>\n      <Card>',
      ),
      /\[layout\].*48 by 48/,
    ],
    [
      'lies about its sizes',
      change(
        'src/App.tsx',
        '  useEffect(() => void load(), []);\n',
        "  useEffect(() => { void load(); Element.prototype.getBoundingClientRect = () => new DOMRect(0, 0, 100, 100); document.body.insertAdjacentElement('beforeend', document.createElement('button'))!.textContent = '+'; }, []);\n",
      ),
      /button "\+" is \d+ by \d+/,
    ],
    [
      'covers its button',
      change(
        'src/App.tsx',
        '      <Card>',
        '      <div style={{ position: "fixed", inset: 0, opacity: 0.02 }}>Cover</div>\n      <Card>',
      ),
      /can't be tapped/,
    ],
    [
      'chooses pale colors of its own',
      {
        'src/App.tsx': text('src/App.tsx')
          .replace('import { Button', "import './look.css';\nimport { Button")
          .replace('      <Card>', '      <p className="bg-accent text-on-accent">Hi</p>\n      <Card>'),
        'src/look.css': ':root { --accent: #ccc; }',
      },
      /\[(scenario|layout)\].*can hardly be read/,
    ],
    [
      'claims something that is not on the screen',
      change('scenario.json', '400 books', '401 books'),
      /\[scenario\].*"401 books" is not on the screen\. The screen shows: .*400 books/,
    ],
    [
      'has brackets in a title',
      change('app.json', '"title": "Title"', '"title": "Title (short)"'),
      /\[rules\].*title may have only letters, numbers, spaces.*No brackets/,
    ],
    [
      'has a scenario that skips a changing tool',
      change(
        'scenario.json',
        '{ "do": "callTool", "tool": "add_book", "input": { "title": "Paper Boats" }, "expectChanges": 1 },',
        '',
      ),
      /\[rules\].*add_book proposes a change/,
    ],
  ];
  /** Only the group that a rule belongs to. The apps that pass, above, go through all of them in their order. */
  const alone = (expected: RegExp): Partial<CheckerOptions> => {
    const group = /^\\\[(data|tools|scenario|layout|widget)\\\]/.exec(expected.source)?.[1];
    return group ? { groups: [group as 'layout'] } : {};
  };
  for (const [name, files, expected] of broken) {
    test(`an app that ${name} fails`, async () => {
      const result = await check(files, alone(expected));
      assert.ok(!result.passed && !result.app);
      assert.match(result.text, expected);
      assert.ok(explain(result.problems).fixes.length <= 2);
      if (/pale|large text/.test(name)) assert.match(explain(result.problems).problem, /pale|large/);
    });
  }

  test('a choice that is drawn by its label is tapped where a finger lands, and one that is turned off is not', async () => {
    const pick = (more = '') => ({
      ...change(
        'src/App.tsx',
        '      <Card>',
        `      <label className="block p-4"><input type="radio" name="how"${more} style={{ position: 'absolute', opacity: 0, pointerEvents: 'none' }} />Good night</label>\n      <Card>`,
      ),
      ...change('scenario.json', '"steps": [', '"steps": [{ "do": "tap", "role": "radio", "name": "Good night" }, '),
    });
    assert.doesNotMatch((await check(pick())).text, /Good night"\): /);
    assert.match((await check(pick(' disabled'))).text, /Good night"\): It can't be tapped/);
  });

  // The widget is a page of its own, so each of these apps is otherwise the full app that passes.
  const widget = (...swaps: [from: string, to: string][]) => ({
    [WIDGET]: swaps.reduce((whole, [from, to]) => {
      assert.ok(whole.includes(from), `${WIDGET} no longer has ${from}`);
      return whole.replace(from, () => to);
    }, text(WIDGET)),
  });
  const SAVES: [string, string][] = [
    ["import { allBooks } from './books';", "import { addBook, allBooks } from './books';"],
    [
      '  return { books: await allBooks() };',
      "  await addBook('From the widget');\n  return { books: await allBooks() };",
    ],
  ];
  /** A button for the widget, and the code it runs. */
  const PRESS = (code: string): [string, string][] => [
    // In the free corner, because the small one has no room for one more line.
    [
      LINE,
      `${LINE}        <button data-press="add" aria-label="Add a book" style={{ position: 'fixed', right: 8, top: 8, height: 48, width: 48, borderRadius: 24, background: 'currentColor' }} />\n`,
    ],
    [
      "import { allBooks } from './books';",
      `import { records } from './kit/host';\nimport { addBook, allBooks } from './books';\nexport async function press() { ${code} void addBook; void records; }`,
    ],
  ];
  const LINE = '        <div className="widget-line">{line}</div>\n';
  const EMPTY =
    'import { allBooks } from \'./books\';\nimport type { WidgetProps } from \'./kit/host\';\nexport async function load() { return { books: await allBooks() }; }\nexport function Widget(_: WidgetProps<typeof load>) { return <div className="widget" role="img" aria-label="Three books on the shelf" />; }\n';
  const badWidgets: [string, Record<string, string>, RegExp][] = [
    [
      'saves',
      widget(...SAVES),
      /\[widget\] Widget, small, with the examples: The widget tried to save while it was drawn\. Only `press` may save/,
    ],
    [
      'is blank',
      { [WIDGET]: EMPTY },
      /\[widget\] Widget, small, with the examples: It is blank: nothing in the picture can be told from its background/,
    ],
    [
      'cuts its words off',
      widget([
        LINE,
        `${LINE}        <div style={{ height: 8, overflow: 'hidden', fontSize: 14, lineHeight: '14px' }}>On the shelf</div>\n`,
      ]),
      /\[widget\] Widget, small, with the examples: The words "On the shelf" are cut through at an edge/,
    ],
    [
      'has a button',
      widget([LINE, `${LINE}        <button>Add</button>\n`]),
      /\[widget\] Widget, small, with the examples: It has a control: button "Add"\. .* its only controls are/,
    ],
    [
      'has a button that is too small',
      widget(...PRESS('await addBook("Emma");'), ['height: 48', 'height: 30']),
      /\[widget\].*The button "Add a book" is \d+ by 30\. A finger needs 48 by 48/,
    ],
    [
      'has a button that does nothing',
      widget(...PRESS('')),
      /\[widget\] Widget, small, with the examples: The button "Add a book" saved nothing/,
    ],
    [
      'has a button that fails',
      widget(...PRESS("await addBook('Emma'); throw new Error('Oh no');")),
      /\[widget\].*The button "Add a book" did not work: .*Oh no/,
    ],
    [
      'has a button and no press',
      widget(...PRESS('').slice(0, 1)),
      /\[widget\].*The button "Add a book" did not work: .*no `press`/,
    ],
    [
      'has a button that nobody sees working',
      widget(...PRESS("await records.create('book', { title: 'Emma', added: '2020-01-01', status: 'want' });"), [
        'const { books } = data;',
        'const books = data.books.slice(0, 0);',
      ]),
      /\[widget\].*The button "Add a book" changes nothing that can be seen/,
    ],
    [
      'has words outside its pieces',
      widget(['<div className="widget-label">Shelf</div>', '<div className="widget-label" data-piece>Shelf</div>']),
      /\[widget\].*The words .* reach past the piece they stand in/,
    ],
    [
      'has no spoken description',
      widget([' role="img" aria-label={aloud}', '']),
      /\[widget\] Widget, small, with the examples: Its outermost element needs role="img" and an aria-label/,
    ],
    [
      'says only the name of the app',
      widget(['aria-label={aloud}', 'aria-label="Book shelf"']),
      /\[widget\].*Its spoken description is only "Book shelf"/,
    ],
    [
      'never says that it is drawn',
      widget([
        '  return { books: await allBooks() };',
        '  await new Promise(() => {});\n  return { books: await allBooks() };',
      ]),
      /\[widget\].*It did not say within 4 seconds that it is drawn/,
    ],
    [
      'crashes while it draws',
      widget([
        '  const { books } = data;',
        "  const { books } = data;\n  if (books.length > 100) throw new Error('too many');",
      ]),
      /\[widget\] Widget, small, with 400 items: .*(too many|It could not be drawn)/,
    ],
  ];
  for (const [name, files, expected] of badWidgets) {
    test(`an app whose widget ${name} fails`, async () => {
      const result = await check(files, alone(expected));
      assert.ok(!result.passed && !result.app);
      assert.match(result.text, expected);
      assert.equal(result.ran.at(-1), 'widget');
      assert.equal(explain(result.problems).problem, "Its picture for Home isn't right yet.");
    });
  }

  test('a version from before there were widgets still passes, and new work needs one', async (t) => {
    const old = new Map([...books].filter(([path]) => path !== WIDGET));
    const result = await new AppChecker({ identity }).check(old);
    assert.equal(result.problems.map((p) => p.message).join('\n'), '');
    assert.deepEqual(result.ran, [
      'rules',
      'types',
      'build',
      'start',
      'data',
      'tools',
      'scenario',
      'layout',
      'listing',
    ]);
    assert.ok(!result.app!.web.has('widget.html'), 'no page for a widget that the app does not have');
    const folder = await tempFolder(t);
    await writeSource(old, folder);
    assert.deepEqual((await collect(folder, true)).problems, [], 'a stored version is read as it is');
    assert.match(
      (await collect(folder)).problems.map((p) => p.message).join(),
      /src\/Widget\.tsx is missing\. Every app has a widget/,
    );
  });

  test('endless loops end in time, on start and in a tool', async () => {
    const [start, tool] = await Promise.all([
      check(atStart('for (;;);')),
      check(
        change(
          'src/tools.ts',
          '    const books = await allBooks();',
          '    await new Promise(() => {});\n    const books = await allBooks();',
        ),
      ),
    ]);
    assert.match(start.text, /\[start\].*endless loop/);
    assert.match(tool.text, /\[tools\] count_books.*took too long/);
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
    assert.match(
      (await check({ 'app.json': JSON.stringify(gone) }, { earlier })).text,
      /\[compatibility\].*"status" is gone/,
    );

    // A new optional field is allowed, but the screen must cope with older items that lack it.
    const added = structuredClone(before);
    added.dataTypes[0]!.schema.properties!.tags = {
      type: 'array',
      maxItems: 5,
      items: { type: 'string', maxLength: 20 },
    };
    for (const item of added.examples.book!) item.tags = ['a'];
    const careless = {
      'app.json': JSON.stringify(added),
      'src/books.ts': change(
        'src/books.ts',
        "'want' | 'reading' | 'done' }",
        "'want' | 'reading' | 'done'; tags: string[] }",
      )['src/books.ts']!.replace("status: 'want' })", "status: 'want', tags: [] })"),
      ...change(
        'src/App.tsx',
        '<strong>{b.data.title}</strong>',
        '<strong>{b.data.title}</strong> {b.data.tags.join()}',
      ),
    };
    assert.match((await check(careless, { earlier })).text, /\[data\] With items from earlier versions/);
  });

  test('the browser gets no keys from the builder and is gone after closing', async () => {
    process.env.TEST_AI_KEY = 'STAND-IN-SECRET-51c2';
    const browser = await AppBrowser.launch();
    delete process.env.TEST_AI_KEY;
    // The command and the environment it was started with.
    const command =
      process.platform === 'linux'
        ? ['/bin/cat', `/proc/${browser.pid}/cmdline`, `/proc/${browser.pid}/environ`]
        : ['/bin/ps', '-Eww', '-o', 'command=', '-p', String(browser.pid)];
    const seen = () => {
      try {
        return execFileSync(command[0]!, command.slice(1), { stdio: ['ignore', 'pipe', 'ignore'] }).toString();
      } catch {
        return '';
      }
    };
    const running = seen();
    assert.match(running, /chrome/i);
    assert.ok(!running.includes('STAND-IN') && !running.includes('--no-sandbox'));
    const gateway = new FakeGateway({
      formatVersion: 1,
      id: 'a',
      name: 'A',
      version: '1',
      versionCode: 1,
      access: [],
      dataTypes: [],
      tools: [],
    });
    const page = await browser.open(new Map([['index.html', Buffer.from('<p>Hi</p>')]]), gateway.openScreen(), {
      now: '2026-07-15T08:00:00',
      zone: 'Pacific/Auckland',
    });
    assert.match(await page.page.evaluate(() => new Date().toString()), /^Wed Jul 15 2026 08:0/);
    const bridge = () => page.page.evaluate(() => [typeof window.miniappHost, '__miniappSend' in window]);
    assert.deepEqual(await bridge(), ['object', false], 'only the bridge the phone has too');
    await page.page.reload();
    assert.deepEqual(await bridge(), ['object', false]);
    await browser.close();
    assert.equal(seen(), '');
  });
});

test('a browser that crashes at its start is started again', async (t) => {
  const folder = await tempFolder(t);
  const starts = join(folder, 'starts');
  const chrome =
    process.platform === 'linux'
      ? '/usr/bin/google-chrome'
      : '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
  // Crashes once, then becomes the real browser.
  const flaky = join(folder, 'flaky');
  await writeFile(
    flaky,
    `#!/bin/sh\necho x >> '${starts}'\n[ $(wc -l < '${starts}') -lt 2 ] && kill -ABRT $$\nexec '${chrome}' "$@"\n`,
    { mode: 0o755 },
  );
  process.env.MINIAPP_BROWSER = flaky;
  t.after(() => {
    delete process.env.MINIAPP_BROWSER;
  });
  const browser = await AppBrowser.launch();
  await browser.close();
  assert.equal(await readFile(starts, 'utf8'), 'x\nx\n');
});

test('a widget that reads nothing saved is refused, unless the app saves nothing', async () => {
  const { widgetProblems } = await import('../src/check/source.ts');
  const starter = await readFile(join(import.meta.dirname, '../template/src/Widget.tsx'));
  const saves = { dataTypes: [{}] } as never,
    savesNothing = { dataTypes: [] } as never;
  assert.match(widgetProblems(new Map([[WIDGET, starter]]), saves)[0] ?? '', /reads nothing that is saved/);
  assert.deepEqual(widgetProblems(new Map([[WIDGET, starter]]), savesNothing), []);
  assert.deepEqual(
    widgetProblems(new Map([[WIDGET, Buffer.from("import { records } from './kit/host';")]]), saves),
    [],
  );
  assert.deepEqual(
    widgetProblems(new Map([[WIDGET, Buffer.from("import { allBooks } from './books';")]]), saves),
    [],
    'it may read through its own file',
  );
  assert.deepEqual(widgetProblems(new Map(), saves), [], 'a stored version from before widgets');
});
