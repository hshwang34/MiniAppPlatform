import type { Page } from 'playwright';

/** Four phone screens. Nobody reads more before they agree, and nothing may be further down. */
export const MAX_HEIGHT = 4 * 915;

interface Box { x: number; y: number; width: number; height: number }

/**
 * Runs in the page. Finds every word and where it is drawn. `unseen` are words that are there but were put out of sight.
 * They are refused. Words that only something else hides, such as the end of a strip, are left out later.
 */
const FIND = `(() => {
  for (const a of document.getAnimations()) try { a.finish(); } catch {}
  const W = innerWidth, H = Math.max(innerHeight, document.documentElement.scrollHeight), words = [], unseen = [];
  const alpha = (color) => { const m = /^rgba\\(.*?([\\d.]+)\\)$/.exec(color); return m ? Number(m[1]) : 1; };
  const faded = (e) => { let all = 1; for (; e; e = e.parentElement) all *= Number(getComputedStyle(e).opacity); return all < .1; };
  const boxes = (list) => [...list].map((r) => ({ x: r.x + scrollX, y: r.y + scrollY, width: r.width, height: r.height })).filter((r) => r.width >= 1 && r.height >= 1);
  const strip = (e) => { for (; e && e !== document.body; e = e.parentElement) if (/auto|scroll/.test(getComputedStyle(e).overflowX)) return true; return false; };
  const add = (where, rects) => { words.push(rects); (window.seenWhere ??= []).push(where); };
  const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT), texts = [];
  while (walk.nextNode()) if (walk.currentNode.data.trim()) texts.push(walk.currentNode);
  for (const node of texts) {
    const e = node.parentElement;
    // The words of these are never drawn as they stand. What a field shows is looked at below.
    if (e.closest('textarea,select,datalist,title,desc,symbol,defs')) { add({ node, never: !e.closest('textarea,select') }, []); continue; }
    const style = getComputedStyle(e), clip = style.webkitBackgroundClip === 'text' || style.backgroundClip === 'text';
    const away = !e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) || faded(e) || parseFloat(style.fontSize) < 5 || (!clip && !(e instanceof SVGElement) && alpha(style.webkitTextFillColor || style.color) < .1);
    let inside = false;
    for (const m of node.data.matchAll(/\\S{1,12}/g)) {
      const range = document.createRange();
      range.setStart(node, m.index); range.setEnd(node, m.index + m[0].length);
      const rects = away ? [] : boxes(range.getClientRects());
      if (rects.some((r) => r.x < W && r.x + r.width > 0 && r.y < H && r.y + r.height > 0)) inside = true;
      add({ node, from: m.index, to: m.index + m[0].length }, rects);
    }
    if (away || (!inside && !strip(e))) unseen.push(node.data.trim().replace(/\\s+/g, ' ').slice(0, 60));
  }
  for (const field of document.querySelectorAll('input:not([type=checkbox],[type=radio],[type=range]),textarea,select')) add({ field }, faded(field) || !field.checkVisibility({ visibilityProperty: true }) ? [] : boxes([field.getBoundingClientRect()]));
  return { words, unseen };
})()`;

/** Runs in the page. Afterwards, everything looks the same but the words are gone. */
const BLANK = `(() => {
  for (const e of document.querySelectorAll('body *')) { const s = getComputedStyle(e); if (s.webkitBackgroundClip === 'text' || s.backgroundClip === 'text') e.style.setProperty('background-image', 'none', 'important'); }
  const sheet = new CSSStyleSheet();
  sheet.replaceSync('*,*::placeholder{color:transparent!important;-webkit-text-fill-color:transparent!important;-webkit-text-stroke-color:transparent!important;text-shadow:none!important;text-decoration-color:transparent!important;caret-color:transparent!important;transition:none!important}svg text,svg tspan{fill:transparent!important;stroke:transparent!important}');
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
})()`;

/** Runs in an empty page of ours. A word was seen when taking it away changes the picture where it stands. */
const COMPARE = (before: string, after: string, words: Box[][]) => `(async () => {
  const read = async (data) => { const image = new Image(); image.src = 'data:image/png;base64,' + data; await image.decode(); const c = new OffscreenCanvas(image.width, image.height).getContext('2d'); c.drawImage(image, 0, 0); return c.getImageData(0, 0, image.width, image.height); };
  const [a, b] = await Promise.all([read(${JSON.stringify(before)}), read(${JSON.stringify(after)})]);
  return ${JSON.stringify(words)}.map((rects) => {
    let found = 0;
    for (const r of rects) for (let y = Math.max(0, Math.floor(r.y)); y < Math.min(a.height, r.y + r.height); y++) for (let x = Math.max(0, Math.floor(r.x)); x < Math.min(a.width, r.x + r.width); x++) {
      const i = (y * a.width + x) * 4;
      if (Math.max(Math.abs(a.data[i] - b.data[i]), Math.abs(a.data[i + 1] - b.data[i + 1]), Math.abs(a.data[i + 2] - b.data[i + 2])) >= 24 && ++found >= 2) return true;
    }
    return false;
  });
})()`;

/** Runs in the page. Takes out what nobody saw, and every attribute that could carry a message, and writes down the rest. */
const KEEP = (seen: boolean[]) => `(() => {
  const seen = ${JSON.stringify(seen)}, where = window.seenWhere ?? [], left = new Map();
  where.forEach((w, i) => {
    if (w.field) {
      const f = w.field;
      if (seen[i]) { if (f.value) f.removeAttribute('placeholder'); }
      else { for (const a of ['value', 'placeholder']) f.removeAttribute(a); if (f.localName === 'textarea') f.textContent = ''; }
      if (f.localName === 'select') for (const o of [...f.querySelectorAll('option')]) if (!seen[i] || !o.selected) o.remove();
    } else if (w.never) w.node.data = '';
    else if (w.from !== undefined) left.set(w.node, [...(left.get(w.node) ?? []), ...(seen[i] ? [w] : [])]);
  });
  for (const [node, words] of left) {
    const whole = node.data, all = [...whole.matchAll(/\\S{1,12}/g)].length;
    if (words.length < all) node.data = words.map((w, i) => (i && words[i - 1].to === w.from ? '' : i ? ' ' : '') + whole.slice(w.from, w.to)).join('');
  }
  const body = document.body, W = innerWidth, H = Math.max(innerHeight, document.documentElement.scrollHeight);
  for (const e of [...body.querySelectorAll('datalist,title,desc,input[type=hidden],optgroup:empty')]) e.remove();
  for (const e of [...body.querySelectorAll('*')]) {
    if (!e.isConnected || e.closest('svg') !== null && e.localName !== 'svg' || /^(input|option|optgroup|br|wbr)$/.test(e.localName) || e.textContent.trim() || e.querySelector('input')) continue;
    const r = e.getBoundingClientRect();
    if (!e.checkVisibility() || r.width && (r.x >= W || r.right <= 0 || r.y + scrollY >= H || r.bottom + scrollY <= 0)) e.remove();
  }
  const comments = document.createTreeWalker(body, NodeFilter.SHOW_COMMENT), gone = [];
  while (comments.nextNode()) gone.push(comments.currentNode);
  for (const c of gone) c.remove();
  const short = /^[\\w#.,:;%\\/ -]{0,160}$/;
  for (const e of body.querySelectorAll('*')) for (const { name, value } of [...e.attributes]) {
    const figure = e.matches('figure[data-draw]') && /^data-(draw|at|columns|days|done|goal|hot|mark|name|names|of|rows|start|time|values|from|to)$/.test(name) && short.test(value) && (!/^data-names?$/.test(name) || /^\\w{1,12}$/.test(value) || value.split(/[\\s,]+/).every((n) => n.length < 4));
    const state = /^aria-(hidden|pressed|checked|current|selected|expanded|disabled|live|valuenow|valuemin|valuemax)$/.test(name) && /^[\\w.-]{0,12}$/.test(value);
    if (name === 'style') e.removeAttribute(name);
    else if (name === 'aria-label') { if (e.textContent.trim()) e.removeAttribute(name); else e.setAttribute(name, value.slice(0, 40)); }
    else if (name === 'data-go' || figure || state) continue;
    else if (/^(data|aria)-/.test(name) || /^(title|cite|alt|label|pattern|autocomplete)$/.test(name) || (name === 'value' && e.matches('input[type=checkbox],input[type=radio],option,li'))) e.removeAttribute(name);
    else if (/^(id|class|name|for)$/.test(name)) e.setAttribute(name, value.split(/\\s+/).map((part) => part.slice(0, 32)).join(' '));
  }
  return body.innerHTML;
})()`;

/**
 * What a person could see of a drawing, as markup, and what was put out of their sight. The build gets only the first:
 * it must never be asked for something that nobody agreed to, and text in a photo or a message can make an AI try that.
 * It takes the words out of the page, so it comes last.
 */
export async function onlySeen(page: Page, compare: <T>(code: string) => Promise<T>): Promise<{ html: string; unseen: string[] }> {
  const { words, unseen } = await page.evaluate<{ words: Box[][]; unseen: string[] }>(FIND);
  const shot = async () => (await page.screenshot({ timeout: 5000, animations: 'disabled', scale: 'css' })).toString('base64');
  const before = await shot();
  await page.evaluate(BLANK);
  const seen = words.length ? await compare<boolean[]>(COMPARE(before, await shot(), words)) : [];
  return { html: await page.evaluate<string>(KEEP(seen)), unseen };
}
