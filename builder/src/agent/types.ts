import type { z } from 'zod';

/** A coding agent that can be swapped. Nothing outside this folder may import a vendor's package. */
export interface CodingAgent {
  readonly name: string;
  run(job: AgentJob, signal: AbortSignal): AsyncIterable<AgentEvent>;
}

export interface AgentJob {
  /** The only folder the agent may use. */
  folder: string;
  instructions: string;
  request: string;
  tools: HostTool[];
  model: string;
  limits: { turns: number; costUsd: number };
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
