/**
 * US dollars for a million tokens, from https://platform.claude.com/docs/en/about-claude/pricing on 2026-12-22.
 * A model that is not listed here cannot be used. A model whose price depends on the prompt's length needs more than a new row.
 */
const PRICES: Record<string, { input: number; write5m: number; write1h: number; read: number; output: number }> = {
  'claude-opus-5-6': { input: 4, write5m: 5, write1h: 8, read: 0.2, output: 20 },
  'claude-sonnet-5-6': { input: 2, write5m: 2.5, write1h: 4, read: 0.1, output: 10 },
};
/** An account can be set to run only in the US, which costs this much more. */
const US_ONLY = 1.1;

export type Usage = Record<string, unknown>;
export const hasPrice = (model: string) => Object.hasOwn(PRICES, model);

/** The most a request can cost: all input newly stored in the cache, and every output token used. */
export function mostUsd(model: string, inputTokens: number, maxTokens: number, hourCache = false): number {
  const price = PRICES[model]!;
  return ((inputTokens * (hourCache ? price.write1h : price.write5m) + maxTokens * price.output) * US_ONLY) / 1e6;
}

/** What a reply cost, or undefined when its usage cannot be read. */
export function costUsd(model: string, usage: Usage | undefined): number | undefined {
  const price = PRICES[model]!;
  const count = (from: Usage, name: string) => (from[name] ?? 0) as number;
  if (typeof usage?.input_tokens !== 'number' || typeof usage.output_tokens !== 'number') return undefined;
  const writes = count(usage, 'cache_creation_input_tokens');
  // Without a breakdown, every write counts as the dearer kind.
  const short = count((usage.cache_creation ?? {}) as Usage, 'ephemeral_5m_input_tokens');
  const usd =
    (usage.input_tokens * price.input +
      short * price.write5m +
      (writes - short) * price.write1h +
      count(usage, 'cache_read_input_tokens') * price.read +
      usage.output_tokens * price.output) /
    1e6;
  const total = usage.inference_geo === 'us' ? usd * US_ONLY : usd;
  return Number.isFinite(total) && total >= 0 ? total : undefined;
}

/** The money and requests for one whole run. Every round and relay of that run must share the same one. */
export class Budget {
  limitUsd: number;
  /** Includes the full reservation of every request whose real cost is not known. */
  spentUsd = 0;
  /** True once a request was turned away for good. */
  refused = false;
  private heldUsd = 0;
  private requests: number;

  /** 80 turns, two repair rounds, and some room for token counts and retries. */
  constructor(limitUsd: number, requests = 300) {
    this.limitUsd = limitUsd;
    this.requests = requests;
  }

  /** What a new request can still have. */
  get leftUsd(): number {
    return this.limitUsd - this.spentUsd - this.heldUsd;
  }

  private fits(usd: number): boolean {
    return this.spentUsd + this.heldUsd + usd <= this.limitUsd;
  }

  takeRequest(): boolean {
    if (this.requests > 0) return this.requests-- > 0;
    this.refused = true;
    return false;
  }

  /** Returns a function to call once with the real cost, or with nothing when it is not known. */
  reserve(usd: number): ((actual?: number) => void) | undefined {
    if (!this.fits(usd)) {
      // Money held by another request may come back, so only a lasting shortage ends the run.
      if (this.spentUsd + usd > this.limitUsd) this.refused = true;
      return undefined;
    }
    this.heldUsd += usd;
    return (actual = usd) => {
      this.heldUsd -= usd;
      this.spentUsd += actual;
    };
  }
}
