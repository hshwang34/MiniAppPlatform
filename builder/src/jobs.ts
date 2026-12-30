import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { showKit, TEMPLATE } from './kit.ts';
import { KIT, LISTING_FILE, WIDGET, type Source } from './source.ts';

/** The agents of a build in steps. Each has one job, its own instructions and its own files. */
export type Role = 'planner' | 'builder' | 'verifier' | 'finisher';

const TESTS = 'scenario.json';
/** The app's main drawing, which its screen and its widget both use. */
export const DRAWING = 'src/Drawing.tsx';
/** The one style file that belongs to the widget alone. */
export const WIDGET_CSS = 'src/widget.css';
const OF_FINISHER = [WIDGET, WIDGET_CSS, LISTING_FILE];

/** Which files are whose. Nothing belongs to two. */
export const OWNS: Record<Role, (path: string) => boolean> = {
  planner: () => false,
  builder: (path) => path !== TESTS && !OF_FINISHER.includes(path) && !path.startsWith(KIT),
  verifier: (path) => path === TESTS,
  finisher: (path) => OF_FINISHER.includes(path),
};

/** The parts of AGENT.md that a job needs, and the supplied files that are shown with it. */
const NEEDS: Record<Role, { parts: string[]; kit: string[] }> = {
  planner: { parts: ['What is never made', 'What mini-apps cannot do', 'Saving', 'Tools', 'What an app can use'], kit: [] },
  builder: { parts: ['What is never made', 'What mini-apps cannot do', 'Your files', 'Saving', 'Tools', 'What an app can use', 'The screen', 'app.json'], kit: ['host.ts', 'ui.tsx', 'draw.tsx', 'theme.css'] },
  verifier: { parts: ['What mini-apps cannot do', 'Saving', 'What an app can use', 'scenario.json'], kit: [] },
  finisher: { parts: ['The widget', 'listing.json'], kit: ['host.ts', 'draw.tsx', 'theme.css', 'widget.css'] },
};
/** These parts of WIDGET.md tell how to find a world that has nothing to do with the app. */
const NOT_OURS = /^(?:The character, never the same twice|1\. Find the world|Before calling it done)$/;

const TITLES: Record<Role, string> = { planner: 'Planner', builder: 'Builder', verifier: 'Verifier', finisher: 'Finisher' };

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

const jobs = async () => parts(await readFile(join(TEMPLATE, 'STEPS.md'), 'utf8'), '##');

/** The instructions for making a whole app, for an agent that draws the widget from the app's own drawing. */
export async function withOwnWidget(all: string): Promise<string> {
  const rules = (await jobs()).find((part) => part.title === 'The widget of an app')!.text;
  return all.replace(/^## The widget\n[\s\S]*?(?=^## |$(?![\s\S]))/m, (part) => `## The widget\n\n${rules}\n\n${ownWidget(part.replace(/^.*\n+/, ''))}\n\n`);
}

/** What an agent reads that writes the tests before the app. */
export const testingRules = async () => `## The tests come first\n\n${(await jobs()).find((part) => part.title === 'The tests come first')!.text}`;

/** What an agent reads that writes a technical plan before it writes an app. */
export const planningRules = async () => `## Your technical plan\n\n${(await jobs()).find((part) => part.title === 'Planning before writing')!.text}`;

/** What an agent reads that may try its unfinished app. */
export const tryingRules = async () => `## Trying one thing\n\n${(await jobs()).find((part) => part.title === 'Trying one thing')!.text}`;

/** What an agent reads: its job, then what it needs of `all`, the instructions for making a whole app. */
export async function jobInstructions(role: Role, all: string, kit: Source): Promise<string> {
  const steps = await jobs();
  const step = (title: string) => steps.find((part) => part.title === title)!.text;
  const known = parts(all, '##');
  const needed = NEEDS[role].parts.flatMap((title) => known.filter((part) => part.title === title));
  return [
    `${step(TITLES[role])}${role === 'finisher' ? `\n\n${step('The widget of an app')}` : ''}\n\n## For everyone\n\n${step('Everyone')}`,
    ...needed.map(({ title, text }) => `## ${title}\n\n${title === 'The widget' ? ownWidget(text) : text}`),
    ...(NEEDS[role].kit.length ? [`## The supplied files\n\n${showKit(kit, NEEDS[role].kit)}`] : []),
  ].join('\n\n') + '\n';
}
