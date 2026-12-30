import { z } from 'zod';
import { AppBrowser, firstLine, Stuck, toUtc, type AppPage, type Look } from '../browser/browser.ts';
import { Inspector } from '../browser/layout.ts';
import {
  conditionsOf,
  settingProblems,
  settings,
  showStep,
  step as appStep,
  takeStep,
  type Scenario,
  type Step as AppStep,
} from '../browser/scenario.ts';
import { WIDGET_PAGE, type Web } from '../app/bundle.ts';
import { isOutside } from '../app/catalog.ts';
import { TODAY } from '../check/places.ts';
import type { Saved } from '../check/trial.ts';
import { WIDGET_SIZES } from '../check/widget.ts';
import { FakeGateway, Refusal, type Change, type ToolOutcome } from '../gateway/fake.ts';
import type { JsonObject, Manifest } from '../app/manifest.ts';
import { manyFrom } from '../app/samples.ts';

const size = z.enum(['small', 'wide']).optional().describe('Small unless you say wide.');
const words = z.string().min(1).max(200);
/** What a scenario can't do: the widget, the clock, and what is really saved. */
const more = z.discriminatedUnion('do', [
  z.strictObject({ do: z.literal('showWidget'), size }),
  z.strictObject({ do: z.literal('expectWidget'), text: words, size }),
  z.strictObject({ do: z.literal('expectNoWidget'), text: words, size }),
  z.strictObject({ do: z.literal('pressWidget'), name: words.describe('What the button says or is called.'), size }),
  z
    .strictObject({
      do: z.literal('moveClock'),
      hours: z
        .number()
        .int()
        .min(1)
        .max(24 * 40),
    })
    .describe('The person closes the app and opens it again that much later.'),
  z.strictObject({
    do: z.literal('expectSaved'),
    type: words.describe('A data type of the app.'),
    count: z.number().int().min(0).max(1000),
  }),
]);
export const MOST_STEPS = 25;
export const walkShape = z.strictObject({
  data: z.enum(['empty', 'examples', 'many']).describe('What is saved before the first step.'),
  steps: z.array(z.union([appStep, more])).max(MOST_STEPS),
  dark: z.boolean().optional(),
  ...settings,
});
export type Walk = z.infer<typeof walkShape>;
export type WalkStep = Walk['steps'][number];
type OwnStep = z.infer<typeof more>;

/** `expect`: something the walk expected was not so. `app`: the app itself reported an error. `do`: the step could not be done, so the walk proves nothing. */
export type Kind = 'expect' | 'app' | 'do';
export interface Walked {
  /** What came of each step that was tried. */
  steps: { says: string; wrong?: string }[];
  /** The first thing that went wrong. */
  stopped?: { step: number; kind: Kind; why: string };
  /** The words on the screen at the end. */
  shows: string;
  png?: Uint8Array;
  /** The last widget that was drawn. */
  widget?: WidgetSeen;
  /** What the last press on the widget changed. */
  pressed?: Change[];
  /** Everything that is saved at the end. */
  saved?: { type: string; data: JsonObject }[];
}
export interface WidgetSeen {
  text: string;
  label: string;
  buttons: { name: string; label: string }[];
  png?: Uint8Array;
}

export const START: Look = { now: `${TODAY}T09:00:00`, zone: 'Europe/London' };
const WIDGET_MS = 4000;
const WALK_MS = 60_000;
const OWN = new Set(more.options.map((o) => o.shape.do.value as string));
const isOwn = (step: WalkStep): step is OwnStep => OWN.has(step.do);
const isExpecting = (step: WalkStep) =>
  step.do.startsWith('expect') ||
  (step.do === 'callTool' && (step.expectText !== undefined || step.expectChanges !== undefined));
/** Whether the walk ends by looking whether something is true. Without that, it shows nothing about what was done before. */
export const proves = (walk: Walk) => {
  const last = walk.steps.at(-1);
  return !!last && isExpecting(last);
};
const plain = (text: string) => text.toLowerCase().replace(/\s+/g, ' ').trim();
export const sayStep = (step: WalkStep) =>
  isOwn(step)
    ? [
        step.do,
        ...Object.entries(step)
          .filter(([k]) => k !== 'do')
          .map(([, v]) => JSON.stringify(v)),
      ].join(' ')
    : showStep(step);

/** What is wrong with a walk before anything is opened. */
export function walkProblems(walk: Walk, manifest: Manifest, hasWidget: boolean): string[] {
  return [
    ...walk.steps.flatMap((s) =>
      s.do === 'callTool' && !manifest.tools.some((t) => t.name === s.tool)
        ? [`The app has no tool called ${s.tool}.`]
        : s.do === 'expectSaved' && !manifest.dataTypes.some((t) => t.name === s.type)
          ? [
              `The app has no data type called ${s.type}. It has: ${manifest.dataTypes.map((t) => t.name).join(', ') || 'none'}.`,
            ]
          : !hasWidget && /widget/i.test(s.do)
            ? ['This app has no widget.']
            : [],
    ),
    ...settingProblems(asScenario(walk), manifest).map((p) => p.replace('scenario.json, "Your walk": ', '')),
  ];
}
const asScenario = ({ steps: _, dark: __, ...rest }: Walk): Scenario => ({ name: 'Your walk', steps: [], ...rest });

const local = (ms: number, zone: string) =>
  new Intl.DateTimeFormat('sv-SE', { timeZone: zone, dateStyle: 'short', timeStyle: 'medium' })
    .format(ms)
    .replace(' ', 'T');

/** A finished app that can be used again and again. Every walk has data, a platform and a clock of its own. */
export class Stage {
  readonly web: Web;
  readonly manifest: Manifest;
  readonly examples: Saved;
  /** Made-up answers of the app's own addresses, for walks that give none. */
  readonly answers: NonNullable<Walk['web']>;
  private browser: AppBrowser | undefined;

  constructor(web: Web, manifest: Manifest, examples: Saved, answers: NonNullable<Walk['web']> = {}) {
    [this.web, this.manifest, this.examples, this.answers] = [web, manifest, examples, answers];
  }

  get hasWidget() {
    return this.web.has(WIDGET_PAGE);
  }

  saved(data: Walk['data']): Saved {
    if (data === 'empty') return {};
    if (data === 'examples') return this.examples;
    return Object.fromEntries(
      Object.entries(this.examples).map(([name, items]) => [
        name,
        manyFrom(
          items,
          this.manifest.dataTypes.find((t) => t.name === name),
        ),
      ]),
    );
  }

  /** Throws only when the browser fails, which says nothing about the app. */
  async walk(walk: Walk, signal?: AbortSignal, place = START): Promise<Walked> {
    signal?.throwIfAborted();
    const browser = (this.browser ??= await AppBrowser.launch());
    let late = false;
    // An app in an endless loop can only be ended together with its browser.
    const stop = () => {
      this.browser = undefined;
      void browser.close();
    };
    const timer = setTimeout(() => {
      late = true;
      stop();
    }, WALK_MS);
    signal?.addEventListener('abort', stop, { once: true });
    try {
      return await new Visit(browser, this, walk, place).go();
    } catch (error) {
      signal?.throwIfAborted();
      if (!late && !(error instanceof Stuck)) {
        // Nothing that runs in a broken browser can be believed, so the next walk gets a new one.
        if (this.browser === browser) stop();
        throw error;
      }
      if (this.browser === browser) stop();
      // A long walk on a slow computer is nobody's fault. Only a page that doesn't answer one question is stuck.
      if (late)
        return {
          steps: [],
          shows: '',
          stopped: { step: 0, kind: 'do', why: 'The whole walk took too long. Make it shorter.' },
        };
      return {
        steps: [],
        shows: '',
        stopped: { step: 0, kind: 'app', why: 'The page stopped answering. It may be in an endless loop.' },
      };
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', stop);
    }
  }

  async close() {
    const { browser } = this;
    this.browser = undefined;
    await browser?.close();
  }
}

/** One walk. */
class Visit {
  private readonly browser: AppBrowser;
  private readonly stage: Stage;
  private readonly plan: Walk;
  private readonly place: Look;
  private readonly clock: { ms: number };
  private readonly gateway: FakeGateway;
  private widget: WidgetSeen | undefined;
  private pressed: Change[] | undefined;

  constructor(browser: AppBrowser, stage: Stage, plan: Walk, place: Look) {
    [this.browser, this.stage, this.plan, this.place, this.clock] = [browser, stage, plan, place, { ms: toUtc(place) }];
    const own = conditionsOf(asScenario({ ...plan, web: { ...stage.answers, ...plan.web } }), stage.manifest);
    // All is allowed and works, unless the walk says otherwise.
    const grants = Object.fromEntries(
      stage.manifest.access.filter(isOutside).map((a) => [a.capability === 'web' ? 'web' : a.name, 'allowed' as const]),
    );
    this.gateway = new FakeGateway(stage.manifest, {
      now: () => this.clock.ms,
      zone: place.zone,
      conditions: { ...own, grants: plan.access ? (own.grants ?? {}) : { ...grants, ...own.grants } },
    });
    const start = this.clock.ms;
    for (const [type, items] of Object.entries(stage.saved(plan.data)))
      this.gateway.seed(type, items, (i) => start - (items.length - i) * 60_000);
  }

  private get look(): Look {
    return { ...this.place, now: local(this.clock.ms, this.place.zone), dark: !!this.plan.dark };
  }

  async go(): Promise<Walked> {
    const app = await this.browser.open(this.stage.web, this.gateway.openScreen(), this.look);
    const steps: Walked['steps'] = [];
    let stopped: Walked['stopped'];
    // The app's own errors come first: what fails after a crash only follows from it.
    const fault = () =>
      app.problems[0] ??
      app.session.refusals
        .filter((r) => ['INVALID_INPUT', 'APP_ACCESS_MISSING'].includes(r.reason))
        .map((r) => `The app sent something the platform refused: ${r.message}`)[0];
    try {
      const early = fault();
      if (early) stopped = { step: 0, kind: 'app', why: early };
      for (const [i, step] of this.plan.steps.entries()) {
        if (stopped) break;
        const done = await this.take(app, step),
          broken = fault();
        if (app.page.isClosed()) throw new Error('The browser closed.');
        const silent = typeof done === 'string' && isExpecting(step) ? this.unanswered() : undefined;
        const wrong = broken ?? (typeof done === 'string' ? done : done?.why);
        steps.push({ says: sayStep(step), ...(wrong ? { wrong } : {}) });
        if (wrong)
          stopped = {
            step: i + 1,
            kind: broken
              ? 'app'
              : typeof done === 'object'
                ? done.kind
                : isExpecting(step) && !silent
                  ? 'expect'
                  : 'do',
            why: silent ? `${wrong} ${silent}` : wrong,
          };
      }
      const shows = await this.words(app);
      const png = await app.page.screenshot({ timeout: 5000 }).catch(() => undefined);
      return {
        steps,
        shows,
        ...(stopped ? { stopped } : {}),
        ...(png ? { png } : {}),
        ...(this.widget ? { widget: this.widget } : {}),
        ...(this.pressed ? { pressed: this.pressed } : {}),
        saved: this.gateway.all().map(({ type, data }) => ({ type, data })),
      };
    } finally {
      await app.close();
    }
  }

  /** An address that nobody made up an answer for. What the app shows then is not its fault. */
  private unanswered(): string | undefined {
    const known = { ...this.stage.answers, ...this.plan.web };
    const url = this.gateway.outside.calls
      .filter((c) => c.what === 'web' && c.refused === 'SERVICE_FAILED')
      .map((c) => (JSON.parse(c.asked) as [string, { url: string }])[1].url)
      .find((u) => !known[u]);
    return (
      url &&
      `The app asked for ${url}, and there is no made-up answer for it, so this proves nothing. Give one in "web".`
    );
  }

  private async words({ page }: AppPage) {
    return (
      await page
        .locator('body')
        .innerText({ timeout: 3000 })
        .catch(() => '')
    )
      .replace(/\s*\n\s*/g, '\n')
      .trim();
  }

  private async take(app: AppPage, step: WalkStep): Promise<string | { kind: Kind; why: string } | undefined> {
    if (step.do === 'callTool') return this.call(app, step);
    if (!isOwn(step)) return takeStep(app, step);
    switch (step.do) {
      case 'moveClock': {
        const ms = step.hours * 3_600_000;
        this.clock.ms += ms;
        this.gateway.outside.wait(ms / 1000);
        await app.page.clock.fastForward(ms);
        await app.settle();
        await app.load(); // Whether an app that stays open notices the new day is looked at by the checks.
        return undefined;
      }
      case 'expectSaved': {
        await app.settle();
        const count = this.gateway.all(step.type).length;
        return count === step.count ? undefined : `${count} saved, not ${step.count}.`;
      }
      case 'pressWidget':
        return this.press(app, step);
      case 'showWidget':
        return this.draw(app, step.size);
      default: {
        const broken = await this.draw(app, step.size);
        if (broken) return broken;
        const { text, label } = this.widget!,
          there = plain(`${text}\n${label}`).includes(plain(step.text));
        return there === (step.do === 'expectWidget')
          ? undefined
          : `${there ? 'It is' : 'It is not'} there. The widget says: ${JSON.stringify(text)}. Read aloud: ${JSON.stringify(label)}.`;
      }
    }
  }

  /** Draws the widget from what is saved now, as Home would. */
  private async draw(
    screen: AppPage,
    wanted: 'small' | 'wide' = 'small',
    press?: string,
  ): Promise<{ kind: Kind; why: string } | undefined> {
    await screen.settle(); // What was just tapped has to be saved first.
    const session = press === undefined ? this.gateway.openWidget() : this.gateway.openPress();
    const page = await this.browser.open(
      this.stage.web,
      session,
      { ...this.look, ...WIDGET_SIZES[wanted], scale: 2 },
      `${WIDGET_PAGE}?size=${wanted}${press === undefined ? '' : `&press=${encodeURIComponent(press)}`}`,
    );
    try {
      const drawn = await session.whenDrawn(WIDGET_MS);
      const wrong =
        page.problems[0] ??
        session.refusals[0]?.message ??
        (!drawn ? 'It did not say in time that it is drawn.' : drawn.failed ? 'It could not be drawn.' : undefined);
      if (wrong) return { kind: 'app', why: `The widget: ${wrong}` };
      if (press !== undefined && session.pressed !== 'saved')
        return { kind: 'app', why: 'The widget: the press saved nothing.' };
      if (press !== undefined) this.pressed = [...session.staged];
      const read = await (await Inspector.open(page.page)).widget();
      const png = await page.page.screenshot({ timeout: 5000 }).catch(() => undefined);
      this.widget = {
        text: read.texts.join(' '),
        label: read.label ?? '',
        buttons: drawn!.buttons.map(({ name, label }) => ({ name, label })),
        ...(png ? { png } : {}),
      };
      return undefined;
    } finally {
      await page.close();
    }
  }

  private async press(app: AppPage, { name, size: wanted }: Extract<OwnStep, { do: 'pressWidget' }>) {
    const broken = await this.draw(app, wanted);
    if (broken) return broken;
    const { buttons } = this.widget!,
      same = (b: { name: string; label: string }) => [b.name, b.label].some((n) => plain(n) === plain(name));
    const button = buttons.find(same);
    if (!button)
      return `The widget has no button called ${JSON.stringify(name)}. It has: ${buttons.map((b) => JSON.stringify(b.label)).join(', ') || 'none'}.`;
    const wrong = await this.draw(app, wanted, button.name);
    await app.settle(); // The open screen hears of the change.
    return wrong;
  }

  /** A tool of the app's own, as the assistant would use it, with the person agreeing to what it proposes. */
  private async call(
    app: AppPage,
    step: Extract<AppStep, { do: 'callTool' }>,
  ): Promise<string | { kind: Kind; why: string } | undefined> {
    const tool = this.stage.manifest.tools.find((t) => t.name === step.tool)!;
    const input = Object.fromEntries(
      Object.entries(step.input as JsonObject).map(([k, v]) => [
        k,
        v === '$newest' ? (this.gateway.all()[0]?.id ?? '') : v,
      ]),
    );
    let outcome: ToolOutcome;
    try {
      const session = this.gateway.openTool(tool, input);
      const answer = session.outcome();
      answer.catch(() => {});
      const page = await this.browser.open(this.stage.web, session, this.look);
      try {
        outcome = await answer;
      } finally {
        await page.close();
      }
      if (outcome.changes.length) this.gateway.confirm(outcome.changes);
    } catch (error) {
      if (!(error instanceof Refusal)) throw error;
      // An input that doesn't fit is the walk's mistake. All else is the app's.
      return { kind: error.reason === 'INVALID_INPUT' ? 'do' : 'expect', why: firstLine(error) };
    }
    if (outcome.changes.length) await app.settle();
    if (step.expectText && !plain(outcome.text).includes(plain(step.expectText)))
      return `The answer was ${JSON.stringify(outcome.text.slice(0, 300))}.`;
    if (step.expectChanges !== undefined && outcome.changes.length !== step.expectChanges)
      return `It proposed ${outcome.changes.length} changes, not ${step.expectChanges}.`;
    return undefined;
  }
}
