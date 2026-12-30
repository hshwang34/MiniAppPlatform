import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { TEMPLATE } from '../app/kit.ts';

/** The app's main drawing, which its screen and its widget both use. */
export const DRAWING = 'src/Drawing.tsx';
/** The one style file that belongs to the widget alone. */
export const WIDGET_CSS = 'src/widget.css';
/** These parts of WIDGET.md tell how to find a world that has nothing to do with the app. */
const NOT_OURS = /^(?:The character, never the same twice|1\. Find the world|Before calling it done)$/;

/** A text as its parts, by their headings of this level. */
const parts = (text: string, mark: string) => text.split(new RegExp(`^${mark} (?=\\S)`, 'm')).slice(1).map((part) => {
  const end = part.indexOf('\n');
  return { title: part.slice(0, end).trim(), text: part.slice(end + 1).trim() };
});

/** The widget's part, without what only holds for a widget that is a world of its own. */
function ownWidget(text: string): string {
  const [before = ''] = text.split(/^### /m, 1);
  const kept = parts(text, '###').filter(({ title }) => !NOT_OURS.test(title));
  return [before.replace(/^- `world` says.*\n/m, '').trim(), ...kept.map((part) => `### ${part.title}\n\n${part.text.replace(/^10\. It says which world[\s\S]*$/m, '').trim()}`)].join('\n\n');
}

const jobs = async () => parts(await readFile(join(TEMPLATE, 'BUILD.md'), 'utf8'), '##');

/** The instructions for making a whole app, for an agent that draws the widget from the app's own drawing. */
export async function withOwnWidget(all: string): Promise<string> {
  const rules = (await jobs()).find((part) => part.title === 'The widget of an app')!.text;
  return all.replace(/^## The widget\n[\s\S]*?(?=^## |$(?![\s\S]))/m, (part) => `## The widget\n\n${rules}\n\n${ownWidget(part.replace(/^.*\n+/, ''))}\n\n`);
}

/** What an agent reads that writes the tests before the app. */
export const testingRules = async () => `## The tests come first\n\n${(await jobs()).find((part) => part.title === 'The tests come first')!.text}`;
