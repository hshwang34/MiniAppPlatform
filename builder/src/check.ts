import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { buildApp, type Web } from './build.ts';
import { AppBrowser, firstLine, Stuck, toUtc, type AppPage, type Look } from './browser/browser.ts';
import { Inspector } from './browser/layout.ts';
import { readScenarios, showStep, takeStep, type Scenario, type Step } from './browser/scenario.ts';
import type { Checked, Checker, Shot } from './checks.ts';
import { incompatibilities } from './compat.ts';
import { FakeGateway, Refusal, type ToolOutcome } from './gateway/fake.ts';
import { describeApp, newAppProblems, withoutDuplicates, type DataType, type Identity, type JsonObject, type Manifest, type Tool } from './manifest.ts';
import { leastItem, manyFrom, sampleValue, toolInput, withOtherWords } from './samples.ts';
import type { Problem, Source } from './source.ts';

/** "Today" in every check is 15 July 2026, and it is a different day in UTC in both places. */
export const TODAY = '2026-07-15';
const PLACES: Look[] = [{ now: `${TODAY}T08:00:00`, zone: 'Pacific/Auckland' }, { now: `${TODAY}T20:00:00`, zone: 'America/Los_Angeles' }];
const LEAP_DAY: Look = { now: '2028-02-29T12:00:00', zone: 'Europe/London' };
const BROWSER_MS = 90_000;
const MAX_SHOTS = 4;
/** How many buttons of the first screen the checker taps by itself. */
const MAX_TAPS = 8;

export type Saved = Record<string, JsonObject[]>;

export interface CheckerOptions {
  identity: Identity;
  /** For a change to an existing app: what it could save before, and samples from every version so far. */
  earlier?: { dataTypes: DataType[]; samples: Saved };
  browserMs?: number;
}

/** Runs every free check, in order, and stops after the first group with a problem. */
export class AppChecker implements Checker {
  private readonly options: CheckerOptions;

  constructor(options: CheckerOptions) {
    this.options = options;
  }

  async check(source: Source, signal: AbortSignal = new AbortController().signal): Promise<Checked> {
    const { identity, earlier } = this.options;
    const ran: Problem['group'][] = ['rules'];
    const shots: Shot[] = [];
    const failed = (problems: Problem[]): Checked => ({ passed: false, problems, ran, shots });
    const as = (group: Problem['group'], messages: string[]): Problem[] => messages.map((message) => ({ group, message }));

    const described = describeApp(source.get('app.json')?.toString() ?? '', identity);
    if (!described.app || !described.manifest) return failed(as('rules', described.problems));
    const { app, manifest } = described;
    // Both files are read before anything is refused, so that one check names the mistakes in both.
    const { scenarios, problems } = readScenarios(source.get('scenario.json')?.toString() ?? '', manifest);
    const early = [...(earlier ? [] : newAppProblems(app)), ...problems];
    if (early.length) return failed(as('rules', early));

    if (earlier) {
      ran.push('compatibility');
      const broken = incompatibilities(earlier.dataTypes, manifest.dataTypes, earlier.samples);
      if (broken.length) return failed(as('compatibility', broken));
    }

    const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-build-'));
    let web: Web | undefined;
    try {
      ran.push('types');
      const built = await buildApp(source, manifest, folder, { signal });
      if (built.problems[0]?.group !== 'types') ran.push('build');
      if (!built.web) return failed(built.problems);
      web = built.web;
    } finally {
      await rm(folder, { recursive: true, force: true });
    }
    if (signal.aborted) return failed(as('build', ['Stopped.']));

    const browser = await AppBrowser.launch();
    const stop = () => void browser.close();
    const time = AbortSignal.timeout(this.options.browserMs ?? BROWSER_MS);
    signal.addEventListener('abort', stop, { once: true });
    time.addEventListener('abort', stop, { once: true });
    try {
      const trial = new Trial(browser, web, manifest, app.examples, scenarios, shots);
      const groups: [Problem['group'], () => Promise<string[]>][] = [
        ['start', () => trial.starts()],
        ['data', () => trial.data(earlier?.samples)],
        ['tools', () => trial.tools()],
        ['scenario', () => trial.scenarios()],
        ['layout', () => trial.layout()],
      ];
      for (const [group, work] of groups) {
        ran.push(group);
        let messages: string[];
        try {
          messages = await work();
        } catch (error) {
          messages = [error instanceof Stuck ? 'The page stopped answering. It may be in an endless loop.' : firstLine(error)];
        }
        if (signal.aborted) return failed(as(group, ['Stopped.']));
        if (time.aborted) return failed(as(group, ['The checks took too long and were stopped.']));
        if (messages.length) return failed(as(group, [...new Set(messages)].slice(0, 12)));
      }
      return { passed: true, problems: [], ran, shots: shots.slice(0, MAX_SHOTS), app: { source, description: app, manifest, web } };
    } finally {
      signal.removeEventListener('abort', stop);
      time.removeEventListener('abort', stop);
      await browser.close();
    }
  }
}

const place = (look: Look) => `${look.now.slice(0, 16).replace('T', ' ')} in ${look.zone.split('/').at(-1)!.replace('_', ' ')}`;
const isReader = (tool: Tool) => tool.annotations.readOnlyHint;

class Trial {
  private readonly browser: AppBrowser;
  private readonly web: Web;
  private readonly manifest: Manifest;
  private readonly examples: Saved;
  private readonly list: Scenario[];
  private readonly shots: Shot[];
  /** Layout problems on screens that the scenarios reached. */
  private readonly looks: string[] = [];

  constructor(browser: AppBrowser, web: Web, manifest: Manifest, examples: Saved, list: Scenario[], shots: Shot[]) {
    this.browser = browser;
    this.web = web;
    this.manifest = manifest;
    this.examples = examples;
    this.list = list;
    this.shots = shots;
  }

  private gateway(saved: Saved, look: Look): FakeGateway {
    const now = toUtc(look);
    const gateway = new FakeGateway(this.manifest, { now: () => now });
    for (const [type, items] of Object.entries(saved)) gateway.seed(type, items, (i) => now - (items.length - i) * 60_000);
    return gateway;
  }

  private many(): Saved {
    return Object.fromEntries(Object.entries(this.examples).map(([name, items]) => [name, manyFrom(items, this.manifest.dataTypes.find((t) => t.name === name))]));
  }

  private async screen(gateway: FakeGateway, look: Look, work: (page: AppPage) => Promise<string[]>): Promise<string[]> {
    const page = await this.browser.open(this.web, gateway.openScreen(), look);
    try {
      const found = page.problems.length ? [] : await work(page);
      return [...page.problems, ...found, ...page.session.refusals.filter((r) => r.reason === 'INVALID_INPUT').map((r) => `The app sent something the platform refused: ${r.message}`)];
    } finally {
      await page.close();
    }
  }

  private async opens(name: string, saved: Saved, look: Look): Promise<string[]> {
    const problems = await this.screen(this.gateway(saved, look), look, async ({ page }) => {
      const text = (await page.locator('#root').innerText()).trim();
      if (!text) return ['The screen is empty.'];
      return text.startsWith('Something went wrong. Close this app') ? ['The app crashed while drawing the screen.'] : [];
    });
    return problems.map((p) => `${name}: ${p}`);
  }

  async starts() {
    return (await Promise.all([
      this.opens('With nothing saved', {}, PLACES[0]!),
      this.opens(`At ${place(PLACES[1]!)}`, this.examples, PLACES[1]!),
      this.opens(`At ${place(LEAP_DAY)}`, this.examples, LEAP_DAY),
    ])).flat();
  }

  async data(earlier: Saved | undefined) {
    if (!this.manifest.dataTypes.length) return [];
    return (await Promise.all([
      this.opens('With 400 items', this.many(), PLACES[0]!),
      this.opens('With items added by the assistant', this.addedByAssistant(), PLACES[0]!),
      this.hearsChanges(),
      ...(earlier ? [this.opens('With items from earlier versions', earlier, PLACES[0]!), this.readAll(earlier)] : []),
    ])).flat();
  }

  /** The platform's Add and Change tools follow the data type but not the app's own habits, such as one item a day without `unique`. */
  private addedByAssistant(): Saved {
    return Object.fromEntries(this.manifest.dataTypes.filter((t) => ['add', 'change'].some((a) => t.basicTools?.includes(a as 'add') ?? true)).map((type) => {
      const full = sampleValue(type.schema, type.unique ? 1 : 0) as JsonObject;
      return [type.name, withoutDuplicates(type, [leastItem(type.schema), full, full])];
    }));
  }

  /** The assistant can change saved items while the app is open. */
  private async hearsChanges(): Promise<string[]> {
    const gateway = this.gateway(this.examples, PLACES[0]!);
    return this.screen(gateway, PLACES[0]!, async (page) => {
      const before = page.session.reads;
      if (!before) return [];
      gateway.changedElsewhere();
      await page.settle();
      return page.session.reads > before ? [] : ['The screen keeps showing old data when the assistant changes something. Load it again with onRecordsChanged.'];
    });
  }

  private async readAll(saved: Saved) {
    const found: string[] = [];
    for (const tool of this.manifest.tools.filter(isReader)) {
      found.push(...(await this.tryTool(this.gateway(saved, PLACES[0]!), tool, false, PLACES[0]!)).map((p) => `With items from earlier versions: ${p}`));
    }
    return found;
  }

  async tools() {
    const problems: string[] = [];
    for (const tool of this.manifest.tools) {
      const results = await Promise.all([
        this.tryTool(this.gateway(this.examples, PLACES[0]!), tool, false, PLACES[0]!),
        this.tryTool(this.gateway({}, PLACES[1]!), tool, true, PLACES[1]!),
      ]);
      problems.push(...results.flat());
    }
    return problems;
  }

  private async tryTool(gateway: FakeGateway, tool: Tool, onlyRequired: boolean, look: Look): Promise<string[]> {
    const saved = gateway.all();
    const input = toolInput(tool.inputSchema, saved, onlyRequired);
    const { problems, refusal } = await this.callTool(gateway, tool, input, look);
    // Saying "not found" is a fair answer. Crashing, hanging or writing without permission is not.
    if (refusal && refusal.reason !== 'TOOL_FAILED') problems.push(refusal.message);
    return problems.map((p) => `${tool.name} with ${JSON.stringify(input).slice(0, 200)}: ${p}`);
  }

  private async callTool(gateway: FakeGateway, tool: Tool, input: JsonObject, look: Look) {
    const session = gateway.openTool(tool, input);
    const answer = session.outcome().then((outcome) => ({ outcome }), (refusal: Refusal) => ({ refusal }));
    const page = await this.browser.open(this.web, session, look);
    const result: { outcome?: ToolOutcome; refusal?: Refusal } = await answer;
    const problems = [...page.problems];
    if (session.refusals.some((r) => r.reason === 'TOOL_READ_ONLY')) problems.push('It says it only reads, but it tried to save something.');
    for (const r of session.refusals) if (r.reason === 'INVALID_INPUT') problems.push(`It sent something the platform refused: ${r.message}`);
    if (result.outcome && !result.outcome.text.trim()) problems.push('It answered without any text.');
    await page.close();
    return { ...result, problems };
  }

  /** Every scenario runs in both places, because "today" is where apps most often go wrong. */
  async scenarios() {
    const problems: string[] = [];
    for (const [i, scenario] of this.list.entries()) {
      const results = await Promise.all(PLACES.map((look, at) => this.runScenario(scenario, { ...look, dark: at === 1 }, i === 0 && at === 0, at === 0 ? i : undefined)));
      problems.push(...results.flat());
    }
    // The scenarios are the agent's own, and can pass without the app saving or showing anything.
    return problems.length || !this.manifest.dataTypes.length ? problems : this.proof();
  }

  /** What the scenarios did, as far as it can be seen from outside the app. */
  private readonly seen: { wroteAt?: number; texts: string[] }[] = [];

  private async textOf(app: AppPage) {
    return (await app.page.locator('#root').innerText({ timeout: 3000 }).catch(() => '')).toLowerCase();
  }

  /** Opens a page for work that hands back something other than problems. */
  private async look<T>(saved: Saved, work: (app: AppPage, gateway: FakeGateway) => Promise<T>): Promise<T | undefined> {
    const gateway = this.gateway(saved, PLACES[0]!);
    const app = await this.browser.open(this.web, gateway.openScreen(), PLACES[0]!);
    try {
      return app.problems.length ? undefined : await work(app, gateway);
    } finally {
      await app.close();
    }
  }

  /**
   * Three things the checker looks at itself, because a scenario can be written to pass without them: the screen
   * saves, what is saved is what is shown, and a save that fails is not passed over in silence.
   */
  private async proof(): Promise<string[]> {
    const steps = (scenario: Scenario) => scenario.steps;
    const touch = this.seen.findIndex((s, i) => s?.wroteAt !== undefined && steps(this.list[i]!).some((step, at) => step.do === 'reload' && at > s.wroteAt!));
    if (touch < 0) {
      return ['In every scenario the screen itself saves nothing before the reload: only a tool does, or nobody. Add or change an item by tapping and typing, then reload and expect to see it.'];
    }
    return (await Promise.all([this.shows(), this.failedSave(touch), this.untyped()])).flat();
  }

  /** Whether `text` holds these words. Long ones may be cut off on the screen. */
  private has(text: string, words: string) {
    return text.includes(words.toLowerCase().slice(0, 20));
  }

  /** The saved words are on the screen, and they are the saved ones: with other items, the other words show. */
  private async shows(): Promise<string[]> {
    const { saved, swaps } = withOtherWords(this.manifest.dataTypes, this.examples);
    if (!swaps.size) return [];
    const [empty, first] = await Promise.all([this.look({}, (app) => this.textOf(app)), this.look(this.examples, (app) => this.textOf(app))]);
    // What also shows with nothing saved is part of the app, not something saved.
    const own = (text: string) => [...swaps.keys()].filter((words) => this.has(text, words) && !this.has(empty ?? '', words));
    let where: { scenario?: number; until: number; words: string[] } | undefined = own(first ?? '').length ? { until: 0, words: own(first!) } : undefined;
    for (const [i, scenario] of this.list.entries()) {
      if (where || scenario.data !== 'examples') continue;
      const at = this.seen[i]?.texts.findIndex((text) => own(text).length) ?? -1;
      if (at >= 0) where = { scenario: i, until: at + 1, words: own(this.seen[i]!.texts[at]!) };
    }
    const example = JSON.stringify([...swaps.keys()][0]);
    if (!where) {
      return [`Nothing that is saved is shown on any screen the checks reach, not even ${example} from your examples. Show the saved items. If they are on another screen, add a scenario with "data": "examples" that opens it.`];
    }
    const place = where.scenario === undefined ? 'the first screen' : `"${this.list[where.scenario]!.name}"`;
    const other = (step: Step) => JSON.parse([...swaps].sort((a, b) => b[0].length - a[0].length)
      .reduce((text, [from, to]) => text.replaceAll(JSON.stringify(from).slice(1, -1), JSON.stringify(to).slice(1, -1)), JSON.stringify(step))) as Step;
    const { until, words } = where;
    const todo = where.scenario === undefined ? [] : this.list[where.scenario]!.steps.slice(0, until).map(other);
    const found = await this.look(saved, async (app, gateway) => {
      for (const [i, step] of todo.entries()) {
        const wrong = step.do === 'callTool' ? await this.toolStep(gateway, app, step, PLACES[0]!) : await takeStep(app, step);
        if (wrong) return `step ${i + 1} (${showStep(step)}) fails: ${wrong}`;
      }
      const text = await this.textOf(app);
      const still = words.find((w) => this.has(text, w));
      if (still) return `${place} still shows ${JSON.stringify(still)}, which is not saved any more.`;
      return words.some((w) => this.has(text, swaps.get(w)!)) ? undefined : `${place} doesn't show ${JSON.stringify(swaps.get(words[0]!))}, which is saved in place of ${JSON.stringify(words[0])}.`;
    });
    return found ? [`With other items saved, ${found} The screen must show what is saved, whatever it is, and never words that are written into the app.`] : [];
  }

  /** The step that saved by touch is done again while saving fails. */
  private async failedSave(index: number): Promise<string[]> {
    const scenario = this.list[index]!, at = this.seen[index]!.wroteAt!;
    const saved = scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples;
    const found = await this.look(saved, async (app, gateway) => {
      for (const step of scenario.steps.slice(0, at)) {
        if (step.do === 'callTool' ? await this.toolStep(gateway, app, step, PLACES[0]!) : await takeStep(app, step)) return undefined;
      }
      const typed = scenario.steps.slice(0, at).filter((step) => step.do === 'type' && step.text.trim());
      const fields = typed.map((step) => app.page.getByLabel((step as Extract<Step, { do: 'type' }>).label, { exact: true }).first());
      const before = await this.textOf(app);
      app.session.failSaves = true;
      const step = scenario.steps[at]!;
      if (step.do !== 'callTool') await takeStep(app, step);
      if (!app.session.refusals.some((r) => r.reason === 'LIMIT_REACHED')) return undefined;
      const silent = await this.textOf(app) === before;
      const values = await Promise.all(fields.map((field) => field.inputValue({ timeout: 1000 }).catch(() => undefined)));
      const gone = values.length > 0 && values.every((value) => value === '');
      if (!silent && !gone) return undefined;
      return `When saving fails, as when the phone has no room left, ${silent ? 'the screen says nothing' : ''}${silent && gone ? ' and ' : ''}${gone ? 'what was typed is gone' : ''}. `
        + `Seen in "${scenario.name}", step ${at + 1} (${showStep(step)}). Say in words that it was not saved, and keep what the person typed.`;
    });
    return found ? [found] : [];
  }

  /**
   * Each button of the first screen is tapped once. A tap may change an item in any way the app likes, but an item
   * must not come out of it with less than it held: a detail that was saved and is gone without anyone deleting it.
   */
  private async untyped(): Promise<string[]> {
    const optional = (type: DataType) => Object.keys(type.schema.properties ?? {}).filter((name) => !type.schema.required?.includes(name));
    const types = this.manifest.dataTypes.filter((type) => optional(type).length);
    if (!types.length) return [];
    const buttons = (app: AppPage) => app.page.getByRole('button').filter({ visible: true });
    const count = Math.min(await this.look(this.examples, (app) => buttons(app).count()) ?? 0, MAX_TAPS);
    const found = await Promise.all(Array.from({ length: count }, (_, i) => this.look(this.examples, async (app) => {
      const button = buttons(app).nth(i);
      const name = ((await button.getAttribute('aria-label').catch(() => null)) ?? (await button.innerText().catch(() => ''))).trim().slice(0, 80);
      if (!await button.isEnabled().catch(() => false)) return undefined;
      await button.tap({ timeout: 2000 }).catch(() => {});
      await app.settle();
      for (const change of app.session.own) {
        const type = types.find((t) => t.name === change.type);
        if (change.kind !== 'update' || !type) continue;
        const lost = optional(type).find((field) => change.before?.[field] !== undefined && change.after?.[field] === undefined);
        if (lost) {
          return `Tapping "${name}" lost "${lost}" of a saved ${type.title}: it held ${JSON.stringify(change.before![lost]).slice(0, 80)} and holds nothing now. `
            + 'A change keeps everything else that the item held: records.update(item, { ...item.data, /* only what changed */ }).';
        }
      }
      return undefined;
    })));
    return found.filter((p): p is string => !!p);
  }

  private async runScenario(scenario: Scenario, look: Look, keep: boolean, note?: number) {
    const saved = scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples;
    const gateway = this.gateway(saved, look);
    const seen: Trial['seen'][number] = { texts: [] };
    if (note !== undefined) this.seen[note] = seen;
    const problems = await this.screen(gateway, look, async (page) => {
      for (const [i, step] of scenario.steps.entries()) {
        const wrong = step.do === 'callTool' ? await this.toolStep(gateway, page, step, look) : await takeStep(page, step);
        if (note !== undefined && !wrong) {
          if (seen.wroteAt === undefined && page.session.own.length) seen.wroteAt = i;
          if (scenario.data === 'examples') seen.texts.push(await this.textOf(page));
        }
        if (wrong || page.problems.length) {
          if (this.shots.length < MAX_SHOTS) await this.shoot(page, `${scenario.name}, step ${i + 1}`);
          return wrong ? [`step ${i + 1} (${showStep(step)}): ${wrong}`] : [];
        }
      }
      if (keep) await this.shoot(page, scenario.name);
      this.looks.push(...(await this.inspect(page)).map((p) => `At the end of "${scenario.name}": ${p}`));
      return [];
    });
    return problems.map((p) => `"${scenario.name}" at ${place(look)}: ${p}`);
  }

  private async toolStep(gateway: FakeGateway, page: AppPage, step: Extract<Step, { do: 'callTool' }>, look: Look): Promise<string | undefined> {
    const tool = this.manifest.tools.find((t) => t.name === step.tool)!;
    const input = Object.fromEntries(Object.entries(step.input as JsonObject).map(([k, v]) => [k, v === '$newest' ? gateway.all()[0]?.id ?? '' : v]));
    let result;
    try {
      result = await this.callTool(gateway, tool, input, look);
    } catch (error) {
      return firstLine(error);
    }
    const { outcome, refusal, problems } = result;
    if (problems.length) return problems.join(' ');
    if (!outcome) return refusal!.message;
    if (step.expectText && !outcome.text.includes(step.expectText)) return `The answer was ${JSON.stringify(outcome.text.slice(0, 300))}.`;
    const count = outcome.changes.length;
    if (step.expectChanges !== undefined ? count !== step.expectChanges : !isReader(tool) && count === 0) {
      return `It proposed ${count} changes, not ${step.expectChanges ?? 'at least 1'}.`;
    }
    if (count) {
      gateway.confirm(outcome.changes); // The open screen is told, as on the phone.
      await page.settle();
    }
    return undefined;
  }

  /** The same rules for every screen the checks reach, first at the normal text size and then at 200%. */
  private async inspect(app: AppPage): Promise<string[]> {
    const inspector = await Inspector.open(app.page);
    const found = [...await inspector.measure(), ...await inspector.accessibility()];
    if (found.length) return found;
    await inspector.enlargeText();
    return (await inspector.measure()).map((p) => `with 200% text: ${p}`);
  }

  async layout() {
    const bright: (number | null)[] = [];
    const first = (name: string, look: Partial<Look>, work: (app: AppPage) => Promise<string[]>) => {
      const full = { ...PLACES[0]!, ...look };
      return this.screen(this.gateway(this.examples, full), full, work).then((found) => found.map((p) => `First screen, ${name}: ${p}`));
    };
    const plain = (dark: boolean) => first(dark ? 'dark' : 'light', { dark }, async (app) => {
      await this.shoot(app, `First screen, ${dark ? 'dark' : 'light'}`);
      bright[Number(dark)] = await (await Inspector.open(app.page)).brightness();
      return this.inspect(app);
    });
    if (this.looks.length) return this.looks;
    const found = (await Promise.all([
      plain(false), plain(true),
      first('360 wide', { width: 360, calm: true }, async (app) => {
        const moving = await (await Inspector.open(app.page)).movement();
        const problems = [...moving, ...await this.inspect(app)];
        await this.shoot(app, 'First screen, 360 wide with 200% text');
        return problems;
      }),
    ])).flat();
    const [light, dark] = bright;
    if (light != null && dark != null && dark >= light) found.push("First screen: it doesn't follow the phone's dark mode. The dark background must be darker than the light one.");
    return found;
  }

  private async shoot(app: AppPage, name: string) {
    this.shots.push({ name, png: await app.page.screenshot({ timeout: 5000 }) });
  }
}
