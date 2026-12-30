import { Budget } from '../ai/budget.ts';
import type { Limits } from './options.ts';

/** What one build has cost. One for the whole run, so that repair rounds share what is left. */
export class Costs {
  readonly budget: Budget;
  /** What the agent says that its replies cost. */
  agentUsd = 0;
  safetyUsd = 0;

  constructor({ costUsd, reviewUsd }: Limits) {
    this.budget = new Budget(costUsd - reviewUsd);
  }

  /** The relay also counts replies that were cut off, which the agent may not know about. */
  get totalUsd(): number {
    return Math.max(this.agentUsd, this.budget.spentUsd) + this.safetyUsd;
  }

  /** What the agent may still spend. */
  get leftUsd(): number {
    return this.budget.limitUsd - this.totalUsd;
  }
}
