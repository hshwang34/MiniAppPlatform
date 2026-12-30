import { NOTHING_OUTSIDE, usesLines } from '../app/catalog.ts';
import type { Plan } from '../app/plan.ts';
import type { LayoutSketch } from '../mockup/design.ts';

/** What the agent sees at once. Older photos were already used. */
export const MAX_PHOTOS = 4;

/** The names for `access` in app.json, which the lines for the person don't show. */
const usesText = ({ uses }: Plan) =>
  usesLines(uses).length
    ? `They agreed to what it uses. "access" in app.json asks for exactly this, with a reason each: ${JSON.stringify(uses)}`
    : `They agreed to ${NOTHING_OUTSIDE}, so app.json has no "access".`;

/** What is known about the app when its build begins. */
export interface Asked {
  said: { text: string; photos: string[] }[];
  layout?: LayoutSketch;
  plan?: Plan;
  /** What went wrong in the try before, and what the person chose then. */
  fix?: { choice: string; problems: string[] };
  /** A closer version of an impossible request that the person agreed to. */
  agreed?: string;
  /** Parts the person chose to leave out. */
  left?: string[];
  /** Set when an earlier try was not finished. */
  attempt?: number;
}

/** What the coding agent reads first. */
export function requestText(work: Asked, change: boolean): string {
  const said = work.said.map((s) => s.text);
  const photos = work.said.flatMap((s) => s.photos).length;
  const { layout, plan, fix } = work;
  return [
    change ? 'Your folder holds the app as it is now. Change it as the person asks, and keep everything else.' : '',
    said.length > 1
      ? `The person said, in this order:\n${said.map((text, i) => `${i + 1}. ${text}`).join('\n')}`
      : (said[0] ?? ''),
    photos ? `They added ${Math.min(photos, MAX_PHOTOS)} photos.` : '',
    work.agreed ? `Part of it is not possible. They agreed to this instead: ${work.agreed}` : '',
    layout
      ? `They picked the layout "${layout.name}": ${layout.description}\n\nHTML:\n${layout.html}${layout.css ? `\n\nCSS:\n${layout.css}` : ''}`
      : '',
    plan
      ? `The plan they have seen, so don't make another one:\n${plan.summary}\n${[...plan.assumptions.map((a) => `Assumed: ${a}`), ...plan.statements.map((s) => `Must be true: ${s}`)].map((l) => `- ${l}`).join('\n')}\n${usesText(plan)}`
      : '',
    work.left?.length
      ? `They chose to leave out: ${work.left.join('; ')}. Don't build that. Take out what belongs to it, with its scenarios, and keep everything else.`
      : '',
    fix?.choice
      ? `The last try failed these checks:\n${fix.problems.join('\n')}\n\nThe person chose: ${fix.choice}. Your folder holds that try.`
      : '',
    work.attempt && !fix?.choice
      ? `Your folder holds an earlier try that was not finished. Read its files first, keep what is good, and finish it instead of starting again.${fix?.problems.length ? ` The last check said this, and some of it may be mended already:\n${fix.problems.join('\n')}` : ''}`
      : '',
  ]
    .filter(Boolean)
    .join('\n\n');
}
