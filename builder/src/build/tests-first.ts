import { createHash } from 'node:crypto';
import { rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { z } from 'zod';
import type { HostTool, ToolReply } from '../agent/types.ts';
import type { Checker } from '../check/result.ts';
import { untested } from './explain.ts';
import type { Plan } from '../app/plan.ts';
import type { Source } from '../app/source.ts';
import { firstShape, type Locked, type Technical } from './technical.ts';

/** What the tests stand on: their steps, and the tools and examples that the steps name. */
export const TEST_FILES = ['app.json', 'scenario.json'] as const;
/** How often a locked test can be corrected in one build. */
const CORRECTIONS = 6;
const REASONS = ['name', 'more than agreed', 'impossible', 'mistake'] as const;

const correctionShape = z.strictObject({
  file: z.enum(TEST_FILES),
  because: z
    .enum(REASONS)
    .describe(
      '"name": a button or field is called something else, and the new name is better for the person. "more than agreed": the test asks for something nobody agreed to. "impossible": no mini-app can do it. "mistake": the test or the example is wrong in itself, such as a wrong day or sum.',
    ),
  why: z
    .string()
    .trim()
    .min(20)
    .max(300)
    .describe('What is wrong with the test, by the agreed plan. That the app does something else is no reason.'),
  edits: z
    .array(
      z.strictObject({ old: z.string().min(1).describe('Text that is in the file exactly once.'), new: z.string() }),
    )
    .min(1)
    .max(20),
});

type Scenarios = { name: string }[];
const scenariosIn = (files: Source): Scenarios => {
  try {
    const { scenarios } = JSON.parse(files.get('scenario.json')?.toString() ?? '') as { scenarios?: Scenarios };
    return Array.isArray(scenarios) ? scenarios.filter((s) => typeof s?.name === 'string') : [];
  } catch {
    return [];
  }
};
const replaces = (files: Source) => {
  try {
    return !!(JSON.parse(files.get('scenario.json')!.toString()) as { replaced?: unknown[] }).replaced?.length;
  } catch {
    return false;
  }
};
/** The tests that are not the same in both. */
const changedTests = (was: Source, is: Source) => {
  const old = new Map(scenariosIn(was).map((s) => [s.name, JSON.stringify(s)])),
    now = new Map(scenariosIn(is).map((s) => [s.name, JSON.stringify(s)]));
  return [...new Set([...old.keys(), ...now.keys()])].filter((name) => old.get(name) !== now.get(name));
};

/** Says which two files were locked, and for which statements. */
const print = (files: Source, plan: Plan) =>
  createHash('sha256')
    .update(JSON.stringify([plan.statements, ...TEST_FILES.map((path) => files.get(path)?.toString('base64') ?? null)]))
    .digest('hex');
/** True when these files hold exactly the tests that were locked for what is agreed now. Anything else was never checked. */
export const stillLocked = (
  technical: Technical | undefined,
  files: Source,
  plan: Plan | undefined,
): technical is Locked => !!plan && !!technical?.corrections && technical.locked === print(files, plan);

export const TESTS_FIRST =
  'The tests come first. Write app.json and scenario.json, and hand them in with hand_in_tests. No other file can be written before that.';
const LOCKED =
  'This file is locked, because the tests stand on it. Change the app so that it passes. If the test itself is wrong, use correct_test and say why.';
const NEXT_REPLY =
  'The tests were only just locked. Read what the hand-in answered, and write the app in your next reply.';
const CRASHED = 'The tests could not be tried. This is not a problem in your files. Try once more, then stop.';
const LISTING_LAST = 'The listing comes last, with the widget, when the app has passed.';

interface Desk {
  checker: Checker;
  signal: AbortSignal;
  plan: Plan;
  /** Where the agent works. */
  folder: string;
  /** What the agent has written, as a copy, and what is wrong with any of it. */
  collect(): Promise<{ source: Source; problems: string[] }>;
  /** What the two files ask for that nobody agreed to. */
  notAgreed(tests: Source): string[];
  /** The two files on top of the app that every build starts from, which shows and saves nothing. */
  onEmptyApp(tests: Source): Source;
  /** What the replies have cost so far. It grows with every reply, which tells one reply from the next. */
  spentUsd(): number;
  /** True once the app has passed and its widget and listing are made. */
  finishing(): boolean;
  say(text: string): void;
  /** After the hand-in, and after each correction. */
  onLock(technical: Locked): Promise<void>;
}

const only = (source: Source): Source =>
  new Map([...source].filter(([path]) => (TEST_FILES as readonly string[]).includes(path)));

/**
 * Keeps the order of a build: first the tests, then the app that has to pass them, then its widget and listing. The
 * same agent does all three in one talk, so nothing has to be read again. Our code holds the lock.
 */
export class TestsFirst {
  private readonly desk: Desk;
  private locked: Source | undefined;
  private technical: Locked | undefined;
  private lockedAt = 0;

  /** `before`: what an earlier try had handed in. */
  constructor(desk: Desk, before?: { technical: Locked; source: Source }) {
    this.desk = desk;
    if (before) [this.technical, this.locked] = [before.technical, only(before.source)];
  }

  /** The files as they were handed in. Every check uses these, whatever is in the folder. */
  get files(): Source | undefined {
    return this.locked;
  }

  mayWrite(path: string): true | string {
    const isTest = (TEST_FILES as readonly string[]).includes(path);
    if (!this.locked) return isTest || TESTS_FIRST;
    if (isTest) return LOCKED;
    if (this.lockedAt && this.desk.spentUsd() <= this.lockedAt) return NEXT_REPLY;
    return path !== 'listing.json' || this.desk.finishing() || LISTING_LAST;
  }

  /** What is wrong with the two files before there is an app. */
  private async wrong(tests: Source, technical: Pick<Technical, 'untestable'>): Promise<string[]> {
    const { statements } = this.desk.plan;
    const named = scenariosIn(tests).map((s) => s.name),
      excused = technical.untestable ?? [];
    const missing = untested(named, statements).filter(
      (text) => !excused.some((e) => statements[e.statement - 1] === text),
    );
    const unknown = excused.filter((e) => e.statement > statements.length);
    const early = [
      ...(missing.length
        ? [
            `No scenario is named after these statements of the agreed plan. Give each one a scenario with the statement as its name:\n${missing.map((text) => `- ${text}`).join('\n')}`,
          ]
        : []),
      ...(unknown.length
        ? [
            `The agreed plan has ${statements.length} statements, so there is no number ${unknown.map((e) => e.statement).join(' or ')}.`,
          ]
        : []),
      ...(excused.length >= statements.length ? ['At least one statement can be tested.'] : []),
      ...(replaces(tests) ? ['scenario.json: leave "replaced" out. A new app replaces nothing.'] : []),
      ...this.desk.notAgreed(tests),
    ];
    // The files are read even so, because one answer that names everything saves a try.
    const found = (await this.desk.checker.tests?.(this.desk.onEmptyApp(tests), this.desk.signal)) ?? [];
    return [...early, ...found];
  }

  private readonly handIn: HostTool = {
    name: 'hand_in_tests',
    description:
      'Hands in app.json and scenario.json with your short technical plan, before there is any code. They are read, and each test is run on an empty app, where it must fail. Then they are locked.',
    input: firstShape,
    run: async (input: unknown): Promise<ToolReply> => {
      const no = (text: string) => ({ isError: true, text });
      if (this.locked) return no('The tests are already locked. Write the app. If a test is wrong, use correct_test.');
      const read = firstShape.safeParse(input);
      if (!read.success) return no(z.prettifyError(read.error));
      const { source, problems } = await this.desk.collect();
      // An earlier try can have left code with mistakes, which can't be mended before the tests are locked.
      const mine = problems.filter((problem) => TEST_FILES.some((path) => problem.includes(`${path} `)));
      if (mine.length) return no(mine.join('\n'));
      this.desk.say('Trying the tests on an empty app');
      const tests = only(source);
      // The error itself can name folders on this computer, and this goes to the AI service.
      const wrong = await this.wrong(tests, read.data).catch(() => undefined);
      if (this.desk.signal.aborted) return no('The run was stopped.');
      if (!wrong) return no(CRASHED);
      if (wrong.length) return no(`Not locked yet.\n${wrong.join('\n')}`);
      [this.locked, this.technical, this.lockedAt] = [
        tests,
        { ...read.data, locked: print(tests, this.desk.plan), corrections: [] },
        this.desk.spentUsd(),
      ];
      await this.desk.onLock(this.technical);
      return {
        text: `Locked. ${scenariosIn(tests).length} tests fail on the empty app, as they should. Now write the app that passes them.`,
      };
    },
  };

  private readonly correct: HostTool = {
    name: 'correct_test',
    description: `Corrects a locked file when the test is wrong and not the app. At most ${CORRECTIONS} times. It is written down with your reason, and people read it.`,
    input: correctionShape,
    run: async (input: unknown): Promise<ToolReply> => {
      const no = (text: string) => ({ isError: true, text });
      if (!this.locked || !this.technical) return no('Nothing is locked yet. Change the file itself.');
      const read = correctionShape.safeParse(input);
      if (!read.success) return no(z.prettifyError(read.error));
      const { corrections } = this.technical;
      if (corrections.length >= CORRECTIONS) return no('No corrections are left. Change the app so that it passes.');
      const { file, because, why, edits } = read.data;
      let text = this.locked.get(file)!.toString();
      for (const [i, edit] of edits.entries()) {
        const times = text.split(edit.old).length - 1;
        if (times !== 1)
          return no(
            `Nothing was changed. Edit ${i + 1}: the old text is there ${times} times. It must be there exactly once.`,
          );
        text = text.replace(edit.old, () => edit.new);
      }
      const tests: Source = new Map([...this.locked, [file, Buffer.from(text)]]);
      const wrong = await this.wrong(tests, this.technical).catch(() => undefined);
      if (this.desk.signal.aborted) return no('The run was stopped.');
      if (!wrong) return no(CRASHED);
      if (wrong.length) return no(`Nothing was changed.\n${wrong.join('\n')}`);
      this.technical = {
        ...this.technical,
        locked: print(tests, this.desk.plan),
        corrections: [...corrections, { file, because, why, tests: changedTests(this.locked, tests) }],
      };
      this.locked = tests;
      // Never through a link that something may have left in its place.
      const path = join(this.desk.folder, file);
      await rm(path, { force: true });
      await writeFile(path, text, { flag: 'wx' });
      await this.desk.onLock(this.technical);
      return { text: `Corrected, and locked again. ${CORRECTIONS - corrections.length - 1} corrections are left.` };
    },
  };

  get tools(): HostTool[] {
    return [this.handIn, this.correct];
  }
}
