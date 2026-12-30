import { LIMITS } from '../build/options.ts';
import type { Store, Work } from './store.ts';

/** Less than this is not worth starting anything with. */
const SMALLEST_USD = 0.05;
/** What a build needs to do something useful, beside what is kept back for its checks. Under a small limit it is a part of that. */
const leastForBuild = (most = Infinity) => LIMITS.reviewUsd + Math.min(0.5, most * 0.2);

export function spend(work: Work, usd: number) {
  work.spentUsd += usd;
  work.totalUsd = (work.totalUsd ?? 0) + usd;
}

/** What the projects have cost, held against the most that one app may cost. */
export class Spending {
  /** Nothing when there is no limit. */
  readonly mostUsd: number | undefined;
  private readonly store: Store;

  constructor(store: Store, mostUsd: number | undefined) {
    [this.store, this.mostUsd] = [store, mostUsd];
  }

  /**
   * Counts what a round has cost, as soon as it is known and before anything else is decided. A round that the
   * person stopped, or that a shutdown ended, was paid for like any other, and the limit of an app holds for those too.
   */
  async paid(id: string, costUsd: number) {
    if (costUsd > 0 || this.store.get(id).work.building)
      await this.store.change(id, ({ work }) => {
        spend(work, costUsd);
        if (work.building) work.building.paid = true;
      });
  }

  /** What this project may still cost. */
  left(work: Work): number {
    return this.mostUsd === undefined ? Infinity : this.mostUsd - (work.totalUsd ?? 0);
  }

  /** Whether what is left is worth starting a build with. With less it could only start and stop. */
  enoughToBuild(work: Work): boolean {
    return this.left(work) > leastForBuild(this.mostUsd);
  }

  /**
   * Whether what is left is worth starting the next work with. A build keeps money back for its checks. An app that is
   * finished and waits only for its safety check needs hardly anything.
   */
  enough(work: Work): boolean {
    return work.next === 'build' && work.finished !== 'same'
      ? this.enoughToBuild(work)
      : this.left(work) > SMALLEST_USD;
  }
}
