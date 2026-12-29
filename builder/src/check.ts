import { createHash } from 'node:crypto';
import { mkdtemp, realpath, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { buildApp, WIDGET_PAGE, type Web } from './build.ts';
import { AppBrowser, firstLine, Stuck, toUtc, type AppPage, type Look } from './browser/browser.ts';
import { accessChecks, savedTexts, usesOutside, type Reached } from './browser/access.ts';
import { classesOf, drawnScreens } from './browser/draft.ts';
import { Inspector, type WidgetLook } from './browser/layout.ts';
import { conditionsOf, innerScreens, pressBack, readScenarios, showStep, takeStep, tryProblems, type Replaced, type Scenario, type Step, type Try } from './browser/scenario.ts';
import type { Checked, Checker, Shot, Step as BuildStep, Tried, Tryout } from './checks.ts';
import { incompatibilities } from './compat.ts';
import { LISTING, readListing } from './listing.ts';
import { CATALOG, isOutside } from './catalog.ts';
import { FakeGateway, Refusal, type Change, type ToolOutcome } from './gateway/fake.ts';
import type { Conditions, WebAnswer } from './gateway/outside.ts';
import { copiesIn, describeApp, newAppProblems, withoutDuplicates, type DataType, type Identity, type JsonObject, type Manifest, type Tool } from './manifest.ts';
import { leastItem, manyFrom, sampleValue, toolInput, withOtherWords } from './samples.ts';
import { KIT, WIDGET, type Problem, type Source } from './source.ts';

/** "Today" in every check is 15 July 2026, and it is a different day in UTC in both places. */
export const TODAY = '2026-07-15';
export const PLACES: Look[] = [{ now: `${TODAY}T08:00:00`, zone: 'Pacific/Auckland' }, { now: `${TODAY}T20:00:00`, zone: 'America/Los_Angeles' }];
const LEAP_DAY: Look = { now: '2028-02-29T12:00:00', zone: 'Europe/London' };
const YEAR_END: Look = { now: '2026-12-31T23:30:00', zone: 'Asia/Tokyo' };
/** Twenty minutes before a midnight, and how long until twenty minutes after it. */
const EVENING: Look = { now: `${TODAY}T23:40:00`, zone: 'Europe/London' };
const OVER_MIDNIGHT_MS = 40 * 60_000;
const NEXT_DAY = '2026-07-16';
const LONG_WORD = 'Rindfleischetikettierungsueberwachungsaufgaben';
/** Far more than an ordinary computer needs, so that only an app that hangs reaches it, and not a slow or busy computer. */
const BROWSER_MS = 240_000;
/** An app that uses something outside is opened many more times. */
const OUTSIDE_MS = 360_000;
/** For a few steps in an unfinished app. */
const TRY_MS = 60_000;
/** As much of a screen's words as one answer holds. */
const MOST_WORDS = 1200;
/** The first screens, and the widget in its three boxes. */
const MAX_SHOTS = 7;
/** The boxes a widget is drawn in on Home, in CSS pixels. */
export const WIDGET_SIZES = { small: { width: 170, height: 136 }, wide: { width: 360, height: 176 } } as const;
type WidgetSize = keyof typeof WIDGET_SIZES;
/** The small widget on the phone's own home screen, where two cells by two are higher than they are wide. */
const TALL = { width: 170, height: 200 };
type WidgetBox = WidgetSize | 'tall';
/** How long a widget has to say that it is drawn. */
const WIDGET_MS = 4000;
/** A picture with less than this part of it in another tone than the rest shows nothing. */
const BLANK = 0.004;
/** How many buttons of the first screen the checker taps by itself. */
const MAX_TAPS = 8;
/** How many scenarios are gone through again with every service refused, to see that a copy is only a copy. */
const MOST_COPY_TRIES = 4;
/** How many buttons of the first screen are tapped before there are scenarios. */
const MOST_PRESSES = 6, PRESSED_AT_ONCE = 3;

export type Saved = Record<string, JsonObject[]>;

export interface CheckerOptions {
  identity: Identity;
  /**
   * For a change to an existing app: what it could save before, samples from every version so far, and the scenarios
   * of the version before with the examples they were written for.
   */
  earlier?: { dataTypes: DataType[]; samples: Saved; scenarios?: { list: Scenario[]; examples: Saved } };
  browserMs?: number;
  /** The design the person agreed to, when there is one. It wins over what the agent would rather make. */
  agreed?: Agreed;
  /** An earlier version is brought back as it was. What it says it replaced was settled then and is not judged again. */
  goingBack?: boolean;
  /** What the person wrote. The listing may not repeat it, because an app can be shared. Whoever knows it must give it. */
  said?: string[];
  /** Tries nothing but the widget, and keeps every picture of it. For the examples in `worlds/`, never for a person's app. */
  only?: 'widget';
  /** Tests only: opens the app for these groups alone, so that a test of one rule doesn't wait for all the others. Never says that an app passed. */
  groups?: Problem['group'][];
}

/** `css` is src/design.css as it was handed over, and `html` the screens of the draft. */
export interface Agreed { css: string; html?: string }
export const DESIGN = 'src/design.css';

const AS_MARKUP = /dangerouslySetInnerHTML|\b(?:innerHTML|outerHTML|insertAdjacentHTML|srcdoc)\b|\bdocument\s*\.\s*write(?:ln)?\b|\bcreateContextualFragment\b|\bDOMParser\b/;

/**
 * An app that gets text someone outside wrote never puts text into its page as markup. The platform writes hidden
 * characters as codes, but it can't tell a tag from a place name: only showing it as text keeps a tag from working.
 * The kit is ours and is not read here.
 */
/** A widget that reads nothing shows nothing true. The starting widget is one of these, and so is a drawing that never changes. */
export function widgetProblems(source: Source, manifest: Manifest): string[] {
  // Without its comments, which may name `records` and read nothing.
  const widget = source.get(WIDGET)?.toString().replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '');
  // It may read through one of the app's own files, which this doesn't follow. The drawing reads nothing.
  if (widget === undefined || !manifest.dataTypes.length || /\brecords\b/.test(widget) || /from\s+['"]\.\/(?!kit\/|Drawing(?:\.tsx)?['"])/.test(widget)) return [];
  return [`${WIDGET} reads nothing that is saved, so it would show the same on every day. In \`load\`, read what the widget needs with \`records\`, and draw this app's one answer from it, as "The widget" says.`];
}

/** In a new Chrome, scrolling answers with a promise. An effect that hands it back to React crashes when it is cleaned up. */
export function effectProblems(source: Source): string[] {
  return [...source].filter(([path]) => /^src\/.*\.tsx?$/.test(path) && !path.startsWith(KIT)).flatMap(([path, content]) => {
    const found = /use(?:Layout)?Effect\(\s*\(\)\s*=>\s*(?!void\b)[\w$.?!()[\]]*\bscroll(?:To|By|IntoView)?\(/.exec(content.toString());
    return found ? [`${path} has an effect that returns what scrolling returns, and the app crashes when the effect ends. Put it in braces: useEffect(() => { … }, […]).`] : [];
  });
}

export function markupProblems(source: Source, manifest: Manifest): string[] {
  const outside = manifest.access.some((a) => isOutside(a) && (a.capability === 'web'
    || a.operations.some((name) => CATALOG.find((b) => b.name === a.name)?.operations.find((o) => o.name === name)?.text)));
  if (!outside) return [];
  return [...source].filter(([path]) => /^src\/.*\.[cm]?[jt]sx?$/.test(path) && !path.startsWith('src/kit/')).flatMap(([path, content]) => {
    const found = AS_MARKUP.exec(content.toString())?.[0];
    return found ? [`${path} uses ${found.replace(/\s+/g, '')}. This app gets text from outside, and that would run it as markup. Show every text as text: {value} in JSX, or textContent.`] : [];
  });
}

function designProblems(source: Source, agreed: Agreed): string[] {
  if (source.get(DESIGN)?.toString() !== agreed.css) {
    return [`${DESIGN} is not the design the person agreed to. Leave that file exactly as it was given to you, and put rules of your own into another .css file.`];
  }
  const imported = [...source].some(([path, bytes]) => !path.startsWith(KIT) && /\.tsx?$/.test(path) && /import\s+['"][^'"]*\/design\.css['"]/.test(bytes.toString()));
  return imported ? [] : [`The agreed design is not used: no file imports ./design.css. Import it in src/App.tsx and build the screens from its classes, as in the draft.`];
}

/** Runs every free check, in order, and stops after the first group with a problem. */
export class AppChecker implements Checker {
  private readonly options: CheckerOptions;

  constructor(options: CheckerOptions) {
    this.options = options;
  }

  /** The last app that was built for a try. Another look at the same files needs no new build. */
  private built: { files: string; web: Web } | undefined;

  async tryOut(source: Source, asked: Try, signal: AbortSignal): Promise<Tryout> {
    const wrong = (problems: string[]): Tryout => ({ wrong: true, text: problems.slice(0, 12).join('\n') });
    const { app, manifest, problems } = describeApp(source.get('app.json')?.toString() ?? '', this.options.identity);
    if (!app || !manifest) return wrong(problems);
    const early = tryProblems(asked, manifest);
    if (early.length) return wrong(early);

    const hash = createHash('sha256');
    for (const [path, bytes] of [...source].sort(([a], [b]) => (a < b ? -1 : 1))) if (path !== 'scenario.json' && path !== LISTING) hash.update(`${path}\0${bytes.length}\0`).update(bytes);
    const files = hash.digest('hex');
    if (this.built?.files !== files) {
      const folder = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-build-'));
      try {
        const { web, problems: broken } = await buildApp(source, manifest, folder, { signal });
        if (!web) return wrong(broken.map((p) => p.message));
        this.built = { files, web };
      } finally {
        await rm(folder, { recursive: true, force: true });
      }
    }
    signal.throwIfAborted();

    const browser = await AppBrowser.launch();
    const stop = () => void browser.close();
    const time = AbortSignal.timeout(TRY_MS), either = AbortSignal.any([signal, time]);
    either.addEventListener('abort', stop, { once: true });
    if (either.aborted) stop();
    try {
      const scenario: Scenario = { name: 'Your try', ...asked, steps: asked.steps };
      const trial = new Trial(browser, this.built.web, manifest, app.examples, [scenario], []);
      trial.copies = copiesIn(app);
      return await trial.tryOut(scenario, !!asked.dark);
    } catch (error) {
      if (signal.aborted || !(time.aborted || error instanceof Stuck)) throw error;
      return wrong(['The page stopped answering. It may be in an endless loop.']);
    } finally {
      either.removeEventListener('abort', stop);
      await browser.close();
    }
  }

  async check(source: Source, signal: AbortSignal = new AbortController().signal, step: BuildStep = 'all'): Promise<Checked> {
    const { identity, earlier, agreed, said } = this.options;
    const ran: Problem['group'][] = ['rules'];
    const shots: Shot[] = [];
    // The listing costs nothing to check, so its problems are named with whatever else fails.
    let unlisted: Problem[] = [];
    const failed = (problems: Problem[]): Checked => ({ passed: false, problems: [...problems, ...unlisted], ran, shots });
    const as = (group: Problem['group'], messages: string[]): Problem[] => messages.map((message) => ({ group, message }));

    const described = describeApp(source.get('app.json')?.toString() ?? '', identity);
    if (!described.app || !described.manifest) return failed(as('rules', described.problems));
    const { app, manifest } = described;
    const listed = readListing(source.get(LISTING)?.toString(), manifest, { examples: app.examples, said: said ?? [] });
    // Until its last step, nobody has written the listing or, in the first, the tests.
    if (step === 'all') unlisted = as('listing', listed.problems);
    // Both files are read before anything is refused, so that one check names the mistakes in both.
    const { scenarios, replaced, problems } = step === 'app' ? { scenarios: [], replaced: [], problems: [] } : readScenarios(source.get('scenario.json')?.toString() ?? '', manifest, copiesIn(app));
    const unknown = (this.options.goingBack ? [] : replaced).filter((r) => !earlier?.scenarios?.list.some((s) => s.name === r.scenario))
      .map((r) => `scenario.json: "replaced" names "${r.scenario}", which is not a scenario of the version before.`);
    // An example of the library is a widget with its data. It has no voice and no scenario to be judged by.
    const early = [...(earlier || this.options.only ? [] : newAppProblems(app)), ...(this.options.only ? [] : problems), ...unknown, ...(agreed ? designProblems(source, agreed) : []), ...markupProblems(source, manifest), ...effectProblems(source), ...widgetProblems(source, manifest)];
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
    const time = AbortSignal.timeout(this.options.browserMs ?? (manifest.access.some(isOutside) ? OUTSIDE_MS : BROWSER_MS));
    signal.addEventListener('abort', stop, { once: true });
    time.addEventListener('abort', stop, { once: true });
    try {
      const trial = new Trial(browser, web, manifest, app.examples, scenarios, shots, agreed, earlier?.scenarios, replaced);
      trial.keepsAll = !!this.options.only;
      trial.copies = copiesIn(app);
      const groups: [Problem['group'], () => Promise<string[]>, (() => boolean)?][] = [
        ['start', () => trial.starts()],
        // Later, the scenarios do this.
        ['start', () => trial.presses(), () => step === 'app'],
        ['data', () => trial.data(earlier?.samples)],
        ['tools', () => trial.tools()],
        ['scenario', () => trial.scenarios()],
        ['access', () => trial.access(), () => trial.usesOutside],
        ['layout', () => trial.layout()],
        // A version from before there were widgets has none, and is not held to what it never had.
        ['widget', () => trial.widget(), () => web!.has(WIDGET_PAGE)],
      ];
      for (const [group, work, applies] of groups) {
        if (this.options.only && group !== this.options.only) continue;
        if (this.options.groups && !this.options.groups.includes(group)) continue;
        if (applies && !applies()) continue;
        if (step === 'app' && (group === 'scenario' || group === 'access')) continue;
        if (ran.at(-1) !== group) ran.push(group);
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
      if (this.options.groups) return failed([]);
      if (step === 'all') ran.push('listing');
      const checked = { ran, shots: this.options.only ? shots : shots.slice(0, MAX_SHOTS), app: { source, description: app, manifest, web }, tried: trial.whatWasTried(), ...(replaced.length ? { replaced } : {}) };
      // A working app is handed on either way. Whoever builds decides how often the listing is asked for again.
      return step !== 'all' ? { passed: true, problems: [], ...checked } : listed.listing ? { passed: true, problems: [], listing: listed.listing, ...checked } : { passed: false, problems: unlisted, ...checked };
    } finally {
      signal.removeEventListener('abort', stop);
      time.removeEventListener('abort', stop);
      await browser.close();
    }
  }
}

const place = (look: Look) => `${look.now.slice(0, 16).replace('T', ' ')} in ${look.zone.split('/').at(-1)!.replace('_', ' ')}`;
const utcDay = (look: Look) => new Date(toUtc(look)).toISOString().slice(0, 10);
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

  private readonly agreed: Agreed | undefined;

  private readonly before: { list: Scenario[]; examples: Saved } | undefined;
  private readonly replaced: Replaced;
  /** Keeps the pictures of the widget in every state, not only the three that an agent looks at. */
  keepsAll = false;
  /** The data types that only keep what a service said last. The rules for what a person saves are not for these. */
  copies = new Set<string>();

  constructor(browser: AppBrowser, web: Web, manifest: Manifest, examples: Saved, list: Scenario[], shots: Shot[], agreed?: Agreed, before?: { list: Scenario[]; examples: Saved }, replaced: Replaced = []) {
    this.agreed = agreed;
    this.before = before;
    this.replaced = replaced;
    this.browser = browser;
    this.web = web;
    this.manifest = manifest;
    this.examples = examples;
    this.list = list;
    this.shots = shots;
  }

  /** What the checks take for granted: all is allowed and works, and an address answers as the scenarios say. */
  private get usual(): Conditions {
    const web: Record<string, WebAnswer> = {};
    for (const scenario of this.list) {
      for (const [url, answer] of Object.entries(scenario.web ?? {})) if ('data' in answer && !(url in web)) web[url] = answer;
    }
    return { grants: Object.fromEntries(this.manifest.access.filter(isOutside).map((a) => [a.capability === 'web' ? 'web' : a.name, 'allowed' as const])), web };
  }

  private conditions(scenario: Scenario): Conditions {
    const own = conditionsOf(scenario, this.manifest);
    return { ...own, web: { ...this.usual.web, ...own.web } };
  }

  private gateway(saved: Saved, look: Look, conditions: Conditions = this.usual): FakeGateway {
    const now = toUtc(look);
    const gateway = new FakeGateway(this.manifest, { now: () => now, zone: look.zone, conditions });
    for (const [type, items] of Object.entries(saved)) gateway.seed(type, items, (i) => now - (items.length - i) * 60_000);
    return gateway;
  }

  /** The examples with one long word that has no place to break, in every text the app lets people write freely. */
  private longWords(): Saved {
    return Object.fromEntries(Object.entries(this.examples).map(([name, items]) => {
      const fields = this.manifest.dataTypes.find((type) => type.name === name)?.schema.properties ?? {};
      return [name, items.map((item, i) => Object.fromEntries(Object.entries(item).map(([key, value]) => {
        const field = fields[key];
        if (typeof value !== 'string' || !field || field.type !== 'string' || field.enum || field.format || field.const !== undefined) return [key, value];
        return [key, `${LONG_WORD.slice(0, Math.max(1, (field.maxLength ?? 200) - 2))}${i}`.slice(0, field.maxLength ?? 200)];
      })))];
    }));
  }

  private many(): Saved {
    return Object.fromEntries(Object.entries(this.examples).map(([name, items]) => [name, manyFrom(items, this.manifest.dataTypes.find((t) => t.name === name))]));
  }

  private async screen(gateway: FakeGateway, look: Look, work: (page: AppPage) => Promise<string[]>): Promise<string[]> {
    const page = await this.browser.open(this.web, gateway.openScreen(), look);
    try {
      const found = page.problems.length ? [] : await work(page);
      return [...page.problems, ...found, ...page.session.refusals.filter((r) => ['INVALID_INPUT', 'APP_ACCESS_MISSING'].includes(r.reason)).map((r) => `The app sent something the platform refused: ${r.message}`)];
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
      this.opens(`At ${place(YEAR_END)}`, this.examples, YEAR_END),
    ])).flat();
  }

  /** Each button of the first screen is tapped once, in an app of its own. Nothing is expected of it but that the app goes on. */
  async presses(): Promise<string[]> {
    const buttons = ({ page }: AppPage) => page.locator('#root').getByRole('button', { disabled: false });
    const names = await this.look(this.examples, async (app) => Promise.all((await buttons(app).all()).slice(0, MOST_PRESSES)
      .map(async (button) => ((await button.getAttribute('aria-label')) ?? (await button.innerText())).replace(/\s+/g, ' ').trim().slice(0, 60)))) ?? [];
    const found: string[] = [];
    for (let i = 0; i < names.length; i += PRESSED_AT_ONCE) {
      found.push(...(await Promise.all(names.slice(i, i + PRESSED_AT_ONCE).map(async (name, at) => {
        const problems = await this.screen(this.gateway(this.examples, PLACES[0]!), PLACES[0]!, async (app) => {
          // One that can't be tapped here is for the scenarios to find.
          await buttons(app).nth(i + at).click({ timeout: 2000 }).catch(() => {});
          await app.settle();
          return /Something went wrong\. Close this app/.test(await app.page.locator('#root').innerText({ timeout: 3000 })) ? ['The app crashed.'] : [];
        });
        return [...new Set(problems)].map((problem) => `After tapping "${name}" on the first screen: ${problem}`);
      }))).flat());
    }
    return found;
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
    const fixed = await Promise.all(this.manifest.tools.filter(isReader).map((tool) => this.fixedAnswer(tool)));
    return [...problems, ...fixed.flat()];
  }

  /**
   * A tool that reads is asked the same thing with the examples saved, with nothing saved and with other items. An
   * answer that speaks of the saved items in numbers and is the same all three times was not read from what is saved.
   * An answer without a number, or about nothing that is saved, may well be the same: a tip, or today's date.
   */
  private async fixedAnswer(tool: Tool): Promise<string[]> {
    if (!this.manifest.dataTypes.length) return [];
    const gateways = [this.examples, {}, this.addedByAssistant()].map((saved) => this.gateway(saved, PLACES[0]!));
    const inputs = gateways.map((gateway) => toolInput(tool.inputSchema, gateway.all(), true));
    if (new Set(inputs.map((input) => JSON.stringify(input))).size > 1) return [];
    const answers = await Promise.all(gateways.map((gateway, i) => this.callTool(gateway, tool, inputs[i]!, PLACES[0]!).then((r) => r.outcome?.text.trim(), () => undefined)));
    const [text] = answers;
    if (!text || answers.some((answer) => answer !== text) || !/\p{N}/u.test(text)) return [];
    const words = (value: string) => value.toLowerCase().match(/[\p{L}\p{N}]{3,}/gu) ?? [];
    const saved = new Set(this.manifest.dataTypes.flatMap((type) => [
      type.name, type.title, ...(type.alsoCalled ?? []),
      ...Object.values(type.schema.properties ?? {}).flatMap((field) => [field.title ?? '', ...(field.enum ?? []).map(String)]),
      ...(this.examples[type.name] ?? []).flatMap((item) => Object.values(item).filter((value): value is string => typeof value === 'string')),
    ]).flatMap(words));
    if (!words(text).some((word) => saved.has(word))) return [];
    return [`${tool.name} answers ${JSON.stringify(text.slice(0, 200))} whatever is saved: with the examples, with nothing saved and with other items. Read what is saved in the tool, and answer from that.`];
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
    const copy = result.outcome?.changes.find((change) => change.kind !== 'delete' && this.copies.has(change.type));
    if (copy) problems.push(`Data type ${copy.type} is marked as a copy, but this tool saves it. Only the screen can ask a service, so what a tool saves is something of the app's own.`);
    // What a tool says about itself is what the person is asked to trust, so its effect is held to it.
    const removed = tool.annotations.destructiveHint === false ? result.outcome?.changes.find((change) => change.kind === 'delete') : undefined;
    if (removed) problems.push(`It says that it takes nothing away ("destructiveHint": false), but it removed a saved ${this.manifest.dataTypes.find((t) => t.name === removed.type)?.title ?? removed.type}.`);
    await page.close();
    return { ...result, problems };
  }

  /** Every scenario runs in both places, because "today" is where apps most often go wrong. */
  async scenarios() {
    const problems: string[] = [];
    for (const [i, scenario] of this.list.entries()) {
      const results = await Promise.all(PLACES.map((look, at) => this.runScenario(scenario, { ...look, dark: at === 1, ...(at === 1 ? { width: 360 } : {}) }, i === 0 && at === 0, at === 0 ? i : undefined)));
      const failed = results.findIndex((found) => found.length), passes = results.findIndex((found) => !found.length);
      // What goes wrong the same way in both places is said once.
      const same = (problem: string) => problem.replace(/^(".*?") at [^:]*:\d\d in [^:]*:/, '$1').split(' The screen shows:')[0]!;
      const once = results.flat().filter((problem, at, all) => all.findIndex((other) => same(other) === same(problem)) === at);
      problems.push(...once.map((problem) => (failed >= 0 && passes >= 0 ? `${problem} ${this.onlyThere(scenario, PLACES[failed]!, PLACES[passes]!)}` : problem)));
    }
    // The scenarios are the agent's own, and can pass without the app saving or showing anything.
    if (problems.length) return problems;
    const lost = await this.stillWorks();
    if (lost.length) return lost;
    const proof = [...await this.copied(), ...(this.own.length ? await this.proof() : [])];
    return proof.length ? proof : this.asDrawn();
  }

  /** What the person saves, without copies of what a service said. */
  private get own(): DataType[] {
    return this.manifest.dataTypes.filter((type) => !this.copies.has(type.name));
  }

  /**
   * The same steps pass in one place and fail in the other. The clock is the only thing that differs, so this says
   * what day it is in both, and on which days the examples stand.
   */
  private onlyThere(scenario: Scenario, failed: Look, passes: Look): string {
    const days = scenario.data !== 'examples' ? [] : [...new Set(Object.values(this.examples).flat().flatMap((item) => Object.values(item)).flatMap((value) => (typeof value === 'string' ? /^\d{4}-\d{2}-\d{2}(?=$|T)/.exec(value) ?? [] : [])))].sort();
    const hour = (look: Look) => look.now.slice(11, 16);
    return `(The same steps pass at ${place(passes)}. Only the clock and the time zone differ: it is ${hour(failed)} where it fails and ${hour(passes)} where it passes, and UTC is on ${utcDay(failed)} for the first and ${utcDay(passes)} for the second.`
      + `${days.length ? ` The examples hold the days ${days.slice(-4).join(', ')}.` : ''} Look for a moment that falls on another day there, or for an answer that depends on the hour.)`;
  }

  /**
   * An app can say that a data type is only a copy of what a service said. Then the rules for what a person saves
   * leave it out, so this makes sure that it is true: it is saved when the service answers, never while the person
   * says no to the service, and it never holds words that were typed.
   */
  private async copied(): Promise<string[]> {
    if (!this.copies.size) return [];
    const usual = this.usual, off: Conditions = { ...usual, grants: Object.fromEntries(Object.keys(usual.grants ?? {}).map((name) => [name, 'off' as const])) };
    const wrote = (app: AppPage) => app.session.own.filter((change) => change.kind !== 'delete' && this.copies.has(change.type));
    const says = (change: Change) => change.type;
    const tries = this.list.slice(0, MOST_COPY_TRIES);
    const opened = async (conditions: Conditions, saved: Saved, steps: Step[]) => {
      const gateway = this.gateway(saved, PLACES[0]!, conditions), app = await this.browser.open(this.web, gateway.openScreen(), PLACES[0]!);
      try {
        // A step that can't be taken here ends the way, and what was saved until then still counts.
        for (const step of steps) if (step.do === 'callTool' ? await this.toolStep(gateway, app, step, PLACES[0]!) : await takeStep(app, step)) break;
        await app.settle();
        return wrote(app);
      } finally {
        await app.close();
      }
    };
    const acts = (scenario: Scenario) => scenario.steps.filter((step) => !step.do.startsWith('expect') && step.do !== 'answerAccess');
    const savedFor = (scenario: Scenario) => (scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples);
    const [first, ...refused] = await Promise.all([opened(usual, {}, []), opened(off, {}, []), ...tries.map((scenario) => opened(off, savedFor(scenario), acts(scenario)))]);
    const sneaked = refused.flat()[0];
    if (sneaked) return [`Data type ${says(sneaked)} is marked as a copy, but it is saved while the person says no to the service. Then it is something of the app's own: leave "copyOf" out.`];
    const typed = this.list.flatMap((scenario) => scenario.steps.flatMap((step) => (step.do === 'type' && step.text.trim().length > 2 ? [step.text.trim()] : [])));
    const quoted = (text: string) => JSON.stringify(text).slice(1, -1), heard = this.seen.flatMap((seen) => seen?.heard ?? []);
    const texts = (value: unknown): string[] => (typeof value === 'string' ? [value] : value && typeof value === 'object' ? Object.values(value).flatMap(texts) : []);
    const holdsWord = (all: string[], text: string) => all.some((one) => new RegExp(`(?<![\\p{L}\\p{N}])${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\p{L}\\p{N}])`, 'u').test(one));
    const kept = [...first!, ...this.seen.flatMap((seen) => seen?.copied ?? [])];
    const holds = kept.find((change) => typed.some((text) => holdsWord(texts(change.after), text)
      // A town that was searched for by its name comes back from the service with the same name.
      && !heard.some((answer) => answer.includes(quoted(text)))));
    if (holds) return [`Data type ${says(holds)} is marked as a copy, but it holds words that were typed. Save those in a data type of their own, without "copyOf".`];
    const never = [...this.copies].find((name) => !kept.some((change) => change.type === name));
    return never ? [`Data type ${never} is marked as a copy, but nothing saves it when the service answers. Save it when the answer comes, or add a scenario with "data": "empty" that goes to the screen where that happens.`] : [];
  }

  /**
   * What the scenarios did, as far as it can be seen from outside the app. `texts` starts with the screen before
   * the first step, then holds it after each step. `names` are the labels that only a screen reader says.
   */
  private readonly seen: { wroteAt?: number; texts: string[]; names: string[]; at: Map<string, number>; copied: Change[]; heard: string[] }[] = [];

  /**
   * A change must not take away what the app could do. The scenarios of the version before run once more, with the
   * examples they were written for, except those that are still in scenario.json as they were, which have just run,
   * and those that the change says it replaces.
   */
  private async stillWorks(): Promise<string[]> {
    if (!this.before) return [];
    const same = (old: Scenario) => this.list.some((now) => JSON.stringify(now) === JSON.stringify(old));
    const again = this.before.list.filter((old) => !same(old) && !this.replaced.some((r) => r.scenario === old.name));
    const found = await Promise.all(again.map((old) => this.runScenario(old, PLACES[0]!, false, undefined, this.before!.examples)));
    return found.flatMap((problems, i) => problems.slice(0, 1).map((problem) => `What the app could do before is gone: ${problem.replace(/ at [^:]*:/, ' no longer works:')} `
      + `Keep it working. Only if the change the person asked for replaces it, name "${again[i]!.name}" under "replaced" in scenario.json, with the reason.`));
  }

  /** The headings and buttons of the draft are in the app, on screens that the checks reach. */
  private asDrawn(): string[] {
    if (!this.agreed?.html) return [];
    const reached = this.seen.flatMap((s) => [...s.texts, ...s.names]).join('\n').replace(/\s+/g, ' ');
    const said = (labels: string[]) => labels.map((l) => `"${l}"`).join(', ');
    return drawnScreens(this.agreed.html).flatMap(({ title, labels }, i) => {
      const missing = labels.filter((label) => !reached.includes(label.toLowerCase()));
      if (i === 0 && missing.length * 2 > labels.length) {
        return [`The first screen of the draft the person agreed to shows ${said(missing)}, and no screen that the checks reach does. Build what was drawn, with the same words on headings and buttons.`];
      }
      if (i > 0 && labels.length && missing.length === labels.length) {
        return [`The draft the person agreed to has the screen "${title}" with ${said(labels)}. No screen that the checks reach shows any of that. Build that screen as drawn, and add a scenario that opens it.`];
      }
      return [];
    });
  }

  private async textOf(app: AppPage) {
    return (await app.page.locator('#root').innerText({ timeout: 3000 }).catch(() => '')).toLowerCase();
  }

  /** Opens a page for work that hands back something other than problems. */
  private async look<T>(saved: Saved, work: (app: AppPage, gateway: FakeGateway) => Promise<T>, scenario?: Scenario): Promise<T | undefined> {
    const gateway = this.gateway(saved, PLACES[0]!, scenario && this.conditions(scenario));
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
    return (await Promise.all([this.shows(), this.failedSave(touch), this.untyped(), this.overnight(touch)])).flat();
  }

  /**
   * A scenario's name is a claim, and its steps may show nothing of it. One counts as a try when something it did
   * changed what it then expects: words that were not on the screen before a tap or a tool call and are there
   * after it, or a tool call that changed what is saved. Whether the steps fit the name is not judged here.
   */
  whatWasTried(): Tried {
    const tried: Tried = { proven: [], looked: [] };
    for (const [i, scenario] of this.list.entries()) {
      const texts = this.seen[i]?.texts ?? [];
      const acts = scenario.steps.flatMap((step, at) => (['tap', 'type', 'choose', 'callTool', 'back', 'answerAccess', 'moveTo'].includes(step.do) ? [at] : []));
      const proven = scenario.steps.some((step, at) => {
        if (step.do === 'callTool') return (step.expectChanges ?? 0) > 0;
        const after = texts[at + 1];
        if (after === undefined) return false;
        // The screen before each earlier act: `texts` starts before the first step.
        return acts.filter((act) => act < at).some((act) => {
          const before = texts[act] ?? '';
          if (step.do === 'expectText') return !before.includes(step.text.toLowerCase()) && after.includes(step.text.toLowerCase());
          if (step.do === 'expectNoText') return before.includes(step.text.toLowerCase()) && !after.includes(step.text.toLowerCase());
          return step.do === 'expectCount' && before !== after;
        });
      });
      (proven ? tried.proven : tried.looked).push(scenario.name);
    }
    return tried;
  }

  /**
   * A mini-app stays open for days. One that reads the date once, when it starts, saves under yesterday after
   * midnight. The same taps are made in an app that was open over midnight and in one opened after it, and the
   * days they save must be the same.
   */
  private async overnight(index: number): Promise<string[]> {
    const scenario = this.list[index]!;
    const steps = scenario.steps.slice(0, this.seen[index]!.wroteAt! + 1).filter((step) => step.do === 'tap' || step.do === 'type' || step.do === 'choose' || step.do === 'answerAccess');
    const saved = scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples;
    const days = async (start: Look, waitMs: number) => {
      const gateway = this.gateway(saved, start, this.conditions(scenario));
      const app = await this.browser.open(this.web, gateway.openScreen(), start);
      try {
        if (app.problems.length) return undefined;
        if (waitMs) {
          gateway.outside.wait(waitMs / 1000);
          await app.page.clock.fastForward(waitMs);
          await app.settle();
        }
        for (const step of steps) if (await takeStep(app, step)) return undefined;
        await app.settle();
        const texts = (value: unknown): string[] => (typeof value === 'string' ? [value] : Array.isArray(value) ? value.flatMap(texts) : value && typeof value === 'object' ? Object.values(value).flatMap(texts) : []);
        return app.session.own.filter((change) => !this.copies.has(change.type)).flatMap((change) => texts(change.after)).map((value) => /^\d{4}-\d{2}-\d{2}/.exec(value)?.[0]).filter((day) => day !== undefined).sort();
      } finally {
        await app.close();
      }
    };
    // Steps that name a day can't be taken on another one. Then nothing is learned here, and nothing is claimed.
    const [stayed, opened] = await Promise.all([days(EVENING, OVER_MIDNIGHT_MS), days({ ...EVENING, now: `${NEXT_DAY}T00:20:00` }, 0)]);
    if (!stayed || !opened || stayed.join() === opened.join() || !stayed.includes(TODAY) || !opened.includes(NEXT_DAY)) return [];
    return [`"${scenario.name}": an app that stays open over midnight saves under ${TODAY}, and one that is opened after midnight saves under ${NEXT_DAY}. Read the date at the moment something is saved, not once when the app starts, and show the new day when the app is looked at again.`];
  }

  /** Whether `text` holds these words. Long ones may be cut off on the screen. */
  private has(text: string, words: string) {
    return text.includes(words.toLowerCase().slice(0, 20));
  }

  /** The saved words are on the screen, and they are the saved ones: with other items, the other words show. */
  private async shows(): Promise<string[]> {
    const { saved, swaps } = withOtherWords(this.own, this.examples);
    const nothing = (example?: string) => [`Nothing that is saved is shown on any screen the checks reach${example ? `, not even ${example} from your examples` : ''}. The first screen is the same with one saved item fewer. Show the saved items. If they are on another screen, add a scenario with "data": "examples" that opens it.`];
    // Without words to look for, an app is only refused when its first screen never changes, whatever is saved.
    if (!swaps.size) return await this.depends(true) ? [] : nothing();
    const [empty, first] = await Promise.all([this.look({}, (app) => this.textOf(app)), this.look(this.examples, (app) => this.textOf(app))]);
    // What also shows with nothing saved is part of the app, not something saved.
    const own = (text: string) => [...swaps.keys()].filter((words) => this.has(text, words) && !this.has(empty ?? '', words));
    let where: { scenario?: number; until: number; words: string[] } | undefined = own(first ?? '').length ? { until: 0, words: own(first!) } : undefined;
    for (const [i, scenario] of this.list.entries()) {
      if (where || scenario.data !== 'examples') continue;
      const at = this.seen[i]?.texts.findIndex((text) => own(text).length) ?? -1;
      if (at >= 0) where = { scenario: i, until: at, words: own(this.seen[i]!.texts[at]!) };
    }
    // An app may keep words that it never shows, such as a note for the assistant, and draw the rest as a picture.
    if (!where) return await this.depends(false) ? [] : nothing(JSON.stringify([...swaps.keys()][0]));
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
    }, where.scenario === undefined ? undefined : this.list[where.scenario]);
    return found ? [`With other items saved, ${found} The screen must show what is saved, whatever it is, and never words that are written into the app.`] : [];
  }

  /** Whether the first screen changes when one of the saved items is taken away, or, if asked, when all are. */
  private async depends(orEmpty: boolean): Promise<boolean> {
    const items = Object.entries(this.examples).filter(([type]) => !this.copies.has(type)).flatMap(([type, list]) => list.map((_, i) => [type, i] as const)).slice(0, 4);
    const without = items.map(([type, at]) => ({ ...this.examples, [type]: this.examples[type]!.filter((_, i) => i !== at) }));
    const drawn = (saved: Saved) => this.look(saved, (app) => app.page.locator('#root').innerHTML({ timeout: 3000 }).catch(() => undefined));
    const [whole, ...others] = await Promise.all([this.examples, ...without, ...(orEmpty ? [{}] : [])].map(drawn));
    return whole === undefined || others.some((other) => other !== undefined && other !== whole);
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
    }, scenario);
    return found ? [found] : [];
  }

  /**
   * Each button of the first screen is tapped once. A tap may change an item in any way the app likes, but an item
   * must not come out of it with less than it held: a detail that was saved and is gone without anyone deleting it.
   * Nor may taps write the same words over what different items held. Taking a detail away is fine where that is what the button is for. Two things show it: the button names the
   * detail, as "Clear note" does, or the next tap on it gives the detail back, as a switch does.
   */
  private async untyped(): Promise<string[]> {
    const words = (text: string): string[] => text.toLowerCase().match(/[\p{L}\p{N}]{3,}/gu) ?? [];
    const optional = (type: DataType) => Object.keys(type.schema.properties ?? {}).filter((name) => !type.schema.required?.includes(name));
    const types = this.own;
    if (!types.length) return [];
    // Words that only a person can have written: text without a fixed set of values or a form such as a date.
    const typed = (type: DataType) => Object.entries(type.schema.properties ?? {}).filter(([, field]) => field.type === 'string' && !field.enum && !field.format && field.const === undefined).map(([name]) => name);
    const buttons = (app: AppPage) => app.page.getByRole('button').filter({ visible: true });
    const count = Math.min(await this.look(this.examples, (app) => buttons(app).count()) ?? 0, MAX_TAPS);
    const replaced: { name: string; item: string; type: DataType; field: string; was: string; now: string }[] = [];
    const found = await Promise.all(Array.from({ length: count }, (_, i) => this.look(this.examples, async (app) => {
      const button = buttons(app).nth(i);
      const name = ((await button.getAttribute('aria-label').catch(() => null)) ?? (await button.innerText().catch(() => ''))).trim().slice(0, 80);
      if (!await button.isEnabled().catch(() => false)) return undefined;
      await button.tap({ timeout: 2000 }).catch(() => {});
      await app.settle();
      const changes = [...app.session.own];
      let again: typeof changes | undefined;
      for (const change of changes) {
        const type = types.find((t) => t.name === change.type);
        if (change.kind !== 'update' || !type) continue;
        // The item's own words in a label, such as its title, say nothing about what the button does.
        const own = Object.values(change.before ?? {}).filter((value): value is string => typeof value === 'string' && value.length > 0);
        const label = words(own.reduce((text, value) => text.split(value).join(' '), name));
        const named = (field: string) => {
          const detail = words(`${field.replace(/([a-z\d])([A-Z])/g, '$1 $2')} ${type.schema.properties?.[field]?.title ?? ''}`);
          return label.some((word) => detail.includes(word));
        };
        const secondTap = async () => {
          if (again) return again;
          await button.tap({ timeout: 2000 }).catch(() => {});
          await app.settle();
          return again = app.session.own.slice(changes.length);
        };
        // A tap may add to an item's words, or put there what its own label says. Other new words are noted, and
        // judged below once every button was tapped.
        for (const field of typed(type)) {
          const was = change.before?.[field], now = change.after?.[field];
          if (typeof was !== 'string' || typeof now !== 'string' || !was.trim() || !now.trim() || now.includes(was) || named(field)) continue;
          if (name.toLowerCase().includes(now.trim().toLowerCase())) continue;
          replaced.push({ name, item: change.id, type, field, was, now });
        }
        for (const field of optional(type)) {
          if (change.before?.[field] === undefined || change.after?.[field] !== undefined) continue;
          if (named(field)) continue;
          if ((await secondTap()).some((next) => next.kind === 'update' && next.type === change.type && next.before?.[field] === undefined && next.after?.[field] !== undefined)) continue;
          return `Tapping "${name}" lost "${field}" of a saved ${type.title}: it held ${JSON.stringify(change.before[field]).slice(0, 80)} and holds nothing now. `
            + 'A change keeps everything else that the item held: records.update(item, { ...item.data, /* only what changed */ }). '
            + 'If taking it away is what this button is for, name that detail in its label.';
        }
      }
      return undefined;
    })));
    // An app may write an item's words itself, and change them at a tap. But when taps on two items put the same
    // words where each held its own, nothing of the items was kept: those were written over, by a change of
    // something else.
    const over = replaced.flatMap((one) => replaced.filter((other) => other.item !== one.item && other.type === one.type && other.field === one.field && other.now === one.now && other.was !== one.was).slice(0, 1).map((other) =>
      `Tapping "${one.name}" changed "${one.field}" of a saved ${one.type.title} from ${JSON.stringify(one.was.slice(0, 60))} to ${JSON.stringify(one.now.slice(0, 60))}, and tapping "${other.name}" put the same words on another one, though nothing was typed. `
      + 'A change keeps everything else that the item held: records.update(item, { ...item.data, /* only what changed */ }). '
      + 'If this detail only ever holds one of a few fixed words, list them under "enum" in app.json, or say the word in the button\'s label.')).slice(0, 1);
    return [...found.filter((p): p is string => !!p), ...over];
  }

  private async runScenario(scenario: Scenario, look: Look, keep: boolean, note?: number, examples?: Saved) {
    const saved = scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : examples ?? this.examples;
    const gateway = this.gateway(saved, look, this.conditions(scenario));
    const seen: Trial['seen'][number] = { texts: [], names: [], at: new Map(), copied: [], heard: [] };
    const reach = (steps: number) => { for (const { what, answered } of gateway.outside.calls) if (answered && !seen.at.has(what)) seen.at.set(what, steps); };
    if (note !== undefined) this.seen[note] = seen;
    const record = async (page: AppPage) => {
      seen.texts.push(await this.textOf(page));
      const names = await page.page.locator('#root [aria-label]').evaluateAll((all) => all.map((e) => e.getAttribute('aria-label') ?? '')).catch(() => []);
      for (const name of names) if (!seen.names.includes(name.toLowerCase())) seen.names.push(name.toLowerCase());
    };
    const problems = await this.screen(gateway, look, async (page) => {
      if (note !== undefined) await record(page);
      reach(0);
      for (const [i, step] of scenario.steps.entries()) {
        const wrong = step.do === 'callTool' ? await this.toolStep(gateway, page, step, look) : await takeStep(page, step);
        reach(i + 1);
        if (note !== undefined && !wrong) {
          if (seen.wroteAt === undefined && page.session.own.some((change) => !this.copies.has(change.type))) seen.wroteAt = i;
          await record(page);
        }
        if (wrong || page.problems.length) {
          if (this.shots.length < MAX_SHOTS) await this.shoot(page, `${scenario.name}, step ${i + 1}`);
          return wrong ? [`step ${i + 1} (${showStep(step)}): ${wrong}`] : [];
        }
      }
      seen.heard.push(...page.session.gateway.outside.heard);
      seen.copied.push(...page.session.own.filter((change) => this.copies.has(change.type) && change.kind !== 'delete'));
      if (keep) await this.shoot(page, scenario.name);
      // An earlier scenario ends on a screen that the new ones reach too, or that is gone.
      if (!examples) this.looks.push(...(await this.inspect(page)).map((p) => `At the end of "${scenario.name}": ${p}`));
      // Where a scenario ends on an inner screen, the phone's Back must close it. The checks press it themselves.
      for (let inner = await innerScreens(page); note !== undefined && inner > 0; inner = await innerScreens(page)) {
        const shown = await this.textOf(page);
        await pressBack(page);
        if (page.problems.length) return [];
        if (await innerScreens(page) >= inner || await this.textOf(page) === shown) return ['After the last step, the phone\'s Back still shows the same screen. With useBack(open, close), close has to take that screen away.'];
      }
      return [];
    });
    return problems.map((p) => `"${scenario.name}" at ${place(look)}: ${p}`);
  }

  /** Does the steps once, and stops at the first that can't be done. */
  async tryOut(scenario: Scenario, dark: boolean): Promise<Tryout> {
    const look = { ...PLACES[0]!, dark };
    const saved = scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples;
    const gateway = this.gateway(saved, look, this.conditions(scenario));
    const said: string[] = [];
    let shows = '', failed = false;
    const problems = await this.screen(gateway, look, async (page) => {
      for (const [i, step] of scenario.steps.entries()) {
        const wrong = step.do === 'callTool' ? await this.toolStep(gateway, page, step, look) : await takeStep(page, step);
        said.push(`${i + 1}. ${showStep(step)}: ${wrong ?? 'done'}`);
        if (wrong) failed = true;
        if (wrong || page.problems.length) break;
      }
      const words = (await page.page.locator('body').innerText({ timeout: 3000 }).catch(() => '')).replace(/\s*\n\s*/g, '\n').trim();
      shows = words ? `The screen now says:\n${words.length > MOST_WORDS ? `${words.slice(0, MOST_WORDS)}…` : words}` : 'The screen shows no text.';
      await this.shoot(page, 'Your try').catch(() => {});
      return [];
    });
    const png = this.shots.at(-1)?.png;
    const left = scenario.steps.length - said.length;
    return {
      wrong: failed || problems.length > 0, ...(png ? { png } : {}),
      text: [...said, ...(left ? [`${left} more ${left === 1 ? 'step was' : 'steps were'} not done.`] : []), ...problems.map((p) => `Problem: ${p}`), shows].filter(Boolean).join('\n'),
    };
  }

  private async toolStep(gateway: FakeGateway, page: AppPage, step: Extract<Step, { do: 'callTool' }>, look: Look): Promise<string | undefined> {
    const tool = this.manifest.tools.find((t) => t.name === step.tool);
    if (!tool) return `The tool ${step.tool} is gone.`;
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

  private get reached(): Reached[] {
    // Only where all is allowed and works does a scenario show the way to a screen that has its data.
    return this.list.flatMap((scenario, i) => {
      const { grants = {}, standIns = {}, notifications = 'on' } = conditionsOf(scenario, this.manifest);
      const seen = this.seen[i];
      return seen && !Object.values(grants).includes('off') && !Object.keys(standIns).length && notifications === 'on' ? [{ scenario, at: seen.at, texts: seen.texts }] : [];
    });
  }

  get usesOutside() {
    return usesOutside(this.manifest, this.reached);
  }

  /** What the app does when the person says no, when the internet is gone, and so on. */
  async access(): Promise<string[]> {
    const savedFor = (scenario: Scenario) => (scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples);
    return accessChecks({
      manifest: this.manifest, usual: (scenario) => ({ ...this.conditions(scenario), notifications: 'on' }), 
      savedWords: (scenario, own) => savedTexts(own ? Object.fromEntries(Object.entries(savedFor(scenario)).filter(([type]) => !this.copies.has(type))) : savedFor(scenario)),
      open: async (scenario, conditions, work) => {
        const done: Awaited<ReturnType<typeof work>>[] = [];
        const problems = await this.screen(this.gateway(savedFor(scenario), PLACES[0]!, conditions), PLACES[0]!, async (app) => {
          done.push(await work(app, app.session.gateway));
          return [];
        });
        return { ...(done.length ? { result: done[0]! } : {}), problems };
      },
      step: (app, gateway, step) => (step.do === 'callTool' ? this.toolStep(gateway, app, step, PLACES[0]!) : takeStep(app, step)),
      textOf: (app) => this.textOf(app), inspect: (app) => this.inspect(app),
    }, this.reached);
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
    const first = (name: string, look: Partial<Look>, work: (app: AppPage) => Promise<string[]>, saved = this.examples) => {
      const full = { ...PLACES[0]!, ...look };
      return this.screen(this.gateway(saved, full), full, work).then((found) => found.map((p) => `First screen, ${name}: ${p}`));
    };
    const classes = this.agreed ? classesOf(this.agreed.css) : [];
    const plain = (dark: boolean) => first(dark ? 'dark' : 'light', { dark }, async (app) => {
      await this.shoot(app, `First screen, ${dark ? 'dark' : 'light'}`);
      bright[Number(dark)] = await (await Inspector.open(app.page)).brightness();
      const used = !this.agreed || dark || await app.page.locator('#root [class]').evaluateAll((all, names) => all.some((e) => [...e.classList].some((c) => names.includes(c))), classes);
      return [...(used ? [] : [`the agreed design is not used. Nothing on it has a class from ${DESIGN}. Build the screens from those classes, as in the draft.`]), ...await this.inspect(app)];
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
    // The examples are the agent's own. What people really save is nothing at first, then a lot, and long words.
    if (!found.length && this.manifest.dataTypes.length) {
      const others: [string, Saved][] = [['with nothing saved', {}], ['with 400 items', this.many()], ['with long words', this.longWords()]];
      for (const [name, saved] of others) {
        found.push(...await first(name, {}, (app) => this.inspect(app), saved));
        if (found.length) break;
      }
    }
    const [light, dark] = bright;
    // An agreed design may have one look by day and by night. One that changes must still get darker.
    if (light != null && dark != null && (this.agreed ? dark > light : dark >= light)) found.push("First screen: it doesn't follow the phone's dark mode. The dark background must be darker than the light one.");
    return found;
  }

  /**
   * The widget for Home is a page of its own. It is opened as the phone opens it: with a session that can only read
   * the saved items, in the box of a tile, once for each size, and small also in the higher box of the phone's home screen. See template/WIDGET.md, "Checked on every build".
   */
  async widget(): Promise<string[]> {
    const sets: [string, Saved][] = this.manifest.dataTypes.length
      ? [['with the examples', this.examples], ['with nothing saved', {}], ['with 400 items', this.many()]] : [['with nothing saved', {}]];
    const sizes: WidgetBox[] = ['small', 'wide', 'tall'];
    const found: string[] = [];
    for (const [i, [name, saved]] of sets.entries()) {
      // The same mistake shows at both sizes and by day and by night. It is said once, with the first place it was seen.
      const said = new Map<string, string>();
      const modes = i < 2 ? [false, true] : [false];
      const drawn = await Promise.all(sizes.flatMap((size) => (size === 'tall' ? [false] : modes).map(async (dark) => ({ size, dark, ...await this.drawWidget(size, saved, dark, this.keepsAll || (i === 0 && !dark)) }))));
      for (const size of sizes) for (const { png, dark } of drawn.filter((d) => d.size === size)) if (png) this.shots.push({ name: `Widget, ${size}${this.keepsAll ? `, ${name}${dark ? ', dark' : ''}` : ''}`, png });
      for (const { size, dark, problems } of drawn) for (const problem of problems) if (!said.has(problem)) said.set(problem, `Widget, ${size}, ${name}${dark ? ', dark' : ''}`);
      found.push(...[...said].map(([problem, where]) => `${where}: ${problem}`));
      if (found.length) return found;
      if (i < 2) {
        // Each button once, in whichever of the three boxes it is found first.
        const tried = new Set<string>();
        for (const { size, dark, buttons, look } of drawn) for (const { name: button, label } of buttons ?? []) {
          if (dark || tried.has(button)) continue;
          tried.add(button);
          const wrong = await this.pressWidget(size, saved, button, look?.drawn);
          if (wrong) return [`Widget, ${size}, ${name}: ${wrong.replace('%', `The button ${JSON.stringify(label)}`)}`];
        }
      }
      if (i > 0) continue;
      const [small, wide] = (['small', 'wide'] as const).map((size) => drawn.find((d) => d.size === size && !d.dark)?.look);
      if (!small || !wide) continue;
      if (small.texts.join('\n') === wide.texts.join('\n') && small.shapes === wide.shapes) {
        return [`Widget: wide is small stretched. Both show the same ${small.texts.length ? `words (${small.texts.slice(0, 4).map((t) => `"${t.slice(0, 30)}"`).join(', ')})` : 'picture'} and the same ${small.shapes} shapes, ${name}. `
          + 'Wide steps back and draws what is around the object: the week around today, the whole row, the next two. Read `size` in Widget and draw that layer when it is "wide".'];
      }
      const copied = await this.firstScreenSmall(wide);
      if (copied) return [copied];
    }
    return found;
  }

  /** Opens the widget once and reads it. `keep` hands back its picture, for the agent to look at. */
  private async drawWidget(box: WidgetBox, saved: Saved, dark: boolean, keep: boolean): Promise<{ problems: string[]; look?: WidgetLook; png?: Uint8Array; buttons?: { name: string; label: string }[] }> {
    const size: WidgetSize = box === 'tall' ? 'small' : box;
    const look: Look = { ...PLACES[0]!, ...(box === 'tall' ? TALL : WIDGET_SIZES[box]), dark, scale: 2 };
    const session = this.gateway(saved, look).openWidget();
    const app = await this.browser.open(this.web, session, look, `${WIDGET_PAGE}?size=${size}`);
    try {
      const drawn = app.problems.length ? undefined : await session.whenDrawn(WIDGET_MS);
      if (drawn) await app.settle();
      const png = keep ? await app.page.screenshot({ timeout: 5000 }).catch(() => undefined) : undefined;
      const kept = { ...(png ? { png } : {}), ...(drawn ? { buttons: drawn.buttons } : {}) };
      const refused = (reason: string) => session.refusals.some((r) => r.reason === reason);
      const found: string[] = [];
      // A widget that saves in `load` also fails to draw, and a page that crashed also says nothing. The cause is named, not what follows from it.
      if (refused('TOOL_READ_ONLY')) found.push('The widget tried to save while it was drawn. Only `press` may save, when the person pressed a button. `load` and `Widget` work out the picture from what is saved and the time, and never create, change or remove an item.');
      if (refused('NEEDS_SCREEN')) found.push('The widget asked for something from outside: a block, an address or a notification. A widget reads only what is saved, with `records`. If it needs a value from outside, let the app save it as an item when the screen gets it, and show that with its age.');
      found.push(...session.refusals.filter((r) => ['INVALID_INPUT', 'APP_ACCESS_MISSING'].includes(r.reason)).map((r) => `The widget sent something the platform refused: ${r.message}`));
      found.push(...app.problems);
      if (!found.length && !drawn) found.push(`It did not say within ${WIDGET_MS / 1000} seconds that it is drawn. \`load\` must come back quickly: read with \`records\` and wait for nothing else.`);
      if (!found.length && drawn!.failed) found.push('It could not be drawn: `load` or `Widget` threw an error. Both must work with nothing saved, and with items that have only their required fields.');
      if (found.length) return { problems: found, ...kept };

      const inspector = await Inspector.open(app.page);
      const read = await inspector.widget(false);
      const name = this.manifest.name;
      const bare = (text: string) => text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').replace(/\bwidget\b/g, '').trim();
      const example = 'such as "5 of 8 glasses today": the value first, then what it is';
      if (read.role !== 'img' || !read.label?.trim()) found.push(`Its outermost element needs role="img" and an aria-label that says in words what the picture shows, ${example}.`);
      else if (!bare(read.label) || bare(read.label) === bare(name)) found.push(`Its spoken description is only ${JSON.stringify(read.label.trim().slice(0, 60))}. Home already says the app's name. Say what the picture shows, ${example}.`);
      found.push(...read.problems);
      found.push(...(await inspector.pale()).map((html) => `These words are too pale to read: ${html}. Text needs a contrast of 4.5 to 1 with what is behind it, and 3 to 1 when it is large. Use --ink and --ink-soft on --sheet, in light and in dark.`));
      const shown = await this.shownPart(await app.page.screenshot({ timeout: 5000 }));
      if (shown < BLANK && !read.problems.length) {
        found.push(`It is blank${dark ? ' in dark mode' : ''}: nothing in the picture can be told from its background. Every state has a face. `
          + (Object.keys(saved).length ? 'Show the label and the hero.' : 'With nothing saved, show the label and the hero as it is at zero, or a few words in the app\'s own voice, such as "No runs yet".')
          + (dark ? ' Take the colors from --sheet, --ink and --ink-soft, which change with the phone.' : ''));
      }
      if (found.length || dark) return { problems: found, look: read, ...kept };
      await inspector.enlargeText();
      return { problems: (await inspector.widget(true)).problems.map((p) => `with 200% text: ${p}`), look: read, ...kept };
    } finally {
      await app.close();
    }
  }

  /**
   * Presses a button of the widget as the phone does: the widget's page opens once more, `press` runs, what it changed is
   * saved, and the page draws what is saved then. Says what is wrong, with a % where the button is named.
   */
  private async pressWidget(box: WidgetBox, saved: Saved, button: string, before?: string): Promise<string | undefined> {
    const look: Look = { ...PLACES[0]!, ...(box === 'tall' ? TALL : WIDGET_SIZES[box]), dark: false, scale: 1 };
    const session = this.gateway(saved, look).openPress();
    const app = await this.browser.open(this.web, session, look, `${WIDGET_PAGE}?size=${box === 'tall' ? 'small' : box}&press=${encodeURIComponent(button)}`);
    try {
      const drawn = await session.whenDrawn(WIDGET_MS);
      const [refusal] = session.refusals;
      if (refusal) return `% was refused: ${refusal.message}`;
      if (session.pressed === 'failed') return `% did not work${app.problems[0] ? `: ${app.problems[0]}` : ''}. \`press\` in ${WIDGET} gets the button's data-press and saves with \`records\`.`;
      if (session.pressed === 'nothing') return '% saved nothing. A press changes something that is saved, every time. A button with nothing left to do is not drawn.';
      if (!drawn || !session.pressed) return `% did not finish within ${WIDGET_MS / 1000} seconds. \`press\` saves with \`records\` and waits for nothing else.`;
      if (drawn.failed || app.problems.length) return `after a press on %, the widget could not be drawn${app.problems[0] ? `: ${app.problems[0]}` : ''}.`;
      if ((await (await Inspector.open(app.page)).widget(false)).drawn === before) return '% changes nothing that can be seen. After a press the widget shows it: one more, the next one, or done.';
      return undefined;
    } finally {
      await app.close();
    }
  }

  /** How much of a picture is in another tone than most of it, from 0 to 1. Read in an empty page, away from the app. */
  private shownPart(png: Uint8Array): Promise<number> {
    return this.browser.inEmptyPage<number>(`(async () => {
      const image = new Image();
      image.src = 'data:image/png;base64,${Buffer.from(png).toString('base64')}';
      await image.decode();
      const pen = new OffscreenCanvas(image.width, image.height).getContext('2d');
      pen.drawImage(image, 0, 0);
      const { data } = pen.getImageData(0, 0, image.width, image.height);
      const tones = new Map();
      for (let i = 0; i < data.length; i += 4) {
        const tone = (data[i] >> 3) << 10 | (data[i + 1] >> 3) << 5 | data[i + 2] >> 3;
        tones.set(tone, (tones.get(tone) ?? 0) + 1);
      }
      return 1 - Math.max(...tones.values()) / (data.length / 4);
    })()`);
  }

  /**
   * A widget that is the first screen made small shows the same words as the top of that screen, row by row. Only a
   * clear case counts: a widget may well share a word or two with its app. Numbers and short names of days don't count,
   * because a drawing of a week or a month has them wherever it is shown.
   */
  private async firstScreenSmall(widget: WidgetLook): Promise<string | undefined> {
    const words = (text: string) => text.toLowerCase().replace(/\s+/g, ' ').trim();
    const pieces = [...new Set(widget.texts.map(words))].filter((piece) => /\p{L}{4}/u.test(piece));
    if (pieces.length < 5) return undefined;
    const screen = await this.look(this.examples, (app) => app.page.locator('#root').innerText({ timeout: 3000 }).catch(() => ''));
    const top = new Set((screen ?? '').split('\n').map(words).filter(Boolean).slice(0, 16));
    const same = pieces.filter((piece) => top.has(piece));
    if (same.length < 5 || same.length < pieces.length * 0.8) return undefined;
    return `Widget: it is the first screen made small. ${same.length} of its ${pieces.length} pieces of text are lines from the top of the app's first screen (${same.slice(0, 3).map((t) => `"${t.slice(0, 30)}"`).join(', ')}). `
      + 'A widget is a picture of its app, drawn for the tile: its ground, its object, one large reading, and at most one line. It counts, sums or picks the next, and never lists.';
  }

  private async shoot(app: AppPage, name: string) {
    this.shots.push({ name, png: await app.page.screenshot({ timeout: 5000 }) });
  }
}
