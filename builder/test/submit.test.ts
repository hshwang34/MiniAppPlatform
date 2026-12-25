import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Manifest } from '../src/manifest.ts';
import { entryOf, factsOf } from '../src/playground/submit.ts';
import type { StudioEvent } from '../src/service/contract.ts';

const manifest = {
  formatVersion: 1, id: 'dev.miniapp.made.x', name: 'Year wall', version: '1.0', versionCode: 1, about: 'Your year.', access: [], tools: [],
  dataTypes: [{ name: 'day', title: 'Day', schema: { type: 'object', properties: { mood: { type: 'string', title: 'Mood' }, note: { type: 'string' } } } }],
} as unknown as Manifest;
const at = (list: object[]) => list.map((e, i) => ({ id: i + 1, at: '2026-12-24T10:00:00Z', step: 'ready', ...e })) as StudioEvent[];
const notes = (text: string) => ({ type: 'notes', notes: ['for', 'moment', 'does', 'keeps', 'feel'].map((about) => ({ about, title: about, text, guess: false })) });
const proposal = (id: string) => ({ type: 'proposal', version: id, name: 'Year wall', summary: 'S', statements: [`true in ${id}`], guesses: [], changes: [], choices: [{ id: 'build', label: 'Build it' }] });
const ready = (version: number) => ({ type: 'ready', name: 'Year wall', appId: manifest.id, version, resetsAccess: false, package: { fileId: 'f', fileName: 'n', bytes: 1, sha256: String(version).repeat(64) } });
const events = at([
  { type: 'said', from: 'person', text: 'I was so sad after the divorce' }, notes('old'), notes('first'), proposal('v1'), { type: 'answered', eventId: 4, choice: 'not-yet' },
  proposal('v2'), { type: 'answered', eventId: 6, choice: 'build' }, ready(1), notes('later'), proposal('v3'),
]);
const card = { purpose: 'See how your days felt', action: 'Pick how the day was', keeps: 'Each day\'s mood and note', words: ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'] };

test('a card is written from what was agreed for this version, and not from the person\'s own words', () => {
  const facts = factsOf(manifest, events);
  assert.deepEqual(facts, {
    name: 'Year wall', about: 'Your year.', notes: { for: 'first', moment: 'first', does: 'first', keeps: 'first', feel: 'first' },
    statements: ['true in v2'], saved: ['Day: Mood, note'],
  });
  assert.doesNotMatch(JSON.stringify(facts), /divorce/);
});

test('an app is sent with the package that was signed for that version', () => {
  const entry = entryOf({ manifest, events, card, author: 'us', state: 'listed', mayRemix: true });
  assert.equal(entry.sha256, '1'.repeat(64));
  assert.deepEqual([entry.id, entry.version, entry.about, entry.moment, entry.statements, entry.card], [manifest.id, 1, 'Your year.', 'first', ['true in v2'], card]);
});

test('an app that was never signed can\'t be sent', () => {
  assert.throws(() => factsOf({ ...manifest, versionCode: 2 }, events), /not been signed/);
});
