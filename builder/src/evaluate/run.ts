import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { chromium } from 'playwright';
import { Ai } from '../ai/ai.ts';
import { Budget } from '../budget.ts';
import { measure } from './checks.ts';
import { judge } from './judge.ts';
import { Ledger } from './ledger.ts';
import { PEOPLE } from './people.ts';
import { byCheck, summary, writeReport, type Result, type Run } from './report.ts';
import { play } from './session.ts';

/** The most that one person may cost. Most cost a quarter of it. */
const MOST = { draftsUsd: 0.5, othersUsd: 0.4 };
const home = join(import.meta.dirname, '../../.evals');

const { values } = parseArgs({ options: {
  people: { type: 'string', default: 'open' }, label: { type: 'string', default: 'run' }, compare: { type: 'string' }, limit: { type: 'string', default: '10' }, at: { type: 'string', default: '2' },
  model: { type: 'string', default: 'anthropic/claude-sonnet-5-6' }, 'person-model': { type: 'string', default: 'anthropic/claude-haiku-5-5' }, 'judge-model': { type: 'string', default: 'anthropic/claude-opus-5-6' },
} });
try {
  const wanted = values.people.split(',');
  const people = PEOPLE.filter((p) => wanted.includes('all') || wanted.includes(p.id) || wanted.includes(p.heldBack ? 'held-back' : 'open'));
  if (!people.length) throw new Error(`Nobody is called that. Use open, held-back, all, or names: ${PEOPLE.map((p) => p.id).join(', ')}.`);
  const limit = Number(values.limit), atOnce = Number(values.at);
  if (!(limit > 0) || !(atOnce >= 1 && atOnce <= 4)) throw new Error('--limit is in US dollars for all runs together, and --at is how many people go at once, 1 to 4.');
  const ai = Ai.fromEnvironment();
  for (const id of [values.model, values['person-model'], values['judge-model']]) ai.model(id);
  const ledger = await Ledger.open(join(home, 'spent.json'), limit);
  const earlier = values.compare ? JSON.parse(await readFile(join(values.compare, 'results.json'), 'utf8')) as Run : undefined;
  const experience = await readFile(join(import.meta.dirname, '../../evals/EXPERIENCE.md'), 'utf8');
  const folder = join(home, `${new Date().toISOString().slice(0, 16).replaceAll(':', '-')}-${values.label.replace(/[^a-z0-9]+/gi, '-')}`);
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const run: Run = { label: values.label, at: new Date().toISOString().slice(0, 16).replace('T', ' '), models: { designer: values.model, person: values['person-model'], judge: values['judge-model'] }, results: [] };
  const browser = await chromium.launch(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER } : { channel: 'chrome' });
  const waiting = [...people];
  const work = async () => {
    for (let person = waiting.shift(); person; person = waiting.shift()) {
      const settle = await ledger.take(`${values.label} ${person.id}`, MOST.draftsUsd + MOST.othersUsd);
      if (!settle) { console.log(`${person.id}: not enough money left. $${ledger.spentUsd.toFixed(2)} of $${limit} is spent or set aside.`); continue; }
      const budget = new Budget(MOST.othersUsd);
      const into = join(folder, person.id);
      const session = await play({ ai, browser, person, folder: into, draftModel: values.model, personModel: values['person-model'], budget, draftLimitUsd: MOST.draftsUsd });
      const measured = measure(session.log, person.photo?.first);
      let judged: Result['judged'];
      try {
        judged = await judge({ ai, budget, model: values['judge-model'], person, session, measured, folder: into, experience });
      } catch (error) {
        session.problem = [session.problem, `The judge failed: ${(error as Error).message}`].filter(Boolean).join(' ');
      }
      const usd = measured.usd + budget.spentUsd;
      await settle(usd);
      run.results.push({ session, measured, ...(judged ? { judged } : {}), usd });
      run.results.sort((a, b) => people.findIndex((p) => p.id === a.session.person) - people.findIndex((p) => p.id === b.session.person));
      await writeFile(join(folder, 'results.json'), JSON.stringify(run, null, 1), { mode: 0o600 });
      console.log(`${person.id}: ${session.outcome}, rating ${session.verdict?.rating ?? '–'}, ${measured.messages} messages, $${usd.toFixed(2)}${session.problem ? `. ${session.problem}` : ''}`);
    }
  };
  try {
    await Promise.all(Array.from({ length: atOnce }, work));
  } finally {
    await browser.close();
  }
  if (!run.results.length) throw new Error('Nobody took part.');
  const file = await writeReport(folder, run, earlier);
  console.log(`\n${Object.entries(summary(run)).map(([k, v]) => `${k}: ${v}`).join('\n')}\n\n${byCheck(run).map((c) => `${c.check}: ${c.yes} of ${c.of}`).join('\n')}\n\n${file}\n$${ledger.spentUsd.toFixed(2)} spent in all runs.`);
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
}
