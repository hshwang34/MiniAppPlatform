import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { describeApp } from '../app/manifest.ts';
import { collect, hashes, writeSource, type Source } from '../app/source.ts';
import { readCheckpoint, type Checkpoint } from '../build/checkpoint.ts';
import { firstScreens, type CheckedApp, type Shot } from '../check/result.ts';
import { writeWeb, type Versions } from '../deliver/versions.ts';
import type { Entry, Store, Work } from './store.ts';

export const same = (a: Record<string, string>, b: Record<string, string>) =>
  JSON.stringify(Object.entries(a).sort()) === JSON.stringify(Object.entries(b).sort());

/** The next build goes on from what this one saved. */
export function keepTry(work: Work, run: number, { files, technical, done, problems }: Checkpoint) {
  if (technical) work.technical = technical;
  if (!files) return;
  work.attempt = run;
  work.fix = { choice: '', problems };
  delete work.finished;
  if (done) work.finished = done === 'whole' ? 'same' : 'app';
}

/** What the builds of a project leave in its folder: unfinished tries, and the checked app that waits for approval. */
export class Runs {
  private readonly store: Store;
  private readonly versions: Versions;
  /** What a new app starts from. */
  private readonly template: Source;

  constructor(store: Store, versions: Versions, template: Source) {
    [this.store, this.versions, this.template] = [store, versions, template];
  }

  /** Where one build of a project keeps what it made. */
  home(id: string, run: number): string {
    return join(this.store.home(id), 'runs', String(run));
  }

  /** The files of an unfinished attempt, if they can still be read. */
  async tried({ project, work }: Pick<Entry, 'project' | 'work'>): Promise<Source | undefined> {
    if (!work.attempt) return undefined;
    const run = this.home(project.id, work.attempt),
      saved = await readCheckpoint(run);
    if (saved?.files) return saved.files;
    // From before builds were saved while they ran.
    const { source, problems } = await collect(join(run, 'work'), false, false).catch(() => ({
      source: new Map(),
      problems: [true],
    }));
    return problems.length ? undefined : source;
  }

  /** What the agent starts from: an unfinished attempt, the app in the preview, the installed version or the template. */
  async base({ project, work }: Entry, unfinished = true): Promise<Source> {
    const tried = unfinished && (await this.tried({ project, work }));
    if (tried) return tried;
    if (work.held) return (await collect(join(this.home(project.id, work.held.run), 'source'), false, false)).source;
    return project.version ? (await this.versions.read(work.appId!, project.version)).source : this.template;
  }

  /** Keeps a checked app until the person decides. It is not a version yet, and it is not signed. */
  async hold(run: string, app: CheckedApp, shots: Shot[]) {
    await writeSource(app.source, join(run, 'source'));
    await writeWeb(app.web, join(run, 'web'));
    await mkdir(join(run, 'first'), { recursive: true });
    for (const [look, png] of Object.entries(firstScreens(shots)))
      await writeFile(join(run, 'first', `${look}.png`), png);
  }

  /** The app the person approved. Any change to it since the preview is refused. */
  async held(id: string, { held, appId }: Work): Promise<CheckedApp> {
    const run = this.home(id, held!.run);
    const { source } = await collect(join(run, 'source'), false, false);
    const web = new Map(
      await Promise.all(
        Object.keys(held!.web).map(async (path) => [path, await readFile(join(run, 'web', path))] as const),
      ),
    );
    if (!same(hashes(source), held!.source) || !same(hashes(web), held!.web))
      throw new Error('The app changed after its preview.');
    const { app, manifest } = describeApp(source.get('app.json')!.toString(), {
      id: appId!,
      versionCode: held!.version,
    });
    return { source, web, description: app!, manifest: manifest! };
  }

  /** The first screen of the app the person approved, in light and in dark, as far as they were kept. */
  async firstScreens(id: string, { held }: Work): Promise<{ light?: Buffer; dark?: Buffer }> {
    const first = (look: string) =>
      readFile(join(this.home(id, held!.run), 'first', `${look}.png`)).catch(() => undefined);
    const [light, dark] = [await first('light'), await first('dark')];
    return { ...(light ? { light } : {}), ...(dark ? { dark } : {}) };
  }
}
