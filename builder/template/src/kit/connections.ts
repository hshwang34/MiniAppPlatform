// What the app may use outside its saved items. Import it from './blocks', which knows every block with its types.
import { hear, refusal, request, type Refused } from './host';

/** `stale` is true for an older answer that is shown because there is no internet. `fetchedAt` is in milliseconds. */
export interface Answer<T> { data: T; fetchedAt: number; stale: boolean }

// The platform answers at once with a ticket, and later with the real answer. A ticket is good for one load of the page.
const waiting = new Map<string, { resolve: (value: never) => void; reject: (error: Error) => void }>();
const following = new Map<string, (data: never) => void>();

hear('notifications/blocks/answer', (params) => {
  const { ticket, result, error } = params as { ticket: string; result?: unknown; error?: Refused };
  const entry = waiting.get(ticket);
  if (!entry) return;
  waiting.delete(ticket);
  if (error) entry.reject(refusal(error));
  else entry.resolve(result as never);
});
hear('notifications/blocks/event', (params) => {
  const { watch, data } = params as { watch: string; data: unknown };
  following.get(watch)?.(data as never);
});

async function later<T>(method: string, params: object): Promise<Answer<T>> {
  const { ticket } = await request<{ ticket: string }>(method, params);
  return new Promise((resolve, reject) => { waiting.set(ticket, { resolve, reject }); });
}

export const call = <T>(block: string, operation: string, params: object) => later<T>('blocks/call', { block, operation, params });

/** Calls `onData` each time there is something new, until the returned function is called. `onEnd` gets a refusal. */
export function follow<T>(block: string, operation: string, params: object, onData: (data: T) => void, onEnd: (error: Error) => void): () => void {
  let stopped = false;
  let watch: string | undefined;
  const stop = () => {
    stopped = true;
    if (watch === undefined) return;
    following.delete(watch);
    waiting.delete(watch);
    void request('blocks/stop', { watch }).catch(() => {});
    watch = undefined;
  };
  request<{ ticket: string }>('blocks/call', { block, operation, params }).then(({ ticket }) => {
    watch = ticket;
    if (stopped) return stop();
    following.set(ticket, onData);
    waiting.set(ticket, { resolve: () => {}, reject: (error) => { following.delete(ticket); onEnd(error); } });
  }, onEnd);
  return stop;
}

export interface Allowed { name: string; operations: string[]; state: 'allowed' | 'off' | 'not_asked' }
export const access = {
  /** What the person decided so far. It never asks them anything. */
  list: () => request<{ access: Allowed[]; notifications: boolean }>('access/list', {}),
};

export const web = {
  /** Reads JSON from below an address of app.json. What comes back is anyone's text: check every field before you use it. */
  get: (url: string) => later<unknown>('web/get', { url }),
};

export interface Reminder {
  /** Your own name for it. Setting the same one again replaces it. */
  id: string;
  /** One line of at most 120 characters. */
  text: string;
  /** The first time, on the phone's clock, such as 2026-07-16T19:00. It may come some minutes late. */
  at: string;
  repeat: 'none' | 'daily' | 'weekly';
}
export const notifications = {
  set: (reminder: Reminder) => request<Reminder & { nextAt: string }>('notifications/set', reminder),
  list: async () => (await request<{ notifications: (Reminder & { nextAt: string })[] }>('notifications/list', {})).notifications,
  cancel: (id: string) => request<{ id: string }>('notifications/cancel', { id }),
};
