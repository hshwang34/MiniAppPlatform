import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { fieldInside } from '../app/source.ts';
import { ICON_NAMES, INSTRUMENT_NAMES, type Limits } from './house.ts';
import { LETTERS, type Look } from './looks.ts';
import type { Mockup } from './mockup.ts';
import { isWhole, ownClass, split } from './tidy.ts';

/** Room for the rules of one more change. */
const CHANGE_CSS = 500;
/** Mistakes that can be found without drawing anything. What the version `before` has already is no reason to refuse a change to it. */
export function mistakes({
  before,
  limits,
  ...now
}: Pick<Mockup, 'screens' | 'css'> & { look?: Look; limits?: Limits; before?: Mockup }): string[] {
  if (!before || !limits) return found({ ...now, limits });
  const old = new Set(found({ ...before, limits }));
  return found({
    ...now,
    limits: { ...limits, ownCss: Math.max(limits.ownCss, (before.css ?? '').length + CHANGE_CSS) },
  }).filter((p) => !old.has(p));
}

function found({
  screens,
  css = '',
  look,
  limits,
}: Pick<Mockup, 'screens' | 'css'> & { look?: Look; limits?: Limits | undefined }): string[] {
  const own = look?.theme === 'own';
  const letters = own ? ['Instrument Sans', ...Object.values(LETTERS)] : [];
  // The phone doesn't have the fonts of this computer, so the app would look different from the draft.
  const strange = [...css.matchAll(own ? /[\s;{]font(?:-family)?\s*:\s*([^;}]+)/gi : /font-family\s*:\s*([^;}]+)/gi)]
    .map((m) => m[1]!.trim())
    .filter(
      (value) =>
        !/\binherit\b|var\(/i.test(value) && !letters.some((name) => value.toLowerCase().includes(name.toLowerCase())),
    );
  const ids = screens.map((s) => s.id);
  const inside = fieldInside(css);
  return [
    ...(screens.length ? [] : ['A mockup needs a screen.']),
    ...(isWhole(css) ? [] : ['The css is not whole: a bracket or a quote is missing. Send it again.']),
    ...(screens.length > 6 ? ['A mockup has at most 6 screens.'] : []),
    ...(css.length > 20_000 || screens.some((s) => s.html.length > 20_000)
      ? ['A screen or the CSS is longer than 20,000 characters.']
      : []),
    ...(strange.length
      ? [
          own
            ? `The phone doesn't have the letters in "${strange[0]!.slice(0, 60)}". It has ${letters.join(', ')}. Name one of them in font-family.`
            : 'Leave out font-family. The phone only has the letters of the theme.',
        ]
      : []),
    ...(/@(font-face|import)/i.test(css) ? ["The css can't load anything."] : []),
    ...(inside
      ? [
          `The css styles ${inside}, a part inside the browser's own date field. The phone builds that field from other parts, so it would look different there. Leave a date field as it is, or draw the day as a row or button with your own words: the build puts the phone's date field over it.`,
        ]
      : []),
    ...(new Set(ids).size < ids.length ? ['Give each screen its own id.'] : []),
    ...(own && limits ? offHouse(screens, css, limits) : []),
  ];
}

/** The app's own class names that are only ever used inside another object of its own: pieces of that object. */
function pieces(screens: { html: string }[]): Set<string> {
  const alone = new Set<string>(),
    inside = new Set<string>();
  const walk = (nodes: DefaultTreeAdapterTypes.ChildNode[], within?: string) => {
    for (const node of nodes) {
      if (!('attrs' in node)) continue;
      const own = [
        ...new Set(
          (node.attrs.find((a) => a.name === 'class')?.value ?? '')
            .split(/\s+/)
            .map((c) => /^x-[a-z0-9]+/i.exec(c)?.[0])
            .filter(Boolean),
        ),
      ] as string[];
      for (const name of own) if (name !== within) (within ? inside : alone).add(name);
      walk(node.childNodes, within ?? own[0]);
    }
  };
  for (const { html } of screens) walk(parseFragment(html).childNodes);
  return new Set([...inside].filter((name) => !alone.has(name)));
}

/** Where a drawing leaves the house style: more of its own than is allowed, or an instrument that doesn't exist. */
function offHouse(screens: { id: string; html: string }[], css: string, limits: Limits): string[] {
  const rules = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const selectors = [...rules.matchAll(/(?:^|})\s*([^{}@]+)\{/g)].flatMap((m) => split(m[1]!, ','));
  const foreign = selectors.filter((s) => !ownClass(s) && s !== ':root' && !/^(from|to|\d+%)$/.test(s));
  const named = new Set(selectors.map(ownClass).filter(Boolean)) as Set<string>;
  const worn = screens.flatMap((s) => [...s.html.matchAll(/class="([^"]*)"/g)].map((m) => m[1]!.split(/\s+/)));
  const onPart = (name: string) => {
    const uses = worn.filter((list) => list.some((c) => c === name || c.startsWith(`${name}-`)));
    return uses.length > 0 && uses.every((list) => list.some((c) => !c.startsWith('x-')));
  };
  const parts = pieces(screens);
  const changed = [...named].filter((name) => !parts.has(name) && onPart(name)),
    objects = new Set([...named].filter((name) => !changed.includes(name) && !parts.has(name)));
  const colors = new Set(
    (rules.match(/#[0-9a-f]{3,8}\b|\b(?:rgb|hsl|oklch)a?\([^)]*\)/gi) ?? []).map((c) => c.toLowerCase()),
  );
  const small = [...rules.matchAll(/font(?:-size)?\s*:[^;}]*?\b(\d+(?:\.\d+)?)px/gi)]
    .map((m) => Number(m[1]))
    .filter((px) => px < limits.smallestText);
  const unknown = screens
    .flatMap((s) => [...s.html.matchAll(/data-draw="([^"]*)"/g)].map((m) => m[1]!))
    .filter((name) => !INSTRUMENT_NAMES.includes(name));
  const noIcon = screens
    .flatMap((s) => [...s.html.matchAll(/data-icon="([^"]*)"/g)].map((m) => m[1]!))
    .filter((name) => !ICON_NAMES.includes(name));
  const loud = screens
    .filter((s) => (s.html.match(/class="[^"]*\b(?:hot|accent|mark)\b/g) ?? []).length > limits.accentsOnScreen)
    .map((s) => s.id);
  return [
    ...(foreign.length
      ? [
          `The css may only style the app's own objects, whose class names begin with "x-", and set --accent in :root. It can't restyle "${foreign[0]!.slice(0, 40)}". Use the parts as they are.`,
        ]
      : []),
    ...(objects.size > limits.ownObjects
      ? [
          `There are ${objects.size} objects of the app's own (${[...objects].join(', ')}). At most ${limits.ownObjects}. Something made of several pieces is one object when its pieces are inside it. Use the parts for the rest, or put your class on a part to change it.`,
        ]
      : []),
    ...(named.size > limits.ownNames
      ? [
          `The css styles ${named.size} class names of its own. At most ${limits.ownNames}, pieces included: the parts already do most of it.`,
        ]
      : []),
    ...(changed.length > limits.changedParts
      ? [
          `${changed.length} parts are changed (${changed.join(', ')}). At most ${limits.changedParts}: the app should still look like the house style.`,
        ]
      : []),
    ...(css.length > limits.ownCss
      ? [`The css is ${css.length} characters. At most ${limits.ownCss}: the parts already do most of it.`]
      : []),
    ...(colors.size > limits.ownColors
      ? [
          `The css names ${colors.size} colors (${[...colors].slice(0, 4).join(', ')}). At most ${limits.ownColors} besides the house style's own, which are var(--ink), var(--sheet), var(--sheet-2), var(--board), var(--accent) and var(--assist).`,
        ]
      : []),
    ...(small.length ? [`Text of ${small[0]}px is too small. Nothing under ${limits.smallestText}px.`] : []),
    ...(unknown.length ? [`There is no instrument "${unknown[0]}". There are ${INSTRUMENT_NAMES.join(', ')}.`] : []),
    ...(noIcon.length
      ? [
          `There is no icon "${noIcon[0]}". There are ${ICON_NAMES.join(', ')}. For anything else, draw a small svg with class="icon".`,
        ]
      : []),
    ...(loud.length
      ? [
          `Screen "${loud[0]}" has color in more than ${limits.accentsOnScreen} places. Color is a mark: keep the one that matters.`,
        ]
      : []),
  ];
}
