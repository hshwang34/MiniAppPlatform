import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Uses } from '../app/catalog.ts';
import { TEMPLATE } from '../app/kit.ts';
import { collectLive, WIDGET, type Problem, type Source } from '../app/source.ts';
import { sameWorld, worldOf } from '../app/worlds.ts';
import type { Checked, Shot } from '../check/result.ts';
import { notAgreed } from './agreed.ts';
import { DRAWING } from './instructions.ts';
import { drawingProblems, widgetOfApp } from './drawing.ts';
import type { RunOptions } from './options.ts';
import { line, type Report } from './report.ts';
import { fingerprint, type RunFolder } from './run-folder.ts';
import { TESTS_FIRST, type TestsFirst } from './tests-first.ts';

/** The files that every app starts with and has to write anew. */
export interface Starter {
  app: string;
  tools: Buffer;
  widget: string;
}
export async function readStarter(): Promise<Starter> {
  const [app, tools, widget] = await Promise.all(
    ['src/App.tsx', 'src/tools.ts', WIDGET].map((path) => readFile(join(TEMPLATE, path))),
  );
  return { app: app!.toString(), tools: tools!, widget: widget!.toString() };
}

/** What was looked at. `found` is what the check itself found. A file that was put back is told to the agent, and is no fault of the app. */
export type Seen = Checked & { repeated?: true; found: Problem[] };

interface About {
  options: RunOptions;
  report: Report;
  uses: Uses;
  kit: Source;
  starter: Starter;
  folder: RunFolder;
  /** Only when the tests come first. */
  first: TestsFirst | undefined;
  ownWidget: boolean;
  signal: AbortSignal;
  /** Hears about each result with the files it is for, before anything is saved. */
  onResult: (source: Source, result: Checked) => void;
}

const refuse = (problems: Problem[], ran: Checked['ran'] = ['rules']): Checked => ({
  passed: false,
  problems,
  ran,
  shots: [],
});
const without = (source: Source): Source => new Map([...source].filter(([path]) => path !== WIDGET));

/** Checks what is in the agent's folder, and remembers what came of it. */
export class AppCheck {
  /**
   * The app comes first, then its widget: the widget is the app's own picture, and there is none before the app is
   * right. While the app is made, every check leaves the widget out, whatever is in its file.
   */
  part: 'app' | 'widget' | 'both';
  /** How often the agent asked for a check of this part. */
  calls = 0;
  /** The last real result, for exactly these files. A check that could not run is never kept. */
  private last: { files: string; result: Checked } | undefined;
  private readonly about: About;
  private readonly atStart: string;

  constructor(about: About) {
    this.about = about;
    this.part = about.options.widget === false ? 'both' : 'app';
    this.atStart = fingerprint(this.part === 'app' ? without(about.options.start) : about.options.start);
  }

  /** The app is done, and its widget is next. */
  toWidget(): void {
    [this.part, this.calls] = ['widget', 0];
  }

  get lastPassed(): boolean {
    return !!this.last?.result.passed;
  }
  /** Tells one state of the files from the next. */
  get lastFiles(): string | undefined {
    return this.last?.files;
  }

  /** What was found before belongs to other tests. */
  forget(): void {
    this.last = undefined;
  }

  /**
   * A result that passed holds for the same files, so they are not checked twice. A result that failed is reused
   * when the agent asks again, but the final check always runs, because a check can fail once by chance.
   */
  async run(final: boolean): Promise<Seen> {
    const { folder, signal } = this.about,
      from = Date.now();
    const { source, problems } = await collectLive(folder.work, signal, this.part !== 'app');
    const written = new Map(source);
    if (this.part === 'app') source.delete(WIDGET);
    const putBack = this.putBack(source),
      files = fingerprint(source);
    const known = this.last?.files === files && (this.last.result.passed || !final) ? this.last.result : undefined;
    const result = known ?? this.refusal(source, problems, files) ?? (await this.look(source));
    this.about.onResult(source, result);
    if (!signal.aborted) {
      this.last = { files, result };
      await folder.save({ files: written, problems: result.problems.map(line) });
    }
    this.note(
      { final, passed: result.passed, ran: result.ran, problems: result.problems.map(line) },
      from,
      !!known,
      known ? [] : result.shots,
    );
    return {
      ...result,
      ...(known ? { repeated: true } : {}),
      found: result.problems,
      ...(result.passed || !putBack.length ? {} : { problems: [...putBack, ...result.problems] }),
    };
  }

  /** While the app is made, nobody has written its listing yet. */
  private look(source: Source): Promise<Checked> {
    const { options, first, signal } = this.about;
    return options.checker.check(source, signal, ...(first && this.part === 'app' ? (['proof'] as const) : []));
  }

  /** Writes down a check, also one that could not run. */
  note(check: Report['checks'][number], from: number, repeated = false, shots: Shot[] = []): void {
    this.about.report.checks.push(check);
    this.about.options.onCheck?.({ ...check, part: this.part, repeated, seconds: (Date.now() - from) / 1000, shots });
  }

  /**
   * Kept files are put back in the copy that is checked and delivered. Nothing is written into the agent's folder from
   * here, because the agent could have made a link of any part of it.
   */
  private putBack(source: Source): Problem[] {
    const { options, first } = this.about,
      problems: Problem[] = [];
    const back = (files: Source | undefined, why: string) => {
      for (const [path, bytes] of files ?? []) {
        if (source.get(path)?.equals(bytes)) continue;
        source.set(path, bytes);
        problems.push({ group: 'rules', message: `${path} was changed. ${why}` });
      }
    };
    back(
      options.kept,
      'The person agreed to that file, so it is put back as it was for every check and for the finished app. Put what you need into a file of your own.',
    );
    back(
      first?.files,
      'It is locked with the tests, so it is put back as it was. Use correct_test if the test itself is wrong.',
    );
    return problems;
  }

  /** What can be said without building the app. */
  private refusal(source: Source, problems: Problem[], files: string): Checked | undefined {
    const { options, first, starter, uses } = this.about,
      { part } = this;
    if (first && !first.files) return refuse([{ group: 'rules', message: TESTS_FIRST }], []);
    if (problems.length) return refuse(problems);
    // The start passes every check, so only this says that no app was made.
    if (part !== 'widget' && files === this.atStart && !options.finished) return refuse([UNCHANGED], []);
    // A try that broke off before it reached the screen would pass too, with the screen that every app starts with.
    const hasScreen = source.get('src/App.tsx')?.toString() !== starter.app;
    if (options.finished === 'part' && !options.hasEarlier && !hasScreen) return refuse([UNCHANGED], []);
    const unlike = notAgreed(uses, source);
    if (unlike.length) return refuse(unlike);
    if (part !== 'widget') return undefined;
    if (source.get(WIDGET)?.toString() === starter.widget) return refuse([NO_WIDGET]);
    const wrong = this.widgetProblems(source);
    return wrong.length ? refuse(wrong) : undefined;
  }

  /**
   * A new widget shows the app's own drawing, or the world that was chosen for it from three. One that is left as it
   * was is not asked, and one that is only brought up to date keeps its own.
   */
  private widgetProblems(source: Source): Problem[] {
    const { options, ownWidget, kit, report } = this.about;
    // A widget that broke off while it was made never passed, so it is not one to leave as it was.
    const halfMade = ownWidget && options.finished === 'app' && (!options.hasEarlier || options.start.has(DRAWING));
    if (!halfMade && options.start.get(WIDGET)?.toString() === source.get(WIDGET)?.toString()) return [];
    if (ownWidget) return [...drawingProblems(source), ...widgetOfApp(source, kit)];
    const world = worldOf(source),
      chosen = report.world ?? worldOf(options.start);
    if (!world || !chosen)
      return [
        {
          group: 'widget',
          message: `${WIDGET} doesn't say what the widget is, or it was never chosen. Call choose_world with three ideas, and write the one you draw into the file: export const world = 'a departure board';`,
        },
      ];
    return sameWorld(world, chosen)
      ? []
      : [
          {
            group: 'widget',
            message: `The widget says it is ${world}, and you chose ${chosen}. Draw what you chose, or choose again with choose_world.`,
          },
        ];
  }
}

const UNCHANGED: Problem = {
  group: 'build',
  message: 'Nothing in the app has been changed yet. Write the app that the plan describes, then call check_app.',
};
const NO_WIDGET: Problem = {
  group: 'widget',
  message: `${WIDGET} is still the one that every app starts with. Write this app's own widget, as "The widget" in your instructions says, then call check_app.`,
};
