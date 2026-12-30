import type { z } from 'zod';
import type { Budget } from '../ai/budget.ts';

/**
 * A coding agent that can be swapped. Nothing outside this folder may import a vendor's package.
 *
 * An agent that uses a paid service must:
 * - take its key out of `process.env` as soon as it has read it, so that nothing started later inherits it;
 * - send every request through `startRelay` or `Ai.sender`, with the job's `budget` and the `signal` given to `run`;
 * - tell its program, if it has one, to ask for no more output tokens than the relay allows;
 * - yield `finished` only after its program has exited and no tool is running, because the builder then checks and
 *   moves the folder.
 */
export interface CodingAgent {
  readonly name: string;
  run(job: AgentJob, signal: AbortSignal): AsyncIterable<AgentEvent>;
}

export interface AgentJob {
  /**
   * The only folder the agent may use. The folder around it belongs to this run alone, so an adapter can keep
   * its program's own files there, next to this one.
   */
  folder: string;
  instructions: string;
  request: string;
  /** JPEG pictures that belong to the request. */
  photos: Uint8Array[]; // From a person as JPEG, or a screenshot as PNG.
  tools: HostTool[];
  model: string;
  limits: { turns: number; costUsd: number };
  /** The hard limit for the whole run. An agent with a paid service must send every request through it. */
  budget: Budget;
  /** The longest reply in tokens, when the job needs less than usual. So much is set aside before each request. */
  maxReply?: number;
  /**
   * The files this agent may write, when it may not write all. Whoever builds reads back only these, so this is here to
   * tell the agent at once. Words say why not now.
   */
  mayWrite?: (path: string) => boolean | string;
  /** The session of an earlier `finished` event, to continue with its context. */
  resume?: string;
}

/** A tool that runs in the builder, outside the agent's sandbox. */
export interface HostTool {
  name: string;
  description: string;
  input: z.ZodObject;
  /** Checks `input` itself, because an agent's input is never trusted. */
  run(input: unknown): Promise<ToolReply>;
}

export interface ToolReply {
  text: string;
  images?: Uint8Array[];
  isError?: boolean;
}

export type AgentEvent =
  | { type: 'progress'; text: string }
  | {
      type: 'finished';
      reason: 'done' | 'turns' | 'cost' | 'stopped' | 'error';
      session: string;
      /** The agent's own estimate for this call to `run`. */
      costUsd: number;
      detail?: string;
    };

/** What an image is, by how it starts. Photos are always turned into JPEG before they come here, and screenshots are PNG. */
export const imageType = (image: Uint8Array) => (image[0] === 0x89 ? ('image/png' as const) : ('image/jpeg' as const));
