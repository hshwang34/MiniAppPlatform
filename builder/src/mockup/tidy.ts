import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { ICON_NAMES, type Limits } from './house.ts';
import { LETTERS } from './looks.ts';

/** One rule, or a group such as `@media` with its rules inside. `body` is what stands between the braces. */
interface Rule { head: string; body: string; inside?: Rule[] }

/**
 * Takes a style sheet apart, or returns nothing when it isn't whole. A library for CSS would bring a hundred times as
 * much code, for rules that our own check has kept short and plain.
 */
function rulesOf(css: string): Rule[] | undefined {
  const rules: Rule[] = [];
  let start = 0, depth = 0, open = 0, quote = '';
  for (let i = 0; i < css.length; i++) {
    const c = css[i]!;
    if (quote) { if (c === '\\') i++; else if (c === quote) quote = ''; continue; }
    if (c === '"' || c === "'") quote = c;
    else if (c === '{' && !depth++) open = i;
    else if (c === '}') {
      if (--depth < 0) return undefined;
      if (depth) continue;
      const head = css.slice(start, open).trim(), body = css.slice(open + 1, i);
      const inside = /^@(media|supports|container|layer|scope)\b/i.test(head) ? rulesOf(body) : undefined;
      rules.push({ head, body, ...(inside ? { inside } : {}) });
      start = i + 1;
    } else if (c === ';' && !depth) {
      rules.push({ head: css.slice(start, i).trim(), body: '' });
      start = i + 1;
    }
  }
  return depth || quote || css.slice(start).trim() ? undefined : rules;
}

const written = (rules: Rule[]): string => rules.map((r) => (r.inside ? `${r.head}{${written(r.inside)}}` : `${r.head}{${r.body}}`)).join('\n');
/** Without its comments, and with each rule changed by `change`. A rule that is given back empty is left out. */
function each(css: string, change: (rule: Rule) => Rule | undefined): string {
  const rules = rulesOf(css.replace(/\/\*[\s\S]*?\*\//g, ''));
  if (!rules) return css;
  let changed = false;
  const go = (list: Rule[]): Rule[] => list.flatMap((rule) => {
    const next = rule.inside ? { ...rule, inside: go(rule.inside) } : change(rule);
    if (!next || (next.inside ? !next.inside.length : !next.body.trim())) { changed = true; return []; }
    if (next.head !== rule.head || next.body !== rule.body) changed = true;
    return [next];
  });
  const after = go(rules);
  return changed ? written(after) : css;
}

/** Split at commas or semicolons that stand in no brackets and no quotes. */
export const split = (text: string, at: ',' | ';') => {
  const parts = [''];
  let depth = 0, quote = '';
  for (const c of text) {
    if (quote) { if (c === quote) quote = ''; } else if (c === '"' || c === "'") quote = c; else if (c === '(') depth++; else if (c === ')') depth--;
    if (c === at && !depth && !quote) parts.push(''); else parts[parts.length - 1] += c;
  }
  return parts.map((p) => p.trim()).filter(Boolean);
};
const property = (declaration: string) => declaration.slice(0, declaration.indexOf(':')).trim().toLowerCase();

/** The app's own class that a selector needs, such as `x-card` for `.dark .x-card-hole`. Without one, it styles parts everywhere. */
export const ownClass = (selector: string): string | undefined => /\.(x-[a-z0-9]+)/i.exec(selector.replace(/:(not|has|is|where)\([^)]*\)/gi, ''))?.[1];

/** Leaves out what a later rule for the same thing says again. It looks exactly the same afterwards. */
export function compact(css: string): string {
  const later = new Map<string, Set<string>>();
  const rules = rulesOf(css.replace(/\/\*[\s\S]*?\*\//g, ''));
  if (!rules) return css;
  const go = (list: Rule[], where: string): Rule[] => list.reverse().flatMap((rule) => {
    if (rule.inside) { const inside = go(rule.inside, `${where}${rule.head}{`); return inside.length ? [{ ...rule, inside }] : []; }
    if (rule.head.startsWith('@') || /@keyframes/i.test(where) || rule.body.includes('{')) return [rule];
    const key = where + split(rule.head, ',').join(','), said = later.get(key) ?? new Set<string>();
    const kept = split(rule.body, ';').filter((d) => /!\s*important/i.test(d) || !said.has(property(d)));
    for (const d of kept) said.add(property(d));
    later.set(key, said);
    return kept.length ? [{ ...rule, body: kept.join(';') }] : [];
  }).reverse();
  return written(go(rules, ''));
}

/** Leaves out the rules for classes that are gone from the drawing. */
export function without(css: string, gone: Set<string>): string {
  if (!gone.size) return css;
  return each(css, (rule) => {
    if (rule.head.startsWith('@')) return rule;
    const all = split(rule.head, ','), kept = all.filter((s) => ![...s.matchAll(/\.([\w-]+)/g)].some((m) => gone.has(m[1]!)));
    return kept.length === all.length ? rule : kept.length ? { ...rule, head: kept.join(',') } : undefined;
  });
}

/** This many signs in quotes are a mark or a unit. More is a sentence. */
const SIGNS = 12;
const quoted = (text: string) => [...text.matchAll(/"([^"]*)"|'([^']*)'/g)].reduce((sum, m) => sum + (m[1] ?? m[2])!.length, 0);
/**
 * True for a declaration that could say something in words. A style sheet is no place for sentences: nobody sees them
 * there, and the build reads them. A picture inside a style sheet can hold words too.
 */
function tells(declaration: string): boolean {
  const name = property(declaration), value = declaration.slice(declaration.indexOf(':') + 1);
  if (/\burl\(\s*["']?(?!#)/i.test(value) || name.length > 40) return true;
  if (name === 'font' || name === 'font-family') return value.length > 160;
  if (quoted(value) > (name.startsWith('grid-template') || name === 'grid' ? 80 : SIGNS)) return true;
  const most = name.startsWith('--') ? 2 : /^(?:animation|transition|will-change|grid)/.test(name) ? 10 : 4;
  return Math.max(0, ...value.replace(/"[^"]*"|'[^']*'/g, ' 0 ').split(/[^a-zA-Z\s-]+/).map((run) => run.trim().split(/\s+/).filter(Boolean).length)) > most;
}

export const known = (font: string, own: boolean) => /\binherit\b|var\(/i.test(font) || (own && ['Instrument Sans', ...Object.values(LETTERS)].some((name) => font.toLowerCase().includes(name.toLowerCase())));

/**
 * Mends what a style sheet may not do, when leaving it out is the only answer: loading something, letters the phone
 * doesn't have, text that is too small, and rules for the ready parts as a whole.
 */
export function tidyCss(css: string, own: boolean, limits: Limits): string {
  return each(css, (rule) => {
    if (/^@(import|font-face|charset|namespace)\b/i.test(rule.head)) return undefined;
    if (rule.head.startsWith('@') || rule.body.includes('{')) return rule.body.split(/[;{}]/).some((d) => d.includes(':') && tells(d)) ? undefined : rule;
    const all = split(rule.head, ',').filter((s) => quoted(s) <= SIGNS);
    const kept = own ? all.filter((s) => ownClass(s) || s === ':root' || /^(from|to|\d+(\.\d+)?%)$/.test(s)) : all;
    if (!kept.length) return undefined;
    const before = split(rule.body, ';');
    const after = before.flatMap((declaration) => {
      const name = property(declaration), value = declaration.slice(declaration.indexOf(':') + 1).trim();
      if (tells(declaration)) return [];
      if (name === 'font-family') return known(value, own) ? [declaration] : [];
      if (!own || (name !== 'font' && name !== 'font-size')) return [declaration];
      const large = value.replace(/(^|\s)(\d+(?:\.\d+)?)px/i, (whole, space: string, px: string) => (Number(px) < limits.smallestText ? `${space}${limits.smallestText}px` : whole));
      const letters = name === 'font' && !known(large, own) ? large.replace(/(\d[\w.%]*(?:\s*\/\s*[\w.%]+)?)\s+[^\d]+$/, '$1 var(--sans)') : large;
      if (name === 'font' && !known(letters, own)) return [];
      return [letters === value ? declaration : `${name}:${letters}`];
    });
    return kept.length === all.length && after.every((d, i) => d === before[i]) && after.length === before.length ? rule : { ...rule, head: kept.join(','), body: after.join(';') };
  });
}

/** Other words for the icons there are. */
const SAME: Record<string, string> = {
  add: 'plus', new: 'plus', x: 'close', cross: 'close', cancel: 'close', done: 'check', tick: 'check', checkmark: 'check', left: 'back', 'arrow-left': 'back', 'chevron-left': 'back', arrow: 'forward', right: 'forward', next: 'forward',
  'arrow-right': 'forward', 'chevron-right': 'forward', chevron: 'forward', 'arrow-up': 'up', 'chevron-up': 'up', 'arrow-down': 'down', 'chevron-down': 'down', dots: 'more', hamburger: 'menu', find: 'search', cog: 'settings', gear: 'settings',
  pencil: 'edit', pen: 'edit', write: 'edit', delete: 'trash', bin: 'trash', remove: 'trash', image: 'photo', picture: 'photo', time: 'clock', timer: 'clock', date: 'calendar', person: 'user', profile: 'user', people: 'user', location: 'pin', map: 'pin', place: 'pin',
  lightning: 'bolt', water: 'drop', undo: 'refresh', repeat: 'refresh', reset: 'refresh', sparkle: 'spark', sparkles: 'spark', magic: 'spark', favorite: 'heart', love: 'heart', information: 'info', help: 'info', house: 'home', tiles: 'grid',
};
const SPOKEN: Record<string, string> = { plus: 'Add', minus: 'Less', check: 'Done', forward: 'Next', trash: 'Delete', mic: 'Voice', bell: 'Alerts', user: 'You', pin: 'Place', spark: 'Suggest', refresh: 'Again' };

type Node = DefaultTreeAdapterTypes.ChildNode;
type Element = DefaultTreeAdapterTypes.Element;
const isElement = (node: Node): node is Element => 'attrs' in node;
const words = (node: Node): string => ('value' in node && node.nodeName === '#text' ? (node as DefaultTreeAdapterTypes.TextNode).value : 'childNodes' in node ? node.childNodes.map(words).join(' ') : '');
const get = (e: Element, name: string) => e.attrs.find((a) => a.name === name)?.value;
const safe = (text: string) => text.replace(/\s+/g, ' ').trim().slice(0, 60).replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);

/**
 * Mends a screen where only one thing can be meant: an id that is used twice, an icon under another name, and a button or
 * tick that a screen reader could not name. `titles` are the screens it can lead to. Without them, it leads nowhere.
 */
export function tidyHtml(html: string, titles?: Map<string, string>): string {
  const edits: { from: number; to: number; text: string }[] = [];
  const ids = new Set<string>();
  const all: [Element, Element[]][] = [];
  const walk = (nodes: Node[], above: Element[]) => { for (const node of nodes) if (isElement(node)) { all.push([node, above]); walk(node.childNodes, [...above, node]); } };
  const root = parseFragment(html, { sourceCodeLocationInfo: true });
  walk(root.childNodes, []);
  // Notes in the markup are for nobody the person knows of.
  const notes = (nodes: Node[]): void => { for (const n of nodes) { const at = n.sourceCodeLocation; if (n.nodeName === '#comment' && at) edits.push({ from: at.startOffset, to: at.endOffset, text: '' }); else if ('childNodes' in n) notes(n.childNodes); } };
  notes(root.childNodes);
  const forIds = new Set(all.flatMap(([e]) => (e.tagName === 'label' ? [get(e, 'for')] : [])));
  const wordless = all.filter(([e, above]) => e.tagName === 'input' && get(e, 'type') === 'radio' && above.some((a) => a.tagName === 'label' && !words(a).trim())).map(([e]) => e);
  const taken = new Set(all.map(([e]) => get(e, 'id')));
  for (const [e, above] of all) {
    const at = e.sourceCodeLocation;
    const start = at && (at.startTag ?? at);
    if (!start) continue;
    const put = (name: string, value: string | undefined) => { const a = at.attrs?.[name]; if (a) edits.push({ from: a.startOffset, to: a.endOffset, text: value === undefined ? '' : `${name}="${value}"` }); };
    const id = get(e, 'id');
    if (id !== undefined) {
      if (ids.has(id)) {
        let n = 2;
        while (taken.has(`${id}-${n}`)) n++;
        taken.add(`${id}-${n}`);
        put('id', safe(`${id}-${n}`));
      }
      ids.add(id);
    }
    const icon = get(e, 'data-icon');
    if (icon !== undefined && !ICON_NAMES.includes(icon) && Object.hasOwn(SAME, icon)) put('data-icon', SAME[icon]!);
    if (!titles) put('data-go', undefined);
    // The person sees a picture and can't unfold it.
    if (e.tagName === 'details' && get(e, 'open') === undefined) edits.push({ from: start.startOffset + 8, to: start.startOffset + 8, text: ' open' });
    if (get(e, 'aria-label') || get(e, 'aria-labelledby') || get(e, 'title')) continue;
    let name: string | undefined;
    if (e.tagName === 'button') {
      const drawing = all.find(([other, over]) => over.includes(e) && get(other, 'data-icon'))?.[0];
      if (drawing && !words(e).trim()) {
        const shown = get(drawing, 'data-icon')!, real = SAME[shown] ?? shown;
        name = titles?.get(get(e, 'data-go') ?? '') ?? SPOKEN[real] ?? real[0]!.toUpperCase() + real.slice(1);
      }
    } else if ((e.tagName === 'select' || (e.tagName === 'input' && /^(checkbox|radio|range)$/.test(get(e, 'type') ?? ''))) && !above.some((a) => a.tagName === 'label') && !(id && forIds.has(id))) {
      name = above.length ? words(above.at(-1)!) : undefined;
    }
    if (wordless.includes(e)) {
      // One of several without words, such as a rating. The stars stand in the page from the last to the first.
      const group = wordless.filter((other) => get(other, 'name') === get(e, 'name')), nth = group.indexOf(e);
      name = `${above.some((a) => /\bstars\b/.test(get(a, 'class') ?? '')) ? group.length - nth : nth + 1} of ${group.length}`;
    }
    if (name?.trim()) edits.push({ from: start.startOffset + 1 + e.tagName.length, to: start.startOffset + 1 + e.tagName.length, text: ` aria-label="${safe(name)}"` });
  }
  return edits.sort((a, b) => b.from - a.from).reduce((text, { from, to, text: put }) => text.slice(0, from) + put + text.slice(to), html);
}
