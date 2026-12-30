import { wholeSummary } from '../app/plan.ts';
import { bare } from '../app/text.ts';
import { failedPart, LEAVE_PART } from '../build/explain.ts';
import type { Step } from '../contract/events.ts';
import { ApiError, type Choose } from './contract.ts';
import { GO_ON, LEAVE, START_OVER, stop } from './endings.ts';
import { emit, hasBase, type Entry, type Work } from './store.ts';

type Next = Work['next'] | undefined;

/** What the designer hears when the person wants none of the apps that exist already. */
const FRESH = 'None of these. I want my own.';

/** Whether a statement of the plan is the part that a failed scenario was named after. */
const samePart = (statement: string, part: string) =>
  bare(statement) === bare(part) ||
  (bare(part).length > 12 && (bare(statement).includes(bare(part)) || bare(part).includes(bare(statement))));

/** Does what the person chose. Hands back the work that begins with it, or nothing when it is their turn again. */
export function pick(entry: Entry, { eventId, choice }: Choose): Next {
  const { project, work, events } = entry;
  const open = events[eventId - 1];
  if (project.openEventId !== eventId || !open || !('choices' in open))
    throw new ApiError('choice_closed', 'This choice was already answered.');
  const picked = open.choices.find((c) => c.id === choice);
  if (!picked) throw new ApiError('bad_request', 'This is not one of the choices.');
  const answered = () => emit(entry, { type: 'answered', eventId, choice });
  const go = (step: Step, next: Next): Next => {
    project.step = step;
    answered();
    return next;
  };
  if (open.type === 'ask' || (open.type === 'layouts' && open.step === 'designing')) {
    // The answer goes to the designer in words, as if the person had typed it.
    work.talk = { text: picked.label, photos: [] };
    return go('designing', 'talk');
  }
  if (open.type === 'similar') {
    work.talk = { text: FRESH, photos: [], fresh: true };
    return go('designing', 'talk');
  }
  if (open.type === 'proposal') {
    if (choice === 'build') {
      work.agree = { version: open.version, changes: open.changes };
      return go('building', 'build');
    }
    answered();
    return undefined;
  }
  if (open.type === 'layouts') {
    work.uses = work.plan?.uses ?? {}; // They saw the plan with the layouts.
    work.layout = work.sketches![open.choices.indexOf(picked)]!;
    delete work.sketches;
    return go('building', 'build');
  }
  if (open.type === 'preview') {
    if (choice === 'approve') return go('approved', 'sign');
    project.step = 'stopped';
    answered();
    return dropAll(entry, 'This version was thrown away. Nothing was installed.');
  }
  if (choice === 'no' || picked.label === LEAVE) {
    // Only the change is dropped, and the app that was checked before it still waits.
    if (!work.held) project.step = 'stopped';
    answered();
    return work.held ? dropChange(entry) : dropAll(entry, 'Nothing was changed.');
  }
  if (choice === 'yes') {
    work.agreed = wholeSummary(work.plan!);
    work.uses = work.plan!.uses ?? {};
    delete work.plan;
    return go('described', hasBase(entry) || work.layout ? 'build' : 'design');
  }
  if (picked.id === START_OVER.id)
    for (const key of ['attempt', 'finished', 'fix', 'technical'] as const) delete work[key];
  else if (picked.id !== GO_ON.id) fixWith(work, picked.label);
  work.spentUsd = 0;
  return go('building', 'build');
}

function dropAll(entry: Entry, why: string): undefined {
  const { work } = entry;
  for (const key of [
    'held',
    'attempt',
    'technical',
    'layout',
    'sketches',
    'plan',
    'fix',
    'agreed',
    'talk',
    'agree',
    'design',
    'drawn',
    'left',
    'uses',
    'finished',
  ] as const)
    delete work[key];
  // The events still show what was said, but the next build must not ask for it again.
  work.said = [];
  stop(entry, 'discarded', why);
}

function dropChange(entry: Entry): undefined {
  for (const key of ['attempt', 'technical', 'finished', 'plan', 'fix', 'agreed', 'left', 'uses'] as const)
    delete entry.work[key];
  stop(entry, 'discarded', 'Nothing was changed.');
}

/** What the person chose after a failed check, for the next build. */
function fixWith(work: Work, choice: string) {
  const { problems = [], asked } = work.fix ?? {};
  work.fix = { choice, problems, ...(asked ? { asked } : {}) };
  const part = choice === LEAVE_PART ? failedPart(problems) : undefined;
  if (!part) return;
  // What is left out is no longer promised, and the person hears that it is missing.
  (work.left ??= []).push(part);
  if (work.plan)
    work.plan = { ...work.plan, statements: work.plan.statements.filter((statement) => !samePart(statement, part)) };
}
