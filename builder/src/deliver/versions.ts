import { randomBytes } from 'node:crypto';
import { mkdir, mkdtemp, readdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { firstScreens, type CheckedApp, type Checked } from '../check/result.ts';
import { readScenarios, type Scenario } from '../browser/scenario.ts';
import type { Agreed } from '../check/agreed.ts';
import { AppChecker } from '../check/checker.ts';
import type { Saved } from '../check/trial.ts';
import { resetsAssistantAccess } from '../app/compat.ts';
import { LISTING, listingFile, readListing, type Listing } from '../app/listing.ts';
import type { AppDescription, Manifest } from '../app/manifest.ts';
import { collect, hashes, WIDGET, writeSource, type Source } from '../app/source.ts';
import { worldOf } from '../app/worlds.ts';
import type { Web } from '../app/bundle.ts';

/** A random ID, so that nothing about the person or their request is in it. */
export const newAppId = () => `dev.miniapp.made.a${randomBytes(6).toString('hex')}`;

export interface Version {
  number: number;
  manifest: Manifest;
  source: Source;
  /** Examples from this and every earlier version, for checking later ones. */
  samples: Saved;
  /** SHA-256 of each built file, as it was when it passed the checks. */
  web: Record<string, string>;
  /** Set when this version brought back an older one. */
  bringsBack?: number;
  /** How the app is shown and found. Missing when the build could not finish it; see `complete`. */
  listing?: Listing;
}
/** The first screen with example data, as the checks of that version saw it. */
export interface FirstScreens {
  light?: Uint8Array;
  dark?: Uint8Array;
}
const PICTURES = { light: 'first.png', dark: 'first-dark.png' } as const;
const COMPLETED = 'listing.json';

/** What a person should know about a new version before installing it. */
export interface Notice {
  resetsAccess: boolean;
}

/** Every finished version of the apps made on this computer: <folder>/<app>/<number>/. Nothing is ever changed or removed. */
export class Versions {
  private readonly folder: string;

  constructor(folder: string) {
    this.folder = folder;
  }

  async numbers(id: string): Promise<number[]> {
    const names = await readdir(this.home(id)).catch(() => []);
    return names
      .filter((n) => /^[1-9]\d*$/.test(n))
      .map(Number)
      .sort((a, b) => a - b);
  }

  async latest(id: string): Promise<Version | undefined> {
    const last = (await this.numbers(id)).at(-1);
    return last === undefined ? undefined : this.read(id, last);
  }

  async read(id: string, number: number): Promise<Version> {
    const folder = join(this.home(id), String(number));
    const about = JSON.parse(await readFile(join(folder, 'version.json'), 'utf8')) as Omit<Version, 'source'>;
    if (!about.listing) {
      const completed = await this.completed(folder);
      if (completed) about.listing = completed;
    }
    const { source, problems } = await collect(join(folder, 'source'), true);
    if (problems.length) throw new Error(`Version ${number} of ${id} is damaged: ${problems[0]!.message}`);
    // The next change starts from these files, so a listing that was completed later is among them.
    if (about.listing) source.set(LISTING, Buffer.from(listingFile(about.listing)));
    return { ...about, source };
  }

  /** What the widgets of all apps but one are, from the newest version of each. One that can't be read has nothing to say. */
  async worlds(except?: string): Promise<string[]> {
    const ids = (await readdir(this.folder).catch(() => [])).filter(
      (id) => id !== except && /^[a-z0-9]+(\.[a-z0-9]+)+$/.test(id),
    );
    const found = await Promise.all(
      ids.map(async (id) => {
        const last = (await this.numbers(id)).at(-1);
        const code =
          last === undefined
            ? undefined
            : await readFile(join(this.home(id), String(last), 'source', WIDGET)).catch(() => undefined);
        return code ? worldOf(new Map([[WIDGET, code]])) : undefined;
      }),
    );
    return [...new Set(found.filter((world) => world !== undefined))].sort();
  }

  /** The built files of a version, exactly as they passed the checks. */
  async web(version: Version): Promise<Web> {
    const web: Web = new Map();
    for (const path of Object.keys(version.web))
      web.set(path, await readFile(join(this.home(version.manifest.id), String(version.number), 'web', path)));
    if (Object.entries(hashes(web)).some(([path, hash]) => hash !== version.web[path])) {
      throw new Error(
        `Version ${version.number} of ${version.manifest.id} was changed after it passed the checks. Make it again.`,
      );
    }
    return web;
  }

  /** The pictures of a version's first screen, if its checks took them. */
  async pictures(version: Version): Promise<{ light?: Buffer; dark?: Buffer }> {
    const folder = join(this.home(version.manifest.id), String(version.number));
    const [light, dark] = await Promise.all(
      [PICTURES.light, PICTURES.dark].map((file) => readFile(join(folder, file)).catch(() => undefined)),
    );
    return { ...(light ? { light } : {}), ...(dark ? { dark } : {}) };
  }

  /**
   * Gives a finished version the listing its build could not finish. Nothing is built or checked again except the
   * listing itself, and the version is otherwise left as it is. `said` is what the person wrote, which it may not repeat.
   */
  async complete(id: string, number: number, text: string, said: string[]): Promise<{ problems: string[] }> {
    const version = await this.read(id, number);
    if (version.listing)
      return { problems: [`Version ${number} already has its listing. To change it, change the app.`] };
    const { examples } = JSON.parse(version.source.get('app.json')!.toString()) as AppDescription;
    const { listing, problems } = readListing(text, version.manifest, { examples, said });
    if (!listing) return { problems };
    // Written beside it and moved into place, so that a stop in the middle leaves no half of a file.
    const folder = join(this.home(id), String(number));
    const draft = join(folder, `.${COMPLETED}.${randomBytes(6).toString('hex')}`);
    try {
      await writeFile(draft, JSON.stringify(listing, null, 2) + '\n', { flag: 'wx' });
      await rename(draft, join(folder, COMPLETED));
    } finally {
      await rm(draft, { force: true });
    }
    return { problems: [] };
  }

  /** A listing that was completed later. One that can't be read, or is no listing, counts as none. */
  private async completed(folder: string): Promise<Listing | undefined> {
    try {
      const text = await readFile(join(folder, COMPLETED), 'utf8');
      const whole = JSON.parse(text) as Listing;
      return typeof whole.tagline === 'string' &&
        typeof whole.wish === 'string' &&
        Array.isArray(whole.asks) &&
        Array.isArray(whole.card?.words)
        ? whole
        : undefined;
    } catch {
      return undefined;
    }
  }

  /** The version that the next one is compared with. */
  private async before(id: string, after: number | null | undefined) {
    return after === undefined ? this.latest(id) : after === null ? undefined : this.read(id, after);
  }

  private next = async (id: string) => ((await this.numbers(id)).at(-1) ?? 0) + 1;

  /**
   * Adds a finished version. A half-written or second copy of a number can never appear.
   *
   * `after` names the version that people have, or null for none. It is the latest one when left out, but a
   * version that could not be signed was never on a phone.
   */
  async add(
    app: CheckedApp,
    options: { bringsBack?: number; after?: number | null; listing?: Listing; pictures?: FirstScreens } = {},
  ): Promise<Version & Notice> {
    const { manifest, web } = app;
    const { after, pictures = {}, ...about } = options;
    // A listing that was not approved is not kept in any form, so nothing can read it from the files later.
    const source = new Map(app.source);
    if (about.listing) source.set(LISTING, Buffer.from(listingFile(about.listing)));
    else source.delete(LISTING);
    const before = await this.before(manifest.id, after);
    if (manifest.versionCode !== (await this.next(manifest.id)))
      throw new Error('Another version of this app was finished first. Start the change again.');
    const version: Version = {
      number: manifest.versionCode,
      manifest,
      source,
      samples: merge(before?.samples ?? {}, app.description.examples),
      web: hashes(web),
      ...about,
    };
    const home = this.home(manifest.id);
    await mkdir(home, { recursive: true });
    const draft = await mkdtemp(join(home, '.draft-'));
    try {
      await writeSource(source, join(draft, 'source'));
      await writeWeb(web, join(draft, 'web'));
      const { source: _, ...rest } = version;
      await writeFile(join(draft, 'version.json'), JSON.stringify(rest, null, 2) + '\n');
      for (const look of ['light', 'dark'] as const)
        if (pictures[look]) await writeFile(join(draft, PICTURES[look]), pictures[look]);
      await rename(draft, join(home, String(version.number)));
    } catch (error) {
      await rm(draft, { recursive: true, force: true });
      throw error;
    }
    return { ...version, resetsAccess: !!before && resetsAssistantAccess(before.manifest, manifest) };
  }

  /** The checker for the next version of an app. It knows what earlier versions could save. */
  async checker(
    id: string,
    after?: number | null,
    agreed?: Agreed,
    said?: string[],
    goingBack = false,
  ): Promise<AppChecker> {
    const before = await this.before(id, after);
    return new AppChecker({
      identity: { id, versionCode: await this.next(id) },
      ...(before
        ? {
            earlier: {
              dataTypes: before.manifest.dataTypes,
              samples: before.samples,
              ...(goingBack ? {} : earlierScenarios(before)),
            },
          }
        : {}),
      ...(goingBack ? { goingBack } : {}),
      ...(agreed ? { agreed } : {}),
      ...(said ? { said } : {}),
    });
  }

  /**
   * Going back makes a new version from the old screen and tools. The data types stay as they are now, so
   * nothing saved since then is hidden. The old code must pass every check with today's data.
   */
  async goBack(
    id: string,
    number: number,
    signal?: AbortSignal,
  ): Promise<{ checked: Checked; version?: Version & Notice }> {
    const [now, old] = await Promise.all([this.latest(id), this.read(id, number)]);
    const read = (version: Version) => JSON.parse(version.source.get('app.json')!.toString()) as AppDescription;
    const current = read(now!),
      former = read(old);
    const description: AppDescription = {
      ...former,
      dataTypes: current.dataTypes,
      examples: { ...current.examples, ...former.examples },
      ...(current.recordsReason ? { recordsReason: current.recordsReason } : {}),
    };
    const source = new Map(old.source).set('app.json', Buffer.from(JSON.stringify(description, null, 2) + '\n'));
    // Going back gives up what was added since, on purpose. So the old code is held to today's saved data, and not to
    // what the latest version can do: its scenarios are not run, and what the old version replaced then stays replaced.
    const checked = await (await this.checker(id, undefined, undefined, undefined, true)).check(source, signal);
    if (!checked.app) return { checked };
    // Only the app is judged here. A version from before there were listings comes back without one.
    const judged: Checked = { ...checked, passed: true, problems: [] };
    // The old screen comes back, so what was said about it does too, if that was approved then and still fits the app.
    // Nothing is approved here for the first time, because what the person wrote is not known here.
    const listing = old.listing
      ? readListing(listingFile(old.listing), checked.app.manifest, {
          examples: checked.app.description.examples,
          said: [],
        }).listing
      : undefined;
    return {
      checked: judged,
      version: await this.add(checked.app, {
        bringsBack: number,
        pictures: firstScreens(checked.shots),
        ...(listing ? { listing } : {}),
      }),
    };
  }

  private home(id: string) {
    if (!/^[a-z0-9]+(\.[a-z0-9]+)+$/.test(id)) throw new Error('Not an app ID.');
    return join(this.folder, id);
  }
}

/** The scenarios a version passed, with the examples they were written for. A version that can't be read has none. */
function earlierScenarios(before: Version): { scenarios?: { list: Scenario[]; examples: Saved } } {
  try {
    const { scenarios } = readScenarios(before.source.get('scenario.json')?.toString() ?? '', before.manifest);
    const { examples } = JSON.parse(before.source.get('app.json')!.toString()) as AppDescription;
    return scenarios.length ? { scenarios: { list: scenarios, examples: examples ?? {} } } : {};
  } catch {
    return {};
  }
}

export async function writeWeb(web: Web, folder: string) {
  for (const [path, bytes] of web) {
    await mkdir(dirname(join(folder, path)), { recursive: true });
    await writeFile(join(folder, path), bytes);
  }
}

function merge(before: Saved, added: Saved): Saved {
  const all: Saved = { ...before };
  for (const [type, items] of Object.entries(added)) {
    const seen = new Set((all[type] ?? []).map((i) => JSON.stringify(i)));
    all[type] = [...(all[type] ?? []), ...items.filter((i) => !seen.has(JSON.stringify(i)))];
  }
  return all;
}
