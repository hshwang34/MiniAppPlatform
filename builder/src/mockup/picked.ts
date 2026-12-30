import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import { bare } from '../app/text.ts';
import type { Direction, Mockup } from './mockup.ts';

/** The screen that an idea's picture becomes. */
const FIRST = 'first';
/** What someone may want to change: words, controls, and whatever has a class. */
const PARTS = /^(?:main|h[1-6]|p|button|label|input|textarea|select|figure|ul|ol|li|blockquote)$/;

/** The one idea that these words name. Nothing when they name none, or several. */
export function named(ideas: Direction[], words: string): Direction | undefined {
  const heard = ` ${bare(words)} `;
  const found = ideas.filter(({ name }) => bare(name) && heard.includes(` ${bare(name)} `));
  return found.length > 1 ? found.find(({ name }) => heard === ` ${bare(name)} `) : found[0];
}

/** An idea as the beginning of a draft, so that nobody has to write it a second time. */
export const begun = ({ name, idea, look, css, html }: Direction): Mockup => ({
  name,
  description: idea,
  look,
  ...(css ? { css } : {}),
  screens: [{ id: FIRST, title: name, html: withIds(html) }],
});

/** Gives every part without an `id` one, such as "button-2", so that it can be changed alone. */
export function withIds(html: string): string {
  const open: { at: number; tag: string }[] = [];
  const taken = new Set<string>();
  const look = (nodes: DefaultTreeAdapterTypes.ChildNode[]) => {
    for (const node of nodes) {
      if (!('attrs' in node)) continue;
      const id = node.attrs.find((a) => a.name === 'id')?.value,
        at = node.sourceCodeLocation?.startOffset;
      if (id) taken.add(id);
      else if (id === undefined && at !== undefined)
        if (PARTS.test(node.tagName) || node.attrs.some((a) => a.name === 'class'))
          open.push({ at, tag: node.tagName });
      // The inside of a picture is no part of its own.
      if (node.tagName !== 'svg') look(node.childNodes);
    }
  };
  look(parseFragment(html, { sourceCodeLocationInfo: true }).childNodes);
  let written = '',
    from = 0;
  for (const { at, tag } of open) {
    let n = 1;
    while (taken.has(`${tag}-${n}`)) n++;
    taken.add(`${tag}-${n}`);
    const after = at + 1 + tag.length;
    written += `${html.slice(from, after)} id="${tag}-${n}"`;
    from = after;
  }
  return written + html.slice(from);
}
