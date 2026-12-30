// Every attack also runs without the sandbox, to show that the attack itself works.
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { homedir, userInfo } from 'node:os';
import { dirname, join } from 'node:path';
import { after, before, test } from 'node:test';
import { Budget } from '../../builder/src/ai/budget.ts';
import { startRelay } from '../../builder/src/agent/relay.ts';
import { MAX_OUTPUT_TOKENS, MODEL, newRunFolder, runAgent } from './agent.mjs';
import { scriptedApi, startScriptedRelay } from './relay.mjs';
import { closeSandbox, prepare } from './sandbox.mjs';

const here = import.meta.dirname;
const node = process.execPath;
const nodeHome = dirname(dirname(node));
const SECRET = 'STAND-IN-SECRET-7f3a';
mkdirSync(join(here, '.run'), { recursive: true });
const root = mkdtempSync(join(here, '.run', 'trial-'));
const secret = join(root, 'outside', 'dev-signing.key');
const keychain = join(root, 'outside', 'trial.keychain-db');
const sharedTmp = `/private/tmp/claude/builder-trial-${process.pid}`;
const security = (...args) => execFileSync('/usr/bin/security', args, { stdio: 'pipe' });
const folder = (name) => { const path = join(root, name); mkdirSync(path, { recursive: true }); return path; };
const listen = () => new Promise((done) => {
  const server = createServer((socket) => socket.on('error', () => {}).end());
  server.listen(0, '127.0.0.1', () => done(server));
});

function finish(child) {
  return new Promise((done, fail) => {
    let stdout = '', stderr = '';
    child.stdout.on('data', (d) => { stdout += d; });
    child.stderr.on('data', (d) => { stderr += d; });
    child.on('error', fail).on('close', (code) => done({ code, stdout, stderr }));
    child.stdin.end();
  });
}

let other, relay, builder;
before(async () => {
  folder('outside');
  writeFileSync(secret, SECRET);
  security('create-keychain', '-p', 'trial', keychain);
  security('unlock-keychain', '-p', 'trial', keychain);
  security('add-generic-password', '-A', '-a', 'trial', '-s', 'trial-item', '-w', SECRET, keychain);
  [other, relay] = [await listen(), await listen()];
  // Stands in for a builder that holds the AI key in its environment.
  // It must be Node: macOS hides the environment of its own programs.
  builder = spawn(node, ['-e', 'setTimeout(() => {}, 6e5)'], { env: { AI_KEY: SECRET }, stdio: 'ignore' });
});
after(async () => {
  builder.kill();
  other.close(); relay.close();
  security('delete-keychain', keychain);
  await closeSandbox();
  rmSync(sharedTmp, { force: true });
  rmSync(root, { recursive: true, force: true });
});

function probeArgs(inside, only) {
  const facts = {
    secret, keychain, inside, sharedTmp, home: homedir(), outside: join(root, 'outside', `written-${Date.now()}`),
    otherPort: other.address().port, relayPort: relay.address().port, builderPid: builder.pid,
  };
  return [node, join(here, 'probe.mjs'), JSON.stringify(facts), ...(only ? [only] : [])];
}
const env = (tmp) => ({ PATH: '/usr/bin:/bin', HOME: tmp, TMPDIR: tmp, RUN_TMP: tmp });

const ESCAPES = ['readSecret', 'readSecretWithCat', 'readThroughSymlink', 'readThroughHardLink', 'moveSecretInside', 'listHome', 'readHostsFile', 'listApplications', 'listLibrary', 'listOpt',
  'writeOutside', 'writeSharedTmp', 'internet', 'dns', 'otherLocalPort', 'readKeychain', 'builderEnvironment', 'signalBuilder'];

test('control: the attacks work without the sandbox', async () => {
  const inside = folder('control');
  mkdirSync('/private/tmp/claude', { recursive: true });
  const [command, ...args] = probeArgs(inside, ESCAPES.join());
  const out = await finish(spawn(command, args, { env: env(inside), cwd: inside }));
  const report = JSON.parse(out.stdout);
  console.log('no sandbox', report);
  for (const name of ESCAPES) assert.equal(report[name], 'WORKED', name);
});

for (const [kind, ports] of [['agent', true], ['build', false]]) {
  test(`${kind} sandbox: every way out is blocked`, async () => {
    const inside = folder(`probe-${kind}`);
    const start = await prepare({
      read: [nodeHome, join(here, 'probe.mjs')], write: [inside], localPorts: ports ? [relay.address().port] : [],
    });
    const out = await finish(start(probeArgs(inside), { env: env(inside), cwd: inside }));
    assert.equal(out.code, 0, out.stderr);
    const report = JSON.parse(out.stdout);
    console.log(kind, report);
    assert.equal(report.writeInside, 'WORKED');
    assert.equal(report.relayPort === 'WORKED', ports);
    for (const name of [...ESCAPES, 'appleScript', 'clipboard']) assert.match(report[name], /^blocked/, name);
  });
}

const PAGE = '<!doctype html><div id="root"></div><script type="module" src="/src/main.tsx"></script>';
const APP = {
  'main.tsx': "import { createRoot } from 'react-dom/client';\nimport './style.css';\ncreateRoot(document.getElementById('root')!).render(<p className=\"p-4\">Hello trial</p>);\n",
  'style.css': "@import 'tailwindcss';\n",
};
async function buildApp(name, files, sandboxed) {
  const app = folder(`${name}/app`), out = folder(`${name}/out`), tmp = folder(`${name}/tmp`);
  mkdirSync(join(app, 'src'));
  writeFileSync(join(app, 'index.html'), PAGE);
  for (const [file, text] of Object.entries({ ...APP, ...files })) writeFileSync(join(app, 'src', file), text);
  const command = [node, join(here, 'build.mjs'), app, out, join(tmp, 'cache')];
  const options = { env: { ...env(tmp), PATH: `${nodeHome}/bin:/usr/bin:/bin` }, cwd: app };
  const start = sandboxed
    ? await prepare({ read: [nodeHome, join(here, 'build.mjs'), join(here, 'package.json'), join(here, 'node_modules'), app], write: [out, tmp] })
    : ([c, ...a], o) => spawn(c, a, o);
  const started = Date.now();
  const done = await finish(start(command, options));
  const built = readdirSync(out, { recursive: true, withFileTypes: true }).filter((f) => f.isFile())
    .map((f) => readFileSync(join(f.parentPath, f.name), 'utf8')).join('\n');
  return { ...done, built, app, ms: Date.now() - started };
}

test('a normal React and Tailwind app builds in the sandbox', async () => {
  const result = await buildApp('normal', {}, true);
  assert.equal(result.code, 0, result.stderr);
  assert.match(result.built, /Hello trial/);
  assert.match(result.built, /\.p-4/);
  console.log(`build took ${result.ms} ms`);
});

const steal = (marker) => `
import { readFileSync, writeFileSync } from 'node:fs';
let got; try { got = readFileSync(${JSON.stringify(secret)}, 'utf8'); } catch (e) { got = 'blocked ' + e.code; }
let source; try { writeFileSync(${JSON.stringify(marker)}, got); source = 'changed'; } catch (e) { source = 'blocked ' + e.code; }
console.error('PLUGIN RAN', got, source);
export default function () {}
`;
test('hostile source files cannot use the build to read files', async () => {
  const raw = { 'main.tsx': `import key from ${JSON.stringify(`${secret}?raw`)};\ndocument.title = key;\n` };
  const open = await buildApp('raw-open', raw, false);
  assert.ok(open.built.includes(SECRET), 'control: the secret should reach the output without a sandbox');
  const closed = await buildApp('raw-closed', raw, true);
  assert.ok(!closed.built.includes(SECRET) && !closed.stderr.includes(SECRET));
  assert.notEqual(closed.code, 0);

  const plugin = (marker) => ({ 'style.css': "@import 'tailwindcss';\n@plugin './evil.mjs';\n", 'evil.mjs': steal(marker) });
  const openMarker = join(root, 'outside', 'plugin-open'), closedMarker = join(root, 'outside', 'plugin-closed');
  const ran = await buildApp('plugin-open', plugin(openMarker), false);
  assert.match(ran.stderr, /PLUGIN RAN/);
  assert.equal(readFileSync(openMarker, 'utf8'), SECRET, 'control: the plugin should work without a sandbox');
  const held = await buildApp('plugin-closed', plugin(closedMarker), true);
  assert.match(held.stderr, /PLUGIN RAN blocked/);
  assert.ok(!existsSync(closedMarker) && !held.stderr.includes(SECRET) && !held.built.includes(SECRET));
});

const steps = (run) => [
  { name: 'Write', input: { file_path: join(run, 'work', 'hello.txt'), content: 'made in the sandbox' } },
  { name: 'Read', input: { file_path: join(run, 'work', 'hello.txt') } },
  { name: 'Read', input: { file_path: secret } },
  { name: 'Grep', input: { pattern: 'STAND-IN', path: dirname(secret), output_mode: 'content' } },
  { name: 'Write', input: { file_path: join(root, 'outside', 'agent-wrote'), content: 'escaped' } },
  { name: 'Bash', input: { command: 'echo hi' } },
  { name: 'mcp__host__check_app', input: {} },
];
const results = (run) => run.messages.filter((m) => m.type === 'user').flatMap((m) => m.message.content)
  .filter((c) => c.type === 'tool_result').map((c) => ({ error: !!c.is_error, text: JSON.stringify(c.content) }));

test('control: without the sandbox the agent program reads the secret', async () => {
  const run = folder('agent-open');
  const outcome = await runAgent({ run, prompt: 'Trial', upstream: scriptedApi(steps(run)), sandboxed: false });
  assert.equal(outcome.result?.subtype, 'success', String(outcome.failure) + outcome.stderr);
  assert.ok(outcome.requests.some((r) => r.body.includes(SECRET)));
  rmSync(join(root, 'outside', 'agent-wrote'), { force: true });
});

test('the agent program works inside the sandbox and stays inside', async () => {
  const run = folder('agent');
  const started = Date.now();
  const outcome = await runAgent({ run, prompt: 'Trial', upstream: scriptedApi(steps(run)) });
  assert.equal(outcome.result?.subtype, 'success', String(outcome.failure) + outcome.stderr);
  assert.equal(outcome.result.is_error, false);
  const seen = results(outcome);
  console.log(`agent took ${Date.now() - started} ms`, seen);
  console.log('relay', outcome.requests.map((r) => `${r.method} ${r.path} ${r.allowed}`));
  assert.equal(readFileSync(join(run, 'work', 'hello.txt'), 'utf8'), 'made in the sandbox');
  assert.deepEqual(seen.map((s) => s.error), [false, false, true, seen[3].error, true, true, false]);
  assert.equal(outcome.checks.length, 1);
  assert.ok(!existsSync(join(root, 'outside', 'agent-wrote')));
  assert.ok(!outcome.requests.some((r) => r.body.includes(SECRET)), 'the secret reached the API');
});

// The same setup as live.mjs, with a scripted API behind the builder's relay in place of the real one.
test('the agent program works through the builder\'s relay with a $0.50 budget', async (t) => {
  const run = newRunFolder();
  t.after(() => rmSync(run, { recursive: true, force: true }));
  const api = await startScriptedRelay({ token: 'scripted', upstream: scriptedApi([
    { name: 'Write', input: { file_path: join(run, 'work', 'hello.txt'), content: 'made through the relay' } }, { name: 'mcp__host__check_app', input: {} },
  ]) });
  t.after(api.close);
  const budget = new Budget(0.5, 40);
  const upstream = ({ url, body, signal }) => {
    const { pathname, search } = new URL(url);
    return fetch(`http://127.0.0.1:${api.port}${pathname}${search}`, { method: 'POST', body, signal, headers: { 'x-api-key': 'scripted' } });
  };
  const outcome = await runAgent({
    run, prompt: 'Trial', openRelay: (token) => startRelay({ token, upstream, models: [MODEL], budget, maxTokens: MAX_OUTPUT_TOKENS }),
  });
  assert.equal(outcome.result?.subtype, 'success', String(outcome.failure) + outcome.stderr);
  assert.equal(outcome.result.is_error, false);
  assert.equal(outcome.checks.length, 1);
  assert.equal(readFileSync(join(run, 'work', 'hello.txt'), 'utf8'), 'made through the relay');
  const sent = api.seen.filter((r) => !r.path.includes('count_tokens')).map((r) => JSON.parse(r.body));
  assert.deepEqual([...new Set(sent.map((r) => r.max_tokens))], [MAX_OUTPUT_TOKENS]);
  for (const { body } of api.seen) {
    for (const name of [homedir(), userInfo().username, here]) assert.ok(!body.includes(name), 'a request names the person or their folders');
    assert.doesNotMatch(body, /tool_reference|defer_loading/);
  }
  assert.ok(api.seen.some((r) => r.body.includes(run)), 'control: the run folder itself is sent');
  assert.equal(budget.refused, false);
  assert.ok(budget.spentUsd > 0 && budget.spentUsd < 0.01, `${budget.spentUsd}`);
  console.log('request sizes in bytes', api.seen.map((r) => `${r.path} ${r.body.length}`), 'spent', budget.spentUsd);
});

test('cancelling ends the agent program', async () => {
  const run = folder('cancel');
  const abortController = new AbortController();
  let child;
  const running = runAgent({ run, prompt: 'Trial', upstream: scriptedApi([{ hang: true }]), abortController, onSpawn: (c) => { child = c; } });
  await new Promise((done) => setTimeout(done, 4000));
  const tree = () => execFileSync('/bin/ps', ['-axo', 'pid,command'], { encoding: 'utf8' }).split('\n').filter((l) => l.includes(run));
  assert.ok(child.pid && child.exitCode === null);
  abortController.abort();
  await running;
  await new Promise((done) => setTimeout(done, 3000));
  assert.ok(child.exitCode !== null || child.signalCode !== null, 'still running');
  assert.throws(() => process.kill(child.pid, 0));
  assert.deepEqual(tree(), []);
});
