import { type DefaultTreeAdapterTypes, parseFragment } from 'parse5';

type Node = DefaultTreeAdapterTypes.ChildNode;
export interface DrawnScreen {
  title: string;
  labels: string[];
}

const SCREEN = /^ Screen "[^"]*": (.*) $/s;
const words = (text: string) => text.replace(/\s+/g, ' ').trim();
const textOf = (node: Node): string =>
  'value' in node ? node.value : 'childNodes' in node ? node.childNodes.map(textOf).join(' ') : '';

/**
 * What a person would look for from a draft: the words on its headings and buttons, for each screen. Words with a
 * number in them are left out, because they come from example data and the app has its own.
 */
export function drawnScreens(html: string): DrawnScreen[] {
  const screens: DrawnScreen[] = [];
  const walk = (node: Node, top: boolean) => {
    if (node.nodeName === '#comment' && top) {
      const title = SCREEN.exec((node as DefaultTreeAdapterTypes.CommentNode).data)?.[1];
      if (title !== undefined) screens.push({ title, labels: [] });
      return;
    }
    if (!('tagName' in node)) return;
    const screen = screens.at(-1) ?? screens[screens.push({ title: '', labels: [] }) - 1]!;
    const attribute = (name: string) => node.attrs.find((a) => a.name === name)?.value;
    const label = /^h[1-3]$/.test(node.tagName)
      ? words(textOf(node))
      : node.tagName === 'button' || attribute('role') === 'button'
        ? words(attribute('aria-label') ?? textOf(node))
        : '';
    if (label.length > 1 && label.length <= 60 && !/\d/.test(label) && !screen.labels.includes(label))
      screen.labels.push(label);
    for (const child of node.childNodes) walk(child, false);
  };
  for (const node of parseFragment(html).childNodes) walk(node, true);
  return screens;
}

/** The class names that a style sheet has rules for. */
export const classesOf = (css: string): string[] => [
  ...new Set(
    [...css.replace(/\/\*[\s\S]*?\*\//g, '').matchAll(/\.(-?[_a-zA-Z][\w-]*)(?=[^{}]*\{)/g)].map((m) => m[1]!),
  ),
];
