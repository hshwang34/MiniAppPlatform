import { Agent, type AgentMessage, type AgentTool } from '@earendil-works/pi-agent-core';
import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import { drawScreens } from '../browser/pictures.ts';
import { Budget } from '../budget.ts';
import { approved, change, changeShape, mistakes, showShape, type App, type Approved, type Mockup, type Version } from './mockup.ts';

/** For everything before Submit. The full build has its own limits. */
export const MOCKUP_LIMITS = { costUsd: 2, requests: 120, requestsInRound: 5, roundMs: 4 * 60_000 };

export interface Said {
  text: string;
  /** Already cleaned. */
  photos?: Uint8Array[];
}

export interface Round {
  /** `shown`: there are new versions. `said`: only words, such as a question. The others changed nothing. */
  outcome: 'shown' | 'said' | 'limit' | 'stopped' | 'failed';
  text: string;
  versions: Version[];
  costUsd: number;
}

interface Saved {
  format: 1;
  model: string;
  messages: AgentMessage[];
  versions: (Omit<Version, 'pictures'> & { pictures: string[] })[];
  current?: string;
  waiting: { text: string; photos: string[] }[];
  spentUsd: number;
}

/**
 * The conversation before anything is built: an idea, a few mockups, and quick changes until the person submits one.
 *
 * Pi runs the loop. A normal round is one request, because the round ends as soon as a mockup can be shown. The
 * person judges how it looks, so the model gets another try only when our own check finds a mistake.
 */
export class MockupChat {
  readonly versions: Version[] = [];
  private looking?: string;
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

  constructor({ ai, model, instructions, limitUsd = MOCKUP_LIMITS.costUsd, saved }: { ai: Ai; model: string; instructions: string; limitUsd?: number; saved?: string }) {
    const old = saved === undefined ? undefined : JSON.parse(saved) as Saved;
    if (old && old.format !== 1) throw new Error('This conversation was saved by another version of the builder.');
    this.ai = ai;
    this.budget = new Budget(limitUsd, MOCKUP_LIMITS.requests);
    if (old) {
      this.budget.spentUsd = old.spentUsd;
      this.versions = old.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => Buffer.from(p, 'base64')) }));
      this.looking = old.current;
      this.waiting = old.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => Buffer.from(p, 'base64')) }));
    }
    this.agent = new Agent({
      // Saved messages begin with the instructions they were made with. Those must stay, or the cache is lost.
      initialState: { systemPrompt: instructions, model: ai.model(old?.model ?? model), thinkingLevel: 'medium', tools: this.tools(), ...(old ? { messages: old.messages } : {}) },
      streamFn: ai.sender(this.budget),
      toolExecution: 'sequential',
      identity: { attribution: null },
      finishTurn: () => (this.made.length || ++this.requests >= MOCKUP_LIMITS.requestsInRound ? { action: 'end' } : undefined),
    });
  }

  get spentUsd() { return this.budget.spentUsd; }
  get model() { return `${this.agent.state.model.provider}/${this.agent.state.model.id}`; }
  get current(): Version | undefined { return this.versions.find((v) => v.id === this.looking); }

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

  async say({ text, photos = [] }: Said, signal?: AbortSignal): Promise<Round> {
    this.free();
    this.busy = true;
    const before = { spent: this.budget.spentUsd, messages: this.agent.state.messages.slice() };
    [this.made, this.words, this.requests] = [[], '', 0];
    const said = [...this.waiting, { text, photos: photos.map((p) => Buffer.from(p)) }];
    const time = AbortSignal.timeout(MOCKUP_LIMITS.roundMs);
    const stop = signal ? AbortSignal.any([signal, time]) : time;
    const abort = () => this.agent.abort();
    stop.addEventListener('abort', abort, { once: true });
    try {
      if (!stop.aborted) {
        await this.agent.prompt({
          role: 'user', timestamp: Date.now(),
          content: [
            ...said.flatMap((s) => s.photos).map((p) => ({ type: 'image' as const, data: p.toString('base64'), mimeType: 'image/jpeg' })),
            { type: 'text', text: this.request(said.map((s) => s.text)) },
          ],
        });
      }
      const last = this.agent.state.messages.at(-1);
      const words = last?.role === 'assistant' && last.stopReason === 'stop' ? last.content.flatMap((c) => (c.type === 'text' ? [c.text] : [])).join('\n').trim() : '';
      const costUsd = () => this.budget.spentUsd - before.spent;
      if (this.made.length) {
        this.versions.push(...this.made);
        // With several to choose from, the person picks. Until then, "it" means the first.
        this.looking = this.made[0]!.id;
      }
      if (this.made.length || (words && !stop.aborted)) {
        this.waiting = [];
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
    }
  }

  /** The person agrees to the version they are looking at. Nothing is built before this. */
  submit(): Approved {
    this.free();
    if (!this.current) throw new Error('There is no mockup to submit yet.');
    return approved(this.current);
  }

  /** Holds the person's words and photos, so it belongs in a private folder. It never holds a key. */
  save(): string {
    this.free();
    return JSON.stringify({
      format: 1, model: this.model, messages: this.agent.state.messages, ...(this.looking ? { current: this.looking } : {}), spentUsd: this.spentUsd,
      versions: this.versions.map((v) => ({ ...v, pictures: v.pictures.map((p) => p.toString('base64')) })),
      waiting: this.waiting.map((w) => ({ text: w.text, photos: w.photos.map((p) => p.toString('base64')) })),
    } satisfies Saved);
  }

  private free() {
    if (this.busy) throw new Error('Wait until the current round ends, or stop it.');
  }

  private request(said: string[]): string {
    const words = said.length > 1 ? `They said, in this order:\n${said.map((s, i) => `${i + 1}. ${s}`).join('\n')}` : `They said:\n${said[0]}`;
    // The model doesn't know the date, and example dates from another year look wrong.
    const today = `Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`;
    return `${today}${this.current ? ` The person is looking at ${this.current.id}, "${this.current.name}".` : ''}\n\n${words}`;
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
          ? Promise.resolve(['Give each mockup its own name.']) : this.show(say, app, mockups, undefined, signal))),
      this.tool('change_mockup', 'Changes one version by replacing exact pieces of text, and shows the result as a new version. The round ends here.', changeShape,
        async ({ say, from, app, ...edits }, signal) => {
          const base = this.versions.find((v) => v.id === from);
          if (!base) return [`There is no ${from}. The versions are ${this.versions.map((v) => v.id).join(', ') || 'not made yet'}.`];
          const next = change(base, edits);
          return Array.isArray(next) ? next : this.show(say, app, [next], from, signal);
        }),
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
    for (const m of mockups) drawn.push(await drawScreens(m.screens, m.css, signal));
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
            { type: 'text', text: `Shown to the person as ${this.made.map((v) => `${v.id} ("${v.name}")`).join(', ')}. These are the first screens.` },
            ...this.made.map((v) => ({ type: 'image' as const, data: v.pictures[0]!.toString('base64'), mimeType: 'image/png' })),
          ],
        };
      },
    };
  }
}
