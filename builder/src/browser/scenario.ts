import { z } from 'zod';
import type { AppPage } from './browser.ts';
import { firstLine } from './browser.ts';
import { CASES, CATALOG, isOutside, NOTHING_OUTSIDE, OWN_ADDRESSES } from '../app/catalog.ts';
import type { Conditions } from '../gateway/outside.ts';
import type { Json, JsonObject, Manifest } from '../app/manifest.ts';

const text = z.string().min(1).max(200);
const index = z.number().int().min(1).optional().describe('Which one, counting from 1, when several match.');
export const step = z.discriminatedUnion('do', [
  z.strictObject({
    do: z.literal('tap'),
    role: z.enum(['button', 'link', 'checkbox', 'radio', 'tab', 'switch', 'gridcell', 'option', 'menuitem']),
    name: text,
    index,
  }),
  z.strictObject({ do: z.literal('type'), label: text, text: z.string().max(2000), index }),
  z.strictObject({ do: z.literal('choose'), label: text, option: text, index }),
  z.strictObject({ do: z.literal('expectText'), text }),
  z.strictObject({ do: z.literal('expectNoText'), text }),
  z.strictObject({
    do: z.literal('expectCount'),
    role: z.enum([
      'button',
      'link',
      'checkbox',
      'radio',
      'tab',
      'switch',
      'gridcell',
      'option',
      'menuitem',
      'listitem',
      'row',
      'heading',
      'img',
    ]),
    name: text.optional(),
    count: z.number().int().min(0).max(1000),
  }),
  z.strictObject({ do: z.literal('reload') }),
  z.strictObject({ do: z.literal('back') }),
  z.strictObject({
    do: z.literal('callTool'),
    tool: text,
    input: z.record(z.string(), z.unknown()),
    expectText: text.optional(),
    expectChanges: z.number().int().min(0).max(20).optional(),
  }),
  z.strictObject({
    do: z.literal('answerAccess'),
    answer: z.enum(['allow', 'not_now']),
    operations: z.array(text).min(1).max(20).optional().describe('Only these stay ticked.'),
  }),
  z.strictObject({
    do: z.literal('expectNotification'),
    text,
    at: z
      .string()
      .regex(/^(\d{4}-\d{2}-\d{2}T)?\d{2}:\d{2}$/, 'Write 19:00 or 2026-07-16T19:00.')
      .optional(),
    repeat: z.enum(['none', 'daily', 'weekly']).optional(),
  }),
  z.strictObject({
    do: z.literal('moveTo'),
    latitude: z.number().min(-90).max(90),
    longitude: z.number().min(-180).max(180),
  }),
]);
/** What the person and the services do in a scenario. What is left out is allowed and works. */
const REFUSED = 'refused';
const blockSettings = Object.fromEntries(CATALOG.map(({ name }) => [name, z.enum([REFUSED, ...CASES]).optional()]));
export const settings = {
  /** "ask" lets the platform ask, and a step answers. */
  access: z.enum(['allowed', 'ask', REFUSED]).optional(),
  notifications: z.enum(['on', 'off', 'phone_off']).optional(),
  /** The made-up answers of the app's own addresses, by the whole address. */
  web: z
    .record(
      z.string(),
      z.union([
        z.strictObject({ data: z.json() }),
        z.strictObject({ refusal: z.enum(['OFFLINE', 'SERVICE_FAILED', 'LIMIT_REACHED']) }),
      ]),
    )
    .optional(),
  // One key for each block of the catalog. They are read by name, so their type is left out here.
  ...(blockSettings as Record<never, never>),
};
const shape = z.strictObject({
  scenarios: z
    .array(
      z.strictObject({
        name: text,
        data: z.enum(['empty', 'examples', 'many']),
        steps: z.array(step).min(1).max(40),
        ...settings,
      }),
    )
    .min(1)
    .max(10),
  /** For a change to an app: scenarios of the version before that the change does away with, each with the reason. */
  replaced: z
    .array(z.strictObject({ scenario: text, because: z.string().min(10).max(300) }))
    .max(5)
    .optional(),
});
export type Replaced = NonNullable<z.infer<typeof shape>['replaced']>;
export type Scenario = z.infer<typeof shape>['scenarios'][number];
export type Step = z.infer<typeof step>;

/** Scenarios are data, never code, so the agent cannot run anything outside the page. */
export function readScenarios(
  source: string,
  manifest: Manifest,
  copies: ReadonlySet<string> = new Set(),
): { scenarios: Scenario[]; replaced: Replaced; problems: string[] } {
  let raw: unknown;
  try {
    raw = JSON.parse(source);
  } catch (error) {
    return { scenarios: [], replaced: [], problems: [`scenario.json is not valid JSON: ${(error as Error).message}`] };
  }
  const read = shape.safeParse(raw);
  if (!read.success)
    return { scenarios: [], replaced: [], problems: [`scenario.json: ${z.prettifyError(read.error)}`] };
  const { scenarios, replaced = [] } = read.data;
  const steps = scenarios.flatMap((s) => s.steps);
  const problems: string[] = [];
  if (new Set(replaced.map((r) => r.scenario)).size !== replaced.length)
    problems.push('scenario.json names a scenario twice under "replaced".');
  for (const step of steps) {
    if (step.do === 'callTool' && !manifest.tools.some((t) => t.name === step.tool))
      problems.push(`scenario.json calls ${step.tool}, which is not in app.json.`);
  }
  for (const tool of manifest.tools.filter((t) => !t.annotations.readOnlyHint)) {
    if (!steps.some((s) => s.do === 'callTool' && s.tool === tool.name && s.expectChanges !== 0)) {
      problems.push(`scenario.json needs a callTool step where ${tool.name} proposes a change.`);
    }
  }
  problems.push(...scenarios.flatMap((s) => settingProblems(s, manifest)));
  if (
    webAddresses(manifest).length &&
    !scenarios.some((s) => Object.values(s.web ?? {}).some((answer) => 'data' in answer))
  ) {
    problems.push(
      'scenario.json needs a scenario with "web": made-up answers of the app\'s own address, such as { "https://api.example.org/v1/today": { "data": { "open": true } } }.',
    );
  }
  const reloads = scenarios.some((s) => {
    const at = s.steps.findIndex((step) => step.do === 'reload');
    return at > 0 && s.steps.slice(at).some((step) => step.do === 'expectText' || step.do === 'expectCount');
  });
  // What only keeps a service's last answer is not saved by touch.
  if (manifest.dataTypes.some((type) => !copies.has(type.name)) && !reloads)
    problems.push('scenario.json needs a scenario that saves something by touch, reloads, and expects to see it.');
  return { scenarios, replaced, problems };
}

const webAddresses = (manifest: Manifest) =>
  manifest.access.flatMap((a) => (a.capability === 'web' ? a.addresses : []));
const blockSetting = (scenario: Scenario, name: string) =>
  (scenario as unknown as Record<string, string | undefined>)[name];

export function settingProblems(scenario: Scenario, manifest: Manifest): string[] {
  const wrong = (text: string) => `scenario.json, "${scenario.name}": ${text}`;
  const asked = manifest.access.filter(isOutside),
    blocks = asked.flatMap((a) => (a.capability === 'block' ? [a.name] : []));
  const addresses = webAddresses(manifest);
  const problems = CATALOG.filter((b) => blockSetting(scenario, b.name) && !blocks.includes(b.name)).map((b) =>
    wrong(`"${b.name}" is set, but app.json does not ask for it.`),
  );
  if (scenario.access && !asked.length)
    problems.push(wrong(`"access" is set, but app.json asks for ${NOTHING_OUTSIDE}.`));
  for (const url of Object.keys(scenario.web ?? {}))
    if (!addresses.some((a) => url.startsWith(a))) problems.push(wrong(`${url} is not below an address in app.json.`));
  for (const step of scenario.steps) {
    if (step.do === 'answerAccess' && scenario.access !== 'ask')
      problems.push(wrong('answerAccess needs "access": "ask" beside "data".'));
    if (
      step.do === 'moveTo' &&
      !CATALOG.some((b) => blocks.includes(b.name) && b.operations.some((o) => o.result.properties?.latitude))
    )
      problems.push(wrong('moveTo needs a block that tells the position.'));
  }
  return problems;
}

/** What a scenario says about the person and the services, for the gateway. */
export function conditionsOf(scenario: Scenario, manifest: Manifest): Conditions {
  const names = manifest.access.filter(isOutside).map((a) => (a.capability === 'web' ? 'web' : a.name));
  const set = (name: string) => (name === 'web' ? undefined : blockSetting(scenario, name));
  const state = scenario.access === REFUSED ? 'off' : scenario.access === 'ask' ? undefined : 'allowed';
  return {
    grants: Object.fromEntries(
      names.flatMap((name) =>
        set(name) === REFUSED ? [[name, 'off' as const]] : state ? [[name, state] as const] : [],
      ),
    ),
    standIns: Object.fromEntries(
      names.flatMap((name) => (set(name) && set(name) !== REFUSED ? [[name, set(name)!]] : [])),
    ),
    ...(scenario.notifications ? { notifications: scenario.notifications } : {}),
    ...(scenario.web ? { web: scenario.web as Record<string, { data: Json } | { refusal: string }> } : {}),
  };
}

const WAIT = 3000;
const TYPED = 'input:not([type=checkbox], [type=radio], [type=button], [type=submit]), textarea, [contenteditable]';

/** What a person would read there now, so that nobody has to guess. */
async function onScreen(page: AppPage['page']): Promise<string> {
  const text = (
    await page
      .locator('body')
      .innerText({ timeout: 1000 })
      .catch(() => '')
  )
    .replace(/\s+/g, ' ')
    .trim();
  return text
    ? `The screen shows: ${text.length > 400 ? `${text.slice(0, 400)}…` : text}`
    : 'The screen shows no text.';
}

/** Does one step and returns what went wrong, if anything. `callTool` is the caller's job. */
export async function takeStep(app: AppPage, step: Exclude<Step, { do: 'callTool' }>): Promise<string | undefined> {
  const { page } = app;
  const pick = async (
    exact: ReturnType<typeof page.locator>,
    loose: ReturnType<typeof page.locator>,
    what: string,
    nth?: number,
  ) => {
    await loose
      .first()
      .waitFor({ state: 'visible', timeout: WAIT })
      .catch(() => {});
    const found = (await exact.count()) ? exact : loose;
    const count = await found.count();
    if (count === 0) throw new Error(`There is no ${what}. ${await onScreen(page)}`);
    if (count > 1 && nth === undefined) {
      const names = await found
        .evaluateAll((all) =>
          all
            .slice(0, 5)
            .map(
              (e) =>
                `${e.tagName.toLowerCase()} "${(e.getAttribute('aria-label') ?? (e as HTMLInputElement).labels?.[0]?.textContent ?? e.textContent ?? '').trim().slice(0, 60)}"`,
            ),
        )
        .catch(() => []);
      throw new Error(`${count} things match ${what}: ${names.join(', ')}. Use a more exact name, or "index".`);
    }
    if (nth !== undefined && nth > count) throw new Error(`Only ${count} things match ${what}.`);
    return found.nth((nth ?? 1) - 1);
  };
  // A label is often part of the name of a button or of another kind of field too, and those can't be meant.
  const byLabel = (label: string, kind: string, nth?: number) => {
    const fields = page.locator(kind);
    return pick(
      page.getByLabel(label, { exact: true }).and(fields),
      page.getByLabel(label).and(fields),
      `field labelled "${label}"`,
      nth,
    );
  };
  try {
    switch (step.do) {
      case 'tap': {
        const target = await pick(
          page.getByRole(step.role, { name: step.name, exact: true }),
          page.getByRole(step.role, { name: step.name }),
          `${step.role} named "${step.name}"`,
          step.index,
        );
        // A choice is often drawn by its label, and the real one under it takes no taps. A finger lands on the label too.
        const drawn = await target.evaluate(
          (e) =>
            e instanceof HTMLInputElement &&
            !e.disabled &&
            !!e.labels?.length &&
            [getComputedStyle(e)].some((s) => s.pointerEvents === 'none' || s.opacity === '0'),
        );
        const under = drawn
          ? target
              .locator('xpath=ancestor::label[1]')
              .or(page.locator(`label[for=${JSON.stringify((await target.getAttribute('id')) ?? '')}]`))
              .first()
          : target;
        await under.tap({ timeout: WAIT }).catch(() => {
          throw new Error("It can't be tapped. Something may cover it, or it is turned off.");
        });
        break;
      }
      case 'type':
        await (await byLabel(step.label, TYPED, step.index)).fill(step.text, { timeout: WAIT });
        break;
      case 'choose':
        await (await byLabel(step.label, 'select', step.index)).selectOption({ label: step.option }, { timeout: WAIT });
        break;
      case 'expectText':
        await page
          .getByText(step.text)
          .filter({ visible: true })
          .first()
          .waitFor({ timeout: WAIT })
          .catch(async () => {
            throw new Error(`"${step.text}" is not on the screen. ${await onScreen(page)}`);
          });
        return undefined;
      case 'expectNoText':
        await app.settle();
        if (await page.getByText(step.text).filter({ visible: true }).count())
          throw new Error(`"${step.text}" is still on the screen.`);
        return undefined;
      case 'expectCount': {
        const found = page.getByRole(step.role, step.name ? { name: step.name } : {});
        const until = Date.now() + WAIT;
        while ((await found.count()) !== step.count && Date.now() < until) await page.waitForTimeout(50);
        const count = await found.count();
        if (count !== step.count)
          throw new Error(
            `Expected ${step.count} of ${step.role}${step.name ? ` "${step.name}"` : ''} but found ${count}.`,
          );
        return undefined;
      }
      case 'reload':
        await app.settle();
        await app.load();
        return undefined;
      case 'answerAccess': {
        const { outside } = app.session.gateway;
        const until = Date.now() + WAIT;
        while (!outside.question && Date.now() < until) await page.waitForTimeout(50);
        if (!outside.question)
          throw new Error(
            `The app asks for nothing here. The question comes with the first call of a block${OWN_ADDRESSES ? ' or an address' : ''}.`,
          );
        const { ticks } = outside.question;
        const unknown = step.operations?.find((o) => !ticks.some((t) => t.operation === o));
        if (unknown)
          throw new Error(
            `The question has no "${unknown}" to tick.${ticks.length ? ` It has ${ticks.map((t) => t.operation).join(', ')}.` : ''}`,
          );
        outside.person(step.answer, step.operations);
        break;
      }
      case 'expectNotification': {
        const { outside } = app.session.gateway;
        const fits = () =>
          outside.notifications.some(
            (n) =>
              n.text.includes(step.text) &&
              (!step.at || n.nextAt.endsWith(step.at)) &&
              (!step.repeat || n.repeat === step.repeat),
          );
        const until = Date.now() + WAIT;
        while (!fits() && Date.now() < until) await page.waitForTimeout(50);
        if (!fits())
          throw new Error(
            `No such notification is set. ${outside.notifications.length ? `There is ${outside.notifications.map((n) => `"${n.text}" at ${n.nextAt}, repeat ${n.repeat}`).join('; ')}.` : 'There is none.'}`,
          );
        return undefined;
      }
      case 'moveTo':
        app.session.gateway.outside.moveTo({ latitude: step.latitude, longitude: step.longitude });
        break;
      case 'back': {
        const wrong = await pressBack(app);
        if (wrong) throw new Error(wrong);
        return undefined;
      }
    }
    await app.settle();
    return undefined;
  } catch (error) {
    return firstLine(error, 700);
  }
}

/** How many inner screens the app has told the phone about, with the kit's useBack. */
export const innerScreens = (app: AppPage) =>
  app.page.evaluate(() => Number(document.documentElement.dataset.inner ?? 0)).catch(() => 0);

/** The phone's Back button. Without an open inner screen it would close the app, which no scenario can mean. */
export async function pressBack(app: AppPage): Promise<string | undefined> {
  const { page } = app;
  // A screen that has just opened is told to the phone a moment later, and up to a second later right after a Back.
  const until = Date.now() + WAIT;
  while ((await innerScreens(app)) === 0 && Date.now() < until) await page.waitForTimeout(50);
  const before = await innerScreens(app);
  if (before === 0)
    return 'Back would close the app here, because the phone knows of no inner screen. Open every screen, sheet or dialog that covers the first screen with useBack from src/kit/back.';
  await page.evaluate(() => history.back());
  while ((await innerScreens(app)) >= before && Date.now() < until) await page.waitForTimeout(50);
  await app.settle();
  return undefined;
}

export const showStep = (step: Step) =>
  step.do === 'callTool'
    ? `callTool ${step.tool} ${JSON.stringify(step.input as JsonObject)}`
    : `${step.do} ${Object.entries(step)
        .filter(([k]) => k !== 'do')
        .map(([, v]) => JSON.stringify(v))
        .join(' ')}`.trim();
