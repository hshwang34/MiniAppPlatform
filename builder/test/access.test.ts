// An app that uses something outside its saved items is tried with everything that can go wrong, whatever its scenarios say.
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { promisesMinute } from '../src/browser/access.ts';
import { AppChecker, type CheckerOptions } from '../src/check.ts';
import { explain } from '../src/explain.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect } from '../src/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: walks } = await collect(join(import.meta.dirname, 'apps/walks'));
const text = (path: string) => walks.get(path)!.toString();
const APP = 'src/App.tsx';
async function check(files: Record<string, string> = {}, groups?: CheckerOptions['groups']) {
  const result = await new AppChecker({ identity: { id: 'dev.miniapp.made.walks', versionCode: 1 }, ...(groups ? { groups } : {}) }).check(withFiles(walks, files));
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
    assert.deepEqual(result.ran, ['rules', 'types', 'build', 'start', 'data', 'tools', 'scenario', 'access', 'layout', 'widget', 'listing']);
    assert.equal(result.listing!.uses!.length, 2);
  });

  test('a button to try again counts, also below one that opens another screen', async () => {
    const files = change(APP, ['export function App()', 'function Home()']);
    files[APP] += `
export function App() {
  const [other, setOther] = useState(false);
  return other ? <main><h1>More</h1></main> : <><Button onClick={() => setOther(true)}>More</Button><Home /></>;
}
`;
    assert.doesNotMatch((await check(files)).text, /try again/);
  });

  const broken: [what: string, files: () => Record<string, string>, says: RegExp][] = [
    ['uses what it did not ask for', () => change('app.json', ['["steps", "sleep"]', '["steps"]']), /did not ask to use health\.sleep/],
    ['asks for what it never uses', () => change('app.json', ['["steps", "sleep"]', '["steps", "sleep", "weight"]']), /\[access\] app\.json asks for health\.weight, and no scenario/],
    ['hides that the person said no', () => change(APP, [NOTICE, "      {problem && problem.reason !== 'ACCESS_OFF' && <Notice>{problem.message}</Notice>}\n"]), /\[access\] When the person says no, .*says nothing/],
    ['ignores that there is no internet', () => change(APP, [NOTICE, "      {problem && problem.reason !== 'OFFLINE' && <Notice>{problem.message}</Notice>}\n"], [AGAIN, '']), /\[access\] When there is no internet, .*says nothing/],
    ['offers no way to try again', () => change(APP, [AGAIN, '']), /\[access\] When there is no internet, there is no way to try again/],
    ['shows no credit', () => change(APP, ['      {answer && credit && <p>{credit}</p>}\n', '']), /\[access\] Data of Weather is shown without its credit/],
    ['shows old data as new', () => change(APP, ["      {answer?.stale && <p>From {format(answer.fetchedAt, 'HH:mm')}, because there is no internet</p>}\n", '']), /\[access\] When an older answer comes .*looks as if it were new/],
    ['asks again in a loop', () => change(APP, [FAILED, '(e: PlatformError) => { setProblem(e); setTimeout(() => void load(), 5000); });']), /\[access\] When .* times in a minute, and nobody tapped/],
    ['hides the saved items when something is refused', () => change(APP, ['function Outside<T>(', 'let off = false;\nfunction Outside<T>('], [FAILED, '(e: PlatformError) => { off = true; setProblem(e); window.dispatchEvent(new Event(\'off\')); });'],
      ["  const [reminder, setReminder] = useState('');", "  const [reminder, setReminder] = useState('');\n  const [, draw] = useState(0);\n  useEffect(() => { const again = () => draw((n) => n + 1); addEventListener('off', again); return () => removeEventListener('off', again); }, []);"],
      ['      <ul>{walks?.map(', '      <ul>{(off ? [] : walks)?.map(']), /\[access\] When .*the saved items are gone/],
    ['promises the minute of a notification', () => ({
      ...change(APP, ['A reminder comes every day around 19:00.', 'A reminder comes every day at 19:00.']), ...change('scenario.json', ['"around 19:00"', '"at 19:00"']),
    }), /\[access\] The screen promises an exact time: "at 19:00"/],
    ['says nothing when notifications are off', () => change(APP, ['      setReminder((e as Error).message);', '      void e;']), /\[access\] When notifications are turned off for this app, .*says nothing/],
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

test('a time is a promise only without a word such as "around"', () => {
  for (const [said, time] of [['We remind you at 20:00', '20:00'], ['every day at 8', '20:00'], ['exactly 8:30 pm', '20:30'], ['at 8:00 PM', '20:00']] as const) assert.ok(promisesMinute(said, time), said);
  for (const [said, time] of [['around 20:00', '20:00'], ['at around 8', '20:00'], ['Reminder: 20:00', '20:00'], ['at 80 km', '20:00'], ['at 8:45', '20:00']] as const) assert.equal(promisesMinute(said, time), undefined, said);
});

test('the person hears in plain words what went wrong', () => {
  assert.match(explain([{ group: 'access', message: 'When the person says no, the screen says nothing about it.' }]).problem, /when the person says no\.$/);
});
