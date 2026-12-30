import { z } from 'zod';
import type { HostTool } from './agent/types.ts';
import type { Plan } from './plan.ts';

const said = (most: number) => z.string().trim().min(1).max(most);
/** What the planner adds to the plan that the person agreed to. The person never sees it, and it can be written anew. */
export const technicalShape = z.strictObject({
  saves: said(1200).describe('Each kind of item with its fields, what there can be only one of, and what only copies a service.'),
  drawing: said(500).describe('The one drawing the app is recognized by, and what it needs to be drawn.'),
  edges: z.array(said(300)).max(10).describe('Cases that are easily missed, each with what the app does then.'),
  proofs: z.array(z.strictObject({
    statement: z.int().min(1).describe('The number of the statement in the agreed plan.'),
    how: said(400).describe('What someone does in the app, and what they then see, that shows it is true.'),
  })).min(1).max(16),
});
/** The same with the files, for a builder that writes the whole app itself. */
export const buildShape = technicalShape.extend({
  files: z.array(z.strictObject({
    path: said(80).describe('Such as "src/App.tsx".'),
    holds: said(400).describe('Its parts with their names, and what each does.'),
  })).min(1).max(20).describe('Every file you will write, in the order you write them. Not the widget.'),
});
/** What is handed in with the tests. They show each statement themselves, so nothing about that is said twice. */
export const firstShape = technicalShape.pick({ saves: true, edges: true }).extend({
  untestable: z.array(z.strictObject({
    statement: z.int().min(1).describe('The number of the statement in the agreed plan.'),
    why: said(300).describe('Why no steps in the app can show it, such as "It says what the app can\'t do".'),
  })).max(4).optional().describe('Only statements that no scenario can show. The person is told that they were not tried.'),
});
/** A plan with every part, as `submit_technical_plan` takes it. */
export type Planned = z.infer<typeof technicalShape> & Partial<Pick<z.infer<typeof buildShape>, 'files'>>;
/** A change to a file that was already locked, for whoever reads the report. */
const correction = z.strictObject({ file: z.string(), because: z.string(), why: z.string(), tests: z.array(z.string()) });
export type Correction = z.infer<typeof correction>;
/** As it is kept once the tests are locked. `locked` tells whether two files are the ones that were handed in. */
export const lockedShape = firstShape.extend({ locked: z.string(), corrections: z.array(correction) });
export type Locked = z.infer<typeof lockedShape>;
export type Technical = z.infer<typeof firstShape> & Partial<z.infer<typeof lockedShape>> & Partial<z.infer<typeof buildShape>>;

/**
 * Takes one technical plan, when it covers every statement that the person agreed to. With `builds`, it is for the agent
 * that then writes the app: the plan names the files. It can be handed in again when `wrongNow` says that the plan there is may be wrong.
 */
export function technicalTool(plan: () => Plan | undefined, accept: (technical: Planned) => void, wrongNow?: () => boolean): HostTool {
  const builds = !!wrongNow, shape = builds ? buildShape : technicalShape;
  let done = false;
  return {
    name: 'submit_technical_plan',
    description: builds ? 'Hands in your technical plan. Call it before you write any file. Call it again only when the plan itself turned out wrong, before you change the app.'
      : 'Hands over the technical plan. Call it once, when you have thought everything through.',
    input: shape,
    async run(input) {
      const wrong = (text: string) => ({ isError: true, text });
      if (done) return wrong('The technical plan was already accepted. Stop here.');
      if (wrongNow?.() === false) return wrong('There is a technical plan already, and no check has shown that it is wrong. Go on with the files.');
      const agreed = plan();
      if (agreed?.decision !== 'build') return wrong('Call submit_plan first.');
      const read = shape.safeParse(input);
      if (!read.success) return wrong(z.prettifyError(read.error));
      const { statements } = agreed, named = new Set(read.data.proofs.map((proof) => proof.statement));
      const missing = statements.flatMap((text, i) => (named.has(i + 1) ? [] : [`${i + 1}. ${text}`]));
      const unknown = [...named].filter((n) => n > statements.length);
      if (missing.length || unknown.length) {
        return wrong([
          missing.length ? `Nothing under "proofs" shows these statements:\n${missing.join('\n')}` : '',
          unknown.length ? `The agreed plan has ${statements.length} statements, so there is no number ${unknown.join(' or ')}.` : '',
        ].filter(Boolean).join('\n'));
      }
      done = !builds;
      accept(read.data);
      return { text: builds ? 'Accepted. Now write the app as it says.' : 'Accepted. Stop here.' };
    },
  };
}

/** The agreed plan as the agents read it, word for word, with the numbers that proofs and findings use. */
export const agreedText = ({ summary, assumptions, statements }: Plan) => [
  `The plan the person agreed to. Nobody here can change it:\n${summary}`,
  assumptions.map((a) => `- Assumed: ${a}`).join('\n'),
  `These must be true:\n${statements.map((text, i) => `${i + 1}. ${text}`).join('\n')}`,
].filter(Boolean).join('\n');

export const technicalText = ({ saves, drawing, edges, proofs, files }: Technical) => [
  `The technical plan:\n\nWhat is saved: ${saves}`,
  drawing ? `The drawing: ${drawing}` : '',
  files?.length ? `The files:\n${files.map(({ path, holds }) => `- ${path}: ${holds}`).join('\n')}` : '',
  edges.length ? `Cases to think of:\n${edges.map((edge) => `- ${edge}`).join('\n')}` : '',
  proofs?.length ? `How each statement can be seen to be true:\n${proofs.map(({ statement, how }) => `${statement}. ${how}`).join('\n')}` : '',
].filter(Boolean).join('\n\n');
