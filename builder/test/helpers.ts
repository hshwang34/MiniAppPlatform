import { execFileSync } from 'node:child_process';
import { copyFile, mkdir, mkdtemp, realpath, rm, symlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { TestContext } from 'node:test';
import { collect, type Source } from '../src/app/source.ts';

export async function tempFolder(t: TestContext): Promise<string> {
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'builder-test-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  return folder;
}

export const template = async (): Promise<Source> => (await collect(join(import.meta.dirname, '../template'))).source;

export const withFiles = (source: Source, files: Record<string, string>): Source =>
  new Map([...source, ...Object.entries(files).map(([path, text]) => [path, Buffer.from(text)] as const)]);

/** The second part of a build, which asks for nothing but the widget. */
export const forWidget = (job: { request: string }) =>
  /^(Your folder holds a finished app|The app is done)/.test(job.request);
/** What an agent says before it draws OWN_WIDGET. */
export const OWN_WORLD = {
  best: 1,
  ideas: ['a red button', 'a paper boat', 'a tin drum'].map((world) => ({
    world,
    shows: 'It fills up with every item.',
  })),
};
export const ownWidget = async (h: {
  call(name: string, input?: unknown): Promise<unknown>;
  write(files: Record<string, string>): Promise<void>;
}) => {
  await h.call('choose_world', OWN_WORLD);
  await h.write(OWN_WIDGET);
};
/** Any widget but the one that every app starts with. */
export const OWN_WIDGET = {
  'src/Widget.tsx': 'export const world = "a red button";\nexport function Widget() { return <p>Own</p>; }',
};

const project = join(import.meta.dirname, '../..');

/** A copy of the project's signing tools, so the real key is never touched. */
export async function signingTools(t: TestContext, key = true) {
  const root = await tempFolder(t);
  await mkdir(join(root, 'tools'));
  await mkdir(join(root, 'schema'));
  for (const path of ['tools/package.mjs', 'tools/keygen.mjs', 'schema/manifest.schema.json'])
    await copyFile(join(project, path), join(root, path));
  await symlink(join(import.meta.dirname, '../node_modules'), join(root, 'node_modules'));
  if (key) execFileSync(process.execPath, [join(root, 'tools/keygen.mjs')], { stdio: 'ignore' });
  return root;
}
