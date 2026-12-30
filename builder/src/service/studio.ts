import { randomBytes } from 'node:crypto';
import type { CodingAgent } from '../agent/types.ts';
import type { Source } from '../app/source.ts';
import { BadPhoto, cleanPhotos } from '../browser/pictures.ts';
import { readCheckpoint } from '../build/checkpoint.ts';
import { usd } from '../build/report.ts';
import type { Agreed } from '../check/agreed.ts';
import type { Checker } from '../check/result.ts';
import type { Picture } from '../contract/events.ts';
import type { Version, Versions } from '../deliver/versions.ts';
import type { Designers } from '../mockup/scripted.ts';
import type { Guard } from '../safety/guard.ts';
import { Building } from './building.ts';
import { ApiError, type Accepted, type AskToBuild, type Choose, type Said } from './contract.ts';
import { Conversation } from './conversation.ts';
import { askToGoOn, stop } from './endings.ts';
import { FirstLook } from './first-look.ts';
import { Layouts } from './layouts.ts';
import { pick } from './pick.ts';
import { Progress, type Log } from './progress.ts';
import { Queue } from './queue.ts';
import { Requests } from './requests.ts';
import { keepTry, Runs } from './runs.ts';
import { Signing } from './signing.ts';
import { spend, Spending } from './spending.ts';
import { emit, hasBase, type Entry, type Store, type Work } from './store.ts';
import { DESIGN_TRACE, type Traces } from './traces.ts';
import { firstWords } from './words.ts';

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
/** What the designer hears when the person says they are ready. */
const READY = 'I like it. Is everything good to go?';

/**
 * Leads each project from a request to a signed app, one project at a time. This class takes the requests and keeps the
 * queue. What happens when it is a project's turn is in `Conversation`, `Layouts`, `Building` and `Signing`.
 */
export class Studio {
  private readonly options: StudioOptions;
  private readonly store: Store;
  private readonly requests: Requests;
  private readonly queue = new Queue(
    (id, signal) => this.turn(id, signal),
    (error) => this.log(error),
  );
  private readonly spending: Spending;
  private readonly runs: Runs;
  /** Nothing when projects start with a plan and layouts. */
  private readonly conversation: Conversation | undefined;
  /** Each returns false when it was stopped before it had a result. */
  private readonly doNext: Record<Work['next'], (id: string, signal: AbortSignal) => Promise<boolean>>;
  /** What an earlier run of the service left in the middle. Anything that runs later was started by this one. */
  private readonly cutOff: string[];
  private photos: Promise<unknown> = Promise.resolve();

  constructor(options: StudioOptions) {
    const { store, versions, agent, guard, model, instructions, designers, traces, sign } = options;
    this.options = options;
    this.store = store;
    this.requests = new Requests(store);
    this.cutOff = store
      .all()
      .filter(({ project }) => project.running)
      .map(({ project }) => project.id);
    const log: Log = (error, always) => this.log(error, always),
      closing = () => this.queue.closing;
    const spending = (this.spending = new Spending(store, options.mostUsd));
    const runs = (this.runs = new Runs(store, versions, options.template));
    const progress = new Progress(store, log);
    const firstLook = new FirstLook({ store, guard, spending, log, closing });
    const conversation = (this.conversation =
      designers && new Conversation({ store, designers, firstLook, progress, spending, log }));
    const layouts = new Layouts({
      store,
      agent,
      model,
      instructions: instructions.design,
      firstLook,
      progress,
      spending,
    });
    const building = new Building({
      store,
      versions,
      runs,
      agent,
      guard,
      model,
      instructions: instructions.build,
      conversation,
      firstLook,
      progress,
      spending,
      traces,
      log,
      ownWidget: !!options.ownWidget,
      testsFirst: !!options.testsFirst,
      checker: options.checker ?? ((...about) => versions.checker(...about)),
    });
    const signing = new Signing({ store, versions, runs, sign, conversation, log, closing });
    this.doNext = {
      talk: (id, signal) => conversation!.talk(id, signal),
      design: (id, signal) => layouts.make(id, signal),
      build: (id, signal) => building.build(id, signal),
      sign: (id) => signing.sign(id),
    };
  }

  /** How a project starts here: with the design conversation, or with a plan and layouts. */
  get flow(): 'design' | 'plan' {
    return this.conversation ? 'design' : 'plan';
  }

  /** After a restart: an approved app is still signed, a build that was cut off can be gone on with, and any other work is reported. */
  async resume() {
    // The phone may have started something already, because the service listens before this. That is not ours to end.
    for (const id of this.cutOff.splice(0)) {
      const { project, work } = this.store.get(id);
      await this.options.traces?.mend(this.store.home(project.id));
      if (work.next === 'sign') this.queue.add(id);
      else {
        const { building } = work;
        const saved = building && (await readCheckpoint(this.runs.home(project.id, building.run)));
        const before = !!building && !!(await this.runs.tried({ project, work }));
        await this.store.change(project.id, (entry) => {
          if (saved && !building?.paid && saved.spentUsd > 0) spend(entry.work, saved.spentUsd);
          if (building && saved) keepTry(entry.work, building.run, saved);
          if (building && (saved?.files || saved?.technical || before))
            return askToGoOn(entry, 'The computer stopped before this was finished.');
          if (building) return askToGoOn(entry, 'The computer stopped before anything was made.', false);
          stop(entry, 'interrupted', 'The computer stopped before this was finished. Send a message to go on.');
        });
      }
    }
    // An app that had cost all it may is open again once the builder is started with a higher limit, or with none.
    const most = this.options.mostUsd;
    const now = most === undefined ? 'This app has no limit any more' : `The limit is now ${usd(most)} for this app`;
    for (const { project, work, events } of this.store.all()) {
      const last = events.findLast((e) => e.type !== 'progress');
      if (last?.type !== 'stopped' || !last.usedUp || !this.spending.enough(work)) continue;
      await this.store.change(project.id, (entry) => {
        // Unless they wrote again in the meantime.
        if (entry.events.length === events.length) stop(entry, 'interrupted', now + '. Send a message to go on.');
      });
    }
  }

  /** Stops the work and waits for its programs to end. The next start reports it as interrupted. */
  async close() {
    await this.queue.close();
  }

  start(body: Said): Promise<Accepted> {
    return this.requests.once('start', body, async (record) => {
      if (this.queue.length >= MAX_WAITING) throw new ApiError('too_many', 'Too many apps are waiting.');
      const photos = await this.clean(body);
      const designing = this.flow === 'design';
      const id = `p_${randomBytes(8).toString('hex')}`;
      const now = new Date().toISOString();
      const entry: Entry = {
        project: {
          id,
          name: firstWords(body.text),
          step: designing ? 'designing' : 'described',
          running: false,
          openEventId: null,
          lastEventId: 0,
          appId: null,
          version: null,
          createdAt: now,
          updatedAt: now,
          ...(designing ? { draft: null } : {}),
        },
        events: [],
        requests: {},
        work: { next: 'design', said: [], runs: 0, spentUsd: 0 },
      };
      this.hear(entry, body, photos);
      if (designing) entry.work.talk = { text: body.text, photos: photos.map((p) => p.fileId) };
      this.begin(entry, designing ? 'talk' : 'design');
      const answer = record(entry);
      await this.store.create(entry);
      this.queue.add(id);
      return answer;
    });
  }

  message(id: string, body: Said): Promise<Accepted> {
    return this.requests.once(`message ${id}`, body, async (record) => {
      const free = (entry: Readonly<Entry>) => {
        if (entry.project.running) throw new ApiError('busy', 'Wait until the current work ends, or cancel it.');
      };
      free(this.store.get(id));
      const designing = this.flow === 'design';
      const { about } = body;
      if (about && !(await this.conversation?.draftId(id, about.version)))
        throw new ApiError('bad_request', `There is no draft ${about.version}.`);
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
        if (designing)
          work.talk = { text: body.text, photos: photos.map((p) => p.fileId), ...(about ? { about } : {}) };
        this.begin(entry, designing ? 'talk' : hasBase(entry) || work.layout ? 'build' : 'design');
        answer = record(entry);
      });
      this.queue.add(id);
      return answer;
    });
  }

  /** The person says they are ready. The designer answers with the check before the build, and nothing is built. */
  ready(id: string, body: AskToBuild): Promise<Accepted> {
    return this.requests.once(`ready ${id}`, body, async (record) => {
      const free = (entry: Readonly<Entry>) => {
        if (entry.project.running) throw new ApiError('busy', 'Wait until the current work ends, or cancel it.');
      };
      free(this.store.get(id));
      if (!this.conversation) throw new ApiError('bad_request', 'This service has no design conversation.');
      const version = await this.conversation.draftId(id, body.version);
      if (!version) throw new ApiError('bad_request', 'There is no such draft yet.');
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
      this.queue.add(id);
      return answer;
    });
  }

  choose(id: string, body: Choose): Promise<Accepted> {
    return this.requests.once(`choose ${id}`, body, async (record) => {
      let answer!: Accepted;
      const entry = await this.store.change(id, (draft) => {
        const next = pick(draft, body);
        if (next) this.begin(draft, next);
        answer = record(draft);
      });
      if (entry.project.running) this.queue.add(id);
      return answer;
    });
  }

  cancel(id: string, body: { requestId: string }): Promise<Accepted> {
    return this.requests.once(`cancel ${id}`, body, async (record) => {
      let answer!: Accepted;
      await this.store.change(id, (entry) => {
        const { project, work, events } = entry;
        const open = project.openEventId ? events[project.openEventId - 1] : undefined;
        if (open && open.type !== 'preview') {
          project.step = 'stopped';
          emit(entry, { type: 'answered', eventId: open.id, choice: null });
          stop(entry, 'cancelled', 'You stopped this. Nothing was installed.');
        } else if (project.running && work.next !== 'sign') {
          if (this.queue.drop(id)) {
            stop(entry, 'cancelled', 'You stopped this. Nothing was installed.');
          } else if (this.queue.running(id)) {
            emit(entry, { type: 'progress', text: 'Stopping' });
            this.queue.stop();
          }
        }
        answer = record(entry);
      });
      return answer;
    });
  }

  /** Only the cleaned copies are ever kept. One request at a time, because each needs a browser. */
  private async clean({ photos = [], text }: Said): Promise<Picture[]> {
    if (!text.trim()) throw new ApiError('bad_request', 'The text is empty.');
    if (!photos.length) return [];
    const work = this.photos.then(async () => {
      const cleaned = await cleanPhotos(
        photos.map((p) => ({ type: p.type, bytes: Buffer.from(p.data, 'base64') })),
        AbortSignal.timeout(45_000),
      );
      return Promise.all(
        cleaned.map(async ({ jpeg, width, height }, i) => ({
          fileId: await this.store.putFile(jpeg),
          width,
          height,
          description: `Photo ${i + 1}`,
        })),
      );
    });
    this.photos = work.catch(() => {});
    return work.catch((error) => {
      if (error instanceof BadPhoto) throw new ApiError('bad_request', error.message);
      throw error;
    });
  }

  private hear(entry: Entry, { text, about }: Said, photos: Picture[]) {
    entry.work.said.push({
      text,
      photos: photos.map((p) => p.fileId),
      ...(this.options.guard ? { unseen: true as const } : {}),
    });
    entry.work.spentUsd = 0;
    emit(entry, {
      type: 'said',
      from: 'person',
      text,
      ...(photos.length ? { photos } : {}),
      ...(about ? { about } : {}),
    });
  }

  /** Marks the project as running. The caller adds it to the queue once this is saved. */
  private begin(entry: Entry, next: Work['next']) {
    delete entry.work.building;
    entry.work.next = next;
    entry.project.running = true;
    if (this.queue.behind(entry.project.id))
      emit(entry, { type: 'progress', text: 'Waiting for another app to finish' });
  }

  private async turn(id: string, signal: AbortSignal): Promise<void> {
    const {
      events: { length: before },
      work: { totalUsd: paid = 0 },
    } = this.store.get(id);
    await this.work(id, signal);
    const { events, work } = this.store.get(id);
    const last = events
      .slice(before)
      .findLast((e) => e.type !== 'progress' && !(e.type === 'said' && e.from === 'person'));
    await this.options.traces?.end({
      outcome:
        this.queue.closing && last?.type !== 'preview'
          ? 'interrupted'
          : last?.type === 'stopped'
            ? last.reason
            : (last?.type ?? 'nothing'),
      message:
        last?.type === 'stopped' || last?.type === 'said'
          ? last.text
          : last?.type === 'question'
            ? last.problem
            : last?.type === 'ask'
              ? last.question
              : '',
      usd: (work.totalUsd ?? 0) - paid,
    });
  }

  /** Each build has a trace of its own. Everything before it is one conversation. */
  private async trace(id: string) {
    const entry = this.store.get(id),
      { next, runs, finished, attempt } = entry.work;
    const begins = finished || attempt !== undefined ? 'going on' : hasBase(entry) ? 'change' : 'first version';
    await this.options.traces?.begin(
      this.store.home(id),
      next === 'build' ? `build-${runs + 1}` : DESIGN_TRACE,
      next === 'build' ? begins : '',
    );
  }

  private async work(id: string, signal: AbortSignal): Promise<void> {
    try {
      const { work } = this.store.get(id),
        { next } = work;
      // Signing costs nothing, so an app that is already checked can still be handed over.
      if (next !== 'sign' && !this.spending.enough(work)) {
        await this.store.change(id, (entry) =>
          stop(
            entry,
            'limit',
            `This app has reached its limit of ${usd(this.options.mostUsd!)} for everything made for it, so nothing more was made.${entry.work.held ? ' The app you checked last can still be approved, which costs nothing.' : ''} The limit is set where the builder is started on your computer, with --most.`,
            true,
          ),
        );
        return;
      }
      if (next !== 'sign') await this.trace(id);
      // Each saves its result last. From then on the person may already have started something else.
      if (await this.doNext[next](id, signal)) return;
    } catch (error) {
      this.log(error);
    }
    if (this.queue.closing) return;
    await this.store.change(id, (entry) =>
      signal.aborted
        ? stop(entry, 'cancelled', 'You stopped this. Nothing was installed.')
        : stop(entry, 'failed', 'Something went wrong. Nothing was installed.'),
    );
  }

  private log(error: unknown, always = false) {
    // Work that ends because it was stopped has not gone wrong, by the person or by a shutdown. What then breaks under
    // it, such as a page that is closed in the middle of a drawing, fails with an error of its own and is no error either.
    if (error instanceof Error && error.name === 'AbortError') return;
    if (!always && this.queue.stopped) return;
    this.options.log?.(error instanceof Error ? (error.stack ?? error.message) : String(error));
  }
}
