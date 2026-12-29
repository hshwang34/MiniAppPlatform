import { mkdir, mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent, HostTool, ToolReply } from '../agent/types.ts';
import { Budget } from '../budget.ts';
import { AppChecker } from '../check.ts';
import { readScenarios } from '../browser/scenario.ts';
import { writeSource } from '../source.ts';
import type { Subject } from './corpus.ts';
import { tryFault } from './faults.ts';
import { replay } from './replay.ts';
import { LOOKS, RULES, type Bug, type Judged, type Look, type PromiseResult, type Rule } from './verdict.ts';
import { Stage, walkProblems, walkShape, type Walked } from './walk.ts';
import { compareWidget } from './widget.ts';

/** What one app may take. */
export const LIMITS = { usd: 1, walks: 40, turns: 60, ms: 20 * 60_000, bugs: 8, faults: 5, reply: 12_000 };
const MOST_WORDS = 1500;

const words = z.string().min(1).max(400);
const bug = z.strictObject({
  title: z.string().min(5).max(160).describe('What is wrong, as the person would say it.'),
  severity: z.enum(['serious', 'small']), about: z.enum(['app', 'widget']),
  promise: z.number().int().min(1).optional().describe('The number of the promise it breaks.'),
  rule: z.enum(Object.keys(RULES) as [Rule, ...Rule[]]).optional().describe('Or the rule it breaks.'),
  walk: walkShape,
});
const useShape = z.strictObject({
  promises: z.array(z.strictObject({ number: z.number().int().min(1), says: z.enum(['kept', 'broken', 'could_not_tell']), why: words, walk: walkShape.optional() })).max(20),
  bugs: z.array(bug).max(LIMITS.bugs),
  looks: z.array(z.strictObject({ question: z.enum(Object.keys(LOOKS) as [Look, ...Look[]]), answer: z.enum(['yes', 'no', 'does_not_apply']), shows: words })).max(Object.keys(LOOKS).length),
});
const reportShape = z.strictObject({
  bugs: z.array(bug).max(LIMITS.bugs),
  tests: z.array(z.strictObject({ promise: z.number().int().min(1), test: z.string().max(200).optional().describe('The name of the scenario, or nothing when no test proves it.'), why: words })).max(20),
  faults: z.array(z.strictObject({ promise: z.number().int().min(1), what: words, path: z.string().max(200), old: z.string().min(1).max(4000), new: z.string().max(4000) })).max(LIMITS.faults),
});

export interface Opinion { question: Look; answer: 'yes' | 'no' | 'does_not_apply'; shows: string }
export interface TestView { promise: string; test?: string; why: string }
export interface Session extends Judged {
  looks: Opinion[]; tests: TestView[];
  usd: number; walks: number; seconds: number;
  /** The first pictures of the app and its widget. */
  pictures: { name: string; png: Uint8Array }[];
}

export interface TryOptions {
  subject: Subject;
  /** Without an agent, only what is free is done. */
  agent?: { agent: CodingAgent; model: string; instructions: string; budget?: Budget };
  signal?: AbortSignal; say?: (text: string) => void;
  /** Leaves out the checks of the builder, for tests of the rest. */
  quick?: boolean;
}

/** Tries one finished app, first with code and then with an agent. What the agent says counts only after code repeated it. */
export async function tryApp({ subject, agent, signal = new AbortController().signal, say = () => {}, quick }: TryOptions): Promise<Session> {
  const started = Date.now();
  const { source, manifest, examples, web, promises } = subject;
  const stage = new Stage(web, manifest, examples);
  const done: Session = {
    checks: { passed: true, problems: [] }, promises: promises.map((promise) => ({ promise, says: 'could not tell' })), bugs: [], widget: [], faults: [], looks: [], tests: [],
    usd: 0, walks: 0, seconds: 0, pictures: [],
  };
  try {
    if (!quick) {
      say('Today\'s checks');
      const { problems } = await new AppChecker({ identity: { id: manifest.id, versionCode: manifest.versionCode }, goingBack: true }).check(source, signal);
      signal.throwIfAborted();
      // A listing says nothing about whether the app works.
      const real = problems.filter((p) => p.group !== 'listing');
      done.checks = { passed: !real.length, ...(real[0] ? { group: real[0].group } : {}), problems: real.map((p) => p.message) };
    }
    for (const [name, dark] of [['With the examples', false], ['Dark', true]] as const) {
      const seen = await stage.walk({ data: 'examples', dark, steps: stage.hasWidget ? [{ do: 'showWidget', size: 'small' }] : [] }, signal).catch(() => undefined);
      signal.throwIfAborted();
      if (seen?.png) done.pictures.push({ name, png: seen.png });
      if (seen?.widget?.png) done.pictures.push({ name: `Widget, ${name.toLowerCase()}`, png: seen.widget.png });
    }
    say('The widget beside its app');
    done.widget = await compareWidget(stage, readScenarios(source.get('scenario.json')?.toString() ?? '', manifest).scenarios, signal);
    if (!agent) done.unfinished = 'No agent tried the promises.';
    else await withAgent(done, stage, subject, agent, signal, say);
  } finally {
    await stage.close();
    done.seconds = Math.round((Date.now() - started) / 1000);
  }
  return done;
}

const wrong = (text: string): ToolReply => ({ isError: true, text });
const sayWalked = ({ steps, stopped, shows, widget }: Walked, asked: number) => [
  ...steps.map((s, i) => `${i + 1}. ${s.says}: ${s.wrong ?? 'done'}`),
  ...(stopped && stopped.step === 0 ? [`Problem: ${stopped.why}`] : []),
  ...(steps.length < asked ? [`${asked - steps.length} more not done.`] : []),
  shows ? `The screen now says:\n${shows.length > MOST_WORDS ? `${shows.slice(0, MOST_WORDS)}…` : shows}` : 'The screen shows no text.',
  ...(widget ? [`The widget, as last drawn, says: ${JSON.stringify(widget.text)}. Read aloud: ${JSON.stringify(widget.label)}. Buttons: ${widget.buttons.map((b) => JSON.stringify(b.label)).join(', ') || 'none'}.`] : []),
].join('\n');

/** What the agent is told of the app: what was agreed, and the names it needs. Nothing of how it was made. */
export function requestFor({ name, summary, promises, guessed, manifest }: Subject, done: Judged): string {
  const doubts = done.widget.filter((w) => w.says !== 'agrees').map((w) => `- ${w.state}: ${w.why}`);
  return [
    `The app is called ${JSON.stringify(name)}. ${summary}`,
    `${guessed ? 'Nobody kept what the person agreed to. These are the names of the app\'s own tests, so read them as promises, and doubt them' : 'The person was promised'}:\n${promises.map((p, i) => `${i + 1}. ${p}`).join('\n') || 'Nothing is known.'}`,
    `The rules for every app:\n${Object.entries(RULES).map(([id, says]) => `- ${id}: ${says}`).join('\n')}`,
    `The questions about its looks:\n${Object.entries(LOOKS).map(([id, says]) => `- ${id}: ${says}`).join('\n')}`,
    `What it can save:\n${manifest.dataTypes.map((t) => `- ${t.name} (${t.title}): ${Object.entries(t.schema.properties ?? {}).map(([k, f]) => `${k} ${f.enum ? f.enum.map((v) => JSON.stringify(v)).join('/') : f.format ?? f.type}`).join(', ')}`).join('\n') || 'Nothing.'}`,
    `Its tools for the assistant:\n${manifest.tools.map((t) => `- ${t.name}: ${t.description} Input: ${JSON.stringify(t.inputSchema.properties ?? {})}`).join('\n') || 'None of its own.'}`,
    ...(done.checks.passed ? [] : [`Today's checks stopped at: ${done.checks.problems.slice(0, 3).join(' ')}`]),
    ...(doubts.length ? [`Code compared the widget with the first screen and is not sure about these. Find out whether they are wrong:\n${doubts.join('\n')}`] : []),
  ].join('\n\n');
}

async function withAgent(done: Session, stage: Stage, subject: Subject, { agent, model, instructions, budget = new Budget(LIMITS.usd) }: NonNullable<TryOptions['agent']>, signal: AbortSignal, say: (text: string) => void) {
  const { source, manifest, promises } = subject, { scenarios } = readScenarios(source.get('scenario.json')?.toString() ?? '', manifest);
  const home = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-quality-')), folder = join(home, 'app');
  await mkdir(folder); // Empty until the first part is handed in, so there is nothing to read, whichever tool asks.
  const time = AbortSignal.timeout(LIMITS.ms), either = AbortSignal.any([signal, time]);
  let handed = 0, open = false, reported = false;
  const problemsOf = (walk: z.infer<typeof walkShape>) => walkProblems(walk, manifest, stage.hasWidget);
  /** Repeats what is said to be wrong. Whatever doesn't repeat stays as a note. */
  const settle = async (b: z.infer<typeof bug>, found: Bug['found']): Promise<Bug> => {
    const because = b.promise !== undefined && promises[b.promise - 1] ? `Promise: ${promises[b.promise - 1]}` : b.rule ? `Rule: ${RULES[b.rule]}` : '';
    const base = { title: b.title, severity: b.severity, about: b.about, because, found, walk: b.walk };
    if (!because) return { ...base, says: 'note', why: 'It names no promise and no rule.' };
    const bad = problemsOf(b.walk);
    if (bad.length) return { ...base, says: 'note', why: bad[0]! };
    const seen = await replay(stage, b.walk, either);
    return { ...base, says: seen.says === 'breaks' ? 'confirmed' : 'note', why: seen.says === 'holds' ? 'Everything it expects is true.' : seen.why!, ...(seen.last?.png ? { png: seen.last.png } : {}) };
  };
  const promised = async (number: number, p: z.infer<typeof useShape>['promises'][number] | undefined): Promise<PromiseResult> => {
    const promise = promises[number]!;
    if (!p || p.says === 'could_not_tell') return { promise, says: 'could not tell', why: p?.why ?? 'It was left out.' };
    if (!p.walk) return { promise, says: 'could not tell', why: 'No steps were given.' };
    const bad = problemsOf(p.walk);
    if (bad.length) return { promise, says: 'could not tell', why: bad[0]!, walk: p.walk };
    const seen = await replay(stage, p.walk, either), png = seen.last?.png;
    const fits = p.says === 'kept' ? seen.says === 'holds' : seen.says === 'breaks';
    return { promise, says: fits ? p.says : 'could not tell', why: fits ? p.why : `It was said to be ${p.says}, but the walk ${seen.says === 'holds' ? 'succeeds' : seen.says === 'breaks' ? `fails: ${seen.why}` : `proves nothing: ${seen.why}`}`, walk: p.walk, ...(png ? { png } : {}) };
  };
  const tool = <S extends z.ZodObject>(name: string, description: string, input: S, run: (value: z.infer<S>) => Promise<ToolReply>): HostTool => ({
    name, description, input,
    async run(value) {
      const read = input.safeParse(value);
      if (!read.success) return wrong(z.prettifyError(read.error));
      try {
        return await run(read.data);
      } catch {
        // An error can name folders on this computer, and this goes to the AI service.
        return wrong(either.aborted ? 'The time is over.' : 'The browser failed. This says nothing about the app. Try once more.');
      }
    },
  });
  const tools = [
    tool('use_app', `Opens the app with fresh data, does the steps, and shows what came of it. At most ${LIMITS.walks} times.`, walkShape, async (walk) => {
      if (reported) return wrong('The report is in. Stop here.');
      const bad = problemsOf(walk);
      if (bad.length) return wrong(bad.join('\n'));
      if (done.walks >= LIMITS.walks) return wrong('No walks are left. Hand in what you have.');
      done.walks++;
      say(`Trying it, ${done.walks}`);
      const seen = await stage.walk(walk, either);
      return { text: sayWalked(seen, walk.steps.length), images: [seen.png, seen.widget?.png].filter((p) => p !== undefined) };
    }),
    tool('hand_in_use', 'Hands in part 1. Code repeats every walk. You may hand in twice, and the last one counts.', useShape, async (value) => {
      if (handed >= 2) return wrong('Part 1 is closed. Go on with part 2.');
      if (new Set(value.promises.map((p) => p.number)).size !== value.promises.length || value.promises.some((p) => p.number > promises.length)) return wrong(`Give each promise once, by its number from 1 to ${promises.length}.`);
      handed++;
      say('Repeating what it found');
      const results: PromiseResult[] = [], bugs: Bug[] = [];
      for (const i of promises.keys()) results.push(await promised(i, value.promises.find((p) => p.number === i + 1)));
      for (const b of value.bugs) bugs.push(await settle(b, 'by using it'));
      [done.promises, done.bugs, done.looks] = [results, bugs, value.looks];
      if (!open) await writeSource(source, folder);
      open = true;
      const weak = [...results.flatMap((r, i) => (r.says === 'could not tell' ? [`Promise ${i + 1}: ${r.why}`] : [])), ...bugs.flatMap((b) => (b.says === 'note' ? [`"${b.title}": ${b.why}`] : []))];
      return { text: `${weak.length ? `These don't count as they are:\n${weak.join('\n')}\n${handed < 2 ? 'You may call hand_in_use once more, with everything in it, or leave it so.' : 'They stay as notes.'}` : 'Every walk repeated.'}\nThe files of the app are open now. Go on with part 2.` };
    }),
    tool('report', 'Hands in part 2, once. Code repeats the walks and tries the faults on copies.', reportShape, async (value) => {
      if (!open) return wrong('Hand in part 1 with hand_in_use first.');
      if (reported) return wrong('The report is in already.');
      reported = true;
      handed = 2;
      for (const b of value.bugs) done.bugs.push(await settle(b, 'by reading it'));
      done.tests = value.tests.flatMap(({ promise, test, why }) => (promises[promise - 1] ? [{ promise: promises[promise - 1]!, ...(test ? { test } : {}), why }] : []));
      for (const { promise: number, path, old, new: now, what } of value.faults) {
        const proof = done.promises[number - 1];
        if (!proof) continue;
        say('Trying the app\'s own tests on a planted fault');
        const result = proof.says === 'kept' && proof.walk ? await tryFault({ source, stage, fault: { path, old, new: now }, proof: proof.walk, scenarios, signal: either })
          : { says: 'not real' as const, why: 'The promise was not shown to be kept, so nothing can show the fault.' };
        done.faults.push({ ...result, why: `${what} ${result.why}`, promise: proof.promise });
      }
      return { text: 'Thank you. Stop here.' };
    }),
  ];
  try {
    let ended = 'done', detail = '';
    for await (const event of agent.run({
      folder, instructions, request: requestFor(subject, done), photos: [], tools, model, limits: { turns: LIMITS.turns, costUsd: budget.limitUsd }, budget, maxReply: LIMITS.reply,
      mayWrite: () => 'Nothing here can be changed. You only read.',
    }, either)) {
      if (event.type === 'finished') [ended, detail] = [event.reason, event.detail ?? ''];
    }
    signal.throwIfAborted();
    const why = time.aborted ? 'the time was over' : ended === 'cost' ? 'the money was used up' : ended === 'turns' ? 'it took too many steps' : ended === 'error' ? (detail || 'the AI service failed') : 'it stopped by itself';
    if (!handed) done.unfinished = `The agent handed in nothing: ${why}.`;
    else if (!reported) say(`Part 2 is missing: ${why}.`);
  } finally {
    done.usd = budget.spentUsd;
    await rm(home, { recursive: true, force: true });
  }
}
