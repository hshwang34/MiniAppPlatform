// What the build loop does when the model works badly: with the real Pi loop, our file tools and prepared replies.
// Nothing leaves this computer and nothing costs money. The checker is a stand-in that counts how often it ran.
import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { fauxAssistantMessage, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { fileTools } from '../src/agent/files.ts';
import { PiAgent } from '../src/agent/pi.ts';
import { Ai } from '../src/ai/ai.ts';
import { AppChecker } from '../src/check/checker.ts';
import type { Checked, Checker } from '../src/check/result.ts';
import { collect } from '../src/app/source.ts';
import type { RunOptions } from '../src/build/options.ts';
import { runBuilder } from '../src/build/run.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import type { Source } from '../src/app/source.ts';
import { call, standIn } from './fixtures.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const DONE = fauxAssistantMessage('All done.');
const PLAN = call('submit_plan', {
  decision: 'build',
  summary: 'A list.',
  assumptions: [],
  statements: ['a', 'b', 'c'],
});
const write = (content: string, path = 'src/App.tsx') => call('write_file', { path, content });
const pass = (source: Source): Checked => ({
  passed: true,
  problems: [],
  ran: ['rules'],
  shots: [{ name: 'home', png: new Uint8Array([1]) }],
  app: {
    source,
    web: new Map([['index.html', Buffer.from('built')]]),
    manifest: {} as never,
    description: {} as never,
  },
});

interface Told {
  role: string;
  content: string | { type: string; text?: string }[];
}
/** Every text the model was given in a request: what was said to it and what its tools answered. */
const told = (request: string) =>
  (JSON.parse(request) as Told[])
    .filter((m) => m.role !== 'assistant')
    .flatMap((m) => (typeof m.content === 'string' ? [m.content] : m.content.flatMap((c) => (c.text ? [c.text] : []))));

/**
 * Runs a whole build. The stand-in check passes everything, except an App.tsx that says "broken". Replies that are
 * left over mean the loop ended early, and a loop that asks for more than were prepared gets an error from the service.
 */
async function build(replies: FauxResponseStep[], options: Partial<RunOptions> = {}) {
  const faux = standIn();
  const sent: string[] = [];
  faux.setResponses(
    replies.map((step) => (context, ...rest) => {
      sent.push(JSON.stringify(context.messages));
      return typeof step === 'function' ? step(context, ...rest) : step;
    }),
  );
  let checks = 0;
  const checker: Checker = {
    async check(source) {
      checks++;
      return source.get('src/App.tsx')!.includes('broken')
        ? {
            passed: false,
            problems: [{ group: 'types', message: 'App.tsx is broken.' }],
            ran: ['rules', 'types'],
            shots: [],
          }
        : pass(source);
    },
  };
  const accepted: Source[] = [];
  const report = await runBuilder({
    guard: null,
    request: 'Make a list',
    agent: new PiAgent(new Ai(new Map([['one', 'secret-one']]), [faux.provider])),
    model: 'one/m',
    instructions: 'Be good',
    start: await template(),
    checker,
    widget: false,
    accept: async (app) => {
      accepted.push(app.source);
    },
    ...options,
  });
  return { report, accepted, sent, checks: () => checks, all: () => sent.flatMap(told) };
}

test('an app that is still what the build started from is never accepted', async () => {
  const blank = await build([PLAN, DONE, DONE, DONE]);
  assert.notEqual(blank.report.outcome, 'ready', 'the empty start passes every check, and is still not an app');
  assert.equal(blank.accepted.length, 0);
  assert.equal(blank.checks(), 0, 'there is nothing to check');
  assert.match(blank.all().join('\n'), /nothing .*changed/i, 'the model hears why');

  const start = withFiles(await template(), { 'src/App.tsx': 'the app the person has' });
  const same = await build([DONE, DONE, DONE], {
    start,
    hasEarlier: true,
    plan: { decision: 'build', summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] },
  });
  assert.notEqual(same.report.outcome, 'ready', 'a new version that is the old one');
  assert.match(same.report.message, /still works/);

  const late = await build([PLAN, DONE, write('made now'), DONE]);
  assert.equal(late.report.outcome, 'ready', 'after hearing it, the model can still make the app');
  assert.equal(late.accepted[0]!.get('src/App.tsx')!.toString(), 'made now');
});

test('a reply with nothing in it is asked for again, and does not count as finished', async () => {
  const { report, sent, checks } = await build([
    PLAN,
    fauxAssistantMessage(''),
    write('made'),
    call('check_app'),
    DONE,
  ]);
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(sent.length, 5);
  assert.match(told(sent[2]!).at(-1)!, /empty/i);
  assert.equal(checks(), 1);
});

test('replies that stay empty end the run without an app', async () => {
  const { report, sent, accepted } = await build([PLAN, ...Array(12).fill(fauxAssistantMessage(''))]);
  assert.equal(accepted.length, 0);
  assert.notEqual(report.outcome, 'ready');
  assert.ok(sent.length <= 8, `${sent.length} requests for nothing`);
});

test('a check of an app that has not changed since the last check is not run again', async () => {
  const { report, checks, sent } = await build([
    PLAN,
    write('broken'),
    call('check_app'),
    call('check_app'),
    call('check_app'),
    write('fine'),
    call('check_app'),
    DONE,
  ]);
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(checks(), 2, 'once for the broken app and once for the mended one');
  assert.match(told(sent[4]!).at(-1)!, /nothing .*changed since/i);
  assert.match(told(sent[4]!).at(-1)!, /App\.tsx is broken/, 'the problems are still named');
  assert.deepEqual(
    report.checks.map((c) => [c.final, c.passed]),
    [
      [false, false],
      [false, false],
      [false, false],
      [false, true],
      [true, true],
    ],
    'the report still lists every check that was asked for',
  );
});

test('the final check of an app that just passed uses that result', async () => {
  const { report, checks, accepted } = await build([PLAN, write('fine'), call('check_app'), DONE]);
  assert.equal(report.outcome, 'ready');
  assert.equal(checks(), 1);
  assert.equal(accepted.length, 1);
  const changed = await build([PLAN, write('fine'), call('check_app'), write('broken'), DONE, DONE, DONE]);
  assert.notEqual(changed.report.outcome, 'ready', 'a change after the last check is checked');
  assert.equal(changed.accepted.length, 0);
});

test('the same call that keeps failing is named as that, and then ends the run', async () => {
  const stuck = call('edit_file', { path: 'src/App.tsx', edits: [{ old: 'text that is not there', new: 'x' }] });
  const { report, sent, accepted } = await build([PLAN, write('made'), ...Array(20).fill(stuck)]);
  assert.equal(report.outcome, 'limit');
  assert.equal(accepted.length, 0, 'the run ended as stuck, so nothing is delivered');
  assert.ok(sent.length <= 8, `${sent.length} requests, of which most repeat one mistake`);
  assert.match(sent.at(-1)!, /same call/i);

  const varied = await build([
    PLAN,
    write('made'),
    stuck,
    stuck,
    call('read_file', { path: 'src/App.tsx' }),
    stuck,
    stuck,
    write('made again'),
    DONE,
  ]);
  assert.equal(varied.report.outcome, 'ready', 'a different call in between starts the count again');
});

test('a tool that does not exist is answered with the tools that do, and the run goes on', async () => {
  const { report, sent } = await build([PLAN, call('bash', { command: 'npm install left-pad' }), write('made'), DONE]);
  assert.equal(report.outcome, 'ready', report.message);
  const answer = told(sent[2]!).at(-1)!;
  assert.match(answer, /write_file/);
  assert.match(answer, /check_app/);
});

test('a file that is cut off is not saved, and the model is told to write less at once', async () => {
  const cut = fauxAssistantMessage([fauxToolCall('write_file', { path: 'src/App.tsx' } as never)], {
    stopReason: 'length',
  });
  const { report, sent, accepted } = await build([PLAN, cut, write('made'), DONE]);
  assert.equal(report.outcome, 'ready', report.message);
  assert.equal(accepted[0]!.get('src/App.tsx')!.toString(), 'made');
  assert.match(told(sent[2]!).join('\n'), /cut off/i);

  const half = fauxAssistantMessage([fauxToolCall('write_file', { path: 'src/App.tsx', content: 'half a file' })], {
    stopReason: 'length',
  });
  const looksWhole = await build([PLAN, half, DONE, DONE, DONE]);
  assert.notEqual(looksWhole.report.outcome, 'ready', 'a call that parses is still not run when its reply was cut off');
  assert.equal(looksWhole.accepted.length, 0);
  assert.match(looksWhole.all().join('\n'), /nothing of it was saved/);
});

test('files that are cut off again and again end the run', async () => {
  const cut = fauxAssistantMessage([fauxToolCall('write_file', { path: 'src/App.tsx' } as never)], {
    stopReason: 'length',
  });
  const { report, sent, accepted } = await build([PLAN, ...Array(20).fill(cut)]);
  assert.equal(accepted.length, 0);
  assert.equal(report.outcome, 'limit');
  assert.ok(sent.length <= 6, `${sent.length} requests, each paid for in full`);
});

test('a repair that changes nothing is told so, and the same problems are named as the same', async () => {
  const { report, sent, checks, accepted } = await build([
    PLAN,
    write('broken'),
    DONE,
    DONE,
    write('broken again'),
    DONE,
  ]);
  assert.equal(report.outcome, 'checks-failed');
  assert.equal(accepted.length, 0);
  assert.equal(
    checks(),
    3,
    'a final check always runs when the last one failed, because a check can fail once by chance',
  );
  assert.match(told(sent[3]!).at(-1)!, /App\.tsx is broken/);
  assert.match(told(sent[4]!).at(-1)!, /nothing .*changed/i);
  assert.match(told(sent[4]!).at(-1)!, /App\.tsx is broken/);
});

test('an edit that breaks an app the person has delivers nothing and says the old one still works', async () => {
  const start = withFiles(await template(), { 'src/App.tsx': 'the app the person has' });
  const plan = { decision: 'build' as const, summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] };
  const breaks = call('edit_file', { path: 'src/App.tsx', edits: [{ old: 'the app', new: 'the broken app' }] });
  const { report, accepted } = await build([breaks, call('check_app'), DONE, DONE, DONE], {
    start,
    hasEarlier: true,
    plan,
  });
  assert.equal(report.outcome, 'checks-failed');
  assert.equal(accepted.length, 0);
  assert.equal(report.decision!.stillWorks, 'The version you have now still works.');
});

test('the money running out in the middle delivers nothing, also when the app would pass', async () => {
  const { report, accepted, sent } = await build([PLAN, write('fine'), call('check_app'), DONE], {
    limits: { costUsd: 0.5001, reviewUsd: 0.5 },
  });
  assert.equal(report.outcome, 'limit');
  assert.equal(accepted.length, 0);
  assert.equal(sent.length, 0, 'a request that could pass the limit never leaves');
});

test('comments in a style file are left out when it is saved, so no check is spent on them', async (t) => {
  // In 13 real builds, 7 of the 31 checks that failed did so only because a .css file had a comment.
  const folder = await tempFolder(t);
  await mkdir(join(folder, 'src'));
  const [, , writeFile, editFile] = fileTools(folder);
  const saved = await writeFile!.run({
    path: 'src/a.css',
    content: '/* The list */\n.list { gap: 1rem; /* wide */ }\n',
  });
  assert.ok(!saved.isError);
  assert.match(saved.text, /without its comments/);
  assert.equal(await readFile(join(folder, 'src/a.css'), 'utf8'), '.list { gap: 1rem; }\n');
  const edited = await editFile!.run({ path: 'src/a.css', edits: [{ old: '.list', new: '.list, .rows /* all */' }] });
  assert.match(edited.text, /without its comments/);
  assert.equal(await readFile(join(folder, 'src/a.css'), 'utf8'), '.list, .rows { gap: 1rem; }\n');
  assert.equal((await writeFile!.run({ path: 'src/b.css', content: '.a { color: red }' })).text, 'Saved.');

  const open = await writeFile!.run({ path: 'src/c.css', content: '.a { color: red } /* never closed' });
  assert.ok(open.isError, 'what is left could still hide a rule');
  const code = await writeFile!.run({ path: 'src/App.tsx', content: '/* kept */ export const a = 1;' });
  assert.equal(code.text, 'Saved.');
  assert.equal(await readFile(join(folder, 'src/App.tsx'), 'utf8'), '/* kept */ export const a = 1;');
});

test('mistakes in app.json and in scenario.json are named in one check, not one after the other', async () => {
  // In those 13 builds, 11 failed checks were about one of these two files, and each named only the first.
  const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
  const app = JSON.parse(books.get('app.json')!.toString()) as { about?: string };
  delete app.about;
  const result = await new AppChecker({ identity: { id: 'dev.miniapp.made.books', versionCode: 1 } }).check(
    withFiles(books, { 'app.json': JSON.stringify(app), 'scenario.json': '{ "scenarios": "none" }' }),
    new AbortController().signal,
  );
  const problems = result.problems.map((p) => p.message).join('\n');
  assert.deepEqual(result.ran, ['rules']);
  assert.match(problems, /needs "about"/);
  assert.match(problems, /scenario\.json/);
});

test('a file that the agent may not change is put back before every check, and the model hears it when the check fails', async () => {
  const kept = new Map([['src/design.css', Buffer.from('.agreed { color: red; }\n')]]);
  const start = new Map([...(await template()), ...kept]);
  const seen: string[] = [];
  const checker: Checker = {
    async check(source) {
      seen.push(source.get('src/design.css')?.toString() ?? 'gone');
      return source.get('src/App.tsx')!.includes('broken')
        ? {
            passed: false,
            problems: [{ group: 'types', message: 'App.tsx is broken.' }],
            ran: ['rules', 'types'],
            shots: [],
          }
        : pass(source);
    },
  };
  const run = await build(
    [
      PLAN,
      write('.mine { color: blue; }\n', 'src/design.css'),
      write('broken'),
      call('check_app'),
      write('made now'),
      DONE,
    ],
    { start, kept, checker },
  );
  assert.equal(run.report.outcome, 'ready');
  assert.deepEqual([...new Set(seen)], ['.agreed { color: red; }\n'], 'no check ever saw another file');
  assert.equal(run.accepted[0]!.get('src/design.css')!.toString(), '.agreed { color: red; }\n');
  assert.match(run.all().join('\n'), /src\/design\.css was changed.*put back/s);
});

test('an app that passes everything except its listing is handed over after the repairs, with what the listing lacks', async () => {
  const checker: Checker = {
    async check(source) {
      return {
        ...pass(source),
        passed: false,
        problems: [{ group: 'listing', message: 'listing.json is missing.' }],
        ran: ['rules', 'listing'],
      };
    },
  };
  const run = await build([PLAN, write('made'), DONE, DONE, DONE], { checker });
  assert.equal(run.report.outcome, 'ready');
  assert.equal(run.accepted.length, 1, 'the person does not lose a working app');
  assert.deepEqual(run.report.unlisted, ['listing.json is missing.']);
  assert.equal(
    new Set(run.all().filter((text) => /final check found problems.*listing\.json is missing/s.test(text))).size,
    2,
    'the agent was asked to write it, as often as for any failed check',
  );
});

test('a listing that fails together with the app itself hands nothing over', async () => {
  const checker: Checker = {
    async check() {
      return {
        passed: false,
        problems: [
          { group: 'types', message: 'App.tsx is broken.' },
          { group: 'listing', message: 'listing.json is missing.' },
        ],
        ran: ['rules', 'types'],
        shots: [],
      };
    },
  };
  const run = await build([PLAN, write('made'), DONE, DONE, DONE], { checker });
  assert.equal(run.report.outcome, 'checks-failed');
  assert.equal(run.accepted.length, 0);
});

const UNLISTED: Checker = {
  async check(source) {
    if (source.get('src/App.tsx')!.includes('broken'))
      return {
        passed: false,
        problems: [{ group: 'types', message: 'App.tsx is broken.' }],
        ran: ['rules', 'types'],
        shots: [],
      };
    return {
      ...pass(source),
      passed: false,
      problems: [{ group: 'listing', message: 'listing.json is missing.' }],
      ran: ['rules', 'listing'],
    };
  },
};

test('an app that works is handed over without its listing when the repair of the listing ends badly', async () => {
  // The service fails in the repair round: no reply is prepared for it.
  const failed = await build([PLAN, write('made'), DONE], { checker: UNLISTED });
  assert.equal(failed.report.outcome, 'ready', failed.report.message);
  assert.deepEqual(failed.report.unlisted, ['listing.json is missing.']);
  assert.equal(failed.accepted.length, 1);
  // The repair breaks the app itself. What worked before it is what the person gets.
  const broke = await build([PLAN, write('made'), DONE, write('broken'), DONE, DONE], { checker: UNLISTED });
  assert.equal(broke.report.outcome, 'ready', broke.report.message);
  assert.equal(broke.accepted[0]!.get('src/App.tsx')!.toString(), 'made');
  assert.deepEqual(broke.report.unlisted, ['listing.json is missing.']);
});

test("the person's own stop hands nothing over, also when an app without a listing was ready", async () => {
  const stop = new AbortController();
  const run = await build(
    [
      PLAN,
      write('made'),
      DONE,
      () => {
        stop.abort();
        return DONE;
      },
    ],
    { checker: UNLISTED, signal: stop.signal },
  );
  assert.equal(run.report.outcome, 'stopped');
  assert.equal(run.accepted.length, 0);
});

test('a design file that was put back does not hide that only the listing is missing', async () => {
  const kept = new Map([['src/design.css', Buffer.from('.agreed { color: red; }\n')]]);
  const run = await build(
    [PLAN, write('.mine { color: blue; }\n', 'src/design.css'), write('made'), DONE, DONE, DONE],
    { start: new Map([...(await template()), ...kept]), kept, checker: UNLISTED },
  );
  assert.equal(run.report.outcome, 'ready', run.report.message);
  assert.deepEqual(run.report.unlisted, ['listing.json is missing.']);
  assert.equal(run.accepted[0]!.get('src/design.css')!.toString(), '.agreed { color: red; }\n');
});

test('the file tools refuse what is not part of the job', async (t) => {
  const folder = await tempFolder(t);
  await writeFile(join(folder, 'app.json'), '{}');
  const tools = fileTools(folder, (path) => path === 'scenario.json');
  const write = tools.find((tool) => tool.name === 'write_file')!;
  assert.ok(!(await write.run({ path: 'scenario.json', content: '{}' })).isError);
  assert.match((await write.run({ path: 'app.json', content: 'x' })).text, /not part of your job/);
  assert.match(
    (await tools.find((tool) => tool.name === 'edit_file')!.run({ path: 'app.json', edits: [{ old: '{', new: 'x' }] }))
      .text,
    /not part of your job/,
  );
  assert.equal(await readFile(join(folder, 'app.json'), 'utf8'), '{}');
});
