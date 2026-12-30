import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Web } from '../app/bundle.ts';
import { FakeGateway } from '../gateway/fake.ts';
import { drawn } from '../mockup/house.ts';
import { Inspector } from './layout.ts';
import { cleanMarkup } from './markup.ts';
import { MAX_HEIGHT, onlySeen } from './seen.ts';
import { AppBrowser, firstLine, within, type AppPage } from './browser.ts';

export const KIT_FOLDER = join(import.meta.dirname, '../../template/src/kit');
const LOOK = { now: '2026-07-15T09:00:00', zone: 'Europe/London' };
const NOTHING = {
  formatVersion: 1 as const,
  id: 'a',
  name: 'A',
  version: '1',
  versionCode: 1,
  access: [],
  dataTypes: [],
  tools: [],
};
const page = (body: string) =>
  Buffer.from(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<link rel="stylesheet" href="theme.css"><link rel="stylesheet" href="sketch.css"></head><body>${body}</body></html>`);
export const BASE =
  'html{color-scheme:light dark;background:var(--board);color:var(--ink);font-family:var(--text-font);line-height:1.5}body{margin:0;padding:16px}*{box-sizing:border-box}\n';

async function onPage<T>(browser: AppBrowser, web: Web, work: (app: AppPage) => Promise<T>, scale = 1): Promise<T> {
  const app = await browser.open(web, new FakeGateway(NOTHING).openScreen(), { ...LOOK, scale });
  try {
    return await work(app);
  } finally {
    await app.close();
  }
}

/** The browsers that are drawing now, by what stops them. */
const drawing = new WeakMap<AbortSignal, { browser: Promise<AppBrowser>; users: number }>();

/**
 * Runs `work` with a browser that closes at the end, or as soon as `signal` says so. Whatever is drawn at the same time
 * for the same `signal` shares one browser, because the computer may be doing other work.
 */
async function withBrowser<T>(signal: AbortSignal, work: (browser: AppBrowser) => Promise<T>): Promise<T> {
  signal.throwIfAborted();
  const open = drawing.get(signal) ?? { browser: AppBrowser.launch(), users: 0 };
  // Nobody joins one that is closed or has crashed.
  const leave = () => {
    if (drawing.get(signal) === open) drawing.delete(signal);
  };
  if (!open.users++) {
    drawing.set(signal, open);
    open.browser.then((browser) => browser.onGone(leave), leave);
  }
  let stop = () => {};
  try {
    const browser = await open.browser;
    stop = () => void browser.close();
    signal.addEventListener('abort', stop, { once: true });
    signal.throwIfAborted();
    return await work(browser);
  } finally {
    signal.removeEventListener('abort', stop);
    if (!--open.users) {
      leave();
      await open.browser.then((browser) => browser.close()).catch(() => {});
    }
  }
}

/** The default look and every font a theme can use. */
async function kitFiles(): Promise<[string, Buffer][]> {
  const names = (await readdir(KIT_FOLDER)).filter((name) => name === 'theme.css' || name.endsWith('.woff2'));
  return Promise.all(
    names.map(async (name): Promise<[string, Buffer]> => [name, await readFile(join(KIT_FOLDER, name))]),
  );
}

export interface Sketch {
  html: string;
  css: string;
}

/**
 * Draws an agent's sketches as pictures, under the same page rules as an app: no scripts of its own, no
 * network and nothing outside the page. No build is needed, so choosing a layout stays quick and cheap.
 */
export function drawSketches(sketches: Sketch[], signal: AbortSignal): Promise<{ png?: Buffer; problems: string[] }[]> {
  return withBrowser(signal, async (browser) => {
    const kit = await kitFiles();
    return Promise.all(
      sketches.map(async ({ html, css }) => {
        const web: Web = new Map([['index.html', page(html)], ...kit, ['sketch.css', Buffer.from(BASE + css)]]);
        try {
          return await onPage(browser, web, async (app) => {
            const empty = await within(
              5000,
              app.page.evaluate(() => !document.body.innerText.trim()),
            );
            const problems = [...app.problems, ...(empty ? ['The sketch shows no text.'] : [])];
            return problems.length ? { problems } : { png: await app.page.screenshot({ timeout: 5000 }), problems };
          });
        } catch (error) {
          return { problems: [firstLine(error)] };
        }
      }),
    );
  });
}

const MAX_NAMED = 20;
/** The height of a phone's screen. */
const FOLD = 915;
/** For whoever shows a mockup as a picture: twice as sharp as the one the model looks at. */
const SHARP = 2;
const MAX_PARTS = 80;

/** Where something that can be pointed at or tapped is, in the pixels of the sharp picture. */
export interface Part {
  id: string;
  x: number;
  y: number;
  width: number;
  height: number;
  leadsTo?: string;
  name?: string;
}

/** One plain line of at most 60 characters, with nothing in it that can't be seen. */
export const partName = (words: unknown) =>
  String(words ?? '')
    .replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 60)
    .trim();

/** Runs in the page. Only what has an `id` or leads somewhere, and only what is in the picture. */
const PARTS = `(() => [...document.querySelectorAll('body [id], body [data-go]')].map((e, i) => {
  const r = e.getBoundingClientRect(), go = e.closest('[data-go]')?.dataset.go;
  const name = (e.getAttribute('aria-label') || e.innerText || e.getAttribute('title') || e.getAttribute('placeholder') || '').slice(0, 300);
  return { id: e.id || 'to-' + (go ?? '') + '-' + i, x: r.left, y: r.top, width: r.width, height: r.height, ...(go ? { leadsTo: go } : {}), name };
}).filter((p) => p.width >= 1 && p.height >= 1 && p.x >= 0 && p.y >= 0 && p.x + p.width <= innerWidth && p.y + p.height <= innerHeight))()`;

/**
 * Draws every screen of a mockup and checks that it holds nothing but a picture of an app: no code, no way out of the
 * page, and only links to screens that exist. `flaws` are what looks broken. Those pictures are there, but should be mended.
 * `pictures` hold the first screenful, for the model. `sharp` and `parts` are for the person and hold all of it, and
 * `seen` is the markup of what can be seen there and nothing else.
 */
export function drawScreens(
  written: { id: string; html: string }[],
  css: string,
  signal: AbortSignal,
): Promise<{
  pictures: Buffer[];
  sharp: Buffer[];
  parts: Part[][];
  seen: string[];
  problems: string[];
  flaws: string[];
}> {
  const screens = written.map((s) => ({ ...s, html: drawn(s.html) }));
  return withBrowser(signal, async (browser) => {
    const kit = await kitFiles();
    // Looked at before anything is drawn, so that what is refused is never even opened.
    // What is drawn is what the check kept, written out again. The words as they were written could be read differently by the page.
    const looked = await browser.inEmptyPage<{ refused: string[]; links: string[]; kept: string }[]>(
      `${JSON.stringify(screens.map((s) => s.html))}.map((html) => { const { content, refused, links } = (${cleanMarkup})(html); const all = document.createElement('div'); all.append(content); return { refused, links, kept: all.innerHTML }; })`,
    );
    const drawn = await Promise.all(
      screens.map(async ({ id }, i) => {
        const { refused, links, kept: html } = looked[i]!;
        const problems = [
          ...refused.map((what) => `${what} can't be used.`),
          ...links
            .filter((to) => !screens.some((s) => s.id === to))
            .slice(0, MAX_NAMED)
            .map((to) => `data-go="${to}" leads to no screen.`),
        ];
        const flaws: string[] = [];
        const none = { png: undefined, sharp: undefined, seen: '', parts: [] as Part[] };
        if (problems.length) return { id, links, problems, flaws, ...none };
        const web: Web = new Map([['index.html', page(html)], ...kit, ['sketch.css', Buffer.from(BASE + css)]]);
        try {
          return await onPage(
            browser,
            web,
            async (app) => {
              const empty = await within(
                5000,
                app.page.evaluate(() => !document.body.innerText.trim()),
              );
              const problems = [...app.problems, ...(empty ? ['It shows no text.'] : [])];
              const png = problems.length
                ? undefined
                : await app.page.screenshot({ timeout: 5000, animations: 'disabled', scale: 'css' });
              const whole = async () =>
                Math.ceil(await within(5000, app.page.evaluate<number>('document.documentElement.scrollHeight')));
              let height = png ? await whole() : 0;
              // Only what they can see is agreed, so the picture for them ends where the screen ends.
              if (height > FOLD) {
                await app.page.setViewportSize({ width: 412, height: Math.min(height, MAX_HEIGHT) });
                height = await whole();
              }
              if (height > MAX_HEIGHT)
                problems.push(
                  `It is ${height} high. At most ${MAX_HEIGHT}, which is four phone screens. Show fewer examples, or put a part on a screen of its own.`,
                );
              const sharp =
                png && (await app.page.screenshot({ timeout: 5000, animations: 'disabled', scale: 'device' }));
              const measured = png ? await within(5000, app.page.evaluate<Part[]>(PARTS)) : [];
              const parts = measured.slice(0, MAX_PARTS).map(({ id, leadsTo, name, ...box }) => ({
                id: String(id).slice(0, 60),
                x: Math.round(box.x * SHARP),
                y: Math.round(box.y * SHARP),
                width: Math.max(1, Math.floor(box.width * SHARP)),
                height: Math.max(1, Math.floor(box.height * SHARP)),
                ...(leadsTo && screens.some((s) => s.id === leadsTo) ? { leadsTo } : {}),
                ...(partName(name) ? { name: partName(name) } : {}),
              }));
              let seen = '';
              // Sizes can wait for the real app. What looks broken can't, and neither can the edge of a field: the build may not change the design.
              if (png) {
                if (height > FOLD) await app.page.setViewportSize({ width: 412, height: FOLD });
                const inspector = await Inspector.open(app.page);
                flaws.push(
                  ...(await within(5000, inspector.overlaps())),
                  ...(await within(5000, inspector.measure(true))).filter((p) =>
                    /wider than the screen|is cut off|can't be tapped/.test(p),
                  ),
                );
                for (const [colorScheme, when] of [
                  ['light', 'By day'],
                  ['dark', 'By night'],
                ] as const) {
                  await app.page.emulateMedia({ colorScheme });
                  for (const pale of (await within(5000, inspector.measure(true))).filter((p) => /too pale/.test(p)))
                    if (!flaws.some((f) => f.endsWith(pale))) flaws.push(`${when}: ${pale}`);
                  for (const what of await within(5000, inspector.faint()))
                    if (!flaws.some((f) => f.endsWith(what)))
                      flaws.push(`${when}, this text is hard to read on what is behind it: ${what}`);
                }
                await app.page.emulateMedia({ colorScheme: 'light' });
                if (height > FOLD) await app.page.setViewportSize({ width: 412, height: Math.min(height, MAX_HEIGHT) });
                await within(5000, app.page.evaluate('scrollTo(0, 0)'));
                const { html, unseen, lost } = await within(
                  15_000,
                  onlySeen(app.page, (code) => browser.inEmptyPage(code)),
                );
                seen = html;
                flaws.push(
                  ...lost
                    .slice(0, MAX_NAMED)
                    .map(
                      (words) =>
                        `“${words}” can't be read: it has the color of what is behind it, or something covers it.`,
                    ),
                );
                problems.push(
                  ...unseen
                    .slice(0, MAX_NAMED)
                    .map(
                      (words) =>
                        `“${words}” can't be seen. Everything in a drawing must be visible to them. Show it, or leave it out.`,
                    ),
                );
              }
              return { id, links, problems, flaws, png, sharp, parts, seen };
            },
            SHARP,
          );
        } catch (error) {
          return { id, links, problems: [firstLine(error)], flaws, ...none };
        }
      }),
    );
    const problems = drawn.flatMap((d) => d.problems.map((p) => `Screen "${d.id}": ${p}`));
    if (!problems.length) {
      const reached = new Set([screens[0]!.id]);
      for (const id of reached) for (const to of drawn.find((d) => d.id === id)?.links ?? []) reached.add(to);
      problems.push(
        ...screens
          .filter((s) => !reached.has(s.id))
          .map((s) => `Nothing leads to the screen "${s.id}". Add data-go="${s.id}" to something.`),
      );
    }
    const whole = !problems.length;
    return {
      pictures: whole ? drawn.map((d) => d.png!) : [],
      sharp: whole ? drawn.map((d) => d.sharp!) : [],
      parts: whole ? drawn.map((d) => d.parts) : [],
      seen: whole ? drawn.map((d) => d.seen) : [],
      problems,
      flaws: drawn.flatMap((d) => d.flaws.map((f) => `Screen "${d.id}": ${f}`)),
    };
  });
}

export type PhotoType = 'image/jpeg' | 'image/png' | 'image/webp';
export interface Photo {
  jpeg: Buffer;
  width: number;
  height: number;
}
const MAX_SIDE = 1568; // The API scales larger pictures down anyway.

/**
 * Draws each photo again and keeps only the new drawing, so location, camera details, thumbnails and anything
 * else hidden in the file are gone. Decoding untrusted pictures is risky, so it happens inside Chrome's sandbox.
 */
export function cleanPhotos(photos: { type: PhotoType; bytes: Buffer }[], signal: AbortSignal): Promise<Photo[]> {
  return withBrowser(signal, (browser) =>
    Promise.all(
      photos.map(async ({ type, bytes }) => {
        const name = `photo.${{ 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp' }[type]}`;
        const web: Web = new Map([
          ['index.html', page(`<img src="${name}" alt="">`)],
          ['theme.css', Buffer.from('')],
          ['sketch.css', Buffer.from('')],
          [name, bytes],
        ]);
        const drawn = await onPage(browser, web, (app) =>
          within(
            15_000,
            app.page.evaluate((most) => {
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
            }, MAX_SIDE),
          ),
        );
        const jpeg = Buffer.from(/^data:image\/jpeg;base64,(.+)$/.exec(drawn?.url ?? '')?.[1] ?? '', 'base64');
        if (!drawn || jpeg.length < 100) throw new BadPhoto('This photo could not be read.');
        return { jpeg, width: drawn.width, height: drawn.height };
      }),
    ),
  );
}

export class BadPhoto extends Error {}

/** Width and height of a PNG made by the browser. */
export const pngSize = (png: Uint8Array) => {
  const header = Buffer.from(png.buffer, png.byteOffset, png.byteLength);
  return { width: header.readUInt32BE(16), height: header.readUInt32BE(20) };
};
