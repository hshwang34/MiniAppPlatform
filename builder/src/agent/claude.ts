import { Ai } from '../ai/ai.ts';
import { randomBytes } from 'node:crypto';
import { mkdir } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import type { ChildProcess } from 'node:child_process';
import {
  createSdkMcpServer,
  query,
  tool,
  type SDKMessage,
  type SDKUserMessage,
  type SpawnedProcess,
} from '@anthropic-ai/claude-agent-sdk';
import { end, start } from '../system/process.ts';
import { claudeApi, MAX_TOKENS, startRelay, type Upstream } from './relay.ts';
import { prepareSandbox } from '../system/sandbox.ts';
import { imageType, type AgentEvent, type AgentJob, type CodingAgent, type HostTool } from './types.ts';
import { working } from './working.ts';

export const CLAUDE_MODEL = 'claude-opus-5-6';
const BUILT_IN = ['Read', 'Write', 'Edit', 'Glob', 'Grep'];
/** Trying again can't help with these. */
const HOPELESS: Record<string, string> = {
  authentication_failed: 'The AI key was refused',
  billing_error: 'The AI account is out of credit',
};
/** How long the program may take to end by itself after its last message. */
const GOODBYE_MS = 5000;

const program = () =>
  dirname(
    createRequire(import.meta.url).resolve(
      `@anthropic-ai/claude-agent-sdk-${process.platform}-${process.arch}/package.json`,
    ),
  );

/** Takes the key out of the environment, so that nothing started later can inherit it. */
export function claudeFromEnvironment(env: NodeJS.ProcessEnv = process.env): ClaudeAgent {
  const key = env.ANTHROPIC_API_KEY;
  delete env.ANTHROPIC_API_KEY;
  if (!key) throw new Error('ANTHROPIC_API_KEY is not set. builder/README.md explains how.');
  return new ClaudeAgent(claudeApi(key));
}

/** Claude's own program, and every service that the designer and the safety check may use. Both can need the same key. */
export function claudeAndAi(env: NodeJS.ProcessEnv = process.env): { coding: ClaudeAgent; ai: Ai } {
  // Reading the keys takes them out of the environment, so this one is kept for the second reader.
  const { ANTHROPIC_API_KEY } = env,
    ai = Ai.fromEnvironment(env);
  return { coding: claudeFromEnvironment({ ...(ANTHROPIC_API_KEY ? { ANTHROPIC_API_KEY } : {}) }), ai };
}

/**
 * Runs the Claude Agent SDK's program in the sandbox. It can use its own folder, the tools of the job and one
 * local port, which leads to the relay. It never holds a real key.
 */
export class ClaudeAgent implements CodingAgent {
  readonly name = 'claude';
  private readonly upstream: Upstream;

  constructor(upstream: Upstream) {
    this.upstream = upstream;
  }

  async *run(job: AgentJob, signal: AbortSignal): AsyncIterable<AgentEvent> {
    const before = job.budget.spentUsd;
    let session = job.resume ?? '';
    // The relay's sum, because the program adds what earlier rounds cost and misses replies that were cut off.
    const finished = (reason: Extract<AgentEvent, { type: 'finished' }>['reason'], detail?: string): AgentEvent => ({
      type: 'finished',
      reason,
      session,
      costUsd: job.budget.spentUsd - before,
      ...(detail ? { detail } : {}),
    });
    if (signal.aborted) return yield finished('stopped');

    const [state, tmp] = ['agent-state', 'agent-tmp'].map((name) => join(dirname(job.folder), name)) as [
      string,
      string,
    ];
    for (const folder of [state, tmp]) await mkdir(folder, { recursive: true });
    const token = randomBytes(24).toString('hex');
    const relay = await startRelay({ token, upstream: this.upstream, models: [job.model], budget: job.budget, signal });
    const stopper = new AbortController();
    let child: ChildProcess | undefined;
    let gone: Promise<unknown> = Promise.resolve();
    const stop = () => {
      stopper.abort();
      if (child) end(child);
    };
    signal.addEventListener('abort', stop, { once: true });
    let result: Extract<SDKMessage, { type: 'result' }> | undefined;
    let failure = '';
    let hopeless: string | undefined;
    try {
      const sandboxed = await prepareSandbox(
        { read: [program()], write: [job.folder, state, tmp], localPorts: [relay.port] },
        tmp,
      );
      signal.throwIfAborted();
      for await (const message of query({
        prompt: once(job),
        options: {
          cwd: job.folder,
          model: job.model,
          abortController: stopper,
          maxTurns: job.limits.turns,
          maxBudgetUsd: job.limits.costUsd,
          systemPrompt: `${job.instructions}\n\nYour folder is ${job.folder}. Use full paths inside it.`,
          thinking: { type: 'adaptive' },
          effort: 'medium',
          tools: BUILT_IN,
          allowedTools: [...BUILT_IN, ...job.tools.map((t) => `mcp__host__${t.name}`)],
          permissionMode: 'dontAsk',
          mcpServers: { host: createSdkMcpServer({ name: 'host', tools: job.tools.map(hostTool) }) },
          strictMcpConfig: true,
          settingSources: [],
          pathToClaudeCodeExecutable: join(program(), 'claude'),
          env: {
            // The sandbox hides the computer's own setting, and the program would tell Claude the date in UTC.
            TZ: Intl.DateTimeFormat().resolvedOptions().timeZone,
            PATH: '/usr/bin:/bin',
            HOME: state,
            TMPDIR: tmp,
            CLAUDE_CODE_TMPDIR: tmp,
            CLAUDE_CONFIG_DIR: state,
            ANTHROPIC_BASE_URL: `http://127.0.0.1:${relay.port}`,
            ANTHROPIC_API_KEY: token,
            CLAUDE_CODE_MAX_OUTPUT_TOKENS: String(MAX_TOKENS),
            ENABLE_TOOL_SEARCH: 'false', // The relay refuses tool references.
            CLAUDE_CODE_DISABLE_AUTO_MEMORY: '1',
            CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
          },
          ...(job.resume ? { resume: job.resume } : {}),
          spawnClaudeCodeProcess: ({ command, args, cwd, env }) => {
            const clean = Object.fromEntries(
              Object.entries(env).filter((e): e is [string, string] => e[1] !== undefined),
            );
            const started = start(sandboxed({ argv: [command, ...args], cwd: cwd ?? job.folder, env: clean }), 'pipe');
            child = started;
            gone = new Promise((done) => started.once('close', done).once('error', done));
            started.stderr!.resume(); // Never shown, because it can name folders on this computer.
            if (signal.aborted) end(started);
            return started as ChildProcess & SpawnedProcess;
          },
        },
      })) {
        if ('session_id' in message && message.session_id) session = message.session_id;
        if (message.type === 'system' && message.subtype === 'api_retry') {
          // The program would try a wrong key or an empty account again for several minutes.
          hopeless = HOPELESS[message.error];
          if (hopeless) {
            stop();
            break;
          }
          yield { type: 'progress', text: 'Waiting for the AI service' };
        }
        if (message.type === 'result') result = message;
        if (message.type === 'assistant' && !message.parent_tool_use_id) {
          for (const block of message.message.content) {
            const text =
              block.type === 'text'
                ? block.text.trim()
                : block.type === 'tool_use'
                  ? doing(block.name, block.input)
                  : '';
            if (text) yield { type: 'progress', text };
          }
        }
      }
    } catch (error) {
      // Also after an ordinary limit, which `result` already explains.
      failure = error instanceof Error ? error.name : 'Error';
    } finally {
      // The caller moves the folder next, so nothing may be left that could still write to it.
      const timer = setTimeout(() => child && end(child), GOODBYE_MS);
      await gone;
      clearTimeout(timer);
      if (child) end(child);
      signal.removeEventListener('abort', stop);
      relay.close();
    }
    if (signal.aborted) yield finished('stopped');
    else if (hopeless) yield finished('error', hopeless);
    else if (job.budget.refused || result?.subtype === 'error_max_budget_usd') yield finished('cost');
    else if (result?.subtype === 'error_max_turns') yield finished('turns');
    else if (result?.subtype === 'success' && !result.is_error && result.stop_reason !== 'refusal')
      yield finished('done');
    // Only fixed words, because this can reach the person's phone.
    else
      yield finished(
        'error',
        result?.stop_reason === 'refusal'
          ? 'It declined to go on'
          : result?.subtype === 'success'
            ? 'The service refused the request'
            : (result?.subtype ?? failure),
      );
  }
}

/** The request and its photos, as one message. */
async function* once({ request, photos }: AgentJob): AsyncIterable<SDKUserMessage> {
  yield {
    type: 'user',
    parent_tool_use_id: null,
    message: {
      role: 'user',
      content: [
        ...photos.map((jpeg) => ({
          type: 'image' as const,
          source: { type: 'base64' as const, media_type: imageType(jpeg), data: Buffer.from(jpeg).toString('base64') },
        })),
        { type: 'text', text: request },
      ],
    },
  };
}

const hostTool = ({ name, description, input, run }: HostTool) =>
  tool(name, description, input.shape, async (value: unknown) => {
    const { text, images = [], isError } = await run(value);
    return {
      content: [
        { type: 'text' as const, text },
        ...images.map((png) => ({
          type: 'image' as const,
          data: Buffer.from(png).toString('base64'),
          mimeType: 'image/png',
        })),
      ],
      ...(isError ? { isError } : {}),
    };
  });

function doing(name: string, input: unknown): string {
  const path = (input as { file_path?: unknown } | null)?.file_path;
  return ['Write', 'Edit'].includes(name) && typeof path === 'string' ? working(path) : '';
}
