// What the first real builds with the step builder ran into, found before anybody is paid to look for it.
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppChecker, effectProblems } from '../src/check.ts';
import type { Step } from '../src/checks.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect } from '../src/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: walks } = await collect(join(import.meta.dirname, 'apps/walks'));
const app = walks.get('src/App.tsx')!.toString();
const check = async (App: string, step: Step) => (await new AppChecker({ identity: { id: 'dev.miniapp.made.walks', versionCode: 1 } }).check(withFiles(walks, { 'src/App.tsx': App }), undefined, step)).problems.map((p) => `[${p.group}] ${p.message}`);
const wrap = (inside: string) => `${app.replace('export function App()', 'function Home()')}
export function App() { const [on, setOn] = useState(false); ${inside} return <><Button onClick={() => setOn(true)}>More steps</Button><Home /></>; }`;

describe('before there are tests', { concurrency: 2 }, () => {
  test('a button that breaks the app is found by tapping it', async () => {
    const found = await check(wrap("if (on) throw new Error('Broken inside');"), 'app');
    assert.match(found.join('\n'), /\[start\] After tapping "More steps" on the first screen: /);
    assert.doesNotMatch(found.join('\n'), /\n?\s+at .*https:/, 'the places in the built code tell nobody anything');
  });
  test('an app whose buttons work passes', async () => assert.deepEqual(await check(wrap('void on;'), 'app'), []));
});

test('an effect that returns what scrolling returns is refused', () => {
  const says = (code: string) => effectProblems(new Map([['src/App.tsx', Buffer.from(code)]]));
  assert.equal(says('useEffect(() => window.scrollTo(0, 0), [later]);').length, 1);
  assert.equal(says('useEffect(() => ref.current?.scrollIntoView(), []);').length, 1);
  for (const fine of ['useEffect(() => { window.scrollTo(0, 0); }, [later]);', 'useEffect(() => void window.scrollTo(0, 0), []);', 'useEffect(() => onRecordsChanged(() => scrollTo(0, 0)), []);']) assert.deepEqual(says(fine), [], fine);
});
