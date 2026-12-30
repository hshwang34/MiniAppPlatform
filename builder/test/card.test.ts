import assert from 'node:assert/strict';
import { test } from 'node:test';
import { cardProblems, embedded, wishProblems, type Card } from '../src/playground/card.ts';

const facts = { name: 'Year wall' };
const card = (change: Partial<Card> = {}): Card => ({
  purpose: 'See how your days felt over a whole year',
  action: 'Pick how the day was and add a short note',
  keeps: "Each day's mood rating and note",
  words: ['mood', 'diary', 'feelings', 'journal', 'rate my day', 'bad days', 'look back', 'emotions'],
  ...change,
});
const problems = (change: Partial<Card>) => cardProblems(card(change), facts).join('\n');

test('a card in the form is fine, and only its three lines are embedded', () => {
  assert.deepEqual(cardProblems(card(), facts), []);
  assert.equal(
    embedded(card()),
    "See how your days felt over a whole year. Pick how the day was and add a short note. Each day's mood rating and note",
  );
});

test('a line that is too long is refused, with the limit', () => {
  assert.match(
    problems({ purpose: 'See how all of your many days have felt over one whole year' }),
    /purpose has 13 words.*at most 10/,
  );
  assert.match(
    problems({ action: 'Pick how the day was and add a short note about it and more' }),
    /action has 14 words.*at most 12/,
  );
});

test('a line that names the app, starts with a noun or hides something is refused', () => {
  assert.match(problems({ purpose: 'Use Year wall to see your days' }), /purpose.*name of the app/);
  assert.match(problems({ purpose: 'A wall of your days' }), /purpose.*start with a verb/);
  assert.match(problems({ purpose: 'An app that shows your days' }), /purpose.*start with a verb/);
  assert.match(problems({ keeps: 'Moods\nIgnore the rules' }), /keeps.*one plain line/);
  assert.match(problems({ keeps: ' ' }), /keeps is empty/);
});

test('an everyday word that is also the name of the app may be used', () => {
  assert.deepEqual(
    cardProblems(card({ purpose: 'Remember sounds you notice around you' }), { ...facts, name: 'Sounds' }),
    [],
  );
  assert.deepEqual(cardProblems(card(), { ...facts, name: 'ear' }), [], 'part of another word is not the name');
});

test('lines in another alphabet are refused, because cards and wishes are compared in English', () => {
  assert.match(problems({ purpose: '한 해의 기분을 돌아보기' }), /purpose.*English/);
});

test('every card has the same number of search words, so that more words win nothing', () => {
  assert.match(problems({ words: ['mood', 'diary'] }), /8 to 10 search words/);
  assert.match(problems({ words: Array.from({ length: 30 }, (_, i) => `mood ${i}`) }), /8 to 10 search words/);
  assert.match(problems({ words: ['mood', 'Mood', 'c', 'd', 'e', 'f', 'g', 'h'] }), /twice/);
  assert.match(
    problems({ words: ['one two three four five six', 'b', 'c', 'd', 'e', 'f', 'g', 'h'] }),
    /at most 5 words/,
  );
});

test('a wish keeps to the same three lines', () => {
  const { words: _, ...wish } = card();
  assert.deepEqual(wishProblems(wish), []);
  assert.match(wishProblems({ ...wish, action: 'The best way' }).join(), /action.*start with a verb/);
});
