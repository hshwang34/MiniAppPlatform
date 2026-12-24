import { Agent, type AgentMessage, type AgentTool } from '@earendil-works/pi-agent-core';
import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import { drawScreens } from '../browser/pictures.ts';
import { Budget } from '../budget.ts';
import { dressed, isLook, LOOKS, type LookName } from './looks.ts';
import { approved, change, changeLines, changeShape, copy, drawingShape, mistakes, numbered, showShape, type App, type Approved, type Mockup, type Version } from './mockup.ts';

/** For everything before Submit. The full build has its own limits. */
export const MOCKUP_LIMITS = { costUsd: 2, requests: 120, requestsInRound: 5, roundMs: 4 * 60_000, changesUntilCopy: 8 };

export interface Said {
  text: string;
  /** Already cleaned. */
  photos?: Uint8Array[];
  /** What they were looking at, by the names the AI gave. */
  on?: { screen: string; part?: string };
}

export interface Round {
  /** `shown`: there are new versions. `said`: only words, such as a question. The others changed nothing. */
  outcome: 'shown' | 'said' | 'limit' | 'stopped' | 'failed';
  text: string;
  versions: Version[];
  costUsd: number;
}

/** A mockup that is still being written: only what is whole so far. It may still change, and it is not a version yet. */
export type Preview = Pick<Mockup, 'name' | 'screens' | 'css' | 'style'> & { id: string; say: string };

const DRAWING: string[] = Object.keys(drawingShape.shape);

interface Talk { who: 'person' | 'you'; text: string }

interface Saved {
  format: 2;
  model: string;
  messages: AgentMessage[];
  versions: (Omit<Version, 'pictures'> & { pictures: string[] })[];
  current?: string;
  look?: string;
  /** Everything said so far, in short. */
  talk: Talk[];
  known: string[];
  /** Changes since the AI last read a whole version. */
  changes: number;
  waiting: { text: string; photos: string[] }[];
  spentUsd: number;
}

/**
 * The conversation before anything is built: an idea, a few mockups, and quick changes until the person submits one.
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
  private dress?: LookName;
  private talk: Talk[] = [];
  /** The versions that the conversation ends with, so the model still knows them well. */
  private known: string[] = [];
  private changes = 0;
  private readonly ai: Ai;
  private readonly agent: Agent;
  private readonly budget: Budget;
  /** What was said in rounds that failed. It is sent again, so nobody has to repeat it. */
  private waiting: { text: string; photos: Buffer[] }[] = [];
  private busy = false;
  // The rest belongs to the round that is running.
  private made: Version[] = [];
  private words = '';
  private requests = 0;
  private readonly offered = new Map<string, string>();
  private onShow?: (preview: Preview) => void;

  constructor({ ai, model, instructions, limitUsd = MOCKUP_LIMITS.costUsd, saved }: { ai: Ai; model: string; instructions: string; limitUsd?: number; saved?: string }) {
    const old = saved === undefined ? undefined : JSON.parse(saved) as Saved;
    if (old && old.format !== 2) throw new Error('This conversation was saved by another version of the builder.');
    this.ai = ai;
    this.budget = new Budget(limitUsd, MOCKUP_LIMITS.requests);
    if (old) {
      this.budget.spentUsd = old.spentUsd;
      this.versions = old.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => Buffer.from(p, 'base64')) }));
      this.looking = old.current;
      if (old.look && isLook(old.look)) this.dress = old.look;
      [this.talk, this.known, this.changes] = [old.talk, old.known, old.changes];
      this.waiting = old.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => Buffer.from(p, 'base64')) }));
    }
    this.agent = new Agent({
      // Saved messages begin with the instructions they were made with. Those must stay, or the cache is lost.
      initialState: { systemPrompt: instructions, model: ai.model(old?.model ?? model), thinkingLevel: 'low', tools: this.tools(), ...(old ? { messages: old.messages } : {}) },
      streamFn: ai.sender(this.budget),
      toolExecution: 'sequential',
      identity: { attribution: null },
      finishTurn: () => (this.made.length || ++this.requests >= MOCKUP_LIMITS.requestsInRound ? { action: 'end' } : undefined),
    });
    this.agent.subscribe((event) => {
      if (!this.onShow || event.type !== 'message_update' || event.message.role !== 'assistant' || (event.assistantMessageEvent.type !== 'toolcall_delta' && event.assistantMessageEvent.type !== 'toolcall_end')) return;
      const { type, contentIndex } = event.assistantMessageEvent;
      const call = event.message.content[contentIndex];
      if (call?.type === 'toolCall') this.preview(call.name, call.arguments, type === 'toolcall_end');
    });
  }

  get spentUsd() { return this.budget.spentUsd; }
  get model() { return `${this.agent.state.model.provider}/${this.agent.state.model.id}`; }
  get current(): Version | undefined { return this.versions.find((v) => v.id === this.looking); }

  /** Everything the person said, in order. */
  get said(): string[] { return this.talk.filter((t) => t.who === 'person').map((t) => t.text); }

  /** The look they are trying on. Without one, they see a blue draft. */
  get wearing(): LookName | undefined { return this.dress; }

  /** Tries on a finished look, or goes back to a blue draft. No AI is needed. */
  wear(look?: string) {
    this.free();
    if (look !== undefined && !isLook(look)) throw new Error(`There is no look "${look}". Choose ${Object.keys(LOOKS).join(', ')}.`);
    this.dress = look;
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

  async say({ text, photos = [], on }: Said, { signal, onShow }: { signal?: AbortSignal; onShow?: (preview: Preview) => void } = {}): Promise<Round> {
    this.free();
    this.busy = true;
    const before = { spent: this.budget.spentUsd, messages: this.agent.state.messages.slice() };
    [this.made, this.words, this.requests, this.onShow] = [[], '', 0, onShow];
    this.offered.clear();
    const said = [...this.waiting, { text, photos: photos.map((p) => Buffer.from(p)) }];
    const time = AbortSignal.timeout(MOCKUP_LIMITS.roundMs);
    const again = this.needsCopy();
    const stop = signal ? AbortSignal.any([signal, time]) : time;
    const abort = () => this.agent.abort();
    stop.addEventListener('abort', abort, { once: true });
    try {
      if (!stop.aborted) {
        const kept = again ? before.messages.flatMap((m) => (m.role === 'user' && Array.isArray(m.content) ? m.content.filter((c) => c.type === 'image') : [])) : [];
        // The first message holds our instructions.
        if (again) this.agent.state.messages = before.messages.filter((m) => m.role === 'system').slice(0, 1);
        await this.agent.prompt({
          role: 'user', timestamp: Date.now(),
          content: [
            ...kept,
            ...said.flatMap((s) => s.photos).map((p) => ({ type: 'image' as const, data: p.toString('base64'), mimeType: 'image/jpeg' })),
            { type: 'text', text: `${again ? `${this.soFar()}\n\n` : ''}${this.request(said.map((s) => s.text), on)}` },
          ],
        });
      }
      const last = this.agent.state.messages.at(-1);
      const words = last?.role === 'assistant' && last.stopReason === 'stop' ? last.content.flatMap((c) => (c.type === 'text' ? [c.text] : [])).join('\n').trim() : '';
      const costUsd = () => this.budget.spentUsd - before.spent;
      const answered = this.made.length > 0 || (words && !stop.aborted);
      if (answered && again) [this.known, this.changes] = [[this.looking!], 0];
      if (this.made.length) {
        this.versions.push(...this.made);
        this.known = this.made.map((v) => v.id);
        this.changes = this.made.some((v) => v.from) ? this.changes + 1 : 0;
        // With several to choose from, the person picks. Until then, "it" means the first.
        this.looking = this.made[0]!.id;
      }
      if (answered) {
        this.waiting = [];
        this.talk.push(...said.map((s) => ({ who: 'person' as const, text: s.text })), { who: 'you', text: this.made.length ? this.words : words });
        // Someone who asks for a special look wants to see it.
        if (this.made.some((v) => v.style && v.style !== this.versions.find((o) => o.id === v.from)?.style && v.from)) this.dress ??= 'plain';
        return { outcome: this.made.length ? 'shown' : 'said', text: this.made.length ? this.words : words, versions: this.made, costUsd: costUsd() };
      }
      // Only the unfinished end is dropped. What was sent in finished rounds never changes.
      this.agent.state.messages = before.messages;
      this.waiting = said;
      const outcome = signal?.aborted ? 'stopped' : this.budget.refused || time.aborted || this.requests >= MOCKUP_LIMITS.requestsInRound ? 'limit' : 'failed';
      return { outcome, text: this.sorry(outcome), versions: [], costUsd: costUsd() };
    } finally {
      stop.removeEventListener('abort', abort);
      this.busy = false;
      this.onShow = undefined;
    }
  }

  /** The person agrees to the version they are looking at. Nothing is built before this. */
  async submit(): Promise<Approved> {
    this.free();
    if (!this.current) throw new Error('There is no mockup to submit yet.');
    return approved(this.current, this.dress);
  }

  /** Holds the person's words and photos, so it belongs in a private folder. It never holds a key. */
  save(): string {
    this.free();
    return JSON.stringify({
      format: 2, model: this.model, messages: this.agent.state.messages, ...(this.looking ? { current: this.looking } : {}), ...(this.dress ? { look: this.dress } : {}),
      talk: this.talk, known: this.known, changes: this.changes, spentUsd: this.spentUsd,
      versions: this.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => p.toString('base64')) })),
      waiting: this.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => p.toString('base64')) })),
    } satisfies Saved);
  }

  private free() {
    if (this.busy) throw new Error('Wait until the current round ends, or stop it.');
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
      `The version they are looking at:\n\n${copy(this.current!)}`,
    ].join('\n\n');
  }

  /** Shows what is whole so far. A field is whole once the next one has begun, so the last one never counts. */
  private preview(tool: string, args: Record<string, unknown>, ended: boolean) {
    const last = ended ? undefined : Object.keys(args).at(-1);
    const say = typeof args.say === 'string' && last !== 'say' ? args.say : undefined;
    if (say === undefined) return;
    const next = this.versions.length + 1;
    if (tool === 'show_mockups' && Array.isArray(args.mockups)) {
      const more = last !== 'mockups';
      for (const [i, m] of (args.mockups as Partial<Mockup>[]).entries()) {
        if (!m || typeof m.name !== 'string' || !Array.isArray(m.screens)) continue;
        const written = more || i < (args.mockups as unknown[]).length - 1;
        const after = (field: string) => written || Object.keys(m).indexOf(field) < Object.keys(m).length - 1;
        this.offer({
          id: `v${next + i}`, say, name: m.name, screens: after('screens') ? m.screens : m.screens.slice(0, -1),
          ...(m.css && after('css') ? { css: m.css } : {}), ...(m.style && after('style') ? { style: m.style } : {}),
        });
      }
    } else if (tool === 'change_mockup' && DRAWING.some((field) => field in args) && !DRAWING.includes(last ?? '')) {
      const base = this.versions.find((v) => v.id === args.from);
      const read = drawingShape.safeParse(args);
      const changed = base && read.success ? change(base, { ...read.data, description: base.description }) : [];
      // Later fields may still bring the first real difference.
      const drawn = (m: Mockup) => JSON.stringify([m.screens, m.css, m.style]);
      if (!Array.isArray(changed) && drawn(changed) !== drawn(base!)) this.offer({ id: `v${next}`, say, ...changed });
    }
  }

  private offer({ id, say, name, screens, css, style }: Preview) {
    if (!screens.length || !screens.every((s) => typeof s?.id === 'string' && typeof s.title === 'string' && typeof s.html === 'string') || mistakes({ screens, css, style }).length) return;
    const preview: Preview = { id, say, name, screens, ...(css ? { css } : {}), ...(style ? { style } : {}) };
    const now = JSON.stringify(preview);
    if (this.offered.get(id) === now) return;
    this.offered.set(id, now);
    this.onShow?.(preview);
  }

  private request(said: string[], on: Said['on']): string {
    const words = said.length > 1 ? `They said, in this order:\n${said.map((s, i) => `${i + 1}. ${s}`).join('\n')}` : `They said:\n${said[0]}`;
    // The model doesn't know the date, and example dates from another year look wrong.
    const today = `Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`;
    return `${today}${this.current ? ` The person is looking at ${this.current.id}, "${this.current.name}", ${this.dress ? `in the look "${LOOKS[this.dress].name}"` : 'as a blue draft'}${on ? `, on the screen "${on.screen}"` : ''}.${on?.part ? ` They point at the part "${on.part}".` : ''}` : ''}\n\n${words}`;
  }

  /** Fixed words, because a service's own message can hold anything. */
  private sorry(outcome: Round['outcome']): string {
    if (outcome === 'stopped') return 'Stopped. Nothing changed.';
    if (outcome === 'failed') return 'The AI service did not answer as it should. Nothing changed. You can try again.';
    return this.budget.refused ? 'The spending limit for mockups was reached. You can still submit a version.' : 'This took too long, so I stopped. Nothing changed. You can try again.';
  }

  private tools(): AgentTool[] {
    return [
      this.tool('show_mockups', 'Shows new mockups: two or three different ones for a new idea, or one when the person wants something new. The round ends here.', showShape,
        ({ say, mockups, app }, signal) => (new Set(mockups.map((m) => m.name.toLowerCase())).size < mockups.length
          ? Promise.resolve(['Give each mockup its own name.']) : this.show(say, numbered(app), mockups, undefined, signal))),
      this.tool('change_mockup', 'Changes one version and shows the result as a new one. Send only what is different. The round ends here.', changeShape,
        async ({ say, from, lines = [], ...changes }, signal) => {
          const base = this.versions.find((v) => v.id === from);
          if (!base) return [`There is no ${from}. The versions are ${this.versions.map((v) => v.id).join(', ') || 'not made yet'}.`];
          const [next, app] = [change(base, changes), changeLines(base.app, lines)];
          const problems = [next, app].flatMap((r) => (Array.isArray(r) ? r : []));
          return problems.length ? problems : this.show(say, app as App, [next as Mockup], from, signal);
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
  private async show(say: string, app: App, mockups: Mockup[], from: string | undefined, signal: AbortSignal): Promise<string[]> {
    if (this.made.length) return ['This round has already shown something.'];
    const which = (m: Mockup) => (mockups.length > 1 ? `${m.name}: ` : '');
    const wrong = mockups.flatMap((m) => mistakes(m).map((p) => which(m) + p));
    if (wrong.length) return wrong;
    const drawn: Awaited<ReturnType<typeof drawScreens>>[] = [];
    // One browser at a time, because the computer may be doing other work.
    for (const m of mockups) drawn.push(await drawScreens(m.screens, await dressed(m, this.dress), signal));
    const problems = drawn.flatMap((d, i) => d.problems.map((p) => which(mockups[i]!) + p));
    if (problems.length) return problems;
    this.made = mockups.map((m, i) => ({ ...m, id: `v${this.versions.length + i + 1}`, ...(from ? { from } : {}), app, pictures: drawn[i]!.pictures }));
    this.words = say;
    return [];
  }

  private tool<S extends z.ZodObject>(name: string, description: string, shape: S, run: (input: z.infer<S>, signal: AbortSignal) => Promise<string[]>): AgentTool {
    return {
      name, label: name, description, parameters: z.toJSONSchema(shape),
      execute: async (_id, input, signal = new AbortController().signal) => {
        const answer = (problems: string[]) => ({ isError: true, details: undefined, content: [{ type: 'text' as const, text: problems.slice(0, 20).join('\n').slice(0, 4000) }] });
        const read = shape.safeParse(input);
        if (!read.success) return answer([z.prettifyError(read.error)]);
        let problems: string[];
        try {
          problems = await run(read.data, signal);
        } catch {
          return answer(['It could not be drawn. Try once more.']);
        }
        if (problems.length) return answer(problems);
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
