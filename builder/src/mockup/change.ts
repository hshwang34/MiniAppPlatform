import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';
import type { z } from 'zod';
import { lookOf } from './looks.ts';
import type { Mockup } from './mockup.ts';
import type { changeShape, step } from './shapes.ts';
import { compact, without } from './tidy.ts';

/** Applies a change, or says what is wrong with it. Everything it doesn't name stays exactly as it was. */
export function change(
  base: Mockup,
  {
    name = base.name,
    description,
    parts = [],
    addScreens = [],
    removeScreens = [],
    css,
    wholeCss,
    theme,
    color,
  }: Omit<z.infer<typeof changeShape>, 'say' | 'from' | 'ideas' | 'learned'>,
): Mockup | string[] {
  const screens = new Map(base.screens.map((s) => [s.id, s]));
  const problems: string[] = [];
  for (const [i, step] of parts.entries()) {
    const on = screens.get(step.screen);
    const next = on ? place(on.html, step) : { problem: `there is no screen "${step.screen}"` };
    if ('problem' in next) problems.push(`Step ${i + 1}: ${next.problem}.`);
    else screens.set(step.screen, { ...on!, html: next.html });
  }
  for (const id of removeScreens) if (!screens.delete(id)) problems.push(`There is no screen "${id}" to remove.`);
  if (problems.length) return problems;
  // One that is there already was meant to take its place.
  for (const s of addScreens) screens.set(s.id, s);
  const now = [...screens.values()],
    worn = wornIn(now);
  // Rules only ever get added, so what nothing wears any more would fill the space for good.
  const left = wholeCss ?? without(base.css ?? '', new Set([...wornIn(base.screens)].filter((c) => !worn.has(c))));
  const all = [left, css].filter(Boolean).join('\n');
  const look = theme ? lookOf(theme, color) : { ...base.look, ...(color ? { color } : {}) };
  return {
    name,
    description,
    look,
    ...(base.design ? { design: base.design } : {}),
    screens: now,
    ...(all ? { css: all.length > LONG_CSS ? compact(all) : all } : {}),
  };
}

/** From this length on, a style sheet is written together. */
const LONG_CSS = 1500;
/** The app's own class names in these screens. */
const wornIn = (screens: { html: string }[]) =>
  new Set(
    screens
      .flatMap((s) =>
        [...s.html.matchAll(/\bclass\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/g)].flatMap((m) =>
          (m[1] ?? m[2] ?? m[3])!.split(/\s+/),
        ),
      )
      .filter((c) => c.startsWith('x-')),
  );

/** A part that takes another's place without a name gets the old one, so it can be changed again. */
function named(html: string, id: string): string {
  const roots = parseFragment(html, { sourceCodeLocationInfo: true }).childNodes.filter((n) => 'attrs' in n);
  const has = (nodes: DefaultTreeAdapterTypes.ChildNode[]): boolean =>
    nodes.some((n) => 'attrs' in n && (n.attrs.some((a) => a.name === 'id' && a.value === id) || has(n.childNodes)));
  const first = roots[0],
    at = first?.sourceCodeLocation?.startOffset;
  if (!first || at === undefined || has(roots) || first.attrs.some((a) => a.name === 'id')) return html;
  const after = at + 1 + first.tagName.length;
  return `${html.slice(0, after)} id="${id}"${html.slice(after)}`;
}

function place(
  html: string,
  { screen, part, do: how, html: text }: z.infer<typeof step>,
): { html: string } | { problem: string } {
  if (how !== 'remove' && !text?.trim()) return { problem: `"${how}" needs the new html, or "remove" was meant` };
  const found: DefaultTreeAdapterTypes.Element[] = [];
  const look = (nodes: DefaultTreeAdapterTypes.ChildNode[]) => {
    for (const node of nodes) {
      if (!('attrs' in node)) continue;
      if (node.attrs.some((a) => a.name === 'id' && a.value === part)) found.push(node);
      look(node.childNodes);
    }
  };
  look(parseFragment(html, { sourceCodeLocationInfo: true }).childNodes);
  if (found.length !== 1)
    return {
      problem: found.length
        ? `the screen "${screen}" has ${found.length} parts called "${part}"`
        : `there is no part "${part}" in the screen "${screen}"`,
    };
  const at = found[0]!.sourceCodeLocation;
  if (!at) return { problem: `the part "${part}" can't be changed alone, so replace what is around it` };
  if (how === 'end' && !at.endTag)
    return { problem: `the part "${part}" can't hold anything, or its end tag is missing` };
  const [start, end] = {
    replace: [at.startOffset, at.endOffset],
    remove: [at.startOffset, at.endOffset],
    before: [at.startOffset, at.startOffset],
    after: [at.endOffset, at.endOffset],
    end: [at.endTag?.startOffset ?? 0, at.endTag?.startOffset ?? 0],
  }[how] as [number, number];
  return {
    html:
      html.slice(0, start) + (how === 'remove' ? '' : how === 'replace' ? named(text!, part) : text!) + html.slice(end),
  };
}
