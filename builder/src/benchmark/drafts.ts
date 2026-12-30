import { OWN } from '../mockup/looks.ts';
import { numbered } from '../mockup/lines.ts';
import { mistakes } from '../mockup/mistakes.ts';
import { approved, type Approved, type Screen } from '../mockup/mockup.ts';

/** What a designer drew for a brief, in the house style. */
export interface Draft {
  name: string;
  description: string;
  design: string;
  css?: string;
  screens: Screen[];
}

/** Turns a draft into what the service gives the builder once a person has agreed. */
export async function drawnFor(
  draft: Draft,
  app: { summary: string; statements: string[]; assumptions: string[] },
): Promise<Approved> {
  const wrong = mistakes({ screens: draft.screens, look: OWN, ...(draft.css ? { css: draft.css } : {}) });
  if (wrong.length) throw new Error(`The draft "${draft.name}" has a mistake: ${wrong.join(' ')}`);
  return approved({ ...draft, id: 'v1', look: OWN, app: numbered(app), pictures: [] }, {});
}
