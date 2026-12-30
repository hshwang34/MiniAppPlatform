import { glob, readFile, readdir, stat } from 'node:fs/promises';
import { basename, dirname, join, relative, resolve } from 'node:path';
import type { Web } from '../app/bundle.ts';
import type { Saved } from '../check/trial.ts';
import { describeApp, type Manifest } from '../app/manifest.ts';
import { collect, type Source } from '../app/source.ts';
import { build } from './faults.ts';

/** A finished app, as it is on the disk. */
export interface Subject {
  /** Short, and safe as a file name. */
  id: string;
  name: string;
  where: string;
  source: Source;
  manifest: Manifest;
  examples: Saved;
  web: Web;
  /** What the person agreed to. `guessed`: nobody kept it, so it was taken from the app's own words. */
  promises: string[];
  guessed: boolean;
  summary: string;
  /** The plan is of this version and the app is a later one, so what differs may have been wanted. */
  planOf?: number;
}

const there = (path: string) =>
  stat(path).then(
    () => true,
    () => false,
  );
async function readWeb(folder: string): Promise<Web> {
  const web: Web = new Map();
  for (const entry of await readdir(folder, { recursive: true, withFileTypes: true })) {
    if (entry.isFile())
      web.set(relative(folder, join(entry.parentPath, entry.name)), await readFile(join(entry.parentPath, entry.name)));
  }
  return web;
}

interface Agreed {
  statements: string[];
  summary: string /** The version it was agreed for, when the app is a later one. */;
  olderThan?: number;
}
const agreedIn = (value: unknown): Agreed | undefined => {
  const plan = value as Partial<Agreed> | undefined;
  return Array.isArray(plan?.statements) && plan.statements.length
    ? { statements: plan.statements, summary: plan.summary ?? '' }
    : undefined;
};
type Said = {
  type: string;
  id: number;
  eventId?: number;
  choice?: string | null;
  appId?: string;
  version?: number | string;
};
/** The last plan the person said yes to before this version was ready. What came later, or was turned down, was never promised. */
export function agreedPlan(project: unknown, version = Infinity): Agreed | undefined {
  const { events = [], work = {} } = project as { events?: Said[]; work?: { plan?: unknown } };
  const ready = events.findLastIndex((e) => e.type === 'ready' && Number(e.version) <= version);
  const before = events.slice(0, ready < 0 ? undefined : ready);
  const yes = before.findLast(
    (p) =>
      p.type === 'proposal' &&
      agreedIn(p) &&
      before.some((e) => e.type === 'answered' && e.eventId === p.id && e.choice === 'build'),
  );
  // Older projects have no proposals. Their last plan is the one that was built.
  const own = agreedIn(yes),
    made = ready < 0 ? version : Number(events[ready]!.version);
  if (own && made < version && version < Infinity) return { ...own, olderThan: made };
  return (
    own ??
    (before.some((e) => e.type === 'proposal')
      ? undefined
      : (agreedIn(before.findLast((e) => e.type === 'plan')) ?? agreedIn(work.plan)))
  );
}

/** Looks for the project of an app near its versions: in the Studio's folder and in those of `npm run make`. */
async function planOf(appId: string, version: number, builder: string): Promise<Agreed | undefined> {
  for (const pattern of ['.studio/projects/*/project.json', '.made/*/studio/projects/*/project.json']) {
    for await (const file of glob(pattern, { cwd: builder })) {
      const text = await readFile(join(builder, file), 'utf8').catch(() => '');
      if (!text.includes(appId)) continue;
      const project = JSON.parse(text) as { project?: { appId?: string } };
      if (project.project?.appId === appId) return agreedPlan(project, version);
    }
  }
  return undefined;
}

/** A whole benchmark run stands for each app in it that was finished. */
export async function appsIn(path: string): Promise<string[]> {
  const names = await readdir(path).catch(() => []);
  const done = await Promise.all(
    names.map(async (n) =>
      (await there(join(path, n, 'handed.json'))) && (await there(join(path, n, 'app', 'app.json')))
        ? join(path, n)
        : '',
    ),
  );
  return done.some(Boolean) ? done.filter(Boolean).sort() : [path];
}

/**
 * Finds an app by its folder: a kept version, the app above it (then its newest version), an app of a benchmark run, or
 * plain files. `plan` names a project.json or handed.json when it is somewhere else, and `plans` another `builder` folder to look in.
 */
export async function findApp(
  path: string,
  { plan, plans }: { plan?: string | undefined; plans?: string | undefined } = {},
): Promise<Subject> {
  let where = resolve(path);
  if (
    !(await there(join(where, 'app.json'))) &&
    !(await there(join(where, 'source'))) &&
    !(await there(join(where, 'app')))
  ) {
    const newest = (await readdir(where).catch(() => []))
      .filter((n) => /^[1-9]\d*$/.test(n))
      .map(Number)
      .sort((a, b) => b - a)[0];
    if (newest === undefined) throw new Error(`${path} holds no app.`);
    where = join(where, String(newest));
  }
  const inside = (await there(join(where, 'source')))
    ? 'source'
    : (await there(join(where, 'app', 'app.json')))
      ? 'app'
      : '.';
  const { source, problems } = await collect(join(where, inside), true);
  if (problems.length) throw new Error(`${path}: ${problems[0]!.message}`);
  const text = source.get('app.json')?.toString() ?? '';
  const kept = JSON.parse(
    await readFile(join(where, inside === 'source' ? 'version.json' : 'manifest.json'), 'utf8').catch(() => 'null'),
  ) as ({ manifest?: Manifest } & Manifest) | null;
  const keptManifest = kept?.manifest ?? (kept?.dataTypes ? kept : undefined);
  const described = describeApp(text, {
    id: keptManifest?.id ?? 'dev.miniapp.made.quality',
    versionCode: keptManifest?.versionCode ?? 1,
  });
  // An older app may break a rule of today. What was signed then is still what people have.
  const manifest = keptManifest ?? described.manifest;
  if (!manifest) throw new Error(`${path}: ${described.problems[0]}`);
  const app = JSON.parse(text) as { examples?: Saved; about?: string };
  let web: Web | string = (await there(join(where, 'web', 'index.html')))
    ? await readWeb(join(where, 'web'))
    : await build(source, manifest);
  if (typeof web === 'string') throw new Error(`${path} can't be built: ${web}`);

  // A version inside a benchmark run has the plan three folders above.
  const run = [where, resolve(where, '../../..')],
    near =
      plan ??
      (
        await Promise.all(run.map(async (f) => ((await there(join(f, 'handed.json'))) ? join(f, 'handed.json') : '')))
      ).find(Boolean);
  const read = near ? (JSON.parse(await readFile(near, 'utf8')) as { plan?: unknown }) : undefined;
  const agreed = read
    ? (agreedIn(read.plan) ?? agreedPlan(read, manifest.versionCode))
    : inside === 'source'
      ? ((await planOf(manifest.id, manifest.versionCode, resolve(where, '../../..'))) ??
        (plans ? await planOf(manifest.id, manifest.versionCode, resolve(plans)) : undefined))
      : undefined;
  if (near && !agreed) throw new Error(`${near} holds no plan with statements.`);
  // The names of the builder's own tests say what it believed it promised. That is the best there is without a plan.
  const names = agreed
    ? []
    : (
        (JSON.parse(source.get('scenario.json')?.toString() ?? '{}') as { scenarios?: { name: string }[] }).scenarios ??
        []
      )
        .map((s) => s.name)
        .slice(0, 8);
  const id = `${
    manifest.name
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, '-')
      .replace(/^-|-$/g, '') || 'app'
  }-${inside === 'source' ? `${manifest.id.slice(-5)}-${basename(where)}` : basename(inside === 'app' ? where : dirname(join(where, 'x')))}`;
  return {
    id,
    name: manifest.name,
    where,
    source,
    manifest,
    examples: app.examples ?? {},
    web,
    promises: agreed?.statements ?? names,
    guessed: !agreed,
    ...(agreed?.olderThan === undefined ? {} : { planOf: agreed.olderThan }),
    summary: agreed?.summary ?? manifest.about ?? app.about ?? '',
  };
}
