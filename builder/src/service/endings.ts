import { AGAIN } from '../build/explain.ts';
import { wholeSummary, type Plan } from '../app/plan.ts';
import type { Choice, StopReason } from '../contract/events.ts';
import { emit, type Entry } from './store.ts';

// How a piece of work ends: with a stop, or with a question that the person answers first.

/** Offered when a build broke off and what it made is saved. */
export const GO_ON: Choice = { id: 'go-on', label: 'Go on' },
  START_OVER: Choice = { id: 'start-over', label: 'Start over' };
export const LEAVE = 'Leave the app as it is';
const HAS_VERSION = 'The version you have now still works.';

/** A build broke off, and there is a try to go on from. The person says so first, because going on costs money. */
export function askToGoOn(entry: Entry, why: string, kept = true) {
  const { project } = entry;
  project.step = 'building';
  project.running = false;
  emit(entry, {
    type: 'question',
    problem: `${why}${kept ? ' What was made so far is kept.' : ''}`.slice(0, 600),
    question: kept ? 'What should I do?' : 'Shall I try again?',
    stillWorks: project.version ? HAS_VERSION : null,
    choices: kept ? [GO_ON, START_OVER] : [{ ...START_OVER, label: AGAIN }],
  });
}

export function stop(entry: Entry, reason: StopReason, text: string, usedUp = false) {
  entry.project.step = 'stopped';
  entry.project.running = false;
  emit(entry, {
    type: 'stopped',
    reason,
    text: text.slice(0, 600),
    stillWorks: entry.project.version ? HAS_VERSION : null,
    ...(usedUp ? { usedUp: true as const } : {}),
  });
  offerAgain(entry);
}

/**
 * A checked app that waits for approval stays the person's to approve, whatever came after it. So when work ends
 * with nothing new to decide, its preview is shown again as the open choice. Not once something was drawn after it:
 * then the person is on to the next drawing, and the phone shows that.
 */
export function offerAgain(entry: Entry) {
  const { project, work, events } = entry;
  if (!work.held || project.running || project.openEventId) return;
  const at = events.findLastIndex((e) => e.type === 'preview');
  const shown = events[at];
  if (
    shown?.type !== 'preview' ||
    shown.version !== work.held.version ||
    events.slice(at).some((e) => e.type === 'draft')
  )
    return;
  const { id: _, at: __, step: ___, ...body } = shown;
  project.step = 'preview';
  emit(entry, body);
}

export function showPlan(entry: Entry, plan: Plan) {
  entry.work.plan = plan;
  const { assumptions, statements } = plan;
  emit(entry, { type: 'plan', summary: wholeSummary(plan), assumptions, statements });
}

/** Handles a plan that doesn't build what was asked: a refusal, or one question about a closer version. */
export function refused(entry: Entry, plan?: Plan): boolean {
  if (!plan || plan.decision === 'build') return false;
  if (plan.decision === 'decline') {
    stop(entry, 'declined', plan.reason!);
    return true;
  }
  entry.project.step = 'described';
  showPlan(entry, plan);
  emit(entry, {
    type: 'question',
    problem: plan.reason!,
    question: 'Shall I make this instead?',
    stillWorks: entry.project.version ? HAS_VERSION : null,
    choices: [
      { id: 'yes', label: 'Yes, make this' },
      { id: 'no', label: 'No' },
    ],
  });
  entry.project.running = false;
  return true;
}
