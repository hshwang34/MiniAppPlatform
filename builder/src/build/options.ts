import type { CodingAgent } from '../agent/types.ts';
import type { Uses } from '../app/catalog.ts';
import type { Plan } from '../app/plan.ts';
import type { Source } from '../app/source.ts';
import type { CheckedApp, Checker, Shot } from '../check/result.ts';
import type { Guard } from '../safety/guard.ts';
import type { CheckNote, Report } from './report.ts';
import type { Technical } from './technical.ts';

export const LIMITS = {
  /** The relay turns away any request that could pass this. The spend limit on the AI account is a second stop. */
  costUsd: 5,
  /** Kept back from the agent for the review that follows. */
  reviewUsd: 0.5,
  turns: 80,
  timeMs: 20 * 60_000,
  checks: 12,
  repairs: 2,
};
export type Limits = typeof LIMITS;

export interface RunOptions {
  request: string;
  /** Already cleaned. They go to the coding agent and nowhere else. */
  photos?: Uint8Array[];
  /** A plan the person has already seen. Without one, the agent must make a plan first. */
  plan?: Plan;
  /**
   * What the person agreed that the app uses, when there is no plan. Without it, the app keeps what `start` asks for,
   * so it is needed when `start` is an unfinished try and not an app the person has.
   */
  uses?: Uses;
  /** Receives a plan to build. Without it, the plan is reported as progress. */
  onPlan?: (plan: Plan) => void;
  agent: CodingAgent;
  model: string;
  instructions: string;
  /** What the agent starts from: the template, or an app's latest version. */
  start: Source;
  checker: Checker;
  /** Looks at what is to be built and at the finished app, and can stop both. `null` only where no person's words are built. */
  guard: Guard | null;
  /**
   * What `start` is, when it is an earlier try and not where an app begins. `same`: it passed every check and nothing new
   * was asked since, so it may be handed over as it is. `more`: it passed, and something new was asked. `app`: the app
   * passed and nothing new was asked, so only its widget is left. `part`: it is not finished.
   */
  finished?: 'same' | 'more' | 'app' | 'part';
  /** Files that the agent may not change, such as the design the person agreed to. They are put back before every check. */
  kept?: Source;
  /** True when this changes an app the person already has. */
  hasEarlier?: boolean;
  /** False makes the app and stops there. Only tests about something else leave the widget out. */
  widget?: false;
  /** The widget is made from the app's own drawing, and is no world of its own. An app that already has a widget of the other kind keeps it. */
  ownWidget?: boolean;
  /** What the widgets of the person's other apps are, so that this one is something else. */
  worlds?: string[];
  /** A new app begins with its tests, which are locked before any code is written, and its listing is made last. */
  testsFirst?: boolean;
  /** What an earlier try for the same request handed in with its tests. That try may have broken off before it wrote a file. */
  technical?: Technical;
  limits?: Partial<Limits>;
  signal?: AbortSignal;
  onProgress?: (text: string) => void;
  /** Hears about each check, with everything it found. */
  onCheck?: (check: CheckNote) => void;
  /** Receives the app only after the final checks pass. Signing and delivery belong here. */
  accept: (app: CheckedApp, report: Report, shots: Shot[]) => Promise<void>;
  /** Where to keep the report and the agent's files. */
  keepIn?: string;
}
