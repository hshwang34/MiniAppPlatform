// An idea that was picked is never written twice: it is the beginning of the draft.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { Ai } from '../src/ai/ai.ts';
import { AppBrowser } from '../src/browser/browser.ts';
import { drawScreens } from '../src/browser/pictures.ts';
import { MockupChat } from '../src/mockup/chat.ts';
import { named, withIds } from '../src/mockup/picked.ts';
import { askShape, changeShape, directionsShape, offerShape, showShape } from '../src/mockup/shapes.ts';
import { call, PNG, standIn } from './fixtures.ts';

const idea = (name: string, title: string) => ({
  name,
  idea: `It shows ${title}.`,
  design: 'A shelf.',
  css: '.x-pot{border-radius:12px}',
  html: `<main class="page"><h1>${title}</h1><div class="tile x-pot">Fern</div><button>Add</button></main>`,
});
const IDEAS = [idea('Draining pots', 'Pots'), idea('One at a time', 'Fern'), idea('Watering days', 'Days')];
const offer = () => call('offer_directions', { say: 'Which is closest?', directions: IDEAS });
const NEW = {
  id: 'new',
  title: 'New plant',
  html: '<main class="page"><h1 id="t">New plant</h1><button id="back" data-go="first">Back</button></main>',
};
const finish = (from = 'v1') =>
  call('change_mockup', {
    from,
    say: 'Here is your shelf.',
    description: 'A shelf of pots.',
    parts: [
      { screen: 'first', part: 'button-1', do: 'replace', html: '<button id="button-1" data-go="new">Add</button>' },
    ],
    addScreens: [NEW],
  });

/** A chat whose drawings are made up, and that notes what the AI read and how many drawings ran at once. */
function start(answers: ReturnType<typeof call>[], saved?: string) {
  const read: string[] = [],
    drawn = { now: 0, most: 0 };
  const faux = standIn();
  faux.setResponses(
    answers.map(
      (answer): FauxResponseStep =>
        (context) => {
          read.push(JSON.stringify(context.messages.at(-1)));
          return answer;
        },
    ),
  );
  const draw: typeof drawScreens = async (screens) => {
    drawn.most = Math.max(drawn.most, ++drawn.now);
    await new Promise((done) => setTimeout(done, 20));
    drawn.now--;
    return {
      pictures: screens.map(() => PNG),
      sharp: screens.map(() => PNG),
      parts: screens.map(() => []),
      seen: screens.map((s) => s.html),
      problems: [],
      flaws: [],
    };
  };
  const ai = new Ai(new Map([['one', 'stand-in']]), [faux.provider]);
  const chat = new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', draw, ...(saved ? { saved } : {}) });
  return { chat, read, drawn };
}

test('a picked idea is the beginning of the draft, and only what is missing is written', async () => {
  const { chat, read, drawn } = start([offer(), finish()]);
  assert.equal((await chat.say({ text: 'Something for my plants' })).outcome, 'directions');
  assert.equal(drawn.most, 3, 'the pictures are drawn at the same time');
  const round = await chat.say({ text: 'Draining pots' });
  assert.equal(round.outcome, 'shown', round.text);
  assert.match(read[1]!, /kept as v1, on the screen \\"first\\".*from \\"v1\\"/);
  assert.match(read[1]!, /<button id=\\"button-1/, 'the AI reads the names of the parts');
  const [v1] = round.versions;
  assert.deepEqual([v1!.id, v1!.from, v1!.name, v1!.screens.length], ['v1', undefined, 'Draining pots', 2]);
  assert.match(v1!.screens[0]!.html, /<h1 id="h1-1">Pots<\/h1>.*data-go="new"/);
  assert.equal(v1!.css, IDEAS[0]!.css, 'the design is the one they picked');
});

test('the ideas are still there after a restart, a question or a round that failed', async () => {
  const first = start([offer(), call('ask', { question: 'How many?', options: [{ label: 'One' }, { label: 'Two' }] })]);
  await first.chat.say({ text: 'Plants' });
  assert.equal((await first.chat.say({ text: 'Draining pots, but for many plants' })).outcome, 'asked');
  const broke = start([], first.chat.save());
  assert.equal((await broke.chat.say({ text: 'Draining pots' })).outcome, 'failed');
  const { chat, read } = start([finish()], broke.chat.save());
  assert.equal((await chat.say({ text: 'Go on' })).outcome, 'shown');
  assert.match(read[0]!, /kept as v1/);
});

test('someone who names no idea, or several, gets a new drawing', async () => {
  const { chat, read } = start([offer(), offer()]);
  await chat.say({ text: 'Plants' });
  await chat.say({ text: 'Something between Draining pots and Watering days' });
  assert.doesNotMatch(read[1]!, /kept as/);
  const ideas = ['Year', 'Year wall'].map((name) => ({ ...IDEAS[0]!, name, look: { theme: 'own', color: 'own' } }));
  const pick = (words: string) => named(ideas as never, words)?.name;
  assert.deepEqual(
    [pick('Year!'), pick('Year wall'), pick('the YEAR, but blue'), pick('yearly')],
    ['Year', 'Year wall', 'Year', undefined],
  );
});

test('every part gets a name of its own, and those that have one keep it', () => {
  assert.equal(
    withIds('<main class="page"><h1 id="h1-1">A</h1><h1>B</h1><i>c</i><i class="mark"></i><button>D</button></main>'),
    '<main id="main-1" class="page"><h1 id="h1-1">A</h1><h1 id="h1-2">B</h1><i>c</i><i id="i-1" class="mark"></i><button id="button-1">D</button></main>',
  );
});

test('notes and guesses are written down only before a build', () => {
  for (const shape of [askShape, directionsShape, offerShape, showShape, changeShape])
    assert.ok(!('learned' in shape.shape));
});

test('drawings of one round share a browser, and the next round gets a new one', async (t) => {
  const launch = t.mock.method(AppBrowser, 'launch');
  const draw = (signal: AbortSignal, words: string) =>
    drawScreens([{ id: 'a', html: `<main class="page"><h1>${words}</h1></main>` }], '', signal);
  const round = new AbortController();
  const drawn = await Promise.all(['One', 'Two', 'Three'].map((words) => draw(round.signal, words)));
  assert.deepEqual(
    drawn.map((d) => [d.problems, d.pictures.length]),
    drawn.map(() => [[], 1]),
  );
  assert.equal(launch.mock.callCount(), 1);
  assert.equal((await draw(round.signal, 'Four')).pictures.length, 1, 'the first browser is closed by now');
  assert.equal(launch.mock.callCount(), 2);
  round.abort();
  await assert.rejects(async () => draw(round.signal, 'Five'));
});
