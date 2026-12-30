// Traces of the Studio's own work: real loops of the designer, the builder and the safety check with prepared replies.
// Nothing leaves this computer and nothing costs money.
import './everything.ts';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { existsSync } from 'node:fs';
import { chmod, cp, readdir, readFile, stat } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { fauxAssistantMessage, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { PiAgent } from '../src/agent/pi.ts';
import { Ai } from '../src/ai/ai.ts';
import type { Checker } from '../src/check/result.ts';
import { describeApp } from '../src/app/manifest.ts';
import { MockupChat } from '../src/mockup/chat.ts';
import { AiGuard } from '../src/safety/guard.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { Store } from '../src/service/store.ts';
import { Studio } from '../src/service/studio.ts';
import { Traces } from '../src/service/traces.ts';
import { readSteps } from '../src/trace/read.ts';
import type { AnswerStep, RequestStep, Step } from '../src/trace/trace.ts';
import { Versions } from '../src/deliver/versions.ts';
import { PNG, calls as call, standIn } from './fixtures.ts';
import { OWN_WIDGET, OWN_WORLD, tempFolder, template } from './helpers.ts';

after(() => closeSandbox());
const KEY = 'made-up-key-1234567890';
const DONE = fauxAssistantMessage('All done.');
const FINE = () => call(['answer', { why: 'A diary.', harm: 'none', danger: false }]);
const YEAR = {
  id: 'year',
  title: 'Year',
  html: '<main class="page"><h1 id="title">My year</h1><button id="today" data-go="day">Today</button></main>',
};
const DAY = {
  id: 'day',
  title: 'Day',
  html: '<main class="page"><h1 id="t">Today</h1><button id="back" data-go="year">Back</button></main>',
};
const LEARNED = [
  { about: 'for', text: 'A year of moods.' },
  { about: 'moment', text: 'In bed.' },
  { about: 'does', text: 'Pick one mood.' },
  { about: 'keeps', text: 'A mood a day.' },
  { about: 'feel', text: 'Calm.' },
];
const APP = {
  summary: 'A mood a day.',
  statements: ['One mood a day.', 'The year is one picture.', 'Moods can be changed.'],
  assumptions: [],
};
const SHOW = call([
  'show_mockups',
  {
    say: 'Here it is.',
    mockups: [{ name: 'One', design: 'A quilt.', css: '', screens: [YEAR, DAY], description: 'Plain.' }],
    learned: LEARNED,
  },
]);
const PROPOSE = call(['propose_build', { say: 'Good to go?', app: APP }]);
const app = (words: string): [string, object] => [
  'write_file',
  { path: 'src/App.tsx', content: `export function App() { return <p>${words}</p>; }` },
];
const BUILD = (): FauxResponseStep[] => [
  call(app(`wrong ${KEY}`), ['check_app', {}]),
  call(app('right'), ['check_app', {}]),
  DONE,
  call(['choose_world', OWN_WORLD], ['write_file', { path: 'src/Widget.tsx', content: OWN_WIDGET['src/Widget.tsx'] }]),
  DONE,
];

function service(replies: FauxResponseStep[]) {
  const faux = standIn();
  faux.setResponses(replies);
  return new Ai(new Map([['one', KEY]]), [faux.provider]);
}

async function studio(
  t: TestContext,
  replies: { designer: FauxResponseStep[]; builder?: FauxResponseStep[] },
  { traced = true, home }: { traced?: boolean; home?: string } = {},
) {
  home ??= await tempFolder(t);
  const said: string[] = [],
    store = await Store.open(join(home, 'studio')),
    versions = new Versions(join(home, 'apps'));
  const traces = traced
    ? new Traces({ models: { builder: 'one/m' }, instructions: { builder: 'Be good.' }, limitUsd: 5 }, (line) =>
        said.push(line),
      )
    : undefined;
  const heard = (ai: Ai, who: Parameters<Traces['watch']>[1]) => traces?.watch(ai, who) ?? ai;
  const designer = heard(service(replies.designer), 'designer');
  const checker = async (id: string): Promise<Checker> => ({
    async check(source) {
      if (!source.get('src/App.tsx')!.toString().includes('right'))
        return { passed: false, ran: ['types'], shots: [], problems: [{ group: 'types', message: 'Broken.' }] };
      const { app: description, manifest } = describeApp(source.get('app.json')!.toString(), { id, versionCode: 1 });
      return {
        passed: true,
        problems: [],
        ran: ['rules'],
        shots: [
          { name: 'First screen, light', png: PNG },
          { name: 'First screen, dark', png: PNG },
        ],
        app: {
          source,
          description: description!,
          manifest: manifest!,
          web: new Map([['index.html', Buffer.from('<p>x</p>')]]),
        },
      };
    },
  });
  const s = new Studio({
    store,
    versions,
    model: 'one/m',
    instructions: { design: '', build: 'Be good.' },
    template: await template(),
    checker,
    mostUsd: 5,
    agent: new PiAgent(heard(service(replies.builder ?? []), 'builder')),
    guard: new AiGuard(heard(service(Array.from({ length: 12 }, FINE)), 'safety check'), 'one/m', 0),
    designers: async (saved) =>
      new MockupChat({ ai: designer, model: 'one/m', instructions: 'Rules.', ...(saved ? { saved } : {}) }),
    sign: async () => {
      throw new Error('nothing is signed here');
    },
    log: (line) => said.push(line),
    ...(traces ? { traces } : {}),
  });
  t.after(() => s.close());
  const req = () => ({ requestId: `request-${randomUUID()}` });
  const wait = async (id: string) => {
    for (let i = 0; i < 1200; i++) {
      const e = store.get(id);
      if (!e.project.running) {
        await idle(id);
        return e;
      }
      await new Promise((r) => setTimeout(r, 25));
    }
    throw new Error('still running');
  };
  /** The page is written after the person has the result. */
  const idle = async (id: string) => {
    if (!traces) return;
    for (let i = 0; i < 400 && (await ends(id)) < 1; i++) await new Promise((r) => setTimeout(r, 25));
  };
  const folder = (id: string) => join(store.home(id), 'traces');
  const seen = new Map<string, number>();
  const ends = async (id: string) => {
    const now = said.filter((line) => line.startsWith('Trace: ') && line.includes(id)).length,
      more = now - (seen.get(id) ?? 0);
    if (more) seen.set(id, now);
    return more;
  };
  return {
    s,
    store,
    home,
    said,
    folder,
    async begin(text: string) {
      const { projectId } = await s.start({ ...req(), text } as never);
      await wait(projectId);
      return projectId;
    },
    async say(id: string, text: string) {
      await s.message(id, { ...req(), text } as never);
      return wait(id);
    },
    async build(id: string) {
      await s.ready(id, req() as never);
      await wait(id);
      await s.choose(id, { ...req(), eventId: store.get(id).project.openEventId!, choice: 'build' } as never);
      return wait(id);
    },
    steps: async (id: string, name: string) =>
      readSteps(await readFile(join(folder(id), `${name}.jsonl`), 'utf8')).steps,
  };
}
const only = <T extends Step>(list: Step[], type: T['type']) => list.filter((s): s is T => s.type === type);
const purposes = (list: Step[]) => [...new Set(only<RequestStep>(list, 'request').map((r) => r.purpose))];
const cost = (list: Step[]) => only<AnswerStep>(list, 'answer').reduce((sum, a) => sum + a.usd, 0);

test('a project has one trace of its design and one of each build, with every role and the whole cost', async (t) => {
  const s = await studio(t, { designer: [SHOW, PROPOSE], builder: BUILD() });
  const id = await s.begin('A mood a day, please');
  const done = await s.build(id);
  assert.equal(done.project.step, 'preview', s.said.join('\n'));
  assert.deepEqual((await readdir(s.folder(id))).filter((f) => /\.(jsonl|html)$/.test(f)).sort(), [
    'build-1.html',
    'build-1.jsonl',
    'design.html',
    'design.jsonl',
  ]);

  const design = await s.steps(id, 'design'),
    build = await s.steps(id, 'build-1');
  assert.deepEqual(purposes(design), ['safety check', 'designer']);
  assert.deepEqual(
    only(design, 'outcome').map((o) => (o as { outcome: string }).outcome),
    ['draft', 'proposal'],
    'a part for each round',
  );
  assert.deepEqual(purposes(build), ['safety check', 'first version', 'repair', 'last touches', 'widget']);
  assert.ok(only(build, 'tool').some((x) => (x as { tool: string }).tool === 'write_file'));
  assert.ok(only(build, 'check').some((c) => !(c as { passed: boolean }).passed));
  assert.equal((build.at(-1) as { outcome: string }).outcome, 'preview');
  assert.ok(Math.abs(cost(design) + cost(build) - done.work.totalUsd!) < 1e-6, 'nothing that was paid for is missing');

  const text = await readFile(join(s.folder(id), 'design.jsonl'), 'utf8');
  const heard = only<RequestStep>(design, 'request').filter(
    (r) => r.purpose === 'designer' && JSON.stringify(r.messages).includes('A mood a day, please'),
  );
  assert.equal(heard.length, 1, "the second round doesn't write the conversation again");
  assert.ok(
    ![text, await readFile(join(s.folder(id), 'build-1.jsonl'), 'utf8')].some((x) => x.includes(KEY)),
    'no key is kept',
  );
  assert.equal((await stat(join(s.folder(id), 'design.jsonl'))).mode & 0o777, 0o600);
  assert.match(await readFile(join(s.folder(id), 'design.html'), 'utf8'), /Part 2 of 2/);
});

test('two projects never share a trace', async (t) => {
  const s = await studio(t, { designer: [SHOW, SHOW, fauxAssistantMessage('A cup of tea.')] });
  const one = await s.begin('My secret garden'),
    two = await s.begin('My loud band');
  await s.say(one, 'More roses');
  const [a, b] = await Promise.all([one, two].map((id) => readFile(join(s.folder(id), 'design.jsonl'), 'utf8')));
  assert.ok(a!.includes('secret garden') && a!.includes('More roses') && !a!.includes('loud band'));
  assert.ok(b!.includes('loud band') && !b!.includes('secret garden') && !b!.includes('More roses'));
});

test('without being asked for, nothing is traced', async (t) => {
  const s = await studio(t, { designer: [SHOW] }, { traced: false });
  assert.ok(!existsSync(s.folder(await s.begin('A mood a day'))));
});

test('a trace that cannot be written never stops the work', async (t) => {
  const s = await studio(t, { designer: [SHOW, SHOW] });
  const id = await s.begin('A mood a day');
  await chmod(join(s.folder(id), 'design.jsonl'), 0o400);
  await s.say(id, 'Bluer');
  assert.equal(s.store.get(id).events.at(-1)!.type, 'draft');
  assert.ok(s.said.some((line) => /trace is not complete/.test(line)));
});

test('after a crash the steps until then have a page', async (t) => {
  const disk = await tempFolder(t);
  let home = '';
  const s = await studio(t, {
    designer: [SHOW, PROPOSE],
    builder: [
      call(app('wrong'), ['check_app', {}]),
      async () => {
        await cp(home, disk, { recursive: true });
        return DONE;
      },
      ...BUILD(),
    ],
  });
  home = s.home;
  const id = await s.begin('A mood a day');
  await s.build(id);
  const later = await studio(t, { designer: [] }, { home: disk });
  assert.ok(!existsSync(join(later.folder(id), 'build-1.html')));
  await later.s.resume();
  assert.match(await readFile(join(later.folder(id), 'build-1.html'), 'utf8'), /It broke off here/);
});
