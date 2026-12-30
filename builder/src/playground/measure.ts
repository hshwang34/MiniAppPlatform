/**
 * Tries the search with made-up apps and requests, through the real database:
 *   node src/playground/measure.ts gte-small
 *   node src/playground/measure.ts <vectors.json>
 *
 * The file, for any other model, holds { "id": the model, "vectors": { text: [numbers] } } for every text that `--texts` prints. So
 * a model can be tried without adding it here. It costs nothing by itself.
 */
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { embedded, type Card, type Wish } from './card.ts';
import { gteSmall } from './gte.ts';
import { openLocal, Playground, type Embedder, type Similar } from './playground.ts';

interface Asked {
  n: number;
  kind: 'match' | 'lookalike' | 'none';
  said: string;
  id: string | null;
  also: string[];
  near: string | null;
  wish: Wish;
}
const read = <T>(file: string) =>
  JSON.parse(readFileSync(join(import.meta.dirname, '../../evals/playground', file), 'utf8')) as T;
const cards = read<({ id: string } & Card)[]>('cards.json');
const requests = read<Asked[]>('requests.json');

const file = process.argv[2];
if (!file) throw new Error('Say which vectors to use, or --texts to print the texts that need one.');
if (file === '--texts') {
  console.log(JSON.stringify({ cards: cards.map(embedded), wishes: requests.map((r) => embedded(r.wish)) }));
  process.exit();
}

async function fromFile(path: string): Promise<Embedder> {
  const { id, vectors } = JSON.parse(readFileSync(path, 'utf8')) as { id: string; vectors: Record<string, number[]> };
  return {
    id,
    embed: async (texts) =>
      texts.map(
        (t) =>
          vectors[t] ??
          (() => {
            throw new Error(`No vector for: ${t}`);
          })(),
      ),
  };
}
const embedder = file === 'gte-small' ? await gteSmall() : await fromFile(file);
const db = await openLocal();
const playground = new Playground(db, embedder, -1);
for (const { id: app, ...card } of cards) {
  await playground.submit({
    id: app,
    name: `#${app}`,
    author: 'test',
    state: 'listed',
    mayRemix: true,
    version: 1,
    manifest: {},
    statements: [],
    sha256: '0'.repeat(64),
    about: '',
    moment: '',
    feel: '',
    card,
  });
}

const results: (Asked & { found: Similar[]; place: number; closest: number })[] = [];
for (const r of requests) {
  const found = await playground.similar(r.wish, 20);
  const right = [r.id, ...r.also];
  results.push({
    ...r,
    found,
    place: found.findIndex((f) => right.includes(f.id)) + 1,
    closest: Math.max(...found.map((f) => f.closeness)),
  });
}
await db.close();

const matches = results.filter((r) => r.kind === 'match');
const others = (kind: Asked['kind']) => results.filter((r) => r.kind === kind);
const share = (n: number, of: number) => `${n} of ${of}`;
console.log(`${embedder.id}: ${cards.length} apps, ${requests.length} requests`);
console.log(
  `The right app is first for ${share(matches.filter((r) => r.place === 1).length, matches.length)}, and among five for ${share(matches.filter((r) => r.place >= 1 && r.place <= 5).length, matches.length)}`,
);
for (const r of matches.filter((r) => r.place !== 1))
  console.log(`   place ${r.place || 'over 20'}: "${r.said}" wants ${r.id}, first is ${r.found[0]?.id}`);

console.log(
  '\nWith a limit on closeness: the right app is still among five | nothing is shown for a lookalike | nothing is shown when nothing is close',
);
for (let least = 0.4; least < 0.96; least += 0.02) {
  const kept = matches.filter((r) => {
    const at = r.found.filter((f) => f.closeness >= least).findIndex((f) => [r.id, ...r.also].includes(f.id));
    return at >= 0 && at < 5;
  });
  const quiet = (kind: Asked['kind']) =>
    share(others(kind).filter((r) => r.closest < least).length, others(kind).length);
  console.log(
    `   ${least.toFixed(2)}   ${share(kept.length, matches.length)}   ${quiet('lookalike')}   ${quiet('none')}`,
  );
}
