import axe from 'axe-core';
import type { CDPSession, Page } from 'playwright';
import { HIDDEN_FIELDS } from '../safety/rules.ts';

/**
 * The accessibility rules every app must pass (D-026). They run beside the page in a world of their own, so
 * an app's code can't replace the functions they measure with.
 */
export class Inspector {
  private readonly cdp: CDPSession;
  private readonly world: number;

  private constructor(cdp: CDPSession, world: number) {
    this.cdp = cdp;
    this.world = world;
  }

  static async open(page: Page): Promise<Inspector> {
    const cdp = await page.context().newCDPSession(page);
    const { frameTree } = await cdp.send('Page.getFrameTree');
    const { executionContextId } = await cdp.send('Page.createIsolatedWorld', { frameId: frameTree.frame.id, worldName: 'checks' });
    return new Inspector(cdp, executionContextId);
  }

  private async run<T>(expression: string): Promise<T> {
    const { result, exceptionDetails } = await this.cdp.send('Runtime.evaluate', { expression, contextId: this.world, awaitPromise: true, returnByValue: true });
    if (exceptionDetails) throw new Error(`A layout check failed to run: ${exceptionDetails.exception?.description ?? exceptionDetails.text}`);
    return result.value as T;
  }

  /** Fields that hide what is typed or ask for a secret. Looked for outside the page's own code, which could answer for itself. */
  static async hiddenFields(page: Page): Promise<string[]> {
    const own = await Inspector.open(page);
    try {
      return await own.run<string[]>(HIDDEN_FIELDS);
    } finally {
      await own.cdp.detach().catch(() => {});
    }
  }

  /** Text contrast, names for screen readers and other common mistakes. */
  async accessibility(): Promise<string[]> {
    await this.run(`${axe.source}; undefined`);
    const violations = await this.run<{ help: string; impact: string; nodes: string[] }[]>(
      "axe.run(document, { resultTypes: ['violations'] }).then((r) => r.violations.map((v) => ({ help: v.help, impact: v.impact, nodes: v.nodes.map((n) => n.html) })))");
    return violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
      .map((v) => `${v.help}: ${v.nodes.slice(0, 2).map((n) => n.slice(0, 120)).join(' and ')}`);
  }

  /** Text that nobody can read: far below what the full check asks, so that only real mistakes count. */
  async faint(): Promise<string[]> {
    await this.run(`${axe.source}; undefined`);
    return this.run("axe.run(document, { runOnly: ['color-contrast'], resultTypes: ['violations'] }).then((r) => r.violations.flatMap((v) => v.nodes).filter((n) => n.any[0]?.data?.contrastRatio < 3).slice(0, 3).map((n) => n.html.slice(0, 120)))");
  }

  /** Width, control sizes, control outlines and anything cut off or covered. */
  async measure(): Promise<string[]> {
    await this.run(`(${still})()`);
    return this.run(`(${measure})()`);
  }

  /** Words that run into other words. */
  overlaps(): Promise<string[]> {
    return this.run(`(${overlaps})()`);
  }

  /** Doubles every text size, as the phone's largest setting does. */
  enlargeText(): Promise<void> {
    return this.run(`(${enlargeText})(2)`);
  }

  /** How bright the page's background is, from 0 to 1, or null if it is a picture. */
  brightness(): Promise<number | null> {
    return this.run(`(${brightness})()`);
  }

  /** Every text that is too pale, by the full rule: 4.5 to 1, and 3 to 1 for large text. */
  async pale(): Promise<string[]> {
    await this.run(`${axe.source}; undefined`);
    return this.run("axe.run(document, { runOnly: ['color-contrast'], resultTypes: ['violations'] }).then((r) => r.violations.flatMap((v) => v.nodes).slice(0, 3).map((n) => n.html.slice(0, 120)))");
  }

  /** What a widget page shows, and what is wrong with it as a picture for a tile. `large` is said after the text was doubled. */
  widget(large: boolean): Promise<WidgetLook> {
    return this.run(`(${widgetLook})(${large})`);
  }

  /** Movement that goes on although the person asked for none. */
  movement(): Promise<string[]> {
    return this.run(`(${movement})()`);
  }
}

/** A widget as the checks read it. */
export interface WidgetLook {
  problems: string[];
  /** The role and the spoken description of the outermost element. */
  role: string | null;
  label: string | null;
  /** The words that can be seen, piece by piece. Words that were dropped whole are not among them. */
  texts: string[];
  /** How many things are drawn. */
  shapes: number;
  /** Everything that is drawn, to tell two pictures apart. */
  drawn: string;
}

// The functions below run inside the browser, so they can't use anything from this file.

function widgetLook(large: boolean): WidgetLook {
  const found: string[] = [];
  const W = document.documentElement.clientWidth, H = document.documentElement.clientHeight;
  const root = document.querySelector('#root > *');
  const said = (text: string) => `"${text.trim().replace(/\s+/g, ' ').slice(0, 40)}"`;
  const shown = (e: Element) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true });
  if (!root) return { problems: [], role: null, label: null, texts: [], shapes: 0, drawn: '' };

  if (!large) {
    const box = root.getBoundingClientRect();
    if (box.left > 2 || box.top > 2 || box.right < W - 2 || box.bottom < H - 2) {
      found.push(`Its outermost element is ${Math.round(box.width)} by ${Math.round(box.height)} in a box of ${W} by ${H}. It fills its box: 100% wide and 100% high, with no fixed pixel sizes.`);
    }
  }
  const over = [document.documentElement.scrollWidth - W, document.documentElement.scrollHeight - H];
  if (over[0]! > 1 || over[1]! > 1) {
    const out = [...root.querySelectorAll('*')].filter((e) => shown(e) && (e.getBoundingClientRect().right > W + 1 || e.getBoundingClientRect().bottom > H + 1)).at(-1);
    found.push(`It leaves its box of ${W} by ${H}: it is ${over[0]! > 1 ? `${Math.round(over[0]!)}px too wide` : `${Math.round(over[1]!)}px too high`}${out ? `, because of ${out.tagName.toLowerCase()} ${said(out.getAttribute('aria-label') ?? out.textContent ?? '')}` : ''}. `
      + (large ? 'At twice the text size the drawing shrinks first, then the line goes. The one large reading stays, whole.' : 'Show less: the picture of the app, one large reading, at most one line.'));
  }

  // Every piece of text, also inside a drawing and where a screen reader is told to pass over it.
  interface Line { left: number; right: number; top: number; bottom: number }
  const pieces: { words: string; lines: Line[] }[] = [];
  const pen = new OffscreenCanvas(1, 1).getContext('2d')!;
  const walk = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let cut = 0, tiny = 0;
  while (walk.nextNode() && pieces.length < 200) {
    const node = walk.currentNode, parent = node.parentElement;
    const words = (node.nodeValue ?? '').trim().replace(/\s+/g, ' ');
    if (!parent || !words || parent.closest('title, desc, defs, symbol, style, script') || !shown(parent)) continue;
    const range = document.createRange();
    range.selectNodeContents(node);
    let rects = [...range.getClientRects()].filter((r) => r.width >= 1 && r.height >= 1);
    if (!rects.length && parent instanceof SVGElement) rects = [parent.getBoundingClientRect()].filter((r) => r.width >= 1 && r.height >= 1);
    // What can be seen of it: the box of the widget, made smaller by everything on the way up that cuts off.
    const clip: Line = { left: 0, top: 0, right: W, bottom: H };
    let ends = false;
    for (let box: Element | null = parent; box && box !== document.documentElement; box = box.parentElement) {
      const { overflowX, overflowY, textOverflow } = getComputedStyle(box);
      const edge = box.getBoundingClientRect();
      // Words that end with "…" are not cut through: that is how a long name ends.
      if (overflowX !== 'visible' && textOverflow === 'ellipsis') ends = true;
      if (overflowX !== 'visible') { clip.left = Math.max(clip.left, edge.left); clip.right = Math.min(clip.right, edge.right); }
      if (overflowY !== 'visible') { clip.top = Math.max(clip.top, edge.top); clip.bottom = Math.min(clip.bottom, edge.bottom); }
    }
    const lines: Line[] = [];
    let through = false;
    const style = getComputedStyle(parent);
    pen.font = `${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`;
    const ink = pen.measureText(words);
    const flat = !(parent instanceof SVGElement) && style.writingMode === 'horizontal-tb' && ink.actualBoundingBoxAscent > 0;
    for (const r of rects) {
      // Where the letters are. A line is higher than its letters, and its empty room may well be lost.
      const base = r.bottom - ink.fontBoundingBoxDescent;
      const top = flat ? Math.max(r.top, base - ink.actualBoundingBoxAscent) : r.top + r.height * 0.2;
      const bottom = flat ? Math.min(r.bottom, base + ink.actualBoundingBoxDescent) : r.bottom - r.height * 0.15;
      const wide = Math.min(r.right, clip.right) - Math.max(r.left, clip.left), high = Math.min(bottom, clip.bottom) - Math.max(top, clip.top);
      // A line that is out of sight altogether was dropped, which is allowed. One that is half there was cut through.
      if (wide < 1 || high < 1) continue;
      if ((!ends && r.width - wide > 2) || bottom - top - high > 1.5) through = true;
      lines.push({ left: Math.max(r.left, clip.left), right: Math.min(r.right, clip.right), top, bottom });
    }
    if (through && ++cut <= 2) {
      found.push(`The words ${said(words)} are cut through at an edge. `
        + (large ? 'At twice the text size, words may wrap or go, but none is cut through: let the line under the hero go first, and keep the label and the hero whole.' : 'Nothing is cut off in a widget, also not inside a drawing: make it fit, or leave it out.'));
    }
    if (!lines.length) continue;
    if (!large) {
      // Text inside a drawing is as large as the drawing makes it.
      const scale = parent instanceof SVGGraphicsElement ? Math.hypot(parent.getScreenCTM()?.b ?? 0, parent.getScreenCTM()?.d ?? 1) : 1;
      const size = parseFloat(getComputedStyle(parent).fontSize) * scale;
      if (size < 11.5 && ++tiny <= 2) found.push(`The words ${said(words)} are ${Math.round(size * 10) / 10}px high. No text in a widget is under 12, also not inside a drawing.`);
    }
    pieces.push({ words, lines });
  }
  let crossed = 0;
  for (const [i, a] of pieces.entries()) {
    for (const b of pieces.slice(i + 1)) {
      if (crossed >= 2 || a.words === b.words) continue;
      const meet = a.lines.some((x) => b.lines.some((y) => Math.min(x.right, y.right) - Math.max(x.left, y.left) > 3 && Math.min(x.bottom, y.bottom) - Math.max(x.top, y.top) > 3));
      if (meet && ++crossed) found.push(`The words ${said(a.words)} run into ${said(b.words)}. ${large ? 'At twice the text size the drawing shrinks first, then the line under the hero goes.' : 'Give each its own place, with empty room between them.'}`);
    }
  }

  // Outside its pieces a widget is cut away, so nothing may stand there.
  const seen = (x: number, y: number) => document.elementsFromPoint(Math.min(Math.max(x, 1), W - 1), Math.min(Math.max(y, 1), H - 1)).includes(root);
  if (root.querySelector('[data-piece]')) {
    const out = pieces.find((p) => p.lines.some((l) => !seen(l.left + 1, l.top + 1) || !seen(l.right - 1, l.top + 1) || !seen(l.left + 1, l.bottom - 1) || !seen(l.right - 1, l.bottom - 1)));
    if (out) found.push(`The words ${said(out.words)} reach past the piece they stand in, where the widget is cut away. ${large ? 'At twice the text size they need a smaller share of it, or go.' : 'Keep words well inside a round piece: its corners are not there.'}`);
  }

  const presses = [...root.querySelectorAll('button[data-press]')].filter(shown);
  for (const [i, button] of presses.entries()) {
    const box = button.getBoundingClientRect(), name = said(button.getAttribute('aria-label') ?? button.textContent ?? '');
    if (box.width < 47.5 || box.height < 47.5) found.push(`The button ${name} is ${Math.round(box.width)} by ${Math.round(box.height)}. A finger needs 48 by 48: give the button that size, also where what is drawn in it is smaller.`);
    if (box.left < -1 || box.top < -1 || box.right > W + 1 || box.bottom > H + 1 || !seen((box.left + box.right) / 2, (box.top + box.bottom) / 2)) found.push(`The button ${name} is partly outside the widget${large ? ' at twice the text size' : ''}.`);
    if (!large && !(button.getAttribute('aria-label') ?? '').trim()) found.push(`The button ${name} has no aria-label. Say what it does, such as "Add a glass".`);
    for (const other of presses.slice(i + 1)) {
      const b = other.getBoundingClientRect();
      if (Math.min(box.right, b.right) - Math.max(box.left, b.left) > 1 && Math.min(box.bottom, b.bottom) - Math.max(box.top, b.top) > 1) found.push(`The button ${name} lies over ${said(other.getAttribute('aria-label') ?? '')}. Each needs its own place.`);
    }
  }
  if (!large && presses.length > 4) found.push(`It has ${presses.length} buttons. The phone's home screen takes at most 4, and one is best.`);
  if (!large && presses.reduce((sum, b) => sum + b.getBoundingClientRect().width * b.getBoundingClientRect().height, 0) > W * H * 0.75) found.push('Its buttons cover nearly all of it. A tap beside them opens the app, so leave room for one.');

  const controls = [...root.querySelectorAll('button, a[href], input, select, textarea, summary, [onclick], [contenteditable], [tabindex]:not([tabindex="-1"]), [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=slider], [role=textbox]')].filter((e) => !e.matches('button[data-press]'));
  if (root.matches('button, a[href], [onclick], [tabindex]:not([tabindex="-1"])')) controls.unshift(root);
  if (controls.length) {
    const first = controls[0]!;
    found.push(`It has ${controls.length === 1 ? 'a control' : `${controls.length} controls`}: ${first.tagName.toLowerCase()} ${said(first.getAttribute('aria-label') ?? first.textContent ?? '')}. A widget has no fields or links, and its only controls are \`<button data-press="name">\`, which run \`press(name)\` of src/Widget.tsx. A tap anywhere else opens the app.`);
  }
  const scrolls = [root, ...root.querySelectorAll('*')].find((e) => /auto|scroll/.test(getComputedStyle(e).overflowX + getComputedStyle(e).overflowY) && (e.scrollHeight > e.clientHeight + 1 || e.scrollWidth > e.clientWidth + 1));
  if (scrolls) found.push(`Something in it scrolls: ${scrolls.tagName.toLowerCase()} ${said(scrolls.textContent ?? '')}. A widget is a picture. Show the one thing, and count or pick the next where there is more.`);
  const moving = document.getAnimations().filter((a) => a.playState === 'running' && Number(a.effect?.getComputedTiming().endTime ?? 0) > 1000);
  if (moving.length) found.push('Something in it keeps moving. Nothing moves in a widget: its picture is taken once, and it stands still until something is saved.');

  const shapes = [...root.querySelectorAll('*')].filter((e) => shown(e) && e.getBoundingClientRect().width >= 1 && e.getBoundingClientRect().height >= 1 && !e.closest('defs, symbol')).length;
  return { problems: found, role: root.getAttribute('role'), label: root.getAttribute('aria-label'), texts: pieces.map((p) => p.words), shapes, drawn: root.outerHTML };
}

function overlaps(): string[] {
  const pen = new OffscreenCanvas(1, 1).getContext('2d')!;
  const texts: { words: string; box: { left: number; right: number; top: number; bottom: number } }[] = [];
  const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  while (walk.nextNode() && texts.length < 400) {
    const parent = walk.currentNode.parentElement!;
    const words = walk.currentNode.nodeValue!.trim().replace(/\s+/g, ' ');
    if (!words || parent.closest('svg, select, [aria-hidden=true]') || !parent.checkVisibility({ opacityProperty: true, visibilityProperty: true })) continue;
    const style = getComputedStyle(parent);
    pen.font = `${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`;
    const ink = pen.measureText(words);
    // A line is taller than its letters, so large letters may well reach into the next line's empty room.
    const flat = style.writingMode === 'horizontal-tb';
    const range = document.createRange();
    range.selectNodeContents(walk.currentNode);
    for (const line of range.getClientRects()) {
      if (line.width < 3 || line.height < 3) continue;
      const base = line.bottom - ink.fontBoundingBoxDescent;
      texts.push({ words, box: flat ? { left: line.left, right: line.right, top: base - ink.actualBoundingBoxAscent, bottom: base + ink.actualBoundingBoxDescent } : { left: line.left + line.width * .2, right: line.right - line.width * .2, top: line.top, bottom: line.bottom } });
    }
  }
  const found = new Set<string>();
  for (const [i, a] of texts.entries()) {
    for (const b of texts.slice(i + 1)) {
      if (a.words === b.words || found.size >= 3) continue;
      const wide = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left);
      const high = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (wide > 3 && high > 3) found.add(`The words "${a.words.slice(0, 40)}" run into "${b.words.slice(0, 40)}".`);
    }
  }
  return [...found];
}

function measure(): string[] {
  const found: string[] = [];
  const name = (e: Element) => `${e.tagName.toLowerCase()} "${(e.getAttribute('aria-label') ?? e.textContent ?? '').trim().replace(/\s+/g, ' ').slice(0, 40)}"`;
  const shown = (e: Element) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && e.getClientRects().length > 0;
  const width = document.documentElement.clientWidth;

  if (document.documentElement.scrollWidth > width + 1) {
    const wide = [...document.body.querySelectorAll('*')].filter((e) => shown(e) && e.getBoundingClientRect().right > width + 1);
    found.push(`The page is ${document.documentElement.scrollWidth - width}px wider than the screen${wide.length ? `, because of ${name(wide.at(-1)!)}` : ''}.`);
  }

  // Text cut off by a box that can't scroll. A 1px box is how text for screen readers is hidden.
  const texts = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  let cut = 0;
  while (texts.nextNode() && cut < 3) {
    const parent = texts.currentNode.parentElement!;
    if (!texts.currentNode.nodeValue!.trim() || !shown(parent) || parent.closest('select, svg, [aria-hidden=true]')) continue;
    const range = document.createRange();
    range.selectNodeContents(texts.currentNode);
    const text = range.getBoundingClientRect();
    for (let box: Element | null = parent; box && box !== document.body; box = box.parentElement) {
      const { overflowX, overflowY } = getComputedStyle(box);
      const edge = box.getBoundingClientRect();
      if (edge.width <= 2 || edge.height <= 2) break;
      const stops = (o: string) => o === 'hidden' || o === 'clip';
      if ((stops(overflowX) && (text.right > edge.right + 2 || text.left < edge.left - 2)) || (stops(overflowY) && (text.bottom > edge.bottom + 4 || text.top < edge.top - 4))) {
        cut++;
        found.push(`The text of ${name(parent)} is cut off.`);
        break;
      }
      if (/auto|scroll/.test(overflowX + overflowY)) break;
    }
  }

  const pixel = new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true })!;
  const rgba = (color: string) => {
    pixel.clearRect(0, 0, 1, 1);
    pixel.fillStyle = color;
    pixel.fillRect(0, 0, 1, 1);
    return [...pixel.getImageData(0, 0, 1, 1).data];
  };
  const light = ([r, g, b]: number[]) => {
    const part = (v: number) => ((v /= 255) <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
    return 0.2126 * part(r!) + 0.7152 * part(g!) + 0.0722 * part(b!);
  };
  const contrast = (a: number[], b: number[]) => (Math.max(light(a), light(b)) + 0.05) / (Math.min(light(a), light(b)) + 0.05);
  const behind = (start: Element | null) => {
    for (let e = start; e; e = e.parentElement) {
      const color = rgba(getComputedStyle(e).backgroundColor);
      if (color[3]! > 250) return color;
    }
    return matchMedia('(prefers-color-scheme: dark)').matches ? [18, 18, 18] : [255, 255, 255];
  };

  const controls = 'button, a[href], input:not([type=hidden]), select, textarea, summary, [tabindex]:not([tabindex="-1"]), [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=menuitem], [role=option]';
  let small = 0, covered = 0, faint = 0;
  // A dialog that the browser itself holds in front makes everything behind it unreachable on purpose, until it closes.
  const modal = [...document.querySelectorAll('dialog:modal')].filter(shown).at(-1);
  const { scrollX, scrollY } = window;
  for (const [i, target] of [...document.querySelectorAll(controls)].filter(shown).entries()) {
    const label = target.closest('label') ?? (target instanceof HTMLInputElement && /^(checkbox|radio)$/.test(target.type) ? target.labels?.[0] : undefined);
    const box = (label ?? target).getBoundingClientRect();
    if ((box.width < 47.5 || box.height < 47.5) && ++small <= 5) {
      found.push(`${name(target)} is ${Math.round(box.width)} by ${Math.round(box.height)}. Controls need at least 48 by 48.`);
    }

    if (i < 60 && covered < 3 && (!modal || modal.contains(target))) {
      (label ?? target).scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
      const now = (label ?? target).getBoundingClientRect();
      const top = document.elementFromPoint(now.x + now.width / 2, now.y + now.height / 2);
      if (!top || !(target.contains(top) || label?.contains(top) || top.contains(target))) {
        covered++;
        found.push(`${name(target)} can't be tapped, because ${top ? `${name(top)} covers it` : 'it is off the screen'}.`);
      }
    }

    // A field needs an edge or a fill that stands out. Buttons have readable words, which are checked as text.
    if (target.matches('input:not([type=checkbox], [type=radio], [type=range], [type=color], [type=file]), select, textarea') && faint < 3) {
      const style = getComputedStyle(target);
      const outside = behind(target.parentElement);
      const edge = (['Top', 'Bottom'] as const).some((side) => parseFloat(style[`border${side}Width`]) >= 1 && style[`border${side}Style`] !== 'none'
        && contrast(rgba(style[`border${side}Color`]), outside) >= 3);
      if (!edge && contrast(behind(target), outside) < 3) {
        faint++;
        found.push(`The edge of ${name(target)} is too pale. It needs a contrast of 3 to 1.`);
      }
    }
  }
  window.scrollTo({ left: scrollX, top: scrollY, behavior: 'instant' });
  return found;
}

/**
 * A button may get smaller while a finger is on it, as in our own designs, so nothing is measured right after a tap.
 * A change that never ends is measured as it is.
 */
async function still(): Promise<void> {
  const until = performance.now() + 1500;
  const moves = () => !!document.querySelector('button:active, a:active, label:active, summary:active, [role]:active') || document.getAnimations().some((a) => a instanceof CSSTransition && a.playState === 'running');
  for (let quiet = 0; quiet < 2 && performance.now() < until;) {
    quiet = moves() ? 0 : quiet + 1;
    await new Promise((done) => setTimeout(done, 40));
  }
}

function enlargeText(times: number) {
  const sizes = [...document.body.querySelectorAll<HTMLElement | SVGElement>('*')].map((e) => {
    const { fontSize, lineHeight } = getComputedStyle(e);
    return [e, parseFloat(fontSize), parseFloat(lineHeight)] as const;
  });
  // Read first and written after, so that no size is doubled twice.
  for (const [e, size, line] of sizes) {
    e.style.setProperty('font-size', `${size * times}px`, 'important');
    if (line) e.style.setProperty('line-height', `${line * times}px`, 'important');
  }
}

function brightness(): number | null {
  const pixel = new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true })!;
  const seen: number[] = [];
  for (const x of [0.02, 0.5, 0.98]) {
    for (const y of [0.02, 0.5, 0.98]) {
      for (let e: Element | null = document.elementFromPoint(x * innerWidth, y * innerHeight); ; e = e.parentElement) {
        const style = e && getComputedStyle(e);
        if (style && style.backgroundImage !== 'none') break;
        pixel.clearRect(0, 0, 1, 1);
        pixel.fillStyle = style ? style.backgroundColor : 'white';
        pixel.fillRect(0, 0, 1, 1);
        const [r, g, b, a] = pixel.getImageData(0, 0, 1, 1).data;
        if (a! > 250) { seen.push((0.2126 * r! + 0.7152 * g! + 0.0722 * b!) / 255); break; }
        if (!e) break;
      }
    }
  }
  return seen.length ? seen.reduce((sum, v) => sum + v, 0) / seen.length : null;
}

function movement(): string[] {
  const moving = document.getAnimations().filter((a) => a.playState === 'running' && Number(a.effect?.getComputedTiming().endTime ?? 0) > 100);
  return moving.length ? [`${moving.length === 1 ? 'Something moves' : `${moving.length} things move`} although the phone asks for no motion.`] : [];
}
