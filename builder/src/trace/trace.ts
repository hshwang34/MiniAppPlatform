import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { appendFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { promisify } from 'node:util';
import type { Agent, AgentEvent, StreamFn } from '@earendil-works/pi-agent-core';
import type { AssistantMessage, Message, ToolResultMessage } from '@earendil-works/pi-ai';
import { MAX_REPLY, type Ai } from '../ai/ai.ts';
import type { Shot } from '../check/result.ts';
import type { CheckNote } from '../build/report.ts';

/** Goes up when a reader of older traces would misread a new one. */
export const FORMAT = 1;
/** The folder of all traces, in the folder of a run. */
export const TRACES = 'traces';

/** A picture is a file of its own, named after what is in it, so the same one is kept once. `file` is missing when it could not be saved. */
export interface Picture {
  type: 'picture';
  sha256: string;
  bytes: number;
  file?: string;
}
export type Block =
  | { type: 'text'; text: string }
  | { type: 'thinking'; thinking: string; redacted?: boolean }
  | { type: 'toolCall'; id: string; name: string; arguments: unknown }
  | Picture;
/** A message as Pi has it. The result of a tool, or instructions that came before, are not written again: `step` says where they are. */
export interface Sent {
  role: string;
  content?: string | Block[];
  toolName?: string;
  step?: number;
  sections?: unknown;
  toolsAdded?: unknown;
  toolsRemoved?: unknown;
}

interface Base {
  n: number /** When the step was written. One with `seconds` began that much earlier. */;
  at: string;
}
export interface StartStep extends Base {
  type: 'start';
  format: number;
  kind: 'benchmark' | 'evaluation' | 'studio' | 'quality';
  name: string;
  code: { commit: string; changed: boolean };
  node: string;
  models: Record<string, string>;
  instructions: Record<string, { sha256: string; file: string }>;
  limitUsd: number;
}
export interface RequestStep extends Base {
  type: 'request';
  /** Which role asked, or for the app builder, which part of the work it was for. */
  purpose: string;
  /** The number of the conversation's first request. */
  conversation: number;
  model: string;
  settings: { thinking: string; maxReply: number };
  /** How many messages of the conversation so far went along again, and how many were taken out. Only what is new follows. */
  kept: number;
  dropped?: number;
  /** The answer before this one failed, so it was asked again. */
  again?: true;
  messages: Sent[];
}
export interface AnswerStep extends Base {
  type: 'answer' /** The request. */;
  to: number;
  seconds: number /** What the budget was charged. */;
  usd: number;
  stop: string;
  error?: string /** Every HTTP status, also of tries that Pi repeated by itself. */;
  statuses: number[];
  tokens: { input: number; cached: number; stored: number; output: number; thinking?: number };
  content: Block[];
}
export interface ToolStep extends Base {
  type: 'tool';
  tool: string;
  call: string;
  input: unknown;
  output: Block[];
  seconds: number;
  failed: boolean /** False when it was refused before it began. */;
  ran: boolean;
}
export interface CheckStep extends Base {
  type: 'check' /** The app or its widget. Older traces don't say. */;
  part?: 'app' | 'widget' | 'both';
  final: boolean;
  passed: boolean;
  repeated: boolean;
  ran: string[];
  problems: string[];
  seconds: number;
  pictures: (Picture & { of: string })[];
}
export interface OutcomeStep extends Base {
  type: 'outcome';
  outcome: string;
  message: string;
  usd: number;
}
export type Step = StartStep | RequestStep | AnswerStep | ToolStep | CheckStep | OutcomeStep;
type What<T extends Step> = Omit<T, 'n' | 'at' | 'type'>;

export interface Setup {
  kind: StartStep['kind'];
  models: Record<string, string> /** The texts, by the name of who reads them. */;
  instructions: Record<string, string>;
  limitUsd: number;
}

const hash = (data: string | Uint8Array) => createHash('sha256').update(data).digest('hex');
const round = (n: number, digits: number) => Number(n.toFixed(digits));
const since = (started: number) => round((performance.now() - started) / 1000, 3);
/** What looks like a key of one of the services, also half hidden as in their error messages. */
const KEYS = /\bsk-[\w*-]{20,}|\bAIza[\w-]{30,}|\bBearer\s+[\w.~+/=-]{16,}/g;
const ENDINGS: Record<string, string> = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp' };

export async function whichCode(): Promise<StartStep['code']> {
  const git = async (...args: string[]) =>
    (await promisify(execFile)('git', args, { cwd: import.meta.dirname })).stdout.trim();
  try {
    return { commit: await git('rev-parse', 'HEAD'), changed: !!(await git('status', '--porcelain', '--', '../..')) };
  } catch {
    return { commit: 'unknown', changed: true };
  }
}

/** Begins the trace of one app or person, or goes on with the one that is there. It never fails: `warn` hears why nothing is written. */
export async function startTrace(
  run: string,
  name: string,
  setup: Setup,
  warn: (text: string) => void,
): Promise<Trace> {
  const trace = new Trace(join(run, TRACES), name, warn);
  trace.start(setup, await whichCode());
  return trace;
}

/**
 * Writes down each step of an agent as it happens, one line of JSON each. Lines are only ever added and are on the disk
 * before the work goes on, so whatever ends the program, everything before it is kept.
 *
 * It only listens. Nothing an agent gets or does depends on it, and when something can't be written, it says so once and
 * the work goes on.
 */
export class Trace {
  readonly file: string;
  private readonly folder: string;
  private readonly name: string;
  private readonly warn: (text: string) => void;
  private warned = false;
  private count = 0;
  /** The last line may be only half there, so the next one needs a line of its own. */
  private torn = false;
  private hide = (text: string) => text;
  /** The messages each conversation has seen, as fingerprints. */
  private readonly talks: { id: number; seen: string[]; failed: boolean }[] = [];
  private readonly results = new Map<string, { step: number; print: string }>();
  /** Where instructions were first written. A simulated person gets the same ones for every tap. */
  private readonly instructions = new Map<string, number>();

  constructor(folder: string, name: string, warn: (text: string) => void) {
    [this.folder, this.name, this.warn] = [folder, name, warn];
    this.file = join(folder, `${name}.jsonl`);
    this.safely(() => {
      mkdirSync(folder, { recursive: true, mode: 0o700 });
      const before = existsSync(this.file) ? readFileSync(this.file, 'utf8') : '';
      for (const [, n] of before.matchAll(/^\{"n":(\d+)/gm)) this.count = Number(n);
      this.torn = before !== '' && !before.endsWith('\n');
    });
  }

  start({ kind, models, instructions, limitUsd }: Setup, code: StartStep['code']) {
    this.step<StartStep>('start', () => ({
      format: FORMAT,
      kind,
      name: this.name,
      code,
      node: process.version,
      models,
      limitUsd,
      instructions: Object.fromEntries(
        Object.entries(instructions).map(([who, text]) => {
          const sha256 = hash(text),
            file = join('instructions', `${sha256.slice(0, 16)}.md`);
          this.keep(file, this.clean(text));
          return [who, { sha256, file }];
        }),
      ),
    }));
  }

  check({ shots, ...check }: CheckNote) {
    this.step<CheckStep>('check', () => ({
      ...check,
      pictures: shots.map(({ name, png }: Shot) => ({ of: name, ...this.picture(png, 'image/png') })),
    }));
  }

  outcome(what: What<OutcomeStep>) {
    this.step<OutcomeStep>('outcome', () => what);
  }

  /** The same AI, with every request and tool noted for `purpose`. */
  watch(ai: Ai, purpose: string | (() => string)): Ai {
    this.hide = (text) => ai.hide(text);
    return Object.assign(Object.create(ai) as Ai, {
      sender: (...[budget, settings = {}]: Parameters<Ai['sender']>): StreamFn => {
        let statuses: number[] = [];
        const send = ai.sender(budget, {
          ...settings,
          onStatus: (status) => {
            statuses.push(status);
            settings.onStatus?.(status);
          },
        });
        const talk: { now?: Trace['talks'][number] } = {};
        return (model, context, options) => {
          const mine: number[] = (statuses = []);
          const to = this.step<RequestStep>('request', (n) => ({
            purpose: typeof purpose === 'string' ? purpose : purpose(),
            model: `${model.provider}/${model.id}`,
            settings: {
              thinking: options?.reasoning ?? 'off',
              maxReply: Math.min(settings.maxReply ?? MAX_REPLY, model.maxTokens),
            },
            ...this.news(n, context.messages, talk),
          }));
          const started = performance.now(),
            before = budget.spentUsd;
          const reply = send(model, context, options);
          // The budget was told first, because it asked first.
          void Promise.resolve(reply)
            .then((stream) => stream.result())
            .then(
              (answer) => {
                const seconds = since(started);
                this.step<AnswerStep>('answer', () => {
                  talk.now?.seen.push(print(answer));
                  if (talk.now) talk.now.failed = answer.stopReason === 'error' || answer.stopReason === 'aborted';
                  return {
                    to,
                    seconds,
                    usd: round(budget.spentUsd - before, 9),
                    ...this.answer(answer),
                    statuses: mine,
                  };
                });
              },
              () => {},
            );
          return reply;
        };
      },
      watch: (agent: Agent) => void agent.subscribe(this.listener()),
    });
  }

  /** Notes the tools of one agent, from its events. */
  listener(): (event: AgentEvent) => void {
    const begun = new Map<string, { input: unknown; at: number }>();
    return (event) => {
      if (event.type === 'tool_execution_start')
        begun.set(event.toolCallId, { input: event.args, at: performance.now() });
      if (event.type !== 'tool_execution_end') return;
      const { toolCallId: call, toolName: tool, result, isError: failed, durationMs } = event,
        { input, at } = begun.get(call) ?? { input: undefined, at: performance.now() };
      begun.delete(call);
      this.step<ToolStep>('tool', (step) => {
        const content = (result as ToolResultMessage).content;
        this.results.set(call, { step, print: hash(JSON.stringify(content)) });
        return {
          tool,
          call,
          input,
          output: this.blocks(content),
          seconds: since(at),
          failed,
          ran: durationMs !== undefined,
        };
      });
    };
  }

  /** What this request holds that its conversation has not seen. The whole history each time would grow without bound. */
  private news(
    n: number,
    messages: Message[],
    talk: { now?: Trace['talks'][number] },
  ): Pick<RequestStep, 'conversation' | 'kept' | 'dropped' | 'again' | 'messages'> {
    const prints = messages.map(print);
    // A repair goes on with an earlier conversation in a new loop.
    talk.now ??= this.talks.find(({ seen }) => seen.length > 1 && seen.every((p, i) => p === prints[i]));
    if (!talk.now) this.talks.push((talk.now = { id: n, seen: [], failed: false }));
    const { id, seen, failed } = talk.now;
    let kept = 0;
    while (kept < seen.length && seen[kept] === prints[kept]) kept++;
    Object.assign(talk.now, { seen: prints, failed: false });
    return {
      conversation: id,
      kept,
      ...(seen.length > kept ? { dropped: seen.length - kept } : {}),
      ...(failed ? { again: true } : {}),
      messages: messages.slice(kept).map((m, i) => this.message(m, prints[kept + i]!, n)),
    };
  }

  private message(m: Message, print: string, n: number): Sent {
    const before = this.instructions.get(print);
    if (before) return { role: m.role, step: before };
    if (m.role === 'system') this.instructions.set(print, n);
    if (m.role === 'system')
      return {
        role: m.role,
        content: this.blocks(m.content),
        ...(m.sections ? { sections: m.sections } : {}),
        ...(m.toolsAdded ? { toolsAdded: m.toolsAdded } : {}),
        ...(m.toolsRemoved ? { toolsRemoved: m.toolsRemoved } : {}),
      };
    if (m.role !== 'toolResult') return { role: m.role, content: this.blocks(m.content) };
    const known = this.results.get(m.toolCallId);
    return {
      role: m.role,
      toolName: m.toolName,
      ...(known?.print === hash(JSON.stringify(m.content))
        ? { step: known.step }
        : { content: this.blocks(m.content) }),
    };
  }

  private answer({
    content,
    stopReason,
    errorMessage,
    usage,
  }: AssistantMessage): Omit<What<AnswerStep>, 'to' | 'seconds' | 'usd' | 'statuses'> {
    return {
      stop: stopReason,
      ...(errorMessage ? { error: errorMessage } : {}),
      content: this.blocks(content),
      tokens: {
        input: usage.input,
        cached: usage.cacheRead,
        stored: usage.cacheWrite,
        output: usage.output,
        ...(usage.reasoning === undefined ? {} : { thinking: usage.reasoning }),
      },
    };
  }

  /** Leaves out the signatures that only the service can read, and moves pictures into files. */
  private blocks(content: Message['content']): Block[] {
    return typeof content === 'string'
      ? [{ type: 'text', text: content }]
      : content.map((b): Block => {
          switch (b.type) {
            case 'text':
              return { type: b.type, text: b.text };
            case 'thinking':
              return { type: b.type, thinking: b.thinking, ...(b.redacted ? { redacted: true } : {}) };
            case 'toolCall':
              return { type: b.type, id: b.id, name: b.name, arguments: b.argumentsError ?? b.arguments };
            case 'image':
              return this.picture(Buffer.from(b.data, 'base64'), b.mimeType);
          }
        });
  }

  private picture(data: Uint8Array, type: string): Picture {
    const sha256 = hash(data),
      ending = ENDINGS[type],
      file = `pictures/${sha256.slice(0, 24)}.${ending}`;
    return { type: 'picture', sha256, bytes: data.length, ...(ending && this.keep(file, data) ? { file } : {}) };
  }

  /** Saves a file next to the trace, once. */
  private keep(file: string, data: string | Uint8Array): boolean {
    return this.safely(() => {
      const path = join(this.folder, file);
      if (existsSync(path)) return;
      mkdirSync(join(path, '..'), { recursive: true, mode: 0o700 });
      writeFileSync(path, data, { mode: 0o600 });
    });
  }

  private clean(text: string) {
    return this.hide(text).replace(KEYS, '[key]');
  }

  /** `what` runs in here, so that a mistake in it can't reach the work either. */
  private step<T extends Step>(type: T['type'], what: (n: number) => What<T>): number {
    const n = ++this.count;
    this.safely(() => {
      const line = this.clean(JSON.stringify({ n, at: new Date().toISOString(), type, ...what(n) }));
      const start = this.torn ? '\n' : '';
      this.torn = true;
      appendFileSync(this.file, `${start}${line}\n`, { mode: 0o600 });
      this.torn = false;
    });
    return n;
  }

  private safely(work: () => void): boolean {
    try {
      work();
      return true;
    } catch (error) {
      if (!this.warned)
        this.warn(
          `${this.name}: the trace is not complete, because it could not be written (${(error as NodeJS.ErrnoException).code ?? (error as Error).message}). The work goes on.`,
        );
      this.warned = true;
      return false;
    }
  }
}

/** Tells whether two messages say the same. The time and the price of a message are left out. */
function print(m: Message): string {
  const { role, content, toolCallId, sections, toolsAdded, toolsRemoved } = m as Message &
    Partial<Record<'toolCallId' | 'sections' | 'toolsAdded' | 'toolsRemoved', unknown>>;
  return hash(JSON.stringify([role, content, toolCallId, sections, toolsAdded, toolsRemoved]));
}
