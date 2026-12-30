// What an app meets on a real phone and its own scenarios may never try: nothing saved, a lot saved,
// a small phone on every screen, the end of a year, and a night that passes while the app is open.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppChecker, type CheckerOptions } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const text = (path: string) => books.get(path)!.toString();
const swap = (from: string, to: string, whole = text('src/App.tsx')) => {
  assert.ok(whole.includes(from), from);
  return whole.replace(from, () => to);
};
/** `groups`: what a rule needs to be tried. Without it, the app goes through everything. */
const check = async (files: Record<string, string>, ...groups: NonNullable<CheckerOptions['groups']>) => {
  const result = await new AppChecker({
    identity: { id: 'dev.miniapp.made.books', versionCode: 1 },
    ...(groups.length ? { groups } : {}),
  }).check(withFiles(books, files));
  return result.problems.map((p) => `[${p.group}] ${p.message}`).join('\n');
};
const own = (JSON.parse(text('scenario.json')) as { scenarios: object[] }).scenarios;

test('a scenario is called tried only when something it did changed what it then expects', async () => {
  const looks = {
    name: 'You can delete a book and undo it',
    data: 'examples',
    steps: [{ do: 'expectText', text: 'Book shelf' }],
  };
  const same = {
    name: 'The title stays',
    data: 'examples',
    steps: [
      { do: 'type', label: 'Title', text: 'x' },
      { do: 'expectText', text: 'Book shelf' },
    ],
  };
  const result = await new AppChecker({ identity: { id: 'dev.miniapp.made.books', versionCode: 1 } }).check(
    withFiles(books, { 'scenario.json': JSON.stringify({ scenarios: [...own, looks, same] }) }),
  );
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.tried, {
    proven: ['Add a book by touch', 'Ask the assistant'],
    looked: ['A full shelf', 'You can delete a book and undo it', 'The title stays'],
  });
});

describe('conditions', { concurrency: 2 }, () => {
  test('what only looks imperfect stops no app', async () => {
    const parts =
      '      <p style={{ height: 30, overflow: "hidden" }}>Fits only when small</p>\n      <p style={{ color: "#777" }}>A little pale</p>\n      <button style={{ height: 44, width: 44 }}>Go</button>\n      <p style={{ whiteSpace: "nowrap" }}>Never wraps</p>\n      <Card>';
    const screen = swap(
      '<TextField label="Title"',
      '<TextField style={{ borderColor: "transparent" }} label="Title"',
      swap('      <Card>', parts, swap('import { Button,', "import './look.css';\nimport { Button,")),
    );
    const css =
      '@keyframes sway { to { opacity: 0.9; } } h1 { animation: sway 0.5s infinite alternate; } :root { --board: #fff !important; --sheet: #fff !important; --ink: #000 !important; --ink-soft: #333 !important; }';
    assert.equal(await check({ 'src/App.tsx': screen, 'src/look.css': css }, 'layout'), '');
  });

  test('an app that only works from January to November is found', async () => {
    const crash =
      "      <p>Next month: {['Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'][new Date().getMonth()]!.toUpperCase()}</p>\n      <Card>";
    assert.match(
      await check({ 'src/App.tsx': swap('      <Card>', crash) }),
      /\[start\] At 2026-12-31 23:30 in Tokyo: .*(crashed|error)/,
    );
  });

  test('the screen of someone who has saved nothing yet is looked at too', async () => {
    const bare = '<><p style={{ width: 700 }}>No books yet.</p></>';
    const found = await check({ 'src/App.tsx': swap('<Empty>No books yet.</Empty>', bare) }, 'layout');
    assert.match(found, /\[layout\] First screen, with nothing saved: .*wider than the screen/);
  });

  test('a button that is smaller only while a finger is on it is large enough', async () => {
    const pressed = swap(
      '      <Card>',
      '      <button className="ping">Ping</button>\n      <Card>',
      swap('import { Button,', "import './press.css';\nimport { Button,"),
    );
    // Longer than a check takes to look.
    const css = '.ping { height: 48px; width: 48px; transition: scale 0.6s; } .ping:active { scale: 0.9; }';
    const ends = {
      name: 'A tap is the last thing',
      data: 'examples',
      steps: [{ do: 'tap', role: 'button', name: 'Ping' }],
    };
    assert.equal(
      await check(
        {
          'src/App.tsx': pressed,
          'src/press.css': css,
          'scenario.json': JSON.stringify({ scenarios: [...own, ends] }),
        },
        'scenario',
        'layout',
      ),
      '',
    );
  });

  test('the screen with 400 items is looked at, though no scenario has that many', async () => {
    const wide =
      '{!!books?.length && <p>{books.length} books</p>}\n      {!!books && books.length > 50 && <p style={{ width: 900 }}>Many books</p>}';
    const few = text('scenario.json').replace(
      '{ "name": "A full shelf", "data": "many", "steps": [{ "do": "expectText", "text": "400 books" }] }',
      '{ "name": "A shelf", "data": "examples", "steps": [{ "do": "expectText", "text": "3 books" }] }',
    );
    assert.notEqual(few, text('scenario.json'));
    assert.match(
      await check(
        { 'src/App.tsx': swap('{!!books?.length && <p>{books.length} books</p>}', wide), 'scenario.json': few },
        'layout',
      ),
      /\[layout\] First screen, with 400 items: .*wider than the screen/,
    );
  });

  test('every screen a scenario ends on has to fit a phone that is 360 wide', async () => {
    const second =
      '  if (title === \'x\') return <Page title="Second"><p style={{ width: 370 }}>This line is a little too long for small phones.</p></Page>;\n  return (\n';
    const opens = {
      name: 'The second screen opens',
      data: 'examples',
      steps: [
        { do: 'type', label: 'Title', text: 'x' },
        { do: 'expectText', text: 'Second' },
      ],
    };
    assert.match(
      await check(
        {
          'src/App.tsx': swap('  return (\n', second),
          'scenario.json': JSON.stringify({ scenarios: [...own, opens] }),
        },
        'scenario',
        'layout',
      ),
      /\[layout\] At the end of "The second screen opens": .*wider than the screen/,
    );
  });

  test('an app that was left open over midnight saves under the new day', async () => {
    const fixed =
      swap("format(new Date(), 'yyyy-MM-dd')", 'TODAY', text('src/books.ts')) +
      "\nconst TODAY = format(new Date(), 'yyyy-MM-dd');\n";
    assert.match(await check({ 'src/books.ts': fixed }), /\[scenario\] .*open over midnight.*2026-07-15.*2026-07-16/s);
  });
});
