import { Agent } from '@earendil-works/pi-agent-core';
import type { ThinkingLevel } from '@earendil-works/pi-ai';
import { z } from 'zod';
import type { Ai } from './ai.ts';
import type { Budget } from './budget.ts';
import { fit } from '../mockup/fit.ts';

export type Part = string | { picture: Buffer; type: 'image/png' | 'image/jpeg' | 'image/webp' };

/** The AI service itself would not answer. Asking again brings the same, so it is told apart from a failure. */
export class ServiceRefused extends Error {}

/** How the services say that they won't: Anthropic, OpenAI and Google each in their own word. */
const REFUSED = /^(?:refusal|content_filter|safety|prohibited_content|blocklist)$/i;

/** One question to a model that must answer in a fixed form. It gets two more tries when the form is wrong. */
export async function askFor<S extends z.ZodObject>({
  ai,
  budget,
  model,
  role,
  parts,
  shape,
  effort = 'low',
  maxReply = 8000,
  signal,
}: {
  ai: Ai;
  budget: Budget;
  model: string;
  role: string;
  parts: Part[];
  shape: S;
  effort?: ThinkingLevel;
  maxReply?: number;
  signal?: AbortSignal;
}): Promise<z.infer<S>> {
  let answer: z.infer<S> | undefined;
  let tries = 0;
  const agent = new Agent({
    initialState: {
      systemPrompt: `${role}\n\nAnswer only by calling the tool \`answer\`, once.`,
      model: ai.model(model),
      thinkingLevel: effort,
      tools: [
        {
          name: 'answer',
          label: 'answer',
          description: 'Your whole answer.',
          parameters: z.toJSONSchema(shape),
          prepareArguments: (input) => {
            const read = fit(shape, input);
            if ('problem' in read) throw new Error(read.problem);
            return read.data as never;
          },
          execute: async (_id, input) => {
            const read = shape.safeParse(input);
            if (read.success) answer = read.data;
            return {
              isError: !read.success,
              details: undefined,
              content: [
                { type: 'text', text: read.success ? 'Thank you.' : z.prettifyError(read.error).slice(0, 2000) },
              ],
            };
          },
        },
      ],
    },
    streamFn: ai.sender(budget, { maxReply }),
    identity: { attribution: null },
    finishTurn: () => (answer || ++tries >= 3 ? { action: 'end' } : undefined),
  });
  ai.watch(agent);
  signal?.throwIfAborted();
  const abort = () => agent.abort();
  signal?.addEventListener('abort', abort, { once: true });
  try {
    await agent.prompt({
      role: 'user',
      timestamp: Date.now(),
      content: parts.map((p) =>
        typeof p === 'string'
          ? { type: 'text' as const, text: p }
          : { type: 'image' as const, data: p.picture.toString('base64'), mimeType: p.type },
      ),
    });
  } finally {
    signal?.removeEventListener('abort', abort);
  }
  signal?.throwIfAborted();
  if (!answer) {
    const last = agent.state.messages.at(-1);
    if (last?.role === 'assistant' && REFUSED.test(last.rawStopReason ?? ''))
      throw new ServiceRefused(`${model} refused to answer.`);
    throw new Error(
      `${model} gave no usable answer${last?.role === 'assistant' && last.errorMessage ? `: ${last.errorMessage}` : ''}.`,
    );
  }
  return answer;
}
