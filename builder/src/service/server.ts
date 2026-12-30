import { createHash, timingSafeEqual, X509Certificate } from 'node:crypto';
import type { IncomingMessage, ServerResponse } from 'node:http';
import { createServer } from 'node:https';
import type { AddressInfo } from 'node:net';
import type { StudioEvent } from '../contract/events.ts';
import { ApiError, parse, STATUS_OF, type AskToBuild, type Choose, type Said } from './contract.ts';
import { prove, type Pairing } from './pairing.ts';
import type { Store } from './store.ts';
import type { Studio } from './studio.ts';

export const PORT = 8737;
/** Four photos and the text. */
export const MAX_REQUEST_BYTES = 17 * 1024 * 1024;
const MAX_HELLO_BYTES = 1024;
/** Together, in one second. Short, so that a program that uses them all up can't lock a phone out after it stops. */
const MAX_HELLOS = 100;
const MAX_STREAMS = 16;
/** A phone that stops reading is cut off. It asks again from the last event it has. */
const MAX_UNSENT = 4 * 1024 * 1024;

export interface ServerOptions {
  store: Store;
  studio: Studio;
  agent: string;
  pairing: Pairing;
  port?: number;
  heartbeatMs?: number;
  log?: (message: string) => void;
}

/** Serves contract/studio-api/ to this computer only. */
export async function startServer(options: ServerOptions) {
  const { store, studio } = options;
  let pairing = options.pairing;
  let hellos = { second: 0, count: 0 };
  const streams = new Set<ServerResponse>();

  async function handle(request: IncomingMessage, response: ServerResponse) {
    const { port } = server.address() as AddressInfo;
    // A web page can reach this port too. Its requests name another host or carry an Origin.
    if (
      request.headers.origin !== undefined ||
      ![`127.0.0.1:${port}`, `localhost:${port}`].includes(request.headers.host ?? '')
    ) {
      throw new ApiError('forbidden', 'Only the Studio app may use this service.');
    }
    if (request.method === 'POST' && request.url === '/v1/hello') return hello(request, response);
    if (!timingSafeEqual(digest(request.headers.authorization ?? ''), digest(`Bearer ${pairing.token}`)))
      throw new ApiError('unauthorized', 'The pairing token is missing or wrong.');
    const url = new URL(request.url ?? '/', 'http://service');
    const [version, group, id, action, ...more] = url.pathname.slice(1).split('/');
    const route =
      version === 'v1' && !more.length
        ? `${request.method} ${group}${id ? '/id' : ''}${action ? `/${action}` : ''}`
        : '';
    const read = async <T>(kind: Parameters<typeof parse>[0]) => parse<T>(kind, await readBody(request));
    switch (route) {
      case 'GET status':
        return send(response, 200, {
          service: 'miniapp-builder',
          apiVersion: 1,
          agent: options.agent,
          maxRequestBytes: MAX_REQUEST_BYTES,
          flow: studio.flow,
        });
      case 'GET projects':
        return send(response, 200, {
          projects: store
            .all()
            .map((e) => e.project)
            .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)),
        });
      case 'POST projects':
        return send(response, 202, await studio.start(await read<Said>('startProject')));
      case 'GET projects/id':
        return send(response, 200, store.get(id!).project);
      case 'POST projects/id/messages':
        return send(response, 202, await studio.message(id!, await read<Said>('sendMessage')));
      case 'POST projects/id/choices':
        return send(response, 202, await studio.choose(id!, await read<Choose>('choose')));
      case 'POST projects/id/ready':
        return send(response, 202, await studio.ready(id!, await read<AskToBuild>('askToBuild')));
      case 'POST projects/id/cancel':
        return send(response, 202, await studio.cancel(id!, await read('cancel')));
      case 'GET projects/id/events':
        return stream(request, response, id!, url.searchParams.get('after'));
      case 'GET files/id': {
        const bytes = await store.file(id!);
        const type = bytes[0] === 0x89 ? 'image/png' : bytes[0] === 0xff ? 'image/jpeg' : 'application/octet-stream';
        response.writeHead(200, {
          ...HEADERS,
          'content-type': type,
          'content-length': bytes.length,
          'cache-control': 'private, max-age=31536000, immutable',
        });
        return void response.end(bytes);
      }
      default:
        throw new ApiError('not_found', 'There is nothing here.');
    }
  }

  /** Answered without a token, so that the phone can check this service before it sends one. */
  async function hello(request: IncomingMessage, response: ServerResponse) {
    const second = Math.floor(performance.now() / 1000);
    if (hellos.second !== second) hellos = { second, count: 0 };
    if (++hellos.count > MAX_HELLOS) throw new ApiError('too_many', 'Too many hellos. Try again in a second.');
    const { nonce } = parse<{ nonce: string }>('hello', await readBody(request, MAX_HELLO_BYTES));
    send(response, 200, { proof: prove(pairing.token, nonce, new X509Certificate(pairing.certificate).raw) });
  }

  function stream(request: IncomingMessage, response: ServerResponse, id: string, query: string | null) {
    const text = request.headers['last-event-id'] ?? query ?? '0';
    if (typeof text !== 'string' || !/^\d{1,9}$/.test(text))
      throw new ApiError('bad_request', '`after` is not an event number.');
    store.get(id);
    if (streams.size >= MAX_STREAMS) throw new ApiError('too_many', 'Too many connections are open.');
    streams.add(response);
    response.writeHead(200, {
      ...HEADERS,
      'content-type': 'text/event-stream; charset=utf-8',
      'cache-control': 'no-store',
    });
    response.write(':\n\n');
    const beat = setInterval(() => response.write(':\n\n'), options.heartbeatMs ?? 15_000);
    let live = false;
    const leave = store.follow(id, Number(text), (events: StudioEvent[]) => {
      for (const event of events)
        response.write(`id: ${event.id}\nevent: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`);
      // Only for news. A long history is sent whole once, or a phone could never read it again.
      if (live && response.writableLength > MAX_UNSENT) response.destroy();
    });
    live = true;
    response.on('close', () => {
      clearInterval(beat);
      leave();
      streams.delete(response);
    });
  }

  const server = createServer(
    { ...tls(pairing), handshakeTimeout: 5_000, requestTimeout: 60_000, headersTimeout: 10_000, maxHeaderSize: 16_384 },
    (request, response) => {
      handle(request, response).catch((error: unknown) => {
        const known = error instanceof ApiError ? error : new ApiError('internal', 'Something went wrong.');
        if (known !== error) options.log?.(error instanceof Error ? (error.stack ?? error.message) : String(error));
        if (response.headersSent) return void response.destroy();
        // The rest of a refused request is not read, so the connection can't be used again.
        send(
          response,
          STATUS_OF[known.code],
          { error: { code: known.code, message: known.message } },
          request.complete ? {} : { connection: 'close' },
        );
      });
    },
  );
  server.maxConnections = 64;
  await new Promise<void>((done, failed) => {
    server.once('error', failed);
    server.listen(options.port ?? PORT, '127.0.0.1', done);
  });
  return {
    port: (server.address() as AddressInfo).port,
    /** Ends the old pairing. Whoever is connected has to pair again with the new code. */
    pair(next: Pairing) {
      pairing = next;
      server.setSecureContext(tls(next));
      server.closeAllConnections();
    },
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
const tls = ({ key, certificate }: Pairing) => ({ key, cert: certificate, minVersion: 'TLSv1.3' as const });
const digest = (text: string) => createHash('sha256').update(text).digest();

function send(response: ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}) {
  response.writeHead(status, {
    ...HEADERS,
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
    ...headers,
  });
  response.end(JSON.stringify(body));
}

async function readBody(request: IncomingMessage, most = MAX_REQUEST_BYTES): Promise<unknown> {
  if (!/^application\/json\s*(;|$)/i.test(request.headers['content-type'] ?? ''))
    throw new ApiError('bad_request', 'Send JSON.');
  const tooLarge = () => new ApiError('too_large', `This request can hold ${most} bytes.`);
  if (Number(request.headers['content-length'] ?? 0) > most) throw tooLarge();
  const parts: Buffer[] = [];
  let bytes = 0;
  // Not a for-await loop, because leaving one closes the connection before the answer is sent.
  await new Promise<void>((done, failed) => {
    request.on('data', (part: Buffer) => {
      bytes += part.length;
      if (bytes > most) {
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
