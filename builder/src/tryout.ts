import { z } from 'zod';
import type { HostTool } from './agent/types.ts';
import { tryShape } from './browser/scenario.ts';
import type { Checker } from './checks.ts';
import type { Source } from './source.ts';

/** Enough to look into a few doubts. Someone who needs more is guessing, and the check says more in one go. */
export const MOST_TRIES = 12;

export interface TryOptions {
  checker: Checker;
  /** The app as it is in the folder now, or why it can't be read. */
  collect(): Promise<Source | string>;
  /** Why nothing may be tried now, if so. */
  notNow(): string | undefined;
  /** Only one thing at a time runs an app, because each starts a browser. */
  alone<T>(work: () => Promise<T>): Promise<T> | undefined;
  signal: AbortSignal;
  onTry?(count: number): void;
}

/** Opens the unfinished app and does a few steps in it. It proves nothing: only `check_app` can pass an app. */
export function tryTool({ checker, collect, notNow, alone, signal, onTry }: TryOptions): HostTool[] {
  if (!checker.tryOut) return [];
  let tries = 0;
  return [{
    name: 'try_app',
    description: 'Opens the app as it is now, does a few steps in it, and returns what each did, what the screen says and one picture. It needs no scenario.json or listing.json, and it doesn\'t replace check_app.',
    input: tryShape,
    async run(input) {
      const no = notNow();
      if (no) return { isError: true, text: no };
      const asked = tryShape.safeParse(input);
      if (!asked.success) return { isError: true, text: z.prettifyError(asked.error) };
      if (tries >= MOST_TRIES) return { isError: true, text: 'No tries are left. Go on with check_app.' };
      const work = alone(async () => {
        onTry?.(++tries);
        const source = await collect();
        if (typeof source === 'string') return { isError: true, text: source };
        const { text, wrong, png } = await checker.tryOut!(source, asked.data, signal);
        return { text, isError: wrong, ...(png ? { images: [png] } : {}) };
      });
      if (!work) return { isError: true, text: 'The app is being tried or checked already. Wait for that answer.' };
      try {
        return await work;
      } catch {
        // An error can name folders on this computer, and this goes to the AI service.
        return { isError: true, text: signal.aborted ? 'The run was stopped.' : 'Trying it failed. This is not a problem in your app. Go on with check_app.' };
      }
    },
  }];
}
