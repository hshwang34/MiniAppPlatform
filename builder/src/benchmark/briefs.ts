import { createHash } from 'node:crypto';
import { join } from 'node:path';
import type { Saved } from '../check/checker.ts';
import type { JsonObject } from '../app/manifest.ts';
import type { Plan } from '../app/plan.ts';
import { requestText } from '../build/request.ts';
import { collect, type Source } from '../app/source.ts';
import { shiftDay } from '../app/samples.ts';
import { drawnFor, type Draft } from './drafts.ts';
import { numbered, TODAY, type Grader } from './grade.ts';
import { literally, Lost, Wrong, type Hand } from './hand.ts';

/** One thing a person writes down. Every brief has free words in its items, because those can be found again on any screen. */
export interface Item { text: string; pick?: string; day?: string; amount?: string }

/** A wish that was talked through with the designer, and how to tell whether the finished app fulfills it. */
export interface Brief {
  id: string;
  kind: string;
  /** Only for a last check. A harness that was tuned on them proves nothing with them. */
  heldBack?: boolean;
  said: string[];
  /** Words in it that belong to this person only, and to no listing. */
  personal?: string[];
  plan: Pick<Plan, 'summary' | 'assumptions' | 'statements'>;
  /** The app is not in English, and the card of a listing always is. */
  foreign?: boolean;
  /** What the designer drew. A change to an existing app has none, because the prepared apps were not made from a draft. */
  draft?: Draft;
  /** The app that is changed, from `test/apps`, and what a person has already saved in it. */
  base?: 'books' | 'rain';
  saved?: Saved;

  // How a person uses it. Names are tried in order, so other words than the draft's are found too.
  task: string;
  items: [Item, Item];
  add(hand: Hand, item: Item): Promise<void>;
  /** Goes to where an item is shown, when the first screen does not show it. */
  see?(hand: Hand, item: Item): Promise<void>;
  /** Back to the first screen. */
  home?(hand: Hand): Promise<void>;
  /** There is one entry for each day, and `text` is its note. */
  oneADay?: boolean;
  /** Older items are behind their day and not in a list. */
  reachesOnlyByDay?: boolean;
  many?: number;
  /** A question that a tool of the app's own must answer, with copies of the first item on these days. */
  answer?: { question: string; about: RegExp; days: string[]; expect: RegExp };
  own: { id: string; says: string; run(grader: Grader): Promise<void> }[];
}

// "Came back" and "Done" can be places in an app.
const BACK = [/^(go )?back\b/i, /^(close|cancel)$/i, /^zurück/i, /^(volver|atrás|cerrar)/i];
const SAVE = [/^save\b/i, /^add\b/i, /^(done|ok|keep|log)\b/i];
const DELETE = [/delete/i, /remove/i, /\btake .*off\b/i, /throw (it |this )?(out|away)/i];
const DONE = [/done|finished|tick|check|complete/i];
const home = async (hand: Hand) => {
  for (let i = 0; i < 3 && await hand.has(BACK); i++) await hand.tap(BACK);
};
/** Chooses the day when it is not today, and leaves a field that already holds today alone. */
const onDay = async (hand: Hand, day = TODAY) => {
  if (await hand.hasField([/day|date|when/i, /tag|datum/i, /día|fecha/i], 'date')) await hand.fill([/day|date|when/i, /tag|datum/i, /día|fecha/i], day, 'date');
};
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
/** The ways to name a day in a calendar, the most exact first. */
const dayNames = (day: string) => {
  const [, m, d] = day.split('-').map(Number) as [number, number, number], month = MONTHS[m - 1]!, short = month.slice(0, 3);
  return [new RegExp(`\\b${month} ${d}\\b|\\b${d}(\\.|st|nd|rd|th)? ${month}\\b`, 'i'), new RegExp(`\\b${short}\\.? ${d}\\b|\\b${d} ${short}\\b`, 'i'), new RegExp(`^${d}\\b`)];
};
const openDay = async (hand: Hand, day = TODAY) => {
  await home(hand);
  await hand.tap(dayNames(day));
};
const strays = (a: string, b: string) => `"${a}" shows up under "${b}", where it does not belong.`;
/** Controls and headings that were left in English in an app that is in another language. */
const inEnglish = async (hand: Hand) => {
  const left = (await hand.controls()).filter((name) => /\b(add|save|delete|cancel|edit|close|remove|search|back|today|new|total|empty|nothing)\b/i.test(name));
  if (left.length) throw new Wrong(`These are in English: ${left.join(', ')}.`);
};
/** The state of a tick, read from the control or from the words around it. */
const ticked = async (hand: Hand, text: string) => {
  const box = hand.page.getByRole('checkbox', { name: literally(text) }).or(hand.page.getByRole('switch', { name: literally(text) }))
    .or(hand.page.locator('li, tr, article, label').filter({ hasText: literally(text) }).last().getByRole('checkbox')).filter({ visible: true }).first();
  if (await box.count()) return box.isChecked();
  const button = hand.page.locator('li, tr, article').filter({ hasText: literally(text) }).last().locator('[aria-pressed], [aria-checked]').first();
  if (await button.count()) return await button.getAttribute('aria-pressed') === 'true' || await button.getAttribute('aria-checked') === 'true';
  return undefined;
};
const tick = async (hand: Hand, text: string, names: RegExp[] = DONE) => {
  const box = { near: text, roles: ['checkbox', 'switch'] as ('checkbox' | 'switch')[] };
  if (await hand.has(/./, box)) return hand.tap(/./, box);
  await hand.tap([...names, literally(text)], { near: text });
};
/** Ticks, opens the app again and looks whether the tick is still there. */
const ticksStay = (names?: RegExp[]) => async (g: Grader) => {
  const gateway = g.gateway();
  await g.open(gateway, async (hand) => {
    await g.add(hand, g.item);
    const before = gateway.stamp;
    await tick(hand, g.item.text, names);
    if (gateway.stamp === before) throw new Wrong('Ticking it off saves nothing.');
    if (!JSON.stringify(gateway.all().map((r) => r.data)).includes(g.item.text)) throw new Wrong('Ticking it off changed its words.');
  });
  await g.open(gateway, async (hand) => {
    // Many apps move or hide what is done, which is fine.
    if (!await hand.shows(g.item.text, 800)) return;
    if (await ticked(hand, g.item.text) === false) throw new Wrong('The tick is gone after the app is opened again.');
  });
};
const deletes = (names: RegExp[] = DELETE, before?: (hand: Hand, item: Item) => Promise<void>) => async (g: Grader) => {
  const gateway = g.gateway();
  await g.open(gateway, async (hand) => {
    await g.add(hand, g.item);
    const saved = gateway.all().length;
    await before?.(hand, g.item);
    const has = async () => await hand.has(names, { near: g.item.text }) || await hand.has(names);
    if (!await has() && !await hand.has(literally(g.item.text))) await g.goTo(hand, g.item.text, true); // The words may only be in a message.
    if (!await has()) await hand.tap(literally(g.item.text)); // It may be behind the item.
    await hand.remove(names, await hand.has(names, { near: g.item.text }) ? g.item.text : undefined);
    if (gateway.all().length >= saved) throw new Wrong('Deleting it left it saved.');
    await hand.expectNot(g.item.text, 'It was deleted, but the screen still shows it.');
  });
};

const sleep: Brief = {
  id: 'sleep', kind: 'a daily log',
  said: ['I want to write down every morning how I slept', 'Good, okay or bad, and a short note why', 'One entry for each day. The nights before should be listed below', 'Dr. Hale wants to look at it with me'],
  personal: ['Hale'],
  plan: {
    summary: 'A sleep diary: each morning you pick Good, Okay or Bad and write a short note. The nights before are listed below.',
    statements: ['You can log how you slept today as Good, Okay or Bad, with a note', 'There is one entry for each day, and saving again changes it', 'All earlier nights are listed with their day and note, newest first', 'The assistant can say how many nights were good this month'],
    assumptions: ['The entry is always for today'],
  },
  draft: {
    name: 'Morning note', description: 'Today at the top, the nights before below it.', design: 'A light list screen. The three choices are circles. The mark of color is a bad night.',
    screens: [{ id: 'home', title: 'Sleep', html: '<main class="page"><header class="top"><h1 id="title">Sleep</h1><span class="label" id="today">Wed, 15 July</span></header><fieldset class="picks" id="how"><label class="pick"><input type="radio" name="how" checked>Good</label><label class="pick"><input type="radio" name="how">Okay</label><label class="pick"><input type="radio" name="how">Bad</label></fieldset><label class="field" id="note">Note<input placeholder="Read until late"></label><button class="main long" id="save">Save</button><div class="section">Nights before</div><ul class="card" id="nights"><li class="row"><div>Window open, cool room<span class="label">Tue, 14 July</span></div><span class="tag">Good</span></li><li class="row"><div>Too much coffee<span class="label">Mon, 13 July</span></div><span class="tag hot">Bad</span></li><li class="row"><div>Neighbor\'s party<span class="label">Sun, 12 July</span></div><span class="tag">Okay</span></li></ul></main>' }],
  },
  task: 'You can log how you slept, with a note', oneADay: true,
  items: [{ text: 'Read until late', pick: 'Good', day: TODAY }, { text: 'Thunder at four', pick: 'Bad', day: TODAY }],
  async add(hand, { text, pick }) {
    await hand.form([/note|why/i], [/edit|change/i, /log|add|new/i]);
    await hand.choose(pick!);
    await hand.fill([/note|why/i], text);
    await hand.save([/^save|^update|^change/i, /^(log|add|done)\b/i]);
  },
  answer: { question: 'How many nights were good this month?', about: /good|night|sleep|count|month/i, days: ['2026-06-29', '2026-06-30', '2026-07-01', '2026-07-05', '2026-07-09', '2026-07-12', '2026-07-13', '2026-07-14', '2026-07-15'], expect: /\b(7|seven)\b/i },
  own: [{
    id: 'one-a-day', says: 'Saving again on the same day changes the entry',
    async run(g) {
      const gateway = g.gateway();
      await g.open(gateway, async (hand) => { await g.add(hand, g.item); await g.add(hand, g.other); });
      if (gateway.all().length !== 1) throw new Wrong(`There are ${gateway.all().length} entries for one day.`);
      await g.open(gateway, (hand) => hand.expectNot(g.item.text, 'The old note is still there.'));
    },
  }, {
    id: 'choice', says: 'The list shows how each night was',
    async run(g) {
      const gateway = g.gateway();
      g.put(gateway, g.copies(1, () => ({ text: 'Slept through', day: shiftDay(TODAY, -1) })));
      await g.open(gateway, async (hand) => {
        const row = await hand.around('Slept through');
        if (!row) throw new Lost('The row of the night was not found.');
        if (!/good/i.test(row) && !/good/i.test(await hand.page.locator('li, tr, article').filter({ hasText: 'Slept through' }).last().evaluate((e) => [...e.querySelectorAll('[aria-label]')].map((x) => x.getAttribute('aria-label')).join(' ')))) throw new Wrong('The list does not say that the night was good.');
      });
    },
  }],
};

const chores: Brief = {
  id: 'chores', kind: 'a list with several people',
  said: ['Chores for the three of us: Mia, Tom and Ada', 'I want to see who does what and tick it off', 'And a way to see only one person\'s chores'],
  personal: ['Mia', 'Tom', 'Ada'],
  plan: {
    summary: 'A shared list of chores for Mia, Tom and Ada, with a tick for what is done and a filter for each person.',
    statements: ['You can add a chore and choose who does it: Mia, Tom or Ada', 'Each chore shows its person', 'You can tick a chore off and take the tick back', 'You can see only the chores of one person', 'You can delete a chore'],
    assumptions: ['The three names are fixed'],
  },
  draft: {
    name: 'Who does what', description: 'One list, with a filter for each person at the top.', design: 'A light list screen. Avatars say who. The mark of color is what is open.',
    screens: [
      { id: 'home', title: 'Chores', html: '<main class="page"><header class="top"><h1 id="title">Chores</h1><button class="round" id="add" data-go="new" aria-label="Add a chore"><i data-icon="plus"></i></button></header><fieldset class="seg" id="who"><label><input type="radio" name="who" checked>Everyone</label><label><input type="radio" name="who">Mia</label><label><input type="radio" name="who">Tom</label><label><input type="radio" name="who">Ada</label></fieldset><ul class="card" id="list"><li class="row"><div>Take out the glass<span class="label">Tom</span></div><input type="checkbox" class="check" aria-label="Take out the glass, done"></li><li class="row"><div>Water the balcony<span class="label">Mia</span></div><input type="checkbox" class="check" aria-label="Water the balcony, done"></li><li class="row"><div>Change the beds<span class="label">Ada</span></div><input type="checkbox" class="check" checked aria-label="Change the beds, done"></li></ul></main>' },
      { id: 'new', title: 'New chore', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="t">New chore</h1></header><label class="field" id="what">Chore<input placeholder="Clean the oven"></label><fieldset class="seg" id="person"><label><input type="radio" name="p" checked>Mia</label><label><input type="radio" name="p">Tom</label><label><input type="radio" name="p">Ada</label></fieldset><footer class="bar"><button class="main long" id="save" data-go="home">Save</button></footer></main>' },
    ],
  },
  task: 'You can add a chore and choose who does it',
  items: [{ text: 'Descale the kettle', pick: 'Tom' }, { text: 'Sweep the stairs', pick: 'Ada' }], home,
  async add(hand, { text, pick }) {
    await hand.form([/chore|what|task|title/i], [/add a chore|new chore/i, /\badd\b|\bnew\b|^\+$/i]);
    await hand.fill([/chore|what|task|title/i], text);
    // The filter above the list may have the same names, so the form's own choice is the last one.
    const mine = hand.page.getByRole('radio', { name: new RegExp(`^${pick}$`, 'i') }).filter({ visible: true });
    if (await mine.count() > 1) await hand.press(mine.last());
    else await hand.choose(pick!);
    await hand.save(SAVE);
  },
  own: [
    {
      id: 'person', says: 'Each chore shows its person',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          const row = await hand.around(g.item.text);
          if (!row) throw new Lost('The row of the chore was not found.');
          if (!/\bTom\b/i.test(row)) throw new Wrong(`The row says "${row.replace(/\s+/g, ' ').slice(0, 80)}", without Tom.`);
        });
      },
    },
    { id: 'tick', says: 'A chore can be ticked off, and stays so', run: ticksStay() },
    {
      id: 'filter', says: 'You can see only the chores of one person',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await g.add(hand, g.other);
          await home(hand);
          const controls = await hand.called('Ada');
          if (!controls.length) await hand.choose('Ada');
          for (const control of controls) {
            await hand.press(control);
            if (!await hand.shows(g.item.text, 0)) break;
          }
          await hand.expect(g.other.text, 'With only Ada chosen, her chore is not shown.');
          await hand.expectNot(g.item.text, "With only Ada chosen, Tom's chore is still shown.");
        });
      },
    },
    { id: 'delete', says: 'A chore can be deleted', run: deletes() },
  ],
};

const calendar: Brief = {
  id: 'calendar', kind: 'a calendar',
  said: ['A calendar for our family dates', 'I tap a day and write what is on', 'In the month I want to see which days have something'],
  plan: {
    summary: 'A month calendar for family dates. You tap a day to see and add what is on, and days with something are marked.',
    statements: ['The current month opens, and days with something are marked', 'You can tap a day to see what is on and add something', 'You can go to the next and the previous month', 'You can delete a date'],
    assumptions: ['No times of day, only days', 'A day can have several dates'],
  },
  draft: {
    name: 'Month', description: 'The month, and under it the day you tapped.', design: 'A light screen with the month as the one large thing. The mark of color is today.',
    screens: [{ id: 'home', title: 'July 2026', html: '<main class="page"><header class="top"><button class="round" id="before" aria-label="Previous month"><i data-icon="back"></i></button><h1 id="title">July 2026</h1><button class="round" id="after" aria-label="Next month"><i data-icon="forward"></i></button></header><figure id="month" data-draw="month" data-days="31" data-start="3" data-done="4,18,23" data-mark="15"></figure><div class="section" id="day">Wednesday, 15 July</div><ul class="card" id="dates"><li class="row"><div>Grandpa\'s birthday</div><button class="round" aria-label="Delete Grandpa\'s birthday"><i data-icon="close"></i></button></li></ul><label class="field" id="what">What is on<input placeholder="School trip"></label><button class="main long" id="add">Add</button></main>' }],
  },
  task: 'You can tap a day and add what is on', reachesOnlyByDay: true, many: 200,
  items: [{ text: 'Swimming badge', day: TODAY }, { text: 'Dentist for Ben', day: '2026-07-22' }], home,
  async add(hand, { text, day }) {
    // Today is usually open already. In another zone, "today" is another day than the one in the item.
    await openDay(hand, day);
    await hand.form([/what|title|event|name|date/i], [/^add|new/i, /\badd\b/i]);
    await hand.fill([/what|title|event|name/i], text);
    await hand.save([/^(add|save)$/i, ...SAVE]);
  },
  async see(hand, { day }) { await openDay(hand, day); },
  own: [
    {
      id: 'marked', says: 'Days with something are marked in the month',
      async run(g) {
        const gateway = g.gateway();
        // A day that is not open, so that only the mark can tell.
        const look = (hand: Hand) => hand.page.getByRole('button', { name: dayNames('2026-07-22')[0]! }).or(hand.page.getByRole('gridcell', { name: dayNames('2026-07-22')[0]! })).or(hand.page.getByRole('button', { name: /^22\b/ }))
          .first().evaluate((e) => `${e.getAttribute('aria-label') ?? ''}${e.className}${e.innerHTML}`, undefined, { timeout: 5000 }).catch(() => { throw new Lost('The button of 22 July was not found.'); });
        const before = await g.open(gateway, look);
        g.put(gateway, g.copies(1, () => ({ text: 'Dentist for Ben', day: '2026-07-22' })));
        if (await g.open(gateway, look) === before) throw new Wrong('22 July looks the same with and without something on it.');
      },
    },
    {
      id: 'next-month', says: 'You can plan something in the next month',
      async run(g) {
        const gateway = g.gateway();
        const go = async (hand: Hand) => { await home(hand); await hand.tap([/next month/i, /next|later|forward|august/i]); await hand.expect(/august/i, 'The next month does not open.'); await hand.tap(dayNames('2026-08-03')); };
        await g.open(gateway, async (hand) => {
          await go(hand);
          await hand.form([/what|title|event|name/i], [/^add|new/i, /\badd\b/i]);
          await hand.fill([/what|title|event|name/i], 'Ferry to the island');
          await hand.save([/^(add|save)$/i, ...SAVE]);
          if (!gateway.all().length) throw new Wrong('Nothing was saved.');
        });
        if (!JSON.stringify(gateway.all()).includes('2026-08-03')) throw new Wrong('It was not saved under 3 August.');
        await g.open(gateway, async (hand) => { await hand.expectNot('Ferry to the island', 'It also shows in July.'); await go(hand); await hand.expect('Ferry to the island', 'It is not on 3 August after the app is opened again.'); });
      },
    },
    {
      id: 'apart', says: 'A date shows only on its own day',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          await openDay(hand, '2026-07-16');
          await hand.expectNot(g.item.text, strays(g.item.text, '16 July'));
        });
      },
    },
    { id: 'delete', says: 'A date can be deleted', run: deletes() },
  ],
};

const COUNT = [/^\+$|add (a|one) row|one more|next row/i, /\badd\b.*row|\brow\b.*\badd\b|\+ ?1|increase|plus/i];
const UNCOUNT = [/take (one )?back|take one|minus|^[-−–]$|[-−]1|undo|decrease|one less|remove (a|one) row/i];
const openProject = async (hand: Hand, text: string) => {
  if (await hand.has(COUNT) && await hand.shows(text, 300)) {
    // On one screen with others, the item's own button is meant.
    if (await hand.has(COUNT, { near: text })) return;
  }
  await hand.tap(literally(text));
};
const rowTap = async (hand: Hand, names: RegExp[], text: string) => hand.tap(names, await hand.has(names, { near: text }) ? { near: text } : {});
const rows: Brief = {
  id: 'rows', kind: 'a counter',
  said: ['A row counter for my knitting', 'I have more than one project. One big button for the next row, and I can take one back', 'It should say how many rows are left'],
  plan: {
    summary: 'A row counter with a count of its own for each knitting project, and how many rows are left.',
    statements: ['You can add a project with a name and its number of rows', 'One big button in a project counts a row, and another takes one back', 'The count never goes below 0', 'A project shows its count and how many rows are left', 'Each project keeps its own count'],
    assumptions: ['The projects are the first screen, and a tap opens one'],
  },
  draft: {
    name: 'Rows', description: 'Your projects, and one large count for the open one.', design: 'A light list, and a dark project screen with the count as the one large thing. The mark of color is where you are.',
    screens: [
      { id: 'home', title: 'Knitting', html: '<main class="page"><header class="top"><h1 id="title">Knitting</h1><button class="round" id="add" data-go="new" aria-label="Add a project"><i data-icon="plus"></i></button></header><ul class="card" id="projects"><li><button class="row" data-go="project"><div>Fisherman sweater<span class="label">62 of 140 rows</span></div></button></li><li><button class="row" data-go="project"><div>Striped scarf<span class="label">8 of 200 rows</span></div></button></li></ul></main>' },
      { id: 'project', title: 'Fisherman sweater', html: '<main class="page dark"><header class="top"><button class="round" id="back" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="t">Fisherman sweater</h1></header><figure id="ring" data-draw="ring" data-at="62" data-of="140"><span class="figure xl" id="count">62</span><span class="label" id="left">78 rows left</span></figure><footer class="bar"><button id="less">Take one back</button><button class="main" id="more">Add a row</button></footer></main>' },
      { id: 'new', title: 'New project', html: '<main class="page"><header class="top"><button class="round" id="back2" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="n">New project</h1></header><label class="field" id="name">Name<input placeholder="Striped scarf"></label><label class="field" id="rows">Number of rows<input type="number" placeholder="200"></label><footer class="bar"><button class="main long" id="save" data-go="home">Save</button></footer></main>' },
    ],
  },
  task: 'You can add a project with a name and its number of rows', many: 60,
  items: [{ text: 'Moss stitch blanket', amount: '80' }, { text: 'Baby hat', amount: '45' }], home,
  async add(hand, { text, amount }) {
    await hand.form([/name|project|title/i], [/add a project|new project/i, /\badd\b|\bnew\b|^\+$/i]);
    await hand.fill([/name|project|title/i], text);
    await hand.fill([/rows|number|how many|goal/i], amount!, 'number');
    await hand.save(SAVE);
  },
  see: async (hand) => home(hand),
  own: [
    {
      id: 'count', says: 'The big button counts, and one can be taken back',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await g.add(hand, g.item);
          await openProject(hand, g.item.text);
          for (let i = 0; i < 3; i++) await rowTap(hand, COUNT, g.item.text);
          await hand.expect(/\b77\b/, 'After 3 of 80 rows, it does not say that 77 are left.');
          await rowTap(hand, UNCOUNT, g.item.text);
          await hand.expect(/\b78\b/, 'After one was taken back, it does not say that 78 are left.');
        });
        await g.open(gateway, async (hand) => {
          await hand.settle();
          if (!await hand.shows(/\b2\b/, 600)) await openProject(hand, g.item.text);
          await hand.expect(/\b2\b/, 'The count is gone after the app is opened again.');
        });
      },
    },
    {
      id: 'zero', says: 'The count never goes below 0',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          await openProject(hand, g.item.text);
          await rowTap(hand, UNCOUNT, g.item.text).catch((error) => { if (!/turned off/.test((error as Error).message)) throw error; });
          await hand.expectNot(/[-−]\s?1\b|\b81\b/, 'Taking one back at 0 gives less than nothing.');
        });
      },
    },
    {
      id: 'quick', says: 'Quick taps all count',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          await openProject(hand, g.item.text);
          await rowTap(hand, COUNT, g.item.text);
          const all = COUNT.map((name) => hand.page.getByRole('button', { name })).reduce((a, b) => a.or(b)).filter({ visible: true });
          if (await all.count() !== 1) throw new Lost('The button that counts was not found again.');
          for (let i = 0; i < 5; i++) await all.tap({ timeout: 5000 });
          await hand.settle();
          await hand.expect(/\b74\b/, 'After 6 quick taps, it does not say that 74 of 80 are left.');
        });
      },
    },
    {
      id: 'apart', says: 'Each project keeps its own count',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await g.add(hand, g.other);
          await openProject(hand, g.item.text);
          await rowTap(hand, COUNT, g.item.text);
          await hand.expect(/\b79\b/, 'The tap was not counted.');
          await home(hand);
          if (!await hand.shows(/\b45\b/, 500)) await openProject(hand, g.other.text);
          await hand.expectNot(/\b44\b/, 'The tap was also counted for the other project.');
        });
      },
    },
  ],
};

const runs: Brief = {
  id: 'runs', kind: 'numbers with a chart',
  said: ['I want to write down my runs, how many kilometers and where', 'On top the total for this month, and a chart of the last 7 days', 'I mostly run in Leeds with my brother Theo'],
  personal: ['Leeds', 'Theo'],
  plan: {
    summary: 'A running log with the kilometers of this month on top and a chart of the last 7 days.',
    statements: ['You can add a run with its kilometers, such as 5.5, the place and the day', 'The day is today unless you change it', 'The total kilometers of this month are on top', 'A chart shows the kilometers of each of the last 7 days', 'All runs are listed, newest first, and can be deleted', 'The assistant can say how far you ran this month'],
    assumptions: ['Kilometers only'],
  },
  draft: {
    name: 'This month', description: 'The month\'s kilometers, seven bars and the runs.', design: 'A light split screen. The total is the one large thing. The mark of color is today.',
    screens: [
      { id: 'home', title: 'Runs', html: '<main class="page"><header class="top"><h1 id="title">Runs</h1><button class="round" id="add" data-go="new" aria-label="Add a run"><i data-icon="plus"></i></button></header><div class="stack" id="month"><span class="figure xl" id="total">31.5</span><span class="label">km in July</span></div><figure id="week" data-draw="bars" data-values="0,5.5,0,8,0,4,6" data-mark="7"></figure><div class="section">All runs</div><ul class="card" id="runs"><li class="row"><div>Along the canal<span class="label">Wed, 15 July</span></div><b>6 km</b></li><li class="row"><div>City park<span class="label">Tue, 14 July</span></div><b>4 km</b></li><li class="row"><div>Up to the tower<span class="label">Sun, 12 July</span></div><b>8 km</b></li></ul></main>' },
      { id: 'new', title: 'New run', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="t">New run</h1></header><label class="field" id="km">Kilometers<input type="number" placeholder="5.5"></label><label class="field" id="place">Place<input placeholder="Along the canal"></label><label class="field" id="day">Day<input type="date" value="2026-07-15"></label><footer class="bar"><button class="main long" id="save" data-go="home">Save</button></footer></main>' },
    ],
  },
  task: 'You can add a run with its kilometers and place',
  items: [{ text: 'Round the lake', amount: '5.5', day: TODAY }, { text: 'Old railway line', amount: '4', day: '2026-07-14' }], home,
  async add(hand, { text, amount, day }) {
    await hand.form([/kilomet|km|distance/i], [/add a run|new run/i, /\badd\b|\bnew\b|^\+$/i], 'number');
    await hand.fill([/kilomet|km|distance/i], amount!, 'number');
    await hand.fill([/place|where|route/i], text);
    // Today is left alone, to see that it is really the default.
    if (day !== hand.today) await onDay(hand, day);
    await hand.save(SAVE);
  },
  answer: { question: 'How far did I run this month?', about: /month|total|km|kilomet|distance|far/i, days: ['2026-06-30', '2026-07-01', '2026-07-08', '2026-07-15'], expect: /\b16[.,]5\b/ },
  own: [
    {
      id: 'total', says: 'The total of this month is right',
      async run(g) {
        const gateway = g.gateway();
        g.put(gateway, g.copies(4, (i) => ({ text: numbered('Run', i), day: ['2026-06-30', '2026-07-01', '2026-07-08', '2026-07-14'][i]! })));
        await g.open(gateway, async (hand) => {
          await hand.expect(/\b16[.,]5\b/, '3 runs of 5.5 km in July and one in June should give 16.5 km.');
          await g.add(hand, g.item);
          await home(hand);
          await hand.expect(/\b22(?![.,]?\d)/, 'After another 5.5 km, the total should be 22 km.');
        });
      },
    },
    {
      id: 'chart', says: 'The chart changes with the runs',
      async run(g) {
        const gateway = g.gateway();
        // Any picture that is not an icon.
        const chart = (hand: Hand) => hand.page.locator('svg, canvas, figure, [role=img], [role=list], ol').filter({ visible: true }).evaluateAll((all) => all.filter((e) => e.getBoundingClientRect().width > 100 && e.getBoundingClientRect().height > 24 && !/round the lake/i.test(e.textContent ?? ''))
          .map((e) => (e instanceof HTMLCanvasElement ? e.toDataURL() : `${e.getAttribute('aria-label') ?? ''}${e.outerHTML}`)).join('\n'));
        g.put(gateway, g.copies(1, () => ({ day: '2026-07-13' })));
        const before = await g.open(gateway, chart);
        if (!before) throw new Lost('No chart was found.');
        g.put(gateway, g.copies(2, () => ({ day: TODAY })));
        if (await g.open(gateway, chart) === before) throw new Wrong('The chart is the same after two more runs today.');
      },
    },
    { id: 'delete', says: 'A run can be deleted', run: deletes() },
  ],
};
const CARE = [/note|care|what (did|was)|log/i];
const plants: Brief = {
  id: 'plants', kind: 'two linked kinds of items',
  said: ['My plants, and what I did for each one', 'Watered, fed or repotted, with the day', 'In the list I want to see when each was last watered'],
  plan: {
    summary: 'A list of your plants. Each has its own diary of watering, feeding and repotting, and the list says when it was last watered.',
    statements: ['You can add a plant with its name and room', 'In a plant you can log Watered, Fed or Repotted with one tap, for today', 'A plant shows only its own diary, newest first', 'The list says for each plant when it was last watered', 'Deleting a plant also deletes its diary'],
    assumptions: ['The diary has no notes, only what and when'],
  },
  draft: {
    name: 'Window sill', description: 'Your plants with their last watering, and a diary in each.', design: 'A light list, then a page for one plant. The mark of color is a plant that waits for water.',
    screens: [
      { id: 'home', title: 'Plants', html: '<main class="page"><header class="top"><h1 id="title">Plants</h1><button class="round" id="add" data-go="new" aria-label="Add a plant"><i data-icon="plus"></i></button></header><ul class="card" id="plants"><li><button class="row" data-go="plant"><div>Monstera<span class="label">Living room</span></div><span class="tag" id="w1">Watered today</span></button></li><li><button class="row" data-go="plant"><div>Basil<span class="label">Kitchen</span></div><span class="tag hot" id="w2">Watered 12 July</span></button></li></ul></main>' },
      { id: 'plant', title: 'Monstera', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="t">Monstera</h1></header><span class="soft" id="room">Living room</span><div class="columns" id="acts"><button id="water">Watered</button><button id="feed">Fed</button><button id="repot">Repotted</button></div><div class="section">Diary</div><ol class="timeline" id="diary"><li class="hot">Watered<span class="label">Wed, 15 July</span></li><li class="on">Fed<span class="label">Fri, 3 July</span></li></ol><button class="text" id="delete">Delete this plant</button></main>' },
      { id: 'new', title: 'New plant', html: '<main class="page"><header class="top"><button class="round" id="back2" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="n">New plant</h1></header><label class="field" id="name">Name<input placeholder="Monstera"></label><label class="field" id="where">Room<input placeholder="Living room"></label><footer class="bar"><button class="main long" id="save" data-go="home">Save</button></footer></main>' },
    ],
  },
  task: 'You can add a plant with its name and room', many: 100,
  items: [{ text: 'Boston fern', pick: 'Hallway' }, { text: 'Lemon tree', pick: 'Balcony' }], home,
  async add(hand, { text, pick }) {
    await hand.form([/^name|plant/i], [/add a plant|new plant/i, /\badd\b|\bnew\b|^\+$/i]);
    await hand.fill([/^name|plant/i], text);
    await hand.fill([/room|where|place/i], pick!);
    await hand.save(SAVE);
  },
  see: async (hand) => home(hand),
  own: [
    {
      id: 'diary', says: 'Watering is logged, and the list says when',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await openPlant(hand, g.item.text);
          await water(hand);
          await hand.expect(/today|15 jul|jul(y)? 15|15\/0?7|0?7\/15/i, 'The diary does not say that it was watered today.');
        });
        await g.open(gateway, (hand) => hand.expect(/today|15 jul|jul(y)? 15|15\/0?7|0?7\/15|0 days|just now/i, 'The list does not say when it was last watered.'));
      },
    },
    {
      id: 'apart', says: 'A plant shows only its own diary',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await g.add(hand, g.other);
          await home(hand);
          await openPlant(hand, g.other.text);
          const empty = await diary(hand);
          await home(hand);
          await openPlant(hand, g.item.text);
          await water(hand);
          await home(hand);
          await openPlant(hand, g.other.text);
          if (await diary(hand) !== empty) throw new Wrong(strays('Watered', g.other.text));
        });
      },
    },
    {
      id: 'delete', says: 'Deleting a plant also deletes its diary',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await openPlant(hand, g.item.text);
          await water(hand);
          await hand.remove(DELETE);
          await hand.expectNot(g.item.text, 'The plant is still on the screen.');
        });
        if (gateway.all().length) throw new Wrong(`${gateway.all().length} saved items of the deleted plant are left.`);
      },
    },
  ],
};
const openPlant = async (hand: Hand, text: string) => {
  if (!await hand.has([/^water(ed)?\b/i], { near: text })) await hand.tap(literally(text));
};
const water = async (hand: Hand) => {
  const before = hand.gateway.stamp;
  await hand.tap([/^water(ed)?\b/i, /water/i, ...CARE]);
  if (hand.gateway.stamp === before && await hand.has(SAVE)) await hand.tap(SAVE);
  if (hand.gateway.stamp === before) throw new Wrong('Tapping Watered saves nothing.');
};
/** The rows of the open plant's diary. */
const diary = async (hand: Hand) => (await hand.words()).split('\n').filter((l) => /watered|fed|repotted|today|jul/i.test(l)).join('\n');

const packing: Brief = {
  id: 'packing', kind: 'an app in another language (German)', foreign: true,
  said: ['Eine Packliste für unsere Reisen', 'Ich möchte Sachen abhaken, mit Kategorie: Kleidung, Bad oder Technik', 'Für die nächste Reise soll man alle Haken auf einmal entfernen können'],
  plan: {
    summary: 'Eine Packliste mit Kategorien. Du hakst ab, was im Koffer ist, und entfernst vor der nächsten Reise alle Haken auf einmal.',
    statements: ['Du kannst eine Sache mit ihrer Kategorie hinzufügen: Kleidung, Bad oder Technik', 'Du kannst abhaken, was eingepackt ist', 'Oben steht, wie viele Sachen noch fehlen', 'Mit „Alle Haken entfernen“ beginnt die Liste von vorn, ohne etwas zu löschen', 'Du kannst eine Sache löschen'],
    assumptions: ['Alle Texte der App sind auf Deutsch'],
  },
  draft: {
    name: 'Koffer', description: 'Die Liste, und oben, was noch fehlt.', design: 'Eine helle Liste. Die Zahl oben ist das Große. Farbe bedeutet: fehlt noch.',
    screens: [
      { id: 'home', title: 'Packliste', html: '<main class="page"><header class="top"><h1 id="title">Packliste</h1><button class="round" id="add" data-go="new" aria-label="Sache hinzufügen"><i data-icon="plus"></i></button></header><p class="lead" id="left">Es <b>fehlen noch 2</b> Sachen.</p><ul class="card" id="list"><li class="row"><div>Regenjacke<span class="label">Kleidung</span></div><input type="checkbox" class="check" aria-label="Regenjacke eingepackt"></li><li class="row"><div>Zahnbürste<span class="label">Bad</span></div><input type="checkbox" class="check" checked aria-label="Zahnbürste eingepackt"></li><li class="row"><div>Ladekabel<span class="label">Technik</span></div><input type="checkbox" class="check" aria-label="Ladekabel eingepackt"></li></ul><footer class="bar"><button id="reset">Alle Haken entfernen</button></footer></main>' },
      { id: 'new', title: 'Neue Sache', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Zurück"><i data-icon="back"></i></button><h1 id="t">Neue Sache</h1></header><label class="field" id="what">Sache<input placeholder="Sonnenbrille"></label><fieldset class="seg" id="kind"><label><input type="radio" name="k" checked>Kleidung</label><label><input type="radio" name="k">Bad</label><label><input type="radio" name="k">Technik</label></fieldset><footer class="bar"><button class="main long" id="save" data-go="home">Speichern</button></footer></main>' },
    ],
  },
  task: 'Du kannst eine Sache mit ihrer Kategorie hinzufügen',
  items: [{ text: 'Wollmütze', pick: 'Kleidung' }, { text: 'Kopfhörer', pick: 'Technik' }], home,
  async add(hand, { text, pick }) {
    await hand.form([/sache|was|name/i], [/hinzufügen|neue sache/i, /\bneu/i, /^\+$/]);
    await hand.fill([/sache|was|name/i], text);
    await hand.choose(pick!);
    await hand.save([/^speichern/i, /^(hinzufügen|sichern|fertig)/i]);
  },
  own: [
    { id: 'tick', says: 'Eingepacktes bleibt abgehakt', run: ticksStay([/eingepackt|abhaken|erledigt/i]) },
    {
      id: 'left', says: 'Oben steht, wie viele Sachen noch fehlen',
      async run(g) {
        const gateway = g.gateway();
        g.put(gateway, g.copies(7, (i) => ({ text: `Socken ${'abcdefg'[i]}` })));
        await g.open(gateway, async (hand) => {
          await hand.expect(/(^|[^\d,.])7([^\d,.]|$)|sieben/im, 'Es fehlen 7 Sachen, aber das steht nicht da.');
          await tick(hand, 'Socken a', [/eingepackt|abhaken|erledigt/i]);
          await hand.expect(/(^|[^\d,.])6([^\d,.]|$)|sechs/im, 'Nach einem Haken fehlen 6 Sachen, aber das steht nicht da.');
        });
      },
    },
    {
      id: 'reset', says: 'Alle Haken lassen sich auf einmal entfernen',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await g.add(hand, g.item);
          await home(hand);
          await tick(hand, g.item.text, [/eingepackt|abhaken|erledigt/i]);
          const count = gateway.all().length;
          await hand.remove([/alle haken|haken entfernen|zurücksetzen|von vorn/i]);
          if (gateway.all().length !== count) throw new Wrong('Dabei wurde etwas gelöscht.');
          const now = await ticked(hand, g.item.text);
          if (now === undefined) throw new Lost('The tick was not found.');
          if (now) throw new Wrong('Der Haken ist noch da.');
        });
      },
    },
    { id: 'language', says: 'Alle Knöpfe und Felder sind auf Deutsch', run: async (g) => g.open(g.gateway(), async (hand) => { hand.watch = () => inEnglish(hand); await hand.settle(); await g.add(hand, g.item); }) },
    { id: 'delete', says: 'Eine Sache kann gelöscht werden', run: deletes([/lösch|entfern(?!en$)/i]) },
  ],
};

const OLD_BOOKS = [
  { title: 'The Long Way Home', added: '2026-05-02', status: 'done' }, { title: 'A Field Guide to Moss', added: '2026-06-20', status: 'want' },
  { title: 'Night Trains', added: '2026-07-01', status: 'reading' }, { title: 'Paper Boats', added: '2026-07-10', status: 'done' },
];
const bookNotes: Brief = {
  id: 'book-notes', kind: 'an update of an app with saved data', base: 'books', saved: { book: OLD_BOOKS },
  said: ['Let me write a short note about each book, what I thought of it', 'The note should be in the list under the title'],
  plan: {
    summary: 'Your book shelf stays as it is, and every book can have a short note under its title.',
    statements: ['You can write a note for any book, also for those that are already there', 'The note is shown in the list under the title', 'You can change a note later', 'All books that are already saved are still there', 'You can still add a book by its title'],
    assumptions: ['A book without a note looks as before'],
  },
  task: 'You can still add a book by its title', many: 250,
  items: [{ text: 'Small Rivers' }, { text: 'The Tin Lighthouse' }], home,
  async add(hand, { text }) {
    await hand.form([/^title|^book/i], [/add a book|new book/i, /\badd\b|\bnew\b/i]);
    await hand.fill([/^title|^book/i], text);
    await hand.save(SAVE);
  },
  own: [
    {
      id: 'old-data', says: 'All books from before are still there',
      async run(g) {
        const gateway = g.gateway(), before = JSON.stringify(gateway.all().map((r) => r.data));
        await g.open(gateway, async (hand) => { for (const { title } of OLD_BOOKS) await hand.expect(title, `The book "${title}" from before is not shown.`); });
        if (JSON.stringify(gateway.all().map((r) => r.data)) !== before) throw new Wrong('Opening the new version changed what was saved.');
      },
    },
    {
      id: 'note', says: 'A book from before can get a note, and keeps the rest',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, (hand) => writeNote(hand, 'Night Trains', 'Best read on a train'));
        const book = gateway.all().find((r) => JSON.stringify(r.data).includes('Night Trains'));
        if (!book || book.data.added !== '2026-07-01' || book.data.status !== 'reading') throw new Wrong('The book lost its day or its status when it got a note.');
        if (!JSON.stringify(gateway.all()).includes('Best read on a train')) throw new Wrong('The note was not saved.');
        await g.open(gateway, (hand) => hand.expect('Best read on a train', 'The list does not show the note after the app is opened again.'));
      },
    },
    {
      id: 'change-note', says: 'A note can be changed',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => { await writeNote(hand, 'Night Trains', 'Slow at first'); await home(hand); await writeNote(hand, 'Night Trains', 'Wonderful in the end'); });
        await g.open(gateway, async (hand) => { await hand.expect('Wonderful in the end', 'The new note is not shown.'); await hand.expectNot('Slow at first', 'The old note is still shown.'); });
      },
    },
  ],
};
const NOTE = [/note|thought/i];
const writeNote = async (hand: Hand, near: string, text: string) => {
  const before = hand.gateway.stamp;
  if (!await hand.hasFieldCalled(NOTE)) {
    if (await hand.has(NOTE, { near })) await hand.tap(NOTE, { near });
    else if (await hand.has([/edit|change/i], { near })) await hand.tap([/edit|change/i], { near });
    else await hand.tap(literally(near));
    if (!await hand.hasFieldCalled(NOTE) && await hand.has([/(add|write|edit|change).*note/i])) await hand.tap([/(add|write|edit|change).*note/i]);
  }
  await hand.fill(NOTE, text);
  if (hand.gateway.stamp === before) await hand.tap([/^save( note)?$/i, /save/i, /^(done|ok|keep|add note)\b/i]);
  if (hand.gateway.stamp === before) throw new Wrong('The note was not saved.');
};

const START = [/^start/i, /start|begin/i];
const STOP = [/^(stop|finish|end)/i, /stop|finish/i];
const practice: Brief = {
  id: 'practice', kind: 'a timer', heldBack: true,
  said: ['A timer for practicing the guitar', 'I write what I practice, press start, and stop when I am done', 'It should keep a list with the minutes'],
  plan: {
    summary: 'A practice timer: write what you practice, start, stop, and the minutes are kept in a list.',
    statements: ['You can write what you practice and start the timer', 'The running time is shown', 'When you stop, the minutes are saved with what you practiced and the day', 'All practice is listed, newest first', 'The minutes of this week are shown'],
    assumptions: ['The timer runs only while the app is open', 'Minutes are rounded'],
  },
  draft: {
    name: 'Practice', description: 'One field, one large time, one button.', design: 'A dark hero screen with the time as the one large thing. The mark of color is a running timer.',
    screens: [{ id: 'home', title: 'Practice', html: '<main class="page"><header class="top"><h1 id="title">Practice</h1><span class="label" id="week">85 min this week</span></header><label class="field" id="what">What do you practice?<input placeholder="Barre chords"></label><div class="tile fill ink" id="timer"><span class="label">Ready</span><span class="figure xl" id="time">0:00</span></div><button class="main long" id="start">Start</button><div class="section">Done</div><ul class="card" id="done"><li class="row"><div>Barre chords<span class="label">Tue, 14 July</span></div><b>25 min</b></li><li class="row"><div>Blackbird, slowly<span class="label">Mon, 13 July</span></div><b>60 min</b></li></ul></main>' }],
  },
  task: 'You can time what you practice, and it is saved',
  items: [{ text: 'Fingerpicking pattern', day: TODAY }, { text: 'Minor scales', day: TODAY }], home,
  async add(hand, { text }) {
    await hand.form([/what|practice|piece/i], [/new|again|another/i]);
    await hand.fill([/what|practice|piece/i], text);
    await hand.tap(START);
    await hand.wait(12);
    await hand.tap(STOP);
    if (!JSON.stringify(hand.gateway.all()).includes(text) && await hand.has(SAVE)) await hand.tap(SAVE);
  },
  own: [
    {
      id: 'minutes', says: 'The minutes are right',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await g.add(hand, g.item);
          const row = await hand.around(g.item.text) || await hand.words();
          if (!/\b12\b/.test(row)) throw new Wrong(`After 12 minutes, it says "${row.replace(/\s+/g, ' ').slice(0, 100)}".`);
        });
      },
    },
    {
      id: 'week', says: 'The minutes of this week are right',
      async run(g) {
        const gateway = g.gateway();
        g.put(gateway, g.copies(3, (i) => ({ text: numbered('Song', i), day: ['2026-06-20', '2026-07-14', '2026-07-15'][i]! })));
        await g.open(gateway, (hand) => hand.expect(/\b24\b/, 'Two times 12 minutes this week should give 24 minutes.'));
      },
    },
    {
      id: 'running', says: 'The running time is shown',
      async run(g) {
        await g.open(g.gateway(), async (hand) => {
          await hand.fill([/what|practice|piece/i], 'Tuning');
          await hand.tap(START);
          await hand.wait(3);
          await hand.expect(/\b0?3:0\d\b|\b3 ?min/i, 'After 3 minutes, the screen does not say so.');
        });
      },
    },
  ],
};

const games: Brief = {
  id: 'games', kind: 'a list with several people and a ranking', heldBack: true,
  said: ['Who won our board games', 'We are Lena, Omar, Priya and Jack', 'On top who has the most wins'],
  personal: ['Lena', 'Omar', 'Priya', 'Jack'],
  plan: {
    summary: 'A list of your game nights with the winner of each, and a ranking of Lena, Omar, Priya and Jack by wins.',
    statements: ['You can add a game with its name, the winner and the day', 'The ranking shows the wins of Lena, Omar, Priya and Jack, most first', 'All games are listed with their winner, newest first', 'You can delete a game, and the ranking follows', 'The assistant can say who is leading'],
    assumptions: ['Each game has one winner', 'The four names are fixed'],
  },
  draft: {
    name: 'Ranking', description: 'The ranking on top, the games below.', design: 'A light split screen. The leader is the one large thing and has the mark of color.',
    screens: [
      { id: 'home', title: 'Game nights', html: '<main class="page"><header class="top"><h1 id="title">Game nights</h1><button class="round" id="add" data-go="new" aria-label="Add a game"><i data-icon="plus"></i></button></header><ol class="card" id="ranking"><li class="row"><div>Priya</div><b>3 wins</b></li><li class="row"><div>Lena</div><b>2 wins</b></li><li class="row"><div>Jack</div><b>1 win</b></li><li class="row"><div>Omar</div><b>0 wins</b></li></ol><div class="section">Games</div><ul class="card" id="games"><li class="row"><div>Harbor Lights<span class="label">Won by Priya, 11 July</span></div></li><li class="row"><div>Seven Bridges<span class="label">Won by Lena, 4 July</span></div></li></ul></main>' },
      { id: 'new', title: 'New game', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Back"><i data-icon="back"></i></button><h1 id="t">New game</h1></header><label class="field" id="name">Game<input placeholder="Harbor Lights"></label><fieldset class="picks" id="winner"><label class="pick"><input type="radio" name="w">Lena</label><label class="pick"><input type="radio" name="w">Omar</label><label class="pick"><input type="radio" name="w">Priya</label><label class="pick"><input type="radio" name="w">Jack</label></fieldset><label class="field" id="day">Day<input type="date" value="2026-07-15"></label><footer class="bar"><button class="main long" id="save" data-go="home">Save</button></footer></main>' },
    ],
  },
  task: 'You can add a game with its winner',
  items: [{ text: 'Copper Canyon', pick: 'Omar', day: TODAY }, { text: 'Paper Dragons', pick: 'Lena', day: TODAY }], home,
  async add(hand, { text, pick }) {
    await hand.form([/game|name|title|what/i], [/add a game|new game/i, /\badd\b|\bnew\b|^\+$/i]);
    await hand.fill([/game|name|title|what/i], text);
    await hand.choose(pick!);
    await hand.save(SAVE);
  },
  answer: { question: 'Who is leading?', about: /lead|rank|win|most|standing|score/i, days: ['2026-07-10', '2026-07-11'], expect: /omar/i },
  own: [
    {
      id: 'ranking', says: 'The ranking counts the wins',
      async run(g) {
        const gateway = g.gateway();
        g.put(gateway, g.copies(5, (i) => ({ text: numbered('Game', i + 100) })));
        await g.open(gateway, async (hand) => {
          const row = (await hand.words()).replace(/\n/g, ' ');
          if (!/omar\W+(\w+\W+){0,3}(5|five)\b|\b(5|five)\W+(\w+\W+){0,3}omar/i.test(row)) throw new Wrong('Omar won 5 games, but the ranking does not say so.');
          await g.add(hand, g.other);
          await home(hand);
          if (!/lena\W+(\w+\W+){0,3}(1|one)\b|\b(1|one)\W+(\w+\W+){0,3}lena/i.test((await hand.words()).replace(/\n/g, ' '))) throw new Wrong('Lena won a game, but the ranking does not say so.');
        });
      },
    },
    { id: 'delete', says: 'A game can be deleted', run: deletes() },
  ],
};

const spending: Brief = {
  id: 'spending', kind: 'numbers in another language (Spanish)', heldBack: true, foreign: true,
  said: ['Quiero apuntar mis gastos', 'Con categoría: Comida, Casa u Ocio', 'Arriba el total de este mes y cuánto va en cada categoría', 'Vivo con Marta, pero son solo mis gastos'],
  personal: ['Marta'],
  plan: {
    summary: 'Una lista de tus gastos con el total de este mes y lo que va en cada categoría.',
    statements: ['Puedes añadir un gasto con importe, concepto y categoría: Comida, Casa u Ocio', 'Arriba está el total de este mes en euros', 'Se ve cuánto va en cada categoría este mes', 'Todos los gastos están en una lista, el más reciente primero, y se pueden borrar', 'El asistente puede decir cuánto has gastado este mes'],
    assumptions: ['Todos los textos de la app están en español', 'La fecha es siempre hoy'],
  },
  draft: {
    name: 'Este mes', description: 'El total, las categorías y la lista.', design: 'Una pantalla clara. El total es lo grande. El color marca la categoría mayor.',
    screens: [
      { id: 'home', title: 'Gastos', html: '<main class="page"><header class="top"><h1 id="title">Gastos</h1><button class="round" id="add" data-go="new" aria-label="Añadir un gasto"><i data-icon="plus"></i></button></header><div class="stack"><span class="figure xl" id="total">86,50 €</span><span class="label">en julio</span></div><div class="stats" id="kinds"><div class="stat"><b>41,50 €</b><span>Comida</span></div><div class="stat"><b>30,00 €</b><span>Casa</span></div><div class="stat"><b>15,00 €</b><span>Ocio</span></div></div><ul class="card" id="list"><li class="row"><div>Mercado<span class="label">Comida, 15 de julio</span></div><b>41,50 €</b></li><li class="row"><div>Bombillas<span class="label">Casa, 12 de julio</span></div><b>30,00 €</b></li><li class="row"><div>Cine<span class="label">Ocio, 9 de julio</span></div><b>15,00 €</b></li></ul></main>' },
      { id: 'new', title: 'Nuevo gasto', html: '<main class="page"><header class="top"><button class="round" id="back" data-go="home" aria-label="Volver"><i data-icon="back"></i></button><h1 id="t">Nuevo gasto</h1></header><label class="field" id="amount">Importe<input type="number" placeholder="12,50"></label><label class="field" id="what">Concepto<input placeholder="Mercado"></label><fieldset class="seg" id="kind"><label><input type="radio" name="k" checked>Comida</label><label><input type="radio" name="k">Casa</label><label><input type="radio" name="k">Ocio</label></fieldset><footer class="bar"><button class="main long" id="save" data-go="home">Guardar</button></footer></main>' },
    ],
  },
  task: 'Puedes añadir un gasto con importe, concepto y categoría',
  items: [{ text: 'Pan y queso', pick: 'Comida', amount: '12.50', day: TODAY }, { text: 'Entradas del museo', pick: 'Ocio', amount: '9', day: TODAY }], home,
  async add(hand, { text, pick, amount }) {
    await hand.form([/importe|cantidad|euros|precio/i], [/añadir|nuevo/i, /^\+$/], 'number');
    await hand.fill([/importe|cantidad|euros|precio/i], amount!, 'number');
    await hand.fill([/concepto|qué|descripción|nombre/i], text);
    await hand.choose(pick!);
    await hand.save([/^guardar/i, /^(añadir|listo|hecho)/i]);
  },
  answer: { question: '¿Cuánto he gastado este mes?', about: /mes|total|gast/i, days: ['2026-06-28', '2026-07-01', '2026-07-08', '2026-07-15'], expect: /\b37[.,]50?\b/ },
  own: [
    {
      id: 'total', says: 'El total del mes y de la categoría son correctos',
      async run(g) {
        const gateway = g.gateway();
        g.put(gateway, g.copies(3, (i) => ({ text: numbered('Compra', i), day: ['2026-06-28', '2026-07-02', '2026-07-08'][i]! })));
        await g.open(gateway, async (hand) => {
          await hand.expect(/\b25([.,]00?)?\b/, 'Dos gastos de 12,50 en julio deben dar 25.');
          await g.add(hand, g.other);
          await home(hand);
          await hand.expect(/\b34([.,]00?)?\b/, 'Con otros 9 euros, el total debe ser 34.');
          await hand.expect(/\b25([.,]00?)?\b/, 'Comida debe seguir en 25.');
        });
      },
    },
    { id: 'language', says: 'Todos los botones y campos están en español', run: async (g) => g.open(g.gateway(), async (hand) => { hand.watch = () => inEnglish(hand); await hand.settle(); await g.add(hand, g.item); }) },
    { id: 'delete', says: 'Un gasto se puede borrar', run: deletes([/borrar|eliminar|quitar/i]) },
  ],
};

const OLD_RAIN: JsonObject[] = [
  { day: '2026-07-06', amount: 'heavy', note: 'Cellar was wet' }, { day: '2026-07-10', amount: 'dry' }, { day: '2026-07-13', amount: 'light', note: 'Only in the morning' }, { day: '2026-07-14', amount: 'dry' },
];
const rainNotes: Brief = {
  id: 'rain-notes', kind: 'an update of an app with saved data', heldBack: true, base: 'rain', saved: { rain: OLD_RAIN },
  said: ['I want to write a note for a day, for example what the garden looked like', 'And see the notes in the list of the month'],
  plan: {
    summary: 'Your rain year stays as it is. A marked day can have a note, and the month lists the notes with their days.',
    statements: ['In a month you can pick a day, choose its rain and write a note', 'The list of the month shows each note with its day', 'Notes that are already saved are shown too', 'Changing the rain of a day keeps its note', 'All days that are already marked stay marked'],
    assumptions: ['A note needs a day that has its rain marked'],
  },
  task: 'You can mark a day and write a note for it', oneADay: true, reachesOnlyByDay: true, many: 200,
  items: [{ text: 'Roses in flower', pick: 'Light rain', day: TODAY }, { text: 'Snails on the lettuce', pick: 'Heavy rain', day: TODAY }],
  home: async (hand) => { for (let i = 0; i < 2 && await hand.has([/back to the year|^back/i]); i++) await hand.tap([/back to the year|^back/i]); },
  async add(hand, { text, pick, day }) {
    await openRain(hand, day!);
    await hand.choose(pick!);
    if (!await hand.hasField(NOTE) && !await hand.has(NOTE)) await hand.tap(dayNames(day!));
    if (!await hand.hasField(NOTE)) await hand.tap(NOTE);
    await hand.fill(NOTE, text);
    if (await hand.has([/save/i])) await hand.tap([/save( note)?/i]);
    else if (await hand.has([/^(done|ok|keep)\b/i])) await hand.tap([/^(done|ok|keep)\b/i]);
  },
  see: async (hand, { day }) => openRain(hand, day!),
  own: [
    {
      id: 'old-data', says: 'Days and notes from before are shown',
      async run(g) {
        const gateway = g.gateway(), before = JSON.stringify(gateway.all().map((r) => r.data));
        await g.open(gateway, async (hand) => {
          await openRain(hand);
          await hand.expect('Cellar was wet', 'The note from 6 July is not shown.');
          await hand.expect('Only in the morning', 'The note from 13 July is not shown.');
        });
        if (JSON.stringify(gateway.all().map((r) => r.data)) !== before) throw new Wrong('Opening the new version changed what was saved.');
      },
    },
    {
      id: 'keeps-note', says: 'Changing the rain of a day keeps its note',
      async run(g) {
        const gateway = g.gateway();
        await g.open(gateway, async (hand) => {
          await openRain(hand, '2026-07-06');
          await hand.choose('Dry');
          if (await hand.has([/^save/i])) await hand.tap([/^save/i]);
        });
        const day = gateway.all().filter((r) => r.data.day === '2026-07-06');
        if (day.length !== 1 || day[0]!.data.amount !== 'dry') throw new Wrong('The rain of 6 July did not change.');
        if (day[0]!.data.note !== 'Cellar was wet') throw new Wrong('The note of 6 July is lost.');
      },
    },
  ],
};
const openRain = async (hand: Hand, day = TODAY) => {
  const month = MONTHS[Number(day.slice(5, 7)) - 1]!, short = month.slice(0, 3);
  // The year shows only months. A day's button always names the month too.
  if (await hand.has([new RegExp(`\\b${short}[a-z]* 20\\d\\d,`, 'i')])) await hand.tap([new RegExp(`\\b${short}[a-z]* 20\\d\\d,`, 'i')]);
  await hand.tap(dayNames(day));
};

/** Only for prepared apps, to prove the checks. It is never built. */
export const SHELF: Brief = {
  id: 'shelf', kind: 'a shelf of books', said: ['A list of my books'],
  plan: { summary: 'A shelf of books.', statements: ['You can add a book by its title', 'Every book is listed', 'The assistant can count them'], assumptions: [] },
  task: bookNotes.task, many: 250, items: bookNotes.items, home, add: bookNotes.add,
  answer: { question: 'How many books are on my shelf?', about: /count|how many/i, days: ['2026-07-15', '2026-07-14', '2026-07-13', '2026-07-12'], expect: /\b4\b/ },
  own: [],
};

export const BRIEFS: Brief[] = [sleep, chores, calendar, rows, runs, plants, packing, bookNotes, practice, games, spending, rainNotes];

/** What the app builder is given, in the same form as the service hands it over. `design` is the agreed style sheet, and `html` the agreed screens. */
export interface Handed { request: string; plan: Plan; design?: string; html?: string; hash: string }

export async function handOver(brief: Brief): Promise<Handed> {
  const plan: Plan = { decision: 'build', ...brief.plan };
  const drawn = brief.draft && await drawnFor(brief.draft, brief.plan);
  const request = requestText({ said: brief.said.map((text) => ({ text, photos: [] })), plan: drawn?.plan ?? plan, ...(drawn ? { layout: drawn.layout } : {}) }, !!brief.base);
  const handed = { request, plan: drawn?.plan ?? plan, ...(drawn ? { design: drawn.design, html: drawn.layout.html } : {}) };
  return { ...handed, hash: createHash('sha256').update(JSON.stringify(handed)).digest('hex').slice(0, 12) };
}

/** The prepared app that an update starts from. */
export const baseApp = async (name: string): Promise<Source> => (await collect(join(import.meta.dirname, '../../test/apps', name))).source;
