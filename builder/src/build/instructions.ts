import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { showKit, TEMPLATE } from '../app/kit.ts';
import { WIDGET, type Source } from '../app/source.ts';
import { worldList } from '../app/worlds.ts';
import { technicalText, type Technical } from './technical.ts';

/** The app's main drawing, which its screen and its widget both use. */
export const DRAWING = 'src/Drawing.tsx';
/** The one style file that belongs to the widget alone. */
export const WIDGET_CSS = 'src/widget.css';
/** These parts of WIDGET.md tell how to find a world that has nothing to do with the app. */
const NOT_OURS = /^(?:The character, never the same twice|1\. Find the world|Before calling it done)$/;

/** A text as its parts, by their headings of this level. */
const parts = (text: string, mark: string) =>
  text
    .split(new RegExp(`^${mark} (?=\\S)`, 'm'))
    .slice(1)
    .map((part) => {
      const end = part.indexOf('\n');
      return { title: part.slice(0, end).trim(), text: part.slice(end + 1).trim() };
    });

/** The widget's part, without what only holds for a widget that is a world of its own. */
function ownWidget(text: string): string {
  const [before = ''] = text.split(/^### /m, 1);
  const kept = parts(text, '###').filter(({ title }) => !NOT_OURS.test(title));
  return [
    before.replace(/^- `world` says.*\n/m, '').trim(),
    ...kept.map((part) => `### ${part.title}\n\n${part.text.replace(/^10\. It says which world[\s\S]*$/m, '').trim()}`),
  ].join('\n\n');
}

const jobs = async () => parts(await readFile(join(TEMPLATE, 'BUILD.md'), 'utf8'), '##');

/** The instructions for making a whole app, for an agent that draws the widget from the app's own drawing. */
async function withOwnWidget(all: string): Promise<string> {
  const rules = (await jobs()).find((part) => part.title === 'The widget of an app')!.text;
  return all.replace(
    /^## The widget\n[\s\S]*?(?=^## |$(?![\s\S]))/m,
    (part) => `## The widget\n\n${rules}\n\n${ownWidget(part.replace(/^.*\n+/, ''))}\n\n`,
  );
}

/** What an agent reads that writes the tests before the app. */
const testingRules = async () =>
  `## The tests come first\n\n${(await jobs()).find((part) => part.title === 'The tests come first')!.text}`;

/** Every app uses these, so they are in the instructions. Reading them would cost the same and take longer. */
const SHOWN = ['host.ts', 'ui.tsx', 'draw.tsx', 'theme.css', 'widget.css'];

/** Everything the agent is told before the request: `guide` is AGENT.md, with what this build adds to it. */
export async function instructionsFor(
  guide: string,
  kit: Source,
  { ownWidget, testsFirst }: { ownWidget: boolean; testsFirst: boolean },
): Promise<string> {
  return [
    ownWidget ? await withOwnWidget(guide) : guide,
    ...(testsFirst ? [await testingRules()] : []),
    `## The supplied files\n\n${showKit(kit, SHOWN)}\n`,
  ].join('\n\n');
}

/** The request of a try that goes on from tests which an earlier one had handed in. */
export const requestAfterTests = (request: string, technical: Technical) => `${request}

The tests for this were locked in an earlier try that broke off. Read app.json and scenario.json, list the files, see which are written, and go on from there.
${technicalText(technical)}`;

/** `again`: what the agent should know of its last repair, when that one achieved nothing. */
export const repairRequest = (problems: string, again: string) =>
  `${again}The final check found problems. Fix them:\n${problems}`;

/** What the agent is asked for once the app is done. */
export const widgetRequest = (has: boolean, picture: boolean, taken: string[]) =>
  [
    `The app is done and passed every check. Now ${has ? 'bring its widget up to date with it' : 'make its widget'}, in ${WIDGET}, as "The widget" in your instructions says.`,
    picture
      ? "The picture is the app's first screen as it is now. The widget is not that screen made small. It shows the same one answer, as a thing of its own."
      : '',
    has ? 'If the widget is still right, leave it as it is and stop. If only its data changed, keep its world.' : '',
    `First find its world. This is the library:\n${worldList()}`,
    taken.length
      ? `This person's other widgets already are: ${taken.join(', ')}. Choose something that looks like none of them.`
      : '',
    'Open two or three of these with open_worlds, at least one with an example, to see how a good one is drawn. Then think of three ideas for this app, far apart from each other, and call choose_world. An idea of your own that could belong to no other app is better than one from the list.',
    'Then write the widget, call check_app, look at its three pictures as the guide says, fix what looks wrong, and stop. Leave the app as it is. You may only move its drawing into a file that the app and the widget share, and the app must look the same afterwards.',
  ]
    .filter(Boolean)
    .join('\n');

/** The same for a widget that is the app's own picture. */
export const ownWidgetRequest = (has: boolean) =>
  [
    `The app is done and passed every check. Now ${has ? 'bring its widget up to date with it' : 'make its widget'}, in ${WIDGET}, as "The widget" in your instructions says.${has ? ' If the widget is still right, leave it as it is and stop.' : ''}`,
    `The picture is the app's first screen as it is now. The drawing people know the app by belongs in ${DRAWING}: a component that only draws, and gets everything it shows as props. If it isn't there yet, move it there with its styles, and let the screen import it. The app must look the same afterwards. Change nothing else in the app.`,
    'Then draw the widget from it, call check_app, look at its three pictures, fix what looks wrong, and stop.',
  ].join('\n');
