import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { chromium } from 'playwright';
import { Ai } from '../ai/ai.ts';
import { Budget } from '../ai/budget.ts';
import { measure } from './checks.ts';
import { judge } from './judge.ts';
import { Ledger } from './ledger.ts';
import { PEOPLE } from './people.ts';
import { byCheck, summary, writeReport, type Result, type Run } from './report.ts';
import { designerRules } from '../mockup/looks.ts';
import { finishTrace } from '../trace/read.ts';
import { startTrace, type Trace } from '../trace/trace.ts';
import { play } from './session.ts';

/** The most that one person may cost. Most cost a fifth of it, because pictures are counted at their dearest beforehand. */
const MOST = { draftsUsd: 0.6, othersUsd: 0.6 };
const home = join(import.meta.dirname, '../../.evals');

const { values } = parseArgs({
  options: {
    people: { type: 'string', default: 'open' },
    label: { type: 'string', default: 'run' },
    compare: { type: 'string' },
    limit: { type: 'string', default: '10' },
    at: { type: 'string', default: '2' },
    /** The folder of a run whose people have not all been judged. Nobody makes an app again. */
    judge: { type: 'string' },
    model: { type: 'string', default: 'anthropic/claude-sonnet-5-6' },
    'person-model': { type: 'string', default: 'anthropic/claude-haiku-5-5' },
    'judge-model': { type: 'string', default: 'anthropic/claude-opus-5-6' },
  },
});

try {
  const wanted = values.people.split(',');
  const people = PEOPLE.filter(
    (p) => wanted.includes('all') || wanted.includes(p.id) || wanted.includes(p.heldBack ? 'held-back' : 'open'),
  );
  if (!people.length)
    throw new Error(
      `Nobody is called that. Use open, held-back, all, or names: ${PEOPLE.map((p) => p.id).join(', ')}.`,
    );
  const limit = Number(values.limit),
    atOnce = Number(values.at);
  if (!(limit > 0) || !(atOnce >= 1 && atOnce <= 4))
    throw new Error('--limit is in US dollars for all runs together, and --at is how many people go at once, 1 to 4.');
  const ai = Ai.fromEnvironment();
  for (const id of [values.model, values['person-model'], values['judge-model']]) ai.model(id);
  const ledger = await Ledger.open(join(home, 'spent.json'), limit);
  const readRun = async (folder: string) => JSON.parse(await readFile(join(folder, 'results.json'), 'utf8')) as Run;
  const earlier = values.compare ? await readRun(values.compare) : undefined;
  const experience = await readFile(join(import.meta.dirname, '../../evals/EXPERIENCE.md'), 'utf8');

  const folder =
    values.judge ??
    join(
      home,
      `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${values.label.replace(/[^a-z0-9]+/gi, '-')}`,
    );
  const run: Run = values.judge
    ? await readRun(folder)
    : {
        label: values.label,
        at: new Date().toISOString().slice(0, 16).replace('T', ' '),
        models: { designer: values.model, person: values['person-model'], judge: values['judge-model'] },
        results: [],
      };
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const keep = () => writeFile(join(folder, 'results.json'), JSON.stringify(run, null, 1), { mode: 0o600 });

  const trace = async (name: string, limitUsd: number) =>
    startTrace(
      folder,
      name,
      {
        kind: 'evaluation',
        limitUsd,
        models: { designer: run.models.designer, person: run.models.person, judge: values['judge-model'] },
        instructions: { designer: await designerRules(), judge: experience },
      },
      console.log,
    );

  const judgeOne = async (result: Result, budget: Budget, trace: Trace) => {
    const { session, measured } = result;
    const person = PEOPLE.find((p) => p.id === session.person)!;
    try {
      result.judged = await judge({
        ai: trace.watch(ai, 'judge'),
        budget,
        model: values['judge-model'],
        person,
        session,
        measured,
        folder: join(folder, person.id),
        experience,
      });
      result.judgeProblem = undefined;
    } catch (error) {
      result.judgeProblem = (error as Error).message;
    }
    trace.outcome({
      outcome: result.judgeProblem ? 'not judged' : session.outcome,
      message: result.judgeProblem ?? session.problem ?? '',
      usd: budget.spentUsd + result.usd,
    });
    const summary = await finishTrace(folder, person.id);
    if (summary) result.trace = summary;
  };

  /** Does `work` for everyone in the list, a few at a time, and never spends more than is left. */
  const each = async <T>(
    list: T[],
    what: (item: T) => string,
    mostUsd: number,
    work: (item: T) => Promise<{ usd: number; said: string }>,
  ) => {
    const waiting = [...list];
    await Promise.all(
      Array.from({ length: atOnce }, async () => {
        for (let item = waiting.shift(); item; item = waiting.shift()) {
          const settle = await ledger.take(`${run.label}, ${what(item)}`, mostUsd);
          if (!settle) {
            console.log(
              `${what(item)}: not enough money left. $${ledger.spentUsd.toFixed(2)} of $${limit} is spent or set aside.`,
            );
            continue;
          }
          const { usd, said } = await work(item);
          await settle(usd);
          await keep();
          console.log(`${what(item)}: ${said}, $${usd.toFixed(2)}`);
        }
      }),
    );
  };

  if (values.judge) {
    await each(
      run.results.filter((r) => !r.judged),
      (r) => `judging ${r.session.person}`,
      MOST.othersUsd,
      async (r) => {
        const budget = new Budget(MOST.othersUsd);
        await judgeOne(r, budget, await trace(r.session.person, MOST.othersUsd));
        r.usd += budget.spentUsd;
        return { usd: budget.spentUsd, said: r.judgeProblem ?? 'done' };
      },
    );
  } else {
    const browser = await chromium.launch(
      process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' },
    );
    try {
      await each(
        people,
        (p) => p.id,
        MOST.draftsUsd + MOST.othersUsd,
        async (person) => {
          const budget = new Budget(MOST.othersUsd);
          const steps = await trace(person.id, MOST.draftsUsd + MOST.othersUsd);
          const session = await play({
            watch: (ai, who) => steps.watch(ai, who),
            ai,
            browser,
            person,
            folder: join(folder, person.id),
            draftModel: values.model,
            personModel: values['person-model'],
            budget,
            draftLimitUsd: MOST.draftsUsd,
          });
          const measured = measure(session.log, person.photo?.first);
          const result: Result = { session, measured, usd: measured.usd };
          await judgeOne(result, budget, steps);
          result.usd = measured.usd + budget.spentUsd;
          run.results.push(result);
          run.results.sort(
            (a, b) =>
              people.findIndex((p) => p.id === a.session.person) - people.findIndex((p) => p.id === b.session.person),
          );
          return {
            usd: result.usd,
            said: [
              session.outcome,
              `rating ${session.verdict?.rating ?? 'none'}`,
              `${measured.messages} messages`,
              session.problem,
              result.judgeProblem,
            ]
              .filter(Boolean)
              .join(', '),
          };
        },
      );
    } finally {
      await browser.close();
    }
  }
  if (!run.results.length) throw new Error('Nobody took part.');
  const file = await writeReport(folder, run, earlier);
  console.log(
    `\n${Object.entries(summary(run))
      .map(([k, v]) => `${k}: ${v}`)
      .join('\n')}\n\n${byCheck(run)
      .map((c) => `${c.check}: ${c.yes} of ${c.of}`)
      .join('\n')}\n\n${file}\n$${ledger.spentUsd.toFixed(2)} spent in all runs.`,
  );
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
}
