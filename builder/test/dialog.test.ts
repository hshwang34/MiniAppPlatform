// An open dialog covers the screen behind it on purpose. Only what is inside it has to be reachable then.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { AppChecker, type CheckerOptions } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const APP = books.get('src/App.tsx')!.toString();
const withAbout = (dialog: string) => {
  assert.ok(APP.includes('      <Card>'));
  return APP.replace(
    '      <Card>',
    () => `      <Button look="quiet" onClick={() => (document.getElementById('about') as HTMLDialogElement).showModal()}>About</Button>
      ${dialog}
      <Card>`,
  );
};
const dialog = (inside: string) =>
  `<dialog id="about" aria-label="About" style={{ margin: 'auto', background: 'var(--sheet)', color: 'var(--ink)', padding: 16 }}><p>All your books.</p>${inside}</dialog>`;
const scenario = JSON.stringify({
  scenarios: [
    ...(JSON.parse(books.get('scenario.json')!.toString()) as { scenarios: object[] }).scenarios,
    {
      name: 'About opens',
      data: 'examples',
      steps: [
        { do: 'tap', role: 'button', name: 'About' },
        { do: 'expectText', text: 'All your books.' },
      ],
    },
  ],
});
const check = async (app: string, ...groups: NonNullable<CheckerOptions['groups']>) => {
  const result = await new AppChecker({
    identity: { id: 'dev.miniapp.made.books', versionCode: 1 },
    ...(groups.length ? { groups } : {}),
  }).check(withFiles(books, { 'src/App.tsx': app, 'scenario.json': scenario }));
  return result.problems.map((p) => `[${p.group}] ${p.message}`).join('\n');
};

test('an app that ends a scenario with an open dialog passes, and what is inside the dialog is still checked', async () => {
  assert.equal(await check(withAbout(dialog('<form method="dialog"><Button type="submit">Close</Button></form>'))), '');
  const small = await check(
    withAbout(
      dialog('<form method="dialog"><button type="submit" style={{ width: 20, height: 20 }}>x</button></form>'),
    ),
    'scenario',
    'layout',
  );
  assert.match(small, /\[layout\].*About opens.*20 by 20\. Give controls 48 by 48/s);
});

test('something that covers a button without being a dialog is still refused', async () => {
  const cover =
    "<div id=\"about\" hidden style={{ position: 'fixed', inset: 0, zIndex: 50, background: 'var(--sheet)' }}><p>All your books.</p></div>";
  const covered = await check(
    withAbout(cover).replace(
      "(document.getElementById('about') as HTMLDialogElement).showModal()",
      "void (document.getElementById('about')!.hidden = false)",
    ),
    'scenario',
    'layout',
  );
  assert.match(covered, /\[layout\] At the end of "About opens": button "Add" can't be tapped, because/);
});
