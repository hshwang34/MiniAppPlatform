import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { run } from '../src/system/process.ts';
import { tempFolder } from './helpers.ts';

test('a slow or cancelled program ends with everything it started', async (t) => {
  const folder = await tempFolder(t);
  const command = (name: string) => ({
    argv: ['/bin/sh', '-c', `/bin/sh -c 'sleep 3; echo late > ${name}' & sleep 30`],
    cwd: folder,
    env: { PATH: '/bin:/usr/bin' },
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

test('a program that left the group and holds the output open delays nothing', async (t) => {
  const folder = await tempFolder(t);
  // Prints its own process ID, so that the test can end it.
  const leaver = `const c = require('child_process').spawn('/bin/sleep', ['30'], { detached: true, stdio: ['ignore', 'inherit', 'inherit'] }); c.unref(); console.log(c.pid);`;
  const command = (after: string) => ({
    argv: [process.execPath, '-e', leaver + after],
    cwd: folder,
    env: { PATH: '/bin:/usr/bin' },
  });
  const started = Date.now();
  const done = await Promise.all([
    run(command(''), { timeoutMs: 20_000 }),
    run(command('setInterval(() => {}, 1000)'), { timeoutMs: 1000 }),
    run(command('setInterval(() => {}, 1000)'), { timeoutMs: 20_000, signal: AbortSignal.timeout(1000) }),
  ]);
  for (const { output } of done) process.kill(Number(output), 'SIGKILL');
  assert.deepEqual(
    done.map((d) => d.ended),
    ['exit', 'timeout', 'stopped'],
  );
  assert.ok(Date.now() - started < 10_000);
});

for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const)
  test(`${signal} ends the browser too, after the builder's own cleanup`, async () => {
    const builder = join(import.meta.dirname, '..');
    const cli = spawn(process.execPath, ['src/cli.ts', 'check', 'test/apps/books'], { cwd: builder });
    let output = '';
    for (const stream of [cli.stdout, cli.stderr])
      stream.on('data', (data) => {
        output += data;
      });
    const ended = once(cli, 'exit');
    const everything = () =>
      execFileSync('/bin/ps', ['-Ao', 'pid=,ppid=,command='])
        .toString()
        .trim()
        .split('\n')
        .map((line) => /^\s*(\d+)\s+(\d+)\s+(.*)$/.exec(line)!)
        .map(([, pid, parent, command]) => ({ pid: Number(pid), parent: Number(parent), command: command! }));
    const chrome = () => everything().filter((p) => p.parent === cli.pid && /chrome/i.test(p.command));
    let browser = chrome();
    for (const until = Date.now() + 20_000; !browser.length && Date.now() < until; browser = chrome())
      await new Promise((done) => setTimeout(done, 100));
    assert.ok(browser.length, 'the browser started');
    const helpers = everything()
      .filter((p) => p.parent === browser[0]!.pid)
      .map((p) => p.pid);
    cli.kill(signal);
    const [code] = await ended;
    assert.equal(code, 1, output);
    assert.match(output, /Stopped\.\nFailed after: rules/, 'the result was still written');
    await new Promise((done) => setTimeout(done, 500));
    const left = everything().filter((p) => [browser[0]!.pid, ...helpers].includes(p.pid));
    assert.deepEqual(left, []);
  });
