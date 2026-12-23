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

/** A local door to the Claude API. The agent holds only a throwaway token, and the real key stays here. */
export async function startRelay(options: { token: string; upstream: Upstream; maxBody?: number }) {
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
      await options.upstream({ url, body: Buffer.concat(chunks), headers: request.headers, response });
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
