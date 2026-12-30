import { createHash, randomBytes } from 'node:crypto';
import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { CodingAgent } from '../agent/types.ts';
import { BadPhoto, cleanPhotos, drawScreens, pngSize } from '../browser/pictures.ts';
import { DESIGN, type Agreed } from '../check.ts';
import { readCheckpoint, type Checkpoint } from '../checkpoint.ts';
import { NOTHING_OUTSIDE, usesLines, usesOf } from '../catalog.ts';
import { runSteps } from '../steps.ts';
import { AGAIN, failedPart, LEAVE_PART, SIMPLER } from '../explain.ts';
import { firstScreens, type CheckedApp, type Checker, type Shot } from '../checks.ts';
import { resetsAssistantAccess } from '../compat.ts';
import { designApp } from '../design.ts';
import { shortened } from '../mockup/fit.ts';
import { LISTING, readListing } from '../listing.ts';
import { describeApp, toolLabel, type BasicAction, type Manifest } from '../manifest.ts';
import { dressed } from '../mockup/looks.ts';
import { ABOUT, makeshift, plain, type About as Topic, type Brief, type Direction, type Version as Draft } from '../mockup/mockup.ts';
import type { Designer, Designers } from '../mockup/scripted.ts';
import { wholeSummary, type Plan } from '../plan.ts';
import { LIMITS, runBuilder, usd, usesOfApp, type Report } from '../run.ts';
import { kindOf, refusal, Unchecked, UNCHECKED_WORDS, type Guard } from '../safety/guard.ts';
import { wordsParts } from '../safety/material.ts';
import { collect, hashes, writeSource, type Source } from '../source.ts';
import { newAppId, writeWeb, type Version, type Versions } from '../versions.ts';
import { ApiError, type Accepted, type AskToBuild, type Choice, type Choose, type DraftScreen, type EventBody, type Note, type Picture, type Said, type StopReason, type Step, type StudioEvent } from './contract.ts';
import { emit, type Entry, type Store, type Work } from './store.ts';
import { DESIGN_TRACE, type Traces } from './traces.ts';

export interface StudioOptions {
  store: Store;
  versions: Versions;
  agent: CodingAgent;
  /** Looks at every message, at what is to be built and at the finished app. `null` only for the stand-in, which makes nothing but its own apps. */
  guard: Guard | null;
  model: string;
  instructions: { design: string; build: string };
  /** What a new app starts from. */
  template: Source;
  /** Signs a finished version and returns the package's path. It runs only after the person approved the preview. */
  sign: (version: Version) => Promise<string>;
  /** Leads the conversation that shapes an app before anything is built. Without one, a project starts with a plan and layouts. */
  designers?: Designers;
  /** The most one app may cost, with all its drafts, builds and later changes. Without it, only each build and each conversation has a limit. */
  mostUsd?: number;
  /** `steps` builds in four steps with a separate verifier (brief 017). Without it, one agent makes the whole app. */
  builder?: 'one' | 'steps';
  /** Widgets are made from the app's own drawing, and are no world of their own. */
  ownWidget?: boolean;
  /** A new app begins with a short technical plan and its tests, which are locked before any code is written (D-117). */
  testsFirst?: boolean;
  /** Notes every step of the designer, the builder and the safety check. Without it, nothing of that is kept, because what people write is private. */
  traces?: Traces;
  /** Tests only. */
  checker?: (appId: string, delivered: number | null, agreed?: Agreed, said?: string[]) => Promise<Checker>;
  /** For the person running the service. Never sent to the phone. */
  log?: (message: string) => void;
}

const MAX_WAITING = 10;
/** What the agent sees at once. Older photos were already used. */
const MAX_PHOTOS = 4;
const MAX_PROGRESS = 300;
const LEAVE = 'Leave the app as it is';
/** Offered when a build broke off and what it made is saved. */
const GO_ON: Choice = { id: 'go-on', label: 'Go on' }, START_OVER: Choice = { id: 'start-over', label: 'Start over' };
const HAS_VERSION = 'The version you have now still works.';
/** The person's words and photos, as the designer keeps them. It stays in the project's private folder. */
const CONVERSATION = 'conversation.json';
/** What the designer hears when the person says they are ready. */
const READY = 'I like it. Is everything good to go?';
/** What the designer hears when the person wants none of the apps that exist already. */
const FRESH = 'None of these. I want my own.';
const PROPOSAL: Choice[] = [{ id: 'build', label: 'Build it' }, { id: 'not-yet', label: 'Not yet' }];

/** Leads each project from a request to a signed app, one project at a time. */
export class Studio {
  private readonly options: StudioOptions;
  private readonly store: Store;
  private readonly waiting: string[] = [];
  private readonly doing = new Map<string, { hash: string; answer: Promise<Accepted> }>();
  private photos: Promise<unknown> = Promise.resolve();
  private current?: { id: string; stop: AbortController; done: Promise<void> };
  private closing = false;
  private readonly sessions = new Map<string, Promise<Designer>>();

  constructor(options: StudioOptions) {
    this.options = options;
    this.store = options.store;
  }

  /** How a project starts here: with the design conversation, or with a plan and layouts. */
  get flow(): 'design' | 'plan' {
    return this.options.designers ? 'design' : 'plan';
  }

  /** After a restart: an approved app is still signed, a build that was cut off can be gone on with, and any other work is reported. */
  async resume() {
    for (const { project, work } of this.store.all()) {
      if (!project.running) continue;
      await this.options.traces?.mend(this.store.home(project.id));
      if (work.next === 'sign') this.enqueue(project.id);
      else {
        const { building } = work;
        const saved = building && await readCheckpoint(this.home(project.id, building.run));
        // A build in steps goes on from its own checkpoints when it is started again, so nothing is asked.
        const before = !!building && this.options.builder !== 'steps' && !!await this.tried({ project, work });
        await this.store.change(project.id, (entry) => {
          if (saved && !building?.paid && saved.spentUsd > 0) spend(entry.work, saved.spentUsd);
          if (building && saved) keepTry(entry.work, building.run, saved);
          if (building && (saved?.files || saved?.technical || before)) return askToGoOn(entry, 'The computer stopped before this was finished.');
          if (building && this.options.builder !== 'steps') return askToGoOn(entry, 'The computer stopped before anything was made.', false);
          stop(entry, 'interrupted', 'The computer stopped before this was finished. Send a message to go on.');
        });
      }
    }
    // An app that had cost all it may is open again once the builder is started with a higher limit, or with none.
    const most = this.options.mostUsd;
    const now = most === undefined ? 'This app has no limit any more' : `The limit is now ${usd(most)} for this app`;
    for (const { project, work, events } of this.store.all()) {
      const last = events.findLast((e) => e.type !== 'progress');
      if (last?.type !== 'stopped' || !last.usedUp || this.left(work) <= (work.next === 'build' && work.finished !== 'same' ? leastForBuild(most) : SMALLEST_USD)) continue;
      await this.store.change(project.id, (entry) => stop(entry, 'interrupted', now + '. Send a message to go on.'));
    }
  }

  /** Stops the work and waits for its programs to end. The next start reports it as interrupted. */
  async close() {
    this.closing = true;
    // The reason tells a shutdown from the person's own cancel, so that what they just said is kept for the next start.
    this.current?.stop.abort('closing');
    await this.current?.done;
  }

  start(body: Said): Promise<Accepted> {
    return this.once('start', body, async (record) => {
      if (this.waiting.length >= MAX_WAITING) throw new ApiError('too_many', 'Too many apps are waiting.');
      const photos = await this.clean(body);
      const designing = this.flow === 'design';
      const id = `p_${randomBytes(8).toString('hex')}`;
      const now = new Date().toISOString();
      const entry: Entry = {
        project: {
          id, name: firstWords(body.text), step: designing ? 'designing' : 'described', running: false, openEventId: null, lastEventId: 0,
          appId: null, version: null, createdAt: now, updatedAt: now, ...(designing ? { draft: null } : {}),
        },
        events: [], requests: {}, work: { next: 'design', said: [], runs: 0, spentUsd: 0 },
      };
      this.hear(entry, body, photos);
      if (designing) entry.work.talk = { text: body.text, photos: photos.map((p) => p.fileId) };
      this.begin(entry, designing ? 'talk' : 'design');
      const answer = record(entry);
      await this.store.create(entry);
      this.enqueue(id);
      return answer;
    });
  }

  message(id: string, body: Said): Promise<Accepted> {
    return this.once(`message ${id}`, body, async (record) => {
      const free = (entry: Readonly<Entry>) => {
        if (entry.project.running) throw new ApiError('busy', 'Wait until the current work ends, or cancel it.');
      };
      free(this.store.get(id));
      const designing = this.flow === 'design';
      const { about } = body;
      if (about && !(designing && (await this.session(id)).versions.some((v) => v.id === about.version))) throw new ApiError('bad_request', `There is no draft ${about.version}.`);
      const photos = await this.clean(body);
      let answer!: Accepted;
      await this.store.change(id, (entry) => {
        free(entry);
        const { project, work } = entry;
        project.step = designing ? 'designing' : 'described';
        if (project.openEventId) emit(entry, { type: 'answered', eventId: project.openEventId, choice: null });
        this.hear(entry, body, photos);
        // New words can change the plan, so the agent makes a new one. A picked layout stays.
        delete work.plan;
        delete work.technical;
        // A choice belonged to the question before. What the unfinished files got wrong is still true.
        if (work.attempt && work.fix?.problems.length) work.fix = { choice: '', problems: work.fix.problems };
        else delete work.fix;
        delete work.agree;
        if (work.finished) work.finished = 'more';
        // What was left out belonged to the try before. It is not taken out of what they ask for now.
        delete work.left;
        if (designing) work.talk = { text: body.text, photos: photos.map((p) => p.fileId), ...(about ? { about } : {}) };
        this.begin(entry, designing ? 'talk' : hasBase(entry) || work.layout ? 'build' : 'design');
        answer = record(entry);
      });
      this.enqueue(id);
      return answer;
    });
  }

  /** The person says they are ready. The designer answers with the check before the build, and nothing is built. */
  ready(id: string, body: AskToBuild): Promise<Accepted> {
    return this.once(`ready ${id}`, body, async (record) => {
      const free = (entry: Readonly<Entry>) => {
        if (entry.project.running) throw new ApiError('busy', 'Wait until the current work ends, or cancel it.');
      };
      free(this.store.get(id));
      if (this.flow !== 'design') throw new ApiError('bad_request', 'This service has no design conversation.');
      const session = await this.session(id);
      const version = body.version ?? session.current?.id;
      if (!version || !session.versions.some((v) => v.id === version)) throw new ApiError('bad_request', 'There is no such draft yet.');
      let answer!: Accepted;
      await this.store.change(id, (entry) => {
        free(entry);
        const { project, work } = entry;
        project.step = 'designing';
        if (project.openEventId) emit(entry, { type: 'answered', eventId: project.openEventId, choice: null });
        delete work.agree;
        work.talk = { text: READY, photos: [], about: { version }, ready: true };
        this.begin(entry, 'talk');
        answer = record(entry);
      });
      this.enqueue(id);
      return answer;
    });
  }

  choose(id: string, body: Choose): Promise<Accepted> {
    return this.once(`choose ${id}`, body, async (record) => {
      let answer!: Accepted;
      const entry = await this.store.change(id, (draft) => {
        this.pick(draft, body);
        answer = record(draft);
      });
      if (entry.project.running) this.enqueue(id);
      return answer;
    });
  }

  cancel(id: string, body: { requestId: string }): Promise<Accepted> {
    return this.once(`cancel ${id}`, body, async (record) => {
      let answer!: Accepted;
      await this.store.change(id, (entry) => {
        const { project, work, events } = entry;
        const open = project.openEventId ? events[project.openEventId - 1] : undefined;
        if (open && open.type !== 'preview') {
          project.step = 'stopped';
          emit(entry, { type: 'answered', eventId: open.id, choice: null });
          stop(entry, 'cancelled', 'You stopped this. Nothing was installed.');
        } else if (project.running && work.next !== 'sign') {
          const place = this.waiting.indexOf(id);
          if (place >= 0) {
            this.waiting.splice(place, 1);
            stop(entry, 'cancelled', 'You stopped this. Nothing was installed.');
          } else if (this.current?.id === id && !this.current.stop.signal.aborted) {
            emit(entry, { type: 'progress', text: 'Stopping' });
            this.current.stop.abort();
          }
        }
        answer = record(entry);
      });
      return answer;
    });
  }

  /** Does the work of a request once. `record` stores the answer in the same step as the work itself. */
  private once(kind: string, body: { requestId: string }, work: (record: (entry: Entry) => Accepted) => Promise<Accepted>): Promise<Accepted> {
    const { requestId } = body;
    const hash = createHash('sha256').update(`${kind}\n${JSON.stringify(body)}`).digest('hex');
    const reused = () => Promise.reject(new ApiError('request_reused', 'This request ID was used for something else.'));
    const busy = this.doing.get(requestId);
    if (busy) return busy.hash === hash ? busy.answer : reused();
    const done = this.store.all().map((entry) => entry.requests[requestId]).find(Boolean);
    if (done) return done.hash === hash ? Promise.resolve(done.answer) : reused();
    const answer = work((entry) => {
      const accepted = { projectId: entry.project.id, lastEventId: entry.events.length };
      entry.requests[requestId] = { hash, answer: accepted };
      return accepted;
    }).finally(() => this.doing.delete(requestId));
    this.doing.set(requestId, { hash, answer });
    return answer;
  }

  /** Only the cleaned copies are ever kept. One request at a time, because each needs a browser. */
  private async clean({ photos = [], text }: Said): Promise<Picture[]> {
    if (!text.trim()) throw new ApiError('bad_request', 'The text is empty.');
    if (!photos.length) return [];
    const work = this.photos.then(async () => {
      const cleaned = await cleanPhotos(photos.map((p) => ({ type: p.type, bytes: Buffer.from(p.data, 'base64') })), AbortSignal.timeout(45_000));
      return Promise.all(cleaned.map(async ({ jpeg, width, height }, i) => ({ fileId: await this.store.putFile(jpeg), width, height, description: `Photo ${i + 1}` })));
    });
    this.photos = work.catch(() => {});
    return work.catch((error) => {
      if (error instanceof BadPhoto) throw new ApiError('bad_request', error.message);
      throw error;
    });
  }

  private hear(entry: Entry, { text, about }: Said, photos: Picture[]) {
    entry.work.said.push({ text, photos: photos.map((p) => p.fileId), ...(this.options.guard ? { unseen: true as const } : {}) });
    entry.work.spentUsd = 0;
    emit(entry, { type: 'said', from: 'person', text, ...(photos.length ? { photos } : {}), ...(about ? { about } : {}) });
  }

  /** Marks the project as running. The caller adds it to the queue once this is saved. */
  private begin(entry: Entry, next: Work['next']) {
    delete entry.work.building;
    entry.work.next = next;
    entry.project.running = true;
    if ((this.current && this.current.id !== entry.project.id) || this.waiting.length) emit(entry, { type: 'progress', text: 'Waiting for another app to finish' });
  }

  private pick(entry: Entry, { eventId, choice }: Choose) {
    const { project, work, events } = entry;
    const open = events[eventId - 1];
    if (project.openEventId !== eventId || !open || !('choices' in open)) throw new ApiError('choice_closed', 'This choice was already answered.');
    const picked = open.choices.find((c) => c.id === choice);
    if (!picked) throw new ApiError('bad_request', 'This is not one of the choices.');
    const go = (step: Step, next: Work['next']) => {
      project.step = step;
      emit(entry, { type: 'answered', eventId, choice });
      this.begin(entry, next);
    };
    const leave = (text: string) => {
      project.step = 'stopped';
      emit(entry, { type: 'answered', eventId, choice });
      for (const key of ['held', 'attempt', 'technical', 'layout', 'sketches', 'plan', 'fix', 'agreed', 'talk', 'agree', 'design', 'drawn', 'left', 'uses', 'finished'] as const) delete work[key];
      // The events still show what was said, but the next build must not ask for it again.
      work.said = [];
      stop(entry, 'discarded', text);
    };
    if (open.type === 'ask' || (open.type === 'layouts' && open.step === 'designing')) {
      // The answer goes to the designer in words, as if the person had typed it.
      work.talk = { text: picked.label, photos: [] };
      go('designing', 'talk');
    } else if (open.type === 'similar') {
      work.talk = { text: FRESH, photos: [], fresh: true };
      go('designing', 'talk');
    } else if (open.type === 'proposal') {
      if (choice === 'build') {
        work.agree = { version: open.version, changes: open.changes };
        go('building', 'build');
      } else {
        emit(entry, { type: 'answered', eventId, choice });
      }
    } else if (open.type === 'layouts') {
      work.uses = work.plan?.uses ?? {}; // They saw the plan with the layouts.
      work.layout = work.sketches![open.choices.indexOf(picked)]!;
      delete work.sketches;
      go('building', 'build');
    } else if (open.type === 'preview') {
      if (choice === 'approve') go('approved', 'sign');
      else leave('This version was thrown away. Nothing was installed.');
    } else if ((choice === 'no' || picked.label === LEAVE) && work.held) {
      // Only the change is dropped. The app that was checked before it still waits.
      emit(entry, { type: 'answered', eventId, choice });
      work.attempt = undefined;
      delete work.technical;
      delete work.finished;
      work.plan = undefined;
      work.fix = undefined;
      work.agreed = undefined;
      delete work.left;
      delete work.uses;
      stop(entry, 'discarded', 'Nothing was changed.');
    } else if (choice === 'no' || picked.label === LEAVE) {
      leave('Nothing was changed.');
    } else if (choice === 'yes') {
      work.agreed = wholeSummary(work.plan!);
      work.uses = work.plan!.uses ?? {};
      delete work.plan;
      go('described', hasBase(entry) || work.layout ? 'build' : 'design');
    } else if (picked.id === GO_ON.id || picked.id === START_OVER.id) {
      if (picked.id === START_OVER.id) for (const key of ['attempt', 'finished', 'fix', 'technical'] as const) delete work[key];
      work.spentUsd = 0;
      go('building', 'build');
    } else {
      work.fix = { choice: picked.label, problems: work.fix?.problems ?? [], ...(work.fix?.asked ? { asked: work.fix.asked } : {}) };
      const part = picked.label === LEAVE_PART ? failedPart(work.fix.problems) : undefined;
      if (part) {
        // What is left out is no longer promised, and the person hears that it is missing.
        (work.left ??= []).push(part);
        if (work.plan) work.plan = { ...work.plan, statements: work.plan.statements.filter((statement) => !samePart(statement, part)) };
      }
      work.spentUsd = 0;
      go('building', 'build');
    }
  }

  private enqueue(id: string) {
    this.waiting.push(id);
    this.next();
  }

  private next() {
    if (this.current || this.closing) return;
    const id = this.waiting.shift();
    if (!id) return;
    const stopper = new AbortController();
    const done = this.turn(id, stopper.signal).catch((error) => this.log(error)).then(() => {
      this.current = undefined;
      this.next();
    });
    this.current = { id, stop: stopper, done };
  }

  private async turn(id: string, signal: AbortSignal): Promise<void> {
    const { events: { length: before }, work: { totalUsd: paid = 0 } } = this.store.get(id);
    await this.work(id, signal);
    const { events, work } = this.store.get(id);
    const last = events.slice(before).findLast((e) => e.type !== 'progress' && !(e.type === 'said' && e.from === 'person'));
    await this.options.traces?.end({
      outcome: this.closing && last?.type !== 'preview' ? 'interrupted' : last?.type === 'stopped' ? last.reason : last?.type ?? 'nothing',
      message: last?.type === 'stopped' || last?.type === 'said' ? last.text : last?.type === 'question' ? last.problem : last?.type === 'ask' ? last.question : '',
      usd: (work.totalUsd ?? 0) - paid,
    });
  }

  /** Each build has a trace of its own. Everything before it is one conversation. */
  private async trace(id: string) {
    const entry = this.store.get(id), { next, runs, finished, attempt } = entry.work;
    const begins = finished || attempt !== undefined ? 'going on' : hasBase(entry) ? 'change' : 'first version';
    await this.options.traces?.begin(this.store.home(id), next === 'build' ? `build-${runs + 1}` : DESIGN_TRACE, next === 'build' ? begins : '');
  }

  private async work(id: string, signal: AbortSignal): Promise<void> {
    try {
      const { next, finished, totalUsd = 0 } = this.store.get(id).work;
      const most = this.options.mostUsd;
      // Signing costs nothing, so an app that is already checked can still be handed over.
      // A build keeps money back for its checks. With less than that left it could only start and stop.
      // An app that is finished and waits only for its safety check needs hardly anything.
      const least = next === 'build' && finished !== 'same' ? leastForBuild(most) : SMALLEST_USD;
      if (most !== undefined && next !== 'sign' && most - totalUsd <= least) {
        await this.store.change(id, (entry) => stop(entry, 'limit', `This app has reached its limit of ${usd(most)} for everything made for it, so nothing more was made.${entry.work.held ? ' The app you checked last can still be approved, which costs nothing.' : ''} The limit is set where the builder is started on your computer, with --most.`, true));
        return;
      }
      if (next !== 'sign') await this.trace(id);
      // Each saves its result last. From then on the person may already have started something else.
      if (await (next === 'talk' ? this.talk(id, signal) : next === 'design' ? this.design(id, signal) : next === 'build' ? this.build(id, signal) : this.sign(id))) return;
    } catch (error) {
      this.log(error);
    }
    if (this.closing) return;
    await this.store.change(id, (entry) => (signal.aborted
      ? stop(entry, 'cancelled', 'You stopped this. Nothing was installed.')
      : stop(entry, 'failed', 'Something went wrong. Nothing was installed.')));
  }

  /** Like the other two, this returns false when it was stopped before it had a result. */
  private async design(id: string, signal: AbortSignal): Promise<boolean> {
    const { work } = this.store.get(id);
    await this.report(id, 'Thinking about your app');
    if (!await this.mayGoOn(id, signal)) return !signal.aborted;
    const design = await designApp({
      request: requestText(work, false), photos: await this.photosOf(work), agent: this.options.agent, model: this.options.model,
      instructions: this.options.instructions.design, signal,
      onPlan: (plan) => void this.change(id, (entry) => showPlan(entry, plan)),
    });
    await this.paid(id, design.costUsd);
    if (signal.aborted) return false;
    const pictures = await Promise.all(design.layouts.map((layout) => this.picture(layout.png, layout.description)));
    await this.store.change(id, (entry) => {
      const { project, work: now } = entry;
      if (design.outcome === 'ready') {
        project.step = 'layouts';
        now.sketches = design.layouts.map(({ png: _, ...sketch }) => sketch);
        const layouts = design.layouts.map(({ name, description }, i) => ({ choice: `layout-${i + 1}`, name, description, picture: pictures[i]! }));
        emit(entry, { type: 'layouts', layouts, choices: layouts.map(({ choice, name }) => ({ id: choice, label: name })) });
        project.running = false;
      } else if (!refused(entry, design.plan)) {
        if (design.outcome === 'limit') stop(entry, 'limit', 'Planning this took too long, so I stopped. Nothing was installed.');
        else stop(entry, 'failed', 'The AI service stopped before the layouts were ready. Nothing was installed.');
      }
    });
    return true;
  }

  /**
   * Counts what a round has cost, as soon as it is known and before anything else is decided. A round that the
   * person stopped, or that a shutdown ended, was paid for like any other, and the limit of an app holds for those too.
   */
  private async paid(id: string, costUsd: number) {
    if (costUsd > 0 || this.store.get(id).work.building) await this.store.change(id, ({ work }) => {
      spend(work, costUsd);
      if (work.building) work.building.paid = true;
    });
  }

  /** Where one build of a project keeps what it made. */
  private home(id: string, run: number): string {
    return join(this.store.home(id), 'runs', String(run));
  }

  /** What this project may still cost. */
  private left(work: Work): number {
    return this.options.mostUsd === undefined ? Infinity : this.options.mostUsd - (work.totalUsd ?? 0);
  }

  /**
   * Asks the safety check about the words that it hasn't seen, together with everything before them. `also` is an answer
   * that was picked and not written. When it says no, this ends the work, and nobody else ever hears the words. When it
   * can't be reached, they wait and are looked at with the next message.
   */
  private async mayGoOn(id: string, signal: AbortSignal, also?: string): Promise<boolean> {
    const { guard } = this.options;
    if (!guard) return true;
    const { work: { said }, events } = this.store.get(id);
    const unseen = said.filter((s) => s.unseen), text = [...unseen.map((s) => s.text), ...(also !== undefined ? [also] : [])].join('\n\n');
    if (!text && !unseen.length) return true;
    const drop = ({ work }: Entry) => {
      delete work.talk;
      work.said = work.said.filter((s) => !s.unseen);
    };
    try {
      const photos = unseen.flatMap((s) => s.photos).slice(-MAX_PHOTOS);
      const { verdict, costUsd } = await guard.look('words', wordsParts(events, text, await Promise.all(photos.map((file) => this.store.file(file)))), signal);
      await this.paid(id, costUsd);
      signal.throwIfAborted();
      const no = refusal(verdict);
      if (!no) {
        await this.store.change(id, ({ work }) => { for (const s of work.said) delete s.unseen; });
        return true;
      }
      this.log(`The safety check stopped a message: ${kindOf(verdict)}.`);
      await this.store.change(id, (entry) => { drop(entry); stop(entry, 'declined', no); });
      return false;
    } catch (error) {
      if (signal.aborted) {
        // They stopped it themselves, so they don't want it. A shutdown is not their choice, and then the words wait.
        if (!this.closing) await this.store.change(id, drop);
        return false;
      }
      if (!(error instanceof Unchecked)) throw error;
      await this.paid(id, error.costUsd);
      this.log(error);
      await this.store.change(id, (entry) => { delete entry.work.talk; stop(entry, 'failed', UNCHECKED_WORDS); });
      return false;
    }
  }

  private session(id: string): Promise<Designer> {
    let session = this.sessions.get(id);
    if (!session) {
      session = readFile(join(this.store.home(id), CONVERSATION), 'utf8').catch(() => undefined).then((saved) => this.options.designers!(saved));
      this.sessions.set(id, session);
      session.catch(() => this.sessions.delete(id));
    }
    return session;
  }

  private async keep(id: string, session: Designer) {
    // Replaced as a whole, so a crash leaves the old or the new one.
    const path = join(this.store.home(id), CONVERSATION);
    await writeFile(`${path}.new`, session.save(), { mode: 0o600 });
    await rename(`${path}.new`, path);
  }

  /** One round with the designer. What it wrote reaches the phone only as plain words, pictures and rectangles. */
  private async talk(id: string, signal: AbortSignal): Promise<boolean> {
    const { work, project, events } = this.store.get(id);
    const { about, ready = false, fresh = false } = work.talk!;
    // Messages that wait because the safety check could not be reached are heard with this one.
    const waiting = ready || fresh ? [] : work.said.filter((s) => s.unseen), picked = !waiting.length;
    const text = picked ? work.talk!.text : waiting.map((s) => s.text).join('\n\n'), photos = picked ? work.talk!.photos : waiting.flatMap((s) => s.photos).slice(-MAX_PHOTOS);
    // Before the designer hears it: what it has heard once would stay in its memory.
    if (!ready && !fresh && !await this.mayGoOn(id, signal, picked ? text : undefined)) return !signal.aborted;
    const session = await this.session(id);
    session.allow(this.left(this.store.get(id).work));
    await this.report(id, ready ? 'Checking the draft' : session.versions.length ? 'Drawing' : 'Thinking about your app');
    if (about) session.look(about.version);
    const last = (type: EventBody['type']) => events.findLast((e) => e.type === type)?.id ?? 0;
    const usingApp = project.version !== null && !about && last('ready') > last('draft');
    const screen = session.current?.screens.find((s) => s.id === about?.screen);
    const round = await session.say({
      text, photos: await Promise.all(photos.map((file) => this.store.file(file))), photoNames: photos, ready, ...(fresh ? { fresh } : {}),
      ...(screen ? { on: { screen: screen.id, ...(about?.part ? { part: about.part } : {}) } } : {}), ...(usingApp ? { usingApp } : {}),
    }, { signal });
    await this.keep(id, session);
    await this.paid(id, round.costUsd);
    if (signal.aborted || round.outcome === 'stopped') return false;
    const drafts = await Promise.all(round.versions.map((version) => this.draft(version)));
    const { drawn: ideas, rest } = await this.ideas(round.directions ?? [], round.pictures ?? [], signal);
    if (signal.aborted) return false;
    await this.store.change(id, (entry) => {
      const { project: now, work: next } = entry;
      delete next.talk;
      now.step = 'designing';
      now.draft = session.current?.id ?? null;
      const say = (words: string) => { if (words.trim()) emit(entry, { type: 'said', from: 'agent', text: words.trim().slice(0, 4000) }); };
      const notes = notesOf(session.brief);
      const before = entry.events.findLast((e) => e.type === 'notes');
      if (notes.length && JSON.stringify(before?.type === 'notes' ? before.notes : []) !== JSON.stringify(notes)) emit(entry, { type: 'notes', notes });
      const propose = () => {
        const { body, rest } = proposal(session.current!, session.guesses, round.changes ?? session.changes);
        say(round.text);
        for (const line of rest) say(line);
        emit(entry, body);
      };
      if (round.outcome === 'asked' && round.ask) {
        if (round.text.trim() !== round.ask.question) say(round.text);
        emit(entry, { type: 'ask', question: round.ask.question, choices: round.ask.options.slice(0, 4).map(({ label }, i) => ({ id: `a${i + 1}`, label })) });
      } else if (round.outcome === 'directions') {
        if (ideas.length < 2) return stop(entry, 'failed', 'The ideas could not be drawn. Send a message to try again.');
        say(round.text);
        if (rest.length) say(`${rest.length > 1 ? 'More ideas' : 'One more idea'}, without a picture. Write a name to see it. ${rest.map((d) => `${d.name}: ${d.idea}`).join(' ')}`);
        const layouts = ideas.map((idea, i) => ({ choice: `d${i + 1}`, ...idea }));
        emit(entry, { type: 'layouts', layouts, choices: layouts.map(({ choice, name }) => ({ id: choice, label: name })) });
      } else if (round.outcome === 'similar' && round.similar?.length) {
        say(round.text);
        const short = (words: string, most: number) => shortened(words.replace(/\s+/g, ' ').trim(), most);
        const apps = round.similar.map(({ app, same, different }) => ({ appId: app.id, name: short(app.name, 80), about: short(app.about, 300) || app.purpose, same, different }));
        emit(entry, { type: 'similar', apps, choices: [{ id: 'fresh', label: 'Start fresh' }] });
      } else if (round.outcome === 'shown') {
        say(round.text);
        for (const [i, draft] of drafts.entries()) emit(entry, { type: 'draft', ...draft, ideas: i === drafts.length - 1 ? (round.ideas ?? []).slice(0, 3).map((idea) => idea.slice(0, 120)) : [] });
      } else if (round.outcome === 'ready' && session.current) {
        propose();
      } else if (round.outcome === 'said' || round.outcome === 'asked' || round.outcome === 'ready') {
        say(round.text);
      } else if (ready && session.current) {
        // The designer checks first, but the person can always build, even when the designer can't be reached.
        propose();
      } else {
        return stop(entry, round.outcome === 'limit' ? 'limit' : 'failed', round.text || 'Something went wrong. Nothing was changed.');
      }
      now.running = false;
      offerAgain(entry);
    });
    return true;
  }

  /** A draft as the phone gets it: one picture for each screen, and where its parts are. Never its markup. */
  private async draft(version: Draft) {
    const screens: DraftScreen[] = [];
    for (const [i, screen] of version.screens.slice(0, 8).entries()) {
      const picture = await this.picture(version.sharp?.[i] ?? version.pictures[i]!, `${version.name}: ${screen.title}`);
      const seen = new Set<string>();
      // The rectangles were measured on the sharp picture. Without it there is nothing they fit.
      const parts = (version.sharp ? version.parts?.[i] ?? [] : []).filter((p) => p.x + p.width <= picture.width && p.y + p.height <= picture.height && !seen.has(p.id) && seen.add(p.id));
      screens.push({ id: screen.id, title: screen.title.slice(0, 80), picture, parts });
    }
    return { version: version.id, from: version.from ?? null, name: version.name.slice(0, 80), description: version.description.slice(0, 300), screens };
  }

  /** Up to three ideas as pictures, which is what the phone shows. `rest` has the others, so that they are not lost. */
  private async ideas(directions: Direction[], made: Buffer[], signal: AbortSignal) {
    const drawn: { name: string; description: string; picture: Picture }[] = [], rest: Direction[] = [];
    for (const [i, direction] of directions.entries()) {
      if (drawn.length === 3) { rest.push(direction); continue; }
      const { sharp, pictures } = made[i] ? { sharp: [], pictures: [made[i]] } : await drawScreens([{ id: 'idea', html: direction.html }], await dressed({ css: direction.css ?? '' }, direction.look), signal)
        .catch((error: unknown) => { this.log(error); return { sharp: [], pictures: [] }; });
      const png = sharp[0] ?? pictures[0];
      if (png) drawn.push({ name: direction.name.slice(0, 80), description: direction.idea.slice(0, 300), picture: await this.picture(png, `${direction.name}: ${direction.idea}`) });
      else rest.push(direction);
    }
    return { drawn, rest };
  }

  /** Takes the agreed draft as the plan, the layout and the design that the build starts from. */
  private async agreed(id: string) {
    const { work: { agree }, events } = this.store.get(id);
    if (!agree) return;
    const session = await this.session(id);
    session.look(agree.version);
    const changes = changesRead(events, agree.changes);
    const said = [...session.said, ...(changes.length ? [`Agreed: this will be different in the app. ${changes.join(' ')}`] : [])];
    // Not every photo they ever sent: one that came with a cancelled wish, or with a draft they left, is not part of it.
    const photos = session.photoNames;
    const approved = await session.submit();
    await this.keep(id, session);
    await this.store.change(id, ({ work }) => {
      work.said = (said.length ? said : ['Build the app as it was drawn.']).map((text, i) => ({ text, photos: i ? [] : photos }));
      Object.assign(work, { plan: approved.plan, layout: approved.layout, design: approved.design, drawn: agree.version });
      // This agreement is the latest word. What was left out or agreed to in an earlier try no longer counts.
      for (const key of ['agree', 'agreed', 'left', 'fix', 'uses', 'technical'] as const) delete work[key];
    });
  }

  private async build(id: string, signal: AbortSignal): Promise<boolean> {
    // Without a design conversation, a change goes straight to the build, so its words are looked at here.
    if (this.flow === 'plan' && !await this.mayGoOn(id, signal)) return !signal.aborted;
    const { drawn } = this.store.get(id).work;
    await this.agreed(id);
    const { versions } = this.options;
    const started = await this.store.change(id, ({ work }) => {
      work.runs++;
      work.building = { run: work.runs };
      if (work.finished && work.drawn !== drawn) work.finished = 'more';
      work.appId ??= newAppId();
    });
    const { project, work } = started;
    const appId = work.appId!;
    const run = this.home(id, work.runs);
    const earlier = await this.tried(started);
    // What was planned holds for the same request only. When the person chose something else, the builder plans anew.
    const technical = [undefined, '', AGAIN].includes(work.fix?.choice) ? work.technical : undefined;
    if (work.plan) await this.change(id, (entry) => { entry.project.step = 'building'; });
    await this.report(id, project.version || work.held ? 'Changing your app' : 'Building your app');
    let preview: ((entry: Entry) => void) | undefined;
    let unproven: Shot[] | undefined;
    // The design the person agreed to wins. Once they chose to leave a part out or agreed to something else, the
    // draft's screens no longer say what the app must show, but its file stays.
    const kept = work.design ? new Map([[DESIGN, Buffer.from(work.design)]]) : undefined;
    const agreed: Agreed | undefined = work.design ? { css: work.design, ...(work.layout && !work.agreed && [undefined, '', AGAIN].includes(work.fix?.choice) ? { html: work.layout.html } : {}) } : undefined;
    const inSteps = this.options.builder === 'steps';
    // In steps, a try that was cut off is gone on with from its last checkpoint, and not from the files it left behind.
    const goesOn = inSteps && [undefined, '', AGAIN].includes(work.fix?.choice);
    const { attempt: _, fix: __, ...fresh } = work;
    const report = await (inSteps ? runSteps : runBuilder)({
      ...(inSteps ? {
        earlier: Array.from({ length: Math.min(work.runs - 1, MOST_TRIES) }, (_, i) => join(this.store.home(id), 'runs', String(work.runs - 1 - i), 'steps')),
        sameAs: [work.said, work.left ?? [], work.agreed ?? '', goesOn ? '' : work.fix?.choice, project.version, work.held?.run ?? null],
        onUnproven: (shots: Shot[]) => { unproven = shots; },
      } : {}),
      request: requestText(goesOn ? fresh : work, hasBase(started)), photos: await this.photosOf(work), ...(work.plan ? { plan: work.plan } : {}),
      // An unfinished try may ask for more than anyone agreed to, so what it asks for never counts.
      uses: work.uses ?? usesOfApp(await this.base(started, false)),
      agent: this.options.agent, guard: this.options.guard, model: this.options.model, instructions: this.options.instructions.build,
      start: await this.base(started, !goesOn).then((base) => new Map([...base, ...kept ?? []])), ...(kept ? { kept } : {}), checker: await (this.options.checker ?? ((...about) => versions.checker(...about)))(appId, project.version, agreed, saidBy(started)),
      testsFirst: !!this.options.testsFirst && !hasBase(started), ...(technical ? { technical } : {}),
      ownWidget: this.options.ownWidget ?? false, worlds: await versions.worlds(appId),
      hasEarlier: project.version !== null, ...(earlier ? { finished: work.finished ?? 'part' } : {}), limits: { costUsd: Math.min(LIMITS.costUsd - work.spentUsd, this.left(work)) }, signal, keepIn: run,
      onPlan: (plan) => void this.change(id, (entry) => {
        showPlan(entry, plan);
        entry.project.step = 'building';
      }),
      onProgress: (text) => void this.report(id, text),
      onCheck: (check) => this.options.traces?.check(check),
      accept: async (app, made, shots) => { preview = await this.hold(run, app, shots, project.version, made.replaced, saidBy(started), !!made.withoutWidget); },
    });
    await this.paid(id, report.estimatedCostUsd);
    if (signal.aborted) return false;
    const saved = report.saved && await readCheckpoint(run);
    // An app that opens but wasn't proven can be looked at. It is no preview: nothing here can be approved or installed.
    const looks = unproven && await Promise.all(Object.values(firstScreens(unproven)).map((png) => this.picture(png, 'The app so far. Not tested yet.')));
    if (looks?.length) await this.change(id, (entry) => emit(entry, { type: 'said', from: 'agent', text: 'This is how far it is. It opens, but it hasn’t passed its tests, so it can’t be installed yet.', photos: looks }));
    if (report.outcome === 'declined' && this.flow === 'design') {
      const session = await this.session(id);
      session.leave();
      await this.keep(id, session);
    }
    await this.store.change(id, (entry) => {
      const { project: now, work: next } = entry;
      if (preview) return preview(entry);
      if (report.outcome === 'declined') {
        this.log(`The safety check stopped a build: ${report.safety?.map(kindOf).find((kind) => kind !== 'fine') ?? 'the builder declined'}.`);
        // Neither an app that was turned away nor its half-finished files are a place to go on from.
        // The words, the plan and the drawing led here, so the next build must not be asked for them again.
        for (const key of ['attempt', 'technical', 'finished', 'fix', 'layout', 'sketches', 'plan', 'agreed', 'agree', 'design', 'drawn', 'left', 'uses'] as const) delete next[key];
        next.said = [];
        return stop(entry, 'declined', report.message);
      }
      if (refused(entry, report.plan)) return;
      if (report.technical && !inSteps) next.technical = report.technical;
      // Going on starts from what is there. Building everything again would cost as much as the first time.
      // A run that changed nothing leaves the try before it as the place to go on from.
      if (report.outcome === 'agent-failed' && !inSteps && (saved || report.technical || earlier)) {
        if (saved) keepTry(next, next.runs, saved);
        return askToGoOn(entry, report.message.replace(' Nothing was installed.', ''));
      }
      if (saved || (inSteps && report.outcome !== 'agent-failed' && report.checks.length)) next.attempt = next.runs;
      if ((report.outcome === 'limit' || report.outcome === 'unchecked') && report.checks.length) {
        next.fix = { choice: '', problems: lastProblems(report) };
        delete next.finished;
        if (report.outcome === 'unchecked' && report.checks.at(-1)!.passed) next.finished = 'same';
      }
      if (report.outcome !== 'checks-failed' || !report.decision) {
        // Another try with this little left would only start and stop, so none is offered.
        const over = report.outcome === 'limit' && this.left(next) <= leastForBuild(this.options.mostUsd);
        return stop(entry, report.outcome === 'limit' ? 'limit' : 'failed', over ? `${report.message} Too little is left of the limit of ${usd(this.options.mostUsd!)} for this app to try again. The limit is set where the builder is started on your computer, with --most.` : report.message, over);
      }
      const { problem, question, stillWorks, fixes } = report.decision;
      // Trying the same thing again has just failed the same way, so it is not offered a third time.
      const again = next.fix?.choice === AGAIN && next.fix.asked === problem;
      const ways = again ? [fixes[1] && fixes[1] !== LEAVE ? fixes[1] : SIMPLER, LEAVE] : fixes;
      now.step = 'building';
      delete next.finished;
      next.fix = { choice: '', problems: lastProblems(report), asked: problem };
      emit(entry, {
        type: 'question', problem: again ? `It still fails after another try. ${problem}` : problem, question: again ? 'What should I do instead?' : question, stillWorks,
        choices: ways.map((label, i) => ({ id: `fix-${i + 1}`, label })),
      });
      now.running = false;
    });
    return true;
  }

  /** Keeps a checked app until the person decides. It is not a version yet, and it is not signed. */
  private async hold(run: string, app: CheckedApp, shots: Shot[], delivered: number | null, replaced: { scenario: string; because: string }[] = [], said: string[] = [], noWidget = false) {
    await writeSource(app.source, join(run, 'source'));
    await writeWeb(app.web, join(run, 'web'));
    await mkdir(join(run, 'first'), { recursive: true });
    for (const [look, png] of Object.entries(firstScreens(shots))) await writeFile(join(run, 'first', `${look}.png`), png);
    const listed = listingOf(app, said);
    const pictures = await Promise.all(shots.slice(0, 8).map((shot) => this.picture(shot.png, shot.name)));
    const { manifest } = app;
    // Not the latest one, which may have failed to be signed and so never reached the phone.
    const before = delivered === null ? undefined : await this.options.versions.read(manifest.id, delivered);
    return (entry: Entry) => {
      const { project, work } = entry;
      delete work.attempt;
      delete work.technical;
      delete work.finished;
      delete work.fix;
      work.held = { run: work.runs, version: manifest.versionCode, source: hashes(app.source), web: hashes(app.web), listed: !!listed.listing, ...(work.drawn ? { drawn: work.drawn } : {}) };
      project.name = manifest.name;
      project.step = 'preview';
      // The words are the build agent's, so they are shown as text and cut short.
      for (const { scenario, because } of replaced) emit(entry, { type: 'said', from: 'agent', text: `The app no longer does this: ${shownText(scenario, 120)}. ${shownText(because, 300)}` });
      if (work.left?.length) emit(entry, { type: 'said', from: 'agent', text: `Left out, as you chose: ${work.left.slice(0, 5).map((part) => shownText(part, 120)).join('; ')}.` });
      delete work.left;
      if (noWidget) emit(entry, { type: 'said', from: 'agent', text: 'The app works, but its widget didn’t turn out well, so it has none yet. Ask for a widget to try again.' });
      if (!listed.listing) emit(entry, { type: 'said', from: 'agent', text: unlistedText(listed.problems) });
      emit(entry, {
        type: 'preview', name: manifest.name, version: manifest.versionCode, pictures, ...abilities(manifest), ...(listed.listing ? { tagline: listed.listing.tagline } : {}),
        resetsAccess: !!before && resetsAssistantAccess(before.manifest, manifest), choices: PREVIEW,
      });
      project.running = false;
    };
  }

  private async sign(id: string): Promise<boolean> {
    const { versions } = this.options;
    const { work, project, events } = this.store.get(id);
    try {
      const app = await this.held(id, work);
      const latest = await versions.latest(app.manifest.id);
      // A restart can come between keeping the version and signing it. The listing was approved with the preview,
      // against what the person had written by then. What they wrote since is about something else, so it is not
      // held against it. An app held from before this was noted is compared with what was said up to its preview.
      const shown = events.findLast((e) => e.type === 'preview' && e.version === work.held!.version)?.id ?? 0;
      const listed = work.held!.listed ?? !!listingOf(app, saidBy({ events: events.filter((e) => e.id <= shown) })).listing;
      const listing = listed ? listingOf(app, []).listing : undefined;
      const first = (look: string) => readFile(join(this.store.home(id), 'runs', String(work.held!.run), 'first', `${look}.png`)).catch(() => undefined);
      const [light, dark] = [await first('light'), await first('dark')];
      const kept = latest?.number === app.manifest.versionCode && same(latest.web, hashes(app.web)) ? latest
        : await versions.add(app, { after: project.version, ...(listing ? { listing } : {}), pictures: { ...(light ? { light } : {}), ...(dark ? { dark } : {}) } });
      const bytes = await readFile(await this.options.sign(kept));
      const drawn = work.held?.drawn ?? work.drawn;
      if (drawn && this.options.designers) {
        const session = await this.session(id);
        session.delivered(kept.number, drawn);
        await this.keep(id, session);
      }
      const fileId = await this.store.putFile(bytes);
      const name = app.manifest.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 40) || 'app';
      const preview = events.findLast((e) => e.type === 'preview')!;
      await this.store.change(id, (entry) => {
        Object.assign(entry.project, { step: 'ready', running: false, appId: app.manifest.id, version: kept.number });
        // The limit for one app holds for its later versions too, so the total is kept.
        entry.work = { next: 'build', said: [], runs: work.runs, spentUsd: 0, appId: app.manifest.id, ...(work.totalUsd === undefined ? {} : { totalUsd: work.totalUsd }) };
        emit(entry, {
          type: 'ready', name: project.name, appId: app.manifest.id, version: kept.number, resetsAccess: preview.resetsAccess,
          package: { fileId, fileName: `${name}-${kept.number}.miniapp`, bytes: bytes.length, sha256: createHash('sha256').update(bytes).digest('hex') },
        });
      });
    } catch (error) {
      if (this.closing) throw error;
      this.log(error);
      // The app itself is fine, so the person can approve it again once the computer is set up.
      await this.store.change(id, (entry) => {
        const { id: _, at: __, step: ___, ...preview } = entry.events.findLast((e) => e.type === 'preview')!;
        entry.project.step = 'preview';
        emit(entry, { type: 'progress', text: "Signing didn't work on the computer. Nothing was installed." });
        emit(entry, preview as EventBody);
        entry.project.running = false;
      });
    }
    return true;
  }

  /** The app the person approved. Any change to it since the preview is refused. */
  private async held(id: string, { held, appId }: Work): Promise<CheckedApp> {
    const run = join(this.store.home(id), 'runs', String(held!.run));
    const { source } = await collect(join(run, 'source'), false, false);
    const web = new Map(await Promise.all(Object.keys(held!.web).map(async (path) => [path, await readFile(join(run, 'web', path))] as const)));
    if (!same(hashes(source), held!.source) || !same(hashes(web), held!.web)) throw new Error('The app changed after its preview.');
    const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id: appId!, versionCode: held!.version });
    return { source, web, description: app!, manifest: manifest! };
  }

  /** The files of an unfinished attempt, if they can still be read. */
  private async tried({ project, work }: Pick<Entry, 'project' | 'work'>): Promise<Source | undefined> {
    if (!work.attempt) return undefined;
    const run = this.home(project.id, work.attempt), saved = await readCheckpoint(run);
    if (saved?.files) return saved.files;
    // From before builds were saved while they ran.
    const { source, problems } = await collect(join(run, 'work'), false, false).catch(() => ({ source: new Map(), problems: [true] }));
    return problems.length ? undefined : source;
  }

  /** What the agent starts from: an unfinished attempt, the app in the preview, the installed version or the template. */
  private async base({ project, work }: Entry, unfinished = true): Promise<Source> {
    const run = (n: number, name: string) => join(this.store.home(project.id), 'runs', String(n), name);
    const tried = unfinished && await this.tried({ project, work });
    if (tried) return tried;
    if (work.held) return (await collect(run(work.held.run, 'source'), false, false)).source;
    return project.version ? (await this.options.versions.read(work.appId!, project.version)).source : this.options.template;
  }

  private async photosOf(work: Work): Promise<Uint8Array[]> {
    return Promise.all(work.said.flatMap((s) => s.photos).slice(-MAX_PHOTOS).map((file) => this.store.file(file)));
  }

  private async picture(png: Uint8Array, description: string): Promise<Picture> {
    return { fileId: await this.store.putFile(png), ...pngSize(png), description: description.slice(0, 300) };
  }

  private report(id: string, text: string) {
    // An agent may name a file by its place on this computer. The phone gets the name only.
    const short = text.replace(/(?:\/[\w.@~+-]+){2,}\/?/g, (path) => path.split('/').filter(Boolean).at(-1)!).trim().slice(0, 300);
    return this.change(id, (entry) => {
      const last = entry.events.at(-1);
      const many = entry.events.length - (entry.events.findLast((e) => e.type === 'said')?.id ?? 0) > MAX_PROGRESS;
      if (short && !many && !(last?.type === 'progress' && last.text === short)) emit(entry, { type: 'progress', text: short });
    });
  }

  /** For news during a run. The order is kept, and a failure to save it must not end the run. */
  private change(id: string, work: (entry: Entry) => void) {
    return this.store.change(id, work).then(() => {}, (error) => this.log(error, true));
  }

  private log(error: unknown, always = false) {
    // Work that ends because it was stopped has not gone wrong, by the person or by a shutdown. What then breaks under
    // it, such as a page that is closed in the middle of a drawing, fails with an error of its own and is no error either.
    if (error instanceof Error && error.name === 'AbortError') return;
    if (!always && this.current?.stop.signal.aborted) return;
    this.options.log?.(error instanceof Error ? error.stack ?? error.message : String(error));
  }
}

const notesOf = (brief: Brief): Note[] => (Object.keys(ABOUT) as Topic[]).flatMap((about) => {
  const known = brief[about];
  return known ? [{ about, title: ABOUT[about], text: known.text.slice(0, 300), guess: !!known.guess }] : [];
});

const CHANGE_LENGTH = 200, CHANGE_TOLD = 'This will be different too:';

/** The changes as the person read them before they agreed: what the last check listed, with the full words of those told in the chat just above it. */
function changesRead(events: StudioEvent[], listed: string[]): string[] {
  const full: string[] = [];
  for (let i = events.findLastIndex((e) => e.type === 'proposal') - 1; i >= 0; i--) {
    const e = events[i]!;
    if (e.type !== 'said' || e.from !== 'agent' || !e.text.startsWith(`${CHANGE_TOLD} `)) break;
    full.unshift(e.text.slice(CHANGE_TOLD.length + 1));
  }
  const cut = new Set(full.map((line) => shortened(line, CHANGE_LENGTH)));
  return [...listed.filter((line) => !cut.has(line)), ...full];
}

/** The check before a build. `rest` says in words what its lists have no room for: a person can't agree to what they don't see. */
function proposal(draft: Draft, guesses: string[], changes: string[]): { body: EventBody; rest: string[] } {
  const app = plain(draft.app ?? makeshift(draft, {}));
  const list = (all: string[], most: number, longest: number, intro: string) => {
    const shown = all.slice(0, most).map((line) => shortened(line, longest));
    return { shown, rest: all.filter((line, i) => shown[i] !== line).map((line) => `${intro} ${line}`) };
  };
  const guessed = list(guesses, 8, 300, 'A guess, in full:'), changed = list(changes, 10, CHANGE_LENGTH, CHANGE_TOLD);
  return { rest: [...guessed.rest, ...changed.rest], body: {
    type: 'proposal', version: draft.id, name: draft.name.slice(0, 80), summary: app.summary.slice(0, 600), statements: [...app.statements.slice(0, 8), ...usesLines(app.uses)].slice(0, 12).map((s) => s.slice(0, 300)),
    guesses: guessed.shown, changes: changed.shown, choices: PROPOSAL,
  } };
}

const PREVIEW: Choice[] = [{ id: 'approve', label: 'Approve' }, { id: 'discard', label: 'Discard' }];

/** True when there is an app to change, so that no layout has to be picked. */
const hasBase = ({ project, work }: Entry) => !!work.held || project.version !== null;

const same = (a: Record<string, string>, b: Record<string, string>) => JSON.stringify(Object.entries(a).sort()) === JSON.stringify(Object.entries(b).sort());

const firstWords = (text: string) => {
  const line = text.trim().split('\n')[0]!;
  return line.length <= 40 ? line : `${line.slice(0, 40).replace(/\s+\S*$/, '')}…`;
};

/** Less than this is not worth starting anything with. */
/** How many earlier tries are looked through for a checkpoint. */
const MOST_TRIES = 10;
const SMALLEST_USD = 0.05;
/** What a build needs to do something useful, beside what is kept back for its checks. Under a small limit it is a part of that. */
const leastForBuild = (most = Infinity) => LIMITS.reviewUsd + Math.min(0.5, most * 0.2);

function spend(work: Work, usd: number) {
  work.spentUsd += usd;
  work.totalUsd = (work.totalUsd ?? 0) + usd;
}

/** What the last whole check found. The next agent reads it. */
const lastProblems = (report: Report) => report.checks.findLast((c) => !c.crashed)?.problems ?? [];

/** The next build goes on from what this one saved. */
function keepTry(work: Work, run: number, { files, technical, done, problems }: Checkpoint) {
  if (technical) work.technical = technical;
  if (!files) return;
  work.attempt = run;
  work.fix = { choice: '', problems };
  delete work.finished;
  if (done) work.finished = done === 'whole' ? 'same' : 'app';
}

/** A build broke off, and there is a try to go on from. The person says so first, because going on costs money. */
function askToGoOn(entry: Entry, why: string, kept = true) {
  const { project } = entry;
  project.step = 'building';
  project.running = false;
  emit(entry, {
    type: 'question', problem: `${why}${kept ? ' What was made so far is kept.' : ''}`.slice(0, 600), question: kept ? 'What should I do?' : 'Shall I try again?', stillWorks: project.version ? HAS_VERSION : null,
    choices: kept ? [GO_ON, START_OVER] : [{ ...START_OVER, label: AGAIN }],
  });
}

function stop(entry: Entry, reason: StopReason, text: string, usedUp = false) {
  entry.project.step = 'stopped';
  entry.project.running = false;
  emit(entry, { type: 'stopped', reason, text: text.slice(0, 600), stillWorks: entry.project.version ? HAS_VERSION : null, ...(usedUp ? { usedUp: true as const } : {}) });
  offerAgain(entry);
}

/**
 * A checked app that waits for approval stays the person's to approve, whatever came after it. So when work ends
 * with nothing new to decide, its preview is shown again as the open choice. Not once something was drawn after it:
 * then the person is on to the next drawing, and the phone shows that.
 */
function offerAgain(entry: Entry) {
  const { project, work, events } = entry;
  if (!work.held || project.running || project.openEventId) return;
  const at = events.findLastIndex((e) => e.type === 'preview');
  const shown = events[at];
  if (shown?.type !== 'preview' || shown.version !== work.held.version || events.slice(at).some((e) => e.type === 'draft')) return;
  const { id: _, at: __, step: ___, ...body } = shown;
  project.step = 'preview';
  emit(entry, body);
}

const bare = (text: string) => text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
/** Whether a statement of the plan is the part that a failed scenario was named after. */
const samePart = (statement: string, part: string) => bare(statement) === bare(part) || (bare(part).length > 12 && (bare(statement).includes(bare(part)) || bare(part).includes(bare(statement))));

/** What the person wrote in this project. A listing may not repeat it. */
const saidBy = ({ events }: Pick<Entry, 'events'>) => events.flatMap((e) => (e.type === 'said' && e.from === 'person' ? [e.text] : []));
/** The listing of a checked app, read here once more, because only a listing without any problem may be shown or kept. */
const listingOf = (app: CheckedApp, said: string[]) => readListing(app.source.get(LISTING)?.toString(), app.manifest, { examples: app.description.examples, said });

/** Said with a preview whose app works but whose listing the build could not finish. The problems are the agent's to read, so only the parts are named. */
function unlistedText(problems: string[]): string {
  const parts: [RegExp, string][] = [
    [/^listing\.json: tagline/, 'its tagline'], [/^listing\.json: (purpose|action|keeps|There are|A search word|The search word)/, 'the words it is found by'],
    [/^listing\.json: wish/, 'the sentence it could be made from'], [/^listing\.json: (asks|An ask|"|This app has no tools|\S+ is not a tool)/, 'the things to ask the assistant'],
  ];
  const wrong = parts.filter(([words]) => problems.some((p) => words.test(p))).map(([, part]) => part);
  const what = wrong.length && wrong.length < parts.length ? `${wrong.slice(0, -1).join(', ')}${wrong.length > 1 ? ' and ' : ''}${wrong.at(-1)}` : 'its tagline, the words it is found by and the things to ask the assistant';
  return `The app works. What others would see of it in the Playground is not finished: ${what}.`;
}

/** Text from an AI as it may be shown: nothing unseen in it, and no longer than `most`. */
const shownText = (text: string, most: number) => text.replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}]/gu, '').replace(/\s+/g, ' ').trim().slice(0, most);

function showPlan(entry: Entry, plan: Plan) {
  entry.work.plan = plan;
  const { assumptions, statements } = plan;
  emit(entry, { type: 'plan', summary: wholeSummary(plan), assumptions, statements });
}

/** Handles a plan that doesn't build what was asked: a refusal, or one question about a closer version. */
function refused(entry: Entry, plan?: Plan): boolean {
  if (!plan || plan.decision === 'build') return false;
  if (plan.decision === 'decline') {
    stop(entry, 'declined', plan.reason!);
    return true;
  }
  entry.project.step = 'described';
  showPlan(entry, plan);
  emit(entry, {
    type: 'question', problem: plan.reason!, question: 'Shall I make this instead?', stillWorks: entry.project.version ? HAS_VERSION : null,
    choices: [{ id: 'yes', label: 'Yes, make this' }, { id: 'no', label: 'No' }],
  });
  entry.project.running = false;
  return true;
}

// The words match BasicTool.kt, so the person reads the same names on the phone.
const BASIC: Record<BasicAction, [string, (title: string) => string]> = {
  find: ['Find', (t) => `Finds saved ${t} items.`], add: ['Add', (t) => `Adds one ${t}.`],
  change: ['Change', (t) => `Changes one saved ${t}.`], delete: ['Delete', (t) => `Deletes one saved ${t}.`],
};

function abilities({ access, dataTypes, tools }: Manifest) {
  const uses = usesOf(access);
  return {
    ...(uses.length ? { uses } : {}),
    stores: dataTypes.map(({ title, schema }) => ({ title, fields: Object.entries(schema.properties ?? {}).map(([name, field]) => field.title ?? name) })),
    tools: [
      ...dataTypes.flatMap(({ title, basicTools }) => (Object.keys(BASIC) as BasicAction[]).filter((a) => !basicTools || basicTools.includes(a))
        .map((action) => ({ title: `${BASIC[action][0]} ${title}`, description: BASIC[action][1](title), changes: action !== 'find' }))),
      ...tools.map((tool) => ({ title: toolLabel(tool), description: tool.description, changes: !tool.annotations.readOnlyHint })),
    ],
  };
}

/** The names for `access` in app.json, which the lines for the person don't show. */
const usesText = ({ uses }: Plan) => (usesLines(uses).length ? `They agreed to what it uses. "access" in app.json asks for exactly this, with a reason each: ${JSON.stringify(uses)}` : `They agreed to ${NOTHING_OUTSIDE}, so app.json has no "access".`);

/** What the coding agent reads first. */
export function requestText(work: Pick<Work, 'said' | 'layout' | 'plan' | 'fix' | 'agreed' | 'left' | 'attempt'>, change: boolean): string {
  const said = work.said.map((s) => s.text);
  const photos = work.said.flatMap((s) => s.photos).length;
  const { layout, plan, fix } = work;
  return [
    change ? 'Your folder holds the app as it is now. Change it as the person asks, and keep everything else.' : '',
    said.length > 1 ? `The person said, in this order:\n${said.map((text, i) => `${i + 1}. ${text}`).join('\n')}` : said[0] ?? '',
    photos ? `They added ${Math.min(photos, MAX_PHOTOS)} photos.` : '',
    work.agreed ? `Part of it is not possible. They agreed to this instead: ${work.agreed}` : '',
    layout ? `They picked the layout "${layout.name}": ${layout.description}\n\nHTML:\n${layout.html}${layout.css ? `\n\nCSS:\n${layout.css}` : ''}` : '',
    plan ? `The plan they have seen, so don't make another one:\n${plan.summary}\n${[...plan.assumptions.map((a) => `Assumed: ${a}`), ...plan.statements.map((s) => `Must be true: ${s}`)].map((l) => `- ${l}`).join('\n')}\n${usesText(plan)}` : '',
    work.left?.length ? `They chose to leave out: ${work.left.join('; ')}. Don't build that. Take out what belongs to it, with its scenarios, and keep everything else.` : '',
    fix?.choice ? `The last try failed these checks:\n${fix.problems.join('\n')}\n\nThe person chose: ${fix.choice}. Your folder holds that try.` : '',
    work.attempt && !fix?.choice ? `Your folder holds an earlier try that was not finished. Read its files first, keep what is good, and finish it instead of starting again.${fix?.problems.length ? ` The last check said this, and some of it may be mended already:\n${fix.problems.join('\n')}` : ''}` : '',
  ].filter(Boolean).join('\n\n');
}
