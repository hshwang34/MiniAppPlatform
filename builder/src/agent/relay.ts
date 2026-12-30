import { createServer, type IncomingHttpHeaders } from 'node:http';
import type { AddressInfo } from 'node:net';
import { pipeline } from 'node:stream/promises';
import { costUsd, hasPrice, mostUsd, type Budget, type Usage } from '../ai/budget.ts';

/** Sends a checked request on. It must stop, and drop the connection, when `signal` says so. */
export interface Upstream {
  (request: { url: string; body: Buffer; headers: IncomingHttpHeaders; signal: AbortSignal }): Promise<Response>;
}

const API = 'https://api.anthropic.com';
/** Exact request targets and the fixed address each one goes to. Nothing in a request can change where it goes. */
const TARGETS = new Map(
  ['/v1/messages', '/v1/messages?beta=true', '/v1/messages/count_tokens', '/v1/messages/count_tokens?beta=true'].map(
    (target) => [target, API + target],
  ),
);
const COUNT = '/v1/messages/count_tokens';
/** A long conversation with every screenshot of 12 checks. The API itself would accept 32 MB. */
const MAX_BODY = 12 * 1024 * 1024;
/** The whole amount is reserved for each request, so the agent program must be told to ask for no more than this. */
export const MAX_TOKENS = 16_000;
const MAX_AT_ONCE = 4;
// What the agent program was seen to send. Anything new is refused until someone has looked at it.
const FIELDS = new Set([
  'model',
  'messages',
  'system',
  'tools',
  'tool_choice',
  'metadata',
  'max_tokens',
  'thinking',
  'context_management',
  'output_config',
  'stream',
  'temperature',
  'stop_sequences',
]);
const COUNTED = ['model', 'messages', 'system', 'tools', 'tool_choice', 'thinking', 'output_config'];
// No tool_reference: it stands for a whole tool, and the docs don't say whether a token count includes that.
const BLOCKS = new Set(['text', 'image', 'thinking', 'redacted_thinking', 'tool_use', 'tool_result']);
const BETAS = new Set([
  'claude-code-20250219',
  'interleaved-thinking-2025-05-14',
  'context-management-2025-06-27',
  'per-turn-control-2026-07-01',
  'mid-conversation-tool-changes-2026-07-01',
  'thinking-token-count-2026-05-13',
  'effort-2025-11-24',
  'thinking-display-updates-2026-08-18',
]);

export interface RelayOptions {
  token: string;
  upstream: Upstream;
  /** The only models this run may use. Each needs a known price. */
  models: string[];
  /** Shared by every relay of one run, so that a repair round cannot start again from zero. */
  budget: Budget;
  /** Ends the relay and every request in it, when the run is cancelled or out of time. */
  signal?: AbortSignal;
  maxBody?: number;
  maxTokens?: number;
}

type Fields = Record<string, unknown>;
const isObject = (value: unknown): value is Fields =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

/**
 * The API can itself open web addresses, call other servers and run code. Any of those would be a way out of
 * the sandbox, so a request may hold only plain content and tools that run here. The caller sends on what this
 * returns, so that the API reads exactly what was checked.
 */
function checked(body: Buffer, models: string[]): Fields | undefined {
  let request: unknown;
  try {
    request = JSON.parse(body.toString());
  } catch {
    return undefined;
  }
  const good =
    isObject(request) &&
    Object.keys(request).every((name) => FIELDS.has(name)) &&
    models.includes(request.model as string) &&
    (request.tools === undefined ||
      (Array.isArray(request.tools) &&
        request.tools.every((t) => isObject(t) && (t.type === undefined || t.type === 'custom')))) &&
    (request.context_management === undefined || onlyClears(request.context_management)) &&
    (request.system === undefined || plain(request.system)) &&
    (request.messages === undefined ||
      (Array.isArray(request.messages) && request.messages.every((m) => isObject(m) && plain(m.content))));
  return good ? (request as Fields) : undefined;
}

/** Clearing old content makes a request smaller. Other edits, such as a summary, are extra work that costs money. */
function onlyClears(management: unknown): boolean {
  return (
    isObject(management) &&
    Object.keys(management).every((name) => name === 'edits') &&
    Array.isArray(management.edits) &&
    management.edits.every((edit) => isObject(edit) && typeof edit.type === 'string' && edit.type.startsWith('clear_'))
  );
}

function plain(content: unknown): boolean {
  if (typeof content === 'string') return true;
  return (
    Array.isArray(content) &&
    content.every((block) => {
      if (!isObject(block) || !BLOCKS.has(block.type as string)) return false;
      if (block.type === 'image') return isObject(block.source) && block.source.type === 'base64';
      return block.type !== 'tool_result' || block.content === undefined || plain(block.content);
    })
  );
}

/** Reads what a reply cost while it passes through. */
class Meter {
  private text = '';
  private usage: Usage = {};
  private ended = false;
  private readonly decoder = new TextDecoder();
  private readonly stream: boolean;

  constructor(contentType: string) {
    this.stream = contentType.startsWith('text/event-stream');
  }

  read(chunk: Uint8Array) {
    this.text += this.decoder.decode(chunk, { stream: true });
    if (!this.stream) return;
    const lines = this.text.split('\n');
    this.text = lines.pop()!;
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const event = parse(line.slice(5));
      // The counts are running totals, so later ones replace earlier ones.
      if (event?.type === 'message_start' && isObject(event.message)) Object.assign(this.usage, event.message.usage);
      if (event?.type === 'message_delta') Object.assign(this.usage, event.usage);
      if (event?.type === 'message_stop') this.ended = true;
    }
  }

  /** Undefined unless the whole reply was seen. */
  total(): Usage | undefined {
    if (this.stream) return this.ended ? this.usage : undefined;
    const usage = parse(this.text)?.usage;
    return isObject(usage) ? usage : undefined;
  }
}

function parse(text: string): Fields | undefined {
  try {
    const value: unknown = JSON.parse(text);
    return isObject(value) ? value : undefined;
  } catch {
    return undefined;
  }
}

class Refused extends Error {
  readonly status: number;
  constructor(status: number, message = 'The builder does not allow this request.') {
    super(message);
    this.status = status;
  }
}
const noMoney = () => new Refused(402, 'This run has reached its spending limit.');

/**
 * A local door to the Claude API. The agent holds only a throwaway token, and the real key stays here.
 * Money is set aside before a request leaves, so requests that run together cannot pass the limit.
 */
export async function startRelay(options: RelayOptions) {
  const { budget, models, upstream } = options;
  const unknown = models.find((model) => !hasPrice(model));
  if (unknown) throw new Error(`No price is known for ${unknown}. Add it to budget.ts.`);
  const maxTokens = options.maxTokens ?? MAX_TOKENS;
  const ended = new AbortController();
  let active = 0;

  /**
   * Sets aside the most this request can cost. Every request is counted first, which is free. Its size in bytes
   * says too little: a small picture can stand for thousands of tokens.
   */
  async function setAside(request: Fields, body: Buffer, headers: IncomingHttpHeaders, signal: AbortSignal) {
    const model = request.model as string;
    // The cache lasts 5 minutes unless a request asks for the dearer hour. Inside a text, these quotes would be escaped.
    const hour = body.includes('"ttl":"1h"');
    const most = (tokens: number) => mostUsd(model, tokens + 1000, request.max_tokens as number, hour);
    const counted = Object.fromEntries(COUNTED.filter((name) => name in request).map((name) => [name, request[name]]));
    const answer = await upstream({
      url: `${API}${COUNT}?beta=true`,
      body: Buffer.from(JSON.stringify(counted)),
      headers,
      signal,
    });
    const tokens = parse(await answer.text())?.input_tokens;
    if (!answer.ok || typeof tokens !== 'number')
      throw new Refused(503, 'The size of this request could not be counted.');
    signal.throwIfAborted();
    // The count is an estimate that can be off by a small amount.
    const settle = budget.reserve(most(tokens * 1.05));
    if (settle) return settle;
    throw budget.refused ? noMoney() : new Refused(429, 'Another request is holding the rest of the budget.');
  }

  const server = createServer(async (request, response) => {
    const refuse = ({ status, message }: Refused) =>
      void response
        .writeHead(status, { connection: 'close', 'content-type': 'application/json' })
        .end(JSON.stringify({ type: 'error', error: { type: 'relay_refused', message } }));
    const url = request.method === 'POST' ? TARGETS.get(request.url ?? '') : undefined;
    if (!url || request.headers['x-api-key'] !== options.token) return refuse(new Refused(403));
    if (active >= MAX_AT_ONCE) return refuse(new Refused(429, 'Too many requests at once.'));
    active++;
    const gone = new AbortController();
    response.once('close', () => gone.abort());
    const signal = AbortSignal.any([gone.signal, ended.signal]);
    let settle: ((actual?: number) => void) | undefined;
    let cost: number | undefined;
    try {
      const chunks: Buffer[] = [];
      let size = 0;
      for await (const chunk of request as AsyncIterable<Buffer>) {
        size += chunk.length;
        if (size > (options.maxBody ?? MAX_BODY)) throw new Refused(413);
        chunks.push(chunk);
      }
      const checkedRequest = checked(Buffer.concat(chunks), models);
      if (!checkedRequest) throw new Refused(403);
      const limit = checkedRequest.max_tokens;
      const free = url.includes(COUNT);
      if (!free && !(Number.isInteger(limit) && (limit as number) > 0 && (limit as number) <= maxTokens))
        throw new Refused(403, `max_tokens must be from 1 to ${maxTokens}.`);
      if (!budget.takeRequest()) throw noMoney();
      const body = Buffer.from(JSON.stringify(checkedRequest));
      if (!free) settle = await setAside(checkedRequest, body, request.headers, signal);

      const answer = await upstream({ url, body, headers: request.headers, signal });
      const type = answer.headers.get('content-type') ?? 'application/json';
      const meter = new Meter(type);
      // The API turned the request down before any work. Its other errors may come after some.
      if (answer.status >= 400 && answer.status < 500) cost = 0;
      response.writeHead(answer.status, { 'content-type': type });
      try {
        // Reads no faster than the agent does, and lets go of both ends when either one stops.
        await pipeline(
          (answer.body ?? []) as AsyncIterable<Uint8Array>,
          async function* (parts: AsyncIterable<Uint8Array>) {
            for await (const part of parts) {
              meter.read(part);
              yield part;
            }
          },
          response,
          { signal },
        );
      } finally {
        cost ??= costUsd(checkedRequest.model as string, meter.total());
      }
    } catch (error) {
      if (response.headersSent) response.destroy();
      else refuse(error instanceof Refused ? error : new Refused(502, 'The AI service could not be reached.'));
    } finally {
      active--;
      settle?.(cost);
    }
  });
  await new Promise<void>((done) => server.listen(0, '127.0.0.1', done));
  const close = () => {
    options.signal?.removeEventListener('abort', close);
    ended.abort();
    server.closeAllConnections();
    server.close();
  };
  options.signal?.addEventListener('abort', close);
  if (options.signal?.aborted) close();
  return { port: (server.address() as AddressInfo).port, close };
}

export function claudeApi(key: string): Upstream {
  return ({ url, body, headers, signal }) => {
    const pass: Record<string, string> = {};
    if (typeof headers['anthropic-version'] === 'string') pass['anthropic-version'] = headers['anthropic-version'];
    const betas = String(headers['anthropic-beta'] ?? '')
      .split(',')
      .map((b) => b.trim())
      .filter((b) => BETAS.has(b));
    if (betas.length) pass['anthropic-beta'] = betas.join(',');
    return fetch(url, {
      method: 'POST',
      redirect: 'error',
      body: new Uint8Array(body),
      signal,
      headers: { ...pass, 'content-type': 'application/json', 'x-api-key': key },
    });
  };
}
