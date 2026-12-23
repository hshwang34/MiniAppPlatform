import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { TestContext } from 'node:test';
import { collect, type Source } from '../src/source.ts';

export async function tempFolder(t: TestContext): Promise<string> {
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'builder-test-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  return folder;
}

export const template = async (): Promise<Source> => (await collect(join(import.meta.dirname, '../template'))).source;

export const withFiles = (source: Source, files: Record<string, string>): Source =>
  new Map([...source, ...Object.entries(files).map(([path, text]) => [path, Buffer.from(text)] as const)]);
