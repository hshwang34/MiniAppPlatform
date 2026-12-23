import { createServer, type IncomingHttpHeaders, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';

export interface Upstream {
  (request: { url: string; body: Buffer; headers: IncomingHttpHeaders; response: ServerResponse }): Promise<void>;
}

const API = 'https://api.anthropic.com';
/** Exact request targets and the fixed address each one goes to. Nothing in a request can change where it goes. */
const TARGETS = new Map(
  ['/v1/messages', '/v1/messages?beta=true', '/v1/messages/count_tokens', '/v1/messages/count_tokens?beta=true']
    .map((target) => [target, API + target]),
);
const MAX_BODY = 32 * 1024 * 1024;
const MAX_TOKENS = 128_000;
// What the agent program was seen to send. Anything new is refused until someone has looked at it.
const FIELDS = new Set(['model', 'messages', 'system', 'tools', 'tool_choice', 'metadata', 'max_tokens', 'thinking',
  'context_management', 'output_config', 'stream', 'temperature', 'stop_sequences']);
const BLOCKS = new Set(['text', 'image', 'thinking', 'redacted_thinking', 'tool_use', 'tool_result', 'tool_reference']);
const BETAS = new Set(['claude-code-20250219', 'interleaved-thinking-2025-05-14', 'context-management-2025-06-27',
  'per-turn-control-2026-07-01', 'mid-conversation-tool-changes-2026-07-01', 'thinking-token-count-2026-05-13',
  'effort-2025-11-24', 'thinking-display-updates-2026-08-18']);

export interface RelayOptions {
  token: string;
  upstream: Upstream;
  /** The only models this run may use. */
  models: string[];
  maxBody?: number;
  /** A last stop for a program that ignores its own limits. */
  maxRequests?: number;
}

type Fields = Record<string, unknown>;
const isObject = (value: unknown): value is Fields => typeof value === 'object' && value !== null && !Array.isArray(value);

/**
 * The API can itself open web addresses, call other servers and run code. Any of those would be a way out of
 * the sandbox, so a request may hold only plain content and tools that run here. Returns what to send on, so
 * that the API reads exactly what was checked.
 */
function checked(body: Buffer, models: string[]): Buffer | undefined {
  let request: unknown;
  try {
    request = JSON.parse(body.toString());
  } catch {
    return undefined;
  }
  const good = isObject(request) && Object.keys(request).every((name) => FIELDS.has(name))
    && models.includes(request.model as string)
    && (request.max_tokens === undefined || (typeof request.max_tokens === 'number' && request.max_tokens <= MAX_TOKENS))
    && (request.tools === undefined || (Array.isArray(request.tools)
      && request.tools.every((t) => isObject(t) && (t.type === undefined || t.type === 'custom'))))
    && (request.system === undefined || plain(request.system))
    && (request.messages === undefined || (Array.isArray(request.messages) && request.messages.every((m) => isObject(m) && plain(m.content))));
  return good ? Buffer.from(JSON.stringify(request)) : undefined;
}

function plain(content: unknown): boolean {
  if (typeof content === 'string') return true;
  return Array.isArray(content) && content.every((block) => {
    if (!isObject(block) || !BLOCKS.has(block.type as string)) return false;
    if (block.type === 'image') return isObject(block.source) && block.source.type === 'base64';
    return block.type !== 'tool_result' || block.content === undefined || plain(block.content);
  });
}

/** A local door to the Claude API. The agent holds only a throwaway token, and the real key stays here. */
export async function startRelay(options: RelayOptions) {
  let left = options.maxRequests ?? 500;
  const server = createServer(async (request, response) => {
    const refuse = (status: number) => void response.writeHead(status, { connection: 'close' }).end();
    const url = request.method === 'POST' ? TARGETS.get(request.url ?? '') : undefined;
    if (!url || request.headers['x-api-key'] !== options.token) return refuse(403);
    try {
      const chunks: Buffer[] = [];
      let size = 0;
      for await (const chunk of request as AsyncIterable<Buffer>) {
        size += chunk.length;
        if (size > (options.maxBody ?? MAX_BODY)) return refuse(413);
        chunks.push(chunk);
      }
      const body = checked(Buffer.concat(chunks), options.models);
      if (!body) return refuse(403);
      if (left-- <= 0) return refuse(429);
      await options.upstream({ url, body, headers: request.headers, response });
    } catch {
      if (response.headersSent) response.destroy();
      else refuse(502);
    }
  });
  await new Promise<void>((done) => server.listen(0, '127.0.0.1', done));
  return {
    port: (server.address() as AddressInfo).port,
    close() {
      server.closeAllConnections();
      server.close();
    },
  };
}

export function claudeApi(key: string): Upstream {
  return async ({ url, body, headers, response }) => {
    const pass: Record<string, string> = {};
    if (typeof headers['anthropic-version'] === 'string') pass['anthropic-version'] = headers['anthropic-version'];
    const betas = String(headers['anthropic-beta'] ?? '').split(',').map((b) => b.trim()).filter((b) => BETAS.has(b));
    if (betas.length) pass['anthropic-beta'] = betas.join(',');
    const answer = await fetch(url, {
      method: 'POST', redirect: 'error', body: new Uint8Array(body),
      headers: { ...pass, 'content-type': 'application/json', 'x-api-key': key },
    });
    response.writeHead(answer.status, { 'content-type': answer.headers.get('content-type') ?? 'application/json' });
    if (answer.body) for await (const chunk of answer.body) response.write(chunk);
    response.end();
  };
}
