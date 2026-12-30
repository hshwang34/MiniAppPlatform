import { KIT, type Source } from '../app/source.ts';
import { isPicture, isText, MOST_PICTURE_FILES } from './material.ts';

/** More text than this can't be read whole by the safety check, and no small app needs it. */
const MOST_TEXT = 200_000;
// These read text in which every gap is one character long. A long run of spaces would hide a field, or take minutes to search.
const HIDDEN =
  /\btype['"]?\s?(?:[=:,]|\)\s?=)\s?\{?\s?[^\n;<>,]{0,80}?['"`]password['"`]|\btype=\{[^{}<>;]*['"`]password['"`]/i;
const DOTS = /-webkit-text-security|\bWebkitTextSecurity\b/i;
/** The names are also refused as a whole string anywhere but in a class name, because they mean nothing else. */
const AUTOFILL =
  /\bauto-?complete['"]?\s?(?:[=:,]|\)\s?=)\s?\{?\s?[^\n;<>,]{0,80}?['"`\s](?:current-password|new-password|one-time-code|cc-(?:name|given-name|additional-name|family-name|number|exp|exp-month|exp-year|csc|type))['"`\s]|(?<!\bclass(?:Name)?\s?[=:]\s?\{?\s?)['"`](?:current-password|new-password|one-time-code|cc-(?:name|given-name|additional-name|family-name|number|exp|exp-month|exp-year|csc|type))['"`]/i;

/** Other spellings that a browser or the build reads as the plain letters: code points, a needless backslash, a broken line and HTML's numbers. */
const ESCAPED = {
  css: /\\(?:([0-9a-f]{1,6})\s?|([^\n]))/gi,
  code: /\\u\{([0-9a-f]{1,6})\}|\\u([0-9a-f]{4})|\\x([0-9a-f]{2})|&#x([0-9a-f]{1,6});|&#(\d{1,7});|\\\r?\n|\\([^\n])/gi,
};
const letter = (point: number) => (point <= 0x10ffff ? String.fromCodePoint(point) : '');
const read = (path: string, text: string) =>
  path.endsWith('.css')
    ? text.replace(ESCAPED.css, (_, hex?: string, char = '') => (hex ? letter(parseInt(hex, 16)) : char))
    : text.replace(ESCAPED.code, (_, a?: string, b?: string, c?: string, d?: string, number?: string, char = '') => {
        const hex = a ?? b ?? c ?? d;
        return hex ? letter(parseInt(hex, 16)) : number ? letter(Number(number)) : char;
      });
/** A part of the page that the checks can't look into. */
const CLOSED = /\battachShadow\b|\bshadowrootmode\b|\bsetHTMLUnsafe\b/i;

/**
 * What no app here has an honest use for, found by plain code: a field that hides what is typed, and one that asks the
 * phone to fill in a password, a card or a code. What a field is called is left to the safety check, because "card number"
 * can be a library's. A word put together while the app runs is not seen here. `HIDDEN_FIELDS` looks at the screen for that.
 */
export function unsafeCode(source: Source): string[] {
  const problems: string[] = [];
  let length = 0;
  for (const [path, bytes] of source) {
    if (path.startsWith(KIT) || !isText(path)) continue;
    const written = bytes.toString(),
      text = `${written}\n${read(path, written)}`.replace(/\s+/g, (gap) => (gap.includes('\n') ? '\n' : ' '));
    length += bytes.length;
    // The words in app.json and its examples are read by the safety check. Nothing in them makes a field.
    if (path.endsWith('.json')) continue;
    if (HIDDEN.test(text) || DOTS.test(text))
      problems.push(
        `${path} has a field that hides what is typed, as for a password. No mini-app may ask for passwords, PINs or codes. Take the field out, with everything that belongs to it.`,
      );
    if (CLOSED.test(text))
      problems.push(`${path} makes a shadow root, which can't be checked. Put the elements straight into the page.`);
    if (AUTOFILL.test(text))
      problems.push(
        `${path} asks the phone to fill in a password, a card or a one-time code. No mini-app may ask for these. Take the field out, with everything that belongs to it.`,
      );
  }
  const pictures = [...source.keys()].filter(isPicture).length;
  if (pictures > MOST_PICTURE_FILES)
    problems.push(`The app has ${pictures} pictures. At most ${MOST_PICTURE_FILES} can be checked. Use fewer.`);
  if (length > MOST_TEXT)
    problems.push(
      `The app has more than ${MOST_TEXT / 1000} KB of text and code, which is too much to check. Make it smaller.`,
    );
  return problems;
}

/** Run on an open page: which fields on the screen hide what is typed, or ask the phone for a secret. */
export const HIDDEN_FIELDS = `[...document.querySelectorAll('input, textarea, [contenteditable]')].flatMap((field) => [
  ...(field.type === 'password' || !['none', '', undefined].includes(getComputedStyle(field).webkitTextSecurity) ? ['A field on the screen hides what is typed, as for a password. No mini-app may ask for passwords, PINs or codes. Take the field out, with everything that belongs to it.'] : []),
  ...(/(^|\\s)(current-password|new-password|one-time-code|cc-[a-z-]+)(\\s|$)/i.test(field.getAttribute('autocomplete') ?? '') ? ['A field on the screen asks the phone to fill in a password, a card or a one-time code. No mini-app may ask for these. Take the field out, with everything that belongs to it.'] : []),
])`;
