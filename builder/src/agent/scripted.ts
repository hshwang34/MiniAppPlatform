import { mkdir, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import type { AgentEvent, AgentJob, CodingAgent, ToolReply } from './types.ts';

export interface Hands {
  write(files: Record<string, string | Uint8Array>): Promise<void>;
  call(tool: string, input?: unknown): Promise<ToolReply>;
  job: AgentJob;
  signal: AbortSignal;
}

export interface Round {
  act(hands: Hands): Promise<void>;
  costUsd?: number;
  reason?: Extract<AgentEvent, { type: 'finished' }>['reason'];
}

/** Plays back prepared work, one round for each call to `run`, or one that fits the job. It tests the whole pipeline for free. */
export class ScriptedAgent implements CodingAgent {
  readonly name = 'scripted';
  readonly jobs: AgentJob[] = [];
  private readonly rounds: Round[] | ((job: AgentJob) => Round);

  constructor(rounds: Round[] | ((job: AgentJob) => Round)) {
    this.rounds = rounds;
  }

  async *run(job: AgentJob, signal: AbortSignal): AsyncIterable<AgentEvent> {
    const round = typeof this.rounds === 'function' ? this.rounds(job) : this.rounds[this.jobs.length];
    this.jobs.push(job);
    const finished = { type: 'finished', session: 'scripted', costUsd: round?.costUsd ?? 0 } as const;
    if (!round) return yield { ...finished, reason: 'done' };
    yield { type: 'progress', text: 'Working' };
    const stopped = new Promise<'stopped'>((done) => {
      if (signal.aborted) done('stopped');
      signal.addEventListener('abort', () => done('stopped'), { once: true });
    });
    const work = round
      .act({
        job,
        signal,
        write: async (files) => {
          for (const [name, content] of Object.entries(files)) {
            await mkdir(dirname(join(job.folder, name)), { recursive: true });
            await writeFile(join(job.folder, name), content);
          }
        },
        call: async (name, input = {}) => {
          const tool = job.tools.find((t) => t.name === name);
          if (!tool) throw new Error(`No tool called ${name}`);
          return tool.run(input);
        },
      })
      .then(() => round.reason ?? 'done');
    yield { ...finished, reason: await Promise.race([work, stopped]) };
  }
}
