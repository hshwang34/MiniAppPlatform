import { KIT, type Source } from '../source.ts';
import { isPicture, isText, MOST_PICTURE_FILES } from './material.ts';

/** More text than this can't be read whole by the safety check, and no small app needs it. */
const MOST_TEXT = 300_000;
const HIDDEN = /\btype['"]?\s*(?:[=:,]|\)\s*=)[^\n;<>]{0,80}?['"`]password['"`]/i;
const DOTS = /-webkit-text-security|\bWebkitTextSecurity\b/i;
const AUTOFILL = /['"`\s](?:current-password|new-password|one-time-code|cc-(?:name|given-name|additional-name|family-name|number|exp|exp-month|exp-year|csc|type))['"`\s]/i;

/** The same letters written as code points, which a browser reads as the letters themselves. */
const ESCAPED = { css: /\\([0-9a-f]{1,6})\s?/gi, code: /\\u\{([0-9a-f]{1,6})\}|\\u([0-9a-f]{4})|\\x([0-9a-f]{2})/gi };
const read = (path: string, text: string) => text.replace(path.endsWith('.css') ? ESCAPED.css : ESCAPED.code, (_, ...hex: unknown[]) => {
  const point = parseInt(hex.slice(0, 3).find((h) => typeof h === 'string') as string, 16);
  return point <= 0x10ffff ? String.fromCodePoint(point) : '';
});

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
    const written = bytes.toString(), text = read(path, written);
    length += written.length;
    if (HIDDEN.test(text) || DOTS.test(text)) problems.push(`${path} has a field that hides what is typed, as for a password. No mini-app may ask for passwords, PINs or codes. Take the field out, with everything that belongs to it.`);
    if (AUTOFILL.test(text)) problems.push(`${path} asks the phone to fill in a password, a card or a one-time code. No mini-app may ask for these. Take the field out, with everything that belongs to it.`);
  }
  const pictures = [...source.keys()].filter(isPicture).length;
  if (pictures > MOST_PICTURE_FILES) problems.push(`The app has ${pictures} pictures. At most ${MOST_PICTURE_FILES} can be checked. Use fewer.`);
  if (length > MOST_TEXT) problems.push(`The app has more than ${MOST_TEXT / 1000} KB of text and code, which is too much to check. Make it smaller.`);
  return problems;
}

/** Run on an open page: which fields on the screen hide what is typed, or ask the phone for a secret. */
export const HIDDEN_FIELDS = `[...document.querySelectorAll('input, textarea, [contenteditable]')].flatMap((field) => [
  ...(field.type === 'password' || !['none', '', undefined].includes(getComputedStyle(field).webkitTextSecurity) ? ['A field on the screen hides what is typed, as for a password. No mini-app may ask for passwords, PINs or codes. Take the field out, with everything that belongs to it.'] : []),
  ...(/(^|\\s)(current-password|new-password|one-time-code|cc-[a-z-]+)(\\s|$)/i.test(field.getAttribute('autocomplete') ?? '') ? ['A field on the screen asks the phone to fill in a password, a card or a one-time code. No mini-app may ask for these. Take the field out, with everything that belongs to it.'] : []),
])`;
