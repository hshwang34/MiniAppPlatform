import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { chmod, writeFile } from 'node:fs/promises';
import { after, test } from 'node:test';
import { dirname, join } from 'node:path';
import { run } from '../src/system/process.ts';
import { closeSandbox, prepareSandbox } from '../src/system/sandbox.ts';
import { tempFolder } from './helpers.ts';

after(() => closeSandbox());

test('a sandboxed program cannot read another terminal, and has the devices it needs', async (t) => {
  // `script` opens a new terminal, standing in for one the person has open.
  const linux = process.platform === 'linux';
  const terminal = spawn(
    '/usr/bin/script',
    linux ? ['-q', '-f', '-c', 'tty; sleep 30', '/dev/null'] : ['-q', '/dev/null', '/bin/sh', '-c', 'tty; sleep 30'],
    { stdio: ['ignore', 'pipe', 'ignore'] },
  );
  t.after(() => terminal.kill('SIGKILL'));
  const path = await new Promise<string>((done) => {
    let text = '';
    terminal.stdout.on('data', (data) => {
      text += data;
      const found = /\/dev\/(?:ttys|pts\/)\d+/.exec(text);
      if (found) done(found[0]);
    });
  });
  const folder = await tempFolder(t);
  const script = `
    const { openSync, closeSync, readSync, writeSync, readdirSync, constants: c } = require('node:fs');
    const attempt = (work) => { try { work(); return 'worked'; } catch (error) { return error.code; } };
    const read = (path) => attempt(() => { const f = openSync(path, 'r'); readSync(f, Buffer.alloc(8)); closeSync(f); });
    console.log(JSON.stringify({
      terminal: attempt(() => closeSync(openSync(${JSON.stringify(path)}, c.O_RDONLY | c.O_NONBLOCK | c.O_NOCTTY))),
      list: attempt(() => readdirSync('/dev')),
      random: read('/dev/urandom'), zero: read('/dev/zero'), empty: read('/dev/null'),
      discard: attempt(() => { const f = openSync('/dev/null', 'w'); writeSync(f, 'x'); closeSync(f); }),
      shell: attempt(() => require('node:child_process').execFileSync('/bin/bash', ['-c', 'cat <(echo x) 2>/dev/null >/dev/null'])),
    }));`;
  const command = { argv: [process.execPath, '-e', script], cwd: folder, env: { PATH: '/usr/bin:/bin', HOME: folder } };
  const open = await run(command, { timeoutMs: 20_000 });
  const works = { random: 'worked', zero: 'worked', empty: 'worked', discard: 'worked', shell: 'worked' };
  assert.deepEqual(
    JSON.parse(open.output),
    { terminal: 'worked', list: 'worked', ...works },
    'control: the attempts work without the sandbox',
  );
  const sandboxed = await prepareSandbox({ read: [dirname(dirname(process.execPath))], write: [folder] }, folder);
  const held = await run(sandboxed(command), { timeoutMs: 20_000 });
  // Linux gives the program a /dev of its own, without the other terminals.
  assert.deepEqual(JSON.parse(held.output), {
    ...(linux ? { terminal: 'ENOENT', list: 'worked' } : { terminal: 'EPERM', list: 'EPERM' }),
    ...works,
  });
});

test('a computer that is too busy to find bash in time is asked again', async (t) => {
  const folder = await tempFolder(t);
  // sandbox-runtime looks for bash with `which` and gives it one second. This one is late the first two times.
  const count = join(folder, 'count');
  await writeFile(
    join(folder, 'which'),
    `#!/bin/sh\necho x >> '${count}'\n[ "$(wc -l < '${count}')" -gt 2 ] || exec sleep 3\nexec /usr/bin/which "$@"\n`,
  );
  await chmod(join(folder, 'which'), 0o755);
  const path = process.env.PATH;
  t.after(() => {
    process.env.PATH = path;
  });
  process.env.PATH = `${folder}:${path}`;
  const sandboxed = await prepareSandbox({ read: [], write: [folder] }, folder);
  const done = await run(sandboxed({ argv: ['/bin/echo', 'here'], cwd: folder, env: { PATH: '/usr/bin:/bin' } }), {
    timeoutMs: 20_000,
  });
  assert.equal(done.output.trim(), 'here');
});

test('a sandbox that never finishes closing does not hold up the end', async (t) => {
  const folder = await tempFolder(t);
  await prepareSandbox({ read: [folder], write: [] }, folder);
  const began = Date.now();
  let asked = 0;
  await closeSandbox(50, () => {
    asked++;
    return new Promise(() => {});
  });
  assert.equal(asked, 1);
  assert.ok(Date.now() - began < 5000);
  // Closed for real, because the first try only pretended to.
  await prepareSandbox({ read: [folder], write: [] }, folder);
});
