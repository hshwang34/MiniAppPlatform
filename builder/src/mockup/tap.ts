import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { cleanMarkup } from '../browser/markup.ts';
import { BASE, KIT_FOLDER } from '../browser/pictures.ts';
import { dressed, type LookName } from './looks.ts';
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

/** Says in words what the blue lines mean. It comes last and is marked important, so a mockup's own CSS can't hide it. */
const LABEL = '#draft{all:initial!important;position:absolute!important;top:6px!important;right:12px!important;font:600 13px/18px var(--text-font)!important;color:var(--ink)!important}@media (min-width:600px){#draft{right:calc(50% - 194px)!important}}';

const hash = (text: string) => `'sha256-${createHash('sha256').update(text).digest('base64')}'`;

/**
 * One file with a mockup that can be tapped. Its rules allow only the script above, by its hash, and no network. So
 * nothing the AI wrote can run, load or send anything. The rules don't cover links, so the script leaves their addresses out.
 */
export async function tappable({ name, screens, css, style: special }: Pick<Mockup, 'name' | 'screens' | 'css' | 'style'>, look?: LookName): Promise<string> {
  const [clothes, theme, font] = await Promise.all([dressed({ css, style: special }, look), readFile(join(KIT_FOLDER, 'theme.css'), 'utf8'), readFile(join(KIT_FOLDER, 'instrument-sans.woff2'), 'base64')]);
  // "<" can't end the element early this way, and JSON reads it the same.
  const data = JSON.stringify({ screens }).replaceAll('<', '\\u003c');
  const style = (text: string) => `<style>${text.replaceAll('</', '<\\/')}</style>`;
  return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src ${hash(TAP)}; style-src 'unsafe-inline'; font-src data:; img-src data:; base-uri 'none'; form-action 'none'">
<meta name="viewport" content="width=device-width"><title>${look ? '' : 'Draft: '}${name.replace(/[&<>]/g, '')}</title>
${style(theme.replace('./instrument-sans.woff2', `data:font/woff2;base64,${font}`))}${style(`${BASE}@media (min-width:600px){body{max-width:412px;margin:0 auto!important}}\n${clothes}`)}${look ? '' : style(LABEL)}</head>
<body>${look ? '' : '<aside id="draft">Draft</aside>'}<script type="application/json" id="mockup">${data}</script><script>${TAP}</script></body></html>`;
}
