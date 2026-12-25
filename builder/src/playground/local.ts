/**
 * This computer's own Playground, in `.playground/`, until there is one on a server:
 *   npm run playground -- model                                      gets the embedding model, 133 MB, once
 *   npm run playground -- list                                       shows the apps and their cards
 *   npm run playground -- find "<purpose>" "<action>" "<keeps>" [words]   shows the apps that are like this wish
 */
import { join } from 'node:path';
import { downloadGte, GTE_LEAST, gteSmall } from './gte.ts';
import { openLocal, Playground } from './playground.ts';

const FOLDER = join(import.meta.dirname, '../../.playground');

export async function localPlayground() {
  const embedder = await gteSmall();
  const db = await openLocal(FOLDER);
  return { store: new Playground(db, embedder, GTE_LEAST), db, close: () => db.close() };
}

if (import.meta.main) {
  const [action, purpose, act, keeps, said = ''] = process.argv.slice(2);
  if (action === 'model') {
    await downloadGte();
    console.log('The embedding model is on this computer.');
  } else if (action === 'list' || (action === 'find' && purpose && act && keeps)) {
    const { store, db, close } = await localPlayground();
    const apps = action === 'find'
      ? (await store.similar({ purpose: purpose!, action: act!, keeps: keeps! }, said)).map((a) => ({ ...a, note: `closeness ${a.closeness.toFixed(3)}` }))
      : (await db.query('select a.name, c.purpose, c.action, c.keeps, c.words as note from apps a join cards c on c.app_id = a.id order by a.name', [])) as { name: string; purpose: string; action: string; keeps: string; note: string }[];
    console.log(apps.map((a) => `${a.name}\n    ${a.purpose}\n    ${a.action}\n    ${a.keeps}\n    ${a.note}`).join('\n') || 'No app is like this.');
    await close();
  } else {
    console.error('Use model, list, or find "<purpose>" "<action>" "<keeps>" [the person\'s own words].');
    process.exitCode = 1;
  }
}
