// The script that makes an app without a phone, run as a person runs it: one process for each step.
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync } from 'node:fs';
import { readFile, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';

const builder = join(import.meta.dirname, '..');
const hasKey = existsSync(join(builder, '../.keys/dev-signing.key'));

/** Never rejects: a refused step is a result too. */
const make = (...words: string[]) =>
  new Promise<{ code: number; out: string; problems: string }>((done) => {
    // Without the keys of this computer, so that a mistake here can never reach a real AI.
    const env = Object.fromEntries(Object.entries(process.env).filter(([name]) => !/KEY|TOKEN|SECRET/i.test(name)));
    execFile(
      process.execPath,
      ['src/make.ts', ...words],
      { cwd: builder, env, timeout: 120_000 },
      (error, out, problems) => {
        done({ code: error ? Number((error as { code?: number }).code ?? 1) : 0, out, problems });
      },
    );
  });

test('an app is made step by step, each in a process of its own, and nothing is paid for', {
  skip: hasKey ? false : 'There is no signing key in this checkout.',
}, async (t) => {
  const name = `zz-test-${randomBytes(4).toString('hex')}`;
  const home = join(builder, '.made', name);
  t.after(() => rm(home, { recursive: true, force: true }));

  assert.match((await make('Not A Name', 'start', 'Books')).problems, /short name in small letters/);
  assert.match((await make(name, 'show')).problems, /no app called/);
  assert.match((await make(name, 'start', 'Books', '--agent', 'pi')).problems, /needs a model/);
  assert.ok(!existsSync(join(home, 'settings.json')), 'a refused start leaves nothing that blocks the name');

  const started = await make(name, 'start', 'A list of my books');
  assert.equal(started.code, 0, started.problems);
  assert.match(started.out, /You: A list of my books/);
  const first = /pick (\S+)/.exec(started.out)?.[1];
  assert.ok(first, `the first step ends with something to pick: ${started.out}`);
  assert.match(started.out, /Spent \$0\.00 of \$3\. Next: pick one of the choices above\./);

  assert.match((await make(name, 'start', 'Another')).problems, /already an app called/);
  assert.match((await make(name, 'pick', first, '--most', '50')).problems, /chosen once, with start/);
  assert.match((await make(name, 'pick', 'no-such-choice')).problems, /not one of the choices/);

  const picked = await make(name, 'pick', first);
  assert.equal(picked.code, 0, picked.problems);
  assert.ok(!picked.out.includes('You: A list of my books'), 'a step shows only what is new');
  const all = await make(name, 'show');
  assert.ok(all.out.includes('You: A list of my books') && all.out.includes(`You chose: ${first}`), all.out);
  assert.deepEqual(JSON.parse(await readFile(join(home, 'cost.json'), 'utf8')), {
    spentUsd: 0,
    mostUsd: 3,
    agent: 'scripted',
    model: 'scripted',
    draws: 'scripted',
  });
});
