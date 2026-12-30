// The listing in the real checks: a finished app carries it, a missing one fails alone and late, and it is named
// together with whatever else is wrong.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { AppChecker } from '../src/check/checker.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const identity = { id: 'dev.miniapp.made.books', versionCode: 1 };
const listing = () => JSON.parse(books.get('listing.json')!.toString()) as { wish: string };

test('a finished app passes with its listing, and the check hands the listing on', async () => {
  const result = await new AppChecker({ identity, said: ['Somewhere to keep the books I mean to read'] }).check(books);
  assert.deepEqual(result.problems, []);
  assert.equal(result.listing?.tagline, 'Reading list');
  assert.equal(result.ran.at(-1), 'listing');
});

test('an app without a listing fails only on that, and is still handed on as a working app', async () => {
  const source = new Map(books);
  source.delete('listing.json');
  const result = await new AppChecker({ identity }).check(source);
  assert.equal(result.passed, false);
  assert.deepEqual(
    result.problems.map((p) => p.group),
    ['listing'],
  );
  assert.match(result.problems[0]!.message, /listing\.json is missing/);
  assert.ok(result.app && !result.listing, 'the app itself passed');
  assert.ok(
    result.shots.some((shot) => shot.name === 'First screen, light') &&
      result.shots.some((shot) => shot.name === 'First screen, dark'),
  );
});

test('a wish in the words of the person is named in the same check as a mistake in the app', async () => {
  const said = ['I am Robin and I want a list of the books I borrowed from my sister Kim'];
  const wrong = withFiles(books, {
    'listing.json': JSON.stringify({ ...listing(), wish: 'A list of the books I borrowed from my sister Kim' }),
    'scenario.json': '{ "scenarios": [] }',
  });
  const result = await new AppChecker({ identity, said }).check(wrong);
  assert.deepEqual([...new Set(result.problems.map((p) => p.group))], ['rules', 'listing']);
  const listed = result.problems
    .filter((p) => p.group === 'listing')
    .map((p) => p.message)
    .join('\n');
  assert.match(listed, /wish repeats the person's own words/);
  assert.match(listed, /wish has "Kim" from the person's message in it/);
  assert.equal(result.app, undefined);
});
