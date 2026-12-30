import type { CodingAgent } from '../agent/types.ts';
import { resetsAssistantAccess } from '../app/compat.ts';
import { hashes, type Source } from '../app/source.ts';
import { usesOfApp } from '../build/agreed.ts';
import { readCheckpoint } from '../build/checkpoint.ts';
import { AGAIN, SIMPLER } from '../build/explain.ts';
import { LIMITS } from '../build/options.ts';
import { usd, type Report } from '../build/report.ts';
import { requestText } from '../build/request.ts';
import { runBuilder } from '../build/run.ts';
import { DESIGN, type Agreed } from '../check/agreed.ts';
import type { CheckedApp, Checker, Shot } from '../check/result.ts';
import { newAppId, type Versions } from '../deliver/versions.ts';
import { kindOf, type Guard } from '../safety/guard.ts';
import type { Conversation } from './conversation.ts';
import { askToGoOn, LEAVE, refused, showPlan, stop } from './endings.ts';
import type { FirstLook } from './first-look.ts';
import { keepPicture, photosOf } from './pictures.ts';
import { listingOf, showPreview } from './preview.ts';
import type { Log, Progress } from './progress.ts';
import { keepTry, type Runs } from './runs.ts';
import type { Spending } from './spending.ts';
import { emit, hasBase, saidBy, type Entry, type Store } from './store.ts';
import type { Traces } from './traces.ts';

interface About {
  store: Store;
  versions: Versions;
  runs: Runs;
  agent: CodingAgent;
  guard: Guard | null;
  model: string;
  instructions: string;
  ownWidget: boolean;
  testsFirst: boolean;
  /** Left out when projects start without a designer. */
  conversation: Conversation | undefined;
  firstLook: FirstLook;
  progress: Progress;
  spending: Spending;
  traces: Traces | undefined;
  checker: (appId: string, delivered: number | null, agreed?: Agreed, said?: string[]) => Promise<Checker>;
  log: Log;
}

/** Builds or changes an app, and shows the person what came of it: a preview, a question or why it stopped. */
export class Building {
  private readonly about: About;

  constructor(about: About) {
    this.about = about;
  }

  /** Returns false when it was stopped before it had a result. */
  async build(id: string, signal: AbortSignal): Promise<boolean> {
    const { store, conversation, firstLook, progress, runs, spending } = this.about;
    // Without a design conversation, a change goes straight to the build, so its words are looked at here.
    if (!conversation && !(await firstLook.mayGoOn(id, signal))) return !signal.aborted;
    const { drawn, agree } = store.get(id).work;
    if (agree) await conversation!.submit(id); // Only a conversation ends with an agreement.
    const started = await store.change(id, ({ work }) => {
      work.runs++;
      work.building = { run: work.runs };
      if (work.finished && work.drawn !== drawn) work.finished = 'more';
      work.appId ??= newAppId();
    });
    const { project, work } = started;
    const run = runs.home(id, work.runs),
      earlier = await runs.tried(started);
    if (work.plan)
      await progress.change(id, (entry) => {
        entry.project.step = 'building';
      });
    await progress.report(id, project.version || work.held ? 'Changing your app' : 'Building your app');
    const { report, show } = await this.run(started, run, !!earlier, signal);
    await spending.paid(id, report.estimatedCostUsd);
    if (signal.aborted) return false;
    const saved = report.saved && (await readCheckpoint(run));
    if (report.outcome === 'declined') await conversation?.leave(id);
    await store.change(id, (entry) => {
      if (show) return show(entry);
      if (report.outcome === 'declined') return this.decline(entry, report);
      if (refused(entry, report.plan)) return;
      const next = entry.work;
      if (report.technical) next.technical = report.technical;
      // Going on starts from what is there. Building everything again would cost as much as the first time.
      // A run that changed nothing leaves the try before it as the place to go on from.
      if (report.outcome === 'agent-failed' && (saved || report.technical || earlier)) {
        if (saved) keepTry(next, next.runs, saved);
        return askToGoOn(entry, report.message.replace(' Nothing was installed.', ''));
      }
      if (saved) next.attempt = next.runs;
      if (report.outcome === 'checks-failed' && report.decision) return askWhatToDo(entry, report, report.decision);
      this.stopShort(entry, report);
    });
    return true;
  }

  /** Runs the builder. `show` puts the checked app before the person, and is there only when an app passed. */
  private async run(
    started: Entry,
    run: string,
    goesOn: boolean,
    signal: AbortSignal,
  ): Promise<{ report: Report; show?: (entry: Entry) => void }> {
    const { store, versions, runs, agent, guard, model, instructions, ownWidget, traces, progress, spending } =
      this.about;
    const { project, work } = started,
      { id } = project,
      appId = work.appId!,
      said = saidBy(started);
    // The person has picked nothing else since, so what was planned and drawn still says what the app must be.
    const asBefore = [undefined, '', AGAIN].includes(work.fix?.choice);
    const design: Source | undefined = work.design ? new Map([[DESIGN, Buffer.from(work.design)]]) : undefined;
    // The design the person agreed to wins. Once they chose to leave a part out or agreed to something else, the
    // draft's screens no longer say what the app must show, but its file stays.
    const agreed: Agreed | undefined = work.design
      ? { css: work.design, ...(work.layout && !work.agreed && asBefore ? { html: work.layout.html } : {}) }
      : undefined;
    let show: ((entry: Entry) => void) | undefined;
    const report = await runBuilder({
      request: requestText(work, hasBase(started)),
      photos: await photosOf(store, work),
      ...(work.plan ? { plan: work.plan } : {}),
      // An unfinished try may ask for more than anyone agreed to, so what it asks for never counts.
      uses: work.uses ?? usesOfApp(await runs.base(started, false)),
      agent,
      guard,
      model,
      instructions,
      start: new Map([...(await runs.base(started)), ...(design ?? [])]),
      ...(design ? { kept: design } : {}),
      checker: await this.about.checker(appId, project.version, agreed, said),
      testsFirst: this.about.testsFirst && !hasBase(started),
      ...(asBefore && work.technical ? { technical: work.technical } : {}),
      ownWidget,
      worlds: await versions.worlds(appId),
      hasEarlier: project.version !== null,
      ...(goesOn ? { finished: work.finished ?? 'part' } : {}),
      limits: { costUsd: Math.min(LIMITS.costUsd - work.spentUsd, spending.left(work)) },
      signal,
      keepIn: run,
      onPlan: (plan) =>
        void progress.change(id, (entry) => {
          showPlan(entry, plan);
          entry.project.step = 'building';
        }),
      onProgress: (text) => void progress.report(id, text),
      onCheck: (check) => traces?.check(check),
      accept: async (app, { replaced = [], withoutWidget }, shots) => {
        show = await this.hold(run, app, shots, {
          delivered: project.version,
          said,
          replaced,
          noWidget: !!withoutWidget,
        });
      },
    });
    return { report, ...(show ? { show } : {}) };
  }

  /** Keeps a checked app until the person decides, and hands back what shows it to them. */
  private async hold(
    run: string,
    app: CheckedApp,
    shots: Shot[],
    about: {
      delivered: number | null;
      said: string[];
      replaced: { scenario: string; because: string }[];
      noWidget: boolean;
    },
  ): Promise<(entry: Entry) => void> {
    const { store, versions, runs } = this.about,
      { manifest } = app;
    await runs.hold(run, app, shots);
    const listed = listingOf(app, about.said);
    const pictures = await Promise.all(shots.slice(0, 8).map((shot) => keepPicture(store, shot.png, shot.name)));
    // Not the latest one, which may have failed to be signed and so never reached the phone.
    const before = about.delivered === null ? undefined : await versions.read(manifest.id, about.delivered);
    const resetsAccess = !!before && resetsAssistantAccess(before.manifest, manifest);
    return (entry) => {
      const { work } = entry;
      for (const key of ['attempt', 'technical', 'finished', 'fix'] as const) delete work[key];
      work.held = {
        run: work.runs,
        version: manifest.versionCode,
        source: hashes(app.source),
        web: hashes(app.web),
        listed: !!listed.listing,
        ...(work.drawn ? { drawn: work.drawn } : {}),
      };
      showPreview(entry, {
        manifest,
        listed,
        pictures,
        resetsAccess,
        replaced: about.replaced,
        noWidget: about.noWidget,
      });
    };
  }

  private decline(entry: Entry, report: Report) {
    const { work } = entry;
    this.about.log(
      `The safety check stopped a build: ${report.safety?.map(kindOf).find((kind) => kind !== 'fine') ?? 'the builder declined'}.`,
    );
    // Neither an app that was turned away nor its half-finished files are a place to go on from.
    // The words, the plan and the drawing led here, so the next build must not be asked for them again.
    for (const key of [
      'attempt',
      'technical',
      'finished',
      'fix',
      'layout',
      'sketches',
      'plan',
      'agreed',
      'agree',
      'design',
      'drawn',
      'left',
      'uses',
    ] as const)
      delete work[key];
    work.said = [];
    stop(entry, 'declined', report.message);
  }

  /** The build ended without an app and without a question. What its checks found is kept for the next message. */
  private stopShort(entry: Entry, { outcome, message, checks }: Report) {
    const { work } = entry,
      { mostUsd } = this.about.spending;
    if ((outcome === 'limit' || outcome === 'unchecked') && checks.length) {
      work.fix = { choice: '', problems: lastProblems(checks) };
      delete work.finished;
      if (outcome === 'unchecked' && checks.at(-1)!.passed) work.finished = 'same';
    }
    // Another try with this little left would only start and stop, so none is offered.
    const over = outcome === 'limit' && !this.about.spending.enoughToBuild(work);
    const why = over
      ? ` Too little is left of the limit of ${usd(mostUsd!)} for this app to try again. The limit is set where the builder is started on your computer, with --most.`
      : '';
    stop(entry, outcome === 'limit' ? 'limit' : 'failed', message + why, over);
  }
}

/** The app fails its checks, and the person says how to go on. */
function askWhatToDo(
  entry: Entry,
  { checks }: Report,
  { problem, question, stillWorks, fixes }: NonNullable<Report['decision']>,
) {
  const { project, work } = entry;
  // Trying the same thing again has just failed the same way, so it is not offered a third time.
  const again = work.fix?.choice === AGAIN && work.fix.asked === problem;
  const ways = again ? [fixes[1] && fixes[1] !== LEAVE ? fixes[1] : SIMPLER, LEAVE] : fixes;
  project.step = 'building';
  delete work.finished;
  work.fix = { choice: '', problems: lastProblems(checks), asked: problem };
  emit(entry, {
    type: 'question',
    problem: again ? `It still fails after another try. ${problem}` : problem,
    question: again ? 'What should I do instead?' : question,
    stillWorks,
    choices: ways.map((label, i) => ({ id: `fix-${i + 1}`, label })),
  });
  project.running = false;
}

/** What the last whole check found. The next agent reads it. */
const lastProblems = (checks: Report['checks']) => checks.findLast((c) => !c.crashed)?.problems ?? [];
