import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { tracePage } from './page.ts';
import { TRACES, type AnswerStep, type CheckStep, type RequestStep, type Step, type ToolStep } from './trace.ts';

/** A trace in a few numbers, so that two runs can be compared. */
export interface Summary {
  requests: number;
  /** Requests that got no whole answer. */
  failedRequests: number;
  tools: { name: string; times: number; failed: number }[];
  /** Failed checks of the builder's own. */
  sentBack: number;
  /** The requests by what they were for, then the checks, the other tools and the rest. They add up to the whole. */
  phases: { name: string; seconds: number; usd: number }[];
}

export const CHECKING = 'checks',
  TOOLS = 'other tools',
  REST = 'the rest';

/** Every step that can be read. The last line is only half there when the program ended while it was written. */
export function readSteps(text: string): { steps: Step[]; unread: number } {
  const lines = text.split('\n').filter((l) => l.trim());
  const steps = lines.flatMap((line) => {
    try {
      return [JSON.parse(line) as Step];
    } catch {
      return [];
    }
  });
  return { steps, unread: lines.length - steps.length };
}

const isA =
  <T extends Step>(type: T['type']) =>
  (s: Step): s is T =>
    s.type === type;
/** Each start begins a try: an app that was stopped is made again from nothing, and a judge can come later. */
export function tries(steps: Step[]): Step[][] {
  const all: Step[][] = [];
  for (const step of steps) step.type === 'start' || !all.length ? all.push([step]) : all.at(-1)!.push(step);
  return all;
}

export function summarize(steps: Step[]): Summary {
  const parts = tries(steps),
    first = steps.find((s) => s.type === 'start');
  // Only the last try made the app that counts. A person's trace belongs together.
  const counted = first?.kind === 'benchmark' ? parts.slice(-1) : parts,
    all = counted.flat();
  const requests = new Map(all.filter(isA<RequestStep>('request')).map((r) => [r.n, r]));
  const answers = all.filter(isA<AnswerStep>('answer')),
    tools = all.filter(isA<ToolStep>('tool')),
    checks = all.filter(isA<CheckStep>('check'));
  const phases = new Map<string, { seconds: number; usd: number }>();
  for (const { to, seconds, usd } of answers) {
    const name = requests.get(to)?.purpose ?? 'unknown',
      now = phases.get(name) ?? { seconds: 0, usd: 0 };
    phases.set(name, { seconds: now.seconds + seconds, usd: now.usd + usd });
  }
  const sum = (list: { seconds: number }[]) => list.reduce((s, x) => s + x.seconds, 0);
  const whole = counted.reduce((s, part) => s + (Date.parse(part.at(-1)!.at) - Date.parse(part[0]!.at)) / 1000, 0);
  const checking = sum(checks),
    other = Math.max(0, sum(tools) - sum(checks.filter((c) => !c.final))); // The agent's own checks run inside a tool.
  const rest = Math.max(0, whole - sum(answers) - checking - other);
  const byName = new Map<string, { times: number; failed: number }>();
  for (const { tool, failed } of tools) {
    const now = byName.get(tool) ?? { times: 0, failed: 0 };
    byName.set(tool, { times: now.times + 1, failed: now.failed + Number(failed) });
  }
  return {
    // One that the limit turned away was never sent, and holds no tokens.
    requests: answers.filter(({ tokens: t }) => t.input + t.cached + t.stored + t.output > 0).length,
    failedRequests: answers.filter((a) => a.stop === 'error' || a.stop === 'aborted').length,
    tools: [...byName].map(([name, n]) => ({ name, ...n })).sort((a, b) => b.times - a.times),
    sentBack: checks.filter((c) => !c.passed).length,
    phases: [
      ...[...phases].map(([name, p]) => ({ name, ...p })),
      ...[
        [CHECKING, checking],
        [TOOLS, other],
        [REST, rest],
      ].map(([name, seconds]) => ({ name: name as string, seconds: seconds as number, usd: 0 })),
    ],
  };
}

export const calls = ({ tools }: Summary) => tools.reduce((s, t) => s + t.times, 0);
export const failedCalls = ({ tools }: Summary) => tools.reduce((s, t) => s + t.failed, 0);
/** What part of all the money, or of all the time, each phase took. */
export function shares({ phases }: Summary, of: 'usd' | 'seconds'): { name: string; share: number }[] {
  const all = phases.reduce((s, p) => s + p[of], 0);
  return all ? phases.map((p) => ({ name: p.name, share: p[of] / all })) : [];
}

/** The summary in plain lines, for the reports. */
export function sayTrace(summary: Summary): string[] {
  const parts = (of: 'usd' | 'seconds') =>
    shares(summary, of)
      .filter((s) => s.share >= 0.005)
      .map((s) => `${s.name} ${Math.round(s.share * 100)}%`)
      .join(', ');
  const { requests, failedRequests, tools } = summary,
    money = parts('usd'),
    time = parts('seconds');
  return [
    `${requests} requests${failedRequests ? `, ${failedRequests} without a whole answer` : ''}. ${calls(summary)} tool calls${tools.length ? `: ${tools.map((t) => `${t.name} ${t.times}${t.failed ? ` (${t.failed} failed)` : ''}`).join(', ')}` : ''}.`,
    ...(time ? [`Time: ${time}.`] : []),
    ...(money ? [`Money: ${money}.`] : []),
  ];
}

/** Writes the page of one trace. Without a trace, or when it can't be read, there is no page and no summary. */
export async function finishTrace(run: string, name: string): Promise<Summary | undefined> {
  try {
    const folder = join(run, TRACES),
      { steps, unread } = readSteps(await readFile(join(folder, `${name}.jsonl`), 'utf8'));
    if (!steps.length) return undefined;
    const summary = summarize(steps);
    const page = await tracePage(name, tries(steps), sayTrace(summary), unread, (file) =>
      readFile(join(folder, file)).catch(() => undefined),
    );
    await writeFile(join(folder, `${name}.html`), page, { mode: 0o600 });
    return summary;
  } catch {
    return undefined;
  }
}

/** Writes all pages of a run again, also for work that was stopped, and returns the names that have one. */
export async function finishTraces(run: string): Promise<Set<string>> {
  const names = (await readdir(join(run, TRACES)).catch(() => []))
    .filter((f) => f.endsWith('.jsonl'))
    .map((f) => f.slice(0, -'.jsonl'.length));
  const made = new Set<string>();
  for (const name of names) if (await finishTrace(run, name)) made.add(name);
  return made;
}
