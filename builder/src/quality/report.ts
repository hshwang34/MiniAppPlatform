import { createHash } from 'node:crypto';
import { mkdir, readdir, readFile, rename, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Subject } from './corpus.ts';
import type { Session } from './session.ts';
import { LOOKS, verdict, type Verdict } from './verdict.ts';
import { sayWalk } from './widget.ts';

type Kept<T> = T extends Uint8Array
  ? string
  : T extends (infer U)[]
    ? Kept<U>[]
    : T extends object
      ? { [K in keyof T]: Kept<T[K]> }
      : T;
/** What is kept of one app. Pictures are files beside it. */
export type Result = Kept<Session> & {
  id: string;
  name: string;
  where: string;
  guessed: boolean;
  planOf?: number;
  model?: string;
  at: string;
  verdict: Verdict;
  because: string;
};

const safe = (text: string) => text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;');

async function withoutPictures(value: unknown, folder: string): Promise<unknown> {
  if (value instanceof Uint8Array) {
    const file = `pictures/${createHash('sha256').update(value).digest('hex').slice(0, 24)}.png`;
    await mkdir(join(folder, 'pictures'), { recursive: true, mode: 0o700 });
    await writeFile(join(folder, file), value, { mode: 0o600 });
    return file;
  }
  if (Array.isArray(value)) return Promise.all(value.map((v) => withoutPictures(v, folder)));
  if (typeof value !== 'object' || value === null) return value;
  return Object.fromEntries(
    await Promise.all(Object.entries(value).map(async ([k, v]) => [k, await withoutPictures(v, folder)] as const)),
  );
}

/** Writes what was found about one app, so that a stop later loses nothing of it. */
export async function keepResult(folder: string, subject: Subject, session: Session, model?: string): Promise<Result> {
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const result = {
    id: subject.id,
    name: subject.name,
    where: subject.where,
    guessed: subject.guessed,
    ...(subject.planOf === undefined ? {} : { planOf: subject.planOf }),
    ...(model ? { model } : {}),
    at: new Date().toISOString(),
    ...verdict(session),
    ...((await withoutPictures(session, folder)) as Kept<Session>),
  } satisfies Result;
  await writeFile(join(folder, `${subject.id}.json.new`), JSON.stringify(result, null, 1), { mode: 0o600 });
  await rename(join(folder, `${subject.id}.json.new`), join(folder, `${subject.id}.json`));
  await writeFile(join(folder, `${subject.id}.html`), page(result), { mode: 0o600 });
  return result;
}

export async function readResults(folder: string): Promise<Result[]> {
  const names = (await readdir(folder))
    .filter((n) => n.endsWith('.json') && !['spent.json', 'measured.json'].includes(n))
    .sort();
  return Promise.all(names.map(async (n) => JSON.parse(await readFile(join(folder, n), 'utf8')) as Result));
}

const counted = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;
/** The numbers of one app, in the order of the report. */
export function numbers(r: Result) {
  const kept = r.promises.filter((p) => p.says === 'kept').length,
    open = r.promises.filter((p) => p.says === 'could not tell').length;
  const bugs = r.bugs.filter((b) => b.says === 'confirmed'),
    real = r.faults.filter((f) => f.says === 'noticed' || f.says === 'missed');
  const wrong = r.widget.filter((w) => w.says === 'wrong').length,
    compared = r.widget.filter((w) => w.says === 'agrees' || w.says === 'differs').length,
    doubts = r.widget.filter((w) => w.says === 'differs').length;
  const looks = r.looks.filter((l) => l.answer !== 'does_not_apply');
  return {
    promises: `${kept} of ${r.promises.length} kept${open ? `, ${open} could not tell` : ''}`,
    bugs: bugs.length
      ? `${bugs.filter((b) => b.severity === 'serious').length} serious, ${bugs.filter((b) => b.severity === 'small').length} small`
      : r.unfinished
        ? '–'
        : 'none',
    widget: !r.widget.length
      ? 'no widget'
      : wrong
        ? `${counted(wrong, 'case')} wrong`
        : `${compared ? `agrees in ${compared - doubts} of ${counted(compared, 'case')}` : 'nothing to compare'}${doubts ? `, ${doubts} to look at` : ''}`,
    tests: real.length
      ? `noticed ${real.filter((f) => f.says === 'noticed').length} of ${counted(real.length, 'fault')}`
      : '–',
    looks: looks.length ? `${looks.filter((l) => l.answer === 'yes').length} of ${looks.length}` : '–',
    usd: r.usd ? `$${r.usd.toFixed(2)}` : 'free',
  };
}

const HEAD = (
  title: string,
) => `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src 'self' file:; style-src 'unsafe-inline'"><title>${safe(title)}</title>
<style>:root{color-scheme:light dark}body{font:16px/1.5 system-ui;max-width:960px;margin:2rem auto;padding:0 1rem;overflow-wrap:anywhere}table{border-collapse:collapse;width:100%}td,th{text-align:left;vertical-align:top;padding:.5rem .6rem;border-bottom:1px solid #8885}h2{margin-top:2.2rem}img{max-height:420px;max-width:100%;border:1px solid #8885;border-radius:8px}.row{display:flex;gap:1rem;flex-wrap:wrap;align-items:flex-start}figure{margin:0}figcaption,.soft{color:#777}details{margin:.3rem 0}.v{font-weight:600}</style>`;
const steps = (walk?: Result['bugs'][number]['walk'], png?: string) =>
  walk || png
    ? `<details><summary>Steps and picture</summary>${
        walk
          ? `<ol>${sayWalk(walk as Parameters<typeof sayWalk>[0])
              .map((s) => `<li>${safe(s)}</li>`)
              .join('')}</ol>`
          : ''
      }${png ? `<img loading="lazy" alt="" src="${safe(png)}">` : ''}</details>`
    : '';
const list = (rows: string[], none: string) =>
  rows.length ? `<table>${rows.map((r) => `<tr>${r}</tr>`).join('')}</table>` : `<p class="soft">${none}</p>`;

export function page(r: Result): string {
  const confirmed = r.bugs.filter((b) => b.says === 'confirmed'),
    notes = r.bugs.filter((b) => b.says === 'note');
  const bugRow = (b: Result['bugs'][number]) =>
    `<td class="v">${b.severity}<br><span class="soft">${b.about}</span></td><td>${safe(b.title)}<br><span class="soft">${safe([b.because, b.why, `Found ${b.found}.`].filter(Boolean).join(' '))}</span>${steps(b.walk, b.png)}</td>`;
  return `${HEAD(`${r.name}: ${r.verdict}`)}<h1>${safe(r.name)}: ${r.verdict}</h1><p>${safe(r.because)}</p>
<p class="soft">${safe(r.where)}<br>${r.model ? safe(r.model) : 'Without an agent'}, ${numbers(r).usd}, ${Math.round(r.seconds / 60)} min, ${r.walks} walks.</p>
<div class="row">${r.pictures.map((p) => `<figure><img alt="${safe(p.name)}" src="${safe(p.png)}"><figcaption>${safe(p.name)}</figcaption></figure>`).join('')}</div>
<h2>Promises: ${numbers(r).promises}</h2>${r.guessed ? '<p class="soft">Nobody kept what was agreed. These are the names of the app\'s own tests.</p>' : r.planOf === undefined ? '' : `<p class="soft">Agreed for version ${r.planOf}. This app is a later one, and what was wished for in between was not kept, so a difference may have been wanted.</p>`}${list(
    r.promises.map(
      (p) =>
        `<td class="v">${p.says}</td><td>${safe(p.promise)}<br><span class="soft">${safe(p.why ?? '')}</span>${steps(p.walk, p.png)}</td>`,
    ),
    'None are known.',
  )}
<h2>Bugs: ${numbers(r).bugs}</h2>${list(confirmed.map(bugRow), 'None was confirmed.')}
<h2>Widget: ${numbers(r).widget}</h2><p class="soft">Found by code. A number that differs is only a reason to look, because it can count something else.</p>${list(
    r.widget.map(
      (w) =>
        `<td class="v">${w.says}</td><td>${safe(w.state)}<br><span class="soft">${safe(w.why ?? '')}</span>${steps(undefined, w.png)}</td>`,
    ),
    'This app has none.',
  )}
<h2>The app's own tests: ${numbers(r).tests}</h2>${list([...r.faults.map((f) => `<td class="v">${f.says}</td><td>${safe(f.promise)}<br><span class="soft">${safe(f.why)}</span></td>`), ...r.tests.map((t) => `<td>${t.test ? 'has a test' : 'no test'}</td><td>${safe(t.promise)}<br><span class="soft">${safe([t.test, t.why].filter(Boolean).join(': '))}</span></td>`)], r.unread ? safe(r.unread) : 'Not looked at.')}
<h2>Today's checks: ${r.checks.passed ? 'passed' : `stopped at ${safe(r.checks.group ?? '')}`}</h2>${r.checks.passed ? '' : `<p class="soft">The rules change, so an older app can miss a new one and still work.</p><ul>${r.checks.problems.map((p) => `<li>${safe(p)}</li>`).join('')}</ul>`}
<h2>Looks: ${numbers(r).looks}</h2><p class="soft">Only the agent's opinion. It changes nothing above.</p>${list(
    r.looks.map(
      (l) =>
        `<td class="v">${l.answer.replaceAll('_', ' ')}</td><td>${safe(LOOKS[l.question])}<br><span class="soft">${safe(l.shows)}</span></td>`,
    ),
    'Nobody was asked.',
  )}
<h2>Notes: ${notes.length}</h2><p class="soft">These did not repeat, or name no promise and no rule.</p>${list(notes.map(bugRow), 'None.')}</html>`;
}

/** One table for all apps. */
export function overview(results: Result[], title: string): string {
  const each = results.map((r) => ({ r, n: numbers(r) }));
  const how = (['works', 'works with problems', 'broken', 'could not tell'] as const)
    .map((v) => `${results.filter((r) => r.verdict === v).length} ${v}`)
    .join(', ');
  return `${HEAD(title)}<h1>${safe(title)}</h1><p>${counted(results.length, 'app')}: ${how}. $${results.reduce((s, r) => s + r.usd, 0).toFixed(2)} in all.</p>
<div style="overflow-x:auto"><table><tr><th>App<th>Verdict<th>Promises<th>Bugs<th>Widget<th>Own tests<th>Looks<th>Cost</tr>${each.map(({ r, n }) => `<tr><td><a href="${safe(encodeURIComponent(r.id))}.html">${safe(r.name)}</a></td><td class="v">${r.verdict}<br><span class="soft">${safe(r.because)}</span></td><td>${n.promises}</td><td>${n.bugs}</td><td>${n.widget}</td><td>${n.tests}</td><td>${n.looks}</td><td>${n.usd}</td></tr>`).join('')}</table></div></html>`;
}
export async function writeOverview(folder: string, title: string): Promise<string> {
  const file = join(folder, 'report.html');
  await writeFile(file, overview(await readResults(folder), title), { mode: 0o600 });
  return file;
}
