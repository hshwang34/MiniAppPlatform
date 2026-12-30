// An app that uses something outside its saved items is tried with everything that can go wrong, whatever its scenarios say.
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppChecker, type CheckerOptions } from '../src/check/checker.ts';
import { explain } from '../src/build/explain.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: walks } = await collect(join(import.meta.dirname, 'apps/walks'));
const text = (path: string) => walks.get(path)!.toString();
const APP = 'src/App.tsx';
async function check(files: Record<string, string> = {}, groups?: CheckerOptions['groups']) {
  const result = await new AppChecker({
    identity: { id: 'dev.miniapp.made.walks', versionCode: 1 },
    ...(groups ? { groups } : {}),
  }).check(withFiles(walks, files));
  return { ...result, text: result.problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}
/** Replaces text that must be there, so a change to the sample app can't quietly empty a test. */
const change = (path: string, ...swaps: [from: string, to: string][]) => ({
  [path]: swaps.reduce((whole, [from, to]) => {
    assert.ok(whole.includes(from), `${path} no longer has ${from}`);
    return whole.replace(from, () => to);
  }, text(path)),
});

const NOTICE = '      {problem && <Notice>{problem.message}</Notice>}\n';
const AGAIN = '      {problem && !lasting && <Button onClick={() => void load()}>Try again</Button>}\n';
const FAILED = '(e: PlatformError) => setProblem(e));';

describe('an app that uses blocks', { concurrency: 2 }, () => {
  test('one that handles everything passes', async () => {
    const result = await check();
    assert.equal(result.text, '');
    assert.ok(result.passed);
    assert.deepEqual(result.ran, [
      'rules',
      'types',
      'build',
      'start',
      'data',
      'tools',
      'scenario',
      'access',
      'layout',
      'widget',
      'listing',
    ]);
    assert.equal(result.listing!.uses!.length, 2);
  });

  const broken: [what: string, files: () => Record<string, string>, says: RegExp][] = [
    [
      'uses what it did not ask for',
      () => change('app.json', ['["steps", "sleep"]', '["steps"]']),
      /did not ask to use health\.sleep/,
    ],
    [
      'asks for what it never uses',
      () => change('app.json', ['["steps", "sleep"]', '["steps", "sleep", "weight"]']),
      /\[access\] app\.json asks for health\.weight, and no scenario/,
    ],
    [
      'hides that the person said no',
      () =>
        change(APP, [
          NOTICE,
          "      {problem && problem.reason !== 'ACCESS_OFF' && <Notice>{problem.message}</Notice>}\n",
        ]),
      /\[access\] When the person says no, .*says nothing/,
    ],
    [
      'ignores that there is no internet',
      () =>
        change(
          APP,
          [NOTICE, "      {problem && problem.reason !== 'OFFLINE' && <Notice>{problem.message}</Notice>}\n"],
          [AGAIN, ''],
        ),
      /\[access\] When there is no internet, .*says nothing/,
    ],
    [
      'shows no credit',
      () => change(APP, ['      {answer && credit && <p>{credit}</p>}\n', '']),
      /\[access\] Data of Weather is shown without its credit/,
    ],
    [
      'asks again in a loop',
      () => change(APP, [FAILED, '(e: PlatformError) => { setProblem(e); setTimeout(() => void load(), 5000); });']),
      /\[access\] When .* times in a minute, and nobody tapped/,
    ],
    [
      'hides the saved items when something is refused',
      () =>
        change(
          APP,
          ['function Outside<T>(', 'let off = false;\nfunction Outside<T>('],
          [FAILED, "(e: PlatformError) => { off = true; setProblem(e); window.dispatchEvent(new Event('off')); });"],
          [
            "  const [reminder, setReminder] = useState('');",
            "  const [reminder, setReminder] = useState('');\n  const [, draw] = useState(0);\n  useEffect(() => { const again = () => draw((n) => n + 1); addEventListener('off', again); return () => removeEventListener('off', again); }, []);",
          ],
          ['      <ul>{walks?.map(', '      <ul>{(off ? [] : walks)?.map('],
        ),
      /\[access\] When .*the saved items are gone/,
    ],
    [
      'says nothing when notifications are off',
      () => change(APP, ['      setReminder((e as Error).message);', '      void e;']),
      /\[access\] When notifications are turned off for this app, .*says nothing/,
    ],
  ];
  for (const [what, files, says] of broken) {
    test(`one that ${what} is refused`, async () => {
      // What to go through is taken from the scenarios, so those come first.
      const result = await check(files(), ['scenario', 'access']);
      assert.equal(result.passed, false);
      assert.match(result.text, says);
    });
  }
});

test('the person hears in plain words what went wrong', () => {
  assert.match(
    explain([{ group: 'access', message: 'When the person says no, the screen says nothing about it.' }]).problem,
    /when the person says no\.$/,
  );
});
