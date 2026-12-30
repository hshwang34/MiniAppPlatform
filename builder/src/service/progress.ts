import { emit, type Entry, type Store } from './store.ts';

const MAX_PROGRESS = 300;

/** Writes down what went wrong, for the person running the service. `always`: even when the work was told to stop. */
export type Log = (error: unknown, always?: boolean) => void;

/** Tells the phone what is going on while a piece of work runs. */
export class Progress {
  private readonly store: Store;
  private readonly log: Log;

  constructor(store: Store, log: Log) {
    [this.store, this.log] = [store, log];
  }

  report(id: string, text: string) {
    // An agent may name a file by its place on this computer. The phone gets the name only.
    const short = text
      .replace(/(?:\/[\w.@~+-]+){2,}\/?/g, (path) => path.split('/').filter(Boolean).at(-1)!)
      .trim()
      .slice(0, 300);
    return this.change(id, (entry) => {
      const last = entry.events.at(-1);
      const many = entry.events.length - (entry.events.findLast((e) => e.type === 'said')?.id ?? 0) > MAX_PROGRESS;
      if (short && !many && !(last?.type === 'progress' && last.text === short))
        emit(entry, { type: 'progress', text: short });
    });
  }

  /** For news during a run. The order is kept, and a failure to save it must not end the run. */
  change(id: string, work: (entry: Entry) => void) {
    return this.store.change(id, work).then(
      () => {},
      (error) => this.log(error, true),
    );
  }
}
