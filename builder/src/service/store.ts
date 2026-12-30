import { randomBytes } from 'node:crypto';
import { mkdir, readdir, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Uses } from '../app/catalog.ts';
import type { LayoutSketch } from '../mockup/design.ts';
import { replaceFile } from '../system/files.ts';
import type { Plan } from '../app/plan.ts';
import type { Technical } from '../build/technical.ts';
import type { About, EventBody, StudioEvent } from '../contract/events.ts';
import { ApiError, type Accepted, type Project } from './contract.ts';

/** What the service needs to go on with a project. The phone never sees this. */
export interface Work {
  /** What happens when it is this project's turn. */
  next: 'talk' | 'design' | 'build' | 'sign';
  /** What the designer hears when it is this project's turn. */
  talk?: { text: string; photos: string[]; about?: About; ready?: boolean; fresh?: boolean };
  /** The draft the person asked to have built, until the build takes it up. */
  agree?: { version: string; changes: string[] };
  /** The agreed design as a style sheet, which the build starts with. */
  design?: string;
  /** The draft that the app being built follows. */
  drawn?: string;
  /** What the person said since the last finished version. */
  said: {
    text: string;
    photos: string[] /** Not looked at by the safety check yet, so nobody else may hear it. */;
    unseen?: true;
  }[];
  plan?: Plan;
  /** A closer version of an impossible request that the person agreed to. */
  agreed?: string;
  /** What the person agreed that the app uses, for a build without a plan they approved. */
  uses?: Uses;
  sketches?: LayoutSketch[];
  layout?: LayoutSketch;
  /**
   * What the person chose after a failed check, and what was wrong. `asked` is the problem as the person was told it, so
   * that the same one is not asked the same way twice.
   */
  fix?: { choice: string; problems: string[]; asked?: string };
  /** Parts the person chose to leave out after they failed. Said with the next preview. */
  left?: string[];
  /** The app's ID, from the first build on. */
  appId?: string;
  runs: number;
  /** The builder's technical plan of a build that was not finished. It holds until the person asks for something else. */
  technical?: Technical;
  /** The run whose unfinished files the next one continues from. */
  attempt?: number;
  /**
   * That run's files passed every check, but the safety check could not be reached. `app`: only the app passed, and its
   * widget is still to be made. `more`: something new was asked since.
   */
  finished?: 'same' | 'more' | 'app';
  /** The run that is being built, until something else begins. After a crash, what it saved is found by this. `paid`: its cost was counted. */
  building?: { run: number; paid?: true };
  /** A checked app that waits for the person's approval. Hashes make sure that exactly this app is signed. `drawn` is the draft it was made from. A later draft may be agreed to, and fail, while this app still waits. */
  held?: {
    run: number;
    version: number;
    source: Record<string, string>;
    web: Record<string, string>;
    drawn?: string /** Whether its listing was approved with the preview. */;
    listed?: boolean;
  };
  spentUsd: number;
  /** Everything this project has cost, for all its drafts, builds and changes. */
  totalUsd?: number;
}

export interface Entry {
  project: Project;
  events: StudioEvent[];
  work: Work;
  /** Requests that were already done, so that a repeat gets the same answer. */
  requests: Record<string, { hash: string; answer: Accepted }>;
}

/** True when there is an app to change, so that no layout has to be picked. */
export const hasBase = ({ project, work }: Entry) => !!work.held || project.version !== null;

/** What the person wrote in this project. A listing may not repeat it. */
export const saidBy = ({ events }: Pick<Entry, 'events'>) =>
  events.flatMap((e) => (e.type === 'said' && e.from === 'person' ? [e.text] : []));

const FILE = /^f_[0-9a-f]{32}$/;
/** A younger file may belong to a request that is still being handled. */
const LOST_AFTER_MS = 3_600_000;

type Listener = (events: StudioEvent[]) => void;

/**
 * Projects, their events and their files. Each project is one file that is replaced as a whole, so a crash
 * leaves the old or the new state and never half of a change.
 */
export class Store {
  private readonly folder: string;
  private readonly entries = new Map<string, Entry>();
  private readonly listeners = new Map<string, Set<Listener>>();
  private last: Promise<unknown> = Promise.resolve();

  private constructor(folder: string) {
    this.folder = folder;
  }

  static async open(folder: string): Promise<Store> {
    const store = new Store(folder);
    for (const name of ['projects', 'files']) await mkdir(join(folder, name), { recursive: true, mode: 0o700 });
    for (const id of await readdir(join(folder, 'projects'))) {
      const text = await readFile(join(store.home(id), 'project.json'), 'utf8').catch(
        (error: NodeJS.ErrnoException) => {
          if (error.code === 'ENOENT') return undefined; // It ended before the project was saved.
          throw error;
        },
      );
      if (text) store.entries.set(id, JSON.parse(text) as Entry);
    }
    return store;
  }

  all(): readonly Entry[] {
    return [...this.entries.values()];
  }

  get(id: string): Readonly<Entry> {
    const entry = this.entries.get(id);
    if (!entry) throw new ApiError('not_found', 'There is no such project.');
    return entry;
  }

  home(id: string) {
    return join(this.folder, 'projects', id);
  }

  async create(entry: Entry): Promise<Entry> {
    await mkdir(this.home(entry.project.id), { mode: 0o700 });
    return this.turn(() => this.save(entry));
  }

  /** Makes one change at a time. If `work` throws, nothing is changed. Events are saved before anyone hears of them. */
  change(id: string, work: (entry: Entry) => void): Promise<Entry> {
    return this.turn(async () => {
      const entry = structuredClone(this.get(id)) as Entry;
      const before = entry.events.length;
      work(entry);
      if (!entry.project.running && entry.events.length > before) entry.events.at(-1)!.yourTurn = true;
      return this.save(entry);
    });
  }

  /** Calls `listener` with every event after `after`, now and later, until the returned function is called. */
  follow(id: string, after: number, listener: Listener): () => void {
    const { events } = this.get(id);
    if (events.length > after) listener(events.slice(after));
    const all = this.listeners.get(id) ?? new Set();
    this.listeners.set(id, all.add(listener));
    return () => void all.delete(listener);
  }

  async putFile(bytes: Uint8Array): Promise<string> {
    const id = `f_${randomBytes(16).toString('hex')}`;
    await writeFile(join(this.folder, 'files', id), bytes, { mode: 0o600, flag: 'wx' });
    return id;
  }

  async file(id: string): Promise<Buffer> {
    if (!FILE.test(id)) throw new ApiError('not_found', 'There is no such file.');
    return readFile(join(this.folder, 'files', id)).catch(() => {
      throw new ApiError('not_found', 'There is no such file.');
    });
  }

  /**
   * Deletes a project with everything only it uses: the conversation, photos, pictures, packages and unfinished
   * work. Finished versions belong to the app and stay. The service must not be running.
   */
  remove(id: string): Promise<void> {
    return this.turn(async () => {
      const files = filesOf(this.get(id));
      await rm(this.home(id), { recursive: true, force: true });
      this.entries.delete(id);
      const used = this.used();
      for (const file of files) if (!used.has(file)) await rm(join(this.folder, 'files', file), { force: true });
    });
  }

  /** Deletes older files that no project names, such as photos of a request that failed. */
  sweep(): Promise<void> {
    return this.turn(async () => {
      for (const file of await readdir(join(this.folder, 'files'))) {
        const path = join(this.folder, 'files', file);
        if (!FILE.test(file) || Date.now() - (await stat(path)).mtimeMs < LOST_AFTER_MS || this.used().has(file))
          continue;
        await rm(path, { force: true });
      }
    });
  }

  private used() {
    return new Set(this.all().flatMap(filesOf));
  }

  private turn<T>(work: () => Promise<T>): Promise<T> {
    const done = this.last.then(work);
    this.last = done.catch(() => {});
    return done;
  }

  private async save(entry: Entry): Promise<Entry> {
    const { id } = entry.project;
    const before = this.entries.get(id)?.events.length ?? 0;
    entry.project.lastEventId = entry.events.length;
    entry.project.updatedAt = new Date().toISOString();
    await replaceFile(join(this.home(id), 'project.json'), JSON.stringify(entry), { mode: 0o600 });
    this.entries.set(id, entry);
    const added = entry.events.slice(before);
    if (added.length) for (const listener of this.listeners.get(id) ?? []) listener(added);
    return entry;
  }
}

/** Every file an entry names, wherever that is. */
const filesOf = (entry: Entry) => JSON.stringify(entry).match(/f_[0-9a-f]{32}/g) ?? [];

/** Adds an event with the project's current step. Three kinds open a choice, and `answered` closes it. */
export function emit(entry: Entry, body: EventBody): StudioEvent {
  const event = {
    id: entry.events.length + 1,
    at: new Date().toISOString(),
    step: entry.project.step,
    ...body,
  } as StudioEvent;
  entry.events.push(event);
  if ('choices' in body) entry.project.openEventId = event.id;
  if (body.type === 'answered') entry.project.openEventId = null;
  return event;
}
