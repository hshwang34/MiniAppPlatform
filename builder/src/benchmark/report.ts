import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { finishTraces, sayTrace } from '../trace/read.ts';
import { TRACES } from '../trace/trace.ts';
import { nameOf, type Result, type Run } from './bench.ts';
import { BRIEFS } from './briefs.ts';
import type { Grade } from './grade.ts';
import { compare, doubts, MEASURES, sayDifference, spread, type Difference, type Spread } from './compare.ts';

const safe = (text: string) => text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;');
const WORDS = { passed: 'Passed', failed: 'Failed', unclear: 'Could not tell' } as const;

/** Why the builder's own checks sent an app back, most frequent first. */
export function reasons({ results }: Run): { group: string; times: number; apps: number; example: string }[] {
  const found = new Map<string, { times: number; apps: Set<string>; example: string }>();
  for (const r of results) {
    for (const { group, why } of r.sentBack) {
      const entry = found.get(group) ?? { times: 0, apps: new Set(), example: why };
      entry.times++;
      entry.apps.add(nameOf(r));
      found.set(group, entry);
    }
  }
  return [...found]
    .map(([group, { times, apps, example }]) => ({ group, times, apps: apps.size, example }))
    .sort((a, b) => b.times - a.times);
}

const range = (s: Spread, show: (n: number) => string) => `${show(s.mean)} (${show(s.low)} to ${show(s.high)})`;

/** The table of the report: each measure with its spread, and what the difference is worth. */
export function table(
  run: Run,
  earlier?: Run,
): { name: string; now: string; before?: string; difference?: string; verdict?: Difference['verdict'] }[] {
  return MEASURES.map((m) => {
    const now = spread(run, m),
      before = earlier && spread(earlier, m),
      d = earlier && compare(earlier, run, m);
    const visible =
      d?.verdict === 'nothing' && d.visible ? ` It would have to be about ${m.show(d.visible)} to show.` : '';
    return {
      name: m.name,
      now: now ? range(now, m.show) : '–',
      ...(earlier
        ? {
            before: before ? range(before, m.show) : '–',
            difference: d ? sayDifference(d) + visible : '–',
            ...(d ? { verdict: d.verdict } : {}),
          }
        : {}),
    };
  });
}

/** Checks that ended differently for the same brief. With one app each this is a place to look, and no proof. */
export function changed(run: Run, earlier: Run): { app: string; says: string; was: string; is: string }[] {
  return run.results.flatMap((r) => {
    const old = new Map(earlier.results.find((x) => nameOf(x) === nameOf(r))?.grades?.map((g) => [g.id, g.verdict]));
    return (r.grades ?? [])
      .filter((g) => old.has(g.id) && old.get(g.id) !== g.verdict)
      .map((g) => ({
        app: nameOf(r),
        says: g.says,
        was: WORDS[old.get(g.id)!].toLowerCase(),
        is: WORDS[g.verdict].toLowerCase(),
      }));
  });
}

/** What the numbers can't say, on every report. */
export const LIMITS = [
  'Each brief is one draw. The same builder makes a different app from the same words each time, so a run with one app for each brief shows only large differences.',
  `${MEASURES.length} things are compared. By chance alone, about one in twenty looks better or worse.`,
  '"Could not tell" means that the benchmark did not find its way, not that the app is wrong. Look at the pictures.',
  'A listing is compared by its words. Whether it reads well, or whether a request means exactly what the tool does, is for a person to judge.',
  'Whether an app is beautiful, pleasant or worth keeping is not measured. Neither is a real phone: this is Chrome on a computer.',
];

export async function writeReport(folder: string, run: Run, earlier?: Run): Promise<string> {
  const tokens = await readFile(join(import.meta.dirname, '../../../docs/design/tokens.css'), 'utf8');
  const traced = await finishTraces(folder);
  const rows = table(run, earlier),
    careful = earlier ? doubts(earlier, run) : [],
    other = earlier ? changed(run, earlier) : [];
  const seconds = spread(run, MEASURES.find((m) => m.name === 'Time')!)?.again;
  const item = (g: Grade) =>
    `<li class="${g.verdict}"><b>${WORDS[g.verdict]}:</b> ${safe(g.says)}${g.why ? `. ${safe(g.why)}` : ''}${g.shaky === undefined ? '' : ` <span class="soft">Only on the second try. At first: ${safe(g.shaky)}</span>`}</li>`;
  const app = (r: Result) => {
    const brief = BRIEFS.find((b) => b.id === r.brief),
      name = nameOf(r);
    return `<section id="${safe(name)}"><h2>${safe(name)}: ${safe(brief?.kind ?? '')}${brief?.heldBack ? ' (held back)' : ''}</h2>
<p><b>${r.outcome === 'ready' ? 'Finished' : `Not finished: ${safe(r.message)}`}</b> $${r.usd.toFixed(2)}, ${(r.seconds / 60).toFixed(1)} minutes, ${r.calls.length} requests to the AI, ${r.checks} checks by the builder.${traced.has(name) ? ` <a href="${TRACES}/${encodeURIComponent(name)}.html">Every step</a>` : ''}</p>
${r.trace ? `<p class="soft">${sayTrace(r.trace).map(safe).join('<br>')}</p>` : ''}
${r.sentBack.length ? `<h3>Sent back</h3><ul>${r.sentBack.map((s) => `<li>${s.final ? 'After it said it was done' : 'While working'}, ${safe(s.group)}: ${safe(s.why)}</li>`).join('')}</ul>` : ''}
${
  r.grades
    ? `<h3>Checks</h3><ul>${r.grades.map(item).join('')}</ul>
<div class="strip">${r.grades
        .filter((g) => g.picture)
        .map(
          (g) =>
            `<figure><img loading="lazy" src="${encodeURIComponent(name)}/pictures/${encodeURIComponent(g.picture!)}" alt=""><figcaption>${safe(g.says)}</figcaption></figure>`,
        )
        .join('')}</div>`
    : ''
}
${r.listing ? `<h3>Listing</h3>${r.listing.made ? `<ul>${r.listing.grades.map(item).join('')}</ul>` : '<p class="soft">Not made.</p>'}` : ''}</section>`;
  };
  const html = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>App builder: ${safe(run.label)}</title><style>${tokens}
*{box-sizing:border-box}body{max-width:1180px;margin:0 auto;padding:32px 24px 80px;background:var(--board);color:var(--ink);font:var(--type-body)}h1{font:var(--type-title)}h2{font:var(--type-heading);margin:0}h3{font:600 1rem/1.5 var(--font);margin:16px 0 4px}
section{margin:28px 0;padding:24px;border-radius:var(--radius-sheet);background:var(--sheet);overflow-x:auto}.soft{color:var(--ink-soft)}ul{margin:4px 0;padding-left:20px}li{margin:4px 0}.failed>b:first-child,.worse{color:var(--danger)}
table{border-collapse:collapse}td,th{padding:8px 20px 8px 0;border-bottom:1px solid var(--line);text-align:left;vertical-align:top;font-variant-numeric:tabular-nums}.better,.worse{font-weight:600}
.strip{display:flex;gap:16px;overflow-x:auto;padding:12px 0}.strip figure{flex:0 0 230px;margin:0;font:var(--type-support)}.strip img{width:100%;border:1px solid var(--line);border-radius:14px}</style></head><body>
<h1>App builder: ${safe(run.label)}</h1><p class="soft">${safe(run.at)}. ${safe(run.agent)} with ${safe(run.model)}, code ${safe(run.code)}. ${run.results.length} of ${run.briefs.length * run.rounds} apps, $${run.results.reduce((s, r) => s + r.usd, 0).toFixed(2)} of at most $${run.limitUsd}.${earlier ? ` Compared with "${safe(earlier.label)}" of ${safe(earlier.at)}, code ${safe(earlier.code)}.` : ''}</p>
${careful.length ? `<section><h2>Read this first</h2><ul>${careful.map((d) => `<li>${safe(d)}</li>`).join('')}</ul></section>` : ''}
<section><h2>In short</h2><p class="soft">The average of all apps, and the lowest and highest in brackets.${seconds === undefined ? '' : ' Each brief was built more than once, and counts once with its average.'}</p><table><tr><th></th>${earlier ? `<th>${safe(earlier.label)}</th>` : ''}<th>${safe(run.label)}</th>${earlier ? '<th>What the difference means</th>' : ''}</tr>
${rows.map((r) => `<tr><td>${r.name}</td>${earlier ? `<td>${safe(r.before!)}</td>` : ''}<td><b>${safe(r.now)}</b></td>${earlier ? `<td class="${r.verdict ?? ''}">${safe(r.difference!)}</td>` : ''}</tr>`).join('')}</table></section>
${earlier ? `<section><h2>Checks that ended differently</h2>${other.length ? `<p class="soft">Each app is one draw, so this shows where to look and proves nothing.</p><table><tr><th>App</th><th>Check</th><th>${safe(earlier.label)}</th><th>${safe(run.label)}</th></tr>${other.map((c) => `<tr><td><a href="#${safe(c.app)}">${safe(c.app)}</a></td><td>${safe(c.says)}</td><td>${c.was}</td><td>${c.is}</td></tr>`).join('')}</table>` : '<p>None.</p>'}</section>` : ''}
<section><h2>Why apps were sent back</h2>${
    reasons(run).length
      ? `<table><tr><th>Check</th><th>Times</th><th>Apps</th><th>For example</th></tr>${reasons(run)
          .map(
            (x) => `<tr><td>${safe(x.group)}</td><td>${x.times}</td><td>${x.apps}</td><td>${safe(x.example)}</td></tr>`,
          )
          .join('')}</table>`
      : '<p>None was.</p>'
  }</section>
${run.results.map(app).join('\n')}
<section><h2>What this can't tell</h2><ul>${LIMITS.map((l) => `<li>${safe(l)}</li>`).join('')}</ul></section></body></html>`;
  const file = join(folder, 'report.html');
  await writeFile(file, html, { mode: 0o600 });
  return file;
}
