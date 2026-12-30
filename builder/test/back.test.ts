// The phone's Back inside a mini-app: an inner screen that is opened with the kit's helper is closed by Back, and the
// checks press Back themselves.
import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { AppChecker } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const identity = { id: 'dev.miniapp.made.back', versionCode: 1 };
const LISTING = JSON.stringify({
  tagline: 'Two screens',
  card: {
    purpose: 'See how a second screen opens',
    action: 'Open the details and go back',
    keeps: 'Nothing at all',
    words: ['screens', 'details', 'navigation', 'back', 'second screen', 'open', 'inner', 'pages'],
  },
  wish: 'An app with a first screen and a screen of details',
  asks: [],
});
const app = (inner: string) => `import { useState } from 'react';
import { useBack } from './kit/back';
import { Button, Page } from './kit/ui';

export function App() {
  const [open, setOpen] = useState(false);
  const [deep, setDeep] = useState(false);
  ${inner}
  if (deep) return <Page title="Deepest"><p>All the way in.</p></Page>;
  if (open) return <Page title="Details"><p>Inside.</p><Button onClick={() => setDeep(true)}>Further</Button><Button onClick={() => setOpen(false)}>Close</Button></Page>;
  return <Page title="Home"><p>First screen.</p><Button onClick={() => setOpen(true)}>Details</Button></Page>;
}
`;
const WITH = 'useBack(open, () => setOpen(false));\n  useBack(deep, () => setDeep(false));';
const tap = (name: string) => ({ do: 'tap', role: 'button', name });
const see = (text: string) => ({ do: 'expectText', text });
const scenario = (...steps: object[]) =>
  JSON.stringify({ scenarios: [{ name: 'Details open and close', data: 'empty', steps }] });
const blank = await template();
const check = (code: string, steps: object[]) =>
  new AppChecker({ identity }).check(
    withFiles(blank, { 'src/App.tsx': code, 'scenario.json': scenario(...steps), 'listing.json': LISTING }),
  );

test('Back closes one inner screen at a time, also right after another Back and after the screen was closed by its own button', async () => {
  const result = await check(app(WITH), [
    tap('Details'),
    tap('Further'),
    see('All the way in.'),
    { do: 'back' },
    see('Inside.'),
    { do: 'back' },
    see('First screen.'),
    tap('Details'),
    see('Inside.'),
    tap('Close'),
    see('First screen.'),
    tap('Details'),
    { do: 'back' },
    see('First screen.'),
  ]);
  assert.deepEqual(result.problems, []);
});

test('a Back step on a screen that the phone does not know as an inner one says that the app would close', async () => {
  const result = await check(app(''), [tap('Details'), see('Inside.'), { do: 'back' }, see('First screen.')]);
  assert.match(
    result.problems.map((p) => p.message).join('\n'),
    /step 3 \(back\): Back would close the app here.*useBack/s,
  );
});

test('the checks press Back themselves where a scenario ends on an inner screen, and say when nothing happens', async () => {
  const stuck = await check(app('useBack(open, () => {});'), [tap('Details'), see('Inside.')]);
  assert.match(
    stuck.problems.map((p) => `[${p.group}] ${p.message}`).join('\n'),
    /\[scenario\].*Details open and close.*Back.*still shows the same screen/s,
  );
  const fine = await check(app(WITH), [tap('Details'), see('Inside.')]);
  assert.deepEqual(fine.problems, []);
});
