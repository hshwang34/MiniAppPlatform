/**
 * This computer's own Playground, in `.playground/`, until there is one on a server:
 *   npm run playground -- model                                      gets the embedding model, 133 MB, once
 *   npm run playground -- list                                       shows the apps and their cards
 *   npm run playground -- find "<purpose>" "<action>" "<keeps>"   shows the apps that are like this wish
 */
import { existsSync } from 'node:fs';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { usesOf } from '../app/catalog.ts';
import { downloadGte, GTE_LEAST, gteSmall, hasGte } from './gte.ts';
import { openLocal, Playground, type FindSimilar } from './playground.ts';

const FOLDER = join(import.meta.dirname, '../../.playground');

const alive = (pid: number) => {
  try {
    return process.kill(pid, 0);
  } catch (error) {
    return (error as NodeJS.ErrnoException).code === 'EPERM';
  }
};

/** Keeps a second process away, because two at once would damage the database. What a crash left behind is taken over. */
export async function lockFolder(folder: string): Promise<() => Promise<void>> {
  const file = `${folder}.lock`;
  await mkdir(dirname(file), { recursive: true });
  for (let again = true; ; again = false) {
    try {
      await writeFile(file, String(process.pid), { flag: 'wx' });
      return () => rm(file, { force: true });
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'EEXIST') throw error;
    }
    const holder = Number(await readFile(file, 'utf8').catch(() => ''));
    if (!again || (holder > 0 && alive(holder)))
      throw new Error(
        "This computer's Playground is in use, probably by the builder's service. Stop it first, and start it again afterwards.",
      );
    await rm(file, { force: true });
  }
}

export async function localPlayground() {
  const unlock = await lockFolder(FOLDER);
  try {
    const embedder = await gteSmall();
    const db = await openLocal(FOLDER);
    return {
      store: new Playground(db, embedder, GTE_LEAST),
      db,
      close: async () => {
        await db.close();
        await unlock();
      },
    };
  } catch (error) {
    await unlock();
    throw error;
  }
}

/** For the builder's service. Nothing when this computer has no Playground, and making an app then goes on without one. */
export async function openSearch(
  log: (message: string) => void,
): Promise<{ similar: FindSimilar; close: () => Promise<void> } | undefined> {
  if (!hasGte() || !existsSync(FOLDER)) return undefined;
  try {
    const { store, close } = await localPlayground();
    // The first use of the model is slow, and nobody should wait for it in a conversation.
    await store.similar({ purpose: 'See the time', action: 'Look at a clock', keeps: 'Nothing' });
    return { similar: (wish) => store.similar(wish), close };
  } catch (error) {
    log(`Similar apps can't be searched: ${(error as Error).message}`);
    return undefined;
  }
}

if (import.meta.main) {
  const [action, purpose, act, keeps] = process.argv.slice(2);
  if (action === 'model') {
    await downloadGte();
    console.log('The embedding model is on this computer.');
  } else if (action === 'list' || (action === 'find' && purpose && act && keeps)) {
    const { store, db, close } = await localPlayground();
    const apps =
      action === 'find'
        ? (await store.similar({ purpose: purpose!, action: act!, keeps: keeps! })).map((a) => ({
            ...a,
            note: `closeness ${a.closeness.toFixed(3)}`,
          }))
        : (
            (await db.query(
              `select a.name, c.purpose, c.action, c.keeps, c.words as note, (select v.manifest->'access' from versions v where v.app_id = a.id order by v.number desc limit 1) as access
          from apps a join cards c on c.app_id = a.id order by a.name`,
              [],
            )) as {
              name: string;
              purpose: string;
              action: string;
              keeps: string;
              note: string;
              access: { capability: string }[] | null;
            }[]
          ).map(({ access, note, ...a }) => ({
            ...a,
            note: [note, ...usesOf(access ?? []).map((u) => `Uses ${u}`)].join('\n    '),
          }));
    console.log(
      apps.map((a) => `${a.name}\n    ${a.purpose}\n    ${a.action}\n    ${a.keeps}\n    ${a.note}`).join('\n') ||
        'No app is like this.',
    );
    await close();
  } else {
    console.error('Use model, list, or find "<purpose>" "<action>" "<keeps>".');
    process.exitCode = 1;
  }
}
