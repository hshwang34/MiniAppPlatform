import assert from 'node:assert/strict';
import { readdir, readFile, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { replaceFile } from '../src/system/files.ts';
import { tempFolder } from './helpers.ts';

test('a file is replaced as a whole, and gets the rights that were asked for', async (t) => {
  const folder = await tempFolder(t),
    path = join(folder, 'talk.json');
  await writeFile(path, 'old', { mode: 0o644 });
  await replaceFile(path, 'new', { mode: 0o600 });
  assert.equal(await readFile(path, 'utf8'), 'new');
  assert.equal((await stat(path)).mode & 0o777, 0o600);
  assert.deepEqual(await readdir(folder), ['talk.json'], 'nothing is left beside it');
});
