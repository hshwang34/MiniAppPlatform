import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { run } from '../src/process.ts';
import { tempFolder } from './helpers.ts';

test('a slow or cancelled program ends with everything it started', async (t) => {
  const folder = await tempFolder(t);
  const command = (name: string) => ({
    argv: ['/bin/sh', '-c', `/bin/sh -c 'sleep 3; echo late > ${name}' & sleep 30`], cwd: folder, env: { PATH: '/bin:/usr/bin' },
  });
  const [slow, stopped] = await Promise.all([
    run(command('slow'), { timeoutMs: 200 }),
    run(command('stopped'), { timeoutMs: 20_000, signal: AbortSignal.timeout(200) }),
  ]);
  assert.equal(slow.ended, 'timeout');
  assert.equal(stopped.ended, 'stopped');
  await new Promise((done) => setTimeout(done, 3200));
  assert.ok(!existsSync(join(folder, 'slow')) && !existsSync(join(folder, 'stopped')));
});
