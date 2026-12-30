import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { ICON_NAMES, type Limits } from './house.ts';
import { LETTERS } from './looks.ts';

/** One rule, or a group such as `@media` with its rules inside. `body` is what stands between the braces. */
interface Rule {
  head: string;
  body: string;
  inside?: Rule[];
}

/**
 * Takes a style sheet apart, or returns nothing when it isn't whole. A library for CSS would bring a hundred times as
 * much code, for rules that our own check has kept short and plain.
 */
function rulesOf(css: string): Rule[] | undefined {
  const rules: Rule[] = [];
  let start = 0,
    depth = 0,
    open = 0,
    quote = '';
  for (let i = 0; i < css.length; i++) {
    const c = css[i]!;
    if (quote) {
      if (c === '\\') i++;
      else if (c === quote) quote = '';
      continue;
    }
    if (c === '"' || c === "'") quote = c;
    else if (c === '{' && !depth++) open = i;
    else if (c === '}') {
      if (--depth < 0) return undefined;
      if (depth) continue;
      const head = css.slice(start, open).trim(),
        body = css.slice(open + 1, i);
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

const written = (rules: Rule[]): string =>
  rules.map((r) => (r.inside ? `${r.head}{${written(r.inside)}}` : `${r.head}{${r.body}}`)).join('\n');
/** Without its comments, and with each rule changed by `change`. A rule that is given back empty is left out. */
function each(css: string, change: (rule: Rule) => Rule | undefined): string {
  const rules = rulesOf(css.replace(/\/\*[\s\S]*?\*\//g, ''));
  if (!rules) return css;
  let changed = false;
  const go = (list: Rule[]): Rule[] =>
    list.flatMap((rule) => {
      const next = rule.inside ? (speaks(rule.head) ? undefined : { ...rule, inside: go(rule.inside) }) : change(rule);
      if (!next || (next.inside ? !next.inside.length : !next.body.trim())) {
        changed = true;
        return [];
      }
      if (next.head !== rule.head || next.body !== rule.body) changed = true;
      return [next];
    });
  const after = go(rules);
  return changed ? written(after) : css;
}

/** Split at commas or semicolons that stand in no brackets and no quotes. */
export const split = (text: string, at: ',' | ';') => {
  const parts = [''];
  let depth = 0,
    quote = '';
  for (const c of text) {
    if (quote) {
      if (c === quote) quote = '';
    } else if (c === '"' || c === "'") quote = c;
    else if (c === '(') depth++;
    else if (c === ')') depth--;
    if (c === at && !depth && !quote) parts.push('');
    else parts[parts.length - 1] += c;
  }
  return parts.map((p) => p.trim()).filter(Boolean);
};
const property = (declaration: string) => declaration.slice(0, declaration.indexOf(':')).trim().toLowerCase();

/** Leaves out what a later rule for the same thing says again. It looks exactly the same afterwards. */
export function compact(css: string): string {
  const later = new Map<string, Set<string>>();
  const rules = rulesOf(css.replace(/\/\*[\s\S]*?\*\//g, ''));
  if (!rules) return css;
  const go = (list: Rule[], where: string): Rule[] =>
    list
      .reverse()
      .flatMap((rule) => {
        if (rule.inside) {
          const inside = go(rule.inside, `${where}${rule.head}{`);
          return inside.length ? [{ ...rule, inside }] : [];
        }
        if (rule.head.startsWith('@') || /@keyframes/i.test(where) || rule.body.includes('{')) return [rule];
        const key = where + split(rule.head, ',').join(','),
          said = later.get(key) ?? new Set<string>();
        const kept = split(rule.body, ';').filter((d) => /!\s*important/i.test(d) || !said.has(property(d)));
        for (const d of kept) said.add(property(d));
        later.set(key, said);
        return kept.length ? [{ ...rule, body: kept.join(';') }] : [];
      })
      .reverse();
  return written(go(rules, ''));
}

/** Leaves out the rules for classes that are gone from the drawing. */
export function without(css: string, gone: Set<string>): string {
  if (!gone.size) return css;
  return each(css, (rule) => {
    if (rule.head.startsWith('@')) return rule;
    const all = split(rule.head, ','),
      kept = all.filter((s) => ![...s.matchAll(/\.([\w-]+)/g)].some((m) => gone.has(m[1]!)));
    return kept.length === all.length ? rule : kept.length ? { ...rule, head: kept.join(',') } : undefined;
  });
}

/** This many signs in quotes are a mark or a unit. More is a sentence. */
const SIGNS = 12;
const quoted = (text: string) =>
  [...text.matchAll(/"([^"]*)"|'([^']*)'/g)].reduce((sum, m) => sum + (m[1] ?? m[2])!.length, 0);
const FUNCTIONS = new Set(
  (
    'var calc min max clamp env attr counter rgb rgba hsl hsla oklch oklab lab lch color color-mix light-dark linear-gradient radial-gradient conic-gradient repeating-linear-gradient repeating-radial-gradient repeating-conic-gradient ' +
    'translate translatex translatey translatez translate3d scale scalex scaley rotate rotatex rotatey rotatez skew skewx skewy matrix perspective cubic-bezier steps linear minmax repeat fit-content circle ellipse inset polygon blur brightness contrast drop-shadow grayscale invert opacity saturate sepia hue-rotate'
  ).split(' '),
);
const TAGS = new Set(
  'a abbr article aside b blockquote br button caption code dd del details dialog div dl dt em fieldset figcaption figure footer h1 h2 h3 h4 h5 h6 header hr i img input ins label legend li main mark menu meter nav ol option output p pre progress q s section select small span strong sub summary sup table tbody td textarea tfoot th thead time tr u ul svg circle ellipse g line path polygon polyline rect text tspan from to'.split(
    ' ',
  ),
);
const PSEUDO = new Set(
  'root hover active focus focus-visible focus-within checked disabled enabled empty first-child last-child only-child nth-child nth-last-child first-of-type last-of-type nth-of-type only-of-type not is where has before after placeholder-shown first-line first-letter marker selection open target required optional valid invalid backdrop -webkit-slider-thumb -webkit-slider-runnable-track -webkit-scrollbar -webkit-details-marker -webkit-progress-bar -webkit-progress-value -webkit-meter-bar -webkit-meter-optimum-value'.split(
    ' ',
  ),
);
const wordsIn = (text: string) => text.match(/[a-z]{2,}/gi)?.length ?? 0;

/**
 * True for a declaration that could say something in words. A style sheet is no place for sentences: nobody sees them
 * there, and the build reads them. A picture inside a style sheet can hold words too.
 */
function tells(declaration: string): boolean {
  const at = declaration.indexOf(':'),
    name = property(declaration),
    value = declaration.slice(at + 1);
  if (
    at < 0 ||
    !/^-{0,2}[a-z][a-z0-9-]*$/.test(name) ||
    wordsIn(name) > (name.startsWith('--') ? 2 : 5) ||
    value.length > 600 ||
    /\burl\(\s*["']?(?!#)/i.test(value)
  )
    return true;
  if (name === 'font' || name === 'font-family') return value.length > 160;
  const areas = name.startsWith('grid-template') || name === 'grid',
    plain = value.replace(/"[^"]*"|'[^']*'/g, ' ');
  if (
    quoted(value) > (areas ? 80 : SIGNS) ||
    (value.match(/[^\x00-\x7f]/g)?.filter((c) => areas || /\p{L}/u.test(c)).length ?? 0) > (areas ? 0 : 2) ||
    /["'\\]|[^\x00-\x7f]/.test(plain)
  )
    return true;
  if (
    [...plain.matchAll(/([a-z-][\w-]*)\(/gi)].some((m) => !FUNCTIONS.has(m[1]!.toLowerCase())) ||
    [...plain.matchAll(/--([\w-]+)/g)].some((m) => wordsIn(m[1]!) > 2 || m[1]!.length > 24)
  )
    return true;
  const own = plain
    .replace(/--[\w-]+/g, ' ')
    .replace(/[a-z-][\w-]*\(/gi, ' ')
    .replace(/#[0-9a-f]{3,8}\b|-?[\d.]+(?:e-?\d+)?[a-z%]*/gi, ' ');
  return (
    wordsIn(own) >
    (name.startsWith('--') ? 2 : /^(?:animation|transition|will-change|grid|background|mask)/.test(name) ? 12 : 5)
  );
}

/** True when a selector or the start of a group names something that isn't there, which could be a sentence. */
function speaks(head: string): boolean {
  if (head.length > 300 || quoted(head) > SIGNS || /\\|[^\x00-\x7f]/.test(head)) return true;
  if (/^@keyframes\b/i.test(head)) return !/^@keyframes\s+[\w-]{1,32}$/i.test(head);
  if (head.startsWith('@'))
    return (
      !/^@(?:media|supports|container|layer|scope|property)\b/i.test(head) ||
      wordsIn(
        head.replace(
          /\b(?:prefers|reduced|motion|color|scheme|min|max|width|height|and|not|only|screen|dark|light|reduce|media|orientation|portrait|landscape)\b/gi,
          '',
        ),
      ) > 2
    );
  if (
    [...head.matchAll(/[.#]([\w-]+)/g)].some((m) => m[1]!.length > 32 || wordsIn(m[1]!) > 4) ||
    [...head.matchAll(/::?([a-z-]+)/gi)].some((m) => !PSEUDO.has(m[1]!.toLowerCase()))
  )
    return true;
  const names =
    head
      .replace(/\[[^\]]*\]/g, ' ')
      .replace(/::?[a-z-]+/gi, ' ')
      .replace(/[.#][\w-]+/g, ' ')
      .match(/[a-z][\w-]*/gi) ?? [];
  return (
    names.some((n) => !TAGS.has(n.toLowerCase()) && !/^(?:n|odd|even|of)$/i.test(n)) ||
    [...head.matchAll(/\[([^\]]*)\]/g)].some((m) => wordsIn(m[1]!) > 3)
  );
}

/** True when anything inside a group, such as `@keyframes`, could say something. */
const anySays = (body: string): boolean => {
  const inside = body.includes('{') ? rulesOf(body) : undefined;
  return inside
    ? inside.some((r) => split(r.head, ',').some(speaks) || anySays(r.body))
    : body.includes('{') || split(body, ';').some(tells);
};

/** Whether we can read a style sheet to its end. What we can't read, a browser would still make something of. */
export const isWhole = (css: string) => !!rulesOf(css.replace(/\/\*[\s\S]*?\*\//g, ''));

export const known = (font: string, own: boolean) =>
  /\binherit\b|var\(/i.test(font) ||
  (own &&
    ['Instrument Sans', ...Object.values(LETTERS)].some((name) => font.toLowerCase().includes(name.toLowerCase())));

/** The parts our sheet holds in place, and the properties that hold them. A design gives them any look, and leaves them where they are. */
const HELD = /\.(?:nav|dock|toast|scrim|sheet|bar)(?![\w-])[^\s>+~]*$/;
const HOLDS = new Set(['position', 'inset', 'top', 'right', 'bottom', 'left', 'z-index', 'margin-top']);
/** A finger needs this many pixels. */
const FINGER = 44;
const tapped = (selector: string, taps: Set<string>) => {
  const last = selector.split(/[\s>+~]+/).pop() ?? '';
  return /^button(?![\w-])/i.test(last) || [...last.matchAll(/\.([\w-]+)/g)].some((m) => taps.has(m[1]!));
};

/**
 * Mends what a style sheet may not do, when leaving it out is the only answer: loading something, letters the phone
 * doesn't have, text that is too small, moving a part that is held in place, and a button too small for a finger.
 * `taps` are the class names that buttons wear.
 */
export function tidyCss(css: string, own: boolean, limits: Limits, taps = new Set<string>()): string {
  return each(css, (rule) => {
    if (/^@(import|font-face|charset|namespace)\b/i.test(rule.head)) return undefined;
    if (rule.head.startsWith('@') || rule.body.includes('{'))
      return speaks(rule.head) || anySays(rule.body) ? undefined : rule;
    const all = split(rule.head, ',').filter((s) => !speaks(s));
    if (!all.length) return undefined;
    const held = own && all.some((s) => HELD.test(s)),
      small = own && all.some((s) => tapped(s, taps));
    const before = split(rule.body, ';');
    const after = before.flatMap((declaration) => {
      const name = property(declaration),
        value = declaration.slice(declaration.indexOf(':') + 1).trim();
      if (tells(declaration)) return [];
      if (held && HOLDS.has(name)) return [];
      if (
        small &&
        /^(?:min-|max-)?height$/.test(name) &&
        Number(/^(\d+(?:\.\d+)?)px$/.exec(value)?.[1] ?? FINGER) < FINGER
      )
        return [];
      if (name === 'font-family') return known(value, own) ? [declaration] : [];
      if (!own || (name !== 'font' && name !== 'font-size')) return [declaration];
      const large = value.replace(/(^|\s)(\d+(?:\.\d+)?)px/i, (whole, space: string, px: string) =>
        Number(px) < limits.smallestText ? `${space}${limits.smallestText}px` : whole,
      );
      const letters =
        name === 'font' && !known(large, own)
          ? large.replace(/(\d[\w.%]*(?:\s*\/\s*[\w.%]+)?)\s+[^\d]+$/, '$1 var(--sans)')
          : large;
      if (name === 'font' && !known(letters, own)) return [];
      return [letters === value ? declaration : `${name}:${letters}`];
    });
    return all.length === split(rule.head, ',').length &&
      after.every((d, i) => d === before[i]) &&
      after.length === before.length
      ? rule
      : { ...rule, head: all.join(','), body: after.join(';') };
  });
}

/** Other words for the icons there are. */
const SAME: Record<string, string> = {
  add: 'plus',
  new: 'plus',
  x: 'close',
  cross: 'close',
  cancel: 'close',
  done: 'check',
  tick: 'check',
  checkmark: 'check',
  left: 'back',
  'arrow-left': 'back',
  'chevron-left': 'back',
  arrow: 'forward',
  right: 'forward',
  next: 'forward',
  'arrow-right': 'forward',
  'chevron-right': 'forward',
  chevron: 'forward',
  'arrow-up': 'up',
  'chevron-up': 'up',
  'arrow-down': 'down',
  'chevron-down': 'down',
  dots: 'more',
  hamburger: 'menu',
  find: 'search',
  cog: 'settings',
  gear: 'settings',
  pencil: 'edit',
  pen: 'edit',
  write: 'edit',
  delete: 'trash',
  bin: 'trash',
  remove: 'trash',
  image: 'photo',
  picture: 'photo',
  time: 'clock',
  timer: 'clock',
  date: 'calendar',
  person: 'user',
  profile: 'user',
  people: 'user',
  location: 'pin',
  map: 'pin',
  place: 'pin',
  lightning: 'bolt',
  water: 'drop',
  undo: 'refresh',
  repeat: 'refresh',
  reset: 'refresh',
  sparkle: 'spark',
  sparkles: 'spark',
  magic: 'spark',
  favorite: 'heart',
  love: 'heart',
  information: 'info',
  help: 'info',
  house: 'home',
  tiles: 'grid',
};
const SPOKEN: Record<string, string> = {
  plus: 'Add',
  minus: 'Less',
  check: 'Done',
  forward: 'Next',
  trash: 'Delete',
  mic: 'Voice',
  bell: 'Alerts',
  user: 'You',
  pin: 'Place',
  spark: 'Suggest',
  refresh: 'Again',
};

type Node = DefaultTreeAdapterTypes.ChildNode;
type Element = DefaultTreeAdapterTypes.Element;
const isElement = (node: Node): node is Element => 'attrs' in node;
const words = (node: Node): string =>
  'value' in node && node.nodeName === '#text'
    ? (node as DefaultTreeAdapterTypes.TextNode).value
    : 'childNodes' in node
      ? node.childNodes.map(words).join(' ')
      : '';
const get = (e: Element, name: string) => e.attrs.find((a) => a.name === name)?.value;
const safe = (text: string) =>
  text
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 60)
    .replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);

/**
 * Mends a screen where only one thing can be meant: an id that is used twice, an icon under another name, and a button or
 * tick that a screen reader could not name. `titles` are the screens it can lead to. Without them, it leads nowhere.
 */
export function tidyHtml(html: string, titles?: Map<string, string>): string {
  const edits: { from: number; to: number; text: string }[] = [];
  const ids = new Set<string>();
  const all: [Element, Element[]][] = [];
  const walk = (nodes: Node[], above: Element[]) => {
    for (const node of nodes)
      if (isElement(node)) {
        all.push([node, above]);
        walk(node.childNodes, [...above, node]);
      }
  };
  const root = parseFragment(html, { sourceCodeLocationInfo: true });
  walk(root.childNodes, []);
  // Notes in the markup are for nobody the person knows of.
  const notes = (nodes: Node[]): void => {
    for (const n of nodes) {
      const at = n.sourceCodeLocation;
      if (n.nodeName === '#comment' && at) edits.push({ from: at.startOffset, to: at.endOffset, text: '' });
      else if ('childNodes' in n) notes(n.childNodes);
    }
  };
  notes(root.childNodes);
  const forIds = new Set(all.flatMap(([e]) => (e.tagName === 'label' ? [get(e, 'for')] : [])));
  const wordless = all
    .filter(
      ([e, above]) =>
        e.tagName === 'input' &&
        get(e, 'type') === 'radio' &&
        above.some((a) => a.tagName === 'label' && !words(a).trim()),
    )
    .map(([e]) => e);
  const taken = new Set(all.map(([e]) => get(e, 'id')));
  for (const [e, above] of all) {
    const at = e.sourceCodeLocation;
    const start = at && (at.startTag ?? at);
    if (!start) continue;
    const put = (name: string, value: string | undefined) => {
      const a = at.attrs?.[name];
      if (a)
        edits.push({ from: a.startOffset, to: a.endOffset, text: value === undefined ? '' : `${name}="${value}"` });
    };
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
    if (e.tagName === 'details' && get(e, 'open') === undefined)
      edits.push({ from: start.startOffset + 8, to: start.startOffset + 8, text: ' open' });
    if (get(e, 'aria-label') || get(e, 'aria-labelledby') || get(e, 'title')) continue;
    let name: string | undefined;
    if (e.tagName === 'button') {
      const drawing = all.find(([other, over]) => over.includes(e) && get(other, 'data-icon'))?.[0];
      if (drawing && !words(e).trim()) {
        const shown = get(drawing, 'data-icon')!,
          real = SAME[shown] ?? shown;
        name = titles?.get(get(e, 'data-go') ?? '') ?? SPOKEN[real] ?? real[0]!.toUpperCase() + real.slice(1);
      }
    } else if (
      (e.tagName === 'select' || (e.tagName === 'input' && /^(checkbox|radio|range)$/.test(get(e, 'type') ?? ''))) &&
      !above.some((a) => a.tagName === 'label') &&
      !(id && forIds.has(id))
    ) {
      name = above.length ? words(above.at(-1)!) : undefined;
    }
    if (wordless.includes(e)) {
      // One of several without words, such as a rating. The stars stand in the page from the last to the first.
      const group = wordless.filter((other) => get(other, 'name') === get(e, 'name')),
        nth = group.indexOf(e);
      name = `${above.some((a) => /\bstars\b/.test(get(a, 'class') ?? '')) ? group.length - nth : nth + 1} of ${group.length}`;
    }
    if (name?.trim())
      edits.push({
        from: start.startOffset + 1 + e.tagName.length,
        to: start.startOffset + 1 + e.tagName.length,
        text: ` aria-label="${safe(name)}"`,
      });
  }
  return edits
    .sort((a, b) => b.from - a.from)
    .reduce((text, { from, to, text: put }) => text.slice(0, from) + put + text.slice(to), html);
}
