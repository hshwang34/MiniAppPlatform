import { MAX_PHOTOS } from '../build/request.ts';
import { kindOf, refusal, Unchecked, UNCHECKED_WORDS, type Guard } from '../safety/guard.ts';
import { wordsParts } from '../safety/material.ts';
import { stop } from './endings.ts';
import type { Log } from './progress.ts';
import type { Spending } from './spending.ts';
import type { Entry, Store } from './store.ts';

interface About {
  store: Store;
  /** `null` only for the stand-in, which makes nothing but its own apps. */
  guard: Guard | null;
  spending: Spending;
  log: Log;
  /** Whether the service is being shut down. */
  closing: () => boolean;
}

/** The safety check looks at what a person writes before any other AI hears it. */
export class FirstLook {
  private readonly about: About;

  constructor(about: About) {
    this.about = about;
  }

  /**
   * Asks the safety check about the words that it hasn't seen, together with everything before them. `also` is an answer
   * that was picked and not written. When it says no, this ends the work, and nobody else ever hears the words. When it
   * can't be reached, they wait and are looked at with the next message.
   */
  async mayGoOn(id: string, signal: AbortSignal, also?: string): Promise<boolean> {
    const { guard, store, spending, log } = this.about;
    if (!guard) return true;
    const {
      work: { said },
      events,
    } = store.get(id);
    const unseen = said.filter((s) => s.unseen),
      text = [...unseen.map((s) => s.text), ...(also !== undefined ? [also] : [])].join('\n\n');
    if (!text && !unseen.length) return true;
    const drop = ({ work }: Entry) => {
      delete work.talk;
      work.said = work.said.filter((s) => !s.unseen);
    };
    try {
      const photos = unseen.flatMap((s) => s.photos).slice(-MAX_PHOTOS);
      const { verdict, costUsd } = await guard.look(
        'words',
        wordsParts(events, text, await Promise.all(photos.map((file) => store.file(file)))),
        signal,
      );
      await spending.paid(id, costUsd);
      signal.throwIfAborted();
      const no = refusal(verdict);
      if (!no) {
        await store.change(id, ({ work }) => {
          for (const s of work.said) delete s.unseen;
        });
        return true;
      }
      log(`The safety check stopped a message: ${kindOf(verdict)}.`);
      await store.change(id, (entry) => {
        drop(entry);
        stop(entry, 'declined', no);
      });
      return false;
    } catch (error) {
      if (signal.aborted) {
        // They stopped it themselves, so they don't want it. A shutdown is not their choice, and then the words wait.
        if (!this.about.closing()) await store.change(id, drop);
        return false;
      }
      if (!(error instanceof Unchecked)) throw error;
      await spending.paid(id, error.costUsd);
      log(error);
      await store.change(id, (entry) => {
        delete entry.work.talk;
        stop(entry, 'failed', UNCHECKED_WORDS);
      });
      return false;
    }
  }
}
