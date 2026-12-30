import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { cardProblems, embedded, FORM, wishProblems, type Card, type Wish } from './card.ts';

/** Turns texts into lists of numbers. The ID is saved with each card, because two models can't be compared. */
export interface Embedder {
  id: string;
  embed(texts: string[]): Promise<number[][]>;
}
export interface Db {
  query(sql: string, values: unknown[]): Promise<Record<string, unknown>[]>;
  close(): Promise<void>;
}

export interface Entry {
  id: string;
  name: string;
  author: string;
  state: 'waiting' | 'listed' | 'hidden';
  mayRemix: boolean;
  version: number;
  manifest: object;
  statements: string[];
  sha256: string;
  /** For people and the designer to read. None of it is searched. */
  about: string;
  moment: string;
  feel: string;
  card: Card;
}
export interface Similar extends Wish {
  id: string;
  name: string;
  author: string;
  mayRemix: boolean;
  about: string;
  moment: string;
  feel: string;
  statements: string[];
  closeness: number;
}

/** Looks for apps like a wish. The wish is all that it is given: never what the person wrote, and nothing from a photo. */
export type FindSimilar = (wish: Wish) => Promise<Similar[]>;

/** The apps that everybody can find. */
export class Playground {
  private readonly db: Db;
  private readonly embedder: Embedder;
  private readonly least: number;

  /** `least` is how close two apps must be to count as alike. It belongs to the embedding model, and `measure.ts` finds it. */
  constructor(db: Db, embedder: Embedder, least: number) {
    this.db = db;
    this.embedder = embedder;
    this.least = least;
  }

  async submit({ card, ...app }: Entry): Promise<void> {
    refuse(cardProblems(card, app));
    const [embedding] = await this.embedder.embed([embedded(card)]);
    const row = {
      ...app,
      ...card,
      words: card.words.join(', '),
      form: FORM,
      model: this.embedder.id,
      embedding: JSON.stringify(embedding),
    };
    await this.db.query('select submit_app($1::jsonb)', [JSON.stringify(row)]);
  }

  /** The closest apps, best first, or none. */
  async similar(wish: Wish, most = 5): Promise<Similar[]> {
    refuse(wishProblems(wish));
    const [embedding] = await this.embedder.embed([embedded(wish)]);
    const rows = await this.db.query('select * from similar_apps($1, $2, $3, $4, $5, $6)', [
      embedded(wish),
      JSON.stringify(embedding),
      this.embedder.id,
      FORM,
      this.least,
      most,
    ]);
    return rows.map(({ may_remix, ...row }) => ({ ...row, mayRemix: may_remix }) as unknown as Similar);
  }
}

function refuse(problems: string[]): void {
  if (problems.length) throw new Error(`The card doesn't keep to the form:\n${problems.join('\n')}`);
}

const MIGRATIONS = join(import.meta.dirname, '../../../supabase/migrations');

/** The same database as on the server, inside this process: Postgres with pgvector. Without a folder it is gone at the end. */
export async function openLocal(folder?: string): Promise<Db> {
  const [{ PGlite }, { vector }] = await Promise.all([
    import('@electric-sql/pglite'),
    import('@electric-sql/pglite-pgvector'),
  ]);
  const pg = await PGlite.create({ ...(folder ? { dataDir: folder } : {}), extensions: { vector } });
  // Supabase has these roles already.
  await pg.exec(`do $$ begin create role anon; create role authenticated; create role service_role bypassrls; exception when duplicate_object then null; end $$;
    create schema if not exists extensions; grant usage on schema public, extensions to anon, authenticated, service_role;
    create table if not exists extensions.done (file text primary key);`);
  const done = new Set((await pg.query<{ file: string }>('select file from extensions.done')).rows.map((r) => r.file));
  for (const file of (await readdir(MIGRATIONS)).filter((f) => f.endsWith('.sql') && !done.has(f)).sort()) {
    const sql = await readFile(join(MIGRATIONS, file), 'utf8');
    await pg.transaction(async (tx) => {
      await tx.exec(sql);
      await tx.query('insert into extensions.done values ($1)', [file]);
    });
  }
  return {
    query: async (sql, values) => (await pg.query<Record<string, unknown>>(sql, values)).rows,
    close: () => pg.close(),
  };
}
