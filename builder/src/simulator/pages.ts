import { randomBytes, timingSafeEqual } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { join } from 'node:path';
import { z } from 'zod';
import { KIT_FOLDER } from '../browser/pictures.ts';
import type { Preview } from '../mockup/glimpse.ts';
import type { Direction } from '../mockup/mockup.ts';
import { tappable } from '../mockup/tap.ts';
import { Refused } from './refused.ts';
import type { Listener, Simulation, State } from './simulation.ts';

const TOKENS = join(import.meta.dirname, '../../../docs/design/tokens.css');
const PAGE: Record<string, string> = { '/': 'page.html', '/page.css': 'page.css', '/page.js': 'page.js' };
const NO_KEY =
  'Open the address that the simulator printed when it started. It holds a key, so that nothing else on this computer can use it.';
const NOTHING_HERE = 'There is nothing here.';
const TYPES: Record<string, string> = {
  html: 'text/html',
  js: 'text/javascript',
  css: 'text/css',
  svg: 'image/svg+xml',
  png: 'image/png',
  jpg: 'image/jpeg',
  webp: 'image/webp',
  woff2: 'font/woff2',
};
const typeOf = (path: string) => `${TYPES[path.split('.').at(-1)!] ?? 'text/plain'}; charset=utf-8`;
const MAX_BODY = 40 * 1024 * 1024;
const rules = JSON.parse(await readFile(join(import.meta.dirname, '../../contract/page-rules.json'), 'utf8')) as {
  headers: Record<string, string>;
  startScript: string;
};

const at = {
  at: z.string().max(10).optional(),
  screen: z.string().max(40).optional(),
  part: z.string().max(100).optional(),
};
const bodies = {
  '/say': z
    .strictObject({
      text: z.string().trim().max(4000),
      ...at,
      about: z.string().max(80).optional(),
      usingApp: z.boolean().optional(),
      photos: z
        .array(z.strictObject({ type: z.enum(['image/jpeg', 'image/png', 'image/webp']), data: z.base64() }))
        .max(5)
        .default([]),
    })
    .refine((b) => b.text || b.photos.length, 'Say something, or add a photo.'),
  '/ready': z.strictObject({ at: z.string().max(10) }),
  '/look': z.strictObject({ at: z.string().max(10), theme: z.string().max(20), color: z.string().max(20) }),
  '/build': z.strictObject({ at: z.string().max(10) }),
  '/stop': z.strictObject({ what: z.enum(['drawing', 'building']) }),
  '/models': z.strictObject({ draft: z.string().max(200).optional(), build: z.string().max(200).optional() }),
  '/note': z.strictObject({ text: z.string().trim().min(1).max(4000), ...at }),
  '/open': z.strictObject({ number: z.int().positive(), data: z.enum(['keep', 'examples', 'empty']) }),
  '/access': z.strictObject({
    number: z.int().positive(),
    answer: z.enum(['allow', 'not_now']),
    operations: z.array(z.string().max(60)).max(20).optional(),
  }),
  '/bridge': z.strictObject({ number: z.int().positive(), text: z.string().max(300_000) }),
};

type Path = keyof typeof bodies;
type Actions = { [P in Path]: (body: z.infer<(typeof bodies)[P]>) => unknown };
/** These only begin something. What comes of it is in the state later. */
const BEGIN: Path[] = ['/say', '/ready', '/build'];

function same(given: string, wanted: string) {
  const [a, b] = [Buffer.from(given), Buffer.from(wanted)];
  return a.length === b.length && timingSafeEqual(a, b);
}

const portOf = (server: Server) => (server.address() as AddressInfo).port;
const stateEvent = (state: State) => `data: ${JSON.stringify(state)}\n\n`;

/** An idea as a draft with one screen. */
const asDraft = (d: Direction | undefined): Pick<Preview, 'name' | 'look' | 'screens' | 'css'> | undefined =>
  d && {
    name: d.name,
    look: d.look,
    ...(d.css ? { css: d.css } : {}),
    screens: [{ id: 'direction', title: d.name, html: d.html }],
  };

/**
 * The web side of the simulator: the page with everything around the apps, and on a second port the finished apps. For
 * the browser that is another site, so an app can't reach the page.
 */
export class Pages {
  private readonly simulation: Simulation;
  private readonly pages: Server;
  private readonly apps: Server;
  private readonly actions: Actions;
  private readonly key = randomBytes(24).toString('base64url');

  constructor(simulation: Simulation) {
    this.simulation = simulation;
    this.pages = this.server((request, response) => this.handle(request, response));
    this.apps = this.server((request, response) => this.handleApp(request, response));
    this.actions = {
      '/say': (body) => simulation.say(body),
      '/ready': ({ at }) => simulation.ready(at),
      '/look': ({ at, theme, color }) => simulation.wear(at, theme, color),
      '/build': ({ at }) => simulation.build(at),
      '/stop': ({ what }) => simulation.stop(what),
      '/models': (body) => simulation.use(body),
      '/note': (body) => simulation.note(body),
      '/open': async ({ number, data }) => {
        await simulation.apps.start(number, data);
        return { url: this.appUrl(number) };
      },
      '/access': ({ number, answer, operations }) => simulation.apps.answer(number, answer, operations),
      '/bridge': ({ number, text }) => ({ reply: simulation.apps.receive(number, text) ?? null }),
    };
  }

  async listen(port: number, appPort: number) {
    for (const [server, wanted] of [
      [this.pages, port],
      [this.apps, appPort],
    ] as const) {
      await new Promise<void>((done, bad) => {
        server.once('error', bad);
        server.listen(wanted, '127.0.0.1', done);
      });
    }
  }

  async close() {
    for (const server of [this.pages, this.apps]) {
      server.closeAllConnections();
      await new Promise((done) => server.close(done));
    }
  }

  get origin() {
    return `http://127.0.0.1:${portOf(this.pages)}`;
  }
  appUrl(number: number) {
    return `http://app-${number}.localhost:${portOf(this.apps)}`;
  }

  /** The address to open. Only this one lets a browser in. */
  get entry() {
    return `${this.origin}/?key=${this.key}`;
  }
  get cookie() {
    return `${this.cookieName}=${this.key}`;
  }
  // Cookies are not kept apart by port, so the name is.
  private get cookieName() {
    return `simulator-${portOf(this.pages)}`;
  }

  private server(work: (request: IncomingMessage, response: ServerResponse) => Promise<void>): Server {
    return createServer((request, response) => {
      work(request, response).catch((error: unknown) => {
        if (!(error instanceof Refused)) this.simulation.failed(error);
        if (response.headersSent) return void response.destroy();
        response.writeHead(error instanceof Refused ? error.status : 500, { 'Content-Type': 'application/json' });
        response.end(JSON.stringify({ problem: error instanceof Refused ? error.message : 'Something went wrong.' }));
      });
    });
  }

  private async handle(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const url = new URL(request.url ?? '/', this.origin);
    // Another site can reach this port too. Its requests name another host, or come from another origin.
    if (request.headers.host !== new URL(this.origin).host) throw new Refused(403, 'Not from here.');
    // Any program on this computer can reach this port, and what is said here is paid for. So nothing is shown or
    // done without the key of the address that was printed. It becomes a cookie, and leaves the address bar.
    if (request.method === 'GET' && url.pathname === '/' && url.searchParams.has('key')) {
      if (!same(url.searchParams.get('key')!, this.key)) throw new Refused(403, NO_KEY);
      response.writeHead(303, {
        Location: '/',
        'Set-Cookie': `${this.cookie}; HttpOnly; SameSite=Strict; Path=/`,
        'Cache-Control': 'no-store',
        'Referrer-Policy': 'no-referrer',
      });
      return void response.end();
    }
    if (!(request.headers.cookie ?? '').split(/; */).some((part) => same(part, this.cookie)))
      throw new Refused(403, NO_KEY);
    if (request.method === 'POST') return this.act(request, response, url.pathname);
    if (request.method !== 'GET') throw new Refused(405, "That can't be done.");
    if (url.pathname === '/events') return this.follow(response);
    return this.show(response, url.pathname);
  }

  private async act(request: IncomingMessage, response: ServerResponse, path: string) {
    if (request.headers.origin !== this.origin || !request.headers['content-type']?.startsWith('application/json'))
      throw new Refused(403, 'Not from here.');
    if (!Object.hasOwn(bodies, path)) throw new Refused(404, NOTHING_HERE);
    const body = bodies[path as Path].safeParse(await readJson(request));
    if (!body.success) throw new Refused(400, z.prettifyError(body.error));
    const result = await (this.actions[path as Path] as (body: unknown) => unknown)(body.data);
    send(response, JSON.stringify(result ?? {}), 'application/json', {
      status: BEGIN.includes(path as Path) ? 202 : 200,
    });
  }

  /** Sends the state now, and again each time it changes. */
  private follow(response: ServerResponse) {
    const { listeners, state } = this.simulation;
    response.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' });
    response.write(stateEvent(state));
    const listener: Listener = {
      state: (now) => void response.write(stateEvent(now)),
      push: (number, text) => void response.write(`event: push\ndata: ${JSON.stringify({ number, text })}\n\n`),
    };
    listeners.add(listener);
    response.on('close', () => listeners.delete(listener));
  }

  private async show(response: ServerResponse, path: string) {
    const page = PAGE[path];
    if (page) {
      return send(response, await readFile(join(import.meta.dirname, page)), typeOf(page), {
        policy:
          `default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data: blob:; connect-src 'self'; ` +
          `frame-src 'self' http://*.localhost:${portOf(this.apps)}; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
      });
    }
    if (path === '/tokens.css') return send(response, await readFile(TOKENS), 'text/css');
    if (path === '/instrument-sans.woff2')
      return send(response, await readFile(join(KIT_FOLDER, 'instrument-sans.woff2')), 'font/woff2');
    if (path === '/state') return send(response, JSON.stringify(this.simulation.state), 'application/json');
    const photo = /^\/photo\/(\d+-\d\.jpg)$/.exec(path)?.[1];
    if (photo) {
      const bytes = await this.simulation.photo(photo);
      if (!bytes) throw new Refused(404, NOTHING_HERE);
      return send(response, bytes, 'image/jpeg');
    }
    const id = /^\/draft\/(v\d+)$/.exec(path)?.[1],
      [, line, which] = /^\/direction\/(\d+|now)\/(\d)$/.exec(path) ?? [];
    const draft = id
      ? this.simulation.draft(id)
      : asDraft(line ? this.simulation.direction(line === 'now' ? line : Number(line), Number(which)) : undefined);
    if (!draft) throw new Refused(404, NOTHING_HERE);
    return send(response, await tappable(draft), 'text/html; charset=utf-8', { policy: 'sandbox allow-scripts' });
  }

  /** Serves the finished apps under the phone's own page rules, each version as a site of its own. */
  private async handleApp(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const { origin } = this;
    const number = Number(/^app-(\d+)\.localhost:\d+$/.exec(request.headers.host ?? '')?.[1]);
    const path = new URL(request.url ?? '/', 'http://app').pathname.slice(1) || 'index.html';
    const web = request.method === 'GET' ? await this.simulation.web(number) : undefined;
    const bytes = web && (path === 'simulator-bridge.js' ? Buffer.from(bridgeScript(origin)) : web.get(path));
    if (!bytes) throw new Refused(404, NOTHING_HERE);
    response.writeHead(200, {
      ...rules.headers,
      'Content-Security-Policy': `${rules.headers['Content-Security-Policy']}; frame-ancestors ${origin}`,
      'Content-Type': typeOf(path),
    });
    response.end(
      path === 'index.html'
        ? bytes.toString().replace('<head>', '<head><script src="simulator-bridge.js"></script>')
        : bytes,
    );
  }
}

/** It stands in for the phone's bridge, and passes everything on to the page around the app. */
const bridgeScript = (origin: string) =>
  `(()=>{const page=${JSON.stringify(origin)},outside=parent;window.miniappHost={onmessage:null,postMessage(text){outside.postMessage({bridge:String(text)},page)}};` +
  `addEventListener('message',(e)=>{if(e.source===outside&&e.origin===page&&typeof e.data?.bridge==='string')window.miniappHost.onmessage?.({data:e.data.bridge})})})();${rules.startScript}`;

function send(
  response: ServerResponse,
  body: string | Buffer,
  type: string,
  { status = 200, policy }: { status?: number; policy?: string } = {},
) {
  response.writeHead(status, {
    'Content-Type': type,
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    ...(policy ? { 'Content-Security-Policy': policy } : {}),
  });
  response.end(body);
}

async function readJson(request: IncomingMessage): Promise<unknown> {
  const parts: Buffer[] = [];
  let size = 0;
  for await (const part of request as AsyncIterable<Buffer>) {
    if ((size += part.length) > MAX_BODY) throw new Refused(413, 'That is too large.');
    parts.push(part);
  }
  try {
    return JSON.parse(Buffer.concat(parts).toString());
  } catch {
    throw new Refused(400, 'That is not readable.');
  }
}
