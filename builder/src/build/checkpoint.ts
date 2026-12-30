import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { z } from 'zod';
import { isAppFile, KIT, type Source } from '../app/source.ts';
import { firstShape, lockedShape, type Technical } from './technical.ts';

/** A build as it was the last time it was saved, so that the next one goes on from there. */
export interface Checkpoint {
  /** Missing while the agent hasn't changed anything yet. Then only the money is worth knowing. */
  files?: Source;
  /** How far these files were. `app`: the app passed its final check and only its widget was left. `whole`: both passed. */
  done?: 'app' | 'whole';
  /** What the builder handed in with its tests. */
  technical?: Technical;
  /** What the last check found. Files are also saved while they are written, so some of it may be mended already. */
  problems: string[];
  /** What the build had cost by then. */
  spentUsd: number;
}

const FILE = 'checkpoint.json';
const NEEDED = ['app.json', 'scenario.json', 'src/App.tsx', 'src/tools.ts'];
/** True when these files are an app that somebody can go on with. */
export const usable = (files: Source) => NEEDED.every((path) => files.has(path));

const shape = z.strictObject({
  files: z
    .record(
      z.string().refine((path) => isAppFile(path) && !path.startsWith(KIT)),
      z.base64(),
    )
    .optional(),
  done: z.enum(['app', 'whole']).optional(),
  // One from before the tests came first (D-110) has more parts, which nobody reads any more.
  technical: z.union([lockedShape, firstShape.strip()]).optional(),
  problems: z.array(z.string()),
  spentUsd: z.number().min(0),
});

/**
 * Keeps the newest state of one build in one file, which is replaced as a whole. So a crash leaves the state before or
 * the state after, and never half of one. A save that fails is no reason to end a build, so it is only passed over.
 */
export class Checkpoints {
  private readonly folder: string | undefined;
  private last: Promise<void> = Promise.resolve();

  constructor(folder: string | undefined) {
    this.folder = folder;
  }

  save({ files, ...rest }: Checkpoint): Promise<void> {
    const text = JSON.stringify({
      ...rest,
      ...(files
        ? { files: Object.fromEntries([...files].map(([path, bytes]) => [path, bytes.toString('base64')])) }
        : {}),
    });
    return this.next(async (path) => {
      await mkdir(dirname(path), { recursive: true });
      await writeFile(`${path}.new`, text, { mode: 0o600 });
      await rename(`${path}.new`, path);
    });
  }

  /** For work that nobody may go on with. */
  forget(): Promise<void> {
    return this.next((path) => rm(path, { force: true }));
  }

  private next(work: (path: string) => Promise<void>): Promise<void> {
    if (this.folder === undefined) return Promise.resolve();
    const path = join(this.folder, FILE);
    return (this.last = this.last.then(() => work(path)).catch(() => {}));
  }
}

/** What was saved of the build in `folder`, or nothing when there is none or it can't be trusted. */
export async function readCheckpoint(folder: string): Promise<Checkpoint | undefined> {
  try {
    const { files, done, technical, ...rest } = shape.parse(JSON.parse(await readFile(join(folder, FILE), 'utf8')));
    const source: Source | undefined =
      files && new Map(Object.entries(files).map(([path, text]) => [path, Buffer.from(text, 'base64')]));
    return {
      ...rest,
      ...(technical ? { technical } : {}),
      ...(source && usable(source) ? { files: source, ...(done ? { done } : {}) } : {}),
    };
  } catch {
    return undefined;
  }
}
