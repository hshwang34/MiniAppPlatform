import assert from 'node:assert/strict';
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { kindOf, lessons, readBuilds, write } from '../src/benchmark/lessons.ts';
import { tempFolder } from './helpers.ts';

test('the same problem counts as one, whatever it is called and however often it stays', async (t) => {
  const folder = await tempFolder(t);
  const small = (name: string, size: number) =>
    `[layout] At the end of "${name}": button "${name}" is ${size} by ${size}. Controls need at least 48 by 48.`;
  const build = async (path: string, startedAt: string, ...problems: string[][]) => {
    await mkdir(join(folder, path), { recursive: true });
    await writeFile(
      join(folder, path, 'report.json'),
      JSON.stringify({
        outcome: 'ready',
        instructions: 'abc',
        startedAt,
        checks: [...problems.map((p) => ({ passed: false, problems: p })), { passed: true, problems: [] }],
      }),
    );
  };
  await build('run/sleep-1', '2026-12-01', [small('Good', 47)], [small('Good', 47), '[rules] Other']);
  await build('run/plants-1', '2026-12-02', [small('Water', 46), small('Dry', 44)]);
  await build('copy/plants-1', '2026-12-02', [small('Water', 46), small('Dry', 44)]);
  await mkdir(join(folder, 'run/traces'));
  await writeFile(join(folder, 'run/traces/sleep-1.jsonl'), '{}\n');
  await writeFile(join(folder, 'report.json'), '{');

  const { builds, unread } = await readBuilds([folder]);
  assert.deepEqual([builds.length, unread.length], [2, 1], 'a copy of a build is no second one');
  const list = lessons(builds);
  assert.deepEqual(
    list.map((l) => [l.builds.length, l.times]),
    [
      [2, 3],
      [1, 1],
    ],
  );
  const page = write(list, builds, folder);
  assert.match(page, /You did not write these rules/);
  assert.match(page, /2 builds, 3 checks[\s\S]*run\/traces\/sleep-1\.jsonl[\s\S]*Only one build each[\s\S]*Other/);
});

test('two different problems are never taken for one', () => {
  assert.notEqual(
    kindOf('[scenario] "A" at 08:00 in Auckland: step 1 (tap button "B"): It can\'t be tapped'),
    kindOf('[scenario] "A" at 08:00 in Auckland: step 1 (tap button "B"): There is no button'),
  );
});
