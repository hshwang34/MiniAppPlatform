import { firstLine, type AppPage, type Look } from '../browser/browser.ts';
import { takeStep, type Step } from '../browser/scenario.ts';
import type { FakeGateway, Refusal, ToolOutcome } from '../gateway/fake.ts';
import type { JsonObject, Tool } from '../app/manifest.ts';
import { toolInput } from '../app/samples.ts';
import { PLACES } from './places.ts';
import type { Saved, Trial } from './trial.ts';

const isReader = (tool: Tool) => tool.annotations.readOnlyHint;

export async function toolProblems(trial: Trial) {
  const problems: string[] = [];
  for (const tool of trial.manifest.tools) {
    const results = await Promise.all([
      tryTool(trial, trial.gateway(trial.examples, PLACES[0]!), tool, false, PLACES[0]!),
      tryTool(trial, trial.gateway({}, PLACES[1]!), tool, true, PLACES[1]!),
    ]);
    problems.push(...results.flat());
  }
  const fixed = await Promise.all(trial.manifest.tools.filter(isReader).map((tool) => fixedAnswer(trial, tool)));
  return [...problems, ...fixed.flat()];
}

/**
 * A tool that reads is asked the same thing with the examples saved, with nothing saved and with other items. An
 * answer that speaks of the saved items in numbers and is the same all three times was not read from what is saved.
 * An answer without a number, or about nothing that is saved, may well be the same: a tip, or today's date.
 */
async function fixedAnswer(trial: Trial, tool: Tool): Promise<string[]> {
  if (!trial.manifest.dataTypes.length) return [];
  const gateways = [trial.examples, {}, trial.addedByAssistant()].map((saved) => trial.gateway(saved, PLACES[0]!));
  const inputs = gateways.map((gateway) => toolInput(tool.inputSchema, gateway.all(), true));
  if (new Set(inputs.map((input) => JSON.stringify(input))).size > 1) return [];
  const answers = await Promise.all(
    gateways.map((gateway, i) =>
      callTool(trial, gateway, tool, inputs[i]!, PLACES[0]!).then(
        (r) => r.outcome?.text.trim(),
        () => undefined,
      ),
    ),
  );
  const [text] = answers;
  if (!text || answers.some((answer) => answer !== text) || !/\p{N}/u.test(text)) return [];
  const words = (value: string) => value.toLowerCase().match(/[\p{L}\p{N}]{3,}/gu) ?? [];
  const saved = new Set(
    trial.manifest.dataTypes
      .flatMap((type) => [
        type.name,
        type.title,
        ...(type.alsoCalled ?? []),
        ...Object.values(type.schema.properties ?? {}).flatMap((field) => [
          field.title ?? '',
          ...(field.enum ?? []).map(String),
        ]),
        ...(trial.examples[type.name] ?? []).flatMap((item) =>
          Object.values(item).filter((value): value is string => typeof value === 'string'),
        ),
      ])
      .flatMap(words),
  );
  if (!words(text).some((word) => saved.has(word))) return [];
  return [
    `${tool.name} answers ${JSON.stringify(text.slice(0, 200))} whatever is saved: with the examples, with nothing saved and with other items. Read what is saved in the tool, and answer from that.`,
  ];
}

export async function readWithAll(trial: Trial, saved: Saved) {
  const found: string[] = [];
  for (const tool of trial.manifest.tools.filter(isReader)) {
    found.push(
      ...(await tryTool(trial, trial.gateway(saved, PLACES[0]!), tool, false, PLACES[0]!)).map(
        (p) => `With items from earlier versions: ${p}`,
      ),
    );
  }
  return found;
}

async function tryTool(
  trial: Trial,
  gateway: FakeGateway,
  tool: Tool,
  onlyRequired: boolean,
  look: Look,
): Promise<string[]> {
  const saved = gateway.all();
  const input = toolInput(tool.inputSchema, saved, onlyRequired);
  const { problems, refusal } = await callTool(trial, gateway, tool, input, look);
  // Saying "not found" is a fair answer. Crashing, hanging or writing without permission is not.
  if (refusal && refusal.reason !== 'TOOL_FAILED') problems.push(refusal.message);
  return problems.map((p) => `${tool.name} with ${JSON.stringify(input).slice(0, 200)}: ${p}`);
}

async function callTool(trial: Trial, gateway: FakeGateway, tool: Tool, input: JsonObject, look: Look) {
  const session = gateway.openTool(tool, input);
  const answer = session.outcome().then(
    (outcome) => ({ outcome }),
    (refusal: Refusal) => ({ refusal }),
  );
  const page = await trial.browser.open(trial.web, session, look);
  let result: { outcome?: ToolOutcome; refusal?: Refusal };
  let problems: string[];
  try {
    result = await answer;
    problems = [...page.problems];
  } finally {
    await page.close();
  }
  if (session.refusals.some((r) => r.reason === 'TOOL_READ_ONLY'))
    problems.push('It says it only reads, but it tried to save something.');
  for (const r of session.refusals)
    if (r.reason === 'INVALID_INPUT') problems.push(`It sent something the platform refused: ${r.message}`);
  if (result.outcome && !result.outcome.text.trim()) problems.push('It answered without any text.');
  const copy = result.outcome?.changes.find((change) => change.kind !== 'delete' && trial.copies.has(change.type));
  if (copy)
    problems.push(
      `Data type ${copy.type} is marked as a copy, but this tool saves it. Only the screen can ask a service, so what a tool saves is something of the app's own.`,
    );
  // What a tool says about itself is what the person is asked to trust, so its effect is held to it.
  const removed =
    tool.annotations.destructiveHint === false
      ? result.outcome?.changes.find((change) => change.kind === 'delete')
      : undefined;
  if (removed)
    problems.push(
      `It says that it takes nothing away ("destructiveHint": false), but it removed a saved ${trial.manifest.dataTypes.find((t) => t.name === removed.type)?.title ?? removed.type}.`,
    );
  return { ...result, problems };
}

async function toolStep(
  trial: Trial,
  gateway: FakeGateway,
  page: AppPage,
  step: Extract<Step, { do: 'callTool' }>,
  look: Look,
): Promise<string | undefined> {
  const tool = trial.manifest.tools.find((t) => t.name === step.tool);
  if (!tool) return `The tool ${step.tool} is gone.`;
  const input = Object.fromEntries(
    Object.entries(step.input as JsonObject).map(([k, v]) => [k, v === '$newest' ? (gateway.all()[0]?.id ?? '') : v]),
  );
  let result;
  try {
    result = await callTool(trial, gateway, tool, input, look);
  } catch (error) {
    return firstLine(error);
  }
  const { outcome, refusal, problems } = result;
  if (problems.length) return problems.join(' ');
  if (!outcome) return refusal!.message;
  if (step.expectText && !outcome.text.includes(step.expectText))
    return `The answer was ${JSON.stringify(outcome.text.slice(0, 300))}.`;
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

/** Does one step of a scenario, on the screen or with a tool. Hands back what went wrong, if anything. */
export async function doStep(
  trial: Trial,
  gateway: FakeGateway,
  app: AppPage,
  step: Step,
  look: Look,
): Promise<string | undefined> {
  return step.do === 'callTool' ? toolStep(trial, gateway, app, step, look) : takeStep(app, step);
}
