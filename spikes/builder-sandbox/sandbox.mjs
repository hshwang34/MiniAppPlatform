// Starts programs inside sandbox-runtime with an explicit environment.
import { spawn } from 'node:child_process';
import { SandboxManager } from '@anthropic-ai/sandbox-runtime';

// What macOS programs need to start. None of it is personal.
const SYSTEM = ['/usr/lib', '/usr/share', '/usr/bin', '/bin', '/System/Library', '/System/Volumes/Preboot/Cryptexes', '/System/Cryptexes',
  '/dev/null', '/dev/zero', '/dev/random', '/dev/urandom', '/dev/fd', '/dev/dtracehelper',
  '/private/etc/ssl', '/private/var/db/timezone', '/private/var/db/dyld', '/private/var/select', '/Library/Preferences/Logging'];
const literal = (path) => ({ path, literal: true });

export function sandboxConfig({ read, write = [], localPorts = [] }) {
  return {
    network: { allowedDomains: [], deniedDomains: [], strictAllowlist: true, allowLocalPorts: localPorts },
    filesystem: {
      // Nothing is readable unless listed here.
      denyRead: ['/'].map(literal),
      allowRead: [...SYSTEM, ...read, ...write].map(literal),
      allowWrite: write.map(literal),
      // sandbox-runtime makes this folder writable by default, and every run would share it.
      denyWrite: ['/private/tmp/claude'].map(literal),
    },
  };
}

const quote = (arg) => `'${arg.replaceAll("'", `'\\''`)}'`;

/**
 * allowLocalPorts belongs to the session, not to one command. The config is therefore replaced
 * before each wrap, and wraps never overlap. The profile is fixed once a command is wrapped.
 */
let queue = Promise.resolve();
let ready = false;
export function prepare(options) {
  const next = queue.then(async () => {
    const config = sandboxConfig(options);
    if (ready) SandboxManager.updateConfig(config);
    else await SandboxManager.initialize(config);
    ready = true;
    // The wrapper sets its own TMPDIR, so ours is put back inside. The program arrives later,
    // because the Agent SDK's spawn hook cannot wait for an async wrap.
    const { argv } = await SandboxManager.wrapWithSandboxArgv(
      'export TMPDIR="$RUN_TMP"; run="$RUN_ARGV"; unset RUN_ARGV; eval "exec $run"', '/bin/bash');
    return ([command, ...args], { cwd, env, signal }) =>
      // The wrapper also returns process.env, secrets included. It is ignored on purpose.
      spawn(argv[0], argv.slice(1), {
        cwd, signal, stdio: 'pipe',
        env: { ...env, RUN_ARGV: [command, ...args].map(quote).join(' ') },
      });
  });
  queue = next.catch(() => {});
  return next;
}

export const closeSandbox = () => SandboxManager.reset();
