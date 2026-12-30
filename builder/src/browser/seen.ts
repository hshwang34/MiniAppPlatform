import type { Page } from 'playwright';

/** Four phone screens. Nobody reads more before they agree, and nothing may be further down. */
export const MAX_HEIGHT = 4 * 915;

/**
 * Signs that no screen shows, which could spell out a whole sentence inside a word. What joins the parts of an emoji or
 * two letters stays, one at a time.
 */
export const UNSHOWN =
  // biome-ignore lint/suspicious/noMisleadingCharacterClass: Each of these signs is looked for alone.
  /(?<!\p{Extended_Pictographic}\uFE0F?)(?<![\p{L}\p{M}])[\u200C\u200D]|[\u200C\u200D](?![\p{Extended_Pictographic}\p{L}])|(?<!\p{Emoji})\uFE0F|(?![\u200C\u200D\uFE0F])[\p{Cf}\p{Co}\p{Cs}\p{Default_Ignorable_Code_Point}]/gu;
export const shownOnly = (text: string) => text.replace(UNSHOWN, '');

interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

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
      add({ node, from: m.index, to: m.index + m[0].length, due: rects.length > 0 && !strip(e) && rects.every((r) => r.x >= 0 && r.y >= 0 && r.x + r.width <= W + 1 && r.y + r.height <= H + 1) }, rects);
    }
    if (away || (!inside && !strip(e))) unseen.push(node.data.trim().replace(/\\s+/g, ' ').slice(0, 60));
  }
  for (const field of document.querySelectorAll('input:not([type=checkbox],[type=radio],[type=range]),textarea,select')) add({ field }, faded(field) || !field.checkVisibility({ visibilityProperty: true }) ? [] : boxes([field.getBoundingClientRect()]));
  // Words that stand on each other are looked at one after the other, or the upper one would vouch for the lower one.
  const area = (r) => r.width * r.height, spots = words.map((rects, i) => ({ i, node: seenWhere[i]?.node, rects })).filter((w) => w.rects.length), piles = [];
  for (const [n, a] of spots.entries()) for (const b of spots.slice(n + 1)) {
    if (a.node && a.node === b.node) continue;
    const both = a.rects.some((r) => b.rects.some((q) => Math.max(0, Math.min(r.x + r.width, q.x + q.width) - Math.max(r.x, q.x)) * Math.max(0, Math.min(r.y + r.height, q.y + q.height) - Math.max(r.y, q.y)) > .25 * Math.min(area(r), area(q))));
    if (!both) continue;
    for (const { i } of [a, b]) if (!piles.some((p) => p.includes(i))) {
      const pile = piles.find((p) => !p.some((j) => (i === a.i && j === b.i) || (i === b.i && j === a.i)));
      if (pile) pile.push(i); else piles.push([i]);
    }
  }
  return { words, unseen, piles };
})()`;

/** Runs in the page. Afterwards, everything looks the same but the words are gone. */
const BLANK = `(() => {
  for (const e of document.querySelectorAll('body *')) { const s = getComputedStyle(e); if (s.webkitBackgroundClip === 'text' || s.backgroundClip === 'text') e.style.setProperty('background-image', 'none', 'important'); }
  const sheet = new CSSStyleSheet();
  // Only the letters. The color itself stays, because a box can be painted with it too.
  sheet.replaceSync('*,*::placeholder{-webkit-text-fill-color:transparent!important;-webkit-text-stroke-color:transparent!important;text-shadow:none!important;caret-color:transparent!important;transition:none!important}svg text,svg tspan{fill:transparent!important;stroke:transparent!important}');
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
})()`;

/** Runs in the page. Takes away only these words, and gives the ones before them back. */
const ONLY = (which: number[]) => `(() => {
  if (!window.seenSheet) { window.seenSheet = new CSSStyleSheet(); seenSheet.replaceSync('::highlight(seen-one){color:transparent;-webkit-text-fill-color:transparent;text-shadow:none}'); document.adoptedStyleSheets = [...document.adoptedStyleSheets, seenSheet]; }
  CSS.highlights.set('seen-one', new Highlight(...${JSON.stringify(which)}.map((i) => seenWhere[i]).filter((w) => w.from !== undefined).map((w) => { const r = document.createRange(); r.setStart(w.node, w.from); r.setEnd(w.node, w.to); return r; })));
})()`;

/** Runs in an empty page of ours. A word was seen when taking it away changes the picture where it stands. */
const COMPARE = (before: string, after: string, words: Box[][]) => `(async () => {
  const read = async (data) => { const image = new Image(); image.src = 'data:image/png;base64,' + data; await image.decode(); const c = new OffscreenCanvas(image.width, image.height).getContext('2d'); c.drawImage(image, 0, 0); return c.getImageData(0, 0, image.width, image.height); };
  const [a, b] = await Promise.all([read(${JSON.stringify(before)}), read(${JSON.stringify(after)})]);
  return ${JSON.stringify(words)}.map((rects) => {
    let found = 0;
    for (const r of rects) for (let y = Math.max(0, Math.floor(r.y)); y < Math.min(a.height, r.y + r.height); y++) for (let x = Math.max(0, Math.floor(r.x)); x < Math.min(a.width, r.x + r.width); x++) {
      const i = (y * a.width + x) * 4;
      if (Math.max(Math.abs(a.data[i] - b.data[i]), Math.abs(a.data[i + 1] - b.data[i + 1]), Math.abs(a.data[i + 2] - b.data[i + 2])) >= 40 && ++found >= 2) return true;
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
  const unshown = ${UNSHOWN}, texts = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  while (texts.nextNode()) texts.currentNode.data = texts.currentNode.data.replace(unshown, '');
  for (const e of document.body.querySelectorAll('*')) for (const a of [...e.attributes]) if (a.value.search(unshown) >= 0) e.setAttribute(a.name, a.value.replace(unshown, ''));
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
  // Only what is allowed stays, and only in the form it must have. A sentence fits none of these.
  const styled = new Set(), rules = (list) => { for (const r of list) { for (const m of (r.selectorText ?? '').matchAll(/\\.([\\w-]+)/g)) styled.add(m[1]); if (r.cssRules) rules(r.cssRules); } };
  for (const sheet of document.styleSheets) rules(sheet.cssRules);
  const NUMBERS = /^[\\d\\s.,%eE+-]{0,2000}$/, WORD = /^[a-zA-Z][a-zA-Z-]{0,19}$/;
  const FORM = {
    'data-go': /^[a-z][a-z0-9-]{0,30}$/, 'data-draw': WORD, 'data-name': /^[a-z-]{1,12}$/, 'data-time': /^\\d{1,2}:\\d{2}$/, 'data-rows': /^[.\\sXxo#/|_-]{0,300}$/, 'data-names': /^(?:[\\p{L}\\p{N}]{1,3}[\\s,]+){0,6}[\\p{L}\\p{N}]{1,3}$/u,
    d: /^[\\d\\s.,eE+MmLlHhVvCcSsQqTtAaZz-]*$/, transform: /^(?:(?:matrix|translate|scale|rotate|skewX|skewY)\\([\\d\\s.,eE+-]*\\)\\s*)*$/, lang: /^[a-z]{2,3}(?:-[A-Za-z]{2,4})?$/,
    type: /^(?:text|number|date|time|month|week|datetime-local|search|tel|email|url|password|checkbox|radio|range|color|button)$/, role: /^(?:button|list|listitem|img|group|tablist|tab|tabpanel|navigation|main|status|dialog|switch|checkbox|radio|radiogroup|progressbar|slider|separator|heading|presentation|none)$/,
    inputmode: /^(?:none|text|decimal|numeric|tel|search|email|url)$/,
  };
  for (const n of ['at', 'columns', 'days', 'done', 'goal', 'hot', 'mark', 'of', 'start', 'values']) FORM['data-' + n] = NUMBERS;
  for (const n of ['pressed', 'checked', 'current', 'selected', 'expanded', 'disabled', 'hidden']) FORM['aria-' + n] = /^(?:true|false|mixed|page|step|date|time)$/;
  for (const n of ['valuenow', 'valuemin', 'valuemax']) FORM['aria-' + n] = NUMBERS;
  for (const n of ['hidden', 'open', 'checked', 'selected', 'disabled', 'readonly', 'required', 'multiple', 'reversed']) FORM[n] = /^$/;
  for (const n of ['min', 'max', 'step', 'minlength', 'maxlength', 'size', 'rows', 'cols', 'low', 'high', 'optimum', 'colspan', 'rowspan', 'span', 'start', 'width', 'height']) FORM[n] = NUMBERS;
  const PAINT = /^(?:#[0-9a-fA-F]{3,8}|var\\(--[a-z0-9-]{1,16}\\)|none|currentColor|transparent|black|white)$/;
  for (const n of ['fill', 'stroke', 'stop-color', 'color']) FORM[n] = PAINT;
  for (const n of ['stroke-linecap', 'stroke-linejoin']) FORM[n] = /^(?:round|butt|square|bevel|miter)$/;
  for (const n of ['fill-rule', 'clip-rule']) FORM[n] = /^(?:evenodd|nonzero)$/;
  FORM['text-anchor'] = /^(?:start|middle|end)$/;
  for (const n of 'viewBox x y x1 y1 x2 y2 cx cy r rx ry fx fy dx dy points offset pathLength fill-opacity stroke-width stroke-dasharray stroke-dashoffset stroke-miterlimit stroke-opacity stop-opacity opacity font-size font-weight letter-spacing'.split(' ')) FORM[n] = NUMBERS;
  // How much of a text can be read in a field without moving it.
  const room = (e, text) => {
    const s = getComputedStyle(e), copy = document.createElement('div'), many = e.localName === 'textarea';
    const wide = e.clientWidth - parseFloat(s.paddingLeft) - parseFloat(s.paddingRight), high = many ? e.clientHeight - parseFloat(s.paddingTop) : e.clientHeight;
    for (const p of ['font', 'letterSpacing', 'wordSpacing', 'textIndent', 'textTransform', 'lineHeight', 'direction', 'overflowWrap', 'wordBreak']) copy.style[p] = s[p];
    Object.assign(copy.style, { position: 'fixed', left: 0, top: 0, width: wide + 'px', whiteSpace: many ? 'pre-wrap' : 'pre' });
    copy.textContent = text;
    document.body.append(copy);
    const range = document.createRange(), node = copy.firstChild, size = parseFloat(s.fontSize);
    // Squeezed letters or lines stand on each other, so none of them can be read.
    const squeezed = parseFloat(s.letterSpacing) < -.15 * size || parseFloat(s.wordSpacing) < -.3 * size || (many && parseFloat(s.lineHeight) < .8 * size);
    let i = 0;
    for (; node && !squeezed && i < text.length; i++) {
      range.setStart(node, i); range.setEnd(node, i + 1);
      const rects = [...range.getClientRects()];
      if ((text[i].trim() && !rects.some((r) => r.width > 0 && r.height > 0) && !/[\\p{M}\\p{Cs}\\p{Cf}]/u.test(text[i])) || rects.some((r) => r.width && (r.left < -1 || r.right > wide + 1 || r.bottom > high + 1))) break;
    }
    copy.remove();
    return i;
  };
  const fits = (e, text) => room(e, text) >= text.length;
  for (const e of body.querySelectorAll('textarea')) e.textContent = e.textContent.slice(0, room(e, e.textContent));
  for (const o of body.querySelectorAll('select option')) o.textContent = o.textContent.trim().slice(0, Math.max(1, room(o.closest('select'), o.textContent.trim())));
  // Names that hold a field and its label together are needed, but what they are called is not.
  const names = new Map(), renamed = (kind, name) => names.get(kind + name) ?? names.set(kind + name, kind + (1 + [...names.keys()].filter((k) => k[0] === kind).length)).get(kind + name);
  const wanted = new Set([...body.querySelectorAll('label[for]')].map((e) => e.getAttribute('for')));
  for (const e of body.querySelectorAll('*')) for (const { name, value } of [...e.attributes]) {
    if (name === 'class') { const known = value.split(/\\s+/).filter((c) => styled.has(c)).map((c) => c.slice(0, 32)); if (known.length) e.setAttribute(name, known.join(' ')); else e.removeAttribute(name); }
    else if (name === 'for' || (name === 'id' && wanted.has(value))) e.setAttribute(name, renamed('f', value));
    else if (name === 'name' && e.localName === 'input') e.setAttribute(name, renamed('g', value));
    else if (name === 'aria-label') { if (e.textContent.trim()) e.removeAttribute(name); else e.setAttribute(name, value.slice(0, 40)); }
    else if ((name === 'value' || name === 'placeholder') && e.matches('input:not([type=checkbox],[type=radio]),textarea')) {
      // Only these show what is typed. A date or a slider shows something else.
      const typed = e.localName === 'textarea' || /^(?:text|search|tel|email|url)$/.test(e.type), form = /^(?:number|range)$/.test(e.type) ? NUMBERS : e.type === 'color' ? /^#[0-9a-fA-F]{6}$/ : /^[\\dT:W.-]{1,25}$/;
      if (typed ? !fits(e, value) : name === 'value' ? !form.test(value) : e.type !== 'number' || !fits(e, value)) e.setAttribute(name, typed ? value.slice(0, room(e, value)) : '');
      if (!e.getAttribute(name)) e.removeAttribute(name);
    }
    // Only a week shows these names.
    else if (name === 'data-names' && e.dataset.draw !== 'week') e.removeAttribute(name);
    else if (!Object.hasOwn(FORM, name) || !FORM[name].test(value)) e.removeAttribute(name);
  }
  return body.innerHTML;
})()`;

/**
 * What a person could see of a drawing, as markup, what was put out of their sight, and what stands in the picture but
 * can't be read there. The build gets only the first:
 * it must never be asked for something that nobody agreed to, and text in a photo or a message can make an AI try that.
 * It takes the words out of the page, so it comes last.
 */
export async function onlySeen(
  page: Page,
  compare: <T>(code: string) => Promise<T>,
): Promise<{ html: string; unseen: string[]; lost: string[] }> {
  const { words, unseen, piles } = await page.evaluate<{ words: Box[][]; unseen: string[]; piles: number[][] }>(FIND);
  const shot = async () =>
    (await page.screenshot({ timeout: 5000, animations: 'disabled', scale: 'css' })).toString('base64');
  const before = await shot();
  const alone = new Map<number, boolean>();
  for (const pile of piles.slice(0, 6)) {
    await page.evaluate(ONLY(pile));
    const found = await compare<boolean[]>(
      COMPARE(
        before,
        await shot(),
        pile.map((i) => words[i]!),
      ),
    );
    pile.forEach((i, n) => alone.set(i, found[n]!));
  }
  for (const i of piles.slice(6).flat()) alone.set(i, false);
  await page.evaluate(ONLY([]));
  await page.evaluate(BLANK);
  const seen = words.length
    ? (await compare<boolean[]>(COMPARE(before, await shot(), words))).map(
        (found, i) => found && alone.get(i) !== false,
      )
    : [];
  const lost = await page.evaluate<string[]>(
    `[...new Set(${JSON.stringify(seen)}.flatMap((found, i) => (!found && seenWhere[i].due ? [seenWhere[i].node.data.trim().replace(/\\s+/g, ' ').slice(0, 60)] : [])))]`,
  );
  return { html: await page.evaluate<string>(KEEP(seen)), unseen, lost };
}
