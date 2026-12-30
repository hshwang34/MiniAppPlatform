import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import type { Budget } from '../ai/budget.ts';
import { askFor, type Part } from '../ai/ask.ts';
import type { Person } from './people.ts';

const step = z.strictObject({
  thinks: z
    .string()
    .min(1)
    .max(300)
    .describe('What goes through your head as you look at this, in one or two honest sentences.'),
  mood: z.number().int().min(1).max(5).describe('1 is ready to close it, 3 is fine, 5 is delighted.'),
  does: z
    .enum(['tap', 'write', 'photo', 'leave'])
    .describe('"photo" sends your photo together with `text`. "leave" closes it for good.'),
  number: z.number().int().optional().describe('For "tap": the number of what you tap.'),
  text: z.string().max(400).optional().describe('For "write" and "photo": what you type.'),
});
export type Step = z.infer<typeof step>;

const verdict = z.strictObject({
  rating: z.number().int().min(1).max(5).describe('Would you make another app here? 1 is never, 5 is tonight.'),
  best: z.string().max(200).describe('The best moment.'),
  worst: z.string().max(200).describe('What annoyed or confused you most. There is always something.'),
  missing: z.string().max(200).describe('What you wished you could do.'),
});
export type Verdict = z.infer<typeof verdict>;

const role = (
  p: Person,
) => `You play one real person who tries out a new thing on their phone: they describe a small app, and it gets designed and built for them. Stay this person all the time. You are not an assistant and you don't help the maker.

${p.who}
What you really want: ${p.wants}
What you like to look at: ${p.taste}
How you behave: ${p.habit}
${p.photo ? `You have one photo on your phone. ${p.photo.use}` : 'You have no photo to show.'}

You chose your phone because of how it looks, and you like to make it your own. You don't code.

How real people behave here:
- They see only what is on the screen, and skim it. They don't read everything.
- They write little, with typos, and never explain more than they are asked. Say what you really want only when it comes up, or when you see that it is missing.
- They tap when they can. They tap through a draft before they judge it.
- They judge in a second, by looks first. They are not polite about what they don't like, and they don't praise.
- They don't know what is possible, and don't know words such as theme, layout or prototype.
- They stop when it takes too long, when they have to repeat themselves, or when it's good enough.

When a draft has what you need and looks right, say so in your own way or tap the button that goes on to the real app. When something is wrong or missing, say what. Don't start over for fun.`;

/** What this person does next, from what is on their screen. */
export function next(
  ai: Ai,
  budget: Budget,
  model: string,
  person: Person,
  { screen, choices, before, left }: { screen: Buffer; choices: string[]; before: string[]; left: number },
): Promise<Step> {
  const parts: Part[] = [
    before.length ? `What you did so far:\n${before.join('\n')}` : 'You have sent your first message.',
    'This is your screen now:',
    { picture: screen, type: 'image/png' },
    `What you can tap. Some of it needs scrolling:\n${choices.map((c, i) => `${i + 1}. ${c}`).join('\n') || 'Nothing.'}\n\nYou can also write something${person.photo ? ', send your photo,' : ''} or leave.${left <= 2 ? ' Your patience is almost gone.' : ''} What do you do?`,
  ];
  return askFor({ ai, budget, model, role: role(person), parts, shape: step });
}

export function lookBack(
  ai: Ai,
  budget: Budget,
  model: string,
  person: Person,
  screen: Buffer,
  before: string[],
): Promise<Verdict> {
  return askFor({
    ai,
    budget,
    model,
    role: role(person),
    shape: verdict,
    parts: [
      `It is over. What you did:\n${before.join('\n')}`,
      'The last thing you saw:',
      { picture: screen, type: 'image/png' },
      'A friend asks how it was. Be honest.',
    ],
  });
}
