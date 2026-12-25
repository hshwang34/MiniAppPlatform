import { z } from 'zod';
import type { AppPage } from './browser.ts';
import { firstLine } from './browser.ts';
import type { JsonObject, Manifest } from '../manifest.ts';

const text = z.string().min(1).max(200);
const index = z.number().int().min(1).optional().describe('Which one, counting from 1, when several match.');
const step = z.discriminatedUnion('do', [
  z.strictObject({ do: z.literal('tap'), role: z.enum(['button', 'link', 'checkbox', 'radio', 'tab', 'switch', 'gridcell', 'option', 'menuitem']), name: text, index }),
  z.strictObject({ do: z.literal('type'), label: text, text: z.string().max(2000), index }),
  z.strictObject({ do: z.literal('choose'), label: text, option: text, index }),
  z.strictObject({ do: z.literal('expectText'), text }),
  z.strictObject({ do: z.literal('expectNoText'), text }),
  z.strictObject({ do: z.literal('expectCount'), role: z.enum(['button', 'gridcell', 'listitem', 'row', 'checkbox', 'radio']), name: text.optional(), count: z.number().int().min(0).max(1000) }),
  z.strictObject({ do: z.literal('reload') }),
  z.strictObject({ do: z.literal('back') }),
  z.strictObject({
    do: z.literal('callTool'), tool: text, input: z.record(z.string(), z.unknown()),
    expectText: text.optional(), expectChanges: z.number().int().min(0).max(20).optional(),
  }),
]);
const shape = z.strictObject({
  scenarios: z.array(z.strictObject({
    name: text, data: z.enum(['empty', 'examples', 'many']), steps: z.array(step).min(1).max(40),
  })).min(1).max(10),
  /** For a change to an app: scenarios of the version before that the change does away with, each with the reason. */
  replaced: z.array(z.strictObject({ scenario: text, because: z.string().min(10).max(300) })).max(5).optional(),
});
export type Replaced = NonNullable<z.infer<typeof shape>['replaced']>;
export type Scenario = z.infer<typeof shape>['scenarios'][number];
export type Step = z.infer<typeof step>;

/** Scenarios are data, never code, so the agent cannot run anything outside the page. */
export function readScenarios(source: string, manifest: Manifest): { scenarios: Scenario[]; replaced: Replaced; problems: string[] } {
  let raw: unknown;
  try {
    raw = JSON.parse(source);
  } catch (error) {
    return { scenarios: [], replaced: [], problems: [`scenario.json is not valid JSON: ${(error as Error).message}`] };
  }
  const read = shape.safeParse(raw);
  if (!read.success) return { scenarios: [], replaced: [], problems: [`scenario.json: ${z.prettifyError(read.error)}`] };
  const { scenarios, replaced = [] } = read.data;
  const steps = scenarios.flatMap((s) => s.steps);
  const problems: string[] = [];
  if (new Set(replaced.map((r) => r.scenario)).size !== replaced.length) problems.push('scenario.json names a scenario twice under "replaced".');
  for (const step of steps) {
    if (step.do === 'callTool' && !manifest.tools.some((t) => t.name === step.tool)) problems.push(`scenario.json calls ${step.tool}, which is not in app.json.`);
  }
  for (const tool of manifest.tools.filter((t) => !t.annotations.readOnlyHint)) {
    if (!steps.some((s) => s.do === 'callTool' && s.tool === tool.name && s.expectChanges !== 0)) {
      problems.push(`scenario.json needs a callTool step where ${tool.name} proposes a change.`);
    }
  }
  const reloads = scenarios.some((s) => {
    const at = s.steps.findIndex((step) => step.do === 'reload');
    return at > 0 && s.steps.slice(at).some((step) => step.do === 'expectText' || step.do === 'expectCount');
  });
  if (manifest.dataTypes.length && !reloads) problems.push('scenario.json needs a scenario that saves something by touch, reloads, and expects to see it.');
  return { scenarios, replaced, problems };
}

const WAIT = 3000;

/** Does one step and returns what went wrong, if anything. `callTool` is the caller's job. */
export async function takeStep(app: AppPage, step: Exclude<Step, { do: 'callTool' }>): Promise<string | undefined> {
  const { page } = app;
  const pick = async (exact: ReturnType<typeof page.locator>, loose: ReturnType<typeof page.locator>, what: string, nth?: number) => {
    await loose.first().waitFor({ state: 'visible', timeout: WAIT }).catch(() => {});
    const found = (await exact.count()) ? exact : loose;
    const count = await found.count();
    if (count === 0) throw new Error(`There is no ${what}.`);
    if (count > 1 && nth === undefined) throw new Error(`${count} things match ${what}. Use a more exact name, or "index".`);
    if (nth !== undefined && nth > count) throw new Error(`Only ${count} things match ${what}.`);
    return found.nth((nth ?? 1) - 1);
  };
  const byLabel = (label: string, nth?: number) => pick(page.getByLabel(label, { exact: true }), page.getByLabel(label), `field labelled "${label}"`, nth);
  try {
    switch (step.do) {
      case 'tap': {
        const target = await pick(page.getByRole(step.role, { name: step.name, exact: true }), page.getByRole(step.role, { name: step.name }), `${step.role} named "${step.name}"`, step.index);
        await target.tap({ timeout: WAIT }).catch(() => { throw new Error('It can\'t be tapped. Something may cover it, or it is turned off.'); });
        break;
      }
      case 'type': await (await byLabel(step.label, step.index)).fill(step.text, { timeout: WAIT }); break;
      case 'choose': await (await byLabel(step.label, step.index)).selectOption({ label: step.option }, { timeout: WAIT }); break;
      case 'expectText':
        await page.getByText(step.text).filter({ visible: true }).first().waitFor({ timeout: WAIT })
          .catch(() => { throw new Error(`"${step.text}" is not on the screen.`); });
        return undefined;
      case 'expectNoText':
        await app.settle();
        if (await page.getByText(step.text).filter({ visible: true }).count()) throw new Error(`"${step.text}" is still on the screen.`);
        return undefined;
      case 'expectCount': {
        const found = page.getByRole(step.role, step.name ? { name: step.name } : {});
        const until = Date.now() + WAIT;
        while (await found.count() !== step.count && Date.now() < until) await page.waitForTimeout(50);
        const count = await found.count();
        if (count !== step.count) throw new Error(`Expected ${step.count} of ${step.role}${step.name ? ` "${step.name}"` : ''} but found ${count}.`);
        return undefined;
      }
      case 'reload': await app.settle(); await app.load(); return undefined;
      case 'back': {
        const wrong = await pressBack(app);
        if (wrong) throw new Error(wrong);
        return undefined;
      }
    }
    await app.settle();
    return undefined;
  } catch (error) {
    return firstLine(error);
  }
}

/** How many inner screens the app has told the phone about, with the kit's useBack. */
export const innerScreens = (app: AppPage) => app.page.evaluate(() => Number(document.documentElement.dataset.inner ?? 0)).catch(() => 0);

/** The phone's Back button. Without an open inner screen it would close the app, which no scenario can mean. */
export async function pressBack(app: AppPage): Promise<string | undefined> {
  const { page } = app;
  // A screen that has just opened is told to the phone a moment later, and up to a second later right after a Back.
  const until = Date.now() + WAIT;
  while (await innerScreens(app) === 0 && Date.now() < until) await page.waitForTimeout(50);
  const before = await innerScreens(app);
  if (before === 0) return 'Back would close the app here, because the phone knows of no inner screen. Open every screen, sheet or dialog that covers the first screen with useBack from src/kit/back.';
  await page.evaluate(() => history.back());
  while (await innerScreens(app) >= before && Date.now() < until) await page.waitForTimeout(50);
  await app.settle();
  return undefined;
}

export const showStep = (step: Step) => (step.do === 'callTool' ? `callTool ${step.tool} ${JSON.stringify(step.input as JsonObject)}` : `${step.do} ${Object.entries(step).filter(([k]) => k !== 'do').map(([, v]) => JSON.stringify(v)).join(' ')}`.trim());
