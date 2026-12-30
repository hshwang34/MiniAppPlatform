import { z } from 'zod';
import { shownOnly } from '../browser/seen.ts';

/** Words that are only read. Shortening them loses nothing that anyone agreed to. A line of the app is not one of them. */
const READ_ONLY = new Set([
  'say',
  'description',
  'design',
  'idea',
  'ideas',
  'name',
  'title',
  'label',
  'detail',
  'question',
  'proof',
  'fixes',
  'thinks',
  'best',
  'worst',
  'missing',
  'same',
  'different',
]);
/** Lists of which any few will do. */
const ANY_FEW = new Set(['ideas']);

/** At most `most` characters, ending with a whole sentence or at least with a whole word. */
export function shortened(text: string, most: number): string {
  if (text.length <= most) return text;
  const cut = text.slice(0, most),
    sentence = Math.max(...['. ', '! ', '? '].map((end) => cut.lastIndexOf(end)));
  return sentence > most / 2 ? cut.slice(0, sentence + 1) : `${cut.slice(0, most - 1).replace(/\s+\S*$/, '')}…`;
}

const parsed = (text: string): unknown => {
  try {
    return shown(JSON.parse(text));
  } catch {
    return undefined;
  }
};

/** A copy without the signs that no screen shows. */
const shown = (value: unknown): unknown =>
  typeof value === 'string'
    ? shownOnly(value)
    : Array.isArray(value)
      ? value.map(shown)
      : value && typeof value === 'object'
        ? Object.fromEntries(Object.entries(value).map(([key, v]) => [key, shown(v)]))
        : value;

/**
 * Reads an answer, and mends mistakes in its form that have only one sensible meaning: a list written as text, one field
 * too many, `null` for "nothing", a description that is too long. Asking the AI again would cost a whole new drawing.
 * Whatever could change what is drawn or agreed goes back to it. `value` is then what was mended so far.
 */
export function fit<S extends z.ZodObject>(
  shape: S,
  input: unknown,
): { data: z.infer<S> } | { problem: string; value: unknown } {
  let value: unknown = shown(input);
  for (let round = 0; ; round++) {
    const read = shape.safeParse(value);
    if (read.success) return { data: read.data };
    const mended =
      round < 6 &&
      read.error.issues
        .map((issue) => {
          const path = issue.path as (string | number)[];
          if (!path.length) {
            if (issue.code === 'unrecognized_keys') {
              for (const key of issue.keys) delete (value as Record<string, unknown>)[key];
              return true;
            }
            const whole = typeof value === 'string' ? parsed(value) : undefined;
            if (!whole) return false;
            value = whole;
            return true;
          }
          const last = path.at(-1)!;
          const holder = path
            .slice(0, -1)
            .reduce<unknown>((at, key) => (at as Record<string | number, unknown> | undefined)?.[key], value) as
            | Record<string | number, unknown>
            | undefined;
          if (!holder) return false;
          const now = holder[last],
            field = path.findLast((key) => typeof key === 'string') as string;
          if (issue.code === 'unrecognized_keys') {
            for (const key of issue.keys) delete (now as Record<string, unknown>)[key];
            return true;
          }
          if (now === null && !Array.isArray(holder)) {
            delete holder[last];
            return true;
          }
          if (issue.code === 'invalid_type') {
            if (issue.expected === 'array' || issue.expected === 'object') {
              const inside = typeof now === 'string' ? parsed(now) : undefined;
              if (inside && typeof inside === 'object') {
                holder[last] = inside;
                return true;
              }
              if (issue.expected === 'array' && now && typeof now === 'object') {
                holder[last] = [now];
                return true;
              }
            }
            return false;
          }
          if (issue.code === 'too_big' && typeof now === 'string' && READ_ONLY.has(field)) {
            holder[last] = shortened(now.trim(), Number(issue.maximum));
            return true;
          }
          if (issue.code === 'too_big' && Array.isArray(now) && ANY_FEW.has(field)) {
            holder[last] = now.slice(0, Number(issue.maximum));
            return true;
          }
          if (issue.code === 'too_small' && Array.isArray(now) && !now.length && field === 'ideas') {
            delete holder[last];
            return true;
          }
          return false;
        })
        .some(Boolean);
    if (!mended) return { problem: z.prettifyError(read.error).slice(0, 2000), value };
  }
}
