import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { BASE, KIT_FOLDER } from '../browser/pictures.ts';
import type { Mockup } from './mockup.ts';

/** Moves between screens and keeps what was typed or ticked. It is ours, and the only code in the page. */
const TAP = `(() => {
  const { screens } = JSON.parse(document.getElementById('mockup').textContent);
  const shown = new Map(screens.map(({ id, title, html }) => {
    const part = document.createElement('main');
    part.innerHTML = html;
    part.dataset.screen = id;
    part.hidden = true;
    part.setAttribute('aria-label', title);
    document.body.append(part);
    return [id, part];
  }));
  const go = (id) => {
    for (const [other, part] of shown) part.hidden = other !== id;
    scrollTo(0, 0);
  };
  document.addEventListener('click', (event) => {
    const id = event.target.closest('[data-go]')?.dataset.go;
    if (shown.has(id)) go(id);
  });
  // Links never leave the page, whatever address they have.
  for (const kind of ['click', 'auxclick']) {
    document.addEventListener(kind, (event) => {
      if (event.composedPath().some((part) => ['a', 'area'].includes(part.localName))) event.preventDefault();
    }, true);
  }
  document.addEventListener('submit', (event) => event.preventDefault());
  go(screens[0].id);
})();`;

const hash = (text: string) => `'sha256-${createHash('sha256').update(text).digest('base64')}'`;

/**
 * One file with a mockup that can be tapped. Its rules allow only the script above, by its hash, and no network. So
 * nothing the AI wrote can run, load or send anything.
 */
export async function tappable({ name, screens, css }: Mockup): Promise<string> {
  const [theme, font] = await Promise.all([readFile(join(KIT_FOLDER, 'theme.css'), 'utf8'), readFile(join(KIT_FOLDER, 'instrument-sans.woff2'), 'base64')]);
  // "<" can't end the element early this way, and JSON reads it the same.
  const data = JSON.stringify({ screens }).replaceAll('<', '\\u003c');
  const style = (text: string) => `<style>${text.replaceAll('</', '<\\/')}</style>`;
  return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src ${hash(TAP)}; style-src 'unsafe-inline'; font-src data:; img-src data:; base-uri 'none'; form-action 'none'">
<meta name="viewport" content="width=device-width"><title>${name.replace(/[&<>]/g, '')}</title>
${style(theme.replace('./instrument-sans.woff2', `data:font/woff2;base64,${font}`))}${style(`${BASE}@media (min-width:600px){body{max-width:412px;margin:0 auto!important}}\n${css}`)}</head>
<body><script type="application/json" id="mockup">${data}</script><script>${TAP}</script></body></html>`;
}
