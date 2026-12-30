import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { SandboxManager } from '@anthropic-ai/sandbox-runtime';
import type { Command } from './process.ts';

export interface Access {
  /** Everything else is unreadable, apart from the system's own programs and libraries. */
  read: string[];
  write: string[];
  /** Ports on this computer the program may connect to. Nothing else on the network is reachable. Only macOS can do this. */
  localPorts?: number[];
}

const LINUX = process.platform === 'linux';
// What programs need to start. None of it is personal.
const SYSTEM = LINUX
  ? // The sandbox makes its own /dev, /proc and list of programs there.
    [
      '/usr',
      '/bin',
      '/sbin',
      '/lib',
      '/lib64',
      '/etc/ld.so.cache',
      '/etc/ssl',
      '/etc/localtime',
      '/etc/alternatives',
      // The sandbox's own helper, which it starts inside.
      join(dirname(fileURLToPath(import.meta.resolve('@anthropic-ai/sandbox-runtime'))), '../vendor/seccomp'),
    ]
  : [
      '/usr/lib',
      '/usr/share',
      '/usr/bin',
      '/bin',
      '/System/Library',
      '/System/Volumes/Preboot/Cryptexes',
      '/System/Cryptexes',
      '/private/etc/ssl',
      '/private/var/db/timezone',
      '/private/var/db/dyld',
      '/private/var/select',
      '/Library/Preferences/Logging',
      // Not all of /dev, which would include the person's other terminals.
      '/dev/null',
      '/dev/zero',
      '/dev/random',
      '/dev/urandom',
      '/dev/fd',
      '/dev/dtracehelper',
    ];
const literal = (path: string) => ({ path, literal: true as const });
const quote = (text: string) => `'${text.replaceAll("'", `'\\''`)}'`;

function configFor(access: Access) {
  return {
    network: { allowedDomains: [], deniedDomains: [], strictAllowlist: true, allowLocalPorts: access.localPorts ?? [] },
    filesystem: {
      denyRead: [literal('/')],
      allowRead: [...SYSTEM, ...access.read, ...access.write].map(literal),
      allowWrite: access.write.map(literal),
      // sandbox-runtime makes this folder writable by default, and every run would share it.
      denyWrite: [literal(LINUX ? '/tmp/claude' : '/private/tmp/claude')],
    },
  };
}

/**
 * sandbox-runtime looks for bash with `which`, gives that one second, and says that there is no bash when the
 * computer is too busy to answer in time. Without another try, a busy computer would end a whole build.
 */
async function patiently<T>(work: () => Promise<T>): Promise<T> {
  for (let tries = 1; ; tries++) {
    try {
      return await work();
    } catch (error) {
      if (tries === 10 || !/not found in PATH/.test(String(error))) throw error;
      await new Promise((done) => setTimeout(done, 200 * tries));
    }
  }
}

let queue: Promise<unknown> = Promise.resolve();
let ready = false;

/**
 * Prepares a sandbox and returns a function that puts a command in it. Preparing is separate because the
 * Agent SDK's spawn hook cannot wait.
 *
 * Local ports belong to sandbox-runtime's session, not to one command. The settings are therefore
 * replaced before each wrap, and wraps never overlap, so a build cannot inherit the agent's port.
 */
export function prepareSandbox(access: Access, tmp: string): Promise<(command: Command) => Command> {
  const next = queue.then(async () => {
    // sandbox-runtime ignores the setting there, and the program would fail later without a reason.
    if (LINUX && access.localPorts?.length) throw new Error('A sandboxed program can use a local port only on macOS.');
    if (ready) SandboxManager.updateConfig(configFor(access));
    else await SandboxManager.initialize(configFor(access));
    ready = true;
    // The returned `env` is the builder's whole environment, keys included, so it is not used.
    const { argv } = await patiently(() =>
      SandboxManager.wrapWithSandboxArgv(
        `export TMPDIR=${quote(tmp)}; run="$SANDBOX_RUN"; unset SANDBOX_RUN; eval "exec $run"`,
        '/bin/bash',
      ),
    );
    return (command: Command): Command => ({
      argv,
      cwd: command.cwd,
      env: { ...command.env, SANDBOX_RUN: command.argv.map(quote).join(' ') },
    });
  });
  queue = next.catch(() => {});
  return next;
}

/**
 * sandbox-runtime waits without an end for connections that are still open. On Linux that has kept a finished
 * program running until it was stopped from outside, so there is a limit.
 */
export async function closeSandbox(limitMs = 10_000, reset = () => SandboxManager.reset()) {
  await queue;
  if (!ready) return;
  ready = false;
  let timer: NodeJS.Timeout | undefined;
  const late = new Promise<void>((done) => {
    timer = setTimeout(done, limitMs);
  });
  try {
    await Promise.race([reset(), late]);
  } finally {
    clearTimeout(timer);
  }
}
