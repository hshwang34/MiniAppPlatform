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
const MAX_TOKENS = 64_000;

export interface RelayOptions {
  token: string;
  upstream: Upstream;
  /** The only models this run may use. */
  models: string[];
  maxBody?: number;
  /** A last stop for a program that ignores its own limits. */
  maxRequests?: number;
}

/**
 * The API can itself open web pages, call other servers and run code. Any of those would be a way out of the
 * sandbox, so a request may only hold tools that run here.
 */
function allowed(body: Buffer, models: string[]): boolean {
  let request: Record<string, unknown>;
  try {
    request = JSON.parse(body.toString());
  } catch {
    return false;
  }
  if (typeof request !== 'object' || request === null || !models.includes(request.model as string)) return false;
  if ('mcp_servers' in request || 'container' in request || 'fallbacks' in request) return false;
  if (request.max_tokens !== undefined && !(Number(request.max_tokens) <= MAX_TOKENS)) return false;
  const tools = request.tools ?? [];
  return Array.isArray(tools) && tools.every((t) => t && typeof t === 'object' && (t.type === undefined || t.type === 'custom'));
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
      const body = Buffer.concat(chunks);
      if (!allowed(body, options.models)) return refuse(403);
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
    for (const name of ['anthropic-version', 'anthropic-beta']) {
      const value = headers[name];
      if (typeof value === 'string') pass[name] = value;
    }
    const answer = await fetch(url, {
      method: 'POST', redirect: 'error', body: new Uint8Array(body),
      headers: { ...pass, 'content-type': 'application/json', 'x-api-key': key },
    });
    response.writeHead(answer.status, { 'content-type': answer.headers.get('content-type') ?? 'application/json' });
    if (answer.body) for await (const chunk of answer.body) response.write(chunk);
    response.end();
  };
}
