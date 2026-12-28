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
  measure(): Promise<string[]> {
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

  /** Movement that goes on although the person asked for none. */
  movement(): Promise<string[]> {
    return this.run(`(${movement})()`);
  }
}

// The functions below run inside the browser, so they can't use anything from this file.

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
