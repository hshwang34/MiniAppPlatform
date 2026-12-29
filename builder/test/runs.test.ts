// The prepared app that uses the weather block, checked with the catalog as it ships: nothing that is held back.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { AppChecker } from '../src/check.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { collect } from '../src/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: runs } = await collect(join(import.meta.dirname, 'apps/runs'));
const text = (path: string) => runs.get(path)!.toString();
async function check(files: Record<string, string> = {}) {
  const result = await new AppChecker({ identity: { id: 'dev.miniapp.made.runs', versionCode: 1 } }).check(withFiles(runs, files));
  return { ...result, text: result.problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}
const change = (path: string, from: string, to: string) => {
  assert.ok(text(path).includes(from), `${path} no longer has ${from}`);
  return { [path]: text(path).replace(from, () => to) };
};

test('the run planner passes every check, with the place search and the forecast', async () => {
  const result = await check();
  assert.equal(result.text, '');
  assert.ok(result.passed);
  assert.deepEqual(result.ran, ['rules', 'types', 'build', 'start', 'data', 'tools', 'scenario', 'access', 'layout', 'widget', 'listing']);
  assert.deepEqual(result.listing!.uses, ['Weather (Open-Meteo)']);
});

test('the checks would catch it: no words for a refusal, and no way to ask for the forecast again', async () => {
  const [silent, stuck] = await Promise.all([
    check(change('src/App.tsx', '      {problem && <Notice>{problem.message}</Notice>}\n', '')),
    check(change('src/App.tsx', "      {problem && !LASTING.includes(problem.reason ?? '') && <Button look=\"quiet\" onClick={onAgain}>Try again</Button>}\n", '')),
  ]);
  assert.match(silent.text, /\[access\] When the person says no, .*says nothing/);
  assert.match(stuck.text, /\[access\] When there is no internet, there is no way to try again/);
});

test('an app that gets text from outside can\'t put text into its page as markup', async () => {
  const shown = '{where(found)}</Button>';
  const ways = {
    dangerouslySetInnerHTML: change('src/App.tsx', shown, '<span dangerouslySetInnerHTML={{ __html: where(found) }} /></Button>'),
    innerHTML: change('src/runs.ts', 'export ', 'export const show = (to: HTMLElement, text: string) => { to.innerHTML = text; };\nexport '),
    outerHTML: change('src/runs.ts', 'export ', 'export const show = (to: HTMLElement, text: string) => { to.outerHTML = text; };\nexport '),
    insertAdjacentHTML: change('src/runs.ts', 'export ', "export const show = (to: HTMLElement, text: string) => to.insertAdjacentHTML('beforeend', text);\nexport "),
    'document.write': change('src/runs.ts', 'export ', 'export const show = (text: string) => document . write(text);\nexport '),
  };
  for (const [way, files] of Object.entries(ways)) {
    const result = await check(files);
    assert.deepEqual(result.ran, ['rules'], way);
    assert.match(result.text, new RegExp(`^\\[rules\\] src/\\w+\\.tsx? uses ${way.replace('.', '\\.')}\\. This app gets text from outside`), way);
  }
});
