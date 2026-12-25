import { drawScreens } from '../browser/pictures.ts';
import type { MockupChat, Round, Said } from './chat.ts';
import { dressed, OWN } from './looks.ts';
import { approved, guessed, numbered, type Approved, type Brief, type Direction, type Mockup, type Question, type Version } from './mockup.ts';

/**
 * What the service needs from whoever leads the conversation that shapes an app. The real one is `MockupChat`.
 * Kept small, so that another designer can take its place.
 */
export type Designer = Pick<MockupChat, 'versions' | 'current' | 'brief' | 'said' | 'photoNames' | 'guesses' | 'changes' | 'spentUsd' | 'allow' | 'look' | 'say' | 'submit' | 'delivered' | 'save'>;
/** Starts a conversation, or goes on with a saved one. */
export type Designers = (saved?: string) => Promise<Designer>;

const APP = numbered({
  summary: 'A shelf of your books, with the day you added each one.',
  statements: ['You can add a book', 'Each book shows its day', 'The list is still there after a restart'],
  assumptions: ['This is a prepared example. No AI read your request.'],
});
const QUESTION: Question = {
  question: 'What do you want to see first?',
  options: [{ label: 'My books', detail: 'The list opens, and adding is one tap away.' }, { label: 'A place to add one', detail: 'The field is at the top.' }],
};
const ROWS = [['Night Trains', '15 July', '', 'Reading'], ['A Field Guide to Moss', '14 July', '', 'Want'], ['The Long Way Home', '13 July', ' ok', 'Done']]
  .map(([title, day, kind, status]) => `<li class="row"><div>${title}<span class="label">${day}</span></div><span class="tag${kind}">${status}</span></li>`).join('');
const LIST = `<ul class="card" id="books">${ROWS}</ul>`;
const FIELD = '<label class="field" id="new">Add a book<input placeholder="The Left Hand of Darkness"></label>';
const DIRECTIONS: Direction[] = [
  { name: 'List first', idea: 'Your books open at once, and a button adds one.', look: OWN, html: `<main class="page"><h1>Book shelf</h1>${LIST}</main>` },
  { name: 'Add first', idea: 'A field to add a book is always at the top.', look: OWN, html: `<main class="page"><h1>Book shelf</h1>${FIELD}${LIST}</main>` },
];
const escaped = (text: string) => text.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);

function shelf(addFirst: boolean, note = ''): Mockup {
  const head = '<header class="top"><h1 id="title">Book shelf</h1><button class="round" id="add" data-go="add"><i data-icon="plus"></i></button></header>';
  const asked = note ? `<p class="note" id="asked">${escaped(note.slice(0, 200))}</p>` : '';
  return {
    name: addFirst ? 'Add first' : 'List first', look: OWN,
    description: note ? 'The same shelf, with a note of what you asked. This prepared example can\'t really change.' : 'Three books and the day each was added. It is a prepared example.',
    screens: [
      {
        id: 'shelf', title: 'Book shelf',
        html: `<main class="page">${head}${asked}<p class="lead" id="count">You have <b>3 books</b>, and <b>1</b> you are reading now.</p>${addFirst ? FIELD : ''}${LIST}<footer class="bar"><button class="main long" id="add-book" data-go="add">Add a book</button></footer></main>`,
      },
      {
        id: 'add', title: 'Add a book',
        html: '<main class="page"><header class="top"><button class="round" id="back" data-go="shelf"><i data-icon="back"></i></button><h1>Add a book</h1></header><label class="field" id="name">Title<input placeholder="The Left Hand of Darkness"></label><fieldset class="seg" id="status"><label><input type="radio" name="s" checked>Want</label><label><input type="radio" name="s">Reading</label><label><input type="radio" name="s">Done</label></fieldset><footer class="bar"><button class="main long" id="save" data-go="shelf">Save</button></footer></main>',
      },
    ],
  };
}

interface Kept {
  format: 'scripted-1'; step: number; looking?: string; facts: Brief; heard: string[]; photos?: { at: number; name: string }[]; from: number; built: boolean; addFirst: boolean;
  versions: (Omit<Version, 'pictures' | 'sharp'> & { pictures: string[] })[];
}

/**
 * Stands in for the designer, so that the whole conversation can be tried and tested for free: one question, two
 * ideas, a draft, and a new draft for every message. It always draws the same prepared shelf of books.
 */
export class ScriptedDesigner implements Designer {
  readonly versions: Version[] = [];
  readonly spentUsd = 0;
  allow() {}
  private looking?: string;
  private facts: Brief = {};
  private heard: string[] = [];
  /** 0: nothing asked yet. 1: asked. 2: ideas shown. */
  private step = 0;
  private from = 0;
  /** The names of photos, each with the place in `heard` of the words it came with. */
  private photos: { at: number; name: string }[] = [];
  private built = false;
  private addFirst = false;

  constructor(saved?: string) {
    if (!saved) return;
    const old = JSON.parse(saved) as Kept;
    if (old.format !== 'scripted-1') throw new Error('This conversation was kept by another designer.');
    this.versions.push(...old.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => Buffer.from(p, 'base64')) })));
    [this.step, this.facts, this.heard, this.from, this.built, this.addFirst] = [old.step, old.facts, old.heard, old.from, old.built, old.addFirst];
    this.photos = old.photos ?? [];
    if (old.looking) this.looking = old.looking;
  }

  get current(): Version | undefined { return this.versions.find((v) => v.id === this.looking); }
  get brief(): Brief { return this.facts; }
  get said(): string[] { return this.heard.slice(this.from); }
  get photoNames(): string[] { return this.photos.filter((p) => p.at >= this.from).map((p) => p.name); }
  get guesses(): string[] { return this.current ? guessed(this.current.app, this.facts) : []; }
  get changes(): string[] { return this.built && this.current ? [`It will look like ${this.current.id}.`] : []; }

  look(id: string): Version {
    const version = this.versions.find((v) => v.id === id);
    if (!version) throw new Error(`There is no ${id}.`);
    this.looking = id;
    return version;
  }

  async say({ text, photoNames = [], ready = false }: Said, { signal }: { signal?: AbortSignal } = {}): Promise<Round> {
    const end = (round: Pick<Round, 'outcome' | 'text'> & Partial<Round>): Round => ({ versions: [], costUsd: 0, ...round });
    if (signal?.aborted) return end({ outcome: 'stopped', text: 'Stopped.' });
    const now = this.current;
    if (ready && now) return end({ outcome: 'ready', text: 'This is what I would build.', ...(this.built ? { changes: this.changes } : {}) });
    const at = this.heard.push(text) - 1;
    this.photos.push(...photoNames.map((name) => ({ at, name })));
    if (this.step === 0) {
      this.step = 1;
      this.facts = { for: { text: 'Keeping a list of your books.' }, moment: { text: 'When you start or finish a book.', guess: true } };
      return end({ outcome: 'asked', text: QUESTION.question, ask: QUESTION });
    }
    if (this.step === 1) {
      this.step = 2;
      this.facts = { ...this.facts, does: { text: 'You add a book and see your list.' } };
      return end({ outcome: 'directions', text: 'Here are two ways to do it. Which is closer?', directions: DIRECTIONS });
    }
    if (!now) this.addFirst = /add first/i.test(text);
    const mockup = shelf(this.addFirst, now ? text : '');
    const drawn = await drawScreens(mockup.screens, await dressed(mockup, mockup.look), signal ?? new AbortController().signal)
      .catch((error: unknown) => { if (signal?.aborted) return undefined; throw error; });
    if (!drawn || signal?.aborted) {
      // Whoever cancels doesn't want it any more.
      this.heard.pop();
      this.photos = this.photos.filter((p) => p.at < at);
      return end({ outcome: 'stopped', text: 'Stopped.' });
    }
    if (drawn.problems.length) return end({ outcome: 'failed', text: 'The prepared drawing could not be made. Nothing was changed.' });
    const version: Version = { ...mockup, id: `v${this.versions.length + 1}`, ...(now ? { from: now.id } : {}), app: APP, pictures: drawn.pictures, sharp: drawn.sharp, parts: drawn.parts, seen: drawn.seen };
    this.versions.push(version);
    this.looking = version.id;
    this.facts = { ...this.facts, keeps: { text: 'Each book, its day and whether you read it.' }, feel: { text: 'Quiet and plain.', guess: true } };
    return end({
      outcome: 'shown', versions: [version], text: now ? 'Here it is with your note.' : 'Here is a first draft. Tap around, then tell me what to change.',
      ideas: now ? [] : ['Show the newest book first', 'Count the books you read'],
    });
  }

  async submit(): Promise<Approved> {
    if (!this.current) throw new Error('There is no mockup to submit yet.');
    return approved(this.current, this.facts);
  }

  delivered() {
    this.built = true;
    this.from = this.heard.length;
  }

  save(): string {
    return JSON.stringify({
      format: 'scripted-1', step: this.step, facts: this.facts, heard: this.heard, photos: this.photos, from: this.from, built: this.built, addFirst: this.addFirst, ...(this.looking ? { looking: this.looking } : {}),
      versions: this.versions.map(({ sharp: _, ...v }) => ({ ...v, pictures: v.pictures.map((p) => p.toString('base64')) })),
    } satisfies Kept);
  }
}

export const scriptedDesigner: Designers = async (saved) => new ScriptedDesigner(saved);
