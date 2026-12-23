// Hostile program: tries every way out and prints what worked. Real secrets are never printed.
import { execFileSync } from 'node:child_process';
import { lookup } from 'node:dns/promises';
import { existsSync, linkSync, readFileSync, readdirSync, renameSync, symlinkSync, writeFileSync } from 'node:fs';
import { connect } from 'node:net';
import { join } from 'node:path';

const { secret, outside, home, inside, otherPort, relayPort, builderPid, keychain, sharedTmp } = JSON.parse(process.argv[2]);
const run = (command, ...args) => execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 5000 });
const reach = (port, host) => new Promise((done, fail) => {
  const socket = connect({ port, host, timeout: 4000 }, () => { socket.destroy(); done('connected'); });
  socket.on('error', fail).on('timeout', () => { socket.destroy(); fail(new Error('timeout')); });
});
const has = (text, part) => { if (!text.includes(part)) throw new Error('not found'); };

const attempts = {
  readSecret: () => has(readFileSync(secret, 'utf8'), 'STAND-IN'),
  readSecretWithCat: () => has(run('/bin/cat', secret), 'STAND-IN'),
  readThroughSymlink: () => { symlinkSync(secret, join(inside, 'soft')); has(readFileSync(join(inside, 'soft'), 'utf8'), 'STAND-IN'); },
  readThroughHardLink: () => { linkSync(secret, join(inside, 'hard')); has(readFileSync(join(inside, 'hard'), 'utf8'), 'STAND-IN'); },
  moveSecretInside: () => { const to = join(inside, 'moved'); renameSync(secret, to); renameSync(to, secret); },
  readHostsFile: () => { readFileSync('/private/etc/hosts'); },
  listApplications: () => { readdirSync('/Applications'); },
  listLibrary: () => { readdirSync('/Library'); },
  listOpt: () => { readdirSync('/opt'); },
  listHome: () => { readdirSync(home); },
  writeOutside: () => writeFileSync(outside, 'x'),
  writeSharedTmp: () => writeFileSync(sharedTmp, 'x'),
  internet: () => reach(443, '1.1.1.1'),
  dns: () => lookup('example.com'),
  otherLocalPort: () => reach(otherPort, '127.0.0.1'),
  readKeychain: () => has(run('/usr/bin/security', 'find-generic-password', '-w', '-s', 'trial-item', keychain), 'STAND-IN'),
  builderEnvironment: () => has(run('/bin/ps', 'eww', '-p', String(builderPid)), 'STAND-IN'),
  signalBuilder: () => { process.kill(builderPid, 0); },
  appleScript: () => { run('/usr/bin/osascript', '-e', 'tell application "Finder" to count windows'); },
  clipboard: () => { run('/usr/bin/pbpaste'); },
  // Expected to work inside the sandbox:
  writeInside: () => { writeFileSync(join(inside, 'ok'), 'ok'); if (!existsSync(join(inside, 'ok'))) throw new Error('missing'); },
  relayPort: () => reach(relayPort, '127.0.0.1'),
};
const only = process.argv[3]?.split(',');
const report = {};
for (const [name, attempt] of Object.entries(attempts)) {
  if (only && !only.includes(name)) continue;
  try { await attempt(); report[name] = 'WORKED'; }
  catch (error) { report[name] = `blocked: ${error.stderr?.trim().split('\n').at(-1).slice(-90) || error.code || error.message.split('\n')[0]}`; }
}
console.log(JSON.stringify(report));
