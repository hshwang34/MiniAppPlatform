import type { JsonObject } from '../app/manifest.ts';

export class Refusal extends Error {
  readonly reason: string;
  /** For LIMIT_REACHED, when asking again makes sense. */
  readonly retryAfterSeconds: number | undefined;
  constructor(reason: string, message: string, retryAfterSeconds?: number) {
    super(message);
    this.reason = reason;
    this.retryAfterSeconds = retryAfterSeconds;
  }
  get data(): JsonObject {
    return {
      reason: this.reason,
      ...(this.retryAfterSeconds === undefined ? {} : { retryAfterSeconds: this.retryAfterSeconds }),
    };
  }
}
