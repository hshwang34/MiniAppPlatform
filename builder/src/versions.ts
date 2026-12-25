import { randomBytes } from 'node:crypto';
import { mkdir, mkdtemp, readdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import type { CheckedApp, Checked } from './checks.ts';
import { readScenarios, type Scenario } from './browser/scenario.ts';
import { AppChecker, type Agreed, type Saved } from './check.ts';
import { resetsAssistantAccess } from './compat.ts';
import type { AppDescription, Manifest } from './manifest.ts';
import { collect, hashes, writeSource, type Source } from './source.ts';
import type { Web } from './build.ts';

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
}

/** What a person should know about a new version before installing it. */
export interface Notice { resetsAccess: boolean }

/** Every finished version of the apps made on this computer: <folder>/<app>/<number>/. Nothing is ever changed or removed. */
export class Versions {
  private readonly folder: string;

  constructor(folder: string) {
    this.folder = folder;
  }

  async numbers(id: string): Promise<number[]> {
    const names = await readdir(this.home(id)).catch(() => []);
    return names.filter((n) => /^[1-9]\d*$/.test(n)).map(Number).sort((a, b) => a - b);
  }

  async latest(id: string): Promise<Version | undefined> {
    const last = (await this.numbers(id)).at(-1);
    return last === undefined ? undefined : this.read(id, last);
  }

  async read(id: string, number: number): Promise<Version> {
    const folder = join(this.home(id), String(number));
    const about = JSON.parse(await readFile(join(folder, 'version.json'), 'utf8')) as Omit<Version, 'source'>;
    const { source, problems } = await collect(join(folder, 'source'));
    if (problems.length) throw new Error(`Version ${number} of ${id} is damaged: ${problems[0]!.message}`);
    return { ...about, source };
  }

  /** The built files of a version, exactly as they passed the checks. */
  async web(version: Version): Promise<Web> {
    const web: Web = new Map();
    for (const path of Object.keys(version.web)) web.set(path, await readFile(join(this.home(version.manifest.id), String(version.number), 'web', path)));
    if (Object.entries(hashes(web)).some(([path, hash]) => hash !== version.web[path])) {
      throw new Error(`Version ${version.number} of ${version.manifest.id} was changed after it passed the checks. Make it again.`);
    }
    return web;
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
  async add(app: CheckedApp, options: { bringsBack?: number; after?: number | null } = {}): Promise<Version & Notice> {
    const { manifest, source, web } = app;
    const { after, ...about } = options;
    const before = await this.before(manifest.id, after);
    if (manifest.versionCode !== await this.next(manifest.id)) throw new Error('Another version of this app was finished first. Start the change again.');
    const version: Version = {
      number: manifest.versionCode, manifest, source, samples: merge(before?.samples ?? {}, app.description.examples), web: hashes(web), ...about,
    };
    const home = this.home(manifest.id);
    await mkdir(home, { recursive: true });
    const draft = await mkdtemp(join(home, '.draft-'));
    try {
      await writeSource(source, join(draft, 'source'));
      await writeWeb(web, join(draft, 'web'));
      const { source: _, ...rest } = version;
      await writeFile(join(draft, 'version.json'), JSON.stringify(rest, null, 2) + '\n');
      await rename(draft, join(home, String(version.number)));
    } catch (error) {
      await rm(draft, { recursive: true, force: true });
      throw error;
    }
    return { ...version, resetsAccess: !!before && resetsAssistantAccess(before.manifest, manifest) };
  }

  /** The checker for the next version of an app. It knows what earlier versions could save. */
  async checker(id: string, after?: number | null, agreed?: Agreed): Promise<AppChecker> {
    const before = await this.before(id, after);
    return new AppChecker({
      identity: { id, versionCode: await this.next(id) },
      ...(before ? { earlier: { dataTypes: before.manifest.dataTypes, samples: before.samples, ...earlierScenarios(before) } } : {}),
      ...(agreed ? { agreed } : {}),
    });
  }

  /**
   * Going back makes a new version from the old screen and tools. The data types stay as they are now, so
   * nothing saved since then is hidden. The old code must pass every check with today's data.
   */
  async goBack(id: string, number: number, signal?: AbortSignal): Promise<{ checked: Checked; version?: Version & Notice }> {
    const [now, old] = await Promise.all([this.latest(id), this.read(id, number)]);
    const read = (version: Version) => JSON.parse(version.source.get('app.json')!.toString()) as AppDescription;
    const current = read(now!), former = read(old);
    const description: AppDescription = {
      ...former, dataTypes: current.dataTypes, examples: { ...current.examples, ...former.examples },
      ...(current.recordsReason ? { recordsReason: current.recordsReason } : {}),
    };
    const source = new Map(old.source).set('app.json', Buffer.from(JSON.stringify(description, null, 2) + '\n'));
    const checked = await (await this.checker(id)).check(source, signal);
    return checked.app ? { checked, version: await this.add(checked.app, { bringsBack: number }) } : { checked };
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
