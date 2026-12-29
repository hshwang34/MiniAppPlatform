import { glob, readFile, readdir, stat } from 'node:fs/promises';
import { basename, dirname, join, relative, resolve } from 'node:path';
import type { Web } from '../build.ts';
import type { Saved } from '../check.ts';
import { describeApp, type Manifest } from '../manifest.ts';
import { collect, type Source } from '../source.ts';
import { build } from './faults.ts';

/** A finished app, as it is on the disk. */
export interface Subject {
  /** Short, and safe as a file name. */
  id: string;
  name: string; where: string; source: Source; manifest: Manifest; examples: Saved; web: Web;
  /** What the person agreed to. `guessed`: nobody kept it, so it was taken from the app's own words. */
  promises: string[]; guessed: boolean; summary: string;
}

const there = (path: string) => stat(path).then(() => true, () => false);
async function readWeb(folder: string): Promise<Web> {
  const web: Web = new Map();
  for (const entry of await readdir(folder, { recursive: true, withFileTypes: true })) {
    if (entry.isFile()) web.set(relative(folder, join(entry.parentPath, entry.name)), await readFile(join(entry.parentPath, entry.name)));
  }
  return web;
}

interface Agreed { statements: string[]; summary: string }
const agreedIn = (value: unknown): Agreed | undefined => {
  const plan = value as Partial<Agreed> | undefined;
  return Array.isArray(plan?.statements) && plan.statements.length ? { statements: plan.statements, summary: plan.summary ?? '' } : undefined;
};
/** The last plan the person said yes to: a later one may be a draft that was never built. */
export function agreedPlan(project: unknown): Agreed | undefined {
  const { events = [], work = {} } = project as { events?: { type: string; id: number; eventId?: number; choice?: string }[]; work?: { plan?: unknown } };
  const ready = events.findLastIndex((e) => e.type === 'ready');
  const before = events.slice(0, ready < 0 ? undefined : ready).filter((e) => agreedIn(e));
  return agreedIn(before.at(-1)) ?? agreedIn(work.plan);
}

/** Looks for the project of an app near its versions: in the Studio's folder and in those of `npm run make`. */
async function planOf(appId: string, builder: string): Promise<Agreed | undefined> {
  for (const pattern of ['.studio/projects/*/project.json', '.made/*/studio/projects/*/project.json']) {
    for await (const file of glob(pattern, { cwd: builder })) {
      const text = await readFile(join(builder, file), 'utf8').catch(() => '');
      if (!text.includes(appId)) continue;
      const project = JSON.parse(text) as { project?: { appId?: string } };
      if (project.project?.appId === appId) return agreedPlan(project);
    }
  }
  return undefined;
}

/**
 * Finds an app by its folder: a kept version, the app above it (then its newest version), an app of a benchmark run, or
 * plain files. `plan` names a project.json or handed.json when it is somewhere else.
 */
export async function findApp(path: string, plan?: string): Promise<Subject> {
  let where = resolve(path);
  if (!await there(join(where, 'app.json')) && !await there(join(where, 'source')) && !await there(join(where, 'app'))) {
    const newest = (await readdir(where).catch(() => [])).filter((n) => /^[1-9]\d*$/.test(n)).map(Number).sort((a, b) => b - a)[0];
    if (newest === undefined) throw new Error(`${path} holds no app.`);
    where = join(where, String(newest));
  }
  const inside = (await there(join(where, 'source'))) ? 'source' : (await there(join(where, 'app', 'app.json'))) ? 'app' : '.';
  const { source, problems } = await collect(join(where, inside), true);
  if (problems.length) throw new Error(`${path}: ${problems[0]!.message}`);
  const text = source.get('app.json')?.toString() ?? '';
  const kept = JSON.parse(await readFile(join(where, inside === 'source' ? 'version.json' : 'manifest.json'), 'utf8').catch(() => 'null')) as { manifest?: Manifest } & Manifest | null;
  const keptManifest = kept?.manifest ?? (kept?.dataTypes ? kept : undefined);
  const described = describeApp(text, { id: keptManifest?.id ?? 'dev.miniapp.made.quality', versionCode: keptManifest?.versionCode ?? 1 });
  // An older app may break a rule of today. What was signed then is still what people have.
  const manifest = keptManifest ?? described.manifest;
  if (!manifest) throw new Error(`${path}: ${described.problems[0]}`);
  const app = JSON.parse(text) as { examples?: Saved; about?: string };
  let web: Web | string = await there(join(where, 'web', 'index.html')) ? await readWeb(join(where, 'web')) : await build(source, manifest);
  if (typeof web === 'string') throw new Error(`${path} can't be built: ${web}`);

  const near = plan ?? ((await there(join(where, 'handed.json'))) ? join(where, 'handed.json') : undefined);
  const read = near ? JSON.parse(await readFile(near, 'utf8')) as { plan?: unknown } : undefined;
  const agreed = read ? agreedIn(read.plan) ?? agreedPlan(read) : inside === 'source' ? await planOf(manifest.id, resolve(where, '../../..')) : undefined;
  if (near && !agreed) throw new Error(`${near} holds no plan with statements.`);
  // The names of the builder's own tests say what it believed it promised. That is the best there is without a plan.
  const names = agreed ? [] : ((JSON.parse(source.get('scenario.json')?.toString() ?? '{}') as { scenarios?: { name: string }[] }).scenarios ?? []).map((s) => s.name).slice(0, 8);
  const id = `${manifest.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'app'}-${inside === 'source' ? `${manifest.id.slice(-5)}-${basename(where)}` : basename(inside === 'app' ? where : dirname(join(where, 'x')))}`;
  return {
    id, name: manifest.name, where, source, manifest, examples: app.examples ?? {}, web,
    promises: agreed?.statements ?? names, guessed: !agreed, summary: agreed?.summary ?? manifest.about ?? app.about ?? '',
  };
}
