import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';

interface Line { what: string; usd: number; /** Counts in full until the real cost is known. */ open?: boolean }

/** Money across all runs. What may be spent is written down before it is spent, so a crash can never make it look cheaper. */
export class Ledger {
  private readonly file: string;
  private readonly lines: Line[];
  readonly limitUsd: number;
  private writing = Promise.resolve();

  private constructor(file: string, limitUsd: number, lines: Line[]) {
    [this.file, this.limitUsd, this.lines] = [file, limitUsd, lines];
  }

  static async open(file: string, limitUsd: number): Promise<Ledger> {
    const text = await readFile(file, 'utf8').catch((error: NodeJS.ErrnoException) => {
      if (error.code === 'ENOENT') return '[]';
      throw error;
    });
    return new Ledger(file, limitUsd, JSON.parse(text) as Line[]);
  }

  get spentUsd() { return this.lines.reduce((sum, l) => sum + l.usd, 0); }

  /** Sets money aside, or returns nothing when there is not enough left. Call the result with the real cost. */
  async take(what: string, mostUsd: number): Promise<((usd: number) => Promise<void>) | undefined> {
    if (this.spentUsd + mostUsd > this.limitUsd) return undefined;
    const line: Line = { what, usd: mostUsd, open: true };
    this.lines.push(line);
    await this.keep();
    return async (usd) => {
      line.usd = usd;
      delete line.open;
      await this.keep();
    };
  }

  private keep(): Promise<void> {
    this.writing = this.writing.then(async () => {
      await mkdir(dirname(this.file), { recursive: true });
      await writeFile(`${this.file}.new`, JSON.stringify(this.lines, null, 1));
      await rename(`${this.file}.new`, this.file);
    });
    return this.writing;
  }
}
