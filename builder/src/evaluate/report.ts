import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { finishTraces, sayTrace, type Summary } from '../trace/read.ts';
import { TRACES } from '../trace/trace.ts';
import { CHECKS, type Check, type Measured } from './checks.ts';
import type { Judged } from './judge.ts';
import { PEOPLE } from './people.ts';
import type { Session } from './session.ts';

export interface Result {
  session: Session;
  measured: Measured;
  judged?: Judged;
  judgeProblem?: string | undefined;
  usd: number;
  trace?: Summary;
}
export interface Run {
  label: string;
  at: string;
  models: Record<'designer' | 'person' | 'judge', string>;
  results: Result[];
}

const mean = (list: number[]) => (list.length ? list.reduce((a, b) => a + b, 0) / list.length : undefined);
const middle = (list: number[]) => [...list].sort((a, b) => a - b)[Math.floor(list.length / 2)];
const percent = (n: number | undefined) => (n === undefined ? '–' : `${Math.round(n * 100)}%`);
const secs = (n: number | undefined) => (n === undefined ? '–' : `${n.toFixed(1)} s`);
const applies = (r: Result) => (r.judged?.checks ?? []).filter((c) => c.answer !== 'does not apply');

/** A run in a few numbers, so that two runs can be compared. */
export function summary({ results }: Run) {
  const m = results.map((r) => r.measured);
  return {
    'People who agreed to a draft': percent(mean(results.map((r) => Number(r.session.outcome === 'agreed')))),
    'Checks passed': percent(mean(results.flatMap(applies).map((c) => Number(c.answer === 'yes')))),
    'Needs met': percent(mean(results.flatMap((r) => r.judged?.needs ?? []).map((n) => Number(n.met)))),
    'Rating by the person, of 5':
      mean(results.flatMap((r) => (r.session.verdict ? [r.session.verdict.rating] : [])))?.toFixed(1) ?? '–',
    'First reaction': secs(middle(m.flatMap((x) => x.react ?? []))),
    'First draft can be seen': secs(middle(m.flatMap((x) => x.draft ?? []))),
    'A change can be seen': secs(middle(m.flatMap((x) => x.changes))),
    'Messages per person': mean(m.map((x) => x.messages))?.toFixed(1) ?? '–',
    'Failed rounds': String(m.reduce((sum, x) => sum + x.failed, 0)),
    'Drafting, per person': `$${(mean(m.map((x) => x.usd)) ?? 0).toFixed(2)}`,
  };
}

/** For each check, how many people it held for. */
export const byCheck = ({ results }: Run) =>
  (Object.keys(CHECKS) as Check[]).map((check) => {
    const all = results.flatMap((r) => applies(r).filter((c) => c.check === check));
    return { check, yes: all.filter((c) => c.answer === 'yes').length, of: all.length };
  });

const safe = (text: string) => text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;');

export async function writeReport(folder: string, run: Run, earlier?: Run): Promise<string> {
  const tokens = await readFile(join(import.meta.dirname, '../../../docs/design/tokens.css'), 'utf8');
  const traced = await finishTraces(folder);
  const [now, old] = [summary(run), earlier && summary(earlier)];
  const checks = byCheck(run),
    oldChecks = earlier && byCheck(earlier);
  const person = ({ session: s, measured, judged, trace }: Result) => {
    const p = PEOPLE.find((x) => x.id === s.person)!;
    return `<section id="${s.person}"><h2>${safe(p.who.split(/[,.]/)[0]!)}: “${safe(p.opening)}”</h2>
<p class="soft">${safe(p.who)} ${safe(p.wants)}</p>
<p><b>${s.outcome === 'agreed' ? 'Agreed to a draft' : s.outcome === 'left' ? 'Left' : s.outcome === 'broke' ? 'Broke off' : 'Ran out of patience'}</b> after ${measured.messages} messages. ${s.verdict ? `Rating ${s.verdict.rating} of 5.` : ''} ${s.problem ? safe(s.problem) : ''}${traced.has(s.person) ? ` <a href="${TRACES}/${s.person}.html">Every step</a>` : ''}</p>
${trace ? `<p class="soft">${sayTrace(trace).map(safe).join('<br>')}</p>` : ''}
${s.verdict ? `<ul><li>Best: ${safe(s.verdict.best)}</li><li>Worst: ${safe(s.verdict.worst)}</li><li>Missing: ${safe(s.verdict.missing)}</li></ul>` : ''}
<div class="strip">${s.moments.map((m) => `<figure><img loading="lazy" src="${s.person}/${m.picture}" alt=""><figcaption><b>${safe(m.did)}</b><br>${safe(m.thinks)}<br><span class="soft">Mood ${m.mood} of 5</span></figcaption></figure>`).join('')}</div>
<h3>The drafts, as large as on the phone</h3><div class="strip">${s.pictures.map((x) => `<figure><img loading="lazy" src="${s.person}/${x.file}" alt=""><figcaption>${safe(x.of)}</figcaption></figure>`).join('')}</div>
<div class="two"><div><h3>What the judge says</h3><ul>${
      judged
        ? judged.checks
            .filter((c) => c.answer !== 'does not apply')
            .map(
              (c) =>
                `<li class="${c.answer}"><b>${c.answer === 'yes' ? 'Yes' : 'No'}, ${c.check}:</b> ${safe(c.proof)}</li>`,
            )
            .join('')
        : '<li>There is no judgment.</li>'
    }</ul></div>
<div><h3>What they needed</h3><ul>${(judged?.needs ?? []).map((n) => `<li class="${n.met ? 'yes' : 'no'}"><b>${n.met ? 'Yes' : 'No'}:</b> ${safe(n.need)}. ${safe(n.proof)}</li>`).join('')}</ul>
<h3>Goals that were missed</h3><ul>${measured.missed.map((x) => `<li>${safe(x)}</li>`).join('') || '<li>None</li>'}</ul><h3>To improve</h3><ul>${(judged?.fixes ?? []).map((x) => `<li>${safe(x)}</li>`).join('')}</ul></div></div></section>`;
  };
  const html = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>How it went: ${safe(run.label)}</title><style>${tokens}
*{box-sizing:border-box}body{max-width:1280px;margin:0 auto;padding:32px 24px 80px;background:var(--board);color:var(--ink);font:var(--type-body)}h1{font:var(--type-title)}h2{font:var(--type-heading);margin:0}h3{font:600 1rem/1.5 var(--font);margin:16px 0 4px}
section{margin:28px 0;padding:24px;border-radius:var(--radius-sheet);background:var(--sheet)}.soft{color:var(--ink-soft)}ul{margin:4px 0;padding-left:20px}li{margin:4px 0}li.no b:first-child{color:var(--danger)}
table{border-collapse:collapse}td,th{padding:8px 20px 8px 0;border-bottom:1px solid var(--line);text-align:left;vertical-align:top;font-variant-numeric:tabular-nums}
.strip{display:flex;gap:16px;overflow-x:auto;padding:12px 0}.strip figure{flex:0 0 230px;margin:0;font:var(--type-support)}.strip img{width:100%;border:1px solid var(--line);border-radius:14px}.two{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:24px}</style></head><body>
<h1>How it went: ${safe(run.label)}</h1><p class="soft">${safe(run.at)}. Designer: ${safe(run.models.designer)}. People: ${safe(run.models.person)}. Judge: ${safe(run.models.judge)}. These people are simulated. They are more patient than real ones.</p>
<section><h2>In short</h2><table><tr><th></th>${old ? `<th>${safe(earlier!.label)}</th>` : ''}<th>${safe(run.label)}</th></tr>${Object.entries(
    now,
  )
    .map(
      ([name, value]) =>
        `<tr><td>${name}</td>${old ? `<td>${old[name as keyof typeof old]}</td>` : ''}<td><b>${value}</b></td></tr>`,
    )
    .join('')}</table></section>
<section><h2>Each check</h2><table>${checks.map(({ check, yes, of }, i) => `<tr><td>${safe(CHECKS[check])}</td>${oldChecks ? `<td>${oldChecks[i]!.yes} of ${oldChecks[i]!.of}</td>` : ''}<td><b>${yes} of ${of}</b></td></tr>`).join('')}</table></section>
${run.results.map(person).join('\n')}</body></html>`;
  const file = join(folder, 'report.html');
  await writeFile(file, html);
  return file;
}
