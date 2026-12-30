import type { Agent, StreamFn } from '@earendil-works/pi-agent-core';
import type { Api, AssistantMessage, Model } from '@earendil-works/pi-ai';
import { calculateCost, createModels, type Models, type Provider } from '@earendil-works/pi-ai/models';
import { anthropicProvider } from '@earendil-works/pi-ai/providers/anthropic';
import { googleProvider } from '@earendil-works/pi-ai/providers/google';
import { openaiProvider } from '@earendil-works/pi-ai/providers/openai';
import { createAssistantMessageEventStream } from '@earendil-works/pi-ai/utils/event-stream';
import type { Budget } from './budget.ts';

/**
 * The services a person can bring a key for. Pi knows more, and each needs a trial before it is added here. Only API
 * keys fit `key`: Pi would treat other values as a ChatGPT or Claude account, which other products may not use.
 */
const SERVICES = [
  {
    id: 'anthropic',
    name: 'Anthropic',
    variable: 'ANTHROPIC_API_KEY',
    key: /^sk-ant-(?!oat)/,
    provider: anthropicProvider,
  },
  { id: 'openai', name: 'OpenAI', variable: 'OPENAI_API_KEY', key: /^sk-/, provider: openaiProvider },
  { id: 'google', name: 'Google', variable: 'GEMINI_API_KEY', key: /^\S+$/, provider: googleProvider },
] as const;

/** Every request sets this much aside unless its sender asks for more, and a longer reply is cut off. */
export const MAX_REPLY = 16_000;
/** More than any of the services counts for one picture of at most 1568 pixels a side. */
const PICTURE_TOKENS = 5000;
/** What a service adds around the messages and tools. */
const WRAPPING_TOKENS = 3000;
/** Prices can be a little higher in some regions. */
const MARGIN = 1.1;

export interface Choice {
  id: string;
  name: string;
  service: string;
}

/**
 * The person's own AI keys, and the only way to use them. Keys stay in this process. They are given to one service
 * each, and never to a model, a log or a file.
 */
export class Ai {
  private readonly models: Models;
  private readonly keys: ReadonlyMap<string, string>;

  /** `providers` replaces the real services in tests. */
  constructor(
    keys: ReadonlyMap<string, string>,
    providers: Provider[] = SERVICES.filter((s) => keys.has(s.id)).map((s) => s.provider()),
  ) {
    this.keys = keys;
    // Pi would otherwise look for other keys and accounts on this computer.
    const models = createModels({ authContext: { env: async () => undefined, fileExists: async () => false } });
    for (const provider of providers) models.setProvider(provider);
    this.models = models;
  }

  /** Takes the keys out of the environment, so that nothing started later can inherit them. */
  static fromEnvironment(env: NodeJS.ProcessEnv = process.env): Ai {
    const keys = new Map<string, string>();
    const wrong: string[] = [];
    for (const { id, variable, key } of SERVICES) {
      const value = env[variable];
      delete env[variable];
      if (value) key.test(value) ? keys.set(id, value) : wrong.push(variable);
    }
    if (wrong.length)
      throw new Error(`${wrong.join(' and ')} does not hold an API key. An account login can't be used here.`);
    if (!keys.size)
      throw new Error(`No AI key is set. Use one or more of ${SERVICES.map((s) => s.variable).join(', ')}.`);
    return new Ai(keys);
  }

  /** The models that can be used: they see pictures, and their price is known. */
  choices(): Choice[] {
    return this.models
      .getModels()
      .filter(usable)
      .map((m) => ({ id: `${m.provider}/${m.id}`, name: m.name, service: m.provider }));
  }

  model(id: string): Model<Api> {
    const slash = id.indexOf('/');
    const model = this.models.getModel(id.slice(0, slash), id.slice(slash + 1));
    if (!model || !usable(model)) throw new Error(`The model ${id} can't be used. There may be no key for it.`);
    return model;
  }

  /** Every agent that uses this AI is shown to it. Here nothing is done with it. A paid trial notes what its tools do (src/trace). */
  watch(_agent: Agent): void {}

  /** Takes the keys out of a text, also where JSON writes them in another way. Nothing as short as the stand-ins in tests is a key. */
  hide(text: string): string {
    return [...this.keys.values()]
      .filter((key) => key.length >= 8)
      .flatMap((key) => [key, JSON.stringify(key).slice(1, -1)])
      .reduce((left, key) => left.replaceAll(key, '[key]'), text);
  }

  /**
   * Sends requests for Pi's loop. Like the relay, it sets aside the most a request can cost before it leaves, so the
   * limit holds with every service. When little is left, it allows a shorter reply before it gives up. Pi expects failures as a reply and not as an exception. `onStatus` receives the
   * HTTP status of each answer.
   */
  sender(
    budget: Budget,
    { maxReply = MAX_REPLY, onStatus }: { maxReply?: number; onStatus?: (status: number) => void } = {},
  ): StreamFn {
    return (model, context, options) => {
      // Nothing is sent for a job that has ended, so nothing is set aside or paid for it.
      if (options?.signal?.aborted) return failed(model, 'The work was stopped.');
      const tokens = mostTokens(model, context.messages);
      const reply = replyFor(model, tokens, budget.leftUsd, maxReply);
      const settle = budget.takeRequest() ? budget.reserve(mostUsd(model, tokens, reply)) : undefined;
      if (!settle) return failed(model, 'The spending limit was reached.');
      let status = 0;
      const stream = this.models.streamSimple(model, context, {
        ...options,
        apiKey: this.keys.get(model.provider),
        maxTokens: Math.min(reply, model.maxTokens),
        // Only failures before a reply starts are tried again. The services don't charge for those.
        maxRetries: 2,
        maxRetryDelayMs: 10_000,
        // The conversation lives here and not on the service's side.
        sessionId: undefined,
        disableContinuation: true,
        identity: { attribution: null, userAgent: { custom: 'miniapp-builder' } },
        onPayload: (request) => {
          if (!hasLimit(request, reply)) throw new Error('A request without a limit for the reply was not sent.');
        },
        onResponse: (response) => {
          status = response.status;
          onStatus?.(status);
        },
      });
      void stream.result().then(
        (reply) => settle(actualUsd(model, reply, status)),
        () => settle(),
      );
      return stream;
    };
  }
}

const usable = (model: Model<Api>) =>
  (model.type ?? 'chat') === 'chat' && model.input.includes('image') && model.cost.input > 0 && model.cost.output > 0;

/** Each service has its own name for it. Without it, a reply could cost more than was set aside. */
function hasLimit(request: unknown, maxReply: number): boolean {
  const { max_tokens, max_output_tokens, generationConfig, config } = request as Record<string, unknown> &
    Record<'generationConfig' | 'config', { maxOutputTokens?: unknown } | undefined>;
  const limit = max_tokens ?? max_output_tokens ?? generationConfig?.maxOutputTokens ?? config?.maxOutputTokens;
  return typeof limit === 'number' && limit > 0 && limit <= maxReply;
}

type Sent = Parameters<StreamFn>[1]['messages'];

/** The most tokens a request can hold. The size of what this model has already read is known. A new token is at least one byte. */
export function mostTokens(model: Pick<Model<Api>, 'id' | 'provider'>, messages: Sent): number {
  const last = messages.findLastIndex(
    (m) => m.role === 'assistant' && m.model === model.id && m.provider === model.provider && m.usage.totalTokens > 0,
  );
  const usage = last < 0 ? undefined : (messages[last] as AssistantMessage).usage;
  let pictures = 0;
  const text = JSON.stringify(messages.slice(last + 1), (_, value) => {
    if (value?.type !== 'image') return value;
    pictures++;
    return null;
  });
  const known = usage ? usage.input + usage.cacheRead + usage.cacheWrite + usage.output : 0;
  return known + Buffer.byteLength(text) + pictures * PICTURE_TOKENS + WRAPPING_TOKENS;
}

/** The longest reply that `leftUsd` pays for, but never under a quarter of the usual length. That would only be cut off. */
function replyFor(model: Model<Api>, tokens: number, leftUsd: number, maxReply: number): number {
  const whole = Math.min(maxReply, model.maxTokens);
  const input = mostUsd(model, tokens, 0);
  const each = (mostUsd(model, tokens, whole) - input) / whole;
  return Math.min(whole, Math.max(Math.ceil(whole / 4), Math.floor((leftUsd - input) / each)));
}

/** The price of the dearest way to read that much, and a reply of full length. */
export function mostUsd(model: Pick<Model<Api>, 'cost' | 'maxTokens'>, tokens: number, maxReply = MAX_REPLY): number {
  const rates = [model.cost, ...(model.cost.tiers ?? []).filter((tier) => tokens > tier.inputTokensAbove)];
  const input = Math.max(...rates.flatMap((r) => [r.input, r.cacheWrite]));
  const output = Math.max(...rates.map((r) => r.output));
  return ((tokens * input + Math.min(maxReply, model.maxTokens) * output) * MARGIN) / 1e6;
}

/** Undefined when it isn't known. The whole amount set aside then counts as spent. */
function actualUsd(model: Model<Api>, { stopReason, usage }: AssistantMessage, status: number): number | undefined {
  if (status >= 400) return 0;
  const whole = stopReason === 'stop' || stopReason === 'toolUse' || stopReason === 'length';
  if (!whole || usage.totalTokens <= 0) return undefined;
  // The service's own sum, or ours when it gives none.
  return usage.cost.total || calculateCost(model, structuredClone(usage)).total;
}

function failed(model: Model<Api>, errorMessage: string) {
  const none = { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 };
  const error: AssistantMessage = {
    role: 'assistant',
    content: [],
    api: model.api,
    provider: model.provider,
    model: model.id,
    stopReason: 'error',
    errorMessage,
    usage: { ...none, totalTokens: 0, cost: { ...none, total: 0 } },
    timestamp: Date.now(),
  };
  const stream = createAssistantMessageEventStream();
  stream.push({ type: 'error', reason: 'error', error });
  stream.end(error);
  return stream;
}
