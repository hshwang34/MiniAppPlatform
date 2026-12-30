import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { drawScreens } from '../browser/pictures.ts';
import { MAX_PHOTOS } from '../build/request.ts';
import type { DraftScreen, EventBody, Picture } from '../contract/events.ts';
import { dressed } from '../mockup/looks.ts';
import type { Direction, Version as Draft } from '../mockup/mockup.ts';
import type { Designer, Designers } from '../mockup/scripted.ts';
import { replaceFile } from '../system/files.ts';
import type { FirstLook } from './first-look.ts';
import { keepPicture } from './pictures.ts';
import type { Log, Progress } from './progress.ts';
import { showRound, type Ideas, type ShownDraft } from './round.ts';
import type { Spending } from './spending.ts';
import type { Store } from './store.ts';
import { changesRead } from './words.ts';

/** The person's words and photos, as the designer keeps them. It stays in the project's private folder. */
const CONVERSATION = 'conversation.json';

interface About {
  store: Store;
  designers: Designers;
  firstLook: FirstLook;
  progress: Progress;
  spending: Spending;
  log: Log;
}

/** The talk with the designer, which shapes an app before anything is built. Each project has its own designer. */
export class Conversation {
  private readonly about: About;
  private readonly sessions = new Map<string, Promise<Designer>>();

  constructor(about: About) {
    this.about = about;
  }

  /** The draft with this name, or without one the draft in front. Nothing when there is no such draft. */
  async draftId(id: string, wanted?: string): Promise<string | undefined> {
    const session = await this.session(id),
      version = wanted ?? session.current?.id;
    return session.versions.find((v) => v.id === version)?.id;
  }

  /** One round with the designer. What it wrote reaches the phone only as plain words, pictures and rectangles. */
  async talk(id: string, signal: AbortSignal): Promise<boolean> {
    const { store, spending, progress } = this.about;
    const { work, project, events } = store.get(id);
    const { about, ready = false, fresh = false } = work.talk!;
    // Messages that wait because the safety check could not be reached are heard with this one.
    const waiting = ready || fresh ? [] : work.said.filter((s) => s.unseen),
      picked = !waiting.length;
    const text = picked ? work.talk!.text : waiting.map((s) => s.text).join('\n\n');
    const photos = picked ? work.talk!.photos : waiting.flatMap((s) => s.photos).slice(-MAX_PHOTOS);
    // Before the designer hears it: what it has heard once would stay in its memory.
    if (!ready && !fresh && !(await this.about.firstLook.mayGoOn(id, signal, picked ? text : undefined)))
      return !signal.aborted;
    const session = await this.session(id);
    session.allow(spending.left(store.get(id).work));
    await progress.report(
      id,
      ready ? 'Checking the draft' : session.versions.length ? 'Drawing' : 'Thinking about your app',
    );
    if (about) session.look(about.version);
    const last = (type: EventBody['type']) => events.findLast((e) => e.type === type)?.id ?? 0;
    const usingApp = project.version !== null && !about && last('ready') > last('draft');
    const screen = session.current?.screens.find((s) => s.id === about?.screen);
    const round = await session.say(
      {
        text,
        photos: await Promise.all(photos.map((file) => store.file(file))),
        photoNames: photos,
        ready,
        ...(fresh ? { fresh } : {}),
        ...(screen ? { on: { screen: screen.id, ...(about?.part ? { part: about.part } : {}) } } : {}),
        ...(usingApp ? { usingApp } : {}),
      },
      { signal },
    );
    await this.keep(id, session);
    await spending.paid(id, round.costUsd);
    if (signal.aborted || round.outcome === 'stopped') return false;
    const drafts = await Promise.all(round.versions.map((version) => this.draft(version)));
    const ideas = await this.ideas(round.directions ?? [], round.pictures ?? [], signal);
    if (signal.aborted) return false;
    await store.change(id, (entry) => showRound(entry, { round, session, drafts, ideas, ready }));
    return true;
  }

  /** Takes the agreed draft as the plan, the layout and the design that the build starts from. */
  async submit(id: string) {
    const {
      work: { agree },
      events,
    } = this.about.store.get(id);
    if (!agree) return;
    const session = await this.session(id);
    session.look(agree.version);
    const changes = changesRead(events, agree.changes);
    const said = [
      ...session.said,
      ...(changes.length ? [`Agreed: this will be different in the app. ${changes.join(' ')}`] : []),
    ];
    // Not every photo they ever sent: one that came with a cancelled wish, or with a draft they left, is not part of it.
    const photos = session.photoNames;
    const approved = await session.submit();
    await this.keep(id, session);
    await this.about.store.change(id, ({ work }) => {
      work.said = (said.length ? said : ['Build the app as it was drawn.']).map((text, i) => ({
        text,
        photos: i ? [] : photos,
      }));
      Object.assign(work, {
        plan: approved.plan,
        layout: approved.layout,
        design: approved.design,
        drawn: agree.version,
      });
      // This agreement is the latest word. What was left out or agreed to in an earlier try no longer counts.
      for (const key of ['agree', 'agreed', 'left', 'fix', 'uses', 'technical'] as const) delete work[key];
    });
  }

  /** What the person asked for was turned away, so the designer lets go of it. */
  async leave(id: string) {
    const session = await this.session(id);
    session.leave();
    await this.keep(id, session);
  }

  /** The app that was made from this draft is finished. */
  async delivered(id: string, version: number, draft: string) {
    const session = await this.session(id);
    session.delivered(version, draft);
    await this.keep(id, session);
  }

  private session(id: string): Promise<Designer> {
    let session = this.sessions.get(id);
    if (!session) {
      session = readFile(join(this.about.store.home(id), CONVERSATION), 'utf8')
        .catch(() => undefined)
        .then((saved) => this.about.designers(saved));
      this.sessions.set(id, session);
      session.catch(() => this.sessions.delete(id));
    }
    return session;
  }

  private async keep(id: string, session: Designer) {
    await replaceFile(join(this.about.store.home(id), CONVERSATION), session.save(), { mode: 0o600 });
  }

  /** A draft as the phone gets it: one picture for each screen, and where its parts are. Never its markup. */
  private async draft(version: Draft): Promise<ShownDraft> {
    const screens: DraftScreen[] = [];
    for (const [i, screen] of version.screens.slice(0, 8).entries()) {
      const picture = await keepPicture(
        this.about.store,
        version.sharp?.[i] ?? version.pictures[i]!,
        `${version.name}: ${screen.title}`,
      );
      const seen = new Set<string>();
      // The rectangles were measured on the sharp picture. Without it there is nothing they fit.
      const parts = (version.sharp ? (version.parts?.[i] ?? []) : []).filter(
        (p) => p.x + p.width <= picture.width && p.y + p.height <= picture.height && !seen.has(p.id) && seen.add(p.id),
      );
      screens.push({ id: screen.id, title: screen.title.slice(0, 80), picture, parts });
    }
    return {
      version: version.id,
      from: version.from ?? null,
      name: version.name.slice(0, 80),
      description: version.description.slice(0, 300),
      screens,
    };
  }

  /** Up to three ideas as pictures, which is what the phone shows. `rest` has the others, so that they are not lost. */
  private async ideas(directions: Direction[], made: Buffer[], signal: AbortSignal): Promise<Ideas> {
    const drawn: { name: string; description: string; picture: Picture }[] = [],
      rest: Direction[] = [];
    for (const [i, direction] of directions.entries()) {
      if (drawn.length === 3) {
        rest.push(direction);
        continue;
      }
      const png = made[i] ?? (await this.drawn(direction, signal));
      if (png)
        drawn.push({
          name: direction.name.slice(0, 80),
          description: direction.idea.slice(0, 300),
          picture: await keepPicture(this.about.store, png, `${direction.name}: ${direction.idea}`),
        });
      else rest.push(direction);
    }
    return { drawn, rest };
  }

  private async drawn(direction: Direction, signal: AbortSignal): Promise<Buffer | undefined> {
    const css = await dressed({ css: direction.css ?? '' }, direction.look);
    try {
      const { sharp, pictures } = await drawScreens([{ id: 'idea', html: direction.html }], css, signal);
      return sharp[0] ?? pictures[0];
    } catch (error) {
      this.about.log(error);
      return undefined;
    }
  }
}
