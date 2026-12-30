import { mkdtemp, realpath, rm, stat, writeFile } from 'node:fs/promises';
import { homedir, tmpdir } from 'node:os';
import { basename, join } from 'node:path';
import { PACKAGE_LIMITS } from '../app/bundle.ts';
import { run } from '../system/process.ts';
import { writeWeb, type Version, type Versions } from './versions.ts';

const project = join(import.meta.dirname, '../../..');
const PATH = '/usr/bin:/bin';

/**
 * Signs a finished version with the project's own tool, as a separate short program. The builder never reads
 * the key, no agent tool can reach this, and nothing the agent made is running by now.
 */
export async function packageVersion(versions: Versions, version: Version, root = project): Promise<string> {
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-package-'));
  try {
    await writeWeb(await versions.web(version), join(folder, 'web'));
    await writeFile(join(folder, 'manifest.json'), JSON.stringify(version.manifest, null, 2) + '\n');
    const done = await run(
      { argv: [process.execPath, join(root, 'tools/package.mjs'), folder], cwd: root, env: { PATH } },
      { timeoutMs: 60_000 },
    );
    if (done.code !== 0) throw new Error(done.output.trim().split('\n').slice(0, 5).join('\n') || 'Signing failed.');
    const file = join(root, done.output.trim().split('\n').at(-1)!);
    if ((await stat(file)).size > PACKAGE_LIMITS.MAX_PACKAGE_BYTES)
      throw new Error('The package is larger than 10 MB, so the phone would refuse it.');
    return file;
  } finally {
    await rm(folder, { recursive: true, force: true });
  }
}

/** Puts a package in the phone's Downloads. The person installs it there with the normal Install button. */
export async function sendToPhone(file: string, options: { adb: string; device?: string }): Promise<string> {
  // adb keeps its own key in the home folder, and nothing else from this environment is passed on.
  const adb = async (...args: string[]) => {
    const done = await run(
      { argv: [options.adb, ...args], cwd: tmpdir(), env: { PATH, HOME: homedir() } },
      { timeoutMs: 60_000 },
    );
    if (done.code !== 0)
      throw new Error(
        `adb could not do this: ${done.output.trim().slice(0, 300) || `it ended with code ${done.code}`}`,
      );
    return done.output;
  };
  const ready = [...(await adb('devices')).matchAll(/^(\S+)\tdevice$/gm)].map((m) => m[1]!);
  const device = options.device ?? (ready.length === 1 ? ready[0]! : undefined);
  if (!device)
    throw new Error(
      ready.length
        ? `Several devices are connected. Choose one with --device: ${ready.join(', ')}`
        : 'No phone or emulator is connected.',
    );
  if (!ready.includes(device)) throw new Error(`${device} is not connected.`);
  await adb('-s', device, 'push', file, `/sdcard/Download/${basename(file)}`);
  return device;
}

export function findAdb(env: NodeJS.ProcessEnv = process.env): string {
  const sdk = env.ANDROID_HOME ?? env.ANDROID_SDK_ROOT;
  return sdk ? join(sdk, 'platform-tools/adb') : 'adb';
}
