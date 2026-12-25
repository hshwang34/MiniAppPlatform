// What the catalog holds back is, for the designer, the builder and every check, not there. This file runs with the
// catalog as it is shipped. The tests that import ./everything.ts keep proving the rules of what is held back.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { CATALOG, OWN_ADDRESSES, outsideProblems, asOutside, standIn, usesLines, type Block } from '../src/catalog.ts';
import { buildersBlocks, designersBlocks, filled, instructions, kitModule, kitTexts } from '../src/kit.ts';
import { describeApp } from '../src/manifest.ts';
import { designerRules } from '../src/mockup/looks.ts';
import { buildShape, changeShape } from '../src/mockup/mockup.ts';
import { planShape, usesProblems, usesShape } from '../src/plan.ts';
import { collect } from '../src/source.ts';

const file = JSON.parse(readFileSync(join(import.meta.dirname, '../../schema/catalog.json'), 'utf8')) as { ownAddresses: boolean; blocks: Block[] };
const held = file.blocks.filter((b) => !b.released);
/** Every way the texts for an agent name an address of the app's own. */
const OWN = /web\.get|web\/get|"web"|capability: 'web'|"addresses"|\d addresses|own address|or an address|, an address|, address|web address of|address of (?:the person's|your) own|https:\/\/api\.example/i;

test('the catalog says what is released', () => {
  assert.equal(file.ownAddresses, false);
  assert.deepEqual(file.blocks.map((b) => [b.name, b.released]), [['weather', true], ['health', false]]);
  assert.deepEqual(CATALOG.map((b) => b.name), ['weather']);
  assert.equal(OWN_ADDRESSES, false);
});

test('no instruction and no file of the kit says a word of what is held back', async () => {
  const kit = [...await kitTexts()].map(([name, bytes]) => [`kit ${name}`, bytes.toString()] as const);
  const texts: (readonly [string, string])[] = [
    ['AGENT.md', await instructions('AGENT.md')], ['PLAN.md', await instructions('PLAN.md')], ['the designer', await designerRules()],
    ['blocks for the builder', buildersBlocks()], ['blocks for the designer', designersBlocks()], ['blocks.ts', kitModule()], ...kit,
    ['the plan tool', JSON.stringify(planShape.toJSONSchema())], ['the designer\'s tools', JSON.stringify([buildShape, changeShape].map((shape) => shape.toJSONSchema()))],
  ];
  for (const [name, text] of texts) {
    assert.equal(OWN.exec(text)?.[0], undefined, name);
    assert.equal(/\{\{[#/]own\}\}/.exec(text)?.[0], undefined, name);
    for (const block of held) {
      assert.equal(new RegExp(`\\b${block.name}\\b`, 'i').exec(text)?.[0], undefined, `${name} names ${block.name}`);
      for (const o of block.operations) assert.ok(!text.includes(o.says) && !text.includes(o.title === block.title ? o.says : `, ${o.title}:`), `${name} names ${block.name}.${o.name}`);
    }
  }
  // The released block is still all there.
  assert.match(await instructions('AGENT.md'), /Weather \(Open-Meteo\)[\s\S]*`forecast`/);
  assert.match(kitModule(), /weather: \{\n {4}forecast:/);
});

test('with everything switched on, the same texts name it again', async () => {
  const agent = filled(readFileSync(join(import.meta.dirname, '../template/AGENT.md'), 'utf8'), file.blocks, true);
  assert.match(agent, /web\.get\('https:\/\/api\.example\.org\/v1\/today'\)/);
  assert.match(agent, /"capability": "web"/);
  assert.match(agent, /Ask for a block or an address in `app\.json`/);
  assert.match(agent, /Health[\s\S]*`steps`/);
  assert.doesNotMatch(agent, /\{\{[#/]own\}\}/);
  assert.match(kitModule(file.blocks, true), /export const web = \{[\s\S]*later<unknown>\('web\/get'/);
  assert.match(kitModule(file.blocks, true), /health: \{\n {4}steps:/);
  assert.doesNotMatch(kitModule(file.blocks, false), /web/);
});

test('an app can declare nothing that is held back', async () => {
  const walks = (await collect(join(import.meta.dirname, 'apps', 'walks'))).source;
  const describe = (access: unknown) => describeApp(JSON.stringify({ ...JSON.parse(walks.get('app.json')!.toString()), access }), { id: 'dev.miniapp.made.walks', versionCode: 1 }).problems.join('\n');
  const weather = { capability: 'block', name: 'weather', operations: ['forecast'], reason: 'Shows the weather.' };
  assert.equal(describe([weather]), '');
  for (const block of held) {
    const said = describe([weather, { capability: 'block', name: block.name, operations: [block.operations[0]!.name], reason: 'Shows them.' }]);
    assert.match(said, new RegExp(`There is no block "${block.name}"\\. There are weather\\.`));
  }
  const web = describe([weather, { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'Loads them.' }]);
  assert.match(web, /An app can't use "web"/);
  assert.doesNotMatch(web, /address/);
});

test('the agreed list can name nothing that is held back', () => {
  assert.deepEqual(usesProblems({ blocks: [{ name: 'weather', operations: ['forecast'] }] }), []);
  assert.match(usesProblems({ blocks: [{ name: 'health', operations: ['steps'], days: 7 }] }).join(), /There is no block "health"/);
  assert.match(outsideProblems(asOutside({ addresses: ['https://api.example.org/v1/'] })).join(), /can't use "web"/);
  // The designer and the builder can't even send one: the tools have no such field.
  assert.equal(usesShape.safeParse({ addresses: ['https://api.example.org/v1/'] }).success, false);
  assert.equal(usesShape.safeParse({ blocks: [{ name: 'weather', operations: ['forecast'] }] }).success, true);
  assert.deepEqual(usesLines({ blocks: [{ name: 'health', operations: ['steps'] }, { name: 'weather', operations: ['forecast'] }] }), ['Uses Weather (Open-Meteo).']);
});

test('nothing stands in for what is held back', () => {
  assert.ok('data' in standIn('weather', 'forecast', 'ok', '2026-07-15'));
  for (const block of held) assert.throws(() => standIn(block.name, block.operations[0]!.name, 'ok', '2026-07-15'), /no stand-in/);
});
