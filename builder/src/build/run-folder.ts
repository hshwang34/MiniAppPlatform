import { cp, mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { collectLive, hashes, KIT, writeSource, type Problem, type Source } from '../app/source.ts';
import { Checkpoints, readCheckpoint, usable, type Checkpoint } from './checkpoint.ts';
import type { Costs } from './costs.ts';
import type { Report } from './report.ts';

/** Says which files an app is made of. Two apps with the same text here are the same app. The kit is ours and not counted. */
export const fingerprint = (source: Source) =>
  JSON.stringify(hashes(new Map([...source].filter(([path]) => !path.startsWith(KIT)))));

interface About {
  /** What the agent starts from. */
  start: Source;
  /** Where the files and the report stay when the run is over. */
  keepIn: string | undefined;
  report: Report;
  costs: Costs;
  /** The tests that are locked by now. */
  locked: () => Source | undefined;
}

/** The folder in which one app is made, and what stays of it. */
export class RunFolder {
  /** Where the agent works. */
  readonly work: string;
  private readonly folder: string;
  private readonly about: About;
  private readonly saves: Checkpoints;
  private readonly atStart: string;
  /** How far the build was when it was last saved. */
  private point: Checkpoint = { problems: [], spentUsd: 0 };

  private constructor(folder: string, about: About) {
    [this.folder, this.work, this.about] = [folder, join(folder, 'work'), about];
    this.saves = new Checkpoints(about.keepIn);
    this.atStart = fingerprint(about.start);
  }

  static async create(about: About): Promise<RunFolder> {
    // Outside the home folder, because the agent sees this path and it would hold the person's user name.
    return new RunFolder(await mkdtemp(join(await realpath(tmpdir()), 'miniapp-run-')), about);
  }

  /** An app's own source never holds the kit, so it is added here. */
  async fill(kit: Source): Promise<void> {
    await writeSource(new Map([...this.about.start, ...kit]), this.work);
  }

  /** What the agent has written by now. It may be in the middle of a file, and then there is nothing to save. */
  async written(): Promise<Source | undefined> {
    const { source, problems } = await this.copy();
    return problems.length ? undefined : source;
  }

  private copy(): Promise<{ source: Source; problems: (Problem | true)[] }> {
    // A folder that can't be read just now is no reason to end a build.
    return collectLive(this.work, undefined, false).catch(() => ({
      source: new Map() as Source,
      problems: [true as const],
    }));
  }

  /** Saves how far the build is, and only what is new. Files that are still what it started from are not worth keeping. */
  async save(news: Partial<Omit<Checkpoint, 'spentUsd' | 'technical'>> = {}): Promise<void> {
    const { report, costs, locked } = this.about;
    // The locked files are saved as they were locked, whatever is in the folder.
    const now = news.files && new Map([...news.files, ...(locked() ?? [])]);
    const files = now && usable(now) && fingerprint(now) !== this.atStart ? now : this.point.files;
    this.point = {
      ...this.point,
      ...news,
      ...(files ? { files } : {}),
      ...(report.technical ? { technical: report.technical } : {}),
      spentUsd: costs.totalUsd,
    };
    if (!files) delete this.point.files;
    await this.saves.save(this.point);
  }

  /** A crash must not make what was paid for look free, nor lose what was written since the last check. */
  async saveIfPaid(): Promise<void> {
    if (this.about.costs.totalUsd <= this.point.spentUsd) return;
    const files = await this.written();
    await this.save(files ? { files } : {});
  }

  /** Once tests are locked. They are worth saving also while there is no other file. */
  async saveLocked(): Promise<void> {
    await this.save({ files: (await this.written()) ?? this.point.files ?? this.about.start });
  }

  /** For an app that was right when it was saved and is not now. */
  notDone(): void {
    delete this.point.done;
  }

  /** Keeps what is worth keeping and removes the folder, whatever goes wrong: the caller still needs the report. */
  async close(): Promise<void> {
    try {
      await this.keep();
    } finally {
      await rm(this.folder, { recursive: true, force: true });
    }
  }

  private async keep(): Promise<void> {
    const { keepIn, report } = this.about;
    if (!keepIn) return;
    if (report.outcome === 'declined' || report.outcome === 'not-possible') await this.saves.forget();
    else {
      // The agent may have written more since the last check, and nothing writes there any more.
      await this.save({ files: (await this.copy()).source });
      if ((await readCheckpoint(keepIn))?.files) report.saved = true;
    }
    await mkdir(keepIn, { recursive: true });
    await cp(this.work, join(keepIn, 'work'), { recursive: true, verbatimSymlinks: true });
    await writeFile(join(keepIn, 'report.json'), JSON.stringify(report, null, 2) + '\n');
  }
}
