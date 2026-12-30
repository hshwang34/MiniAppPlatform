import { randomUUID } from 'node:crypto';
import { EventEmitter, on } from 'node:events';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { setTimeout } from 'node:timers/promises';
import { Agent, type AgentMessage, type AgentTool } from '@earendil-works/pi-agent-core';
import type { AssistantMessage } from '@earendil-works/pi-ai';
import { z } from 'zod';
import type { Ai } from '../ai/ai.ts';
import { fileTools } from './files.ts';
import { imageType, type AgentEvent, type AgentJob, type CodingAgent, type HostTool } from './types.ts';
import { working } from './working.ts';

/** How often a reply that broke off is asked for again, in a whole run. Each may be paid for. */
const RETRIES = 2;
const WAIT_MS = 1000;
/** A service that is too busy to begin takes no money, so it is given two minutes in all before the work is given up. */
const BUSY_MS = [1_000, 4_000, 15_000, 40_000, 60_000];
/** Models like to write every file of a new app in one reply. If that is cut off, all of it is lost and paid for. */
const MAX_REPLY = 32_000;
/** A call that failed is answered with a warning when it comes again unchanged this often, and ends the run at the second number. */
const SAME_WARNED = 3;
const SAME_ENDS = 5;
/** Replies in a row that were cut off. Each is paid for in full and leaves nothing behind. */
const CUTS_END = 3;
/** Replies with nothing in them that are asked for again, in one call to `run`. */
const EMPTY_ASKED = 1;

/**
 * Builds an app with any service the person has a key for. Pi runs the loop in this process. The model gets only our
 * file tools and the tools of the job, so there is no program to put in a sandbox.
 */
export class PiAgent implements CodingAgent {
  readonly name = 'pi';
  private readonly ai: Ai;

  private readonly busyMs: number[];

  constructor(ai: Ai, busyMs = BUSY_MS) {
    this.ai = ai;
    this.busyMs = busyMs;
  }

  async *run(job: AgentJob, signal: AbortSignal): AsyncIterable<AgentEvent> {
    const before = job.budget.spentUsd;
    const spent = () => job.budget.spentUsd - before;
    const session = job.resume ?? randomUUID();
    const finished = (reason: Extract<AgentEvent, { type: 'finished' }>['reason'], detail?: string): AgentEvent => ({
      type: 'finished',
      reason,
      session,
      costUsd: spent(),
      ...(detail ? { detail } : {}),
    });
    if (signal.aborted) return yield finished('stopped');

    // Next to the app's folder, so it goes away together with the run.
    const state = join(dirname(job.folder), 'agent-state');
    const file = join(state, `${z.uuid().parse(session)}.json`);
    const earlier = job.resume ? (JSON.parse(await readFile(file, 'utf8')) as AgentMessage[]) : undefined;

    const out = new EventEmitter();
    const say = (text: string) => void (text && out.emit('progress', text));
    let turns = 0;
    let status = 0;
    let limit: 'turns' | 'cost' | undefined;
    let stuck: string | undefined;
    const repeats = { call: '', times: 0 };
    let cuts = 0;
    let empty = 0;
    const toolNames = [...fileTools(job.folder, job.mayWrite), ...job.tools].map((t) => t.name);
    const agent = new Agent({
      initialState: {
        systemPrompt: `${job.instructions}\n\nName your files from the app's folder, such as src/App.tsx.`,
        model: this.ai.model(job.model),
        thinkingLevel: 'medium',
        tools: [...fileTools(job.folder, job.mayWrite), ...job.tools].map(piTool),
        ...(earlier ? { messages: earlier } : {}),
      },
      streamFn: this.ai.sender(job.budget, {
        maxReply: job.maxReply ?? MAX_REPLY,
        onStatus: (seen) => {
          status = seen;
        },
      }),
      toolExecution: 'sequential', // A check must see every file that was written before it.
      missingToolError: ({ name }) =>
        `There is no tool called ${String(name).slice(0, 40)}. Your tools are: ${toolNames.join(', ')}. Nothing here can run commands or install packages.`,
      // A call from a reply that was cut off can look whole and still hold half a file.
      beforeToolCall: async ({ assistantMessage }) =>
        assistantMessage.stopReason === 'length' ? { block: true, reason: CUT_OFF } : undefined,
      identity: { attribution: null },
      finishTurn: ({ message, toolResults }) => {
        turns++;
        // Pi goes on by itself after a tool that was cut off, but not after words.
        const more = toolResults.length > 0 || message.stopReason === 'length';
        if (more) limit = spent() >= job.limits.costUsd ? 'cost' : turns >= job.limits.turns ? 'turns' : undefined;
        if (limit) return { action: 'end' };

        const cut = message.stopReason === 'length';
        cuts = cut ? cuts + 1 : 0;
        if (cuts >= CUTS_END) stuck = 'Its replies were cut off again and again';
        // The same call with the same answer can only fail the same way. Anything else in between starts the count again.
        const calls = message.content.flatMap((c) => (c.type === 'toolCall' ? [c] : []));
        for (const result of toolResults) {
          const made = calls.find((c) => c.id === result.toolCallId);
          const call = result.isError && made ? `${made.name} ${JSON.stringify(made.arguments)}` : '';
          repeats.times = call && call === repeats.call ? repeats.times + 1 : call ? 1 : 0;
          repeats.call = call;
          if (repeats.times >= SAME_ENDS) stuck = 'It repeated a step that kept failing';
        }
        if (stuck) return { action: 'end' };

        if (cut && toolResults.length)
          agent.steer(
            words(
              `${CUT_OFF} Write one file in each reply. Start a long file with a short first part, then add to it with edit_file.`,
            ),
          );
        else if (cut) agent.followUp(words('Your reply was cut off because it was too long. Go on in smaller steps.'));
        else if (repeats.times === SAME_WARNED)
          agent.steer(
            words(
              `That was the same call for the ${SAME_WARNED}rd time, and it failed each time. It will fail again. Read the answer and the file once more, then do something different.`,
            ),
          );
        else if (
          !toolResults.length &&
          message.stopReason === 'stop' &&
          !message.content.some((c) => (c.type === 'text' && c.text.trim()) || c.type === 'toolCall') &&
          empty++ < EMPTY_ASKED
        ) {
          agent.followUp(
            words('Your reply was empty. Go on with the work. When everything is done, say so in one sentence.'),
          );
        }
        return undefined;
      },
    });
    this.ai.watch(agent);
    // A reply with every file can take minutes, so the person hears about each part as it comes.
    let named = new Set<number>();
    agent.subscribe((event) => {
      if (event.type === 'message_start') named = new Set();
      if (event.type !== 'message_update' || event.message.role !== 'assistant') return;
      const news = event.assistantMessageEvent;
      if (news.type === 'text_end') return say(news.content.trim());
      if (news.type !== 'toolcall_delta' && news.type !== 'toolcall_end') return;
      const block = event.message.content[news.contentIndex];
      if (
        named.has(news.contentIndex) ||
        block?.type !== 'toolCall' ||
        !['write_file', 'edit_file'].includes(block.name)
      )
        return;
      // Once the next field has begun, the path is whole.
      if (typeof block.arguments.path !== 'string' || Object.keys(block.arguments).length < 2) return;
      named.add(news.contentIndex);
      say(working(block.arguments.path));
    });
    const last = () => {
      const message = agent.state.messages.at(-1);
      return message?.role === 'assistant' ? message : undefined;
    };
    const work = async () => {
      // The model doesn't know the date.
      const today = `Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`;
      await agent.prompt(
        `${today}\n\n${job.request}`,
        job.photos.map((jpeg) => ({
          type: 'image',
          data: Buffer.from(jpeg).toString('base64'),
          mimeType: imageType(jpeg),
        })),
      );
      for (let broken = 0, waits = 0; !signal.aborted && !job.budget.refused; ) {
        const reply = last();
        if (!reply || !failed(reply) || hopeless(reply, status)) return;
        const busy = status === 408 || status === 429 || status >= 500;
        const wait = busy ? this.busyMs[waits++] : broken++ < RETRIES ? WAIT_MS * broken : undefined;
        if (wait === undefined) return;
        say(busy ? 'The AI service is busy. Waiting for it' : 'Waiting for the AI service');
        await setTimeout(wait, undefined, { signal }).catch(() => {});
        if (signal.aborted) return;
        agent.state.messages = agent.state.messages.slice(0, -1);
        status = 0;
        await agent.continue();
      }
    };

    const stop = () => agent.abort();
    signal.addEventListener('abort', stop, { once: true });
    const progress = on(out, 'progress', { close: ['end'] });
    // It ends only after every tool has, so nothing can still write to the folder.
    const done = work().finally(() => {
      signal.removeEventListener('abort', stop);
      out.emit('end');
    });
    done.catch(() => {}); // Reported below, after the progress.
    try {
      for await (const [text] of progress) yield { type: 'progress', text };
    } finally {
      agent.abort(); // Does nothing unless the caller stopped listening.
      await done.catch(() => {});
    }
    await done;

    if (signal.aborted) return yield finished('stopped');
    if (job.budget.refused) return yield finished('cost');
    if (limit) return yield finished(limit);
    if (stuck) return yield finished('turns', stuck);
    const reply = last();
    if (!reply || failed(reply))
      return yield finished(
        'error',
        (reply && hopeless(reply, status)) ?? 'The AI service did not answer as it should',
      );
    await mkdir(state, { recursive: true });
    await writeFile(file, JSON.stringify(agent.state.messages));
    yield finished('done');
  }
}

const CUT_OFF =
  'Your reply was cut off because it was too long, so this call was not whole and nothing of it was saved.';
const words = (text: string): AgentMessage => ({ role: 'user', content: text, timestamp: Date.now() });
const failed = ({ stopReason }: AssistantMessage) => stopReason === 'error' || stopReason === 'aborted';

/** Trying again can't help with these. Fixed words, because a service's own message can hold anything. */
function hopeless({ rawStopReason, errorMessage = '' }: AssistantMessage, status: number): string | undefined {
  if (rawStopReason === 'refusal') return 'It declined to go on';
  if (status === 402 || /credit balance|insufficient_quota/i.test(errorMessage))
    return 'The AI account is out of credit';
  if (status === 401 || status === 403) return 'The AI key was refused';
  return status >= 400 && status < 500 && status !== 408 && status !== 429
    ? 'The service refused the request'
    : undefined;
}

const piTool = ({ name, description, input, run }: HostTool): AgentTool => ({
  name,
  label: name,
  description,
  parameters: z.toJSONSchema(input),
  execute: async (_id, value) => {
    const { text, images = [], isError } = await run(value);
    return {
      details: undefined,
      ...(isError ? { isError } : {}),
      content: [
        { type: 'text', text },
        ...images.map((png) => ({
          type: 'image' as const,
          data: Buffer.from(png).toString('base64'),
          mimeType: 'image/png',
        })),
      ],
    };
  },
});
