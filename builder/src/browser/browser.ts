import { readFileSync } from 'node:fs';
import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { chromium, type Browser, type BrowserServer, type Page } from 'playwright';
import type { Web } from '../app/bundle.ts';
import type { Session } from '../gateway/fake.ts';
import { Inspector } from './layout.ts';

const rules = JSON.parse(readFileSync(join(import.meta.dirname, '../../contract/page-rules.json'), 'utf8')) as {
  headers: Record<string, string>;
  startScript: string;
};
const TYPES: Record<string, string> = {
  html: 'text/html',
  js: 'text/javascript',
  css: 'text/css',
  svg: 'image/svg+xml',
  png: 'image/png',
  jpg: 'image/jpeg',
  webp: 'image/webp',
  woff2: 'font/woff2',
  md: 'text/plain',
};
const MAX_MESSAGES = 5000;
const START_MS = 10_000;

export interface Look {
  /** Local time in `zone`, such as 2026-07-15T23:30:00. */
  now: string;
  zone: string;
  width?: number;
  /** Only a widget's box has a height of its own. */
  height?: number;
  /** Device pixels for each CSS pixel, for a sharper picture. The page is laid out the same. */
  scale?: number;
  dark?: boolean;
  /** The phone's "remove animations" setting. */
  calm?: boolean;
}

// Runs before the platform's own start script, as the real bridge is there first too. The app gets no other
// way to send. This keeps an app to what works on the phone. It is not a security boundary: Chrome's sandbox,
// the closed network and the empty profile are what hold a hostile app.
const BRIDGE = `(() => {
  const send = window.__miniappSend;
  delete window.__miniappSend;
  window.miniappHost = { onmessage: null, postMessage(text) { send(String(text)); } };
})();`;

/** Google Chrome, with its own sandbox on, no network and an empty profile. */
export class AppBrowser {
  private readonly server: BrowserServer;
  private readonly browser: Browser;
  private readonly home: string;
  private hosts = 0;

  private constructor(server: BrowserServer, browser: Browser, home: string) {
    this.server = server;
    this.browser = browser;
    this.home = home;
  }

  /**
   * Tries again when Chrome fails to start. On a Mac, Chrome runs from a temporary copy of itself, and a start
   * can crash when another Chrome closes and removes its copy at that moment.
   */
  static async launch(): Promise<AppBrowser> {
    const home = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-browser-'));
    for (let tries = 1; ; tries++) {
      try {
        return await AppBrowser.start(home);
      } catch (error) {
        if (tries === 3) {
          await rm(home, { recursive: true, force: true, maxRetries: 5 });
          throw error;
        }
        await pause(500);
      }
    }
  }

  private static async start(home: string): Promise<AppBrowser> {
    const server = await chromium.launchServer({
      ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' }),
      headless: true,
      // Playwright turns this off unless asked.
      chromiumSandbox: true,
      // Otherwise Playwright ends the whole builder on a signal, before it can clean up and write its report.
      handleSIGINT: false,
      handleSIGTERM: false,
      handleSIGHUP: false,
      // The builder's environment may hold keys.
      env: { PATH: '/usr/bin:/bin', HOME: home, TMPDIR: home },
      // As on the phone, everything that gets past the page rules meets a closed port.
      proxy: { server: 'http://127.0.0.1:9', bypass: '<-loopback>' },
      args: ['--force-webrtc-ip-handling-policy=disable_non_proxied_udp'],
    });
    try {
      return new AppBrowser(server, await chromium.connect(server.wsEndpoint()), home);
    } catch (error) {
      // Nothing else knows this Chrome. It would run on beside the one that the next try starts.
      await server.kill().catch(() => {});
      throw error;
    }
  }

  get pid() {
    return this.server.process().pid;
  }

  /** Runs `work` once the browser has closed or crashed. */
  onGone(work: () => void) {
    this.browser.once('disconnected', work);
  }

  /** Runs our own code in an empty page, away from anything an app or a model wrote. */
  async inEmptyPage<T>(code: string): Promise<T> {
    const context = await this.browser.newContext({ serviceWorkers: 'block', acceptDownloads: false });
    try {
      return await within(5000, (await context.newPage()).evaluate<T>(code));
    } finally {
      await context.close();
    }
  }

  /** `entry` is the page that is opened: the app's, or its widget's with the size, as `widget.html?size=wide`. */
  async open(web: Web, session: Session, look: Look, entry = 'index.html'): Promise<AppPage> {
    let app: AppPage | undefined;
    try {
      return (app = await this.connect(web, session, look, entry));
    } finally {
      // The browser was closed meanwhile, so nobody will ever answer.
      if (!app) session.gone();
    }
  }

  private async connect(web: Web, session: Session, look: Look, entry: string): Promise<AppPage> {
    const context = await this.browser.newContext({
      viewport: { width: look.width ?? 412, height: look.height ?? 915 },
      deviceScaleFactor: look.scale ?? 1,
      colorScheme: look.dark ? 'dark' : 'light',
      reducedMotion: look.calm ? 'reduce' : 'no-preference',
      timezoneId: look.zone,
      locale: 'en-US',
      hasTouch: true,
      isMobile: true,
      serviceWorkers: 'block',
      acceptDownloads: false,
    });
    const origin = `https://app-${++this.hosts}.invalid`;
    const app = new AppPage(session, `${origin}/${entry}`, () => context.close());
    await context.exposeBinding('__miniappSend', (source, text: string) => app.receive(source.page, text));
    await context.addInitScript({ content: BRIDGE + rules.startScript });
    await context.clock.install({ time: new Date(toUtc(look)) });
    await context.route('**/*', async (route) => {
      const request = route.request();
      const url = new URL(request.url());
      const path = url.pathname.slice(1);
      const file = web.get(path);
      const mainPage = request.isNavigationRequest() && request.frame() === app.page?.mainFrame();
      if (
        url.origin !== origin ||
        request.method() !== 'GET' ||
        (request.isNavigationRequest() && !(mainPage && path === entry.split('?')[0])) ||
        !file
      ) {
        if (path !== 'favicon.ico')
          app.note(
            `The app tried to load ${url.origin === origin ? `/${path}, which is not in the app` : `${url.origin}, but mini-apps have no internet of their own`}.`,
          );
        return route.abort('blockedbyclient');
      }
      await route.fulfill({
        status: 200,
        body: file,
        headers: {
          ...rules.headers,
          'Content-Type': `${TYPES[path.split('.').at(-1)!] ?? 'application/octet-stream'}; charset=utf-8`,
        },
      });
    });
    const page = (app.page = await context.newPage());
    page.on('close', () => session.gone());
    context.on('page', (popup) => {
      app.note('The app tried to open another window.');
      void popup.close().catch(() => {});
    });
    page.on('dialog', (dialog) => {
      app.note(`The app used ${dialog.type()}(), which shows nothing on the phone.`);
      void dialog.dismiss().catch(() => {});
    });
    page.on('pageerror', (error) => app.note(`Error in the app: ${error.message}`));
    page.on('crash', () => app.note('The page crashed.'));
    page.on('console', (message) => {
      if (message.type() === 'error')
        app.note(
          `The console shows an error: ${message
            .text()
            .split(/\n\s+at /)[0]!
            .slice(0, 300)}`,
        );
    });
    await app.load();
    return app;
  }

  /** Ends the browser even when a page is stuck in an endless loop. */
  async close() {
    await Promise.race([this.server.close(), pause(3000)]).catch(() => {});
    await this.server.kill().catch(() => {});
    await rm(this.home, { recursive: true, force: true, maxRetries: 5 });
  }
}

/** One open mini-app page connected to a gateway session. */
export class AppPage {
  /** Set right after the page is made, before anything loads. */
  page!: Page;
  readonly problems: string[] = [];
  readonly session: Session;
  private readonly address: string;
  private readonly end: () => Promise<void>;
  private messages = 0;
  private lastMessage = 0;
  private open = 0;

  constructor(session: Session, address: string, end: () => Promise<void>) {
    this.session = session;
    this.address = address;
    this.end = end;
    session.push = (text) => this.deliver(text);
  }

  note(problem: string) {
    if (this.session.closed) return; // The platform would have removed the page by now.
    if (this.problems.length < 20 && !this.problems.includes(problem)) this.problems.push(problem);
  }

  receive(page: Page, text: string) {
    if (page !== this.page || this.messages > MAX_MESSAGES) return;
    this.lastMessage = Date.now();
    if (++this.messages > MAX_MESSAGES) return this.note('The app sent too many requests and was stopped.');
    const reply = this.session.receive(text);
    if (reply !== undefined) this.deliver(reply);
  }

  private deliver(text: string) {
    this.open++;
    // Not awaited: a stuck page would never answer.
    this.page
      .evaluate((data) => window.miniappHost.onmessage?.({ data } as MessageEvent<string>), text)
      .catch(() => {})
      .finally(() => {
        this.open--;
        this.lastMessage = Date.now();
      });
  }

  async load() {
    this.session.reload();
    try {
      await within(START_MS, this.page.goto(this.address, { waitUntil: 'load', timeout: START_MS }));
      await this.settle();
    } catch (error) {
      this.note(
        error instanceof Stuck
          ? 'The page did not finish loading. It may be in an endless loop.'
          : `The page did not load: ${firstLine(error)}`,
      );
    }
  }

  /** Waits until the app has stopped talking to the platform and has drawn. */
  async settle() {
    const until = Date.now() + 5000;
    do {
      await within(
        START_MS,
        this.page.evaluate(
          () => new Promise<void>((done) => requestAnimationFrame(() => requestAnimationFrame(() => done()))),
        ),
      );
      await pause(40);
    } while (
      (this.open > 0 || this.session.gateway.outside.busy || Date.now() - this.lastMessage < 120) &&
      Date.now() < until
    );
    for (const problem of await within(START_MS, Inspector.hiddenFields(this.page))) this.note(problem);
  }

  async close() {
    this.session.closed = true;
    await Promise.race([this.end(), pause(2000)]).catch(() => {});
  }
}

declare global {
  interface Window {
    miniappHost: { onmessage: ((event: MessageEvent<string>) => void) | null };
  }
}

export class Stuck extends Error {}
export const pause = (ms: number) => new Promise<void>((done) => setTimeout(done, ms));
export const firstLine = (error: unknown, most = 300) =>
  String(error instanceof Error ? error.message : error)
    .split('\n')[0]!
    .slice(0, most);

export function within<T>(ms: number, work: Promise<T>): Promise<T> {
  let timer: NodeJS.Timeout;
  const late = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new Stuck('Too slow')), ms);
  });
  return Promise.race([work, late]).finally(() => clearTimeout(timer));
}

/** Local wall time in a zone, as milliseconds since 1970. */
export function toUtc({ now, zone }: Look): number {
  const guess = Date.parse(`${now}Z`);
  const shown = new Intl.DateTimeFormat('sv-SE', { timeZone: zone, dateStyle: 'short', timeStyle: 'medium' }).format(
    guess,
  );
  return guess - (Date.parse(`${shown.replace(' ', 'T')}Z`) - guess);
}
