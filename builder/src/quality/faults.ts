import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { Scenario } from '../browser/scenario.ts';
import { buildApp, type Web } from '../app/bundle.ts';
import { PLACES } from '../check/places.ts';
import type { Manifest } from '../app/manifest.ts';
import { KIT, type Source } from '../app/source.ts';
import { replay } from './replay.ts';
import { Stage, type Walk } from './walk.ts';

export interface Fault {
  path: string;
  old: string;
  new: string;
}
export interface FaultResult {
  /** `noticed` and `missed` are about the builder's tests. A fault that breaks no promise, or that can't be built, is `not real`. */
  says: 'noticed' | 'missed' | 'not real' | 'unclear';
  why: string;
}

/** The app with one exact piece of text replaced, or why that can't be done. The app itself is never touched. */
export function plant(source: Source, { path, old, new: now }: Fault): Source | string {
  const file = source.get(path)?.toString();
  if (file === undefined || !/^src\/.*\.(tsx?|css)$/.test(path) || path.startsWith(KIT))
    return `${path} is not a file of this app that can hold a fault. Use .ts, .tsx or .css files in src/, outside ${KIT}.`;
  const times = old ? file.split(old).length - 1 : 0;
  if (times !== 1) return `The old text is in ${path} ${times} times. It must be there exactly once.`;
  if (old === now) return 'The new text is the same as the old.';
  return new Map(source).set(path, Buffer.from(file.replace(old, () => now)));
}

export async function build(source: Source, manifest: Manifest, signal?: AbortSignal): Promise<Web | string> {
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-quality-'));
  try {
    const { web, problems } = await buildApp(source, manifest, folder, signal ? { signal } : {});
    return web ?? problems[0]?.message ?? 'It could not be built.';
  } finally {
    await rm(folder, { recursive: true, force: true });
  }
}

export interface FaultOptions {
  source: Source;
  /** The app as it is, built today like the copy, so that the fault is all that differs. */
  stage: Stage;
  fault: Fault;
  /** Steps that hold on the app and show the promise. */
  proof: Walk;
  /** The tests that came with the app. */
  scenarios: Scenario[];
  signal?: AbortSignal;
}

/** Plants a fault in a copy. If it breaks the promise, do the tests that came with the app notice? */
export async function tryFault({
  source,
  stage: app,
  fault,
  proof,
  scenarios,
  signal,
}: FaultOptions): Promise<FaultResult> {
  const broken = plant(source, fault);
  if (typeof broken === 'string') return { says: 'not real', why: broken };
  const web = await build(broken, app.manifest, signal);
  if (typeof web === 'string') return { says: 'not real', why: `The app with the fault can't be built: ${web}` };
  const copy = new Stage(web, app.manifest, app.examples, app.answers);
  try {
    const before = await replay(app, proof, signal);
    if (before.says !== 'holds')
      return { says: 'unclear', why: "The steps for this promise don't work on the app as it is built today." };
    const seen = await replay(copy, proof, signal);
    if (seen.says === 'holds')
      return { says: 'not real', why: 'The promise is still kept with it, so nobody would notice.' };
    if (seen.says === 'unclear') return { says: 'unclear', why: seen.why! };
    let missing = 0;
    // The same two places and hours in which the builder's checks run them. They are run here and not by those checks,
    // which stop at the first rule of today that an older app doesn't meet.
    for (const { name, ...walk } of scenarios)
      for (const place of PLACES) {
        const went = await copy.walk(walk, signal, place).catch(() => {
          signal?.throwIfAborted();
          return undefined;
        });
        if (went && !went.stopped) continue;
        // It has to pass on the app as it is. Otherwise it fails for another reason than the fault.
        const [now, before] = [
          await copy.walk(walk, signal, place).catch(() => undefined),
          await app.walk(walk, signal, place).catch(() => undefined),
        ];
        signal?.throwIfAborted();
        if (now?.stopped && before && !before.stopped)
          return { says: 'noticed', why: `"${name}" fails: ${now.stopped.why}` };
        if (!now || !before || before.stopped) missing++;
      }
    return missing || !scenarios.length
      ? {
          says: 'unclear',
          why: scenarios.length
            ? 'Some of its tests could not run, and the others still pass.'
            : 'It has no tests that can be read.',
        }
      : { says: 'missed', why: 'Every test of the app still passes.' };
  } finally {
    await copy.close();
  }
}
