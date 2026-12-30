import { refusal, Unchecked, UNCHECKED, type Guard } from '../safety/guard.ts';
import type { StudioEvent } from '../service/contract.ts';
import { wordsParts } from '../safety/material.ts';
import { randomBytes, timingSafeEqual } from 'node:crypto';
import { appendFile, mkdir, readFile, writeFile } from 'node:fs/promises';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent } from '../agent/types.ts';
import type { Ai, Choice } from '../ai/ai.ts';
import { BadPhoto, cleanPhotos, KIT_FOLDER } from '../browser/pictures.ts';
import { FakeGateway, type Session } from '../gateway/fake.ts';
import { TODAY } from '../check/checker.ts';
import { replaceFile } from '../system/files.ts';
import type { Question as Asking } from '../app/catalog.ts';
import { instructions } from '../app/kit.ts';
import type { AppDescription } from '../app/manifest.ts';
import { MockupChat, type Offering, type Preview } from '../mockup/chat.ts';
import { COLORS, designerRules, isLook, THEMES, type ColorName, type Look, type ThemeName } from '../mockup/looks.ts';
import type { App, Approved, Direction } from '../mockup/mockup.ts';
import { ABOUT, type Brief, type Question } from '../mockup/shapes.ts';
import { tappable } from '../mockup/tap.ts';
import { runBuilder } from '../build/run.ts';
import { moveDays } from '../app/samples.ts';
import { requestText } from '../build/request.ts';
import { collect } from '../app/source.ts';
import { newAppId, Versions } from '../deliver/versions.ts';

/** One line of the conversation, as the person sees it. */
export interface Entry {
  who: 'you' | 'ai' | 'build';
  text: string;
  /** What the designer wants to know, offers, or is ready to have built. */
  ask?: Question;
  directions?: Direction[];
  /** Short things to say next. */
  ideas?: string[];
  ready?: { version: string; changes?: string[] };
  /** Drafts that this answer made. */
  versions?: string[];
  /** The finished app this build made. */
  built?: number;
  about?: string;
  photos?: number;
  /** Names of the same photos, once they can be seen. */
  pictures?: string[];
  problem?: boolean;
  /** Turned away by the safety check. */
  declined?: true;
  steps?: string[];
  /** Until something could be seen, and until it was done. */
  firstSeconds?: number;
  seconds?: number;
  usd?: number;
  model?: string;
}

export interface State {
  models: Choice[];
  draftModel: string;
  buildModel: string;
  themes: { id: ThemeName; name: string; feels: string; color: ColorName }[];
  colors: ColorName[];
  /** What the designer knows, and what is still open. */
  brief: { about: string; text?: string; guess?: boolean }[];
  /** When the round or build that is running began. */
  drawing?: number;
  building?: number;
  versions: { id: string; name: string; description: string; from?: string; look: Look; app?: App; screens: { id: string; title: string }[] }[];
  /** Still being written. `n` goes up each time more of it can be seen. */
  early: { id: string; name: string; say: string; n: number }[];
  offering?: Offering;
  /** What the designer already said in this round. */
  saying?: string;
  current?: string;
  built: { number: number; name: string }[];
  /** What the platform asks the person for one of the finished apps. The app itself draws none of it. */
  asking?: Asking & { number: number };
  log: Entry[];
  usd: number;
}

export interface SimulatorOptions {
  ai: Ai;
  /** Makes the real app. */
  agent: CodingAgent;
  /** Holds the whole conversation, the finished apps and the notes. Continues what is there. */
  folder: string;
  draftModel: string;
  buildModel: string;
  /** US dollars for all drafts of one app. A build has its own limit. */
  limitUsd?: number;
  port?: number;
  appPort?: number;
  log?: (message: string) => void;
  /** The same safety check as in the product. */
  guard: Guard | null;
}

/** Turned away by the safety check, in the words the person reads. */
class Declined extends Error {}

const TEMPLATE = join(import.meta.dirname, '../../template');
const TOKENS = join(import.meta.dirname, '../../../docs/design/tokens.css');
const TYPES: Record<string, string> = { html: 'text/html', js: 'text/javascript', css: 'text/css', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', webp: 'image/webp', woff2: 'font/woff2' };
const typeOf = (path: string) => `${TYPES[path.split('.').at(-1)!] ?? 'text/plain'}; charset=utf-8`;
const MAX_BODY = 40 * 1024 * 1024;
const rules = JSON.parse(await readFile(join(import.meta.dirname, '../../contract/page-rules.json'), 'utf8')) as { headers: Record<string, string>; startScript: string };

const at = { at: z.string().max(10).optional(), screen: z.string().max(40).optional(), part: z.string().max(100).optional() };
const bodies = {
  '/say': z.strictObject({
    text: z.string().trim().max(4000), ...at, about: z.string().max(80).optional(), usingApp: z.boolean().optional(),
    photos: z.array(z.strictObject({ type: z.enum(['image/jpeg', 'image/png', 'image/webp']), data: z.base64() })).max(5).default([]),
  }).refine((b) => b.text || b.photos.length, 'Say something, or add a photo.'),
  '/ready': z.strictObject({ at: z.string().max(10) }),
  '/look': z.strictObject({ at: z.string().max(10), theme: z.string().max(20), color: z.string().max(20) }),
  '/build': z.strictObject({ at: z.string().max(10) }),
  '/stop': z.strictObject({ what: z.enum(['drawing', 'building']) }),
  '/models': z.strictObject({ draft: z.string().max(200).optional(), build: z.string().max(200).optional() }),
  '/note': z.strictObject({ text: z.string().trim().min(1).max(4000), ...at }),
  '/open': z.strictObject({ number: z.int().positive(), data: z.enum(['keep', 'examples', 'empty']) }),
  '/access': z.strictObject({ number: z.int().positive(), answer: z.enum(['allow', 'not_now']), operations: z.array(z.string().max(60)).max(20).optional() }),
  '/bridge': z.strictObject({ number: z.int().positive(), text: z.string().max(300_000) }),
};

const READY = 'I like it. Is everything good to go?';

class Refused extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

const small = (d: Direction | undefined): Pick<Preview, 'name' | 'look' | 'screens' | 'css'> | undefined =>
  d && { name: d.name, look: d.look, ...(d.css ? { css: d.css } : {}), screens: [{ id: 'direction', title: d.name, html: d.html }] };

/**
 * A page for this computer's browser, to try out the whole experience before the phone app has it: chat, drafts, looks,
 * the real build and the app itself. It is a tool for making the product and no part of it.
 *
 * A finished app is served from a second port, so for the browser it is another site and can't reach this one.
 */
export async function startSimulator(options: SimulatorOptions) {
  const { ai, folder, agent } = options;
  let { draftModel, buildModel } = options;
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const file = (name: string) => join(folder, name);
  const read = (name: string) => readFile(file(name), 'utf8').catch(() => undefined);
  const saved = await read('conversation.json');
  const old = JSON.parse(await read('simulator.json') ?? '{}') as { log?: Entry[]; app?: string; buildUsd?: number };
  const chat = new MockupChat({ ai, model: draftModel, limitUsd: options.limitUsd ?? 5, ...(saved ? { saved } : {}), instructions: await designerRules() });
  if (saved) chat.use(draftModel);
  const log = old.log ?? [];
  const app = old.app ?? newAppId();
  const versions = new Versions(file('apps'));
  const built = await Promise.all((await versions.numbers(app)).map(async (number) => ({ number, name: (await versions.read(app, number)).manifest.name })));
  let buildUsd = old.buildUsd ?? 0;

  let drawing: { since: number; stop: AbortController } | undefined;
  /** The latest round, until what came of it is saved. */
  let talking: Promise<void> | undefined;
  let building: { since: number; stop: AbortController; done: Promise<void> } | undefined;
  const early = new Map<string, Preview & { n: number }>();
  let offering: Offering | undefined;
  let saying: string | undefined;
  const open = new Map<number, { gateway: FakeGateway; session?: Session }>();
  const listeners = new Set<ServerResponse>();

  const state = (): State => ({
    models: ai.choices(), draftModel, buildModel,
    themes: (Object.keys(THEMES) as ThemeName[]).map((id) => ({ id, name: THEMES[id].name, feels: THEMES[id].feels, color: THEMES[id].color })),
    colors: Object.keys(COLORS) as ColorName[],
    brief: Object.entries(ABOUT).map(([about, name]) => ({ about: name, ...(chat.brief as Record<string, Brief['for']>)[about] })),
    ...(drawing ? { drawing: drawing.since } : {}), ...(building ? { building: building.since } : {}),
    versions: chat.versions.map(({ id, name, description, from, look, app, screens }) => ({ id, name, description, look, ...(from ? { from } : {}), app, screens: screens.map((s) => ({ id: s.id, title: s.title })) })),
    early: [...early.values()].map(({ id, name, say, n }) => ({ id, name, say, n })), ...(offering ? { offering } : {}), ...(saying ? { saying } : {}),
    ...(chat.current ? { current: chat.current.id } : {}),
    ...asking(), built, log, usd: chat.spentUsd + buildUsd,
  });
  const asking = () => {
    const [number, one] = [...open].findLast(([, { gateway }]) => gateway.outside.question) ?? [];
    return number && one ? { asking: { number, ...one.gateway.outside.question! } } : {};
  };
  const tell = () => {
    const text = `data: ${JSON.stringify(state())}\n\n`;
    for (const listener of listeners) listener.write(text);
  };
  // One at a time, because a drawing, a build and a new look can end together. The conversation was paid for.
  let keeping: Promise<void> = Promise.resolve();
  const keep = () => keeping = keeping.catch(() => {}).then(async () => {
    if (!drawing) await replaceFile(file('conversation.json'), chat.save(), { mode: 0o600 });
    await replaceFile(file('simulator.json'), JSON.stringify({ log, app, buildUsd }, null, 1), { mode: 0o600 });
  });
  const failed = (error: unknown) => options.log?.(error instanceof Error ? error.stack ?? error.message : String(error));

  /** Tells the chat what the person has in front of them. */
  function face(id: string | undefined) {
    if (!id) return;
    if (!chat.versions.some((v) => v.id === id)) throw new Refused(400, `There is no draft ${id}.`);
    chat.look(id);
  }

  async function say({ text, at, screen, part, about, usingApp, photos }: z.infer<typeof bodies['/say']>, wantsBuild = false) {
    if (drawing) throw new Refused(409, 'Wait for the current drawing, or stop it.');
    face(at);
    const on = chat.current?.screens.find((s) => s.id === screen);
    const stop = new AbortController(), since = Date.now();
    drawing = { since, stop };
    const mine: Entry = { who: 'you', text, ...(about ? { about } : {}), ...(photos.length ? { photos: photos.length } : {}) };
    // The conversation as Studio keeps it, so that the check judges the same thing here.
    const before = log.map((e, id): StudioEvent => ({ id, at: '', step: 'designing', ...(e.declined ? { type: 'stopped', reason: 'declined', text: e.text, stillWorks: null } : { type: 'said', from: e.who === 'you' ? 'person' : 'agent', text: e.text }) }));
    log.push(mine);
    tell();
    const seconds = () => Math.round((Date.now() - since) / 100) / 10;
    let first: number | undefined;
    let entry: Entry;
    try {
      const clean = photos.length ? await cleanPhotos(photos.map((p) => ({ type: p.type, bytes: Buffer.from(p.data, 'base64') })), stop.signal) : [];
      if (clean.length) {
        await mkdir(file('photos'), { recursive: true, mode: 0o700 });
        mine.pictures = await Promise.all(clean.map(async (p, i) => {
          const name = `${since}-${i}.jpg`;
          await writeFile(file(`photos/${name}`), p.jpeg, { mode: 0o600 });
          return name;
        }));
        tell();
      }
      if (options.guard && !wantsBuild) {
        const { verdict, costUsd } = await options.guard.look('words', wordsParts(before, text, clean.map((p) => p.jpeg)), stop.signal);
        buildUsd += costUsd;
        const no = refusal(verdict);
        if (no) throw new Declined(no);
      }
      const round = await chat.say({ text: text || (clean.length > 1 ? 'Look at these photos.' : 'Look at this photo.'), ready: wantsBuild, photos: clean.map((p) => p.jpeg), ...(on ? { on: { screen: on.id, ...(part ? { part } : {}) } } : {}), ...(usingApp && built.length ? { usingApp } : {}) }, {
        signal: stop.signal,
        onSay: (words) => { saying = words; tell(); },
        onOffer: (now) => {
          first ??= seconds();
          offering = now;
          tell();
        },
        onShow: (preview) => {
          first ??= seconds();
          early.set(preview.id, { ...preview, n: (early.get(preview.id)?.n ?? 0) + 1 });
          tell();
        },
      });
      entry = {
        who: 'ai', text: round.text, model: draftModel, usd: round.costUsd, seconds: seconds(), ...(first !== undefined ? { firstSeconds: first } : {}),
        ...(round.versions.length ? { versions: round.versions.map((v) => v.id) } : {}), ...(round.ask ? { ask: round.ask } : {}), ...(round.directions ? { directions: round.directions } : {}), ...(round.ideas ? { ideas: round.ideas } : {}),
        ...(round.outcome === 'ready' ? { ready: { version: chat.current!.id, ...(round.changes ? { changes: round.changes } : {}) } } : {}),
        ...(['limit', 'stopped', 'failed'].includes(round.outcome) ? { problem: true } : {}),
      };
      // The designer checks first, but the person can always build, even when the designer can't be reached.
      if (wantsBuild && ['limit', 'failed'].includes(round.outcome)) entry.ready = { version: chat.current!.id };
    } catch (error) {
      const told = error instanceof BadPhoto || error instanceof Declined ? error.message : error instanceof Unchecked ? UNCHECKED : stop.signal.aborted ? 'Stopped. Nothing was changed.' : undefined;
      if (error instanceof Unchecked) buildUsd += error.costUsd;
      if (!told) failed(error);
      entry = { who: 'ai', text: told ? told : 'Something went wrong. Nothing was changed.', problem: true, ...(error instanceof Declined ? { declined: true as const } : {}) };
    }
    log.push(entry);
    drawing = undefined;
    offering = saying = undefined;
    early.clear();
    tell();
    await keep();
  }

  async function build(said: string[], approved: Approved, from: string, entry: Entry) {
    const stop = new AbortController(), since = Date.now();
    entry.steps = [];
    log.push(entry);
    const last = built.at(-1)?.number;
    const run = async () => {
      const latest = last ? await versions.read(app, last) : undefined;
      const report = await runBuilder({
        request: requestText({ said: said.map((text) => ({ text, photos: [] })), plan: approved.plan, layout: approved.layout }, !!latest),
        plan: approved.plan,
        agent, model: buildModel, instructions: await instructions('AGENT.md'),
        start: new Map([...latest?.source ?? (await collect(TEMPLATE)).source, ['src/design.css', Buffer.from(approved.design)]]), checker: await versions.checker(app), guard: options.guard, hasEarlier: !!latest,
        signal: stop.signal, keepIn: file(`builds/${new Date(since).toISOString().replaceAll(':', '-')}`),
        onProgress: (text) => { if (entry.steps!.at(-1) !== text) { entry.steps!.push(text); tell(); } },
        accept: async (checked) => {
          const version = await versions.add(checked);
          entry.built = version.number;
          built.push({ number: version.number, name: version.manifest.name });
          chat.delivered(version.number, from);
        },
      });
      Object.assign(entry, { text: report.message, seconds: report.seconds, usd: report.estimatedCostUsd, model: buildModel, ...(report.outcome === 'ready' ? {} : { problem: true }) });
      buildUsd += report.estimatedCostUsd;
    };
    building = {
      since, stop,
      done: run().catch((error: unknown) => {
        failed(error);
        Object.assign(entry, { text: 'Something went wrong while making the app.', problem: true });
      }).then(async () => {
        building = undefined;
        tell();
        await keep();
      }).catch(failed),
    };
    tell();
  }

  const actions: { [P in keyof typeof bodies]: (body: z.infer<(typeof bodies)[P]>) => unknown } = {
    '/say': (body) => {
      talking = say(body).catch(failed);
      // What `say` refuses, it refuses before its first wait.
    },
    '/ready': ({ at }) => { talking = say({ text: READY, at, photos: [] }, true).catch(failed); },
    '/look': async ({ at, theme, color }) => {
      if (drawing) throw new Refused(409, 'Wait for the current drawing, or stop it.');
      if (!chat.versions.some((v) => v.id === at) || !isLook({ theme, color })) throw new Refused(400, 'There is no such look or draft.');
      chat.wear(at, { theme, color });
      tell();
      await keep();
    },
    '/build': async ({ at }) => {
      if (building) throw new Refused(409, 'Wait for the current build, or stop it.');
      if (drawing) throw new Refused(409, 'Wait for the current drawing, or stop it.');
      face(at);
      const changes = built.length ? log.findLast((e) => e.ready?.version === at)?.ready?.changes ?? [] : [];
      const said = [...chat.said, ...(changes.length ? [`Agreed: this will be different in the app. ${changes.join(' ')}`] : [])];
      const approved = await chat.submit(), { name } = chat.current!;
      // A second press can arrive during that wait, and each build costs money.
      if (building) throw new Refused(409, 'Wait for the current build, or stop it.');
      void build(said, approved, at, { who: 'build', text: built.length ? `Changing the app to ${at}, “${name}”` : `Building ${at}, “${name}”` });
    },
    '/stop': ({ what }) => (what === 'drawing' ? drawing : building)?.stop.abort(),
    '/models': ({ draft, build }) => {
      for (const id of [draft, build]) if (id) ai.model(id);
      if (draft) { if (drawing) throw new Refused(409, 'Wait for the current drawing.'); chat.use(draft); draftModel = draft; }
      if (build) buildModel = build;
      tell();
    },
    '/note': ({ text, at, screen, part }) => appendFile(file('notes.md'), `## ${new Date().toLocaleString('en-GB')}: ${at ?? 'nothing drawn yet'}${screen ? `, screen ${screen}` : ''}${part ? `, part ${part}` : ''}\n\n${text}\n\n`, { mode: 0o600 }),
    '/open': async ({ number, data }) => {
      const before = open.get(number) ?? open.get(number - 1);
      if (data !== 'keep' || !open.has(number)) {
        const version = await versions.read(app, number).catch(() => { throw new Refused(400, 'There is no such app.'); });
        // Blocks answer with made-up data here too. Only the clock and the person's answers are real.
        const gateway = new FakeGateway(version.manifest);
        gateway.outside.onQuestion = tell;
        const { examples } = JSON.parse(version.source.get('app.json')!.toString()) as AppDescription;
        // A new version opens with what was saved in the one before, as on the phone.
        if (data === 'keep' && before) for (const r of before.gateway.all().reverse()) gateway.seed(r.type, [r.data], () => r.createdAt);
        // Examples are written around the day our checks pretend it is, so they move to the real one.
        else if (data !== 'empty') for (const [type, items] of Object.entries(moveDays(examples, (Date.parse(new Date().toLocaleDateString('sv')) - Date.parse(TODAY)) / 86_400_000))) gateway.seed(type, items, (i) => Date.now() - (items.length - i) * 60_000);
        open.set(number, { gateway });
      }
      const opened = open.get(number)!;
      if (opened.session) {
        opened.session.reload();
        opened.session.closed = true;
      }
      opened.session = opened.gateway.openScreen();
      opened.session.push = (text) => { for (const listener of listeners) listener.write(`event: push\ndata: ${JSON.stringify({ number, text })}\n\n`); };
      return { url: appUrl(number) };
    },
    '/access': ({ number, answer, operations }) => {
      const outside = open.get(number)?.gateway.outside;
      if (!outside?.question) throw new Refused(400, 'Nothing is asked here any more.');
      outside.person(answer, operations);
      return {};
    },
    '/bridge': ({ number, text }) => ({ reply: open.get(number)?.session?.receive(text) ?? null }),
  };

  const key = randomBytes(24).toString('base64url');
  const same = (given: string, wanted: string) => given.length === wanted.length && timingSafeEqual(Buffer.from(given), Buffer.from(wanted));
  // Cookies are not kept apart by port, so the name is.
  const cookie = () => `simulator-${port(pages)}`;
  const NO_KEY = 'Open the address that the simulator printed when it started. It holds a key, so that nothing else on this computer can use it.';
  const PAGE = { '/': 'page.html', '/page.css': 'page.css', '/page.js': 'page.js' } as Record<string, string>;
  async function handle(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const url = new URL(request.url ?? '/', origin());
    // Another site can reach this port too. Its requests name another host, or come from another origin.
    if (request.headers.host !== new URL(origin()).host) throw new Refused(403, 'Not from here.');
    // Any program on this computer can reach this port, and what is said here is paid for. So nothing is shown or
    // done without the key of the address that was printed. It becomes a cookie, and leaves the address bar.
    if (request.method === 'GET' && url.pathname === '/' && url.searchParams.has('key')) {
      if (!same(url.searchParams.get('key')!, key)) throw new Refused(403, NO_KEY);
      response.writeHead(303, { Location: '/', 'Set-Cookie': `${cookie()}=${key}; HttpOnly; SameSite=Strict; Path=/`, 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer' });
      return void response.end();
    }
    if (!(request.headers.cookie ?? '').split(/; */).some((part) => part.startsWith(`${cookie()}=`) && same(part.slice(cookie().length + 1), key))) throw new Refused(403, NO_KEY);
    const send = (status: number, body: string | Buffer, type: string, headers: Record<string, string> = {}) => {
      response.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', ...headers });
      response.end(body);
    };
    if (request.method === 'POST') {
      if (request.headers.origin !== origin() || !request.headers['content-type']?.startsWith('application/json')) throw new Refused(403, 'Not from here.');
      if (!Object.hasOwn(bodies, url.pathname)) throw new Refused(404, 'There is nothing here.');
      const path = url.pathname as keyof typeof bodies;
      const parts: Buffer[] = [];
      let size = 0;
      for await (const part of request as AsyncIterable<Buffer>) {
        if ((size += part.length) > MAX_BODY) throw new Refused(413, 'That is too large.');
        parts.push(part);
      }
      let given: unknown;
      try { given = JSON.parse(Buffer.concat(parts).toString()); } catch { throw new Refused(400, 'That is not readable.'); }
      const body = bodies[path].safeParse(given);
      if (!body.success) throw new Refused(400, z.prettifyError(body.error));
      if (path === '/say' || path === '/ready') {
        if (drawing) throw new Refused(409, 'Wait for the current drawing, or stop it.');
        face((body.data as { at?: string }).at);
      }
      const result = await (actions[path] as (body: unknown) => unknown)(body.data);
      return send(['/say', '/ready', '/build'].includes(path) ? 202 : 200, JSON.stringify(result ?? {}), 'application/json');
    }
    if (request.method !== 'GET') throw new Refused(405, 'That can\'t be done.');
    if (PAGE[url.pathname]) {
      return send(200, await readFile(join(import.meta.dirname, PAGE[url.pathname]!)), typeOf(PAGE[url.pathname]!), {
        'Content-Security-Policy': `default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data: blob:; connect-src 'self'; frame-src 'self' http://*.localhost:${port(apps)}; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
      });
    }
    if (url.pathname === '/tokens.css') return send(200, await readFile(TOKENS), 'text/css');
    if (url.pathname === '/instrument-sans.woff2') return send(200, await readFile(join(KIT_FOLDER, 'instrument-sans.woff2')), 'font/woff2');
    if (url.pathname === '/state') return send(200, JSON.stringify(state()), 'application/json');
    if (url.pathname === '/events') {
      response.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' });
      response.write(`data: ${JSON.stringify(state())}\n\n`);
      listeners.add(response);
      response.on('close', () => listeners.delete(response));
      return;
    }
    const id = /^\/draft\/(v\d+)$/.exec(url.pathname)?.[1];
    const photo = /^\/photo\/(\d+-\d\.jpg)$/.exec(url.pathname)?.[1];
    if (photo) {
      const bytes = await readFile(file(`photos/${photo}`)).catch(() => undefined);
      if (!bytes) throw new Refused(404, 'There is nothing here.');
      return send(200, bytes, 'image/jpeg');
    }
    const [, line, which] = /^\/direction\/(\d+|now)\/(\d)$/.exec(url.pathname) ?? [];
    const draft = id ? early.get(id) ?? chat.versions.find((v) => v.id === id) : small((line === 'now' ? offering?.directions : log[Number(line)]?.directions)?.[Number(which)]);
    if (!draft) throw new Refused(404, 'There is nothing here.');
    return send(200, await tappable(draft), 'text/html; charset=utf-8', { 'Content-Security-Policy': 'sandbox allow-scripts' });
  }

  /** Serves the finished apps under the phone's own page rules, each version as a site of its own. */
  async function handleApp(request: IncomingMessage, response: ServerResponse): Promise<void> {
    const number = Number(/^app-(\d+)\.localhost:\d+$/.exec(request.headers.host ?? '')?.[1]);
    const path = new URL(request.url ?? '/', 'http://app').pathname.slice(1) || 'index.html';
    if (!built.some((b) => b.number === number) || request.method !== 'GET') throw new Refused(404, 'There is nothing here.');
    const headers = { ...rules.headers, 'Content-Security-Policy': `${rules.headers['Content-Security-Policy']}; frame-ancestors ${origin()}` };
    // It stands in for the phone's bridge, and passes everything on to the page around the app.
    const bridge = `(()=>{const page=${JSON.stringify(origin())},outside=parent;window.miniappHost={onmessage:null,postMessage(text){outside.postMessage({bridge:String(text)},page)}};`
      + `addEventListener('message',(e)=>{if(e.source===outside&&e.origin===page&&typeof e.data?.bridge==='string')window.miniappHost.onmessage?.({data:e.data.bridge})})})();${rules.startScript}`;
    const bytes = path === 'simulator-bridge.js' ? Buffer.from(bridge) : (await versions.web(await versions.read(app, number))).get(path);
    if (!bytes) throw new Refused(404, 'There is nothing here.');
    response.writeHead(200, { ...headers, 'Content-Type': typeOf(path) });
    response.end(path === 'index.html' ? bytes.toString().replace('<head>', '<head><script src="simulator-bridge.js"></script>') : bytes);
  }

  const serve = (work: typeof handle) => createServer((request, response) => {
    work(request, response).catch((error: unknown) => {
      if (!(error instanceof Refused)) failed(error);
      if (response.headersSent) return void response.destroy();
      response.writeHead(error instanceof Refused ? error.status : 500, { 'Content-Type': 'application/json' });
      response.end(JSON.stringify({ problem: error instanceof Refused ? error.message : 'Something went wrong.' }));
    });
  });
  const pages: Server = serve(handle), apps: Server = serve(handleApp);
  const port = (server: Server) => (server.address() as AddressInfo).port;
  const listen = (server: Server, wanted: number) => new Promise<void>((done, bad) => { server.once('error', bad); server.listen(wanted, '127.0.0.1', done); });
  await listen(pages, options.port ?? 8790);
  await listen(apps, options.appPort ?? 8791);
  const origin = () => `http://127.0.0.1:${port(pages)}`;
  const appUrl = (number: number) => `http://app-${number}.localhost:${port(apps)}`;

  return {
    url: origin(), appUrl,
    /** The address to open. Only this one lets a browser in. */
    entry: `${origin()}/?key=${key}`,
    /** For code on this computer that asks without a browser, such as a test. */
    cookie: `${cookie()}=${key}`,
    async close() {
      drawing?.stop.abort();
      building?.stop.abort();
      // What is still being saved was paid for, and the program ends right after this.
      await Promise.all([talking, building?.done]);
      await keeping.catch(() => {});
      for (const server of [pages, apps]) {
        server.closeAllConnections();
        await new Promise((done) => server.close(done));
      }
    },
  };
}
