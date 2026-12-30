import { mkdir, mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { CodingAgent, HostTool, ToolReply } from '../agent/types.ts';
import { Budget } from '../ai/budget.ts';
import { firstLine } from '../browser/browser.ts';
import { readScenarios } from '../browser/scenario.ts';
import { isOutside } from '../app/catalog.ts';
import { AppChecker } from '../check/checker.ts';
import { KIT, writeSource } from '../app/source.ts';
import type { Subject } from './corpus.ts';
import { build, tryFault } from './faults.ts';
import { replay, type Replayed } from './replay.ts';
import {
  failsInUse,
  LOOKS,
  RULES,
  type Bug,
  type Judged,
  type Look,
  type PromiseResult,
  type Rule,
} from './verdict.ts';
import { proves, Stage, walkProblems, walkShape, type Walk, type Walked } from './walk.ts';
import { compareWidget } from './widget.ts';

/** What one app may take. */
export const LIMITS = { usd: 1, walks: 40, turns: 60, ms: 20 * 60_000, bugs: 8, faults: 5, reply: 8000 };
/**
 * How much of the money may be spent when a last walk begins. Before each request the whole price of the conversation is
 * set aside, so an agent that goes on for longer is cut off with nothing handed in. That happened in the first real try.
 */
const WALKS_UNTIL = { first: 0.35, again: 0.42, reading: 0.6 };
/** How much code goes into the first message of part 2. Reading it file by file costs more, and the rest can still be read so. */
const MOST_CODE = 60_000;
const MOST_WORDS = 1500;

const words = z.string().min(1).max(400);
const shown = z.number().int().min(1).describe('The number that use_app gave the walk that shows it.');
const bug = z.strictObject({
  title: z.string().min(5).max(160).describe('What is wrong, as the person would say it.'),
  severity: z.enum(['serious', 'small']),
  about: z.enum(['app', 'widget']),
  promise: z.number().int().min(1).optional().describe('The number of the promise it breaks.'),
  rule: z
    .enum(Object.keys(RULES) as [Rule, ...Rule[]])
    .optional()
    .describe('Or the rule it breaks.'),
  walk: shown,
});
const useShape = z.strictObject({
  promises: z
    .array(
      z.strictObject({
        number: z.number().int().min(1),
        says: z.enum(['kept', 'broken', 'could_not_tell']),
        why: words,
        walk: shown.optional(),
      }),
    )
    .max(20),
  bugs: z.array(bug).max(LIMITS.bugs),
  looks: z
    .array(
      z.strictObject({
        question: z.enum(Object.keys(LOOKS) as [Look, ...Look[]]),
        answer: z.enum(['yes', 'no', 'does_not_apply']),
        shows: words,
      }),
    )
    .max(Object.keys(LOOKS).length),
});
const reportShape = z.strictObject({
  bugs: z.array(bug).max(LIMITS.bugs),
  tests: z
    .array(
      z.strictObject({
        promise: z.number().int().min(1),
        test: z.string().max(200).optional().describe('The name of the scenario, or nothing when no test proves it.'),
        why: words,
      }),
    )
    .max(20),
  faults: z
    .array(
      z.strictObject({
        promise: z.number().int().min(1),
        what: words,
        path: z.string().max(200),
        old: z.string().min(1).max(4000),
        new: z.string().max(4000),
      }),
    )
    .max(LIMITS.faults),
});

export interface Opinion {
  question: Look;
  answer: 'yes' | 'no' | 'does_not_apply';
  shows: string;
}
export interface TestView {
  promise: string;
  test?: string;
  why: string;
}
export interface Session extends Judged {
  looks: Opinion[];
  tests: TestView[];
  /** Why the code and the tests were not read. */
  unread?: string;
  usd: number;
  walks: number;
  seconds: number;
  /** The first pictures of the app and its widget. */
  pictures: { name: string; png: Uint8Array }[];
}

export interface TryOptions {
  subject: Subject;
  /** Without an agent, only what is free is done. */
  agent?: { agent: CodingAgent; model: string; instructions: string; budget?: Budget };
  signal?: AbortSignal;
  say?: (text: string) => void;
  /** Leaves out the checks of the builder, for tests of the rest. */
  quick?: boolean;
}

/** Tries one finished app, first with code and then with an agent. What the agent says counts only after code repeated it. */
export async function tryApp({
  subject,
  agent,
  signal = new AbortController().signal,
  say = () => {},
  quick,
}: TryOptions): Promise<Session> {
  const started = Date.now();
  const { source, manifest, examples, web, promises } = subject;
  const { scenarios } = readScenarios(source.get('scenario.json')?.toString() ?? '', manifest);
  // Nobody can guess how an address answers, so the answers that the builder made up are used for every walk.
  const answers: NonNullable<Walk['web']> = Object.fromEntries(
    scenarios.flatMap((s) => Object.entries(s.web ?? {}).filter(([, a]) => 'data' in a)),
  );
  const stage = new Stage(web, manifest, examples, answers);
  const done: Session = {
    checks: { passed: true, problems: [] },
    promises: promises.map((promise) => ({ promise, says: 'could not tell' })),
    bugs: [],
    widget: [],
    faults: [],
    looks: [],
    tests: [],
    usd: 0,
    walks: 0,
    seconds: 0,
    pictures: [],
  };
  try {
    if (!quick) {
      say("Today's checks");
      const { problems } = await new AppChecker({
        identity: { id: manifest.id, versionCode: manifest.versionCode },
        goingBack: true,
      }).check(source, signal);
      signal.throwIfAborted();
      // A listing says nothing about whether the app works.
      const real = problems.filter((p) => p.group !== 'listing');
      done.checks = {
        passed: !real.length,
        ...(real[0] ? { group: real[0].group } : {}),
        problems: real.map((p) => p.message),
      };
    }
    for (const [name, dark] of [
      ['With the examples', false],
      ['Dark', true],
    ] as const) {
      const seen = await stage
        .walk({ data: 'examples', dark, steps: stage.hasWidget ? [{ do: 'showWidget', size: 'small' }] : [] }, signal)
        .catch(() => undefined);
      signal.throwIfAborted();
      if (seen?.png) done.pictures.push({ name, png: seen.png });
      if (seen?.widget?.png) done.pictures.push({ name: `Widget, ${name.toLowerCase()}`, png: seen.widget.png });
    }
    say('The widget beside its app');
    done.widget = await compareWidget(stage, scenarios, signal);
    if (!agent) done.unfinished = 'No agent tried the promises.';
    else await withAgent(done, stage, subject, agent, signal, say);
  } finally {
    await stage.close();
    done.seconds = Math.round((Date.now() - started) / 1000);
  }
  return done;
}

const wrong = (text: string): ToolReply => ({ isError: true, text });
const sayWalked = ({ steps, stopped, shows, widget }: Walked, asked: number) =>
  [
    ...steps.map((s, i) => `${i + 1}. ${s.says}: ${s.wrong ?? 'done'}`),
    ...(stopped && stopped.step === 0 ? [`Problem: ${stopped.why}`] : []),
    ...(steps.length < asked ? [`${asked - steps.length} more not done.`] : []),
    shows
      ? `The screen now says:\n${shows.length > MOST_WORDS ? `${shows.slice(0, MOST_WORDS)}…` : shows}`
      : 'The screen shows no text.',
    ...(widget
      ? [
          `The widget, as last drawn, says: ${JSON.stringify(widget.text)}. Read aloud: ${JSON.stringify(widget.label)}. Buttons: ${widget.buttons.map((b) => JSON.stringify(b.label)).join(', ') || 'none'}.`,
        ]
      : []),
  ].join('\n');

const CHECKED: Record<string, string> = {
  start: 'how it opens',
  data: 'what it does with saved items, such as none, many or very long ones',
  tools: 'its tools for the assistant',
  scenario: 'one of the things it should do',
  access: 'what it does when something from outside is refused or fails',
  layout: 'how it fits on the screen',
  widget: 'its widget',
};
/** What the agent is told of the app: what was agreed, and the names it needs. Nothing of how it was made. */
export function requestFor({ name, summary, promises, guessed, planOf, manifest }: Subject, done: Judged): string {
  // The names of the app's tests, and what its checks quote, stay out: the agent uses the app before it knows them.
  const doubts = done.widget
    .filter((w) => w.says === 'differs' || w.says === 'wrong')
    .map((w) => `- ${w.state.startsWith('After ') ? 'After some use' : w.state}: ${w.why}`);
  const outside = manifest.access
    .filter(isOutside)
    .map((a) =>
      a.capability === 'web'
        ? `the addresses ${a.addresses.join(', ')}`
        : `the block ${a.name} (${a.operations.join(', ')})`,
    );
  return [
    `The app is called ${JSON.stringify(name)}. ${summary}`,
    `${guessed ? "Nobody kept what the person agreed to. These are the names of the app's own tests, so read them as promises, and doubt them" : 'The person was promised'}:\n${promises.map((p, i) => `${i + 1}. ${p}`).join('\n') || 'Nothing is known.'}${planOf === undefined ? '' : `\nThis was agreed for version ${planOf}, and you have version ${manifest.versionCode}. Later wishes were not kept, so something that clearly looks changed on purpose is could_not_tell and not broken.`}`,
    `The rules for every app:\n${Object.entries(RULES)
      .map(([id, says]) => `- ${id}: ${says}`)
      .join('\n')}`,
    `The questions about its looks:\n${Object.entries(LOOKS)
      .map(([id, says]) => `- ${id}: ${says}`)
      .join('\n')}`,
    `What it can save:\n${
      manifest.dataTypes
        .map(
          (t) =>
            `- ${t.name} (${t.title}): ${Object.entries(t.schema.properties ?? {})
              .map(([k, f]) => `${k} ${f.enum ? f.enum.map((v) => JSON.stringify(v)).join('/') : (f.format ?? f.type)}`)
              .join(', ')}`,
        )
        .join('\n') || 'Nothing.'
    }`,
    `Its tools for the assistant:\n${manifest.tools.map((t) => `- ${t.name}: ${t.description} Input: ${JSON.stringify(t.inputSchema.properties ?? {})}`).join('\n') || 'None of its own.'}`,
    ...(outside.length
      ? [
          `From outside it uses ${outside.join(', ')}. All of that is allowed and answers with made-up data, unless your walk says otherwise. When an address has no answer, use_app tells you.`,
        ]
      : []),
    ...(failsInUse(done.checks)
      ? [`Code found something wrong with ${CHECKED[done.checks.group!] ?? 'it'}. Look there closely.`]
      : []),
    ...(doubts.length
      ? [
          `Code compared the widget with the first screen and is not sure about these. Find out whether they are wrong:\n${doubts.join('\n')}`,
        ]
      : []),
  ].join('\n\n');
}

async function withAgent(
  done: Session,
  stage: Stage,
  subject: Subject,
  { agent, model, instructions, budget = new Budget(LIMITS.usd) }: NonNullable<TryOptions['agent']>,
  signal: AbortSignal,
  say: (text: string) => void,
) {
  const { source, manifest, promises } = subject,
    { scenarios } = readScenarios(source.get('scenario.json')?.toString() ?? '', manifest);
  const home = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-quality-')),
    folder = join(home, 'app');
  await mkdir(folder); // Empty until the first part is handed in, so there is nothing to read, whichever tool asks.
  const time = AbortSignal.timeout(LIMITS.ms),
    either = AbortSignal.any([signal, time]);
  let handed = 0,
    open = false,
    reported = false,
    repeating = false;
  let base: Stage | undefined;
  const walks: Walk[] = [];
  const problemsOf = (walk: Walk) => [
    ...walkProblems(walk, manifest, stage.hasWidget),
    ...(proves(walk) ? [] : ['The last step has to expect something. Otherwise the walk proves nothing.']),
  ];
  const before = new Map<string, Replayed>();
  /** What was repeated once needn't be again when it is handed in a second time. */
  const repeat = async (walk: Walk) => {
    const key = JSON.stringify(walk),
      seen = before.get(key) ?? (await replay(stage, walk, either));
    if (seen.says !== 'unclear') before.set(key, seen);
    return seen;
  };
  /** Repeats what is said to be wrong. Whatever doesn't repeat stays as a note. */
  const settle = async (b: z.infer<typeof bug>, found: Bug['found']): Promise<Bug> => {
    const because =
      b.promise !== undefined && promises[b.promise - 1]
        ? `Promise: ${promises[b.promise - 1]}`
        : b.rule
          ? `Rule: ${RULES[b.rule]}`
          : '';
    const walk = walks[b.walk - 1],
      base = { title: b.title, severity: b.severity, about: b.about, because, found, ...(walk ? { walk } : {}) };
    if (!because) return { ...base, says: 'note', why: 'It names no promise and no rule.' };
    if (!walk) return { ...base, says: 'note', why: `There is no walk ${b.walk}.` };
    const bad = problemsOf(walk);
    if (bad.length) return { ...base, says: 'note', why: bad[0]! };
    const seen = await repeat(walk);
    return {
      ...base,
      says: seen.says === 'breaks' ? 'confirmed' : 'note',
      why: seen.says === 'holds' ? 'Everything it expects is true.' : seen.why!,
      ...(seen.last?.png ? { png: seen.last.png } : {}),
    };
  };
  const promised = async (
    number: number,
    p: z.infer<typeof useShape>['promises'][number] | undefined,
  ): Promise<PromiseResult> => {
    const promise = promises[number]!;
    if (!p || p.says === 'could_not_tell')
      return { promise, says: 'could not tell', why: p?.why ?? 'It was left out.' };
    const walk = walks[(p.walk ?? 0) - 1];
    if (!walk)
      return { promise, says: 'could not tell', why: p.walk ? `There is no walk ${p.walk}.` : 'No walk was named.' };
    const bad = problemsOf(walk);
    if (bad.length) return { promise, says: 'could not tell', why: bad[0]!, walk };
    const seen = await repeat(walk),
      png = seen.last?.png;
    const fits = p.says === 'kept' ? seen.says === 'holds' : seen.says === 'breaks';
    return {
      promise,
      says: fits ? p.says : 'could not tell',
      why: fits
        ? p.why
        : `It was said to be ${p.says}, but the walk ${seen.says === 'holds' ? 'succeeds' : seen.says === 'breaks' ? `fails: ${seen.why}` : `proves nothing: ${seen.why}`}`,
      walk,
      ...(png ? { png } : {}),
    };
  };
  const tool = <S extends z.ZodObject>(
    name: string,
    description: string,
    input: S,
    run: (value: z.infer<S>) => Promise<ToolReply>,
  ): HostTool => ({
    name,
    description,
    input,
    async run(value) {
      const read = input.safeParse(value);
      if (!read.success) return wrong(z.prettifyError(read.error));
      try {
        return await run(read.data);
      } catch {
        // An error can name folders on this computer, and this goes to the AI service.
        return wrong(
          either.aborted ? 'The time is over.' : 'The browser failed. This says nothing about the app. Try once more.',
        );
      }
    },
  });
  const useApp = tool(
    'use_app',
    `Opens the app with fresh data, does the steps, and says what came of it. Each walk gets a number, which you hand in later. At most ${LIMITS.walks} walks.`,
    walkShape.extend({
      picture: z
        .boolean()
        .optional()
        .describe('Pictures cost much more than words. Ask for them only to judge how something looks.'),
    }),
    async ({ picture, ...walk }) => {
      if (reported) return wrong('The report is in. Stop here.');
      const bad = walkProblems(walk, manifest, stage.hasWidget);
      if (bad.length) return wrong(bad.join('\n'));
      if (done.walks >= LIMITS.walks) return wrong('No walks are left. Hand in what you have.');
      const until = budget.limitUsd * WALKS_UNTIL[open ? 'reading' : handed ? 'again' : 'first'];
      if (budget.spentUsd >= until)
        return wrong(
          `There is no money for more walks. Call ${open ? 'report' : 'hand_in_use'} now with what you have.`,
        );
      done.walks++;
      walks.push(walk);
      say(`Trying it, ${done.walks}`);
      const seen = await stage.walk(walk, either);
      return {
        text: `Walk ${walks.length}. ${Math.max(0, Math.round((1 - budget.spentUsd / until) * 100))}% of the money for walks is left.\n${sayWalked(seen, walk.steps.length)}`,
        ...(picture ? { images: [seen.png, seen.widget?.png].filter((p) => p !== undefined) } : {}),
      };
    },
  );
  const handIn = tool('hand_in_use', 'Hands in part 1. Code repeats every walk you name.', useShape, async (value) => {
    if (open) return wrong('Part 1 is closed. Stop here.');
    if (
      new Set(value.promises.map((p) => p.number)).size !== value.promises.length ||
      value.promises.some((p) => p.number > promises.length)
    )
      return wrong(`Give each promise once, by its number from 1 to ${promises.length}.`);
    handed++;
    say('Repeating what it found');
    // Kept one by one, so that a limit in the middle loses nothing that was already repeated.
    repeating = true;
    [done.bugs, done.looks] = [[], value.looks];
    for (const i of promises.keys())
      done.promises[i] = await promised(
        i,
        value.promises.find((p) => p.number === i + 1),
      );
    for (const b of value.bugs) done.bugs.push(await settle(b, 'by using it'));
    repeating = false;
    const weak = [
      ...done.promises.flatMap((r, i) => (r.says === 'could not tell' ? [`Promise ${i + 1}: ${r.why}`] : [])),
      ...done.bugs.flatMap((b) => (b.says === 'note' ? [`"${b.title}": ${b.why}`] : [])),
    ];
    // The files stay closed until nothing of this part can change any more, so that using it always comes before reading it.
    if (weak.length && handed < 2)
      return {
        text: `These don't count as they are:\n${weak.join('\n')}\nTry what you can, and then call hand_in_use once more with everything in it, also what is fine already. That one is final.`,
      };
    open = true;
    return {
      text: `${weak.length ? `These stay as they are:\n${weak.join('\n')}` : 'Every walk repeated.'}\nPart 1 is done. Stop here.`,
    };
  });
  const report = tool(
    'report',
    'Hands in part 2, once. Code repeats the walks and tries the faults on copies.',
    reportShape,
    async (value) => {
      if (reported) return wrong('The report is in already.');
      reported = true;
      for (const b of value.bugs) done.bugs.push(await settle(b, 'by reading it'));
      done.tests = value.tests.flatMap(({ promise, test, why }) =>
        promises[promise - 1] ? [{ promise: promises[promise - 1]!, ...(test ? { test } : {}), why }] : [],
      );
      const today = value.faults.length ? await build(source, manifest, either) : '';
      base = typeof today === 'string' ? undefined : new Stage(today, manifest, subject.examples, stage.answers);
      for (const { promise: number, path, old, new: now, what } of value.faults) {
        const proof = done.promises[number - 1];
        if (!proof) continue;
        say("Trying the app's own tests on a planted fault");
        const result = !base
          ? { says: 'unclear' as const, why: "This app was made before today's parts, so no copy of it can be built." }
          : proof.says === 'kept' && proof.walk
            ? await tryFault({
                source,
                stage: base,
                fault: { path, old, new: now },
                proof: proof.walk,
                scenarios,
                signal: either,
              })
            : {
                says: 'not real' as const,
                why: 'The promise was not shown to be kept, so nothing can show the fault.',
              };
        done.faults.push({ ...result, why: `${what} ${result.why}`, promise: proof.promise });
      }
      return { text: 'Thank you. Stop here.' };
    },
  );
  /** One conversation, and why it ended. */
  const talk = async (request: string, tools: HostTool[]) => {
    let ended = 'done',
      detail = '';
    for await (const event of agent.run(
      {
        folder,
        instructions,
        request,
        photos: [],
        tools,
        model,
        limits: { turns: LIMITS.turns, costUsd: budget.limitUsd },
        budget,
        maxReply: LIMITS.reply,
        mayWrite: () => 'Nothing here can be changed. You only read.',
      },
      either,
    )) {
      if (event.type === 'finished') [ended, detail] = [event.reason, event.detail ?? ''];
    }
    return signal.aborted
      ? 'it was stopped'
      : time.aborted
        ? 'the time was over'
        : ended === 'cost'
          ? 'the money was used up'
          : ended === 'turns'
            ? 'it took too many steps'
            : ended === 'error'
              ? detail || 'the AI service failed'
              : 'it stopped by itself';
  };
  try {
    const about = requestFor(subject, done);
    let why = await talk(`Do part 1 now.\n\n${about}`, [useApp, handIn]);
    if (!handed) done.unfinished = `The agent handed in nothing: ${why}.`;
    else if (repeating) done.unfinished = `Not everything it handed in could be repeated: ${why}.`;
    else if (!either.aborted) {
      // Another conversation, so that reading begins only when nothing of part 1 can change, and doesn't pay for all that was tried.
      open = true;
      await writeSource(source, folder);
      const found = [
        ...done.promises.map(
          (p, i) =>
            `- Promise ${i + 1} is ${p.says}.${p.walk ? ` Walk ${walks.indexOf(p.walk) + 1}: ${JSON.stringify(p.walk)}` : ''}`,
        ),
        ...done.bugs.map((b) => `- ${b.says === 'confirmed' ? 'Bug' : 'Not confirmed'}: ${b.title}`),
      ];
      const code: string[] = [],
        left: string[] = [];
      let size = 0;
      for (const [path, bytes] of [...source]
        .filter(([p]) => p === 'scenario.json' || (/^src\/.*\.tsx?$/.test(p) && !p.startsWith(KIT)))
        .sort((a, b) => a[1].length - b[1].length)) {
        if (size + bytes.length > MOST_CODE) {
          left.push(path);
          continue;
        }
        size += bytes.length;
        code.push(`${path}:\n${bytes.toString()}`);
      }
      why = await talk(
        `Do part 2 now. Part 1 is done, and this came of it:\n${found.join('\n')}\n\n${about}\n\nThe code and the tests of the app${left.length ? `, without ${left.join(', ')}, which you can read` : ''}:\n\n${code.join('\n\n')}`,
        [useApp, report],
      );
      if (!reported) done.unread = `The code and the tests were not judged: ${why}.`;
    }
  } catch (error) {
    // What was paid for and found so far is kept, whatever happened.
    done.unfinished = `The agent stopped: ${signal.aborted ? 'it was stopped' : firstLine(error)}.`;
  } finally {
    await base?.close();
    done.usd = budget.spentUsd;
    await rm(home, { recursive: true, force: true });
  }
}
