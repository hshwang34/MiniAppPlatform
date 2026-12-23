import { mkdir, writeFile } from 'node:fs/promises';
import { connect } from 'node:net';
import { join, relative } from 'node:path';
import { parseArgs } from 'node:util';
import { AppChecker } from './check.ts';
import type { Checked } from './checks.ts';
import { findAdb, packageVersion, sendToPhone } from './deliver.ts';
import { closeSandbox } from './sandbox.ts';
import { PORT } from './service/server.ts';
import { Store } from './service/store.ts';
import { collect } from './source.ts';
import { newAppId, Versions } from './versions.ts';

const HELP = `Use: npm run app -- <command>

  check <folder> [--shots <folder>]     Run every check on an app folder
  add <folder> [--app <id>]             Check it, then keep it as a new app or as the next version of one
  back <id> <number>                    Bring back an older version as a new one
  package <id> [--version <number>]     Sign a finished version
  send <id> [--version <number>] [--device <serial>]
                                        Sign it and put it in the phone's Downloads
  projects                              List the projects made with Studio
  delete-project <id>                   Delete one for good, with its conversation, photos and pictures.
                                        Finished versions of the app stay`;

const { positionals: [command, target, extra], values } = parseArgs({
  allowPositionals: true,
  options: { shots: { type: 'string' }, app: { type: 'string' }, version: { type: 'string' }, device: { type: 'string' } },
});
const stop = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.once(signal, () => stop.abort());
const versions = new Versions(join(import.meta.dirname, '../.apps'));

function show(result: Checked) {
  for (const { group, message } of result.problems) console.log(`[${group}] ${message}`);
  console.log(result.passed ? `Passed: ${result.ran.join(', ')}` : `Failed after: ${result.ran.join(', ')}`);
  process.exitCode = result.passed ? 0 : 1;
}

async function check(folder: string, checker: AppChecker): Promise<Checked> {
  const { source, problems } = await collect(folder);
  const result: Checked = problems.length ? { passed: false, problems, ran: ['rules'], shots: [] } : await checker.check(source, stop.signal);
  if (values.shots) {
    await mkdir(values.shots, { recursive: true });
    for (const [i, shot] of result.shots.entries()) await writeFile(join(values.shots, `${i + 1}.png`), shot.png);
  }
  return result;
}

function kept(version: { number: number; manifest: { id: string }; resetsAccess: boolean }) {
  console.log(`Kept as version ${version.number} of ${version.manifest.id}`);
  if (version.resetsAccess) console.log("Installing it turns off the assistant's access to this app, because its tools or saved data changed.");
}

const pick = async () => {
  const version = values.version ? await versions.read(target!, Number(values.version)) : await versions.latest(target!);
  if (!version) throw new Error(`There is no app ${target}.`);
  return version;
};

const studio = () => Store.open(join(import.meta.dirname, '../.studio'));
/** A running service holds its projects in memory and would write a deleted one again. */
const serviceRuns = () => new Promise<boolean>((done) => {
  const socket = connect(PORT, '127.0.0.1', () => { socket.destroy(); done(true); });
  socket.on('error', () => done(false));
});

try {
  if (!target && command !== 'projects') throw new Error(HELP);
  switch (command) {
    case 'check': show(await check(target!, new AppChecker({ identity: { id: 'dev.miniapp.made.check', versionCode: 1 } }))); break;
    case 'add': {
      if (values.app && !(await versions.latest(values.app))) throw new Error(`There is no app ${values.app}.`);
      const result = await check(target!, await versions.checker(values.app ?? newAppId()));
      show(result);
      if (result.app) kept(await versions.add(result.app));
      break;
    }
    case 'back': {
      const { checked, version } = await versions.goBack(target!, Number(extra), stop.signal);
      show(checked);
      if (version) kept(version);
      break;
    }
    case 'package': console.log(relative(process.cwd(), await packageVersion(versions, await pick()))); break;
    case 'send': {
      const version = await pick();
      const file = await packageVersion(versions, version);
      const device = await sendToPhone(file, { adb: findAdb(), device: values.device });
      console.log(`Sent to ${device}. On the phone, open MiniApps, tap Install and choose ${file.split('/').at(-1)} from Downloads.`);
      break;
    }
    case 'projects':
      for (const { project } of (await studio()).all()) console.log(`${project.id}  ${project.createdAt.slice(0, 10)}  ${project.name}`);
      break;
    case 'delete-project':
      if (await serviceRuns()) throw new Error('Stop the service first (Control-C where it runs), then try again.');
      await (await studio()).remove(target!);
      console.log(`Deleted ${target} with its photos.`);
      break;
    default: throw new Error(HELP);
  }
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
} finally {
  await closeSandbox();
}
