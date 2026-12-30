import { createHash } from 'node:crypto';
import { mkdir, readdir, readFile, rename, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { z } from 'zod';
import { planShape } from './plan.ts';
import { hashes, writeSource, type Source } from './source.ts';
import { technicalShape } from './technical.ts';

/** The steps of a build, in their order. A checkpoint is kept after each. */
export const STEPS = ['plan', 'app', 'proof', 'finish'] as const;
export type StepName = (typeof STEPS)[number];

const stateShape = z.strictObject({
  key: z.string(), step: z.enum(STEPS), at: z.string(),
  /** The plan, when nobody had agreed to one before the build. */
  plan: planShape.optional(),
  technical: technicalShape,
  /** How often the technical plan was written anew. It counts for the whole app and not for one try. */
  rewrites: z.number().int().min(0),
  notes: z.array(z.string()),
  spentUsd: z.number(),
  files: z.record(z.string(), z.string()),
});
export type State = z.infer<typeof stateShape>;
export interface Checkpoint { state: State; source: Source }

const VOID = 'void';

/** What a build was asked for. A checkpoint of anything else is never gone on from. */
export const keyOf = (...parts: unknown[]) => createHash('sha256').update(JSON.stringify(parts)).digest('hex');

/** Keeps the work as it is after a step. It gets its name last, so a half-written one is never found, and it is never changed. */
export async function keep(folder: string, source: Source, state: Omit<State, 'files' | 'at'>): Promise<void> {
  await mkdir(folder, { recursive: true });
  const number = String((await numbered(folder)).length + 1).padStart(2, '0');
  const making = join(folder, `.${number}`);
  await writeSource(source, join(making, 'source'));
  await writeFile(join(making, 'state.json'), JSON.stringify({ ...state, at: new Date().toISOString(), files: hashes(source) }, null, 1) + '\n');
  await rename(making, join(folder, `${number}-${state.step}`));
}

/** Nothing in these folders is gone on from: the app was turned away. */
export async function forget(folders: string[]): Promise<void> {
  for (const folder of folders) {
    await mkdir(folder, { recursive: true });
    await writeFile(join(folder, VOID), '');
  }
}

/** The newest checkpoint made for `key`, looking through the folders in their order. One that was damaged is passed over. */
export async function latest(folders: string[], key: string): Promise<Checkpoint | undefined> {
  for (const folder of folders) {
    if ((await readdir(folder).catch(() => [] as string[])).includes(VOID)) continue;
    for (const name of (await numbered(folder)).reverse()) {
      const found = await read(join(folder, name)).catch(() => undefined);
      if (found?.state.key === key) return found;
    }
  }
  return undefined;
}

const numbered = async (folder: string) => (await readdir(folder).catch(() => [] as string[])).filter((name) => /^\d{2}-/.test(name)).sort();

async function read(folder: string): Promise<Checkpoint | undefined> {
  const state = stateShape.parse(JSON.parse(await readFile(join(folder, 'state.json'), 'utf8')));
  // The names were written by this program. They are still held to what an app may have, by the hashes of what is read.
  const source: Source = new Map(await Promise.all(Object.keys(state.files).map(async (path) => [path, await readFile(join(folder, 'source', path))] as const)));
  return JSON.stringify(hashes(source)) === JSON.stringify(state.files) ? { state, source } : undefined;
}
