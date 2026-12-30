import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { cleanMarkup } from '../browser/markup.ts';
import { BASE, KIT_FOLDER } from '../browser/pictures.ts';
import { drawn } from './house.ts';
import { dressed } from './looks.ts';
import type { Mockup } from './mockup.ts';

/**
 * Moves between screens and keeps what was typed or ticked. It is ours, and the only code in the page. A page around it
 * hears which screen is open. It can also ask which part someone means: the next tap then names it and does nothing else.
 */
const TAP = `(() => {
  const clean = ${cleanMarkup};
  const { screens } = JSON.parse(document.getElementById('mockup').textContent);
  const shown = new Map(screens.map(({ id, title, html }) => {
    const part = document.createElement('main');
    part.append(clean(html).content);
    part.dataset.screen = id;
    part.hidden = true;
    part.setAttribute('aria-label', title);
    return [id, part];
  }));
  let open, pointing = false, chosen;
  const tell = (message) => { if (parent !== window) parent.postMessage(message, '*'); };
  const mark = (part) => {
    if (chosen) chosen.style.outline = chosen.style.outlineOffset = '';
    chosen = part;
    if (part) [part.style.outline, part.style.outlineOffset] = ['3px solid var(--ink)', '3px'];
  };
  const go = (id) => {
    open = id;
    mark();
    for (const [other, part] of shown) part.hidden = other !== id;
    scrollTo(0, 0);
    tell({ screen: id });
  };
  addEventListener('message', (event) => {
    if (event.source !== parent || parent === window) return;
    pointing = event.data?.pointing === true;
    document.documentElement.style.cursor = pointing ? 'crosshair' : '';
    if (!pointing && !event.data?.keep) mark();
  });
  addEventListener('click', (event) => {
    if (!pointing) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    const part = event.target.closest('[id]');
    if (!part || !shown.get(open).contains(part)) return;
    mark(part);
    tell({ screen: open, part: part.id, text: (part.innerText || part.getAttribute('aria-label') || part.id).trim().split('\\n')[0].slice(0, 60) });
  }, true);
  document.addEventListener('click', (event) => {
    const id = event.target.closest('[data-go]')?.dataset.go;
    if (shown.has(id)) go(id);
  });
  document.body.append(...shown.values());
  // Someone who asks for a change stays on the screen they were on.
  const asked = decodeURIComponent(location.hash.slice(1));
  go(shown.has(asked) ? asked : screens[0].id);
})();`;

const hash = (text: string) => `'sha256-${createHash('sha256').update(text).digest('base64')}'`;

/**
 * One file with a mockup that can be tapped. Its rules allow only the script above, by its hash, and no network. So
 * nothing the AI wrote can run, load or send anything. The rules don't cover links, so the script leaves their addresses out.
 */
export async function tappable({
  name,
  look,
  screens,
  css,
}: Pick<Mockup, 'name' | 'look' | 'screens' | 'css'>): Promise<string> {
  const [clothes, theme] = await Promise.all([dressed({ css }, look), readFile(join(KIT_FOLDER, 'theme.css'), 'utf8')]);
  // "<" can't end the element early this way, and JSON reads it the same.
  const data = JSON.stringify({ screens: screens.map((s) => ({ ...s, html: drawn(s.html) })) }).replaceAll(
    '<',
    '\\u003c',
  );
  const style = async (text: string) => `<style>${(await withFonts(text)).replaceAll('</', '<\\/')}</style>`;
  return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src ${hash(TAP)}; style-src 'unsafe-inline'; font-src data:; img-src data:; base-uri 'none'; form-action 'none'">
<meta name="viewport" content="width=device-width"><title>${name.replace(/[&<>]/g, '')}</title>
${await style(theme)}${await style(`${BASE}@media (min-width:600px){body{max-width:412px;margin:0 auto!important}}\n${clothes}`)}</head>
<body><script type="application/json" id="mockup">${data}</script><script>${TAP}</script></body></html>`;
}

/** Only our own fonts can be named this way. */
export async function withFonts(css: string): Promise<string> {
  const names = new Set([...css.matchAll(/url\('\.\/([a-z-]+\.woff2)'\)/g)].map((m) => m[1]!));
  for (const name of names)
    css = css.replaceAll(`./${name}`, `data:font/woff2;base64,${await readFile(join(KIT_FOLDER, name), 'base64')}`);
  return css;
}
