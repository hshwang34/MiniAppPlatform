import { join } from 'node:path';
import type { StreamFn } from '@earendil-works/pi-agent-core';
import type { Ai } from '../ai/ai.ts';
import type { CheckNote } from '../build/report.ts';
import { instructions } from '../app/kit.ts';
import { designerRules } from '../mockup/looks.ts';
import { finishTrace, finishTraces } from '../trace/read.ts';
import { TRACES, Trace, whichCode, type Setup } from '../trace/trace.ts';

/** The file of everything before a build: the talk with the designer, its drawings and the plan. */
export const DESIGN_TRACE = 'design';

/**
 * Traces of the Studio's own work, only where the person who runs the service asked for them. They are kept in the
 * private folder of their project, so they are deleted with it: `design` for the whole conversation, a part for each
 * round, and one file for each build.
 *
 * The designer, the builder and the safety check use the same AI for every project, but the Studio works for one project
 * at a time. So a request belongs to the trace that is open when it leaves.
 */
export class Traces {
  private readonly setup: Omit<Setup, 'kind'>;
  private readonly say: (text: string) => void;
  /** The code that runs is the code of the start, whatever is on the disk later. */
  private readonly code = whichCode();
  private readonly open = new Map<string, Trace>();
  private now?: { trace: Trace; home: string; name: string };
  private part = '';

  constructor(setup: Omit<Setup, 'kind'>, say: (text: string) => void) {
    [this.setup, this.say] = [setup, say];
  }

  /** Traces of the design conversation and the builds, with the instructions that the agents get. */
  static async with(
    models: Record<'builder' | 'designer' | 'safety check', string>,
    limitUsd: number,
    say: (text: string) => void,
  ): Promise<Traces> {
    return new Traces(
      { models, limitUsd, instructions: { builder: await instructions('AGENT.md'), designer: await designerRules() } },
      say,
    );
  }

  /** The same AI. While a trace is open, each request and tool of it is noted for `who`. The builder's are noted for the part of the work. */
  watch(ai: Ai, who: 'designer' | 'builder' | 'safety check'): Ai {
    const purpose = () => (who === 'builder' && this.part) || who;
    return Object.assign(Object.create(ai) as Ai, {
      sender: (...how: Parameters<Ai['sender']>): StreamFn => {
        const plain = ai.sender(...how),
          traced = new WeakMap<Trace, StreamFn>();
        return (...request) => {
          const trace = this.now?.trace;
          if (!trace) return plain(...request);
          const send = traced.get(trace) ?? trace.watch(ai, purpose).sender(...how);
          traced.set(trace, send);
          return send(...request);
        };
      },
      watch: (agent: Parameters<Ai['watch']>[0]) => {
        const hears = new WeakMap<Trace, ReturnType<Trace['listener']>>();
        agent.subscribe((event) => {
          const trace = this.now?.trace;
          if (!trace) return;
          const hear = hears.get(trace) ?? trace.listener();
          hears.set(trace, hear);
          hear(event);
        });
      },
    });
  }

  /** Opens the trace `name` of the project in `home`, or a new part of it. `part` is what the builder begins with. */
  async begin(home: string, name: string, part = '') {
    const file = join(home, name);
    // The same one again knows what the conversation has heard, so only what is new is written.
    const trace = this.open.get(file) ?? new Trace(join(home, TRACES), name, this.say);
    if (name === DESIGN_TRACE) this.open.set(file, trace);
    trace.start({ kind: 'studio', ...this.setup }, await this.code);
    this.part = part;
    this.now = { trace, home, name };
  }

  check(check: CheckNote) {
    this.now?.trace.check(check);
    this.part = !check.passed ? 'repair' : check.final && check.part === 'app' ? 'widget' : 'last touches';
  }

  /** Writes how it ended, and the page. */
  async end(what: Parameters<Trace['outcome']>[0]) {
    if (!this.now) return;
    const { trace, home, name } = this.now;
    delete this.now;
    this.part = '';
    trace.outcome(what);
    if (await finishTrace(home, name)) this.say(`Trace: ${join(home, TRACES, `${name}.html`)}`);
  }

  /** After a crash there are steps without a page. */
  async mend(home: string) {
    await finishTraces(home);
  }
}
