import { KIT, type Source } from '../source.ts';
import { isText } from './material.ts';

/** More text than this can't be read whole by the safety check, and no small app needs it. */
const MOST_TEXT = 300_000;
const HIDDEN = /\btype['"]?\s*(?:[=:,]|\)\s*=)[^\n;<>]{0,80}?['"`]password['"`]/i;
const DOTS = /-webkit-text-security|\bWebkitTextSecurity\b/i;
const AUTOFILL = /['"`\s](?:current-password|new-password|one-time-code|cc-(?:name|given-name|additional-name|family-name|number|exp|exp-month|exp-year|csc|type))['"`\s]/i;

/**
 * What no app here has an honest use for, found by plain code: a field that hides what is typed, and one that asks the
 * phone to fill in a password, a card or a code. What a field is called is left to the safety check, because "card number"
 * can be a library's.
 */
export function unsafeCode(source: Source): string[] {
  const problems: string[] = [];
  let length = 0;
  for (const [path, bytes] of source) {
    if (path.startsWith(KIT) || !isText(path)) continue;
    const text = bytes.toString();
    length += text.length;
    if (HIDDEN.test(text) || DOTS.test(text)) problems.push(`${path} has a field that hides what is typed, as for a password. No mini-app may ask for passwords, PINs or codes. Take the field out, with everything that belongs to it.`);
    if (AUTOFILL.test(text)) problems.push(`${path} asks the phone to fill in a password, a card or a one-time code. No mini-app may ask for these. Take the field out, with everything that belongs to it.`);
  }
  if (length > MOST_TEXT) problems.push(`The app has more than ${MOST_TEXT / 1000} KB of text and code, which is too much to check. Make it smaller.`);
  return problems;
}
