// Packs and signs the apps that HandOverTest installs: node packages.mjs <output folder>
// The platform can't remove an app yet, so every run makes apps that no phone has seen before.
import { execFileSync } from 'node:child_process';
import { copyFileSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '../../..');
const [output] = process.argv.slice(2);
const run = Math.floor(Date.now() / 1000);
rmSync(output, { recursive: true, force: true });
mkdirSync(output, { recursive: true });
const folder = mkdtempSync(join(tmpdir(), 'miniapp-'));
mkdirSync(join(folder, 'web'));
writeFileSync(join(folder, 'web/index.html'), '<!doctype html><title>Test</title><p>Installed from Studio</p>');
for (const [app, versions] of Object.entries({ update: 3, leave: 1, stop: 1, swap: 2, open: 1 })) {
  for (let version = 1; version <= versions; version++) {
    const id = `dev.miniapp.test.${app}-${run}`;
    writeFileSync(
      join(folder, 'manifest.json'),
      JSON.stringify({
        formatVersion: 1,
        id,
        name: `Test ${app} ${run}`,
        version: `${version}.0`,
        versionCode: version,
        access: [{ capability: 'records', reason: 'Only a test.' }],
        dataTypes: [
          {
            name: 'note',
            title: 'Note',
            schema: {
              type: 'object',
              properties: { text: { type: 'string', title: 'Text' } },
              additionalProperties: false,
            },
          },
        ],
        tools: [],
      }),
    );
    execFileSync('node', [join(root, 'tools/package.mjs'), folder], { stdio: ['ignore', 'ignore', 'inherit'] });
    const packed = join(root, 'build/packages', `${id}-${version}.miniapp`);
    copyFileSync(packed, join(output, `${app}-${version}.miniapp`));
    rmSync(packed);
  }
}
writeFileSync(join(output, 'run.txt'), String(run));
rmSync(folder, { recursive: true });
