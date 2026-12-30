import { mkdir, mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent, HostTool } from '../agent/types.ts';
import { drawSketches } from '../browser/pictures.ts';
import { Budget } from '../ai/budget.ts';
import { planTool, type Plan } from '../app/plan.ts';

/** Part of the limits for the whole app, see LIMITS in build/options.ts. */
export const DESIGN_LIMITS = { costUsd: 1, turns: 15, timeMs: 5 * 60_000, tries: 4 };

const layoutsShape = z.strictObject({
  layouts: z
    .array(
      z.strictObject({
        name: z.string().min(1).max(40).describe('Two or three plain words, such as "Year first".'),
        description: z.string().min(1).max(300).describe('What is different about it, in one or two short sentences.'),
        html: z
          .string()
          .min(1)
          .max(20_000)
          .describe('The content of the page body, with realistic example text. No scripts and no style attributes.'),
        css: z.string().max(20_000),
      }),
    )
    .min(2)
    .max(3),
});
export type LayoutSketch = z.infer<typeof layoutsShape>['layouts'][number];
export interface Layout extends LayoutSketch {
  png: Buffer;
}

export interface Design {
  outcome: 'ready' | 'not-possible' | 'declined' | 'limit' | 'stopped' | 'agent-failed';
  plan?: Plan;
  layouts: Layout[];
  costUsd: number;
}

export interface DesignOptions {
  request: string;
  photos?: Uint8Array[];
  agent: CodingAgent;
  model: string;
  instructions: string;
  signal?: AbortSignal;
  /** Receives a plan to build before the layouts are ready. */
  onPlan?: (plan: Plan) => void;
}

/** Plans a new app and draws two or three layouts to choose from (D-024). No app code is written yet. */
export async function designApp(options: DesignOptions): Promise<Design> {
  const design: Design = { outcome: 'agent-failed', layouts: [], costUsd: 0 };
  const budget = new Budget(DESIGN_LIMITS.costUsd, 40);
  const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-design-'));
  const time = AbortSignal.timeout(DESIGN_LIMITS.timeMs);
  const planned = new AbortController();
  const signal = AbortSignal.any([time, planned.signal, ...(options.signal ? [options.signal] : [])]);
  let tries = 0;
  const tools: HostTool[] = [
    planTool('Now call offer_layouts.', (plan) => {
      design.plan = plan;
      if (plan.decision !== 'build') planned.abort();
      else options.onPlan?.(plan);
    }),
    {
      name: 'offer_layouts',
      description:
        'Shows the person two or three clearly different layouts as pictures. Returns the pictures, or problems to fix.',
      input: layoutsShape,
      async run(input) {
        if (design.plan?.decision !== 'build') return { isError: true, text: 'Call submit_plan first.' };
        if (tries >= DESIGN_LIMITS.tries) return { isError: true, text: 'No tries are left. Stop here.' };
        const shape = layoutsShape.safeParse(input);
        if (!shape.success) return { isError: true, text: z.prettifyError(shape.error) };
        const { layouts } = shape.data;
        if (new Set(layouts.map((l) => l.name.toLowerCase())).size !== layouts.length)
          return { isError: true, text: 'Give each layout its own name.' };
        if (
          new Set(
            layouts.map((l) => JSON.stringify([l.html.replace(/\s+/g, ' ').trim(), l.css.replace(/\s+/g, ' ').trim()])),
          ).size !== layouts.length
        )
          return { isError: true, text: 'Two layouts are the same drawing. Make them really different.' };
        tries++;
        try {
          const drawn = await drawSketches(layouts, signal);
          const problems = drawn.flatMap((d, i) => d.problems.map((p) => `${layouts[i]!.name}: ${p}`));
          if (problems.length) return { isError: true, text: problems.join('\n') };
          design.layouts = layouts.map((layout, i) => ({ ...layout, png: drawn[i]!.png! }));
          return {
            text: 'These will be shown. If one looks wrong, call offer_layouts again with all of them. Otherwise stop.',
            images: drawn.map((d) => d.png!),
          };
        } catch {
          return { isError: true, text: 'The layouts could not be drawn. Try once more, then stop.' };
        }
      },
    },
  ];
  try {
    const work = join(folder, 'work');
    await mkdir(work);
    let reason = 'error';
    for await (const event of options.agent.run(
      {
        folder: work,
        instructions: options.instructions,
        request: options.request,
        photos: options.photos ?? [],
        tools,
        model: options.model,
        limits: { turns: DESIGN_LIMITS.turns, costUsd: DESIGN_LIMITS.costUsd },
        budget,
      },
      signal,
    )) {
      if (event.type === 'finished') {
        reason = event.reason;
        design.costUsd += event.costUsd;
      }
    }
    if (options.signal?.aborted) design.outcome = 'stopped';
    else if (design.plan && design.plan.decision !== 'build')
      design.outcome = design.plan.decision === 'decline' ? 'declined' : 'not-possible';
    // Finished layouts are worth showing even when the agent then ran into a limit.
    else if (design.layouts.length) design.outcome = 'ready';
    else if (time.aborted || budget.refused || reason === 'cost' || reason === 'turns') design.outcome = 'limit';
  } finally {
    planned.abort();
    design.costUsd = Math.max(design.costUsd, budget.spentUsd);
    await rm(folder, { recursive: true, force: true });
  }
  return design;
}
