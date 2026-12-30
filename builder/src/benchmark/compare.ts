import { failedCalls, shares } from '../trace/read.ts';
import type { Result, Run } from './bench.ts';

/** A number for each app. Several rounds of one brief become their average, so that every brief counts once. */
export interface Measure {
  name: string;
  better: 'higher' | 'lower' | 'neither';
  show: (n: number) => string;
  of: (r: Result) => number | undefined;
}

const share = (n: number) => `${Math.round(n * 100)}%`;
const verdicts = (r: Result, verdict: string) =>
  r.grades!.filter((g) => g.verdict === verdict).length / r.grades!.length;
const sum = (list: number[]) => list.reduce((a, b) => a + b, 0);
/** An app that was not finished passes nothing. One that is not graded yet is left out. */
const graded = (r: Result, value: () => number, unfinished: number | undefined) =>
  r.outcome !== 'ready' ? unfinished : r.grades?.length ? value() : undefined;

export const MEASURES: Measure[] = [
  { name: 'Finished', better: 'higher', show: share, of: (r) => Number(r.outcome === 'ready') },
  { name: 'Checks passed', better: 'higher', show: share, of: (r) => graded(r, () => verdicts(r, 'passed'), 0) },
  { name: 'Checks failed', better: 'lower', show: share, of: (r) => graded(r, () => verdicts(r, 'failed'), undefined) },
  {
    name: 'Could not tell',
    better: 'neither',
    show: share,
    of: (r) => graded(r, () => verdicts(r, 'unclear'), undefined),
  },
  { name: 'Cost', better: 'lower', show: (n) => `$${n.toFixed(2)}`, of: (r) => r.usd },
  { name: 'Time', better: 'lower', show: (n) => `${(n / 60).toFixed(1)} min`, of: (r) => r.seconds },
  {
    name: 'Time waiting for the AI',
    better: 'lower',
    show: (n) => `${(n / 60).toFixed(1)} min`,
    of: (r) => sum(r.calls.map((c) => c.seconds)),
  },
  { name: 'Requests to the AI', better: 'lower', show: (n) => n.toFixed(1), of: (r) => r.calls.length },
  {
    name: 'Tokens read',
    better: 'lower',
    show: thousands,
    of: (r) => sum(r.calls.map((c) => c.input + c.cached + c.stored)),
  },
  { name: 'Tokens written', better: 'lower', show: thousands, of: (r) => sum(r.calls.map((c) => c.output)) },
  { name: 'Sent back for a repair', better: 'lower', show: (n) => n.toFixed(1), of: (r) => r.sentBack.length },
  {
    name: 'Tool calls that failed',
    better: 'lower',
    show: (n) => n.toFixed(1),
    of: (r) => r.trace && failedCalls(r.trace),
  },
  {
    name: 'Part of the cost for repairs',
    better: 'lower',
    show: share,
    of: (r) => r.trace && (shares(r.trace, 'usd').find((s) => s.name === 'repair')?.share ?? 0),
  },
  // Apart from the checks above, so that a good app with a weak listing is no broken app.
  { name: 'Listing made', better: 'higher', show: share, of: (r) => r.listing && Number(r.listing.made) },
  {
    name: 'Listing checks passed',
    better: 'higher',
    show: share,
    of: (r) =>
      r.listing?.made
        ? r.listing.grades.filter((g) => g.verdict === 'passed').length / r.listing.grades.length
        : undefined,
  },
];
function thousands(n: number) {
  return n >= 1000 ? `${(n / 1000).toFixed(1)}k` : String(Math.round(n));
}

const mean = (list: number[]) => sum(list) / list.length;

/** The value of each brief, and how far apart the rounds of one brief are. */
export function byBrief({ results }: Run, { of }: Measure): Map<string, number> {
  const all = new Map<string, number[]>();
  for (const r of results) {
    const value = of(r);
    if (value !== undefined) all.set(r.brief, [...(all.get(r.brief) ?? []), value]);
  }
  return new Map([...all].map(([brief, values]) => [brief, mean(values)]));
}

export interface Spread {
  mean: number;
  low: number;
  high: number;
  of: number /** The usual distance between two builds of the same brief. */;
  again?: number;
}
export function spread(run: Run, measure: Measure): Spread | undefined {
  const values = [...byBrief(run, measure).values()];
  if (!values.length) return undefined;
  const pairs: number[] = [];
  for (const brief of new Set(run.results.map((r) => r.brief))) {
    const rounds = run.results
      .filter((r) => r.brief === brief)
      .map(measure.of)
      .filter((v) => v !== undefined);
    rounds.forEach((a, i) => rounds.slice(i + 1).forEach((b) => pairs.push(Math.abs(a - b))));
  }
  return {
    mean: mean(values),
    low: Math.min(...values),
    high: Math.max(...values),
    of: values.length,
    ...(pairs.length ? { again: mean(pairs) } : {}),
  };
}

/** With fewer, even a difference that is the same way round for every brief can be chance. */
export const LEAST = 6;
const CHANCE = 0.05;

export interface Difference {
  briefs: number;
  before: number;
  now: number;
  /** How often a difference at least this large comes from chance alone. */
  chance: number;
  /** `nothing` holds a difference that is too small to mean anything. */
  verdict: 'better' | 'worse' | 'different' | 'nothing' | 'same' | 'too few';
  /** About the smallest average difference that this many apps, as uneven as they were, could show. */
  visible?: number;
}

/**
 * Compares two runs brief by brief. If the change did nothing, each brief's difference could as well have gone the other
 * way. So every way round is tried, and the share that gives as large a difference is the chance. It assumes nothing about
 * how costs or checks are spread, and is exact.
 */
export function compare(before: Run, now: Run, measure: Measure): Difference | undefined {
  const [a, b] = [byBrief(before, measure), byBrief(now, measure)];
  const shared = [...b.keys()].filter((id) => a.has(id));
  if (!shared.length) return undefined;
  const differences = shared.map((id) => b.get(id)! - a.get(id)!),
    n = differences.length,
    seen = Math.abs(sum(differences));
  let asLarge = 0;
  for (let way = 0; way < 2 ** n; way++)
    if (Math.abs(sum(differences.map((d, i) => (way & (1 << i) ? -d : d)))) >= seen - 1e-9) asLarge++;
  const chance = asLarge / 2 ** n,
    average = mean(differences);
  const off = n > 1 ? Math.sqrt(sum(differences.map((d) => (d - average) ** 2)) / (n - 1)) : 0;
  const verdict = differences.every((d) => Math.abs(d) < 1e-9)
    ? 'same'
    : n < LEAST
      ? 'too few'
      : chance >= CHANCE
        ? 'nothing'
        : measure.better === 'neither'
          ? 'different'
          : average > 0 === (measure.better === 'higher')
            ? 'better'
            : 'worse';
  return {
    briefs: n,
    before: mean(shared.map((id) => a.get(id)!)),
    now: mean(shared.map((id) => b.get(id)!)),
    chance,
    verdict,
    ...(n >= LEAST ? { visible: (2.2 * off) / Math.sqrt(n) } : {}),
  };
}

export function sayDifference(d: Difference): string {
  switch (d.verdict) {
    case 'same':
      return 'The same';
    case 'too few':
      return `Only ${d.briefs} ${d.briefs === 1 ? 'app' : 'apps'} in both runs. At least ${LEAST} are needed to say anything.`;
    case 'nothing':
      return `Too small to mean anything. Chance alone gives this ${Math.round(d.chance * 100)} times in 100.`;
    default:
      return `${{ better: 'Better', worse: 'Worse', different: 'Different' }[d.verdict]}. Chance alone gives this ${d.chance < 0.01 ? 'less than once' : `${Math.round(d.chance * 100)} times`} in 100.`;
  }
}

/** Reasons why two runs should not be compared, or only with care. */
export function doubts(before: Run, now: Run): string[] {
  const handed = (run: Run) => new Map(run.results.map((r) => [r.brief, r.handed]));
  const [a, b] = [handed(before), handed(now)],
    other = [...b].filter(([id, hash]) => a.has(id) && a.get(id) !== hash).map(([id]) => id);
  const missing = [...new Set([...before.briefs, ...now.briefs])].filter((id) => !a.has(id) || !b.has(id));
  const failed = [before, now].flatMap((run) =>
    run.results.filter((r) => r.outcome === 'agent-failed').map((r) => `${r.brief} in "${run.label}"`),
  );
  return [
    ...(before.grader !== now.grader
      ? ['The checks changed between the two runs. Grade both again with --grade, which is free.']
      : []),
    ...(other.length
      ? [
          `The designer's drawings or words were not the same for ${other.join(', ')}, so a difference may come from there. Use --same-briefs with the earlier run.`,
        ]
      : []),
    ...(before.model !== now.model ? [`The model was not the same: ${before.model} before, ${now.model} now.`] : []),
    ...(before.mostUsd !== now.mostUsd
      ? [`One app could cost up to $${before.mostUsd} before and $${now.mostUsd} now.`]
      : []),
    ...(failed.length
      ? [
          `The AI service stopped while it made ${failed.join(', ')}. That counts as not finished, but may say nothing about the builder.`,
        ]
      : []),
    ...(missing.length ? [`Only one of the runs has ${missing.join(', ')}. They are left out of the comparison.`] : []),
  ];
}
