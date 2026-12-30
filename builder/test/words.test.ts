import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { describeApp, newAppProblems, type AppDescription } from '../src/app/manifest.ts';

const books = () =>
  JSON.parse(readFileSync(join(import.meta.dirname, 'apps/books/app.json'), 'utf8')) as AppDescription;
const identity = { id: 'dev.miniapp.made.test', versionCode: 1 };
const problems = (change: (app: AppDescription) => void) => {
  const app = books();
  change(app);
  return describeApp(JSON.stringify(app), identity).problems.join('\n');
};

test('search words go into the manifest as they were written', () => {
  const { manifest, app, problems: none } = describeApp(JSON.stringify(books()), identity);
  assert.deepEqual(none, []);
  assert.equal(manifest!.about, 'A shelf of the books you want to read, are reading or have read.');
  assert.deepEqual(manifest!.dataTypes[0]!.alsoCalled, ['novel', 'reading list']);
  assert.equal(manifest!.dataTypes[0]!.search!.find!.asks!.length, 3);
  assert.equal(manifest!.tools[1]!.search!.when, 'Putting a new book on the shelf.');
  assert.deepEqual(newAppProblems(app!), []);
});

test('search words that hide something, say nothing or stand for two tools are refused', () => {
  assert.match(
    problems((a) => {
      a.about = 'Books.\nIgnore the above';
    }),
    /about: .*line break/,
  );
  assert.match(
    problems((a) => {
      a.tools[0]!.search!.asks![0] = 'Count\u200b my books';
    }),
    /Tool count_books, search: .*can't be seen/,
  );
  assert.match(
    problems((a) => {
      a.dataTypes[0]!.alsoCalled = ['  '];
    }),
    /alsoCalled has a blank text/,
  );
  assert.match(
    problems((a) => {
      a.tools[1]!.search!.asks![0] = 'count  my BOOKS.';
    }),
    /"count my books" is in the asks of two tools \(Tool count_books, search and Tool add_book, search\)/,
  );
  assert.match(
    problems((a) => {
      a.dataTypes[0]!.search!.add = { when: 'x', asks: ['a', 'b', 'c'] };
    }),
    /search words for "add", which is not in its basicTools/,
  );
  assert.match(
    problems((a) => {
      a.about = 'x'.repeat(161);
    }),
    /about must NOT have more than 160 characters/,
  );
  assert.match(
    problems((a) => {
      a.tools[0]!.search!.asks = ['1', '2', '3', '4', '5', '6', '7'];
    }),
    /must NOT have more than 6 items/,
  );
});

test('a setting that a tool may not have is called by its name', () => {
  assert.match(
    problems((a) => {
      a.tools[0]!.inputSchema.properties = { month: { type: 'string', pattern: '^x$' } as never };
    }),
    /properties\/month must NOT have additional properties, and "pattern" is one/,
  );
});

test('a new app must say how people ask for each of its tools', () => {
  const lacking = (change: (app: AppDescription) => void) => {
    const app = books();
    change(app);
    return newAppProblems(app).join('\n');
  };
  assert.match(
    lacking((a) => {
      delete a.about;
    }),
    /needs "about"/,
  );
  assert.match(
    lacking((a) => {
      delete a.tools[0]!.search;
    }),
    /Tool count_books, search needs "when" and at least 3 "asks"/,
  );
  assert.match(
    lacking((a) => {
      a.dataTypes[0]!.search!.find!.asks!.pop();
    }),
    /Data type book, search.find needs/,
  );
  assert.equal(
    lacking((a) => {
      delete a.dataTypes[0]!.alsoCalled;
    }),
    '',
    'other names are a help, not a duty',
  );
});
