import { Agent, type AgentMessage, type AgentTool } from '@earendil-works/pi-agent-core';
import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import { drawScreens } from '../browser/pictures.ts';
import { house } from './house.ts';
import { Budget } from '../budget.ts';
import { COLORS, dressed, isLook, lookOf, THEMES, type ColorName, type ThemeName } from './looks.ts';
import {
  ABOUT, approved, askShape, buildShape, change, changeLines, changeShape, copy, directionsShape, drawingShape, mistakes, numbered, showShape,
  type About, type App, type Approved, type Brief, type Direction, type Mockup, type Question, type Version,
} from './mockup.ts';

/** For everything before Submit. The full build has its own limits. */
export const MOCKUP_LIMITS = { costUsd: 2, requests: 120, requestsInRound: 5, roundMs: 4 * 60_000, changesUntilCopy: 8, questionsFirst: 3 };

export interface Said {
  text: string;
  /** Already cleaned. */
  photos?: Uint8Array[];
  /** What they were looking at, by the names the AI gave. */
  on?: { screen: string; part?: string };
  /** They have the finished app in front of them, not a draft. */
  usingApp?: boolean;
  /** They pressed the button that says they are ready. The answer is then always the check before the build. */
  ready?: boolean;
}

export interface Round {
  /**
   * `shown`: there are new versions. `asked`: a question to answer. `directions`: ideas to choose from. `ready`: the designer
   * knows enough, and the person may start the build. `said`: only words. The others changed nothing.
   */
  outcome: 'shown' | 'asked' | 'directions' | 'ready' | 'said' | 'limit' | 'stopped' | 'failed';
  text: string;
  versions: Version[];
  ask?: Question;
  directions?: Direction[];
  /** With new versions: what they may want to try next. */
  ideas?: string[];
  /** What will be different in the finished app, when there is one already. */
  changes?: string[];
  costUsd: number;
}

/** A mockup that is still being written: only what is whole so far. It may still change, and it is not a version yet. */
export type Preview = Pick<Mockup, 'name' | 'look' | 'screens' | 'css'> & { id: string; say: string };

/** Directions that are whole already, while the others are still being written. */
export interface Offering { say: string; directions: Direction[] }

const PHOTO = 'image/jpeg';
const DRAWING: string[] = Object.keys(drawingShape.shape);

interface Talk {
  who: 'person' | 'you';
  text: string;
  /** The question this answers. */
  to?: string;
}
type End = Pick<Round, 'outcome' | 'text'> & Partial<Round>;

interface Saved {
  format: 4;
  model: string;
  messages: AgentMessage[];
  versions: (Omit<Version, 'pictures'> & { pictures: string[] })[];
  current?: string;
  brief: Brief;
  /** Questions before the first draft. */
  questions: number;
  built?: Built;
  asked?: string;
  /** Everything said so far, in short. */
  talk: Talk[];
  known: string[];
  /** Changes since the AI last read a whole version. */
  changes: number;
  waiting: { text: string; photos: string[] }[];
  spentUsd: number;
}

/** The finished app: its number, the version it was made from, and how much had been said by then. */
interface Built { number: number; from: string; said: number }

/**
 * The designer, and the only one the person talks to: it finds out what the app should be, draws it, changes it, and
 * says when it knows enough to build. It can only propose a build. The person starts it, because it costs money and time.
 * After the build it goes on, so a change to the real app is drawn and agreed first too.
 *
 * This class remembers, and the model doesn't. It keeps every version, and the model only sends what is different, so
 * each version is the one before it and a small change. The model also gets a clean copy now and then, because a long
 * row of small changes is easy to lose track of.
 *
 * Pi runs the loop. A normal round is one request, because the round ends as soon as a mockup can be shown. The
 * person judges how it looks, so the model gets another try only when our own check finds a mistake.
 */
export class MockupChat {
  readonly versions: Version[] = [];
  private looking?: string;
  private facts: Brief = {};
  private questions = 0;
  private built?: Built;
  private submitted?: number;
  private talk: Talk[] = [];
  /** The versions that the conversation ends with, so the model still knows them well. */
  private known: string[] = [];
  private changes = 0;
  private readonly ai: Ai;
  private readonly agent: Agent;
  private readonly budget: Budget;
  private readonly mostUsd: number;
  /** What was said in rounds that failed. It is sent again, so nobody has to repeat it. */
  private waiting: { text: string; photos: Buffer[] }[] = [];
  private busy = false;
  /** The question that is open. */
  private asked?: string;
  // The rest belongs to the round that is running.
  private made: Version[] = [];
  /** A draft that nobody has seen whole yet, because something in it looks broken. The model mends only that part. */
  private broken?: Version;
  private end?: End;
  private requests = 0;
  private readonly offered = new Map<string, string>();
  private onShow?: (preview: Preview) => void;
  private onOffer?: (offering: Offering) => void;
  private onSay?: (words: string) => void;
  private ready = false;

  constructor({ ai, model, instructions, limitUsd = MOCKUP_LIMITS.costUsd, saved }: { ai: Ai; model: string; instructions: string; limitUsd?: number; saved?: string }) {
    const old = saved === undefined ? undefined : JSON.parse(saved) as Saved;
    if (old && old.format !== 4) throw new Error('This conversation was saved by another version of the builder.');
    this.ai = ai;
    this.budget = new Budget(limitUsd, MOCKUP_LIMITS.requests);
    this.mostUsd = limitUsd;
    if (old) {
      this.budget.spentUsd = old.spentUsd;
      this.versions = old.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => Buffer.from(p, 'base64')) }));
      this.looking = old.current;
      [this.facts, this.questions, this.built, this.asked] = [old.brief, old.questions, old.built, old.asked];
      [this.talk, this.known, this.changes] = [old.talk, old.known, old.changes];
      this.waiting = old.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => Buffer.from(p, 'base64')) }));
    }
    this.agent = new Agent({
      // Saved messages begin with the instructions they were made with. Those must stay, or the cache is lost.
      initialState: { systemPrompt: instructions, model: ai.model(old?.model ?? model), thinkingLevel: 'low', tools: this.tools(), ...(old ? { messages: old.messages } : {}) },
      streamFn: ai.sender(this.budget),
      toolExecution: 'sequential',
      identity: { attribution: null },
      finishTurn: () => (this.end || ++this.requests >= MOCKUP_LIMITS.requestsInRound ? { action: 'end' } : undefined),
    });
    this.agent.subscribe((event) => {
      if ((!this.onShow && !this.onOffer && !this.onSay) || event.type !== 'message_update' || event.message.role !== 'assistant' || (event.assistantMessageEvent.type !== 'toolcall_delta' && event.assistantMessageEvent.type !== 'toolcall_end')) return;
      const { type, contentIndex } = event.assistantMessageEvent;
      const call = event.message.content[contentIndex];
      if (call?.type === 'toolCall') this.preview(call.name, call.arguments, type === 'toolcall_end');
    });
  }

  get spentUsd() { return this.budget.spentUsd; }

  /** Lets the conversation spend at most this much more, and never more than its own limit. */
  allow(usd: number) { this.budget.limitUsd = Math.min(this.mostUsd, this.budget.spentUsd + Math.max(usd, 0)); }
  get model() { return `${this.agent.state.model.provider}/${this.agent.state.model.id}`; }
  get current(): Version | undefined { return this.versions.find((v) => v.id === this.looking); }

  /** What the designer knows so far. */
  get brief(): Brief { return this.facts; }
  get missing(): About[] { return (Object.keys(ABOUT) as About[]).filter((a) => !this.facts[a]); }

  /** Everything the person said, in order. After a build, only what came after it. */
  get said(): string[] {
    return this.talk.slice(this.built?.said ?? 0).filter((t) => t.who === 'person').map((t) => (t.to ? `After the question “${t.to}”: ${t.text}` : t.text));
  }

  /** Puts another look on a version. No AI is needed. */
  wear(id: string, look: { theme: string; color: string }) {
    this.free();
    if (!isLook(look)) throw new Error(`There is no such look. Themes: ${Object.keys(THEMES).join(', ')}. Colors: ${Object.keys(COLORS).join(', ')}.`);
    const version = this.versions.find((v) => v.id === id);
    if (!version) throw new Error(`There is no ${id}.`);
    version.look = { theme: look.theme, color: look.color };
    version.repainted = true;
  }

  /** The real app was made from this version. What was said while it was being built counts for the next one. */
  delivered(number: number, from: string) {
    this.built = { number, from, said: this.submitted ?? this.talk.length };
    this.submitted = undefined;
  }

  /** Another model goes on with the same conversation. */
  use(model: string) {
    this.free();
    this.agent.state.model = this.ai.model(model);
  }

  /** Picks a version. Also how someone goes back: later versions stay. */
  look(id: string): Version {
    this.free();
    const version = this.versions.find((v) => v.id === id);
    if (!version) throw new Error(`There is no ${id}.`);
    this.looking = id;
    return version;
  }

  async say({ text, photos = [], on, usingApp, ready = false }: Said, { signal, onShow, onOffer, onSay }: { signal?: AbortSignal; onSay?: (words: string) => void; onShow?: (preview: Preview) => void; onOffer?: (offering: Offering) => void } = {}): Promise<Round> {
    this.free();
    this.busy = true;
    const before = { spent: this.budget.spentUsd, messages: this.agent.state.messages.slice() };
    this.broken = undefined;
    // A first drawing decides the idea, so it gets more thought. A change must be quick.
    this.agent.state.thinkingLevel = this.versions.length ? 'low' : 'medium';
    [this.made, this.end, this.requests, this.onShow, this.onOffer, this.onSay, this.ready] = [[], undefined, 0, onShow, onOffer, onSay, ready && !!this.current];
    const brief = this.facts;
    this.offered.clear();
    const said = [...this.waiting, { text, photos: photos.map((p) => Buffer.from(p)) }];
    const time = AbortSignal.timeout(MOCKUP_LIMITS.roundMs);
    const again = this.needsCopy();
    const stop = signal ? AbortSignal.any([signal, time]) : time;
    const abort = () => this.agent.abort();
    stop.addEventListener('abort', abort, { once: true });
    try {
      if (!stop.aborted) {
        const kept = again ? before.messages.flatMap((m) => (m.role === 'user' && Array.isArray(m.content) ? m.content.filter((c) => c.type === 'image' && c.mimeType === PHOTO) : [])) : [];
        // The first message holds our instructions.
        if (again) this.agent.state.messages = before.messages.filter((m) => m.role === 'system').slice(0, 1);
        const seen = this.inFront(on?.screen, again);
        await this.agent.prompt({
          role: 'user', timestamp: Date.now(),
          content: [
            ...kept,
            ...said.flatMap((s) => s.photos).map((p) => ({ type: 'image' as const, data: p.toString('base64'), mimeType: PHOTO })),
            ...(seen ? [{ type: 'image' as const, data: seen.toString('base64'), mimeType: 'image/png' }] : []),
            { type: 'text', text: `${again ? `${this.soFar()}\n\n` : ''}${this.request(said.map((s) => s.text), on, usingApp, !!seen)}` },
          ],
        });
      }
      const last = this.agent.state.messages.at(-1);
      const words = last?.role === 'assistant' && last.stopReason === 'stop' ? last.content.flatMap((c) => (c.type === 'text' ? [c.text] : [])).join('\n').trim() : '';
      const costUsd = () => this.budget.spentUsd - before.spent;
      const end: End | undefined = this.end ?? (words && !stop.aborted ? { outcome: 'said', text: words } : undefined);
      if (end) {
        if (again) [this.known, this.changes] = [[this.looking!], 0];
        if (this.made.length) {
          this.versions.push(...this.made);
          this.known = this.made.map((v) => v.id);
          this.changes = this.made.some((v) => v.from) ? this.changes + 1 : 0;
          // With several to choose from, the person picks. Until then, "it" means the first.
          this.looking = this.made[0]!.id;
        } else if (end.ask && !this.versions.length) {
          this.questions++;
        }
        this.waiting = [];
        const to = this.talk.at(-1)?.who === 'you' ? this.asked : undefined;
        this.talk.push(...said.map((s, i) => ({ who: 'person' as const, text: s.text, ...(to && !i ? { to } : {}) })), { who: 'you', text: inWords(end) });
        this.asked = end.ask?.question;
        return { ...end, versions: this.made, costUsd: costUsd() };
      }
      this.facts = brief;
      // Only the unfinished end is dropped. What was sent in finished rounds never changes.
      this.agent.state.messages = before.messages;
      this.waiting = said;
      const outcome = signal?.aborted ? 'stopped' : this.budget.refused || time.aborted || this.requests >= MOCKUP_LIMITS.requestsInRound ? 'limit' : 'failed';
      return { outcome, text: this.sorry(outcome), versions: [], costUsd: costUsd() };
    } finally {
      stop.removeEventListener('abort', abort);
      this.busy = false;
      this.onShow = this.onOffer = this.onSay = undefined;
    }
  }

  /** The person agrees to the version they are looking at. Nothing is built before this. */
  async submit(): Promise<Approved> {
    this.free();
    if (!this.current) throw new Error('There is no mockup to submit yet.');
    this.submitted = this.talk.length;
    return approved(this.current, this.facts);
  }

  /** Holds the person's words and photos, so it belongs in a private folder. It never holds a key. */
  save(): string {
    this.free();
    return JSON.stringify({
      format: 4, model: this.model, messages: this.agent.state.messages, ...(this.looking ? { current: this.looking } : {}), ...(this.built ? { built: this.built } : {}), ...(this.asked ? { asked: this.asked } : {}),
      brief: this.facts, questions: this.questions,
      talk: this.talk, known: this.known, changes: this.changes, spentUsd: this.spentUsd,
      versions: this.versions.map(({ sharp: _, ...v }) => ({ ...v, pictures: v.pictures.map((p) => p.toString('base64')) })),
      waiting: this.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => p.toString('base64')) })),
    } satisfies Saved);
  }

  private free() {
    if (this.busy) throw new Error('Wait until the current round ends, or stop it.');
  }

  /** The picture of what they look at, unless the model has it already: it gets the first screen of whatever it draws. */
  private inFront(screen: string | undefined, again: boolean): Buffer | undefined {
    const now = this.current;
    const which = Math.max(0, now?.screens.findIndex((s) => s.id === screen) ?? 0);
    return !now || now.repainted || (!which && !again) ? undefined : now.pictures[which];
  }

  /** An older version, or one that is many changes old, is hard for the model to piece together. */
  private needsCopy(): boolean {
    return !!this.looking && (this.changes >= MOCKUP_LIMITS.changesUntilCopy || !this.known.includes(this.looking));
  }

  /** Stands in for the whole conversation. It is short, because only one version is written out. */
  private soFar(): string {
    return [
      'This conversation goes on from here. What was said so far:',
      this.talk.map((t) => `${t.who === 'you' ? 'You' : 'They'}: ${t.text}`).join('\n'),
      `All versions. Use read_version when you need one of the others:\n${this.versions.map((v) => `${v.id}, "${v.name}"${v.from ? `, made from ${v.from}` : ''}: ${v.description}`).join('\n')}`,
      `What you know:\n${(Object.entries(this.facts) as [About, Brief[About]][]).map(([about, b]) => `${about}: ${b!.text}${b!.guess ? ' (your guess)' : ''}`).join('\n') || 'Nothing written down yet.'}`,
      `The version they are looking at:\n\n${copy(this.current!)}`,
    ].join('\n\n');
  }

  /** Shows what is whole so far. A field is whole once the next one has begun, so the last one never counts. */
  private preview(tool: string, args: Record<string, unknown>, ended: boolean) {
    const last = ended ? undefined : Object.keys(args).at(-1);
    const say = typeof args.say === 'string' && last !== 'say' ? args.say : undefined;
    if (say === undefined) return;
    // The words are there seconds before the drawing.
    if (this.offered.get('say') !== say) {
      this.offered.set('say', say);
      this.onSay?.(say);
    }
    const next = this.versions.length + 1;
    if (tool === 'offer_directions' && Array.isArray(args.directions)) {
      // The last one is still being written, unless the field after it has begun.
      const all = args.directions.slice(0, ended || last !== 'directions' ? undefined : -1);
      const read = directionsShape.shape.directions.element.array().safeParse(all);
      if (!read.success || !read.data.length || this.offered.get('directions') === String(all.length)) return;
      this.offered.set('directions', String(all.length));
      this.onOffer?.({ say, directions: read.data.map(direction) });
    } else if (tool === 'show_mockups' && Array.isArray(args.mockups)) {
      const more = last !== 'mockups';
      for (const [i, m] of (args.mockups as (Partial<Mockup> | undefined)[]).entries()) {
        if (!m || typeof m.name !== 'string' || !Array.isArray(m.screens)) continue;
        const { theme, color } = m as { theme?: unknown; color?: unknown };
        const written = more || i < (args.mockups as unknown[]).length - 1;
        const fields = Object.keys(m);
        // A name that is still being written is no theme yet, or the wrong one.
        const after = (field: string) => written || fields.indexOf(field) < fields.length - 1;
        // Without its style sheet, a design of its own looks like nothing.
        if (theme === undefined && !(m.css && after('css'))) continue;
        if (theme !== undefined && (!written || typeof theme !== 'string' || !Object.hasOwn(THEMES, theme))) continue;
        const look = lookOf(theme as ThemeName | undefined, color as ColorName | undefined);
        if (theme !== undefined && !isLook(look)) continue;
        this.offer({
          id: `v${next + i}`, say, name: m.name, look, screens: after('screens') ? m.screens : m.screens.slice(0, -1),
          ...(m.css && after('css') ? { css: m.css } : {}),
        });
      }
    } else if (tool === 'change_mockup' && DRAWING.some((field) => field in args) && !DRAWING.includes(last ?? '')) {
      const base = this.draft(args.from);
      const read = drawingShape.safeParse(args);
      const changed = base && read.success ? change(base, { ...read.data, description: base.description }) : [];
      // Later fields may still bring the first real difference.
      const drawn = (m: Mockup) => JSON.stringify([m.screens, m.css, m.look]);
      if (!Array.isArray(changed) && drawn(changed) !== drawn(base!)) this.offer({ id: `v${next}`, say, ...changed });
    }
  }

  /** A version, or the one that is being mended. */
  private draft(id: unknown): Version | undefined {
    return this.broken?.id === id ? this.broken : this.versions.find((v) => v.id === id);
  }

  private offer({ id, say, name, look, screens, css }: Preview) {
    if (!screens.length || !screens.every((s) => typeof s?.id === 'string' && typeof s.title === 'string' && typeof s.html === 'string') || mistakes({ screens, css, look }).length) return;
    const preview: Preview = { id, say, name, look, screens, ...(css ? { css } : {}) };
    const now = JSON.stringify(preview);
    if (this.offered.get(id) === now) return;
    this.offered.set(id, now);
    this.onShow?.(preview);
  }

  private request(said: string[], on: Said['on'], usingApp: boolean | undefined, seen: boolean): string {
    const words = said.length > 1 ? `They said, in this order:\n${said.map((s, i) => `${i + 1}. ${s}`).join('\n')}` : `They said:\n${said[0]}`;
    const now = this.current;
    return `${[
      // The model doesn't know the date, and example dates from another year look wrong.
      `Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`,
      now && `The person is looking at ${now.id}, "${now.name}"${now.look.theme === 'own' ? '' : `, in the theme "${now.look.theme}" and the color "${now.look.color}"`}${on ? `, on the screen "${on.screen}"` : ''}.`,
      seen && 'The last picture is how that screen looks to them before they tap anything. Compare their words with it.',
      on?.part && `They point at the part "${on.part}".`,
      this.built && `The real app exists: version ${this.built.number}, was made from ${this.built.from}.`,
      usingApp && 'Right now they are using the real app.',
      this.ready && 'They pressed "Ready to build". Decide what is still open yourself, write it down as a guess, and call propose_build.',
      this.missing.length > 0 && `You don't know yet: ${this.missing.map((a) => `${a} (${ABOUT[a]})`).join(', ')}.`,
    ].filter(Boolean).join(' ')}\n\n${words}\n\n(They are waiting. Answer at once, without planning first.)`;
  }

  /** Fixed words, because a service's own message can hold anything. */
  private sorry(outcome: Round['outcome']): string {
    if (outcome === 'stopped') return 'Stopped. Nothing changed.';
    if (outcome === 'failed') return 'The AI service did not answer as it should. Nothing changed. You can try again.';
    return this.budget.refused ? 'The spending limit for mockups was reached. You can still build what is there.' : 'This took too long, so I stopped. Nothing changed. You can try again.';
  }

  private tools(): AgentTool[] {
    return [
      this.tool('ask', 'Asks one question that the person can answer with a tap. The round ends here.', askShape, async ({ learned: _, ...ask }) => {
        if (!this.versions.length && this.questions >= MOCKUP_LIMITS.questionsFirst) return [`You have asked ${this.questions} questions. Show a mockup now, and write down what you don't know as a guess.`];
        this.end = { outcome: 'asked', text: '', ask };
        return [];
      }),
      this.tool('offer_directions', 'Shows two to four small pictures of different ideas for the app, each with a design of its own, so that the person can pick one with a tap. The round ends here.', directionsShape, async ({ say, directions }) => {
        if (new Set(directions.map((d) => d.name.toLowerCase())).size < directions.length) return ['Give each direction its own name.'];
        const empty = directions.filter((d) => !d.html.replace(/<[^>]*>/g, '').trim());
        if (empty.length) return empty.map((d) => `The picture of "${d.name}" shows no text.`);
        this.end = { outcome: 'directions', text: say, directions: directions.map(direction) };
        return [];
      }),
      this.tool('show_mockups', 'Shows a new mockup. The round ends here.', showShape,
        ({ say, mockups, app, ideas }, signal) => (new Set(mockups.map((m) => m.name.toLowerCase())).size < mockups.length
          ? Promise.resolve(['Give each mockup its own name.'])
          : this.show({ say, ideas }, numbered(app), mockups.map(({ theme, color, ...m }) => ({ ...m, look: lookOf(theme, color) })), undefined, signal))),
      this.tool('change_mockup', 'Changes one version and shows the result as a new one. Send only what is different. The round ends here.', changeShape,
        async ({ say, from, lines = [], ideas, learned: _, ...changes }, signal) => {
          const base = this.draft(from);
          if (!base) return [`There is no ${from}. The versions are ${this.versions.map((v) => v.id).join(', ') || 'not made yet'}.`];
          const [next, app] = [change(base, changes), changeLines(base.app, lines)];
          const problems = [next, app].flatMap((r) => (Array.isArray(r) ? r : []));
          return problems.length ? problems : this.show({ say, ideas }, app as App, [next as Mockup], base === this.broken ? base.from : from, signal);
        }),
      this.tool('propose_build', 'Says that everything is clear, and gives the person the button that builds the real app, or changes the one that exists. The round ends here.', buildShape, async ({ say, changes = [], lines = [] }) => {
        if (!this.current) return ['There is no mockup yet, so nobody knows what would be built. Show one first.'];
        if (this.missing.length) return [`You don't know enough yet. Still open: ${this.missing.map((a) => `${a} (${ABOUT[a]})`).join(', ')}. Ask what matters most, or put a sensible guess in \`learned\`.`];
        if (this.built && !changes.length) return ['The real app exists already. List in `changes` what will be different in it.'];
        const app = changeLines(this.current.app, lines);
        if (Array.isArray(app)) return app;
        this.current.app = app;
        this.end = { outcome: 'ready', text: say, ...(this.built ? { changes } : {}) };
        return [];
      }),
      {
        name: 'read_version', label: 'read_version', description: 'Gives you everything about one version. The person sees nothing.', parameters: z.toJSONSchema(z.strictObject({ version: z.string() })),
        execute: async (_id, input) => {
          const version = this.versions.find((v) => v.id === (input as { version?: unknown }).version);
          return { isError: !version, details: undefined, content: [{ type: 'text', text: version ? copy(version) : `There is no such version. There are ${this.versions.map((v) => v.id).join(', ') || 'none yet'}.` }] };
        },
      },
    ];
  }

  /** Returns what is wrong, or nothing when the mockups can be shown. */
  private async show({ say, ideas }: { say: string; ideas?: string[] | undefined }, app: App, mockups: Mockup[], from: string | undefined, signal: AbortSignal): Promise<string[]> {
    const which = (m: Mockup) => (mockups.length > 1 ? `${m.name}: ` : '');
    const { limits } = await house();
    const wrong = mockups.flatMap((m) => mistakes({ ...m, limits }).map((p) => which(m) + p));
    if (wrong.length) return wrong;
    const drawn: Awaited<ReturnType<typeof drawScreens>>[] = [];
    // One browser at a time, because the computer may be doing other work.
    for (const m of mockups) drawn.push(await drawScreens(m.screens, await dressed(m, m.look), signal));
    const problems = drawn.flatMap((d, i) => d.problems.map((p) => which(mockups[i]!) + p));
    const flaws = drawn.flatMap((d, i) => d.flaws.map((p) => which(mockups[i]!) + p));
    const made = mockups.map((m, i) => ({ ...m, id: `v${this.versions.length + i + 1}`, ...(from ? { from } : {}), app, pictures: drawn[i]!.pictures, sharp: drawn[i]!.sharp, parts: drawn[i]!.parts }));
    // They are waiting. A small flaw is worth one more try, and then they judge for themselves.
    if (problems.length || (flaws.length && !this.broken)) {
      if (made.length > 1) {
        this.broken ??= made[0];
        return [...problems, ...flaws];
      }
      this.broken = made[0]!;
      return [...problems, ...flaws, `They don't see this yet. Your drawing is kept as ${this.broken.id}. Mend only what is wrong: call change_mockup with from "${this.broken.id}" and the parts or css that must be different.`];
    }
    this.made = made;
    this.end = { outcome: 'shown', text: say, ...(ideas ? { ideas } : {}) };
    return [];
  }

  private tool<S extends z.ZodObject>(name: string, description: string, shape: S, run: (input: z.infer<S>, signal: AbortSignal) => Promise<string[]>): AgentTool {
    return {
      name, label: name, description, parameters: z.toJSONSchema(shape),
      execute: async (_id, input, signal = new AbortController().signal) => {
        const answer = (problems: string[]) => ({ isError: true, details: undefined, content: [{ type: 'text' as const, text: problems.slice(0, 20).join('\n').slice(0, 4000) }] });
        const read = shape.safeParse(input);
        if (!read.success) return answer([z.prettifyError(read.error)]);
        if (this.end) return answer(['This round has already ended.']);
        if (this.ready && name !== 'propose_build') return answer(['They are ready, and like the draft as it is. Call propose_build now. Write what is still open into `lines` as a new assumption.']);
        let problems: string[];
        const before = this.facts;
        try {
          for (const { about, ...line } of (read.data as { learned?: { about: About; text: string; guess?: boolean }[] }).learned ?? []) this.facts = { ...this.facts, [about]: line };
          problems = await run(read.data, signal);
        } catch {
          this.facts = before;
          return answer(['It could not be drawn. Try once more.']);
        }
        if (problems.length) return answer(problems);
        if (!this.made.length) return { details: undefined, content: [{ type: 'text', text: 'Shown to the person. Their answer comes next.' }] };
        return {
          details: undefined,
          content: [
            { type: 'text', text: `Shown to the person as ${this.made.map((v) => `${v.id} ("${v.name}")`).join(', ')}. The app is now described by the lines ${[...this.made[0]!.app.statements, ...this.made[0]!.app.assumptions].map((l) => l.id).join(', ')}. These are the first screens.` },
            ...this.made.map((v) => ({ type: 'image' as const, data: v.pictures[0]!.toString('base64'), mimeType: 'image/png' })),
          ],
        };
      },
    };
  }
}

const direction = ({ theme, color, name, html, css, idea }: { theme?: ThemeName | undefined; color?: ColorName | undefined; name: string; html: string; css: string; idea: string }): Direction => ({ name, look: lookOf(theme, color), html, css, idea });

/** What happened, for a designer that starts again from a clean copy. */
const inWords = ({ text, ask, directions, ideas, changes }: End) => [
  text, ask && `${ask.question} (${ask.options.map((o) => o.label).join(', ')})`,
  directions && `You offered these directions: ${directions.map((d) => `"${d.name}", ${d.idea} In "${d.look.theme}", ${d.look.color}.`).join(' ')}`,
  ideas?.length && `You suggested: ${ideas.join(', ')}.`,
  changes?.length && `You proposed to change the real app: ${changes.join(' ')}`,
].filter(Boolean).join(' ');
