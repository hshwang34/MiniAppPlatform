// Runs every check that needs no phone, AI key or model file: node tools/check.mjs [part ...]
// The parts run one after another, because together they need more memory than a laptop may have.
import { spawn, spawnSync } from 'node:child_process';
import fs, { cpSync, existsSync, mkdtempSync, mkdirSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
if (spawnSync(process.execPath, [join(root, 'builder/node-version.mjs')], { stdio: 'inherit' }).status !== 0) process.exit(1);
const read = (path) => readFileSync(join(root, path), 'utf8');
const python = ['uv', 'run', '--no-project', '--python', '3.13'];
const numpy = read('phone-agent/search/requirements.txt').match(/^numpy==.*$/m)[0];
const voice = ['uv', 'run', '--locked', '--extra', 'typed'];

// GitHub splits these over several machines, for example PART=2/4. Each test may start its own Chrome,
// and those machines have four processors, so two run at a time there.
// A file whose tests are all done ends there, also when the sandbox of Linux left a connection open.
const builderTests = ['builder', ...process.env.PART
  ? ['node', '--test', '--test-reporter=spec', '--test-concurrency=2', '--test-force-exit', `--test-shard=${process.env.PART}`, 'test/*.test.ts']
  : ['npm', 'test']];

const parts = {
  decisions: { run: decisions },
  android: {
    // What follows the lint Gradle otherwise runs only when it makes an app: no internet permission, no location beyond
    // the approximate one in any build, also the one for tests, and a license text for every library.
    commands: [['.', './gradlew', '--continue', 'test', 'lint', ':app:checkDebugHasNoInternet', ':app:checkReleaseHasNoInternet',
      ':app:checkDebugLocationIsApproximate', ':app:checkReleaseLocationIsApproximate', ':app:checkIsolationLocationIsApproximate',
      ':app:writeReleaseThirdPartyNotices']],
    count: gradleTests,
  },
  builder: { setup: ['builder/node_modules', 'npm run setup --prefix builder'], commands: [['builder', 'npm', 'run', 'types'], builderTests] },
  'quick-log': { setup: ['miniapps/quick-log/node_modules', 'npm ci --prefix miniapps/quick-log'], commands: [['miniapps/quick-log', 'npm', 'run', 'build']] },
  'voice-agent': { commands: [['voice-agent', ...voice, 'pytest'], ['voice-agent', ...voice, 'ruff', 'check']] },
  'phone-agent': {
    commands: [
      ['phone-agent/eval', ...python, 'python', '-m', 'unittest'],
      ['phone-agent/eval/large', ...python, 'python', '-m', 'unittest'],
      ['phone-agent/search', ...python, '--with', numpy, 'python', 'test_search.py'],
    ],
  },
};

/** Writes the decision log again in a temporary folder and compares it. */
function decisions() {
  const copy = mkdtempSync(join(tmpdir(), 'decisions-'));
  try {
    cpSync(join(root, 'architecture'), join(copy, 'architecture'), { recursive: true });
    mkdirSync(join(copy, 'docs/product'), { recursive: true });
    const done = spawnSync(process.execPath, [join(copy, 'architecture/export-decisions.mjs')], { stdio: 'inherit' });
    if (done.status !== 0) return false;
    if (readFileSync(join(copy, 'docs/product/DECISIONS.md'), 'utf8') === read('docs/product/DECISIONS.md')) return true;
    console.error('DECISIONS.md is not what architecture/index.html says. Run: node architecture/export-decisions.mjs');
    return false;
  } finally {
    rmSync(copy, { recursive: true });
  }
}

/** Shows what a command prints while it runs, and returns it. */
function execute([folder, program, ...args]) {
  console.log(`\n> ${folder}: ${program} ${args.join(' ')}`);
  return new Promise((done) => {
    const child = spawn(program, args, { cwd: join(root, folder), stdio: ['ignore', 'pipe', 'pipe'] });
    let text = '';
    for (const [from, to] of [[child.stdout, process.stdout], [child.stderr, process.stderr]]) {
      from.setEncoding('utf8').on('data', (chunk) => { text += chunk; to.write(chunk); });
    }
    child.on('error', (error) => { console.error(error.message); done({ ok: false, text }); });
    child.on('close', (code) => done({ ok: code === 0, text }));
  });
}

const sum = (text, pattern) => [...text.matchAll(pattern)].reduce((all, match) => all + Number(match[1]), 0);

/** From what node --test, unittest and pytest print. */
const printedTests = (text) => ({
  tests: sum(text, /^ℹ tests (\d+)/gm) + sum(text, /^Ran (\d+) tests?/gm) + sum(text, /(\d+) (?:tests )?passed/g),
  skipped: sum(text, /^ℹ skipped (\d+)/gm) + sum(text, /(\d+) skipped/g),
});

/** Gradle prints no numbers, and doesn't run again what has not changed. */
function gradleTests() {
  const text = fs.globSync('**/build/test-results/test*/*.xml', { cwd: root, exclude: (name) => /node_modules|worktrees/.test(name) })
    .map((file) => read(file).match(/<testsuite [^>]*>/)?.[0] ?? '').join('\n');
  return { tests: sum(text, / tests="(\d+)"/g), skipped: sum(text, / skipped="(\d+)"/g) };
}

const wanted = process.argv.slice(2);
const unknown = wanted.filter((name) => !Object.hasOwn(parts, name));
if (unknown.length) {
  console.error(`There is no part called ${unknown.join(', ')}. Parts: ${Object.keys(parts).join(', ')}`);
  process.exit(2);
}

const summary = [];
for (const name of wanted.length ? wanted : Object.keys(parts)) {
  const { setup, commands = [], run, count = printedTests } = parts[name];
  const start = Date.now();
  let ok = true, note = '';
  if (setup && !existsSync(join(root, setup[0]))) {
    ok = false;
    note = `not run. First: ${setup[1]}`;
  } else if (run) {
    ok = run();
  } else {
    let text = '';
    for (const command of commands) {
      const done = await execute(command);
      ok &&= done.ok;
      text += done.text;
    }
    const { tests, skipped } = count(text);
    if (tests) note = `${tests} tests${skipped ? `, ${skipped} of them skipped` : ''}`;
  }
  summary.push(`${ok ? 'ok    ' : 'FAILED'}  ${name.padEnd(12)} ${`${Math.round((Date.now() - start) / 1000)} s`.padStart(6)}  ${note}`);
  if (!ok) process.exitCode = 1;
}
console.log(`\n${summary.join('\n')}`);
