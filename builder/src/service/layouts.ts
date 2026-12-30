import type { CodingAgent } from '../agent/types.ts';
import { requestText } from '../build/request.ts';
import { designApp } from '../mockup/design.ts';
import { refused, showPlan, stop } from './endings.ts';
import type { FirstLook } from './first-look.ts';
import { keepPicture, photosOf } from './pictures.ts';
import type { Progress } from './progress.ts';
import type { Spending } from './spending.ts';
import { emit, type Store } from './store.ts';

interface About {
  store: Store;
  agent: CodingAgent;
  model: string;
  instructions: string;
  firstLook: FirstLook;
  progress: Progress;
  spending: Spending;
}

/** A plan and layouts to pick from, for a project without a designer. */
export class Layouts {
  private readonly about: About;

  constructor(about: About) {
    this.about = about;
  }

  /** Returns false when it was stopped before it had a result. */
  async make(id: string, signal: AbortSignal): Promise<boolean> {
    const { store, agent, model, instructions, firstLook, progress, spending } = this.about;
    const { work } = store.get(id);
    await progress.report(id, 'Thinking about your app');
    if (!(await firstLook.mayGoOn(id, signal))) return !signal.aborted;
    const design = await designApp({
      request: requestText(work, false),
      photos: await photosOf(store, work),
      agent,
      model,
      instructions,
      signal,
      onPlan: (plan) => void progress.change(id, (entry) => showPlan(entry, plan)),
    });
    await spending.paid(id, design.costUsd);
    if (signal.aborted) return false;
    const pictures = await Promise.all(
      design.layouts.map((layout) => keepPicture(store, layout.png, layout.description)),
    );
    await store.change(id, (entry) => {
      const { project, work: now } = entry;
      if (design.outcome === 'ready') {
        project.step = 'layouts';
        now.sketches = design.layouts.map(({ png: _, ...sketch }) => sketch);
        const layouts = design.layouts.map(({ name, description }, i) => ({
          choice: `layout-${i + 1}`,
          name,
          description,
          picture: pictures[i]!,
        }));
        emit(entry, {
          type: 'layouts',
          layouts,
          choices: layouts.map(({ choice, name }) => ({ id: choice, label: name })),
        });
        project.running = false;
      } else if (!refused(entry, design.plan)) {
        if (design.outcome === 'limit')
          stop(entry, 'limit', 'Planning this took too long, so I stopped. Nothing was installed.');
        else stop(entry, 'failed', 'The AI service stopped before the layouts were ready. Nothing was installed.');
      }
    });
    return true;
  }
}
