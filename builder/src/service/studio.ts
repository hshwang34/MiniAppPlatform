import { createHash, randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { CodingAgent } from '../agent/types.ts';
import { BadPhoto, cleanPhotos, pngSize } from '../browser/pictures.ts';
import type { CheckedApp, Checker, Shot } from '../checks.ts';
import { resetsAssistantAccess } from '../compat.ts';
import { designApp } from '../design.ts';
import { describeApp, toolLabel, type BasicAction, type Manifest } from '../manifest.ts';
import type { Plan } from '../plan.ts';
import { LIMITS, runBuilder } from '../run.ts';
import { collect, hashes, writeSource, type Source } from '../source.ts';
import { newAppId, writeWeb, type Version, type Versions } from '../versions.ts';
import { ApiError, type Accepted, type Choice, type Choose, type EventBody, type Picture, type Said, type StopReason, type Step } from './contract.ts';
import { emit, type Entry, type Store, type Work } from './store.ts';

export interface StudioOptions {
  store: Store;
  versions: Versions;
  agent: CodingAgent;
  model: string;
  instructions: { design: string; build: string };
  /** What a new app starts from. */
  template: Source;
  /** Signs a finished version and returns the package's path. It runs only after the person approved the preview. */
  sign: (version: Version) => Promise<string>;
  /** Tests only. */
  checker?: (appId: string, delivered: number | null) => Promise<Checker>;
  /** For the person running the service. Never sent to the phone. */
  log?: (message: string) => void;
}

const MAX_WAITING = 10;
/** What the agent sees at once. Older photos were already used. */
const MAX_PHOTOS = 4;
const MAX_PROGRESS = 300;
const LEAVE = 'Leave the app as it is';
const HAS_VERSION = 'The version you have now still works.';

/** Leads each project from a request to a signed app, one project at a time. */
export class Studio {
  private readonly options: StudioOptions;
  private readonly store: Store;
  private readonly waiting: string[] = [];
  private readonly doing = new Map<string, { hash: string; answer: Promise<Accepted> }>();
  private photos: Promise<unknown> = Promise.resolve();
  private current?: { id: string; stop: AbortController; done: Promise<void> };
  private closing = false;

  constructor(options: StudioOptions) {
    this.options = options;
    this.store = options.store;
  }

  /** After a restart: an approved app is still signed, and any other work that was cut off is reported. */
  async resume() {
    for (const { project, work } of this.store.all()) {
      if (!project.running) continue;
      if (work.next === 'sign') this.enqueue(project.id);
      else await this.store.change(project.id, (entry) => stop(entry, 'interrupted', 'The computer stopped before this was finished. Send a message to go on.'));
    }
  }

  /** Stops the work and waits for its programs to end. The next start reports it as interrupted. */
  async close() {
    this.closing = true;
    this.current?.stop.abort();
    await this.current?.done;
  }

  start(body: Said): Promise<Accepted> {
    return this.once('start', body, async (record) => {
      if (this.waiting.length >= MAX_WAITING) throw new ApiError('too_many', 'Too many apps are waiting.');
      const photos = await this.clean(body);
      const id = `p_${randomBytes(8).toString('hex')}`;
      const now = new Date().toISOString();
      const entry: Entry = {
        project: {
          id, name: firstWords(body.text), step: 'described', running: false, openEventId: null, lastEventId: 0,
          appId: null, version: null, createdAt: now, updatedAt: now,
        },
        events: [], requests: {}, work: { next: 'design', said: [], runs: 0, spentUsd: 0 },
      };
      this.hear(entry, body, photos);
      this.begin(entry, 'design');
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
      const photos = await this.clean(body);
      let answer!: Accepted;
      await this.store.change(id, (entry) => {
        free(entry);
        const { project, work } = entry;
        project.step = 'described';
        if (project.openEventId) emit(entry, { type: 'answered', eventId: project.openEventId, choice: null });
        this.hear(entry, body, photos);
        // New words can change the plan, so the agent makes a new one. A picked layout stays.
        delete work.plan;
        delete work.fix;
        this.begin(entry, hasBase(entry) || work.layout ? 'build' : 'design');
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

  private hear(entry: Entry, { text }: Said, photos: Picture[]) {
    entry.work.said.push({ text, photos: photos.map((p) => p.fileId) });
    entry.work.spentUsd = 0;
    emit(entry, { type: 'said', from: 'person', text, ...(photos.length ? { photos } : {}) });
  }

  /** Marks the project as running. The caller adds it to the queue once this is saved. */
  private begin(entry: Entry, next: Work['next']) {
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
      for (const key of ['held', 'attempt', 'layout', 'sketches', 'plan', 'fix', 'agreed'] as const) delete work[key];
      // The events still show what was said, but the next build must not ask for it again.
      work.said = [];
      stop(entry, 'discarded', text);
    };
    if (open.type === 'layouts') {
      work.layout = work.sketches![open.choices.indexOf(picked)]!;
      delete work.sketches;
      go('building', 'build');
    } else if (open.type === 'preview') {
      if (choice === 'approve') go('approved', 'sign');
      else leave('This version was thrown away. Nothing was installed.');
    } else if (choice === 'no' || picked.label === LEAVE) {
      leave('Nothing was changed.');
    } else if (choice === 'yes') {
      work.agreed = work.plan!.summary;
      delete work.plan;
      go('described', hasBase(entry) || work.layout ? 'build' : 'design');
    } else {
      work.fix = { choice: picked.label, problems: work.fix?.problems ?? [] };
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
    try {
      const { next } = this.store.get(id).work;
      // Each saves its result last. From then on the person may already have started something else.
      if (await (next === 'design' ? this.design(id, signal) : next === 'build' ? this.build(id, signal) : this.sign(id))) return;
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
    const design = await designApp({
      request: requestText(work, false), photos: await this.photosOf(work), agent: this.options.agent, model: this.options.model,
      instructions: this.options.instructions.design, signal,
      onPlan: (plan) => void this.change(id, (entry) => showPlan(entry, plan)),
    });
    if (signal.aborted) return false;
    const pictures = await Promise.all(design.layouts.map((layout) => this.picture(layout.png, layout.description)));
    await this.store.change(id, (entry) => {
      const { project, work: now } = entry;
      now.spentUsd += design.costUsd;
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

  private async build(id: string, signal: AbortSignal): Promise<boolean> {
    const { versions } = this.options;
    const started = await this.store.change(id, ({ work }) => {
      work.runs++;
      work.appId ??= newAppId();
    });
    const { project, work } = started;
    const appId = work.appId!;
    const run = join(this.store.home(id), 'runs', String(work.runs));
    if (work.plan) await this.change(id, (entry) => { entry.project.step = 'building'; });
    await this.report(id, project.version || work.held ? 'Changing your app' : 'Building your app');
    let preview: ((entry: Entry) => void) | undefined;
    const report = await runBuilder({
      request: requestText(work, hasBase(started)), photos: await this.photosOf(work), ...(work.plan ? { plan: work.plan } : {}),
      agent: this.options.agent, model: this.options.model, instructions: this.options.instructions.build,
      start: await this.base(started), checker: await (this.options.checker ?? ((...about) => versions.checker(...about)))(appId, project.version),
      hasEarlier: project.version !== null, limits: { costUsd: LIMITS.costUsd - work.spentUsd }, signal, keepIn: run,
      onPlan: (plan) => void this.change(id, (entry) => {
        showPlan(entry, plan);
        entry.project.step = 'building';
      }),
      onProgress: (text) => void this.report(id, text),
      accept: async (app, _, shots) => { preview = await this.hold(run, app, shots, project.version); },
    });
    if (signal.aborted) return false;
    await this.store.change(id, (entry) => {
      const { project: now, work: next } = entry;
      next.spentUsd += report.estimatedCostUsd;
      if (preview) return preview(entry);
      if (refused(entry, report.plan)) return;
      if (report.outcome !== 'checks-failed' || !report.decision) return stop(entry, report.outcome === 'limit' ? 'limit' : 'failed', report.message);
      const { problem, question, stillWorks, fixes } = report.decision;
      now.step = 'building';
      next.attempt = next.runs;
      next.fix = { choice: '', problems: report.checks.at(-1)?.problems ?? [] };
      emit(entry, { type: 'question', problem, question, stillWorks, choices: fixes.map((label, i) => ({ id: `fix-${i + 1}`, label })) });
      now.running = false;
    });
    return true;
  }

  /** Keeps a checked app until the person decides. It is not a version yet, and it is not signed. */
  private async hold(run: string, app: CheckedApp, shots: Shot[], delivered: number | null) {
    await writeSource(app.source, join(run, 'source'));
    await writeWeb(app.web, join(run, 'web'));
    const pictures = await Promise.all(shots.slice(0, 8).map((shot) => this.picture(shot.png, shot.name)));
    const { manifest } = app;
    // Not the latest one, which may have failed to be signed and so never reached the phone.
    const before = delivered === null ? undefined : await this.options.versions.read(manifest.id, delivered);
    return (entry: Entry) => {
      const { project, work } = entry;
      delete work.attempt;
      delete work.fix;
      work.held = { run: work.runs, version: manifest.versionCode, source: hashes(app.source), web: hashes(app.web) };
      project.name = manifest.name;
      project.step = 'preview';
      emit(entry, {
        type: 'preview', name: manifest.name, version: manifest.versionCode, pictures, ...abilities(manifest),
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
      // A restart can come between keeping the version and signing it.
      const kept = latest?.number === app.manifest.versionCode && same(latest.web, hashes(app.web)) ? latest : await versions.add(app, { after: project.version });
      const bytes = await readFile(await this.options.sign(kept));
      const fileId = await this.store.putFile(bytes);
      const name = app.manifest.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 40) || 'app';
      const preview = events.findLast((e) => e.type === 'preview')!;
      await this.store.change(id, (entry) => {
        Object.assign(entry.project, { step: 'ready', running: false, appId: app.manifest.id, version: kept.number });
        entry.work = { next: 'build', said: [], runs: work.runs, spentUsd: 0, appId: app.manifest.id };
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
    const { source } = await collect(join(run, 'source'));
    const web = new Map(await Promise.all(Object.keys(held!.web).map(async (path) => [path, await readFile(join(run, 'web', path))] as const)));
    if (!same(hashes(source), held!.source) || !same(hashes(web), held!.web)) throw new Error('The app changed after its preview.');
    const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id: appId!, versionCode: held!.version });
    return { source, web, description: app!, manifest: manifest! };
  }

  /** What the agent starts from: an unfinished attempt, the app in the preview, the installed version or the template. */
  private async base({ project, work }: Entry): Promise<Source> {
    const run = (n: number, name: string) => join(this.store.home(project.id), 'runs', String(n), name);
    if (work.attempt) {
      const { source, problems } = await collect(run(work.attempt, 'work')).catch(() => ({ source: new Map(), problems: [true] }));
      if (!problems.length) return source;
    }
    if (work.held) return (await collect(run(work.held.run, 'source'))).source;
    return project.version ? (await this.options.versions.read(work.appId!, project.version)).source : this.options.template;
  }

  private async photosOf(work: Work): Promise<Uint8Array[]> {
    return Promise.all(work.said.flatMap((s) => s.photos).slice(-MAX_PHOTOS).map((file) => this.store.file(file)));
  }

  private async picture(png: Uint8Array, description: string): Promise<Picture> {
    return { fileId: await this.store.putFile(png), ...pngSize(png), description: description.slice(0, 300) };
  }

  private report(id: string, text: string) {
    const short = text.trim().slice(0, 300);
    return this.change(id, (entry) => {
      const last = entry.events.at(-1);
      const many = entry.events.length - (entry.events.findLast((e) => e.type === 'said')?.id ?? 0) > MAX_PROGRESS;
      if (short && !many && !(last?.type === 'progress' && last.text === short)) emit(entry, { type: 'progress', text: short });
    });
  }

  /** For news during a run. The order is kept, and a failure to save it must not end the run. */
  private change(id: string, work: (entry: Entry) => void) {
    return this.store.change(id, work).then(() => {}, (error) => this.log(error));
  }

  private log(error: unknown) {
    this.options.log?.(error instanceof Error ? error.stack ?? error.message : String(error));
  }
}

const PREVIEW: Choice[] = [{ id: 'approve', label: 'Approve' }, { id: 'discard', label: 'Discard' }];

/** True when there is an app to change, so that no layout has to be picked. */
const hasBase = ({ project, work }: Entry) => !!work.held || project.version !== null;

const same = (a: Record<string, string>, b: Record<string, string>) => JSON.stringify(Object.entries(a).sort()) === JSON.stringify(Object.entries(b).sort());

const firstWords = (text: string) => {
  const line = text.trim().split('\n')[0]!;
  return line.length <= 40 ? line : `${line.slice(0, 40).replace(/\s+\S*$/, '')}…`;
};

function stop(entry: Entry, reason: StopReason, text: string) {
  entry.project.step = 'stopped';
  entry.project.running = false;
  emit(entry, { type: 'stopped', reason, text: text.slice(0, 600), stillWorks: entry.project.version ? HAS_VERSION : null });
}

function showPlan(entry: Entry, plan: Plan) {
  entry.work.plan = plan;
  const { summary, assumptions, statements } = plan;
  emit(entry, { type: 'plan', summary, assumptions, statements });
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

function abilities({ dataTypes, tools }: Manifest) {
  return {
    stores: dataTypes.map(({ title, schema }) => ({ title, fields: Object.entries(schema.properties ?? {}).map(([name, field]) => field.title ?? name) })),
    tools: [
      ...dataTypes.flatMap(({ title, basicTools }) => (Object.keys(BASIC) as BasicAction[]).filter((a) => !basicTools || basicTools.includes(a))
        .map((action) => ({ title: `${BASIC[action][0]} ${title}`, description: BASIC[action][1](title), changes: action !== 'find' }))),
      ...tools.map((tool) => ({ title: toolLabel(tool), description: tool.description, changes: !tool.annotations.readOnlyHint })),
    ],
  };
}

/** What the coding agent reads first. */
export function requestText(work: Pick<Work, 'said' | 'layout' | 'plan' | 'fix' | 'agreed'>, change: boolean): string {
  const said = work.said.map((s) => s.text);
  const photos = work.said.flatMap((s) => s.photos).length;
  const { layout, plan, fix } = work;
  return [
    change ? 'Your folder holds the app as it is now. Change it as the person asks, and keep everything else.' : '',
    said.length > 1 ? `The person said, in this order:\n${said.map((text, i) => `${i + 1}. ${text}`).join('\n')}` : said[0] ?? '',
    photos ? `They added ${Math.min(photos, MAX_PHOTOS)} photos.` : '',
    work.agreed ? `Part of it is not possible. They agreed to this instead: ${work.agreed}` : '',
    layout ? `They picked the layout "${layout.name}": ${layout.description}\n\nHTML:\n${layout.html}${layout.css ? `\n\nCSS:\n${layout.css}` : ''}` : '',
    plan ? `The plan they have seen, so don't make another one:\n${plan.summary}\n${[...plan.assumptions.map((a) => `Assumed: ${a}`), ...plan.statements.map((s) => `Must be true: ${s}`)].map((l) => `- ${l}`).join('\n')}` : '',
    fix?.choice ? `The last try failed these checks:\n${fix.problems.join('\n')}\n\nThe person chose: ${fix.choice}. Your folder holds that try.` : '',
  ].filter(Boolean).join('\n\n');
}
