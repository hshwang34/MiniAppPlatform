import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Web } from '../build.ts';
import { FakeGateway } from '../gateway/fake.ts';
import { AppBrowser, firstLine, within, type AppPage } from './browser.ts';

export const KIT_FOLDER = join(import.meta.dirname, '../../template/src/kit');
const LOOK = { now: '2026-07-15T09:00:00', zone: 'Europe/London' };
const NOTHING = { formatVersion: 1 as const, id: 'a', name: 'A', version: '1', versionCode: 1, access: [], dataTypes: [], tools: [] };
const page = (body: string) => Buffer.from(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<link rel="stylesheet" href="theme.css"><link rel="stylesheet" href="sketch.css"></head><body>${body}</body></html>`);
export const BASE = 'html{color-scheme:light dark;background:var(--board);color:var(--ink);font-family:var(--text-font);line-height:1.5}body{margin:0;padding:16px}*{box-sizing:border-box}\n';

async function onPage<T>(browser: AppBrowser, web: Web, work: (app: AppPage) => Promise<T>): Promise<T> {
  const app = await browser.open(web, new FakeGateway(NOTHING).openScreen(), LOOK);
  try {
    return await work(app);
  } finally {
    await app.close();
  }
}

/** Runs `work` with a browser that closes at the end, or as soon as `signal` says so. */
async function withBrowser<T>(signal: AbortSignal, work: (browser: AppBrowser) => Promise<T>): Promise<T> {
  signal.throwIfAborted();
  const browser = await AppBrowser.launch();
  const stop = () => void browser.close();
  signal.addEventListener('abort', stop, { once: true });
  try {
    return await work(browser);
  } finally {
    signal.removeEventListener('abort', stop);
    await browser.close();
  }
}

export interface Sketch { html: string; css: string }

/**
 * Draws an agent's sketches as pictures, under the same page rules as an app: no scripts of its own, no
 * network and nothing outside the page. No build is needed, so choosing a layout stays quick and cheap.
 */
export function drawSketches(sketches: Sketch[], signal: AbortSignal): Promise<{ png?: Buffer; problems: string[] }[]> {
  return withBrowser(signal, async (browser) => {
    const [theme, font] = await Promise.all([readFile(join(KIT_FOLDER, 'theme.css')), readFile(join(KIT_FOLDER, 'instrument-sans.woff2'))]);
    return Promise.all(sketches.map(async ({ html, css }) => {
      const web: Web = new Map([['index.html', page(html)], ['theme.css', theme], ['instrument-sans.woff2', font], ['sketch.css', Buffer.from(BASE + css)]]);
      try {
        return await onPage(browser, web, async (app) => {
          const empty = await within(5000, app.page.evaluate(() => !document.body.innerText.trim()));
          const problems = [...app.problems, ...(empty ? ['The sketch shows no text.'] : [])];
          return problems.length ? { problems } : { png: await app.page.screenshot({ timeout: 5000 }), problems };
        });
      } catch (error) {
        return { problems: [firstLine(error)] };
      }
    }));
  });
}

const MAX_LINKS = 200;

/**
 * Draws every screen of a mockup and checks that it holds nothing but a picture of an app: no code, no way out of the
 * page, and only links to screens that exist.
 */
export function drawScreens(screens: { id: string; html: string }[], css: string, signal: AbortSignal): Promise<{ pictures: Buffer[]; problems: string[] }> {
  return withBrowser(signal, async (browser) => {
    const [theme, font] = await Promise.all([readFile(join(KIT_FOLDER, 'theme.css')), readFile(join(KIT_FOLDER, 'instrument-sans.woff2'))]);
    const drawn = await Promise.all(screens.map(async ({ id, html }) => {
      const web: Web = new Map([['index.html', page(html)], ['theme.css', theme], ['instrument-sans.woff2', font], ['sketch.css', Buffer.from(BASE + css)]]);
      try {
        return await onPage(browser, web, async (app) => {
          const found = await within(5000, app.page.evaluate((most) => {
            const inside = [...document.body.querySelectorAll('*')];
            const banned = new Set(['script', 'style', 'link', 'meta', 'base', 'iframe', 'frame', 'object', 'embed', 'portal', 'template',
              // These could give a link an address after this check.
              'set', 'animate', 'animateMotion', 'animateTransform']);
            return {
              empty: !document.body.innerText.trim(),
              elements: [...new Set(inside.map((e) => e.localName).filter((n) => banned.has(n)))],
              attributes: [...new Set(inside.flatMap((e) => [...e.attributes]).filter((a) => /^on|^(style|action|formaction|srcdoc|srcset|ping|target)$/.test(a.localName)
                || (['href', 'src'].includes(a.localName) && !/^(#|data:image\/)/.test(a.value))).map((a) => a.name))],
              links: [...new Set(inside.map((e) => e.getAttribute('data-go')).filter((v) => v !== null))].slice(0, most),
            };
          }, MAX_LINKS));
          const problems = [
            ...app.problems,
            ...(found.empty ? ['It shows no text.'] : []),
            ...found.elements.map((n) => `<${n}> can't be used.`),
            ...found.attributes.map((n) => `The attribute ${n} can't be used like this.`),
            ...found.links.filter((to) => !screens.some((s) => s.id === to)).map((to) => `data-go="${to}" leads to no screen.`),
          ];
          return { id, links: found.links, problems, png: problems.length ? undefined : await app.page.screenshot({ timeout: 5000 }) };
        });
      } catch (error) {
        return { id, links: [], problems: [firstLine(error)], png: undefined };
      }
    }));
    const problems = drawn.flatMap((d) => d.problems.map((p) => `Screen "${d.id}": ${p}`));
    if (!problems.length) {
      const reached = new Set([screens[0]!.id]);
      for (const id of reached) for (const to of drawn.find((d) => d.id === id)?.links ?? []) reached.add(to);
      problems.push(...screens.filter((s) => !reached.has(s.id)).map((s) => `Nothing leads to the screen "${s.id}". Add data-go="${s.id}" to something.`));
    }
    return { pictures: problems.length ? [] : drawn.map((d) => d.png!), problems };
  });
}

export type PhotoType = 'image/jpeg' | 'image/png' | 'image/webp';
export interface Photo { jpeg: Buffer; width: number; height: number }
const MAX_SIDE = 1568; // The API scales larger pictures down anyway.

/**
 * Draws each photo again and keeps only the new drawing, so location, camera details, thumbnails and anything
 * else hidden in the file are gone. Decoding untrusted pictures is risky, so it happens inside Chrome's sandbox.
 */
export function cleanPhotos(photos: { type: PhotoType; bytes: Buffer }[], signal: AbortSignal): Promise<Photo[]> {
  return withBrowser(signal, (browser) => Promise.all(photos.map(async ({ type, bytes }) => {
    const name = `photo.${{ 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp' }[type]}`;
    const web: Web = new Map([['index.html', page(`<img src="${name}" alt="">`)], ['theme.css', Buffer.from('')], ['sketch.css', Buffer.from('')], [name, bytes]]);
    const drawn = await onPage(browser, web, (app) => within(15_000, app.page.evaluate((most) => {
      const image = document.querySelector('img')!;
      if (!image.naturalWidth) return undefined;
      const scale = Math.min(1, most / Math.max(image.naturalWidth, image.naturalHeight));
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
      canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
      const context = canvas.getContext('2d')!;
      context.fillStyle = '#fff'; // JPEG has no transparency.
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(image, 0, 0, canvas.width, canvas.height);
      return { url: canvas.toDataURL('image/jpeg', 0.85), width: canvas.width, height: canvas.height };
    }, MAX_SIDE)));
    const jpeg = Buffer.from(/^data:image\/jpeg;base64,(.+)$/.exec(drawn?.url ?? '')?.[1] ?? '', 'base64');
    if (!drawn || jpeg.length < 100) throw new BadPhoto('This photo could not be read.');
    return { jpeg, width: drawn.width, height: drawn.height };
  })));
}

export class BadPhoto extends Error {}

/** Width and height of a PNG made by the browser. */
export const pngSize = (png: Uint8Array) => {
  const header = Buffer.from(png.buffer, png.byteOffset, png.byteLength);
  return { width: header.readUInt32BE(16), height: header.readUInt32BE(20) };
};
