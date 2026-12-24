import { z } from 'zod';
import type { HostTool } from './agent/types.ts';

export const planShape = z.strictObject({
  decision: z.enum(['build', 'offer_alternative', 'decline']),
  summary: z.string().min(1).max(600).describe('What you will make, in plain words for the person.'),
  assumptions: z.array(z.string().min(1).max(200)).max(8),
  statements: z.array(z.string().min(1).max(200)).max(8).describe('For "build": 3 to 8 things that will be true and can be checked by using the app.'),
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
      done = true;
      accept(plan.data);
      return { text: plan.data.decision === 'build' ? `Accepted. ${next}` : 'The person will be asked. Stop here.' };
    },
  };
}
