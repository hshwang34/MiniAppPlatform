import { z } from 'zod';

const said = (most: number) => z.string().trim().min(1).max(most);
/** What is handed in with the tests. They show each statement themselves, so nothing about that is said twice. */
export const firstShape = z.strictObject({
  saves: said(1200).describe(
    'Each kind of item with its fields, what there can be only one of, and what only copies a service.',
  ),
  edges: z.array(said(300)).max(10).describe('Cases that are easily missed, each with what the app does then.'),
  untestable: z
    .array(
      z.strictObject({
        statement: z.int().min(1).describe('The number of the statement in the agreed plan.'),
        why: said(300).describe('Why no steps in the app can show it, such as "It says what the app can\'t do".'),
      }),
    )
    .max(4)
    .optional()
    .describe('Only statements that no scenario can show. The person is told that they were not tried.'),
});
/** A change to a file that was already locked, for whoever reads the report. */
const correction = z.strictObject({
  file: z.string(),
  because: z.string(),
  why: z.string(),
  tests: z.array(z.string()),
});
export type Correction = z.infer<typeof correction>;
/** As it is kept once the tests are locked. `locked` tells whether two files are the ones that were handed in. */
export const lockedShape = firstShape.extend({ locked: z.string(), corrections: z.array(correction) });
export type Locked = z.infer<typeof lockedShape>;
export type Technical = z.infer<typeof firstShape> & Partial<z.infer<typeof lockedShape>>;

/** The same in words, for a try that goes on from an earlier one. */
export const technicalText = ({ saves, edges }: Technical) =>
  [
    `The technical plan:\n\nWhat is saved: ${saves}`,
    edges.length ? `Cases to think of:\n${edges.map((edge) => `- ${edge}`).join('\n')}` : '',
  ]
    .filter(Boolean)
    .join('\n\n');
