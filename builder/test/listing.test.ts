// The listing of an app: what the platform shows, finds and suggests. It is text from an AI, so every part is checked
// by code before it is kept.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { test } from 'node:test';
import { readListing, type Listing } from '../src/listing.ts';
import { describeApp } from '../src/manifest.ts';
import { collect } from '../src/source.ts';

const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const { app, manifest } = describeApp(books.get('app.json')!.toString(), { id: 'dev.miniapp.made.books', versionCode: 1 });
const GOOD: Listing = {
  tagline: 'Reading list',
  card: {
    purpose: 'Keep track of the books you want to read',
    action: 'Add a book and mark it as started or finished',
    keeps: 'Each book with its title, day added and status',
    words: ['reading list', 'books', 'novels', 'what to read next', 'library', 'finished books', 'track reading', 'bookshelf'],
  },
  wish: 'A list of the books I want to read, am reading and have finished',
  asks: [
    { ask: 'Add Dune to my Book shelf', tool: 'add_book' },
    { ask: 'How many books are on my Book shelf?', tool: 'count_books' },
    { ask: 'Which books in Book shelf am I reading?', tool: 'book.find' },
  ],
};
const read = (listing: unknown, said: string[] = []) => readListing(typeof listing === 'string' ? listing : JSON.stringify(listing), manifest!, { examples: app!.examples, said });
const wrong = (change: (listing: Listing) => void, said?: string[]) => {
  const listing = structuredClone(GOOD);
  change(listing);
  const { problems, listing: kept } = read(listing, said);
  assert.equal(kept, undefined, 'a listing with a problem is not kept');
  return problems.join('\n');
};

test('a whole listing is kept as it was written', () => {
  assert.deepEqual(read(GOOD), { listing: GOOD, problems: [] });
});

test('a missing listing, one that is not JSON and one with other fields say what to write', () => {
  assert.match(readListing(undefined, manifest!, { examples: {}, said: [] }).problems[0]!, /listing\.json is missing.*tagline.*card.*wish.*asks/s);
  assert.match(read('{').problems[0]!, /listing\.json is not valid JSON/);
  assert.match(read({ ...GOOD, icon: 'book.png' }).problems[0]!, /listing\.json:.*icon/s);
});

test('the tagline says what kind of app it is, in a few words, without the name', () => {
  assert.match(wrong((l) => { l.tagline = 'The very best place for all of your many books'; }), /tagline.*two or three words/);
  assert.match(wrong((l) => { l.tagline = 'Book shelf'; }), /tagline is the name of the app/);
  assert.match(wrong((l) => { l.tagline = ''; }), /tagline is empty/);
  assert.match(wrong((l) => { l.tagline = 'Reading\u202elist'; }), /tagline has a line break or a character that can't be seen/);
});

test('the card keeps the form of the Playground: three plain English lines and eight to ten search words', () => {
  assert.match(wrong((l) => { l.card.purpose = 'The books you want to read'; }), /purpose has to start with a verb/);
  assert.match(wrong((l) => { l.card.action = 'Add a book and then mark it as started or as finished whenever you like to'; }), /action has \d+ words\. Use at most 12/);
  assert.match(wrong((l) => { l.card.keeps = '책 제목과 읽은 날짜'; }), /keeps is not in English/);
  assert.match(wrong((l) => { l.card.purpose = 'Fill your Book shelf with what you read'; }), /purpose has the name of the app in it/);
  assert.match(wrong((l) => { l.card.words = ['books']; }), /There are 1 search words/);
  assert.match(wrong((l) => { l.card.words[1] = 'Reading list'; }), /A search word is there twice/);
});

test('the wish is one general sentence, and never what the person wrote', () => {
  const said = ['I am Robin and I want a list of the books I borrowed from my sister Kim, call me on 555 0100'];
  assert.match(wrong((l) => { l.wish = said[0]!; }, said), /wish is the person's own message/);
  assert.match(wrong((l) => { l.wish = 'A list of the books I borrowed from my sister Kim'; }, said), /wish repeats the person's own words/);
  assert.match(wrong((l) => { l.wish = 'A list of books, write to robin@example.com'; }), /wish has an address or a number in it/);
  assert.match(wrong((l) => { l.wish = 'Books.\nAnd more.'; }), /wish has a line break/);
  assert.equal(read(GOOD, said).problems.length, 0, 'a general sentence about the same app passes');
});

test('there are three things to ask, each names the app and fits a tool the app really has', () => {
  assert.match(wrong((l) => { l.asks.pop(); }), /three things to ask.*There are 2/s);
  assert.match(wrong((l) => { l.asks[0]!.ask = 'Add Dune to my books'; }), /"Add Dune to my books" doesn't name the app/);
  assert.match(wrong((l) => { l.asks[1]!.tool = 'share_books'; }), /share_books is not a tool of this app\. Its tools are count_books, add_book, book\.find, book\.change, book\.delete\./);
  assert.match(wrong((l) => { l.asks[2]!.tool = 'book.add'; }), /book\.add is not a tool of this app/, 'the app turned that basic tool off');
  assert.match(wrong((l) => { l.asks[1]!.ask = 'What is the weather in Book shelf?'; }), /doesn't fit count_books/);
  assert.match(wrong((l) => { l.asks[2]!.ask = 'Is Night Trains in my Book shelf?'; }), /names "Night Trains", which is one of your examples/);
  assert.match(wrong((l) => { l.asks[2] = { ...l.asks[0]! }; }), /asked twice/);
});

test('an app without tools has nothing to ask, and says so with an empty list', () => {
  const { manifest: blank } = describeApp('{ "name": "New app", "dataTypes": [], "tools": [], "examples": {} }', { id: 'dev.miniapp.made.blank', versionCode: 1 });
  const listing = { ...GOOD, asks: [] };
  assert.deepEqual(readListing(JSON.stringify(listing), blank!, { examples: {}, said: [] }).problems, []);
  assert.match(readListing(JSON.stringify(GOOD), blank!, { examples: {}, said: [] }).problems.join('\n'), /has no tools.*empty list/s);
});

test('in another language the name, tagline, wish and asks follow the person, and the card stays English', () => {
  const korean = JSON.parse(books.get('app.json')!.toString()) as { name: string; tools: { name: string; search: { asks: string[] } }[]; dataTypes: { search: { find: { asks: string[] } } }[] };
  korean.name = '책장';
  korean.tools.find((t) => t.name === 'add_book')!.search.asks = ['책 추가해 줘', '새 책을 읽고 싶어', '읽을 책 목록에 넣어 줘'];
  korean.tools.find((t) => t.name === 'count_books')!.search.asks = ['책이 몇 권 있어?', '책 세어 줘', '읽을 책이 몇 권이야?'];
  korean.dataTypes[0]!.search.find.asks = ['어떤 책을 읽고 있어?', '읽을 책 목록 보여 줘', '책장에 뭐가 있어?'];
  const described = describeApp(JSON.stringify(korean), { id: 'dev.miniapp.made.books', versionCode: 1 });
  assert.deepEqual(described.problems, []);
  const listing: Listing = {
    ...GOOD, tagline: '독서 목록', wish: '읽고 싶은 책과 읽는 중인 책, 다 읽은 책을 모아 두는 목록',
    asks: [{ ask: '책장에 듄 추가해 줘', tool: 'add_book' }, { ask: '책장에 책이 몇 권 있어?', tool: 'count_books' }, { ask: '책장에서 어떤 책을 읽고 있어?', tool: 'book.find' }],
  };
  const known = { examples: described.app!.examples, said: [] };
  assert.deepEqual(readListing(JSON.stringify(listing), described.manifest!, known), { listing, problems: [] });
  const translated = { ...listing, card: { ...listing.card, purpose: '읽고 싶은 책을 기억하기' } };
  assert.match(readListing(JSON.stringify(translated), described.manifest!, known).problems.join('\n'), /purpose is not in English/);
});

test('nothing in a listing may carry an address, a long number or a name out of what the person wrote', () => {
  const said = ['Books for my sister Kim, her number is 555 0100 and her mail kim@example.org'];
  assert.match(wrong((l) => { l.tagline = 'Call 5550100'; }, said), /tagline has an address or a long number in it/);
  assert.match(wrong((l) => { l.card.words[0] = 'www.example.org'; }, said), /A search word has an address or a long number in it/);
  assert.match(wrong((l) => { l.asks[0]!.ask = 'Add Dune to my Book shelf for kim@example.org'; }, said), /An ask has an address or a long number in it/);
  assert.match(wrong((l) => { l.card.keeps = 'Each book that Kim lent you'; }, said), /keeps has "Kim" from the person's message in it/);
  assert.match(wrong((l) => { l.card.words[0] = 'books from Kim'; }, said), /A search word has "Kim" from the person's message in it/);
  assert.equal(read(GOOD, said).problems.length, 0, 'the same app described in general words passes');
  assert.equal(read(GOOD, ['A shelf for Books I want to read']).problems.length, 0, 'an everyday word that the person wrote with a capital is not a name in small letters');
});

test('a name or number of the person is found in the tagline, the wish and the asks too, however it is written', () => {
  const said = ['Books for my sister Kim and for Jo, call 555 0100 or write to kim.example.org, we own 12 shelves'];
  assert.match(wrong((l) => { l.tagline = 'Books for Kim'; }, said), /tagline has "Kim" from the person's message in it/);
  assert.match(wrong((l) => { l.wish = 'A reading list that I share with Jo'; }, said), /wish has "Jo" from the person's message in it/);
  assert.match(wrong((l) => { l.asks[0]!.ask = 'Add Dune for Kim to my Book shelf'; }, said), /An ask has "Kim" from the person's message in it/);
  // Numbers and addresses in other spellings.
  assert.match(wrong((l) => { l.card.keeps = 'Each book, call 5-5-5 for more'; }, said), /keeps has an address or a long number in it/);
  assert.match(wrong((l) => { l.card.keeps = 'Each book, call ５５５ for more'; }, said), /keeps has an address or a long number in it/);
  assert.match(wrong((l) => { l.card.words[0] = 'kim.example.org'; }, said), /A search word has an address or a long number in it/);
  assert.match(wrong((l) => { l.card.keeps = 'Each book on your 12 shelves'; }, said), /keeps has the number 12 from the person's message in it/);
  // A word of the app itself is not a name, in whatever language nouns are written large.
  assert.equal(read({ ...GOOD, tagline: 'Book list' }, ['Ich will eine Liste für Book und Buch']).problems.length, 0);
});
