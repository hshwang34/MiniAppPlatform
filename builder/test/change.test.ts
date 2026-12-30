// A change that takes a part's place must not cut off a screen that the part led to.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { change } from '../src/mockup/change.ts';
import { lookOf } from '../src/mockup/looks.ts';
import type { Mockup } from '../src/mockup/mockup.ts';

const screen = (id: string, inside: string) => ({ id, title: id, html: `<main class="page">${inside}</main>` });
const BACK = '<button id="back" data-go="first">Back</button>';
const PLANTS: Mockup = {
  name: 'Water glasses',
  description: 'Glasses.',
  look: lookOf(),
  screens: [
    screen('first', '<button id="tile" class="tile" data-go="plant"><h1>Monstera</h1></button>'),
    screen('plant', BACK),
  ],
};
const swap = (html: string, more: object = {}, base = PLANTS) => {
  const next = change(base, {
    description: 'New.',
    parts: [{ screen: 'first', part: 'tile', do: 'replace', html }],
    ...more,
  });
  assert.ok(!Array.isArray(next), String(next));
  return next.screens[0]!.html;
};
const WATER = '<button id="quick" data-go="watered">I watered it</button>';
const watered = { addScreens: [screen('watered', BACK)] };

test('a tile that gets a button of its own still opens what it opened before', () => {
  assert.equal(
    swap(`<div id="tile" class="tile"><h1>Monstera</h1>${WATER}</div>`, watered),
    `<main class="page"><div data-go="plant" id="tile" class="tile"><h1>Monstera</h1>${WATER}</div></main>`,
  );
  assert.match(swap(`<div class="tile">${WATER}</div>`, watered), /<div data-go="plant" id="tile" class="tile">/);
});

test('a link is only put back when its screen would be cut off, and never in the place of another', () => {
  const inside = '<div id="tile"><button data-go="plant">Open</button></div>';
  assert.ok(swap(inside).includes(inside), 'the new part leads there itself');
  const elsewhere: Mockup = {
    ...PLANTS,
    screens: [screen('first', `${PLANTS.screens[0]!.html}<button data-go="plant">All</button>`), PLANTS.screens[1]!],
  };
  assert.doesNotMatch(swap('<div id="tile">Monstera</div>', {}, elsewhere), /<div data-go/, 'another part leads there');
  assert.doesNotMatch(swap('<div id="tile">Monstera</div>', { removeScreens: ['plant'] }), /data-go/, 'it is gone');
  const other = '<button id="tile" data-go="watered">Water</button>';
  assert.ok(swap(other, watered).includes(other), 'it leads somewhere else now, so the designer has to decide');
});
