import { PiAgent } from '../agent/pi.ts';
import type { CodingAgent } from '../agent/types.ts';
import type { Ai } from '../ai/ai.ts';
import { MockupChat } from '../mockup/chat.ts';
import { designerRules } from '../mockup/looks.ts';
import type { Designers } from '../mockup/scripted.ts';
import type { FindSimilar } from '../playground/playground.ts';
import { AiGuard, type Guard } from '../safety/guard.ts';
import { Traces } from './traces.ts';

// The real AI behind an app, put together in one way for the service and for `npm run make`.

type Log = (message: string) => void;

/**
 * The designer that draws with real AI. Each conversation has its own limit, which `MockupChat` keeps. `similar` is
 * asked for when a conversation begins, because the search opens after the service has started.
 */
export const drawing =
  (ai: Ai, model: string, log: Log, similar: () => FindSimilar | undefined = () => undefined): Designers =>
  async (saved) => {
    const search = similar();
    const chat = new MockupChat({
      ai,
      model,
      instructions: await designerRules(),
      log,
      ...(search ? { similar: search } : {}),
      ...(saved ? { saved } : {}),
    });
    if (saved) chat.use(model);
    return chat;
  };

/** Everyone who works on an app with the person's own keys. `draws` and `checks` are models. With `tracedUsd`, the limit of an app, every step is kept. */
export async function realAgents({
  ai,
  model,
  draws,
  checks,
  tracedUsd,
  log,
  similar,
}: {
  ai: Ai;
  model: string;
  draws?: string | undefined;
  checks: string;
  tracedUsd?: number | undefined;
  log: Log;
  similar?: () => FindSimilar | undefined;
}): Promise<{ agent: CodingAgent; guard: Guard; designers?: Designers; traces?: Traces }> {
  const traces =
    tracedUsd !== undefined && draws
      ? await Traces.with({ builder: model, designer: draws, 'safety check': checks }, tracedUsd, log)
      : undefined;
  const heard = (who: Parameters<Traces['watch']>[1]) => traces?.watch(ai, who) ?? ai;
  return {
    agent: new PiAgent(heard('builder')),
    guard: new AiGuard(heard('safety check'), checks),
    ...(draws ? { designers: drawing(heard('designer'), draws, log, similar) } : {}),
    ...(traces ? { traces } : {}),
  };
}
