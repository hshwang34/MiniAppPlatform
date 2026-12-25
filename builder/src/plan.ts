import { z } from 'zod';
import type { HostTool } from './agent/types.ts';
import { asOutside, outsideProblems, usesLines, type Uses } from './catalog.ts';

/** What the app uses besides saving. The builder writes the line that the person reads, so it always says all of it. */
export const usesShape = z.strictObject({
  blocks: z.array(z.strictObject({
    name: z.string().max(60), operations: z.array(z.string().max(60)).min(1).max(20),
    days: z.number().int().min(1).optional().describe('Only for a block that looks back: how many days.'),
  })).max(10).optional(),
  addresses: z.array(z.string().max(200)).max(3).optional().describe('Web addresses of the person\'s own, whole, such as "https://api.example.org/v1/".'),
}).describe('What the app uses of the phone or from outside, by the names in your instructions. Leave it out when it uses nothing. Notifications are not named here.');
export const usesProblems = (uses: Uses | undefined): string[] => (uses ? outsideProblems(asOutside(uses)).map((p) => `uses: ${p}`) : []);
/** The summary as the person reads it: with what the app uses. */
export const wholeSummary = ({ summary, uses }: { summary: string; uses?: Uses | undefined }) => [summary, ...usesLines(uses)].join(' ');
const LONGEST_SUMMARY = 600;
/** What is wrong with what an app would use, or with telling the person about it. */
export function tellsWell(plan: { summary: string; uses?: Uses | undefined }): string[] {
  const wrong = usesProblems(plan.uses);
  return wrong.length || wholeSummary(plan).length <= LONGEST_SUMMARY ? wrong
    : [`The summary is shown together with what the app uses, and that is longer than ${LONGEST_SUMMARY} characters. Make the summary shorter.`];
}

export const planShape = z.strictObject({
  decision: z.enum(['build', 'offer_alternative', 'decline']),
  summary: z.string().min(1).max(600).describe('What you will make, in plain words for the person.'),
  assumptions: z.array(z.string().min(1).max(200)).max(8),
  statements: z.array(z.string().min(1).max(200)).max(8).describe('For "build": 3 to 8 things that will be true and can be checked by using the app.'),
  uses: usesShape.optional(),
  reason: z.string().min(1).max(400).optional().describe('For the other decisions: what is not possible or not allowed, in plain words.'),
}).refine((p) => p.decision !== 'build' || p.statements.length >= 3, 'A plan to build needs at least 3 statements.')
  .refine((p) => p.decision === 'build' || p.reason, 'Say why in "reason".');
export type Plan = z.infer<typeof planShape>;

/** Accepts one plan. `next` tells the agent what to do after a plan to build. */
export function planTool(next: string, accept: (plan: Plan) => void): HostTool {
  let done = false;
  return {
    name: 'submit_plan',
    description: 'Call this once, before anything else.',
    input: planShape,
    async run(input) {
      if (done) return { isError: true, text: 'The plan was already accepted.' };
      const plan = planShape.safeParse(input);
      if (!plan.success) return { isError: true, text: z.prettifyError(plan.error) };
      const wrong = tellsWell(plan.data);
      if (wrong.length) return { isError: true, text: wrong.join('\n') };
      done = true;
      accept(plan.data);
      return { text: plan.data.decision === 'build' ? `Accepted. ${next}` : 'The person will be asked. Stop here.' };
    },
  };
}
