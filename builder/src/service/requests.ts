import { createHash } from 'node:crypto';
import { ApiError, type Accepted } from './contract.ts';
import type { Entry, Store } from './store.ts';

/** Requests from the phone, which sends one again when it got no answer. */
export class Requests {
  private readonly store: Store;
  private readonly doing = new Map<string, { hash: string; answer: Promise<Accepted> }>();

  constructor(store: Store) {
    this.store = store;
  }

  /** Does the work of a request once. `record` stores the answer in the same step as the work itself. */
  once(
    kind: string,
    body: { requestId: string },
    work: (record: (entry: Entry) => Accepted) => Promise<Accepted>,
  ): Promise<Accepted> {
    const { requestId } = body;
    const hash = createHash('sha256')
      .update(`${kind}\n${JSON.stringify(body)}`)
      .digest('hex');
    const reused = () => Promise.reject(new ApiError('request_reused', 'This request ID was used for something else.'));
    const busy = this.doing.get(requestId);
    if (busy) return busy.hash === hash ? busy.answer : reused();
    const done = this.store
      .all()
      .map((entry) => entry.requests[requestId])
      .find(Boolean);
    if (done) return done.hash === hash ? Promise.resolve(done.answer) : reused();
    const answer = work((entry) => {
      const accepted = { projectId: entry.project.id, lastEventId: entry.events.length };
      entry.requests[requestId] = { hash, answer: accepted };
      return accepted;
    }).finally(() => this.doing.delete(requestId));
    this.doing.set(requestId, { hash, answer });
    return answer;
  }
}
