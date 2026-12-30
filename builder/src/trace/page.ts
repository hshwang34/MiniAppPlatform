import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { AnswerStep, Block, Picture, RequestStep, Sent, StartStep, Step } from './trace.ts';

const safe = (text: unknown) =>
  String(text)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
const short = (text: string, most = 110) => {
  const line = text.trim().replace(/\s+/g, ' ');
  return line.length > most ? `${line.slice(0, most)}…` : line;
};
const clock = (ms: number) => `${Math.floor(ms / 60_000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;
const secs = (n: number) => (n < 0.1 ? 'under 0.1 s' : `${n.toFixed(1)} s`);
const tokens = (n: number) => (n >= 1000 ? `${(n / 1000).toFixed(1)}k` : String(n));
const box = (text: unknown) => `<pre>${safe(text)}</pre>`;
const written = (value: unknown) => (typeof value === 'string' ? value : (JSON.stringify(value, null, 2) ?? ''));
const TYPES: Record<string, string> = { png: 'image/png', jpg: 'image/jpeg', webp: 'image/webp' };

/** The rows of the timeline that are not the AI's come last. */
const OURS = new Set(['tools', 'checks']);

type Read = (file: string) => Promise<Buffer | undefined>;

/**
 * One trace as a page that needs nothing else. It holds what an AI and strangers' pages wrote, so all of it is escaped,
 * and the page's own rule forbids every script and every connection.
 */
export async function tracePage(
  name: string,
  tries: Step[][],
  summary: string[],
  unread: number,
  read: Read,
): Promise<string> {
  const css = await readFile(join(import.meta.dirname, '../../../docs/design/tokens.css'), 'utf8');
  const shown = new Map<string, string>();
  const picture = async ({ sha256, bytes, file }: Picture, of = 'Picture'): Promise<string> => {
    const about = `${safe(of)}, ${Math.ceil(bytes / 1000)} kB`,
      first = shown.get(sha256);
    if (first) return `<p class="soft">${about}: <a href="#${first}">shown before</a></p>`;
    const data = file && (await read(file)),
      type = file && TYPES[file.split('.').at(-1)!];
    if (!data || !type) return `<p class="soft">${about}. It was not saved. SHA-256 ${safe(sha256)}</p>`;
    const id = `p${shown.size + 1}`;
    shown.set(sha256, id);
    return `<figure id="${id}"><img src="data:${type};base64,${data.toString('base64')}" alt=""><figcaption>${about}</figcaption></figure>`;
  };
  const each = async <T>(list: T[], show: (item: T) => Promise<string>) => {
    let all = '';
    for (const item of list) all += await show(item);
    return all;
  };
  const values = (input: unknown) =>
    input && typeof input === 'object' && !Array.isArray(input)
      ? Object.entries(input)
          .map(([key, value]) => `<h4>${safe(key)}</h4>${box(written(value))}`)
          .join('') || '<p class="soft">Nothing.</p>'
      : box(written(input));
  const block = async (b: Block): Promise<string> =>
    b.type === 'text'
      ? box(b.text)
      : b.type === 'picture'
        ? picture(b)
        : b.type === 'thinking'
          ? `<h4>Reasoning</h4>${b.redacted ? '<p class="soft">The service hides it.</p>' : box(b.thinking)}`
          : `<h4>Calls ${safe(b.name)}</h4>${values(b.arguments)}`;
  const message = async (m: Sent): Promise<string> => {
    const who =
      (
        {
          system: 'Instructions',
          user: 'Message',
          assistant: 'An earlier answer',
          toolResult: `Result of ${m.toolName}`,
        } as Record<string, string>
      )[m.role] ?? m.role;
    if (m.step) return `<p>${safe(who)}: <a href="#s${m.step}">step ${m.step}</a></p>`;
    const more = Object.entries({
      Sections: m.sections,
      'Tools it can use': m.toolsAdded,
      'Tools taken away': m.toolsRemoved,
    }).filter(([, v]) => v);
    return `<h4>${safe(who)}</h4>${typeof m.content === 'string' ? box(m.content) : await each(m.content ?? [], block)}${more.map(([title, v]) => `<details class="in"><summary>${title}</summary>${box(written(v))}</details>`).join('')}`;
  };

  const part = async (steps: Step[], which: number): Promise<string> => {
    const answers = new Map(steps.flatMap((s) => (s.type === 'answer' ? [[s.to, s] as const] : [])));
    const start = steps[0]!,
      zero = Date.parse(start.at),
      whole = Math.max(1, Date.parse(steps.at(-1)!.at) - zero);
    const lanes = new Map<string, string>(),
      rows: string[] = [];
    let spent = 0;
    for (const s of steps) {
      if (s.type === 'start' || s.type === 'answer') continue;
      const answer = s.type === 'request' ? answers.get(s.n) : undefined;
      const seconds = s.type === 'request' ? (answer?.seconds ?? 0) : 'seconds' in s ? s.seconds : 0;
      const from = Math.max(0, Date.parse(s.at) - zero - (s.type === 'request' ? 0 : seconds * 1000));
      const wrong =
        s.type === 'request'
          ? !answer || !!answer.error
          : s.type === 'tool'
            ? s.failed
            : s.type === 'check'
              ? !s.passed
              : false;
      const lane = s.type === 'request' ? s.purpose : s.type === 'tool' ? 'tools' : 'checks';
      const [title, facts, body] =
        s.type === 'request'
          ? await asked(s, answer)
          : s.type === 'tool'
            ? ([
                `${s.tool} ${short(about(s.input))}`,
                [secs(s.seconds), s.failed ? 'failed' : ''],
                `${s.ran ? '' : '<p>It was refused before it ran.</p>'}<h3>Input</h3>${values(s.input)}<h3>Output</h3>${await each(s.output, block)}`,
              ] as const)
            : s.type === 'check'
              ? ([
                  `${s.final ? 'Final check' : 'Check'} ${s.passed ? 'passed' : `failed: ${short(s.problems[0] ?? '')}`}`,
                  [secs(s.seconds), s.repeated ? 'not run again' : ''],
                  `<p>Ran: ${safe(s.ran.join(', ') || 'nothing')}</p>${s.problems.map(box).join('')}${await each(s.pictures, (p) => picture(p, p.of))}`,
                ] as const)
              : ([
                  `The end: ${s.outcome}`,
                  [`$${s.usd.toFixed(3)}`],
                  box(s.message || 'Nothing more was said.'),
                ] as const);
      spent += answer?.usd ?? 0;
      if (s.type !== 'outcome')
        lanes.set(
          lane,
          `${lanes.get(lane) ?? ''}<a href="#s${s.n}"${wrong ? ' class="wrong"' : ''} style="left:${((from / whole) * 100).toFixed(3)}%;width:${((seconds * 100_000) / whole).toFixed(3)}%" title="${safe(`${s.n}. ${title}`)}" aria-label="${safe(`Step ${s.n}: ${title}`)}"></a>`,
        );
      rows.push(
        `<details class="step"><summary><span class="at">${clock(from)}</span><span class="what${wrong ? ' wrong' : ''}"><b>${s.n}</b> ${safe(title)}</span><span class="facts">${facts.filter(Boolean).map(safe).join(' · ')}</span></summary><div class="body" id="s${s.n}">${body}</div></details>`,
      );
    }
    return `<section><h2>${tries.length > 1 ? `${start.type === 'start' && start.kind === 'studio' ? 'Part' : 'Try'} ${which + 1} of ${tries.length}` : 'Step by step'}</h2>${start.type === 'start' ? setup(start) : ''}
<p class="soft">${clock(whole)} minutes, $${spent.toFixed(3)}. ${steps.at(-1)!.type === 'outcome' ? '' : '<b>It broke off here, so there is no end.</b> '}Each bar is a step. Red is one that failed.</p>
<div class="lanes">${[...lanes]
      .sort(([a], [b]) => Number(OURS.has(a)) - Number(OURS.has(b)))
      .map(([lane, bars]) => `<span>${safe(lane)}</span><div>${bars}</div>`)
      .join('')}</div>${rows.join('\n')}</section>`;
  };

  const asked = async (r: RequestStep, a?: AnswerStep): Promise<readonly [string, string[], string]> => {
    const words = a?.content.flatMap((b) => (b.type === 'text' ? [b.text] : [])).join(' ') ?? '',
      called = a?.content.flatMap((b) => (b.type === 'toolCall' ? [b.name] : [])).join(', ');
    // The calls come first, because long words would hide them.
    const did = !a
      ? 'no answer was written down'
      : a.error
        ? `failed: ${a.error}`
        : [called && `calls ${called}`, words && `“${words}”`].filter(Boolean).join(' and says ') || 'an empty answer';
    const t = a?.tokens;
    return [
      `AI, ${r.purpose}${r.again ? ', asked again' : ''}: ${short(did)}`,
      a ? [secs(a.seconds), `$${a.usd.toFixed(3)}`] : [],
      `<p class="soft">${safe(r.model)}, thinking ${safe(r.settings.thinking)}, at most ${r.settings.maxReply} tokens in the answer. Conversation ${r.conversation}.${t ? ` Read ${tokens(t.input)} new, ${tokens(t.cached)} from the cache and ${tokens(t.stored)} into the cache. Wrote ${tokens(t.output)}${t.thinking === undefined ? '' : `, ${tokens(t.thinking)} of it reasoning`}.` : ''}${a ? ` It ended with "${safe(a.stop)}". HTTP ${safe(a.statuses.join(', ') || 'status unknown')}.` : ''}</p>
<h3>Sent${r.kept ? `, after the ${r.kept} messages before` : ''}${r.dropped ? `. ${r.dropped} earlier ones were taken out` : ''}</h3>${await each(r.messages, message)}<h3>Answer</h3>${a ? `${a.error ? box(a.error) : ''}${(await each(a.content, block)) || '<p class="soft">Nothing.</p>'}` : '<p>None was written down. The program ended before it came.</p>'}`,
    ];
  };

  const sections: string[] = [];
  for (const [i, steps] of tries.entries()) sections.push(await part(steps, i));
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"><meta name="viewport" content="width=device-width"><title>Trace of ${safe(name)}</title><style>${css}
*{box-sizing:border-box}body{max-width:1080px;margin:0 auto;padding:32px 24px 80px;background:var(--board);color:var(--ink);font:var(--type-body)}h1{font:var(--type-title);overflow-wrap:anywhere}h2{font:var(--type-heading);margin:0 0 8px}h3{font:600 1rem/1.5 var(--font);margin:20px 0 4px}h4{font:var(--type-support);color:var(--ink-soft);margin:12px 0 4px}p{margin:8px 0;overflow-wrap:anywhere}a{color:var(--draft-text)}
section{margin:28px 0;padding:24px;border-radius:var(--radius-sheet);background:var(--sheet)}.soft{color:var(--ink-soft)}.wrong{color:var(--danger)}
pre{margin:4px 0;padding:12px;max-height:420px;overflow:auto;background:var(--sheet-inset);border-radius:8px;font:0.8125rem/1.5 ui-monospace,monospace;white-space:pre-wrap;overflow-wrap:anywhere;unicode-bidi:plaintext}
.lanes{display:grid;grid-template-columns:max-content 1fr;gap:6px 16px;margin:20px 0;font:var(--type-support)}.lanes div{position:relative;height:20px;background:var(--sheet-inset)}.lanes a{position:absolute;top:0;bottom:0;min-width:3px;background:var(--draft-line);border-right:1px solid var(--sheet)}.lanes a.wrong{background:var(--danger)}
.step{border-top:1px solid var(--line)}.step>summary{display:grid;grid-template-columns:48px 1fr auto;gap:4px 12px;padding:10px 0;cursor:pointer;list-style:none;font-variant-numeric:tabular-nums}.step>summary::-webkit-details-marker{display:none}.step>summary:hover .what{text-decoration:underline}.step[open]>summary .what{font-weight:600}.at,.facts{color:var(--ink-soft)}.what{overflow-wrap:anywhere;min-width:0}.body{padding:0 0 20px 60px;scroll-margin-top:64px}.in{margin:8px 0}.in summary{cursor:pointer}
a:focus-visible,summary:focus-visible{outline:2px solid var(--draft-line);outline-offset:2px}figure{display:inline-block;margin:8px 16px 8px 0;vertical-align:top;font:var(--type-support)}img{display:block;max-width:min(280px,100%);border:1px solid var(--line);border-radius:14px}
@media(max-width:600px){body{padding:16px 12px 48px}section{padding:16px}.step>summary{grid-template-columns:40px 1fr}.facts{grid-column:2}.body{padding-left:0}}</style></head><body>
<h1>Trace of ${safe(name)}</h1>${summary.map((l) => `<p>${safe(l)}</p>`).join('')}${unread ? `<p class="wrong">${unread} ${unread === 1 ? 'line' : 'lines'} could not be read, because the program ended while writing.</p>` : ''}
${sections.join('\n')}</body></html>`;
}

function setup(s: StartStep): string {
  return `<p>${safe(s.at.slice(0, 16).replace('T', ' '))} UTC. ${Object.entries(s.models)
    .map(([who, model]) => `${safe(who)}: ${safe(model)}`)
    .join(', ')}. At most $${s.limitUsd}.</p>
<details class="in"><summary>What is needed to do it again</summary><p>Code ${safe(s.code.commit)}${s.code.changed ? ', <b>with changes that were not committed</b>' : ''}. Node ${safe(s.node)}. Trace format ${s.format}.</p>
${Object.entries(s.instructions)
  .map(([who, { sha256, file }]) => `<p>Instructions of the ${safe(who)}: ${safe(file)}, SHA-256 ${safe(sha256)}</p>`)
  .join('')}</details>`;
}

/** The part of a tool's input that says the most in one line. */
function about(input: unknown): string {
  const { path, say } = (input ?? {}) as { path?: unknown; say?: unknown };
  return typeof path === 'string' ? path : typeof say === 'string' ? say : '';
}
