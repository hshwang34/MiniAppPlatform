// The Android code decides. These tests fail when this folder's copies fall behind it.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { PACKAGE_LIMITS } from '../src/build.ts';
import { LIMITS, RECORDS_CHANGED, TOOL_TIMEOUT_MS } from '../src/gateway/fake.ts';
// @ts-expect-error A plain script without types.
import { current } from '../contract/refresh.mjs';

const core = (name: string) => readFileSync(join(import.meta.dirname, '../../core/src/main/kotlin/dev/miniapp/core', name), 'utf8');

test('the test browser uses the Android page rules', () => {
  assert.equal(readFileSync(join(import.meta.dirname, '../contract/page-rules.json'), 'utf8'), current(), 'run: node contract/refresh.mjs');
});

test('the limits are the ones in the Android code', () => {
  const code = ['Bridge.kt', 'AppSession.kt', 'Gateway.kt', 'PackageReader.kt', 'Paging.kt'].map(core).join('\n');
  const value = (name: string) => {
    const found = new RegExp(`const val ${name} = ([\\d_L* ]+)\\n`).exec(code);
    assert.ok(found, `${name} is no longer there`);
    return found[1]!.replaceAll(/[_L ]/g, '').split('*').reduce((product, n) => product * Number(n), 1);
  };
  for (const [name, mine] of Object.entries({ ...LIMITS, ...PACKAGE_LIMITS, TOOL_TIMEOUT_MILLIS: TOOL_TIMEOUT_MS })) assert.equal(mine, value(name), name);
});

test('the change message is the one the platform sends', () => {
  assert.ok(core('Bridge.kt').includes(`"""${RECORDS_CHANGED}"""`));
});
