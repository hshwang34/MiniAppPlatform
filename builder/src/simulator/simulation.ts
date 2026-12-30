import { appendFile, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { CodingAgent } from '../agent/types.ts';
import type { Ai, Choice } from '../ai/ai.ts';
import type { Question as Asking } from '../app/catalog.ts';
import { instructions } from '../app/kit.ts';
import { collect } from '../app/source.ts';
import { BadPhoto, cleanPhotos } from '../browser/pictures.ts';
import { requestText } from '../build/request.ts';
import { runBuilder } from '../build/run.ts';
import type { StudioEvent } from '../contract/events.ts';
import { newAppId, Versions } from '../deliver/versions.ts';
import { MockupChat, type Round } from '../mockup/chat.ts';
import type { Offering, Preview } from '../mockup/glimpse.ts';
import { COLORS, designerRules, isLook, THEMES, type ColorName, type Look, type ThemeName } from '../mockup/looks.ts';
import type { App, Approved, Direction } from '../mockup/mockup.ts';
import { ABOUT, type Brief, type Question } from '../mockup/shapes.ts';
import { refusal, Unchecked, UNCHECKED, type Guard } from '../safety/guard.ts';
import { wordsParts } from '../safety/material.ts';
import { replaceFile } from '../system/files.ts';
import { OpenApps } from './open-apps.ts';
import { Refused } from './refused.ts';

/** One line of the conversation, as the person sees it. */
export interface Entry {
  who: 'you' | 'ai' | 'build';
  text: string;
  /** What the designer wants to know, offers, or is ready to have built. */
  ask?: Question;
  directions?: Direction[];
  /** Short things to say next. */
  ideas?: string[];
  ready?: { version: string; changes?: string[] };
  /** Drafts that this answer made. */
  versions?: string[];
  /** The finished app this build made. */
  built?: number;
  about?: string;
  photos?: number;
  /** Names of the same photos, once they can be seen. */
  pictures?: string[];
  problem?: boolean;
  /** Turned away by the safety check. */
  declined?: true;
  steps?: string[];
  /** Until something could be seen, and until it was done. */
  firstSeconds?: number;
  seconds?: number;
  usd?: number;
  model?: string;
}

export interface State {
  models: Choice[];
  draftModel: string;
  buildModel: string;
  themes: { id: ThemeName; name: string; feels: string; color: ColorName }[];
  colors: ColorName[];
  /** What the designer knows, and what is still open. */
  brief: { about: string; text?: string; guess?: boolean }[];
  /** When the round or build that is running began. */
  drawing?: number;
  building?: number;
  versions: {
    id: string;
    name: string;
    description: string;
    from?: string;
    look: Look;
    app?: App;
    screens: { id: string; title: string }[];
  }[];
  /** Still being written. `n` goes up each time more of it can be seen. */
  early: { id: string; name: string; say: string; n: number }[];
  offering?: Offering;
  /** What the designer already said in this round. */
  saying?: string;
  current?: string;
  built: { number: number; name: string }[];
  /** What the platform asks the person for one of the finished apps. The app itself draws none of it. */
  asking?: Asking & { number: number };
  log: Entry[];
  usd: number;
}

export interface SimulationOptions {
  ai: Ai;
  /** Makes the real app. */
  agent: CodingAgent;
  /** Holds the whole conversation, the finished apps and the notes. Continues what is there. */
  folder: string;
  draftModel: string;
  buildModel: string;
  /** US dollars for all drafts of one app. A build has its own limit. */
  limitUsd?: number;
  log?: (message: string) => void;
  /** The same safety check as in the product. */
  guard: Guard | null;
}

/** Turned away by the safety check, in the words the person reads. */
class Declined extends Error {}

const TEMPLATE = join(import.meta.dirname, '../../template');
const READY = 'I like it. Is everything good to go?';
const STILL_DRAWING = 'Wait for the current drawing, or stop it.',
  STILL_BUILDING = 'Wait for the current build, or stop it.';

/** Where someone is while they say or note something. */
interface Place {
  at?: string | undefined;
  screen?: string | undefined;
  part?: string | undefined;
}
export interface Words extends Place {
  text: string;
  about?: string | undefined;
  usingApp?: boolean | undefined;
  photos: { type: 'image/jpeg' | 'image/png' | 'image/webp'; data: string }[];
}

interface Running {
  since: number;
  stop: AbortController;
  done: Promise<void>;
}

/** What the page hears: the new state, or a message for one of the open apps. */
export interface Listener {
  state: (state: State) => void;
  push: (number: number, text: string) => void;
}

const secondsSince = (since: number) => Math.round((Date.now() - since) / 100) / 10;

/** One conversation with the designer, its builds and the finished apps, kept in a folder. */
export class Simulation {
  readonly listeners = new Set<Listener>();
  readonly apps: OpenApps;
  private readonly options: SimulationOptions;
  private readonly chat: MockupChat;
  private readonly versions: Versions;
  private readonly app: string;
  private readonly log: Entry[];
  private readonly built: { number: number; name: string }[];
  private draftModel: string;
  private buildModel: string;
  /** What builds and safety checks have cost. The chat counts its own. */
  private buildUsd: number;
  private drawing?: Omit<Running, 'done'>;
  private building?: Running;
  /** The latest round, until what came of it is saved. */
  private talking?: Promise<void>;
  /** What can be seen of the answer that is still being written. */
  private soon: { drafts: Map<string, Preview & { n: number }>; offering?: Offering; saying?: string } = {
    drafts: new Map(),
  };
  // One at a time, because a drawing, a build and a new look can end together. The conversation was paid for.
  private keeping: Promise<void> = Promise.resolve();

  private constructor(
    options: SimulationOptions,
    chat: MockupChat,
    versions: Versions,
    built: { number: number; name: string }[],
    old: { log: Entry[]; app: string; buildUsd: number },
  ) {
    [this.options, this.chat, this.versions, this.built] = [options, chat, versions, built];
    [this.log, this.app, this.buildUsd] = [old.log, old.app, old.buildUsd];
    [this.draftModel, this.buildModel] = [options.draftModel, options.buildModel];
    this.apps = new OpenApps((number) => versions.read(this.app, number), {
      changed: () => this.tell(),
      push: (number, text) => {
        for (const listener of this.listeners) listener.push(number, text);
      },
    });
  }

  /** Continues what is in the folder. */
  static async open(options: SimulationOptions): Promise<Simulation> {
    const { ai, folder, draftModel: model, limitUsd = 5 } = options;
    await mkdir(folder, { recursive: true, mode: 0o700 });
    const read = (name: string) => readFile(join(folder, name), 'utf8').catch(() => undefined);
    const saved = await read('conversation.json');
    const {
      log = [],
      app = newAppId(),
      buildUsd = 0,
    } = JSON.parse((await read('simulator.json')) ?? '{}') as { log?: Entry[]; app?: string; buildUsd?: number };
    const chat = new MockupChat({
      ai,
      model,
      limitUsd,
      ...(saved ? { saved } : {}),
      instructions: await designerRules(),
    });
    if (saved) chat.use(model);
    const versions = new Versions(join(folder, 'apps'));
    const built = await Promise.all(
      (await versions.numbers(app)).map(async (number) => ({
        number,
        name: (await versions.read(app, number)).manifest.name,
      })),
    );
    return new Simulation(options, chat, versions, built, { log, app, buildUsd });
  }

  get state(): State {
    const {
      chat,
      soon,
      apps: { asking },
    } = this;
    return {
      models: this.options.ai.choices(),
      draftModel: this.draftModel,
      buildModel: this.buildModel,
      themes: (Object.keys(THEMES) as ThemeName[]).map((id) => ({
        id,
        name: THEMES[id].name,
        feels: THEMES[id].feels,
        color: THEMES[id].color,
      })),
      colors: Object.keys(COLORS) as ColorName[],
      brief: Object.entries(ABOUT).map(([about, name]) => ({
        about: name,
        ...(chat.brief as Record<string, Brief['for']>)[about],
      })),
      ...(this.drawing ? { drawing: this.drawing.since } : {}),
      ...(this.building ? { building: this.building.since } : {}),
      versions: chat.versions.map(({ id, name, description, from, look, app, screens }) => ({
        id,
        name,
        description,
        look,
        ...(from ? { from } : {}),
        app,
        screens: screens.map((s) => ({ id: s.id, title: s.title })),
      })),
      early: [...soon.drafts.values()].map(({ id, name, say, n }) => ({ id, name, say, n })),
      ...(soon.offering ? { offering: soon.offering } : {}),
      ...(soon.saying ? { saying: soon.saying } : {}),
      ...(chat.current ? { current: chat.current.id } : {}),
      ...(asking ? { asking } : {}),
      built: this.built,
      log: this.log,
      usd: chat.spentUsd + this.buildUsd,
    };
  }

  /** What the person says goes to the designer. Refused at once when that can't be, and answered in the state later. */
  say(words: Words) {
    this.mayTalk(words.at);
    this.talking = this.round(words, false).catch((error) => this.failed(error));
  }

  /** The person says they are ready, and the designer answers with the check before the build. */
  ready(at: string) {
    this.mayTalk(at);
    this.talking = this.round({ text: READY, at, photos: [] }, true).catch((error) => this.failed(error));
  }

  async wear(at: string, theme: string, color: string) {
    if (this.drawing) throw new Refused(409, STILL_DRAWING);
    if (!this.chat.versions.some((v) => v.id === at) || !isLook({ theme, color }))
      throw new Refused(400, 'There is no such look or draft.');
    this.chat.wear(at, { theme, color });
    this.tell();
    await this.keep();
  }

  /** The person agreed to a draft. The build itself goes on after this returns. */
  async build(at: string) {
    const { chat, log, built } = this;
    if (this.building) throw new Refused(409, STILL_BUILDING);
    if (this.drawing) throw new Refused(409, STILL_DRAWING);
    this.face(at);
    const changes = built.length ? (log.findLast((e) => e.ready?.version === at)?.ready?.changes ?? []) : [];
    const said = [
      ...chat.said,
      ...(changes.length ? [`Agreed: this will be different in the app. ${changes.join(' ')}`] : []),
    ];
    const approved = await chat.submit(),
      { name } = chat.current!;
    // A second press can arrive during that wait, and each build costs money.
    if (this.building) throw new Refused(409, STILL_BUILDING);
    const entry: Entry = {
      who: 'build',
      text: built.length ? `Changing the app to ${at}, “${name}”` : `Building ${at}, “${name}”`,
      steps: [],
    };
    const stop = new AbortController(),
      since = Date.now();
    log.push(entry);
    this.building = {
      since,
      stop,
      done: this.make(said, approved, at, entry, { since, signal: stop.signal })
        .catch((error: unknown) => {
          this.failed(error);
          Object.assign(entry, { text: 'Something went wrong while making the app.', problem: true });
        })
        .then(async () => {
          delete this.building;
          this.tell();
          await this.keep();
        })
        .catch((error) => this.failed(error)),
    };
    this.tell();
  }

  stop(what: 'drawing' | 'building') {
    this[what]?.stop.abort();
  }

  use({ draft, build }: { draft?: string | undefined; build?: string | undefined }) {
    for (const id of [draft, build]) if (id) this.options.ai.model(id);
    if (draft) {
      if (this.drawing) throw new Refused(409, 'Wait for the current drawing.');
      this.chat.use(draft);
      this.draftModel = draft;
    }
    if (build) this.buildModel = build;
    this.tell();
  }

  /** Something the person noticed, for whoever works on the product. */
  async note({ text, at, screen, part }: Place & { text: string }) {
    const place = `${at ?? 'nothing drawn yet'}${screen ? `, screen ${screen}` : ''}${part ? `, part ${part}` : ''}`;
    await appendFile(this.file('notes.md'), `## ${new Date().toLocaleString('en-GB')}: ${place}\n\n${text}\n\n`, {
      mode: 0o600,
    });
  }

  /** A draft, also one that is still being written. */
  draft(id: string): Pick<Preview, 'name' | 'look' | 'screens' | 'css'> | undefined {
    return this.soon.drafts.get(id) ?? this.chat.versions.find((v) => v.id === id);
  }

  /** An idea the designer offered, in a line of the conversation or in the answer that is still being written. */
  direction(line: number | 'now', which: number): Direction | undefined {
    return (line === 'now' ? this.soon.offering?.directions : this.log[line]?.directions)?.[which];
  }

  photo(name: string): Promise<Buffer | undefined> {
    return readFile(this.file(`photos/${name}`)).catch(() => undefined);
  }

  /** The files of a finished app, as the phone gets them. */
  async web(number: number) {
    if (!this.built.some((b) => b.number === number)) return undefined;
    return this.versions.web(await this.versions.read(this.app, number));
  }

  async close() {
    this.drawing?.stop.abort();
    this.building?.stop.abort();
    // What is still being saved was paid for, and the program ends right after this.
    await Promise.all([this.talking, this.building?.done]);
    await this.keeping.catch(() => {});
  }

  failed(error: unknown) {
    this.options.log?.(error instanceof Error ? (error.stack ?? error.message) : String(error));
  }

  private mayTalk(at: string | undefined) {
    if (this.drawing) throw new Refused(409, STILL_DRAWING);
    this.face(at);
  }

  /** Tells the chat what the person has in front of them. */
  private face(id: string | undefined) {
    if (!id) return;
    if (!this.chat.versions.some((v) => v.id === id)) throw new Refused(400, `There is no draft ${id}.`);
    this.chat.look(id);
  }

  /** One round with the designer. The conversation gets what the person said at once, and the answer when it is there. */
  private async round(words: Words, wantsBuild: boolean) {
    const { log } = this,
      stop = new AbortController(),
      since = Date.now();
    this.drawing = { since, stop };
    // The conversation as Studio keeps it, so that the check judges the same thing here.
    const before = log.map(asEvent);
    const mine: Entry = {
      who: 'you',
      text: words.text,
      ...(words.about ? { about: words.about } : {}),
      ...(words.photos.length ? { photos: words.photos.length } : {}),
    };
    log.push(mine);
    this.tell();
    let entry: Entry;
    try {
      const photos = await this.photos(words, mine, since, stop.signal);
      if (!wantsBuild) await this.look(before, words.text, photos, stop.signal);
      entry = await this.answer(words, photos, wantsBuild, since, stop.signal);
    } catch (error) {
      const told =
        error instanceof BadPhoto || error instanceof Declined
          ? error.message
          : error instanceof Unchecked
            ? UNCHECKED
            : stop.signal.aborted
              ? 'Stopped. Nothing was changed.'
              : undefined;
      if (error instanceof Unchecked) this.buildUsd += error.costUsd;
      if (!told) this.failed(error);
      entry = {
        who: 'ai',
        text: told ?? 'Something went wrong. Nothing was changed.',
        problem: true,
        ...(error instanceof Declined ? { declined: true as const } : {}),
      };
    }
    log.push(entry);
    delete this.drawing;
    this.soon = { drafts: new Map() };
    this.tell();
    await this.keep();
  }

  /** Cleans the photos, and keeps them so that the page can show them. */
  private async photos({ photos }: Words, mine: Entry, since: number, signal: AbortSignal): Promise<Uint8Array[]> {
    if (!photos.length) return [];
    const clean = (
      await cleanPhotos(
        photos.map((p) => ({ type: p.type, bytes: Buffer.from(p.data, 'base64') })),
        signal,
      )
    ).map((p) => p.jpeg);
    if (clean.length) {
      await mkdir(this.file('photos'), { recursive: true, mode: 0o700 });
      mine.pictures = await Promise.all(
        clean.map(async (jpeg, i) => {
          const name = `${since}-${i}.jpg`;
          await writeFile(this.file(`photos/${name}`), jpeg, { mode: 0o600 });
          return name;
        }),
      );
      this.tell();
    }
    return clean;
  }

  /** The safety check looks at the words before the designer hears them. */
  private async look(before: StudioEvent[], text: string, photos: Uint8Array[], signal: AbortSignal) {
    if (!this.options.guard) return;
    const { verdict, costUsd } = await this.options.guard.look('words', wordsParts(before, text, photos), signal);
    this.buildUsd += costUsd;
    const no = refusal(verdict);
    if (no) throw new Declined(no);
  }

  private async answer(
    { text, screen, part, usingApp }: Words,
    photos: Uint8Array[],
    wantsBuild: boolean,
    since: number,
    signal: AbortSignal,
  ): Promise<Entry> {
    const { chat, soon, built } = this,
      on = chat.current?.screens.find((s) => s.id === screen);
    let first: number | undefined;
    const round = await chat.say(
      {
        text: text || (photos.length > 1 ? 'Look at these photos.' : 'Look at this photo.'),
        ready: wantsBuild,
        photos,
        ...(on ? { on: { screen: on.id, ...(part ? { part } : {}) } } : {}),
        ...(usingApp && built.length ? { usingApp } : {}),
      },
      {
        signal,
        onSay: (words) => {
          soon.saying = words;
          this.tell();
        },
        onOffer: (now) => {
          first ??= secondsSince(since);
          soon.offering = now;
          this.tell();
        },
        onShow: (preview) => {
          first ??= secondsSince(since);
          soon.drafts.set(preview.id, { ...preview, n: (soon.drafts.get(preview.id)?.n ?? 0) + 1 });
          this.tell();
        },
      },
    );
    const failed = ['limit', 'failed'].includes(round.outcome);
    return {
      who: 'ai',
      text: round.text,
      model: this.draftModel,
      usd: round.costUsd,
      seconds: secondsSince(since),
      ...(first !== undefined ? { firstSeconds: first } : {}),
      ...shownIn(round),
      ...(round.outcome === 'ready'
        ? { ready: { version: chat.current!.id, ...(round.changes ? { changes: round.changes } : {}) } }
        : {}),
      ...(failed || round.outcome === 'stopped' ? { problem: true } : {}),
      // The designer checks first, but the person can always build, even when the designer can't be reached.
      ...(wantsBuild && failed ? { ready: { version: chat.current!.id } } : {}),
    };
  }

  /** Makes the real app from a draft, or changes the one that exists. `entry` is its line in the conversation. */
  private async make(
    said: string[],
    approved: Approved,
    from: string,
    entry: Entry,
    { since, signal }: { since: number; signal: AbortSignal },
  ) {
    const { versions, app, built } = this,
      { agent, guard } = this.options,
      model = this.buildModel;
    const last = built.at(-1)?.number,
      latest = last ? await versions.read(app, last) : undefined;
    const report = await runBuilder({
      request: requestText(
        { said: said.map((text) => ({ text, photos: [] })), plan: approved.plan, layout: approved.layout },
        !!latest,
      ),
      plan: approved.plan,
      agent,
      model,
      instructions: await instructions('AGENT.md'),
      guard,
      checker: await versions.checker(app),
      hasEarlier: !!latest,
      start: new Map([
        ...(latest?.source ?? (await collect(TEMPLATE)).source),
        ['src/design.css', Buffer.from(approved.design)],
      ]),
      signal,
      keepIn: this.file(`builds/${new Date(since).toISOString().replaceAll(':', '-')}`),
      onProgress: (text) => {
        if (entry.steps!.at(-1) !== text) {
          entry.steps!.push(text);
          this.tell();
        }
      },
      accept: async (checked) => {
        const version = await versions.add(checked);
        entry.built = version.number;
        built.push({ number: version.number, name: version.manifest.name });
        this.chat.delivered(version.number, from);
      },
    });
    Object.assign(entry, {
      text: report.message,
      seconds: report.seconds,
      usd: report.estimatedCostUsd,
      model,
      ...(report.outcome === 'ready' ? {} : { problem: true }),
    });
    this.buildUsd += report.estimatedCostUsd;
  }

  private file(name: string) {
    return join(this.options.folder, name);
  }

  private tell() {
    if (!this.listeners.size) return;
    const now = this.state;
    for (const listener of this.listeners) listener.state(now);
  }

  private keep(): Promise<void> {
    return (this.keeping = this.keeping
      .catch(() => {})
      .then(async () => {
        if (!this.drawing) await replaceFile(this.file('conversation.json'), this.chat.save(), { mode: 0o600 });
        const { log, app, buildUsd } = this;
        await replaceFile(this.file('simulator.json'), JSON.stringify({ log, app, buildUsd }, null, 1), {
          mode: 0o600,
        });
      }));
  }
}

const asEvent = ({ who, text, declined }: Entry, id: number): StudioEvent => ({
  id,
  at: '',
  step: 'designing',
  ...(declined
    ? { type: 'stopped', reason: 'declined', text, stillWorks: null }
    : { type: 'said', from: who === 'you' ? 'person' : 'agent', text }),
});

/** What of a round the page shows beside its words. */
const shownIn = ({ versions, ask, directions, ideas }: Round): Partial<Entry> => ({
  ...(versions.length ? { versions: versions.map((v) => v.id) } : {}),
  ...(ask ? { ask } : {}),
  ...(directions ? { directions } : {}),
  ...(ideas ? { ideas } : {}),
});
