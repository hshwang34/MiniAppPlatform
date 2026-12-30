import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { describeApp } from '../src/app/manifest.ts';
import { readScenarios } from '../src/browser/scenario.ts';

const file = (path: string) => readFileSync(join(import.meta.dirname, '..', path), 'utf8');

test('no dependency is available only under the GPL or AGPL, and every version is fixed', () => {
  for (const folder of ['', 'toolchain/']) {
    const { packages } = JSON.parse(file(`${folder}package-lock.json`)) as {
      packages: Record<string, { license?: string }>;
    };
    const names = Object.entries(packages).filter(([path]) => path);
    assert.ok(names.length > 10);
    for (const [path, { license }] of names) {
      assert.ok(license, `${path} names no license`);
      const choices = license.replace(/[()]/g, '').split(' OR ');
      assert.ok(
        choices.some((c) => !/\bA?GPL/.test(c)),
        `${path} is ${license}`,
      );
    }
    const { dependencies = {}, devDependencies = {} } = JSON.parse(file(`${folder}package.json`));
    for (const [name, version] of Object.entries({ ...dependencies, ...devDependencies }))
      assert.match(String(version), /^\d+\.\d+\.\d+$/, name);
  }
});

test("the agent's instructions match what the builder accepts", () => {
  const guide = file('template/AGENT.md');
  const example = JSON.parse(/```json\n([\s\S]*?)```/.exec(guide)![1]!);
  example.examples.note = Array(3).fill(example.examples.note[0]);
  const { manifest, problems } = describeApp(JSON.stringify(example), { id: 'dev.miniapp.made.a', versionCode: 1 });
  assert.deepEqual(problems, []);
  const steps = [
    { do: 'type', label: 'a', text: 'b' },
    { do: 'choose', label: 'a', option: 'b' },
    { do: 'tap', role: 'button', name: 'a', index: 2 },
    { do: 'reload' },
    { do: 'expectText', text: 'a' },
    { do: 'expectNoText', text: 'a' },
    { do: 'expectCount', role: 'listitem', count: 1 },
    { do: 'callTool', tool: 'count_notes', input: {}, expectText: 'a', expectChanges: 0 },
    { do: 'expectNotification', text: 'a', at: '19:00', repeat: 'daily' },
  ];
  for (const step of [...steps, { do: 'answerAccess' }, { do: 'moveTo' }])
    assert.ok(guide.includes(`\`${step.do}\``), step.do);
  assert.deepEqual(
    readScenarios(JSON.stringify({ scenarios: [{ name: 'a', data: 'many', steps }] }), manifest!).problems,
    [],
  );
});

test("the default look has the design system's values", () => {
  const colors = (css: string) =>
    Object.fromEntries(
      [...css.matchAll(/--([\w-]+): (#[0-9A-F]{6});/gi)].map(([, name, value], i, all) => [
        `${name}${all.findIndex(([, other]) => other === name) < i ? ' dark' : ''}`,
        value,
      ]),
    );
  const mine = colors(file('template/src/kit/theme.css')),
    design = colors(file('../docs/design/tokens.css'));
  assert.ok(Object.keys(mine).length === 16);
  for (const [name, value] of Object.entries(mine)) assert.equal(value, design[name], name);
  assert.ok(!Object.keys(mine).some((name) => name.includes('draft')), 'draft colors belong to the platform');
  for (const name of ['instrument-sans.woff2', 'instrument-sans-OFL.txt']) {
    assert.deepEqual(
      readFileSync(join(import.meta.dirname, '../template/src/kit', name)),
      readFileSync(join(import.meta.dirname, '../../docs/design/fonts', name)),
    );
  }
});

test('an older Node gets a clear message', () => {
  const check = (version: string) =>
    spawnSync(process.execPath, [join(import.meta.dirname, '../node-version.mjs'), version], { encoding: 'utf8' });
  for (const old of ['20.20.0', '24.15.0']) {
    assert.equal(check(old).status, 1);
    assert.match(check(old).stderr, new RegExp(`needs Node 24\\.16 or later, but Node ${old}`));
  }
  for (const good of ['24.16.0', '25.0.0']) assert.equal(check(good).status, 0);
});
