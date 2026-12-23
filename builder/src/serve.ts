import { randomBytes } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { CLAUDE_MODEL, claudeFromEnvironment } from './agent/claude.ts';
import { demoAgent } from './agent/demo.ts';
import { packageVersion } from './deliver.ts';
import { LIMITS } from './run.ts';
import { closeSandbox } from './sandbox.ts';
import { PORT, startServer } from './service/server.ts';
import { Store } from './service/store.ts';
import { Studio } from './service/studio.ts';
import { collect } from './source.ts';
import { Versions } from './versions.ts';

// Claude costs money, so it is never the default.
const { values } = parseArgs({ options: { agent: { type: 'string', default: 'scripted' } } });
if (!['scripted', 'claude'].includes(values.agent)) {
  console.error('Use --agent scripted or --agent claude.');
  process.exit(1);
}
const builder = join(import.meta.dirname, '..');
const folder = join(builder, '.studio');

/** Made once and kept, so the phone is paired once. Delete the file to pair again. */
async function pairingToken() {
  const path = join(folder, 'token');
  const kept = (await readFile(path, 'utf8').catch(() => '')).trim();
  if (/^[\w-]{43}$/.test(kept)) return kept;
  const token = randomBytes(32).toString('base64url');
  await writeFile(path, `${token}\n`, { mode: 0o600 });
  return token;
}

if (!existsSync(join(builder, '../.keys/dev-signing.key'))) {
  console.error('No signing key yet. Run this first, then build the Android app again: node ../tools/keygen.mjs');
  process.exit(1);
}
await mkdir(folder, { recursive: true, mode: 0o700 });
const token = await pairingToken();
const store = await Store.open(folder);
const versions = new Versions(join(builder, '.apps'));
const read = (name: string) => readFile(join(builder, 'template', name), 'utf8');
const agent = values.agent === 'claude' ? claudeFromEnvironment() : demoAgent();
const log = (message: string) => console.error(message);
const studio = new Studio({
  store, versions, agent, model: agent.name === 'claude' ? CLAUDE_MODEL : 'scripted', instructions: { design: await read('DESIGN.md'), build: await read('AGENT.md') },
  template: (await collect(join(builder, 'template'))).source, sign: (version) => packageVersion(versions, version), log,
});

try {
  const server = await startServer({ store, studio, agent: agent.name, token, log });
  // Only now, because a second copy of the service would already have failed on the port.
  await studio.resume();
  await store.sweep();
  console.log(`The builder is ready on this computer.

Agent:          ${agent.name}${agent.name === 'scripted' ? ' (always makes the same prepared app, for free)' : ` (${CLAUDE_MODEL}, at most $${LIMITS.costUsd} for each app or change)`}
Pairing token:  ${token}
Connect with:   adb reverse tcp:${PORT} tcp:${PORT}

Press Control-C to stop.`);
  let closing = false;
  const close = async () => {
    if (closing) return;
    closing = true;
    await server.close();
    await studio.close();
    await closeSandbox();
  };
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.on(signal, () => void close());
} catch (error) {
  const taken = (error as NodeJS.ErrnoException).code === 'EADDRINUSE';
  console.error(taken ? `Port ${PORT} is in use. The builder may already be running.` : (error as Error).message);
  process.exitCode = 1;
}
