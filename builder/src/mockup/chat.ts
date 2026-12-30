import { Agent, type AgentTool } from '@earendil-works/pi-agent-core';
import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import { drawScreens } from '../browser/pictures.ts';
import { CATALOG } from '../app/catalog.ts';
import { fit, shortened } from './fit.ts';
import { Glimpse, type Eyes, type Now } from './glimpse.ts';
import { cameFrom, differences, onTheWay } from './history.ts';
import { house, type Limits } from './house.ts';
import { denials, promises } from './promises.ts';
import { COPY, inWords, request, soFar } from './prompt.ts';
import {
  opened,
  packed,
  unpacked,
  type Built,
  type Checkpoint,
  type Looked,
  type Saved,
  type Submit,
  type Talk,
  type Waiting,
} from './saved.ts';
import { compact } from './tidy.ts';
import { BACK, CLAIM, CODE, HICCUP, listed, QUESTION, theirs } from './words.ts';
import { Budget } from '../ai/budget.ts';
import { bare } from '../app/text.ts';
import { COLORS, dressed, isLook, lookOf, THEMES } from './looks.ts';
import { change } from './change.ts';
import { begun, named } from './picked.ts';
import { readyToDraw, type Sketch } from './sketches.ts';
import { changeLines, guessed, LONGEST_GUESS, makeshift, MOST_GUESSES, numbered } from './lines.ts';
import { mistakes } from './mistakes.ts';
import {
  apart,
  approved,
  copy,
  directionOf,
  rescued,
  tidied,
  type App,
  type Approved,
  type Direction,
  type Mockup,
  type Version,
} from './mockup.ts';
import {
  ABOUT,
  askShape,
  buildShape,
  changeShape,
  directionsShape,
  drawingShape,
  offerShape,
  showShape,
  type About,
  type Brief,
  type Question,
} from './shapes.ts';

import { findTool } from './search.ts';
import type { FindSimilar, Similar } from '../playground/playground.ts';

/** For everything before Submit. The full build has its own limits. */
export const MOCKUP_LIMITS = {
  costUsd: 2,
  requests: 120,
  requestsInRound: 6,
  roundMs: 4 * 60_000,
  changesUntilCopy: 8,
  questionsFirst: 3,
  similarMs: 3_000,
};

/** The reason for a stop that the person didn't ask for: the computer is shutting down. What they said is then kept. */
export const CLOSING = 'closing';

export interface Said {
  text: string;
  /** Already cleaned. */
  photos?: Uint8Array[];
  /** What the caller calls these photos, so that `photoNames` can say which still count. */
  photoNames?: string[];
  /** What they were looking at, by the names the AI gave. */
  on?: { screen: string; part?: string };
  /** They have the finished app in front of them, not a draft. */
  usingApp?: boolean;
  /** They pressed the button that says they are ready. The answer is then always the check before the build. */
  ready?: boolean;
  /** They pressed "Start fresh", and want none of the apps that were offered. */
  fresh?: boolean;
}

/** An app of the Playground, and how it compares with what they asked for. */
export interface Offered {
  app: Similar;
  same: string;
  different: string;
}

export interface Round {
  /**
   * `shown`: there are new versions. `asked`: a question to answer. `directions`: ideas to choose from. `similar`: apps that
   * exist already. `ready`: the designer
   * knows enough, and the person may start the build. `said`: only words. The others changed nothing.
   */
  outcome: 'shown' | 'asked' | 'directions' | 'similar' | 'ready' | 'said' | 'limit' | 'stopped' | 'failed';
  text: string;
  versions: Version[];
  ask?: Question;
  directions?: Direction[];
  similar?: Offered[];
  /** One picture for each direction. */
  pictures?: Buffer[];
  /** With new versions: what they may want to try next. */
  ideas?: string[];
  /** What will be different in the finished app, when there is one already. */
  changes?: string[];
  costUsd: number;
}

const PHOTO = 'image/jpeg';

type Drawn = Awaited<ReturnType<typeof drawScreens>>;
/** How a round ends. */
export type End = Pick<Round, 'outcome' | 'text'> & Partial<Round>;

type Messages = Agent['state']['messages'];
/** What a round goes back to when it comes to nothing. */
interface Before {
  spentUsd: number;
  messages: Messages;
  facts: Brief;
  looked: Looked | undefined;
  at: string | undefined;
}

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
  /** Every draft they agreed to since the last build, with its lines as they were then. The version may get other ones while the app is being built. */
  private submits: Submit[] = [];
  private talk: Talk[] = [];
  /** The versions that the conversation ends with, so the model still knows them well. */
  private known: string[] = [];
  private since = 0;
  private readonly ai: Ai;
  private readonly agent: Agent;
  private readonly budget: Budget;
  private readonly mostUsd: number;
  private readonly drawing: typeof drawScreens;
  private readonly similar?: FindSimilar;
  private readonly similarMs: number;
  private readonly log: (message: string) => void;
  private looked?: Looked;
  /** The ideas they can choose from, until there is a draft. */
  private offered: Direction[] = [];
  /** What was said in rounds that failed. It is sent again, so nobody has to repeat it. */
  private waiting: Waiting[] = [];
  private busy = false;
  /** The question that is open. */
  private asked?: string;
  private limits?: Limits;
  /** Their newest words, which answer the open question. */
  private answer = '';
  /** All the words of this round, with those of rounds that failed. */
  private heard = '';
  // The rest belongs to the round that is running.
  private made: Version[] = [];
  /** A draft that nobody has seen whole yet, because something in it looks broken. The model mends only that part. */
  private broken?: Version;
  /** The idea they named, while it is kept in `broken` just as it was offered. */
  private picked?: Version | undefined;
  /** What the app will do, as the AI wrote it for a build, while something in it is still wrong. */
  private planned?: App;
  /** The ideas that were sent, so that only the wrong ones have to come again. */
  private sketches: Sketch[] = [];
  /** What was wrong with the last answer. */
  private wrong: string[] = [];
  private checkpoint?: Checkpoint;
  /** The last answer broke off, and what was whole of it is kept. */
  private cutOff = false;
  private end?: End;
  /** Good enough to show if nothing better comes. */
  private spare?: { end: End; made: Version[] };
  /** What was sent back already, so the same answer isn't paid for again and again. */
  private readonly refused = new Set<string>();
  /** Doubts that the AI has heard. If it stands by its answer, it is taken. */
  private readonly doubted = new Set<string>();
  private stuck = false;
  private cuts = 0;
  /** The browser didn't work, which the AI can't mend. */
  private undrawn = false;
  /** Goes to the AI with the result. */
  private note = '';
  private requests = 0;
  /** Shows the answer while it is being written, when somebody wants to see it. */
  private glimpse?: Glimpse | undefined;
  private ready = false;

  /**
   * `similar` looks for apps that exist already. Without it, nothing is looked for. `log` hears why a search failed, and
   * never what was searched for. `draw` replaces the browser in tests.
   */
  constructor({
    ai,
    model,
    instructions,
    limitUsd = MOCKUP_LIMITS.costUsd,
    saved,
    draw = drawScreens,
    similar,
    similarMs = MOCKUP_LIMITS.similarMs,
    log = () => {},
  }: {
    ai: Ai;
    model: string;
    instructions: string;
    limitUsd?: number;
    saved?: string;
    draw?: typeof drawScreens;
    similar?: FindSimilar;
    similarMs?: number;
    log?: (message: string) => void;
  }) {
    if (similar) this.similar = similar;
    [this.similarMs, this.log] = [similarMs, log];
    this.drawing = draw;
    const old = saved === undefined ? undefined : opened(saved);
    this.ai = ai;
    this.budget = new Budget(limitUsd, MOCKUP_LIMITS.requests);
    this.mostUsd = limitUsd;
    if (old) {
      this.budget.spentUsd = old.spentUsd;
      this.versions = unpacked.versions(old.versions);
      this.looking = (this.versions.find((v) => v.id === old.current) ?? this.versions.at(-1))?.id;
      this.submits = unpacked.submits(old);
      [this.facts, this.questions, this.built, this.asked] = [old.brief, old.questions, old.built, old.asked];
      [this.talk, this.known, this.since, this.offered] = [old.talk, old.known, old.changes, old.offered ?? []];
      if (old.looked) this.looked = old.looked;
      if (old.checkpoint) this.checkpoint = old.checkpoint;
      this.waiting = unpacked.waiting(old.waiting);
    }
    this.agent = new Agent({
      // Saved messages begin with the instructions they were made with. Those must stay, or the cache is lost.
      initialState: {
        systemPrompt: instructions,
        model: ai.model(old?.model ?? model),
        thinkingLevel: 'low',
        tools: this.tools(),
        ...(old ? { messages: old.messages } : {}),
      },
      streamFn: ai.sender(this.budget),
      toolExecution: 'sequential',
      identity: { attribution: null },
      finishTurn: ({ message }) => {
        this.requests++;
        // An answer that is cut off has cost the most an answer can. A second one won't fit either.
        if (message.role === 'assistant' && message.stopReason === 'length') this.cuts++;
        if (message.role === 'assistant' && ['length', 'error', 'aborted'].includes(message.stopReason)) {
          for (const c of message.content)
            if (c.type === 'toolCall' && this.rescue(c.name, c.arguments, true)) this.cutOff = true;
          if (this.cutOff) return { action: 'end' };
        }
        return this.end || this.stuck || this.cuts > 1 || this.requests >= MOCKUP_LIMITS.requestsInRound
          ? { action: 'end' }
          : undefined;
      },
    });
    ai.watch(this.agent);
    this.agent.subscribe((event) => {
      if (
        !this.glimpse ||
        event.type !== 'message_update' ||
        event.message.role !== 'assistant' ||
        (event.assistantMessageEvent.type !== 'toolcall_delta' && event.assistantMessageEvent.type !== 'toolcall_end')
      )
        return;
      const { type, contentIndex } = event.assistantMessageEvent;
      const call = event.message.content[contentIndex];
      if (call?.type !== 'toolCall' || !call.arguments || typeof call.arguments !== 'object') return;
      // A glimpse of an answer that is still being written can hold anything. It must never end the round.
      try {
        this.glimpse.look(call.name, call.arguments, type === 'toolcall_end', this.now());
      } catch {
        /* The whole answer is checked when it is there. */
      }
    });
  }

  get spentUsd() {
    return this.budget.spentUsd;
  }

  /** Lets the conversation spend at most this much more, and never more than its own limit. */
  allow(usd: number) {
    this.budget.limitUsd = Math.min(this.mostUsd, this.budget.spentUsd + Math.max(usd, 0));
  }
  get model() {
    return `${this.agent.state.model.provider}/${this.agent.state.model.id}`;
  }
  get current(): Version | undefined {
    return this.versions.find((v) => v.id === this.looking);
  }

  /** What the designer knows so far. */
  get brief(): Brief {
    return this.facts;
  }
  get missing(): About[] {
    return (Object.keys(ABOUT) as About[]).filter((a) => !this.facts[a]);
  }

  /**
   * What the person asked for, in order, on the way to the version in front. What was said about a draft they left is
   * not in it. After a build, it holds what came after it, and before that what they once said no to.
   */
  get said(): string[] {
    const from = this.built?.said ?? 0,
      before = [...new Set(this.wishes(0, from).flatMap((t) => denials(t.text)))];
    return [
      ...(before.length
        ? [`Said before the app was built. It still holds, unless something below says otherwise: ${before.join(' ')}`]
        : []),
      ...this.wishes(from).map((t) => (t.to ? `After the question “${t.to}”: ${t.text}` : t.text)),
    ];
  }

  /** The photos that belong to these words, by the names the caller gave. */
  get photoNames(): string[] {
    return this.wishes(this.built?.said ?? 0).flatMap((t) => t.photos ?? []);
  }

  /** Everything that is not certain. The person sees this list before they agree, and the build gets the same one. */
  get guesses(): string[] {
    return this.current?.app ? guessed(this.current.app, this.facts) : [];
  }

  /** What will be different in the real app, worked out here, for when the designer can't be asked. */
  get changes(): string[] {
    return this.built && this.current
      ? differences(
          this.built,
          this.versions,
          this.current.app ?? makeshift(this.current, this.facts),
          this.wishes(this.built.said).map((t) => shortened(t.text, 200)),
        )
      : [];
  }

  /** What the person said on the way to the version in front, from one place in the talk to another. */
  private wishes(start: number, end?: number): Talk[] {
    const counts = onTheWay(this.versions, this.talk, this.current);
    return this.talk.slice(start, end).filter((t) => t.who === 'person' && !t.ready && !t.left && counts(t));
  }

  /** Puts another look on a version. No AI is needed. */
  wear(id: string, look: { theme: string; color: string }) {
    this.free();
    if (!isLook(look))
      throw new Error(
        `There is no such look. Themes: ${Object.keys(THEMES).join(', ')}. Colors: ${Object.keys(COLORS).join(', ')}.`,
      );
    const version = this.versions.find((v) => v.id === id);
    if (!version) throw new Error(`There is no ${id}.`);
    version.look = { theme: look.theme, color: look.color };
    version.repainted = true;
  }

  /** The real app was made from this version. What was said while it was being built counts for the next one. */
  delivered(number: number, from: string) {
    const submit = this.submits.findLast((s) => s.from === from),
      app = submit?.app ?? this.versions.find((v) => v.id === from)?.app;
    this.built = { number, from, said: submit?.said ?? this.talk.length, ...(app ? { app } : {}) };
    this.submits = [];
  }

  /** What was said so far led to something that may not be made. The next build must not ask for it again. */
  leave() {
    for (const t of this.talk) if (t.who === 'person') t.left = true;
    this.submits = [];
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
    // What was learned about a draft they left is not known about this one.
    if (version.notes) this.facts = version.notes;
    return version;
  }

  /** One round: the person says something, and the designer answers with one thing. */
  async say(said: Said, { signal, ...eyes }: { signal?: AbortSignal } & Eyes = {}): Promise<Round> {
    this.free();
    this.busy = true;
    const { photos = [], photoNames = [] } = said;
    const before: Before = {
      spentUsd: this.budget.spentUsd,
      messages: this.agent.state.messages.slice(),
      facts: this.facts,
      looked: this.looked,
      at: this.looking,
    };
    const newest = {
      text: said.text,
      photos: photos.map((p) => Buffer.from(p)),
      ...(photoNames.length ? { names: photoNames } : {}),
    };
    const all: Waiting[] = [...this.waiting, newest];
    const goesOn = this.begin(said, all, eyes);
    const again = this.needsCopy(),
      sentAt = Date.now();
    const time = AbortSignal.timeout(MOCKUP_LIMITS.roundMs),
      stop = signal ? AbortSignal.any([signal, time]) : time;
    const abort = () => this.agent.abort();
    stop.addEventListener('abort', abort, { once: true });
    try {
      this.limits ??= (await house()).limits;
      if (!stop.aborted)
        await this.agent.prompt({
          role: 'user',
          timestamp: sentAt,
          content: this.message(said, all, before.messages, again, goesOn),
        });
      const nudge = stop.aborted ? undefined : this.nudge();
      if (nudge)
        await this.agent.prompt({ role: 'user', timestamp: Date.now(), content: [{ type: 'text', text: nudge }] });
      const costUsd = () => this.budget.spentUsd - before.spentUsd;
      let end = this.end ?? (stop.aborted ? undefined : this.inWordsOnly());
      const spare = !end && !signal?.aborted ? (this.spare as { end: End; made: Version[] } | undefined) : undefined;
      if (spare) [end, this.made] = [spare.end, spare.made];
      if (end) {
        if (again) [this.known, this.since] = [[this.looking!], 0];
        this.settle(end, said.text);
        // The end of this round is a failed try. Without it, the AI needs to be told what is shown.
        if (spare) this.forgetSince(sentAt);
        this.remember(end, all, before.at, said.fresh ?? false);
        return { ...end, versions: this.made, costUsd: costUsd() };
      }
      const outcome = signal?.aborted
        ? 'stopped'
        : this.budget.refused || time.aborted || (this.requests >= MOCKUP_LIMITS.requestsInRound && !this.stuck)
          ? 'limit'
          : 'failed';
      this.undo(before, all, outcome === 'stopped' && signal?.reason !== CLOSING);
      return { outcome, text: this.sorry(outcome), versions: [], costUsd: costUsd() };
    } finally {
      stop.removeEventListener('abort', abort);
      this.busy = false;
      this.glimpse = undefined;
    }
  }

  /** Clears what belonged to the round before. True when this one goes on from what a failed round had made. */
  private begin({ text, ready = false }: Said, all: Waiting[], eyes: Eyes): boolean {
    // Only when what they said is sent again. After a cancel, or once something was shown, nothing is left over.
    const left = this.waiting.length ? this.checkpoint : undefined;
    [this.broken, this.planned, this.sketches, this.wrong] = [
      left?.drawing,
      left?.plan,
      (left?.ideas ?? []).map((idea) => ({ idea })),
      left?.wrong ?? [],
    ];
    [this.checkpoint, this.cutOff] = [undefined, false];
    if (left) this.facts = { ...this.facts, ...left.facts };
    this.answer = text;
    this.heard = all.map((s) => s.text).join('\n');
    const idea = this.broken || this.versions.length ? undefined : named(this.offered, this.heard);
    if (idea) this.keep(begun(idea));
    this.picked = idea && this.broken;
    // A first drawing decides the idea, so it gets more thought. Everything after that must be quick.
    this.agent.state.thinkingLevel = this.versions.length || left || idea ? 'low' : 'medium';
    [this.made, this.end, this.spare, this.ready] = [[], undefined, undefined, ready && !!this.current];
    [this.requests, this.cuts, this.stuck, this.undrawn, this.budget.refused] = [0, 0, false, false, false];
    this.refused.clear();
    this.doubted.clear();
    this.glimpse = eyes.onSay || eyes.onShow || eyes.onOffer ? new Glimpse(eyes) : undefined;
    return !!left;
  }

  /** What the model gets for this round. With `again` it is a clean copy of everything, in place of the messages so far. */
  private message(
    { on, usingApp, fresh = false }: Said,
    all: Waiting[],
    before: Messages,
    again: boolean,
    goesOn: boolean,
  ) {
    const kept = again
      ? before.flatMap((m) =>
          m.role === 'user' && Array.isArray(m.content)
            ? m.content.filter((c) => c.type === 'image' && c.mimeType === PHOTO)
            : [],
        )
      : [];
    // The first message holds our instructions.
    if (again) this.agent.state.messages = before.filter((m) => m.role === 'system').slice(0, 1);
    const seen = this.inFront(on?.screen, again),
      { talk, versions, facts, current } = this;
    const soFarText = again
      ? `${soFar({ talk, versions, facts, current: current!, counts: onTheWay(versions, talk, current) })}\n\n`
      : '';
    const text = request({
      said: all.map((s) => s.text),
      on,
      usingApp,
      seen: !!seen,
      fresh,
      now: current,
      built: this.built,
      ready: this.ready,
      planned: this.planned,
      broken: this.picked ? undefined : this.broken,
      picked: this.picked,
      wrong: this.wrong,
      leftOver: goesOn ? this.leftOver() : undefined,
      unsearched: this.unsearched,
      missing: this.missing,
    });
    return [
      ...(kept.length > 2 * COPY.photos ? [...kept.slice(0, COPY.photos), ...kept.slice(-COPY.photos)] : kept),
      ...all
        .flatMap((s) => s.photos)
        .map((p) => ({ type: 'image' as const, data: p.toString('base64'), mimeType: PHOTO })),
      ...(seen ? [{ type: 'image' as const, data: seen.toString('base64'), mimeType: 'image/png' }] : []),
      { type: 'text' as const, text: soFarText + text },
    ];
  }

  /** How a round ends in which the model only said something. Nothing when that can't be its answer. */
  private inWordsOnly(): End | undefined {
    const words = this.words();
    if (!words || CODE.test(words) || this.unfit(words) || this.stuck) return undefined;
    if (!this.ready) return { outcome: 'said', text: words };
    // They pressed the button because nothing is open for them. Words alone must not leave them without the next one.
    this.current!.app ??= makeshift(this.current!, this.facts);
    return { outcome: 'ready', text: shortened(words, 400), ...(this.built ? { changes: this.changes } : {}) };
  }

  /** The round has a result, so what it made is there for good. `heard` is what the person said last. */
  private settle(end: End, heard: string) {
    this.broken = this.picked = this.planned = undefined;
    this.sketches = [];
    if (end.directions || this.made.length) this.offered = end.directions ?? [];
    this.waiting = [];
    if (this.made.length) {
      for (const v of this.made) v.notes = this.facts;
      this.versions.push(...this.made);
      this.known = this.made.map((v) => v.id);
      this.since = this.made.some((v) => v.from) ? this.since + 1 : 0;
      // With several to choose from, the person picks. Until then, "it" means the first.
      this.looking = this.made[0]!.id;
    } else if (this.current) this.current.notes = this.facts;
    // An answer to their own question is not one of ours.
    else if (end.ask || (end.outcome === 'said' && (QUESTION.test(end.text) || !QUESTION.test(heard))))
      this.questions++;
  }

  private forgetSince(sentAt: number) {
    const at = this.agent.state.messages.findIndex((m) => m.role === 'user' && m.timestamp === sentAt);
    if (at >= 0) this.agent.state.messages = this.agent.state.messages.slice(0, at + 1);
    this.known = [];
  }

  /** Adds the round to the talk. `at` is the version that was in front when they said it. */
  private remember(end: End, all: Waiting[], at: string | undefined, fresh: boolean) {
    const to = this.talk.at(-1)?.who === 'you' ? this.asked : undefined;
    const made = this.made.map((v) => v.id);
    this.talk.push(
      ...all.map(({ text, names }, i) => ({
        who: 'person' as const,
        text,
        ...(to && !i ? { to } : {}),
        ...(at ? { at } : {}),
        ...(names ? { photos: names } : {}),
        ...(made.length ? { made } : {}),
        ...(this.ready || fresh ? { ready: true } : {}),
      })),
      { who: 'you', text: inWords(end) },
    );
    this.asked = end.ask?.question;
  }

  /** The round came to nothing, so everything is as it was before it. What can still be used is kept for the next one. */
  private undo(before: Before, all: Waiting[], cancelled: boolean) {
    // Nothing was made of it, and it is still among the ideas.
    if (this.broken === this.picked) this.broken = undefined;
    if (!cancelled && (this.broken || this.planned || this.sketches.length)) {
      const { sharp: _, parts: __, seen: ___, ...drawing } = this.broken ?? ({} as Version);
      this.checkpoint = {
        ...(this.broken ? { drawing: { ...drawing, pictures: [] } } : {}),
        ...(this.planned ? { plan: this.planned } : {}),
        ...(this.sketches.length ? { ideas: this.sketches.map((s) => s.idea) } : {}),
        wrong: this.wrong,
        facts: this.facts,
      };
    }
    this.facts = before.facts;
    // The person can always build, so the list for it can't be missing.
    if (this.ready) this.current!.app ??= makeshift(this.current!, before.facts);
    // What it found goes with the messages, so it is found again. A search that failed is not tried again.
    if (!this.looked?.failed) this.looked = before.looked;
    // Only the unfinished end is dropped. What was sent in finished rounds never changes.
    this.agent.state.messages = before.messages;
    // Whoever cancels doesn't want it any more. After a failure or a limit, nobody should have to say it again.
    this.waiting = cancelled ? [] : all;
  }

  /** The person agrees to the version they are looking at. Nothing is built before this. */
  async submit(): Promise<Approved> {
    this.free();
    const now = this.current;
    if (!now) throw new Error('There is no mockup to submit yet.');
    // Saved before we kept what can be seen of it.
    now.seen ??= (await this.draw(now, AbortSignal.timeout(MOCKUP_LIMITS.roundMs))).seen;
    if (now.seen.length !== now.screens.length)
      throw new Error("This draft holds something that can't be seen or drawn. Change it first.");
    now.app ??= makeshift(now, this.facts);
    this.submits = [
      ...this.submits.filter((s) => s.from !== now.id),
      { from: now.id, said: this.talk.length, app: now.app },
    ];
    return approved(this.current, this.facts);
  }

  /** Holds the person's words and photos, so it belongs in a private folder. It never holds a key. */
  save(): string {
    this.free();
    return JSON.stringify({
      format: 4,
      model: this.model,
      messages: this.agent.state.messages,
      ...(this.looking ? { current: this.looking } : {}),
      ...(this.built ? { built: this.built } : {}),
      ...(this.asked ? { asked: this.asked } : {}),
      ...(this.submits.length ? { submits: this.submits } : {}),
      brief: this.facts,
      questions: this.questions,
      talk: this.talk,
      known: this.known,
      ...(this.looked ? { looked: this.looked } : {}),
      ...(this.offered.length ? { offered: this.offered } : {}),
      changes: this.since,
      spentUsd: this.spentUsd,
      versions: packed.versions(this.versions),
      ...(this.checkpoint ? { checkpoint: this.checkpoint } : {}),
      waiting: packed.waiting(this.waiting),
    } satisfies Saved);
  }

  /** What a glimpse of an answer has to know. */
  private now(): Now {
    return {
      hidden: this.unsearched,
      next: this.versions.length + 1,
      ideas: this.sketches.map((s) => s.idea),
      limits: this.limits!,
      base: (from, drawing) => this.base(from, drawing).base,
    };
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
    return !!this.looking && (this.since >= MOCKUP_LIMITS.changesUntilCopy || !this.known.includes(this.looking));
  }

  /** The last answer, if it was only words. */
  private words(): string {
    const last = this.agent.state.messages.at(-1);
    return last?.role === 'assistant' && last.stopReason === 'stop'
      ? last.content
          .flatMap((c) => (c.type === 'text' ? [c.text] : []))
          .join('\n')
          .trim()
      : '';
  }

  /** What to say when an answer can't be used at all. Only once in a round, because each try costs money. */
  private nudge(): string | undefined {
    const last = this.agent.state.messages.at(-1);
    if (
      this.end ||
      this.stuck ||
      this.cuts > 1 ||
      this.budget.refused ||
      this.requests >= MOCKUP_LIMITS.requestsInRound
    )
      return undefined;
    // After an error of the service, the next round goes on from there.
    if (this.cutOff && this.cuts) {
      this.cutOff = false;
      return `Your answer was cut off, because it was too long. ${this.leftOver()}`;
    }
    if (last?.role !== 'assistant') return undefined;
    if (last.stopReason === 'length')
      return 'Your answer was cut off, because it was too long. Answer again, much shorter, with one tool.';
    if (last.stopReason !== 'stop') return undefined;
    const words = this.words();
    if (!words) return 'Your answer was empty. Answer them now, with a tool or in one or two sentences.';
    const unfit = this.unfit(words);
    if (unfit) return unfit;
    if (this.ready) return "They can't go on from words alone. Call propose_build now.";
    return CODE.test(words)
      ? 'They would see this as code. To show something, use the tool for it. Otherwise answer in one or two plain sentences.'
      : undefined;
  }

  /** Words that must not reach the person as they are, and what to do instead. */
  private unfit(words: string): string | undefined {
    if (this.ready) return undefined;
    if (
      !this.versions.length &&
      this.questions >= MOCKUP_LIMITS.questionsFirst &&
      (QUESTION.test(words) || !QUESTION.test(this.heard))
    )
      return `You have asked ${this.questions} questions. Show a mockup now.`;
    // When they asked something, "it is on the second screen now" can be the answer, so that is only doubted.
    if (CLAIM.test(words) && (!QUESTION.test(this.heard) || this.doubt('claim')))
      return 'You sent no drawing, so nothing has changed for them. Send it now with a tool. If nothing should change, say so plainly and why.';
    return undefined;
  }

  /** What a change starts from. That is the draft in front, unless they asked for another one. */
  private base(from: unknown, drawing: z.infer<typeof drawingShape>): { base?: Version; older?: boolean } {
    const named = this.draft(from),
      now = this.current;
    if (!named || !now || named === this.broken || cameFrom(this.versions, now.id).indexOf(named.id) < 1)
      return named ? { base: named } : {};
    const said = this.heard.toLowerCase(),
      called = named.name !== now.name && said.includes(named.name.toLowerCase());
    // It fits the newer draft as well, so an old number was only a slip.
    if (!called && !BACK.test(said) && !Array.isArray(change(now, { ...drawing, description: now.description })))
      return { base: now };
    return { base: named, older: !called };
  }

  /** Keeps what is whole in an answer that can't be used as it is. True if there was something. */
  private rescue(tool: string, args: unknown, cut = false): boolean {
    const input = args as Record<string, unknown> | undefined;
    if (!input || typeof input !== 'object' || this.end) return false;
    const last = Object.keys(input).at(-1);
    if (tool === 'show_mockups' && Array.isArray(input.mockups)) {
      const drawing = rescued(input.mockups[0], cut && last === 'mockups' && input.mockups.length === 1);
      if (!drawing) return false;
      this.keep(drawing);
      return true;
    }
    if (tool === 'offer_directions' && Array.isArray(input.directions)) {
      const all = cut && last === 'directions' ? input.directions.slice(0, -1) : input.directions;
      const good = all.flatMap((d) => {
        const read = directionsShape.shape.directions.element.safeParse(d);
        return read.success ? [directionOf(read.data)] : [];
      });
      this.sketch(good);
      return good.length > 0;
    }
    if (tool === 'propose_build' && !cut) {
      // What the app uses is the part with the strictest form, and can be sent alone.
      const read = buildShape.shape.app.unwrap().safeParse({ ...(input.app as object | undefined), uses: undefined });
      if (read.success) this.planned = numbered(read.data);
      return read.success;
    }
    return false;
  }

  /** Keeps a drawing that nobody has seen, under the number it will have. */
  private keep(drawing: Mockup, more: Partial<Version> = {}) {
    this.broken = {
      ...drawing,
      screens: apart(
        drawing.screens,
        (s) => s.id,
        (s, id) => ({ ...s, id }),
        '-',
      ),
      id: `v${this.versions.length + 1}`,
      ...(more.from ? {} : this.looking ? { after: this.looking } : {}),
      pictures: [],
      ...more,
    };
  }

  /** Adds ideas to those that are kept. A name that is there already replaces that one. */
  private sketch(ideas: Direction[]) {
    const fresh = new Set(ideas.map((d) => d.name.toLowerCase()));
    this.sketches = [
      ...this.sketches.filter((s) => !fresh.has(s.idea.name.toLowerCase())),
      ...ideas.map((idea) => ({ idea })),
    ];
  }

  /** What is kept, and how to go on from it. */
  private leftOver(): string {
    return [
      this.broken &&
        `They don't see your drawing yet. What was whole of it is kept as ${this.broken.id}, with the screens ${listed(this.broken.screens.map((s) => s.id))}. Don't write it again: call change_mockup with from "${this.broken.id}" and only what is wrong or missing.`,
      this.planned &&
        "The list of the app is kept. Don't write it again: call propose_build with only the `lines`, `uses` or `learned` that must be different.",
      !this.broken &&
        this.sketches.length > 0 &&
        `These ideas are kept: ${listed(this.sketches.map((s) => s.idea.name))}. Call offer_directions with only the others, or with an empty list when these are enough.`,
    ]
      .filter(Boolean)
      .join(' ');
  }

  /** A version, or the one that is being mended. */
  private draft(id: unknown): Version | undefined {
    return this.broken?.id === id ? this.broken : this.versions.find((v) => v.id === id);
  }

  /** Fixed words, because a service's own message can hold anything. */
  private sorry(outcome: Round['outcome']): string {
    if (outcome === 'stopped') return 'Stopped. Nothing changed.';
    if (outcome === 'failed' && this.undrawn)
      return 'The drawing could not be made on the computer that builds your apps. Nothing changed. You can try again.';
    if (outcome === 'failed') return 'The AI service did not answer as it should. Nothing changed. You can try again.';
    return this.budget.refused
      ? `The spending limit for mockups was reached.${this.current ? ' You can still build what is there.' : ''}`
      : 'This took too long, so I stopped. Nothing changed. You can try again.';
  }

  private tools(): AgentTool[] {
    return [
      ...(this.similar ? this.searching(this.similar) : []),
      this.tool(
        'ask',
        'Asks one question that the person can answer with a tap. The round ends here.',
        askShape,
        async (ask) => {
          if (!this.versions.length && this.questions >= MOCKUP_LIMITS.questionsFirst)
            return [`You have asked ${this.questions} questions. Show a mockup now.`];
          const same = (question = '') => bare(question) === bare(ask.question);
          const asked = same(this.asked) ? this.answer : this.talk.findLast((t) => same(t.to))?.text;
          if (asked !== undefined && this.doubt('asked'))
            return [
              `You asked this already, and then they said: "${theirs(asked)}". Go on with that. Ask it again only if they didn't answer it.`,
            ];
          // Something the phone can't do must not be a choice.
          const labels = ask.options.map((o) => bare(o.label));
          const options = ask.options.filter(
            (o, i) => labels.indexOf(labels[i]!) === i && !promises([o.label, o.detail], ANY).length,
          );
          if (options.length < 2 && this.doubt('options'))
            return [
              'They need at least two different answers to choose from, and an app here must be able to do each of them.',
              ...promises(ask.options.flatMap((o) => [o.label, o.detail])),
            ];
          this.end = {
            outcome: 'asked',
            text: '',
            ask: { ...ask, options: options.length < 2 ? ask.options : options },
          };
          return [];
        },
      ),
      this.tool(
        'offer_directions',
        'Shows two to four small pictures of different ideas for the app, each with a design of its own, so that the person can pick one with a tap. The round ends here.',
        directionsShape,
        async ({ say, directions }, signal) => {
          // They get other ideas now.
          if (this.broken === this.picked) this.broken = undefined;
          this.sketch(
            apart(
              directions.map(directionOf),
              (d) => d.name,
              (d, name) => ({ ...d, name }),
              ' ',
            ),
          );
          if (this.unsearched) return [SEARCH_FIRST, this.leftOver()];
          return this.choose(say, signal);
        },
      ),
      this.tool(
        'show_mockups',
        'Shows a new mockup. The round ends here.',
        showShape,
        async ({ say, mockups, ideas }, signal) => {
          const drawings = apart(
            mockups.map(({ theme, color, ...m }): Mockup => ({ ...m, look: lookOf(theme, color) })),
            (m) => m.name,
            (m, name) => ({ ...m, name }),
            ' ',
          );
          if (!this.unsearched) return this.show({ say, ideas }, drawings, undefined, signal);
          this.keep(drawings[0]!);
          return [SEARCH_FIRST, this.leftOver()];
        },
      ),
      this.tool(
        'change_mockup',
        'Changes one version and shows the result as a new one. Send only what is different. The round ends here.',
        changeShape,
        async ({ say, from, ideas, ...changes }, signal) => {
          if (this.unsearched) return [SEARCH_FIRST, this.leftOver()];
          const { base, older } = this.base(from, changes);
          if (!base)
            return [
              `There is no ${from}. The versions are ${this.versions.map((v) => v.id).join(', ') || 'not made yet'}.`,
            ];
          const now = this.looking;
          if (older && this.doubt('older'))
            return [
              `${from} is older than ${now}, which they are looking at. What changed since then would be lost. Change ${now} instead. Only if they want to go back, send the same again.`,
            ];
          const next = change(base, changes);
          return Array.isArray(next)
            ? next
            : this.show({ say, ideas }, [next], base === this.broken ? base.from : base.id, signal, base);
        },
      ),
      this.tool(
        'propose_build',
        'Says that everything is clear, and gives the person the button that builds the real app, or changes the one that exists. The round ends here.',
        buildShape,
        async ({ say, app: whole, changes = [], lines = [], uses }) => {
          if (!this.current) return ['There is no mockup yet, so nobody knows what would be built. Show one first.'];
          const written = this.current.app?.makeshift ? undefined : this.current.app,
            start = whole ? numbered(whole) : (this.planned ?? written);
          if (!start) return ['Nothing is written down yet of what the app will do. Send all of it in `app`.'];
          // Kept before anything is checked, so that a mistake costs one line and not the whole list.
          this.planned = start;
          const problems = this.propose(say, start, changes, lines, uses);
          return problems.length ? [...problems, this.leftOver()] : [];
        },
      ),
      {
        name: 'read_version',
        label: 'read_version',
        description: 'Gives you everything about one version. The person sees nothing.',
        parameters: z.toJSONSchema(z.strictObject({ version: z.string() })),
        execute: async (_id, input) => {
          const version = this.versions.find((v) => v.id === (input as { version?: unknown }).version);
          return {
            isError: !version,
            details: undefined,
            content: [
              {
                type: 'text',
                text: version
                  ? copy(version)
                  : `There is no such version. There are ${this.versions.map((v) => v.id).join(', ') || 'none yet'}.`,
              },
            ],
          };
        },
      },
    ];
  }

  /** Checks the list that the person will agree to. */
  private propose(
    say: string,
    start: App,
    changes: string[],
    lines: { line: string; text: string }[],
    uses: App['uses'],
  ): string[] {
    const app = changeLines(start, lines, uses);
    if (Array.isArray(app)) return app;
    this.planned = app;
    if (this.missing.length)
      return [
        `You don't know enough yet. Still open: ${this.missing.map((a) => `${a} (${ABOUT[a]})`).join(', ')}. Ask what matters most, or put a sensible guess in \`learned\`.`,
      ];
    const different = differences(this.built, this.versions, app, changes);
    if (this.built && !different.length)
      return ['The real app exists already. List in `changes` what will be different in it.'];
    const wrong = promises(
      [say, ...changes, ...linesOf(app), ...Object.values(this.facts).map((b) => b.text)],
      app.uses,
    );
    if (wrong.length && this.doubt('promise')) return wrong;
    const guesses = app.assumptions.length + Object.values(this.facts).filter((b) => b.guess).length;
    if (guesses > MOST_GUESSES && this.doubt('guesses'))
      return [
        `There are ${guesses} guesses, yours in the notes included. The list they agree to holds ${MOST_GUESSES}. Remove or join the ones that matter least, with \`lines\`: ${app.assumptions.map((a) => a.id).join(', ')}.`,
      ];
    if (guessed(app, this.facts).some((g) => g.length > LONGEST_GUESS))
      return [
        `The guesses don't fit on the list they agree to. Make them shorter, or remove some with \`lines\`: ${app.assumptions.map((a) => a.id).join(', ')}.`,
      ];
    this.current!.app = app;
    this.note = ` The app is described by the lines ${[...app.statements, ...app.assumptions].map((l) => l.id).join(', ')}.`;
    this.end = { outcome: 'ready', text: say, ...(this.built ? { changes: different } : {}) };
    return [];
  }

  /** A new app, and nobody has looked yet whether there is one like it. */
  private get unsearched(): boolean {
    return !!this.similar && !this.looked && !this.versions.length && !this.built;
  }

  /** The two tools that keep someone from paying for an app that exists already. */
  private searching(find: FindSimilar): AgentTool[] {
    return [
      findTool({
        find,
        withinMs: this.similarMs,
        log: this.log,
        doubt: () => this.doubt('wish'),
        done: (looked) => {
          this.looked = looked;
        },
        refuse: () =>
          this.end
            ? 'This round has already ended.'
            : this.unsearched
              ? undefined
              : 'That was done already. Go on with the app they want.',
      }),
      this.tool(
        'offer_existing',
        'Shows the person one or two apps from find_similar that already do what they asked for. They can use one, or start fresh. The round ends here.',
        offerShape,
        async ({ say, apps }) => {
          if (this.looked?.offered)
            return ['Apps were offered already, and only once is allowed. Go on with the app they want.'];
          if (!this.looked || this.versions.length || this.built)
            return ['Apps can only be offered for a new app, after find_similar.'];
          const ids = apps.map((a) => a.id),
            known = new Map(this.looked.found.map((app) => [app.id, app]));
          const unknown = ids.filter((id) => !known.has(id));
          if (unknown.length)
            return [
              `find_similar gave no app with the id ${listed(unknown)}. Offer only what it gave you, or go on with your ideas.`,
            ];
          if (new Set(ids).size < ids.length) return ['The same app is there twice.'];
          this.looked = { ...this.looked, offered: true };
          this.end = {
            outcome: 'similar',
            text: say,
            similar: apps.map(({ id, same, different }) => ({ app: known.get(id)!, same, different })),
          };
          return [];
        },
      ),
    ];
  }

  /** True the first time. An answer that is only doubtful goes back once, and then the AI decides. */
  private doubt(about: string): boolean {
    if (this.doubted.has(about)) return false;
    this.doubted.add(about);
    return true;
  }

  /** Draws, and tries once more when the browser failed. That is cheaper than asking the AI for the same drawing. */
  private async draw(m: Pick<Mockup, 'screens' | 'css' | 'look'>, signal: AbortSignal): Promise<Drawn> {
    const css = await dressed(m, m.look);
    const first = await this.drawing(m.screens, css, signal).catch(() => undefined);
    return (first && !first.problems.some((p) => HICCUP.test(p))) || (signal.aborted && first)
      ? first
      : this.drawing(m.screens, css, signal);
  }

  /** A drawing, with its small flaws and those of the words that go with it. */
  private async judged(m: Pick<Mockup, 'screens' | 'css' | 'look'>, words: string, signal: AbortSignal) {
    const d = await this.draw(m, signal);
    return { d, flaws: [...d.flaws, ...promises([words], ANY)] };
  }

  /** Offers the ideas that can be drawn, as long as there are two to choose from. */
  private async choose(say: string, signal: AbortSignal): Promise<string[]> {
    const wrong = new Map<string, string[]>(),
      offered = this.sketches.slice(0, 4),
      looked = readyToDraw(offered, this.limits!),
      sound: Required<Sketch>[] = [];
    // All at once, because they wait for every one of them.
    await Promise.all(
      looked.map(async ({ sketch, idea, screens, problems }) => {
        if (problems.length || sketch.clean) return;
        const { d, flaws } = await this.judged({ screens, css: idea.css, look: idea.look }, idea.idea, signal);
        problems.push(...d.problems);
        const picture = d.sharp[0] ?? d.pictures[0];
        if (!problems.length && picture) Object.assign(sketch, { idea, picture, clean: !flaws.length });
        problems.push(...flaws);
      }),
    );
    for (const { sketch, idea, problems } of looked) {
      if (sketch.picture) sound.push(sketch as Required<Sketch>);
      if (problems.length) wrong.set(idea.name, problems);
    }
    const clean = sound.filter((s) => s.clean);
    const end = (list: Sketch[]): End => ({
      outcome: 'directions',
      text: say,
      directions: list.map((s) => s.idea),
      pictures: list.map((s) => s.picture!),
    });
    const good = clean.length > 1 ? clean : sound.length > 1 && !this.doubt('ideas') ? sound : undefined;
    // What can't be shown at all is not kept.
    this.sketches = sound;
    if (!good) {
      if (sound.length > 1) this.spare = { end: end(sound), made: [] };
      return [
        ...[...wrong].flatMap(([name, problems]) => problems.map((p) => `${name}: ${p}`)),
        `They need at least two ideas that can be shown. ${sound.length ? `These are kept, so don't send them again: ${listed(sound.map((s) => s.idea.name))}. To mend one of them, send it alone under the same name. ` : ''}Send only what is missing or wrong.`,
      ];
    }
    this.end = end(good);
    this.sketches = [];
    const left = offered.filter((o) => !good.includes(o as Required<Sketch>)).map((o) => o.idea.name);
    if (left.length) this.note = ` These were not shown: ${listed(left)}.`;
    return [];
  }

  /** Returns what is wrong, or nothing when the mockups can be shown. `base` is what a change was made to. */
  private async show(
    { say, ideas = [] }: { say: string; ideas?: string[] | undefined },
    written: Mockup[],
    from: string | undefined,
    signal: AbortSignal,
    base?: Version,
  ): Promise<string[]> {
    const limits = this.limits!,
      drawing = (m: Mockup) => JSON.stringify([m.screens, compact(m.css ?? ''), m.look]);
    // The same drawing twice is one idea.
    const all = written.map((m) =>
      tidied(
        {
          ...m,
          screens: apart(
            m.screens,
            (s) => s.id,
            (s, id) => ({ ...s, id }),
            '-',
          ),
        },
        limits,
      ),
    );
    const mockups = all.filter((m, i) => all.findIndex((o) => drawing(o) === drawing(m)) === i);
    const before = base === this.broken ? undefined : base;
    if (before && drawing(before) === drawing(mockups[0]!) && before.name === mockups[0]!.name)
      return [
        `Nothing in it is different from ${before.id}. Send the change that they asked for, or tell them in words why it stays.`,
      ];
    const more = { ...(from ? { from } : {}), ...(base?.app && !base.app.makeshift ? { app: base.app } : {}) };
    // Kept before it is checked and drawn. Whatever goes wrong from here on, it is never written again.
    this.keep(mockups[0]!, more);
    const id = this.broken!.id;
    const mend = (parts: string) =>
      `They don't see this yet. Your drawing is kept as ${id}. Mend only what is wrong: call change_mockup with from "${id}" and the ${parts} that must be different.`;
    const checked = mockups.map((m) => ({ m, wrong: mistakes({ ...m, limits, ...(before ? { before } : {}) }) })),
      fine = checked.filter((c) => !c.wrong.length);
    if (!fine.length)
      return [
        ...checked[0]!.wrong,
        mend(
          checked[0]!.wrong.some((p) => /\bcss\b|\bobjects of the app's own\b|\bparts are changed\b/i.test(p))
            ? 'parts, or the css as a whole in `wholeCss`,'
            : 'parts',
        ),
      ];
    const drawn = await Promise.all(
      fine.map(async ({ m }) => ({ m, ...(await this.judged(m, m.description, signal)) })),
    );
    const sound = drawn.filter((o) => !o.d.problems.length),
      clean = sound.filter((o) => !o.flaws.length),
      spoken = promises([say], ANY);
    const next = ideas.filter((idea) => !promises([idea], ANY).length);
    const end: End = { outcome: 'shown', text: say, ...(next.length ? { ideas: next } : {}) };
    const versions = (list: typeof drawn) =>
      list.map(
        ({ m, d }, i): Version => ({
          ...this.broken!,
          ...m,
          id: `v${this.versions.length + i + 1}`,
          pictures: d.pictures,
          sharp: d.sharp,
          parts: d.parts,
          seen: d.seen,
        }),
      );
    // They are waiting. A small flaw is worth one more try, and then they judge for themselves.
    const again = this.doubt('drawing');
    if (!sound.length || (again && (!clean.length || spoken.length))) {
      const first = (sound.length ? sound : drawn)[0]!;
      if (sound.length) this.spare = { end, made: versions(sound) };
      this.keep(first.m, more);
      return [...first.d.problems, ...first.flaws, ...spoken, mend('parts or css')];
    }
    const shown = versions(again ? clean : sound),
      left = all.filter((m) => !shown.some((v) => v.name === m.name)).map((m) => m.name);
    if (left.length) this.note = ` These were not shown: ${listed(left)}.`;
    [this.made, this.end] = [shown, end];
    return [];
  }

  private tool<S extends z.ZodObject>(
    name: string,
    description: string,
    shape: S,
    run: (input: z.infer<S>, signal: AbortSignal) => Promise<string[]>,
  ): AgentTool {
    const refuse = (input: unknown) => {
      const key = name + JSON.stringify(input);
      if (this.refused.has(key)) this.stuck = true;
      this.refused.add(key);
    };
    return {
      name,
      label: name,
      description,
      parameters: z.toJSONSchema(shape),
      // Runs before Pi's own check, which would send the whole answer back together with the mistake.
      prepareArguments: (input) => {
        const read = fit(shape, input);
        if ('data' in read) return read.data as never;
        refuse(input);
        const kept = this.rescue(name, read.value);
        this.wrong = [read.problem];
        throw new Error(kept ? `${read.problem}\n${this.leftOver()}` : read.problem);
      },
      execute: async (_id, input, signal = new AbortController().signal) => {
        const answer = (problems: string[]) => {
          refuse(input);
          this.wrong = problems;
          return {
            isError: true,
            details: undefined,
            content: [{ type: 'text' as const, text: problems.slice(0, 20).join('\n').slice(0, 4000) }],
          };
        };
        const read = shape.safeParse(input);
        if (!read.success) return answer([z.prettifyError(read.error)]);
        if (this.end) return answer(['This round has already ended.']);
        if (this.ready && name !== 'propose_build')
          return answer([
            'They are ready, and like the draft as it is. Call propose_build now. Write what is still open into the list as an assumption.',
          ]);
        let problems: string[];
        this.note = '';
        try {
          for (const { about, ...line } of (
            read.data as { learned?: { about: About; text: string; guess?: boolean }[] }
          ).learned ?? []) {
            // What they said themselves is never replaced by a guess.
            if (!line.guess || !this.facts[about] || this.facts[about].guess)
              this.facts = { ...this.facts, [about]: line };
          }
          problems = await run(read.data, signal);
        } catch {
          [this.stuck, this.undrawn] = [true, !signal.aborted];
          return answer(['It could not be drawn.']);
        }
        if (problems.length) return answer(problems);
        if (!this.made.length)
          return {
            details: undefined,
            content: [{ type: 'text', text: `Shown to the person.${this.note} Their answer comes next.` }],
          };
        return {
          details: undefined,
          content: [
            {
              type: 'text',
              text: `Shown to the person as ${this.made.map((v) => `${v.id} ("${v.name}")`).join(', ')}.${this.note} These are the first screens.`,
            },
            ...this.made.map((v) => ({
              type: 'image' as const,
              data: v.pictures[0]!.toString('base64'),
              mimeType: 'image/png',
            })),
          ],
        };
      },
    };
  }
}

/** For words from before anything is agreed: whatever some app could use is no false promise yet. */
const ANY = { blocks: CATALOG.map(({ name }) => ({ name, operations: [] })), addresses: [] };
const SEARCH_FIRST =
  'Nobody has looked yet whether there is an app like this. Call find_similar now, and go on with this only if nothing fits.';
const linesOf = (app: App) => [
  app.summary,
  ...app.statements.map((l) => l.text),
  ...app.assumptions.map((l) => l.text),
];
