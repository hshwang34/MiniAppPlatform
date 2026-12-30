import { fieldInside } from '../app/source.ts';
import { ICON_NAMES, INSTRUMENT_NAMES, type Limits } from './house.ts';
import { LETTERS, type Look } from './looks.ts';
import type { Mockup } from './mockup.ts';
import { isWhole } from './tidy.ts';

/** Mistakes that can be found without drawing anything. What the version `before` has already is no reason to refuse a change to it. */
export function mistakes({
  before,
  limits,
  ...now
}: Pick<Mockup, 'screens' | 'css'> & { look?: Look; limits?: Limits; before?: Mockup }): string[] {
  if (!before || !limits) return found({ ...now, limits });
  const old = new Set(found({ ...before, limits }));
  return found({ ...now, limits }).filter((p) => !old.has(p));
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
    ...(own && limits ? offHouse(screens) : []),
  ];
}

/** What a drawing asks for that doesn't exist, so nothing would be drawn in its place. */
function offHouse(screens: { id: string; html: string }[]): string[] {
  const unknown = screens
    .flatMap((s) => [...s.html.matchAll(/data-draw="([^"]*)"/g)].map((m) => m[1]!))
    .filter((name) => !INSTRUMENT_NAMES.includes(name));
  const noIcon = screens
    .flatMap((s) => [...s.html.matchAll(/data-icon="([^"]*)"/g)].map((m) => m[1]!))
    .filter((name) => !ICON_NAMES.includes(name));
  return [
    ...(unknown.length ? [`There is no instrument "${unknown[0]}". There are ${INSTRUMENT_NAMES.join(', ')}.`] : []),
    ...(noIcon.length
      ? [
          `There is no icon "${noIcon[0]}". There are ${ICON_NAMES.join(', ')}. For anything else, draw a small svg with class="icon".`,
        ]
      : []),
  ];
}
