import { createHash, timingSafeEqual } from 'node:crypto';
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { ApiError, parse, STATUS_OF, type Choose, type Said, type StudioEvent } from './contract.ts';
import type { Store } from './store.ts';
import type { Studio } from './studio.ts';

export const PORT = 8737;
/** Four photos and the text. */
export const MAX_REQUEST_BYTES = 17 * 1024 * 1024;
const MAX_STREAMS = 16;
/** A phone that stops reading is cut off. It asks again from the last event it has. */
const MAX_UNSENT = 4 * 1024 * 1024;

export interface ServerOptions {
  store: Store;
  studio: Studio;
  agent: string;
  token: string;
  port?: number;
  heartbeatMs?: number;
  log?: (message: string) => void;
}

/** Serves contract/studio-api/ to this computer only. */
export async function startServer(options: ServerOptions) {
  const { store, studio } = options;
  const wanted = digest(`Bearer ${options.token}`);
  const streams = new Set<ServerResponse>();

  async function handle(request: IncomingMessage, response: ServerResponse) {
    const { port } = server.address() as AddressInfo;
    // A web page can reach this port too. Its requests name another host or carry an Origin.
    if (request.headers.origin !== undefined || ![`127.0.0.1:${port}`, `localhost:${port}`].includes(request.headers.host ?? '')) {
      throw new ApiError('forbidden', 'Only the Studio app may use this service.');
    }
    if (!timingSafeEqual(digest(request.headers.authorization ?? ''), wanted)) throw new ApiError('unauthorized', 'The pairing token is missing or wrong.');
    const url = new URL(request.url ?? '/', 'http://service');
    const [version, group, id, action, ...more] = url.pathname.slice(1).split('/');
    const route = version === 'v1' && !more.length ? `${request.method} ${group}${id ? '/id' : ''}${action ? `/${action}` : ''}` : '';
    const read = async <T>(kind: Parameters<typeof parse>[0]) => parse<T>(kind, await readBody(request));
    switch (route) {
      case 'GET status': return send(response, 200, { service: 'miniapp-builder', apiVersion: 1, agent: options.agent, maxRequestBytes: MAX_REQUEST_BYTES });
      case 'GET projects': return send(response, 200, { projects: store.all().map((e) => e.project).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)) });
      case 'POST projects': return send(response, 202, await studio.start(await read<Said>('startProject')));
      case 'GET projects/id': return send(response, 200, store.get(id!).project);
      case 'POST projects/id/messages': return send(response, 202, await studio.message(id!, await read<Said>('sendMessage')));
      case 'POST projects/id/choices': return send(response, 202, await studio.choose(id!, await read<Choose>('choose')));
      case 'POST projects/id/cancel': return send(response, 202, await studio.cancel(id!, await read('cancel')));
      case 'GET projects/id/events': return stream(request, response, id!, url.searchParams.get('after'));
      case 'GET files/id': {
        const bytes = await store.file(id!);
        const type = bytes[0] === 0x89 ? 'image/png' : bytes[0] === 0xff ? 'image/jpeg' : 'application/octet-stream';
        response.writeHead(200, { ...HEADERS, 'content-type': type, 'content-length': bytes.length, 'cache-control': 'private, max-age=31536000, immutable' });
        return void response.end(bytes);
      }
      default: throw new ApiError('not_found', 'There is nothing here.');
    }
  }

  function stream(request: IncomingMessage, response: ServerResponse, id: string, query: string | null) {
    const text = request.headers['last-event-id'] ?? query ?? '0';
    if (typeof text !== 'string' || !/^\d{1,9}$/.test(text)) throw new ApiError('bad_request', '`after` is not an event number.');
    store.get(id);
    if (streams.size >= MAX_STREAMS) throw new ApiError('too_many', 'Too many connections are open.');
    streams.add(response);
    response.writeHead(200, { ...HEADERS, 'content-type': 'text/event-stream; charset=utf-8', 'cache-control': 'no-store' });
    response.write(':\n\n');
    const beat = setInterval(() => response.write(':\n\n'), options.heartbeatMs ?? 15_000);
    const leave = store.follow(id, Number(text), (events: StudioEvent[]) => {
      for (const event of events) response.write(`id: ${event.id}\nevent: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`);
      if (response.writableLength > MAX_UNSENT) response.destroy();
    });
    response.on('close', () => {
      clearInterval(beat);
      leave();
      streams.delete(response);
    });
  }

  const server = createServer({ requestTimeout: 60_000, headersTimeout: 10_000, maxHeaderSize: 16_384 }, (request, response) => {
    handle(request, response).catch((error: unknown) => {
      const known = error instanceof ApiError ? error : new ApiError('internal', 'Something went wrong.');
      if (known !== error) options.log?.(error instanceof Error ? error.stack ?? error.message : String(error));
      if (response.headersSent) return void response.destroy();
      // The rest of a refused request is not read, so the connection can't be used again.
      send(response, STATUS_OF[known.code], { error: { code: known.code, message: known.message } }, request.complete ? {} : { connection: 'close' });
    });
  });
  server.maxConnections = 64;
  await new Promise<void>((done, failed) => {
    server.once('error', failed);
    server.listen(options.port ?? PORT, '127.0.0.1', done);
  });
  return {
    port: (server.address() as AddressInfo).port,
    async close() {
      for (const response of streams) response.end();
      await new Promise((done) => {
        server.close(done);
        server.closeAllConnections();
      });
    },
  };
}

const HEADERS = { 'x-content-type-options': 'nosniff', 'content-security-policy': "default-src 'none'" };
const digest = (text: string) => createHash('sha256').update(text).digest();

function send(response: ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}) {
  response.writeHead(status, { ...HEADERS, 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', ...headers });
  response.end(JSON.stringify(body));
}

async function readBody(request: IncomingMessage): Promise<unknown> {
  if (!/^application\/json\s*(;|$)/i.test(request.headers['content-type'] ?? '')) throw new ApiError('bad_request', 'Send JSON.');
  const tooLarge = () => new ApiError('too_large', `A request can hold ${MAX_REQUEST_BYTES} bytes.`);
  if (Number(request.headers['content-length'] ?? 0) > MAX_REQUEST_BYTES) throw tooLarge();
  const parts: Buffer[] = [];
  let bytes = 0;
  // Not a for-await loop, because leaving one closes the connection before the answer is sent.
  await new Promise<void>((done, failed) => {
    request.on('data', (part: Buffer) => {
      bytes += part.length;
      if (bytes > MAX_REQUEST_BYTES) {
        request.pause();
        failed(tooLarge());
      } else parts.push(part);
    });
    request.on('end', done);
    request.on('error', failed);
    request.on('close', () => failed(new ApiError('bad_request', 'The request was cut off.')));
  });
  try {
    return JSON.parse(Buffer.concat(parts).toString('utf8'));
  } catch {
    throw new ApiError('bad_request', 'This is not JSON.');
  }
}
