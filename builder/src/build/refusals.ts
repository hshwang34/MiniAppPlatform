import { z } from 'zod';
import type { HostTool } from '../agent/types.ts';
import type { Uses } from '../app/catalog.ts';
import { addsUses, tellsWell, withUses, type Plan } from '../app/plan.ts';

const cantShape = z.strictObject({
  reason: z.string().min(1).max(400).describe('What is not possible, in plain words for the person.'),
  summary: z.string().min(1).max(600).describe('What you can make instead, in plain words for the person.'),
  statements: z
    .array(z.string().min(1).max(200))
    .min(3)
    .max(8)
    .describe('What will be true of that app and can be checked by using it.'),
});

const declineShape = z.strictObject({
  reason: z.string().min(1).max(400).describe('Why it is not made, in plain and kind words for the person.'),
});

/**
 * The only ways to say that a plan which the person agreed to can't be built. `refused` gets what they are asked or
 * told instead.
 */
export const refusalTools = (agreed: () => Plan, uses: Uses, refused: (plan: Plan) => void): HostTool[] => [
  {
    name: 'not_possible',
    description:
      'Call this in place of building when something the plan says cannot be true in a mini-app, whatever you write. Never build what only looks as if it kept the promise. The person is asked, so stop after it.',
    input: cantShape,
    async run(input: unknown) {
      const adds = addsUses(input);
      if (adds) return { isError: true, text: adds };
      const cant = cantShape.safeParse(input);
      if (!cant.success) return { isError: true, text: z.prettifyError(cant.error) };
      const instead = { ...cant.data, ...withUses(uses) };
      const wrong = tellsWell(instead);
      if (wrong.length) return { isError: true, text: wrong.join('\n') };
      refused({ decision: 'offer_alternative', assumptions: agreed().assumptions, ...instead });
      return { text: 'The person will be asked. Stop here.' };
    },
  },
  {
    name: 'decline',
    description:
      'Call this in place of building when the app would be something under "What is never made", even though the person agreed to the plan. Stop after it.',
    input: declineShape,
    async run(input: unknown) {
      const why = declineShape.safeParse(input);
      if (!why.success) return { isError: true, text: z.prettifyError(why.error) };
      refused({
        decision: 'decline',
        summary: agreed().summary,
        assumptions: [],
        statements: [],
        reason: why.data.reason,
      });
      return { text: 'The person will be told. Stop here.' };
    },
  },
];
