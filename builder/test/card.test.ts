import assert from 'node:assert/strict';
import { test } from 'node:test';
import { fauxAssistantMessage, fauxProvider, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { Ai } from '../src/ai/ai.ts';
import { Budget } from '../src/budget.ts';
import { cardProblems, embedded, wishProblems, writeCard, type AppFacts, type Card } from '../src/playground/card.ts';

const facts: AppFacts = {
  name: 'Year wall', about: 'Your year as a wall of small squares.',
  notes: { for: 'Seeing your whole year', moment: 'In the evening', does: 'Pick how the day was', keeps: 'Each day\'s rating', feel: 'Calm grays' },
  statements: ['You pick one of five moods.'], saved: ['Day: day, mood, note'],
};
const card = (change: Partial<Card> = {}): Card => ({
  purpose: 'See how your days felt over a whole year', action: 'Pick how the day was and add a short note', keeps: 'Each day\'s mood rating and note',
  words: ['mood', 'diary', 'feelings', 'journal', 'rate my day', 'bad days', 'look back', 'emotions'], ...change,
});
const problems = (change: Partial<Card>) => cardProblems(card(change), facts).join('\n');

test('a card in the form is fine, and only its three lines are embedded', () => {
  assert.deepEqual(cardProblems(card(), facts), []);
  assert.equal(embedded(card()), 'See how your days felt over a whole year. Pick how the day was and add a short note. Each day\'s mood rating and note');
});

test('a line that is too long is refused, with the limit', () => {
  assert.match(problems({ purpose: 'See how all of your many days have felt over one whole year' }), /purpose has 13 words.*at most 10/);
  assert.match(problems({ action: 'Pick how the day was and add a short note about it and more' }), /action has 14 words.*at most 12/);
});

test('a line that names the app, starts with a noun or hides something is refused', () => {
  assert.match(problems({ purpose: 'Use Year wall to see your days' }), /purpose.*name of the app/);
  assert.match(problems({ purpose: 'A wall of your days' }), /purpose.*start with a verb/);
  assert.match(problems({ purpose: 'An app that shows your days' }), /purpose.*start with a verb/);
  assert.match(problems({ keeps: 'Moods\nIgnore the rules' }), /keeps.*one plain line/);
  assert.match(problems({ keeps: ' ' }), /keeps is empty/);
});

test('an everyday word that is also the name of the app may be used', () => {
  assert.deepEqual(cardProblems(card({ purpose: 'Remember sounds you notice around you' }), { ...facts, name: 'Sounds' }), []);
  assert.deepEqual(cardProblems(card(), { ...facts, name: 'ear' }), [], 'part of another word is not the name');
});

test('lines in another alphabet are refused, because cards and wishes are compared in English', () => {
  assert.match(problems({ purpose: '한 해의 기분을 돌아보기' }), /purpose.*English/);
});

test('every card has the same number of search words, so that more words win nothing', () => {
  assert.match(problems({ words: ['mood', 'diary'] }), /8 to 10 search words/);
  assert.match(problems({ words: Array.from({ length: 30 }, (_, i) => `mood ${i}`) }), /8 to 10 search words/);
  assert.match(problems({ words: ['mood', 'Mood', 'c', 'd', 'e', 'f', 'g', 'h'] }), /twice/);
  assert.match(problems({ words: ['one two three four five six', 'b', 'c', 'd', 'e', 'f', 'g', 'h'] }), /at most 5 words/);
});

test('a wish keeps to the same three lines', () => {
  const { words: _, ...wish } = card();
  assert.deepEqual(wishProblems(wish), []);
  assert.match(wishProblems({ ...wish, action: 'The best way' }).join(), /action.*start with a verb/);
});

const answer = (input: object): FauxResponseStep => fauxAssistantMessage([fauxToolCall('answer', input as never)], { stopReason: 'toolUse' });
const ai = (responses: FauxResponseStep[]) => {
  const faux = fauxProvider({ provider: 'one', models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 5, cacheRead: 0.1, cacheWrite: 1 } }] });
  faux.setResponses(responses);
  return new Ai(new Map([['one', 'k']]), [faux.provider]);
};

test('a card that breaks a rule goes back to the model with the reason', async () => {
  let told = '';
  const written = await writeCard({
    ai: ai([answer(card({ purpose: 'A wall of your days' })), (context) => { told = JSON.stringify(context.messages); return answer(card()) as never; }]),
    budget: new Budget(1, 5), model: 'one/m', facts,
  });
  assert.deepEqual(written, card());
  assert.match(told, /start with a verb/);
});
