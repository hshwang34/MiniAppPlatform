// Writes all code in the project's format: node tools/format.mjs
// Biome for TypeScript, JavaScript and JSON, ktlint for Kotlin, ruff for Python. What they can't fix by themselves, such as
// a long text, they say.
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const ruff = readFileSync(join(root, 'phone-agent/ruff.toml'), 'utf8').match(/==([\d.]+)/)[1];
const commands = [
  ['.', 'tools/node_modules/.bin/biome', 'format', '--write'],
  ['.', './gradlew', 'ktlintFormat'],
  ['phone-agent', 'uvx', `ruff@${ruff}`, 'format'],
];
for (const [folder, program, ...args] of commands) {
  console.log(`\n> ${folder}: ${program} ${args.join(' ')}`);
  const { status, error } = spawnSync(program, args, { cwd: join(root, folder), stdio: 'inherit' });
  if (error) console.error(`${error.message}. docs/DEVELOPING.md says what to install.`);
  if (status !== 0) process.exitCode = 1;
}
