// Free checks for a mini-app folder: node src/cli.ts check <folder> [--shots <folder>]
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { AppChecker } from './check.ts';
import type { Checked } from './checks.ts';
import { closeSandbox } from './sandbox.ts';
import { collect } from './source.ts';

const { positionals: [command, folder], values: { shots } } = parseArgs({ allowPositionals: true, options: { shots: { type: 'string' } } });
if (command !== 'check' || !folder) {
  console.error('Use: npm run check-app -- <folder> [--shots <folder>]');
  process.exit(2);
}
const stop = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.once(signal, () => stop.abort());

const { source, problems } = await collect(folder);
const result: Checked = problems.length ? { passed: false, problems, ran: ['rules'], shots: [] }
  : await new AppChecker({ identity: { id: 'dev.miniapp.made.check', versionCode: 1 } }).check(source, stop.signal);
await closeSandbox();
for (const { group, message } of result.problems) console.log(`[${group}] ${message}`);
if (shots) {
  await mkdir(shots, { recursive: true });
  for (const [i, shot] of result.shots.entries()) await writeFile(join(shots, `${i + 1}.png`), shot.png);
}
console.log(result.passed ? `Passed: ${result.ran.join(', ')}` : `Failed after: ${result.ran.join(', ')}`);
process.exitCode = result.passed ? 0 : 1;
