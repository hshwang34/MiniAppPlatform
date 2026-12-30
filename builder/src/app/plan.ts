import { z } from 'zod';
import type { HostTool } from '../agent/types.ts';
import { asOutside, outsideProblems, OWN_ADDRESSES, usesLines, type Uses } from './catalog.ts';

/** What the app uses besides saving. The builder writes the line that the person reads, so it always says all of it. */
const usedBlocks = z
  .array(
    z.strictObject({
      name: z.string().max(60),
      operations: z.array(z.string().max(60)).min(1).max(20),
      days: z.number().int().min(1).optional().describe('Only for a block that looks back: how many days.'),
    }),
  )
  .max(10)
  .optional();
const usedAddresses = z
  .array(z.string().max(200))
  .max(3)
  .optional()
  .describe('Web addresses of the person\'s own, whole, such as "https://api.example.org/v1/".');
// While an app can't have an address of its own, the designer and the builder are not shown the field, and one that is sent is refused.
export const usesShape = (
  OWN_ADDRESSES
    ? z.strictObject({ blocks: usedBlocks, addresses: usedAddresses })
    : z.strictObject({ blocks: usedBlocks })
).describe(
  'What the app uses of the phone or from outside, by the names in your instructions. Leave it out when it uses nothing. Notifications are not named here.',
);
export const usesProblems = (uses: Uses | undefined): string[] =>
  uses ? outsideProblems(asOutside(uses)).map((p) => `uses: ${p}`) : [];
/** The summary as the person reads it: with what the app uses. */
export const wholeSummary = ({ summary, uses }: { summary: string; uses?: Uses | undefined }) =>
  [summary, ...usesLines(uses)].join(' ');
const LONGEST_SUMMARY = 600;
/** What is wrong with what an app would use, or with telling the person about it. */
export function tellsWell(plan: { summary: string; uses?: Uses | undefined }): string[] {
  const wrong = usesProblems(plan.uses);
  return wrong.length || wholeSummary(plan).length <= LONGEST_SUMMARY
    ? wrong
    : [
        `The summary is shown together with what the app uses, and that is longer than ${LONGEST_SUMMARY} characters. Make the summary shorter.`,
      ];
}

const planParts = z.strictObject({
  decision: z.enum(['build', 'offer_alternative', 'decline']),
  summary: z.string().min(1).max(600).describe('What you will make, in plain words for the person.'),
  assumptions: z.array(z.string().min(1).max(200)).max(8),
  statements: z
    .array(z.string().min(1).max(200))
    .max(8)
    .describe('For "build": 3 to 8 things that will be true and can be checked by using the app.'),
  uses: usesShape.optional(),
  reason: z
    .string()
    .min(1)
    .max(400)
    .optional()
    .describe('For the other decisions: what is not possible or not allowed, in plain words.'),
});
export const planShape = planParts
  .refine((p) => p.decision !== 'build' || p.statements.length >= 3, 'A plan to build needs at least 3 statements.')
  .refine((p) => p.decision === 'build' || p.reason, 'Say why in "reason".');
export type Plan = z.infer<typeof planShape>;

/** Nobody approves what is written during a build before the app is made, so it may not say what the app uses. */
export const addsUses = (input: unknown): string | undefined =>
  typeof input === 'object' && input && 'uses' in input
    ? 'You can\'t say what the app uses here. The person decides that before the build. Leave "uses" out.'
    : undefined;
/** The part of a plan that says what was agreed, if that is anything. */
export const withUses = (uses: Uses) => (usesLines(uses).length ? { uses } : {});

/**
 * Accepts one plan. `next` tells the agent what to do after a plan to build. With `agreed`, what the app uses is
 * already settled: the plan gets it from there, and may not name anything itself.
 */
export function planTool(next: string, accept: (plan: Plan) => void, agreed?: Uses): HostTool {
  let done = false;
  return {
    name: 'submit_plan',
    description: 'Call this once, before anything else.',
    input: agreed ? planParts.omit({ uses: true }) : planShape,
    async run(input) {
      if (done) return { isError: true, text: 'The plan was already accepted.' };
      const adds = agreed && addsUses(input);
      if (adds) return { isError: true, text: adds };
      const read = planShape.safeParse(input);
      if (!read.success) return { isError: true, text: z.prettifyError(read.error) };
      const plan: Plan = { ...read.data, ...(agreed ? withUses(agreed) : {}) };
      const wrong = tellsWell(plan);
      if (wrong.length) return { isError: true, text: wrong.join('\n') };
      done = true;
      accept(plan);
      return { text: plan.decision === 'build' ? `Accepted. ${next}` : 'The person will be asked. Stop here.' };
    },
  };
}
