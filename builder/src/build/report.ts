import type { Plan } from '../app/plan.ts';
import type { Shot } from '../check/result.ts';
import type { Stage } from '../safety/guard.ts';
import type { Harm } from '../safety/policy.ts';
import type { Decision } from './explain.ts';
import type { Correction, Technical } from './technical.ts';

export type Outcome =
  | 'ready'
  | 'not-possible'
  | 'declined'
  | 'checks-failed'
  | 'limit'
  | 'stopped'
  | 'agent-failed'
  | /** The safety check could not be done, so nothing went on. */ 'unchecked';

export interface Report {
  outcome: Outcome;
  /** Written for the person. */
  message: string;
  /** Only when the checks failed. */
  decision?: Decision;
  request: string;
  agent: string;
  model: string;
  instructions: string;
  plan?: Plan;
  /** `crashed`: the check itself failed. Its text can name folders on this computer, so it never goes to an agent. */
  checks: { final: boolean; passed: boolean; ran: string[]; problems: string[]; crashed?: true }[];
  /** What the safety check said about what was to be built and about the finished app. Never what it read. */
  safety?: { stage: Stage; harm?: Harm; danger?: true; refused?: true }[];
  estimatedCostUsd: number;
  startedAt: string;
  seconds: number;
  /** Set when the app works but its listing still had these problems after every repair. The listing can be completed later. */
  unlisted?: string[];
  /** Set when the app works but no widget for it passed: what was still wrong. The app has none then, and a change can add one. */
  withoutWidget?: string[];
  /** What the widget is, such as "a departure board", as the agent chose it from three ideas. */
  world?: string;
  /** What the version before could do and this one, by its own account, does away with. */
  replaced?: { scenario: string; because: string }[];
  /** Set when what the agent made in this run is saved, and can be gone on with. */
  saved?: true;
  /** What the builder handed in with its tests. */
  technical?: Technical;
  /** The changes to tests that were already locked, each with the builder's reason. */
  corrections?: Correction[];
  /** SHA-256 of what the agent wrote and what was built from it. */
  files?: { source: Record<string, string>; web: Record<string, string> };
}

/** One check as it ended, for whoever keeps a trace. */
export type CheckNote = Report['checks'][number] & {
  /** What was being made: the app, then its widget. */ part: 'app' | 'widget' | 'both';
  repeated: boolean;
  seconds: number;
  shots: Shot[];
};

/** Money as people read it. A sum of costs is never an even number of cents. */
export const usd = (amount: number) => `$${amount.toFixed(2)}`;

/** Ends a run with words for the person. */
export class Stop extends Error {
  readonly outcome: Outcome;
  constructor(outcome: Outcome, message: string) {
    super(message);
    this.outcome = outcome;
  }
}

/** A problem as the agent and the report read it. */
export const line = (problem: { group: string; message: string }) => `[${problem.group}] ${problem.message}`;
