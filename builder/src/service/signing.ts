import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { hashes } from '../app/source.ts';
import type { EventBody } from '../contract/events.ts';
import type { Version, Versions } from '../deliver/versions.ts';
import type { Conversation } from './conversation.ts';
import { listingOf } from './preview.ts';
import type { Log } from './progress.ts';
import { same, type Runs } from './runs.ts';
import { emit, saidBy, type Store } from './store.ts';

interface About {
  store: Store;
  versions: Versions;
  runs: Runs;
  /** Signs a finished version and returns the package's path. */
  sign: (version: Version) => Promise<string>;
  /** Left out when projects start without a designer. */
  conversation: Conversation | undefined;
  log: Log;
  /** Whether the service is being shut down. */
  closing: () => boolean;
}

/** Makes the app that the person approved into a version, signs it and hands it to the phone. */
export class Signing {
  private readonly about: About;

  constructor(about: About) {
    this.about = about;
  }

  async sign(id: string): Promise<boolean> {
    const { store, versions, runs, conversation, log } = this.about;
    const { work, project, events } = store.get(id);
    try {
      const app = await runs.held(id, work);
      const latest = await versions.latest(app.manifest.id);
      // A restart can come between keeping the version and signing it. The listing was approved with the preview,
      // against what the person had written by then. What they wrote since is about something else, so it is not
      // held against it. An app held from before this was noted is compared with what was said up to its preview.
      const shown = events.findLast((e) => e.type === 'preview' && e.version === work.held!.version)?.id ?? 0;
      const listed =
        work.held!.listed ?? !!listingOf(app, saidBy({ events: events.filter((e) => e.id <= shown) })).listing;
      const listing = listed ? listingOf(app, []).listing : undefined;
      const kept =
        latest?.number === app.manifest.versionCode && same(latest.web, hashes(app.web))
          ? latest
          : await versions.add(app, {
              after: project.version,
              ...(listing ? { listing } : {}),
              pictures: await runs.firstScreens(id, work),
            });
      const bytes = await readFile(await this.about.sign(kept));
      const drawn = work.held?.drawn ?? work.drawn;
      if (drawn) await conversation?.delivered(id, kept.number, drawn);
      const fileId = await store.putFile(bytes);
      const name =
        app.manifest.name
          .toLowerCase()
          .replace(/[^a-z0-9]+/g, '-')
          .replace(/^-|-$/g, '')
          .slice(0, 40) || 'app';
      const preview = events.findLast((e) => e.type === 'preview')!;
      await store.change(id, (entry) => {
        Object.assign(entry.project, { step: 'ready', running: false, appId: app.manifest.id, version: kept.number });
        // The limit for one app holds for its later versions too, so the total is kept.
        entry.work = {
          next: 'build',
          said: [],
          runs: work.runs,
          spentUsd: 0,
          appId: app.manifest.id,
          ...(work.totalUsd === undefined ? {} : { totalUsd: work.totalUsd }),
        };
        emit(entry, {
          type: 'ready',
          name: project.name,
          appId: app.manifest.id,
          version: kept.number,
          resetsAccess: preview.resetsAccess,
          package: {
            fileId,
            fileName: `${name}-${kept.number}.miniapp`,
            bytes: bytes.length,
            sha256: createHash('sha256').update(bytes).digest('hex'),
          },
        });
      });
    } catch (error) {
      if (this.about.closing()) throw error;
      log(error);
      // The app itself is fine, so the person can approve it again once the computer is set up.
      await store.change(id, (entry) => {
        const { id: _, at: __, step: ___, ...preview } = entry.events.findLast((e) => e.type === 'preview')!;
        entry.project.step = 'preview';
        emit(entry, { type: 'progress', text: "Signing didn't work on the computer. Nothing was installed." });
        emit(entry, preview as EventBody);
        entry.project.running = false;
      });
    }
    return true;
  }
}
