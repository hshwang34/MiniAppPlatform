import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AppBrowser } from '../browser/browser.ts';
import { buildApp, type Web } from '../app/bundle.ts';
import { describeApp, type AppDescription, type Manifest } from '../app/manifest.ts';
import type { Source } from '../app/source.ts';
import { BROKEN, GOOD, OTHERS } from './apps.ts';
import { BRIEFS, SHELF } from './briefs.ts';
import { grade } from './grade.ts';

const ALL = [...BRIEFS, SHELF];

export async function build(
  source: Source,
  id = 'dev.miniapp.made.selftest',
): Promise<{ web: Web; manifest: Manifest; description: AppDescription }> {
  const { app, manifest, problems } = describeApp(source.get('app.json')!.toString(), { id, versionCode: 1 });
  if (!manifest || !app) throw new Error(problems.join('\n'));
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-selftest-'));
  try {
    const { web, problems: wrong } = await buildApp(source, manifest, folder);
    if (!web) throw new Error(wrong.map((p) => p.message).join('\n'));
    return { web, manifest, description: app };
  } finally {
    await rm(folder, { recursive: true, force: true });
  }
}

export interface Trial {
  name: string;
  ok: boolean;
  said: string;
}

/** Good apps must pass everything, and each broken one must fail the check that is there for its fault. `names` are briefs, "good" or "broken". */
export async function selfTest(names: string[] = [], say: (trial: Trial) => void = () => {}): Promise<Trial[]> {
  const list = [
    ...[
      ...Object.entries(GOOD).map(([id, make]) => ({ name: `good ${id}`, id, make })),
      ...OTHERS.map(({ brief, how, make }) => ({ name: `good ${brief}, ${how}`, id: brief, make })),
    ].map((a) => ({ ...a, kind: 'good', caughtBy: undefined })),
    ...BROKEN.map(({ fault, brief, caughtBy, make }) => ({
      name: `broken ${brief}: ${fault}`,
      id: brief,
      make,
      kind: 'broken',
      caughtBy,
    })),
  ].filter(
    ({ id, kind }) =>
      !names.length ||
      ((!names.some((n) => ALL.some((b) => b.id === n)) || names.includes(id)) &&
        (!names.some((n) => n === 'good' || n === 'broken') || names.includes(kind))),
  );
  const trials: Trial[] = [];
  const browser = await AppBrowser.launch();
  try {
    // All share one browser, and one app is built while another is graded.
    await Promise.all(
      Array.from({ length: 2 }, async () => {
        for (let next = list.shift(); next; next = list.shift()) {
          const { name, id, make, caughtBy } = next;
          let trial: Trial;
          try {
            const { web, manifest } = await build(await make());
            const grades = await grade(ALL.find((b) => b.id === id)!, web, manifest, {
              browser,
              ...(caughtBy ? { only: [caughtBy], again: false } : {}),
            });
            const bad = grades.filter((g) => g.verdict !== 'passed'),
              caught = grades.find((g) => g.id === caughtBy);
            trial = caughtBy
              ? {
                  name,
                  ok: caught?.verdict === 'failed',
                  said: caught ? `${caughtBy} ${caught.verdict}: ${caught.why ?? ''}` : `${caughtBy} did not run`,
                }
              : {
                  name,
                  ok: !bad.length,
                  said: bad.length
                    ? bad.map((g) => `${g.id} ${g.verdict}: ${g.why}`).join('\n    ')
                    : `${grades.length} checks passed${
                        grades.some((g) => g.shaky !== undefined)
                          ? `, ${grades
                              .filter((g) => g.shaky !== undefined)
                              .map((g) => `${g.id} on the second try (${g.shaky})`)
                              .join(', ')}`
                          : ''
                      }`,
                };
          } catch (error) {
            trial = { name, ok: false, said: (error as Error).message };
          }
          trials.push(trial);
          say(trial);
        }
      }),
    );
  } finally {
    await browser.close();
  }
  return trials;
}
