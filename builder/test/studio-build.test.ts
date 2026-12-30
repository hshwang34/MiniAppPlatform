// From the agreed draft to the build, in the real Studio service: prepared replies stand in for the designer, a script
// for the build agent and a stand-in for the checks. Nothing leaves this computer.
import './everything.ts';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { cp, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import type { FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import { Ai } from '../src/ai/ai.ts';
import type { Checker } from '../src/check/result.ts';
import type { Agreed } from '../src/check/agreed.ts';
import { describeApp } from '../src/app/manifest.ts';
import { MockupChat } from '../src/mockup/chat.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { emit, Store, type Entry } from '../src/service/store.ts';
import { hashes, writeSource, type Source } from '../src/app/source.ts';
import { Studio } from '../src/service/studio.ts';
import { Versions } from '../src/deliver/versions.ts';
import { PNG, call, standIn } from './fixtures.ts';
import { forWidget, ownWidget, tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
type Act = (hands: Hands) => Promise<void>;
const DARK = Buffer.concat([PNG, Buffer.from([0])]);
const LISTING = {
  tagline: 'Mood diary',
  card: {
    purpose: 'Remember how each day felt',
    action: 'Pick one mood for today',
    keeps: 'One mood for each day',
    words: ['mood', 'feelings', 'diary', 'journal', 'how was my day', 'mood log', 'year in moods', 'emotions'],
  },
  wish: 'A diary with one mood for every day of the year',
  asks: [],
};
const APP = {
  summary: 'A mood a day.',
  statements: ['One mood a day.', 'The year is one picture.', 'Moods can be changed.'],
  assumptions: ['The week starts on Monday.'],
};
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
  { about: 'moment', text: 'In bed.', guess: true },
  { about: 'does', text: 'Pick one mood.' },
  { about: 'keeps', text: 'A mood a day.' },
  { about: 'feel', text: 'Calm.' },
];
const show = (more: object = {}, screens: object[] = [YEAR, DAY]) =>
  call('show_mockups', {
    say: 'Here it is.',
    mockups: [{ name: 'One', design: 'A quilt.', css: '', screens, description: 'Plain.' }],
    learned: LEARNED,
    ...more,
  });
const change = (from: string, t: string, more: object = {}) =>
  call('change_mockup', {
    from,
    say: `Now it says ${t}.`,
    parts: [{ screen: 'year', part: 'title', do: 'replace', html: `<h1 id="title">${t}</h1>` }],
    description: `${t}.`,
    ...more,
  });
const propose = (more: object = {}) =>
  call('propose_build', { say: 'Good to go?', ...(more && 'lines' in more ? {} : { app: APP }), ...more });

function talk(responses: FauxResponseStep[]) {
  const faux = standIn();
  faux.setResponses(responses);
  const ai = new Ai(new Map([['one', 'stand-in']]), [faux.provider]);
  return {
    faux,
    make: (saved?: string) =>
      new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', ...(saved ? { saved } : {}) }),
  };
}
async function studio(t: TestContext, responses: FauxResponseStep[], testsFirst = false) {
  let home = await tempFolder(t);
  let store = await Store.open(join(home, 'studio'));
  let versions = new Versions(join(home, 'apps'));
  const { make } = talk(responses);
  let act: Act = async (h) => {
    await h.write({ 'src/App.tsx': `export function App() { return <p>${randomUUID()}</p>; }` });
  };
  let widget: Act = ownWidget;
  const agent = new ScriptedAgent((job) => ({ act: (h) => (forWidget(job) ? widget(h) : act(h)) }));
  let fails: { group: 'scenario'; message: string }[] = [];
  let replaced: { scenario: string; because: string }[] = [];
  const checked: { agreed?: Agreed; said?: string[] }[] = [];
  const checker = async (id: string, _: number | null, agreed?: Agreed, said?: string[]): Promise<Checker> => (
    checked.push({ ...(agreed ? { agreed } : {}), ...(said ? { said } : {}) }),
    {
      async check(source) {
        const { app, manifest } = describeApp(source.get('app.json')!.toString(), {
          id,
          versionCode: ((await versions.latest(id))?.number ?? 0) + 1,
        });
        if (fails.length) return { passed: false, ran: ['scenario'], shots: [], problems: fails };
        return {
          passed: true,
          problems: [],
          ran: ['rules'],
          shots: [
            { name: 'First screen, light', png: PNG },
            { name: 'First screen, dark', png: DARK },
          ],
          app: {
            source,
            description: app!,
            manifest: manifest!,
            web: new Map([['index.html', Buffer.from(`<p>${randomUUID()}</p>`)]]),
          },
          ...(replaced.length ? { replaced } : {}),
        };
      },
    }
  );
  const start = await template();
  const open = () =>
    new Studio({
      guard: null,
      store,
      versions,
      agent,
      model: 'x',
      testsFirst,
      instructions: { design: '', build: '' },
      template: start,
      checker,
      designers: async (saved) => make(saved),
      sign: async (v) => {
        const f = join(home, `p${v.number}`);
        await writeFile(f, 'x');
        return f;
      },
    });
  let s = open();
  t.after(() => s.close());
  const wait = async (id: string) => {
    for (let i = 0; i < 600; i++) {
      const e = store.get(id);
      if (!e.project.running) return e;
      await new Promise((r) => setTimeout(r, 50));
    }
    throw new Error('still running');
  };
  let id = '';
  const req = () => ({ requestId: `request-${randomUUID()}` });
  return {
    get store() {
      return store;
    },
    get versions() {
      return versions;
    },
    agent,
    checked,
    /** The computer stops `after` something, such as a message that is still being answered, and starts again. */
    async restart(after: () => Promise<unknown>) {
      await after();
      await s.close();
      store = await Store.open(join(home, 'studio'));
      s = open();
      await s.resume();
      return wait(id);
    },
    /** The power goes after `after`: the next start finds the disk as it was then, and nothing had time to end well. */
    async crash(after: () => Promise<unknown>) {
      await after();
      const disk = await tempFolder(t),
        old = s;
      await cp(home, disk, { recursive: true });
      await old.close();
      home = disk;
      store = await Store.open(join(home, 'studio'));
      versions = new Versions(join(home, 'apps'));
      s = open();
      await s.resume();
      return wait(id);
    },
    async cancel() {
      await s.cancel(id, req());
      return wait(id);
    },
    async start(what: 'say' | 'build', text = '') {
      await (what === 'say'
        ? s.message(id, { ...req(), text } as never)
        : s.choose(id, { ...req(), eventId: store.get(id).project.openEventId!, choice: 'build' } as never));
    },
    set act(v: Act) {
      act = v;
    },
    set widget(v: Act) {
      widget = v;
    },
    set fails(v: typeof fails) {
      fails = v;
    },
    set replaced(v: typeof replaced) {
      replaced = v;
    },
    async say(text: string, about?: { version: string }) {
      if (id) await s.message(id, { ...req(), text, ...(about ? { about } : {}) } as never);
      else id = (await s.start({ ...req(), text } as never)).projectId;
      return wait(id);
    },
    async sayAndCancel(text: string) {
      await s.message(id, { ...req(), text } as never);
      await new Promise((r) => setTimeout(r, 20));
      await s.cancel(id, req());
      return wait(id);
    },
    async ready(version?: string) {
      await s.ready(id, { ...req(), ...(version ? { version } : {}) } as never);
      return wait(id);
    },
    async pickOnly(choice: string) {
      await s.choose(id, { ...req(), eventId: store.get(id).project.openEventId!, choice } as never);
    },
    async pick(choice: string) {
      await s.choose(id, { ...req(), eventId: store.get(id).project.openEventId!, choice } as never);
      return wait(id);
    },
  };
}

test('the agreed design reaches the finished app unchanged, whatever the agent writes into its file', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.act = async (h) => {
    await h.write({
      'src/design.css': '.page{color:red}',
      'src/App.tsx': 'export function App() { return <p>Made</p>; }',
    });
  };
  await s.say('A mood a day');
  await s.ready();
  assert.equal((await s.pick('build')).project.step, 'preview');
  const done = await s.pick('approve');
  const made = await s.versions.read(done.project.appId!, 1);
  assert.match(made.source.get('src/design.css')!.toString(), /\.tile/);
});

test('a build from an agreed plan can still say that a part is not possible, and the person is asked', async (t) => {
  const s = await studio(t, [
    show({
      app: {
        ...APP,
        statements: ['It sends you a notification every evening at 9.', 'One mood a day.', 'The year is one picture.'],
      },
    }),
    propose(),
  ]);
  s.act = async (h) => {
    await h.call('not_possible', {
      reason: "A mini-app can't send notifications.",
      summary: 'The same, and the assistant can remind you when you ask it.',
      statements: ['One mood a day.', 'The year is one picture.', 'You can ask the assistant for a reminder.'],
    });
  };
  await s.say('Remind me every evening');
  await s.ready();
  const asked = await s.pick('build');
  assert.ok(
    s.agent.jobs[0]!.tools.some((x) => x.name === 'not_possible'),
    'the builder has a way to say it',
  );
  const question = asked.events.at(-1)!;
  assert.ok(
    question.type === 'question' &&
      question.problem === "A mini-app can't send notifications." &&
      question.question === 'Shall I make this instead?',
  );
  assert.ok(
    asked.events.some((e) => e.type === 'plan' && e.statements.includes('You can ask the assistant for a reminder.')),
    'what is offered instead is shown',
  );
  assert.equal(asked.project.appId ?? null, null, 'nothing was made');
  s.act = async (h) => {
    await h.call('submit_plan', { decision: 'build', summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] });
    await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }' });
  };
  assert.equal((await s.pick('yes')).project.step, 'preview');
  assert.match(
    s.agent.jobs.findLast((job) => !forWidget(job))!.request,
    /They agreed to this instead: The same, and the assistant can remind you/,
  );
});

test('what the person agreed the app uses stays through another version, and the preview names it from the manifest', async (t) => {
  const uses = { blocks: [{ name: 'health', operations: ['sleep'], days: 30 }] };
  const s = await studio(t, [show(), propose({ app: { ...APP, uses } })]);
  const app = (...access: object[]) => ({
    'app.json': JSON.stringify({ name: 'Nights', access, dataTypes: [], tools: [], examples: {} }),
    'src/App.tsx': `export function App() { return <p>${access.length}</p>; }`,
  });
  const sleep = { capability: 'block', ...uses.blocks[0], reason: 'Shows your nights.' };
  s.act = async (h) => {
    await h.call('not_possible', { reason: "It can't.", summary: 'Only the nights.', statements: ['a', 'b', 'c'] });
  };
  await s.say('My sleep');
  await s.ready();
  const asked = await s.pick('build');
  assert.ok(
    asked.events.some((e) => e.type === 'plan' && /^Only the nights\. Uses your sleep \(30 days\)\.$/.test(e.summary)),
    'the person reads it before they say yes',
  );
  // The first try asks for more, and fails. That doesn't make it agreed for the next one.
  s.act = async (h) => {
    if (h.job.tools.some((x) => x.name === 'submit_plan'))
      await h.call('submit_plan', { decision: 'build', summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] });
    await h.write(app(sleep, { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'More.' }));
  };
  assert.equal((await s.pick('yes')).events.at(-1)!.type, 'question');
  assert.equal((await s.pick('fix-1')).events.at(-1)!.type, 'question');
  s.act = async (h) => {
    await h.write(app(sleep));
  };
  const shown = (await s.pick('fix-1')).events.at(-1)!;
  assert.ok(shown.type === 'preview', JSON.stringify(shown));
  assert.deepEqual(shown.uses, ['your sleep (30 days)']);
});

test('what a change does away with is said to the person before they approve it', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.replaced = [{ scenario: 'A full shelf', because: 'They asked for a screen\u202e without numbers.' }];
  await s.say('A mood a day');
  await s.ready();
  const shown = (await s.pick('build')).events;
  const told = shown.findLast((e) => e.type === 'said' && e.from === 'agent' && e.text.includes('no longer'))!;
  assert.ok(
    told.type === 'said' &&
      /no longer does this: A full shelf\. They asked for a screen without numbers\./.test(told.text),
    JSON.stringify(told),
  );
  assert.ok(
    shown.indexOf(told) < shown.findLastIndex((e) => e.type === 'preview'),
    'before the preview, which stays the open question',
  );
  assert.equal(shown.at(-1)!.type, 'preview');
});

test('the preview shows the tagline, and the approved version keeps its listing and the pictures of its first screen', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.act = async (h) => {
    await h.write({
      'src/App.tsx': 'export function App() { return <p>Made</p>; }',
      'listing.json': JSON.stringify(LISTING),
    });
  };
  await s.say('A mood a day');
  await s.ready();
  const { events } = await s.pick('build');
  const preview = events.at(-1)!;
  assert.ok(preview.type === 'preview' && preview.tagline === 'Mood diary', JSON.stringify(preview));
  const { project } = await s.pick('approve');
  const version = (await s.versions.latest(project.appId!))!;
  assert.deepEqual(version.listing, LISTING);
  const pictures = await s.versions.pictures(version);
  assert.ok(
    pictures.light?.equals(PNG) && pictures.dark?.equals(DARK),
    'the pictures the checks took of exactly this version',
  );
});

test('an app whose listing is not complete is still shown for approval, says so, and can be completed later without a build', async (t) => {
  const s = await studio(t, [show(), propose()]);
  let built = 0;
  s.act = async (h) => {
    built++;
    await h.write({
      'src/App.tsx': 'export function App() { return <p>Made</p>; }',
      'listing.json': JSON.stringify({ ...LISTING, tagline: 'New app' }),
    });
  };
  await s.say('A mood a day');
  await s.ready();
  const { events } = await s.pick('build');
  const preview = events.at(-1)!;
  assert.ok(
    preview.type === 'preview' && preview.tagline === undefined,
    'a listing with a problem is never shown in part',
  );
  const told = events.findLast((e) => e.type === 'said' && e.from === 'agent')!;
  assert.ok(told.type === 'said' && /app works.*Playground.*tagline/s.test(told.text), JSON.stringify(told));
  const { project } = await s.pick('approve');
  const id = project.appId!;
  assert.equal((await s.versions.latest(id))!.listing, undefined);

  const builds = built;
  assert.match(
    (await s.versions.complete(id, 1, JSON.stringify({ ...LISTING, tagline: '' }), [])).problems.join('\n'),
    /tagline is empty/,
  );
  assert.equal((await s.versions.latest(id))!.listing, undefined, 'a wrong listing is not kept');
  assert.deepEqual((await s.versions.complete(id, 1, JSON.stringify(LISTING), ['A mood a day'])).problems, []);
  assert.deepEqual((await s.versions.latest(id))!.listing, LISTING);
  assert.match(
    (await s.versions.complete(id, 1, JSON.stringify({ ...LISTING, tagline: 'Other' }), [])).problems.join('\n'),
    /already has its listing/,
  );
  assert.equal(built, builds, 'nothing was built for it');
});

test('a change keeps the listing where it is still true, and each version keeps its own', async (t) => {
  const s = await studio(t, [show(), propose(), show(), propose(), show(), propose()]);
  const build = async (text: string, files: Record<string, string>) => {
    s.act = async (h) => {
      await h.write(files);
    };
    await s.say(text);
    await s.ready();
    await s.pick('build');
    return (await s.pick('approve')).project;
  };
  const first = await build('A mood a day', {
    'src/App.tsx': 'export function App() { return <p>One</p>; }',
    'listing.json': JSON.stringify(LISTING),
  });
  // The agent starts from the app as it is, listing included, and here changes only the screen.
  await build('Larger letters please', { 'src/App.tsx': 'export function App() { return <p>Two</p>; }' });
  const renamed = { ...LISTING, tagline: 'Feelings log' };
  const third = await build('Call it a feelings log', {
    'src/App.tsx': 'export function App() { return <p>Three</p>; }',
    'listing.json': JSON.stringify(renamed),
  });
  assert.equal(third.version, 3);
  const read = async (number: number) => (await s.versions.read(first.appId!, number)).listing;
  assert.deepEqual([await read(1), await read(2), await read(3)], [LISTING, LISTING, renamed]);
});

const FAILS = [
  {
    group: 'scenario' as const,
    message: '"The year is one picture" at 2026-07-15 08:00 in Auckland: step 1 (tap): There is no button.',
  },
];

test('"Leave that part out" takes the part out of what must be true, and the preview says what is missing', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.fails = FAILS;
  await s.say('A mood a day');
  await s.ready();
  const asked = (await s.pick('build')).events.at(-1)!;
  assert.ok(asked.type === 'question' && asked.choices[1]!.label === 'Leave that part out', JSON.stringify(asked));
  s.fails = [];
  const { events } = await s.pick('fix-2');
  const request = s.agent.jobs.findLast((job) => !forWidget(job))!.request;
  assert.ok(!/Must be true: The year is one picture/.test(request), 'the part is no longer asked for');
  assert.match(request, /Must be true: One mood a day/, 'the rest still is');
  assert.match(request, /leave out.*The year is one picture/is, 'and the builder is told to take it out');
  const told = events
    .filter((e) => e.type === 'said' && e.from === 'agent')
    .map((e) => (e.type === 'said' ? e.text : ''));
  assert.equal(
    told.filter((text) => /^Left out, as you chose: The year is one picture\.$/.test(text)).length,
    1,
    JSON.stringify(told),
  );
  assert.equal(events.at(-1)!.type, 'preview');
});

test('the same failure after "Try again" is not asked the same way a second time', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.fails = FAILS;
  await s.say('A mood a day');
  await s.ready();
  const first = (await s.pick('build')).events.at(-1)!;
  assert.ok(first.type === 'question' && first.choices[0]!.label === 'Try again');
  const second = (await s.pick('fix-1')).events.at(-1)!;
  assert.ok(second.type === 'question', JSON.stringify(second));
  assert.ok(
    !second.choices.some((c) => c.label === 'Try again'),
    'the way that just failed twice is not offered a third time',
  );
  assert.match(second.problem, /still/i);
  assert.deepEqual(
    second.choices.map((c) => c.label),
    ['Leave that part out', 'Leave the app as it is'],
  );
  // Another failure is a new question, and may be tried again.
  s.fails = [
    {
      group: 'scenario',
      message: '"Moods can be changed" at 2026-07-15 08:00 in Auckland: step 2 (tap): There is no button.',
    },
  ];
  const other = (await s.pick('fix-1')).events.at(-1)!;
  assert.ok(other.type === 'question' && other.choices[0]!.label === 'Try again', JSON.stringify(other));
});

// From here on: what the designer's side and the builder's side only do right together.
const until = async (yes: () => boolean) => {
  for (let i = 0; i < 400 && !yes(); i++) await new Promise((r) => setTimeout(r, 25));
  assert.ok(yes(), 'it came that far');
};

test('the checks get the screens that were agreed to, and every word the person wrote, also about a draft they left', async (t) => {
  const s = await studio(t, [show(), change('v1', 'With streaks'), propose()]);
  await s.say('A mood a day');
  await s.say('Add streaks');
  await s.ready('v1');
  await s.pick('build');
  const { agreed, said } = s.checked.at(-1)!;
  assert.match(agreed!.html!, /<!-- Screen "year": Year -->[\s\S]*My year[\s\S]*<!-- Screen "day": Day -->/);
  assert.ok(!agreed!.html!.includes('With streaks') && agreed!.css.includes('.tile'));
  assert.deepEqual(said, ['A mood a day', 'Add streaks'], 'a listing may repeat none of it');
  assert.ok(!s.agent.jobs[0]!.request.includes('streaks'), 'and the builder is not asked for what was left behind');
});

test('a new agreement takes the place of a part that was left out and of what was agreed instead', async (t) => {
  const s = await studio(t, [show(), propose(), change('v1', 'My calm year'), propose()]);
  s.fails = FAILS;
  await s.say('A mood a day');
  await s.ready();
  await s.pick('build');
  s.act = async (h) => {
    if (h.job.tools.some((x) => x.name === 'not_possible'))
      await h.call('not_possible', {
        reason: "It can't.",
        summary: 'Only a list.',
        statements: ['A list.', 'One mood a day.', 'Moods stay.'],
      });
  };
  const asked = await s.pick('fix-2');
  assert.equal(asked.events.at(-1)!.type, 'question');
  s.act = async (h) => {
    if (h.job.tools.some((x) => x.name === 'submit_plan'))
      await h.call('submit_plan', { decision: 'build', summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] });
  };
  assert.equal((await s.pick('yes')).events.at(-1)!.type, 'question', 'that build fails too');
  await s.say('A calmer title, and do keep the picture of the year');
  await s.ready();
  s.fails = [];
  s.act = async (h) => {
    await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }' });
  };
  const { events } = await s.pick('build');
  assert.equal(events.at(-1)!.type, 'preview');
  const { request } = s.agent.jobs.findLast((job) => !forWidget(job))!;
  assert.match(request, /A mood a day[\s\S]*do keep the picture of the year/, 'the talk is still there');
  assert.match(request, /Must be true: The year is one picture/);
  assert.ok(!/leave out|agreed to this instead|The person chose/.test(request), request);
  assert.match(s.checked.at(-1)!.agreed!.html ?? '', /My calm year/, 'the checks hold the app to the new draft');
  assert.ok(!events.some((e) => e.type === 'said' && /^Left out/.test(e.text)));
});

test('approving the app that was checked before a failed change keeps what that app was made from', async (t) => {
  const s = await studio(t, [
    show(),
    change('v1', 'My calm year'),
    propose(),
    propose(),
    change('v2', 'My calmest year'),
    propose({ changes: ['The title is calmer.'] }),
  ]);
  await s.say('A mood a day');
  await s.say('A calmer title');
  await s.ready();
  assert.equal((await s.pick('build')).project.step, 'preview');
  // They try the older draft, which can't be built, and take the app they already have.
  s.fails = FAILS;
  await s.ready('v1');
  await s.pick('build');
  await s.pick('fix-1');
  const given = await s.pick('fix-2');
  assert.equal(given.project.step, 'preview', 'the app of the second draft waits again');
  const done = await s.pick('approve');
  assert.equal(done.project.step, 'ready');
  const kept = await readFile(join(s.store.home(done.project.id), 'conversation.json'), 'utf8').then(
    (text) => JSON.parse(text) as { built: { from: string; number: number } },
  );
  assert.deepEqual([kept.built.from, kept.built.number], ['v2', 1]);
});

test('a restart while the designer works keeps what the person just said', async (t) => {
  let heard = '';
  const slow: FauxResponseStep = async () => {
    await new Promise((r) => setTimeout(r, 1500));
    return change('v1', 'Lost');
  };
  const s = await studio(t, [
    show(),
    slow,
    (c) => {
      heard = JSON.stringify(c.messages.at(-1));
      return change('v1', 'My calm year');
    },
    propose(),
  ]);
  await s.say('A mood a day');
  const { events } = await s.restart(async () => {
    await s.start('say', 'A calmer title');
    await new Promise((r) => setTimeout(r, 300));
  });
  const last = events.at(-1)!;
  assert.ok(last.type === 'stopped' && last.reason === 'interrupted', JSON.stringify(last));
  await s.say('Go on');
  assert.match(heard, /A calmer title[\s\S]*Go on/);
  await s.ready();
  await s.pick('build');
  assert.match(s.agent.jobs[0]!.request, /A mood a day[\s\S]*A calmer title[\s\S]*Go on/);
});

test('a restart in the middle of a build keeps the talk, and the same draft can be built again', async (t) => {
  const s = await studio(t, [show(), propose(), propose()]);
  s.act = () => new Promise(() => {});
  await s.say('A mood a day');
  await s.ready();
  const { events, project } = await s.restart(async () => {
    await s.start('build');
    await until(() => s.agent.jobs.length === 1);
  });
  const last = events.at(-1)!;
  assert.ok(
    last.type === 'question' && last.choices.map((c) => c.label).join() === 'Try again' && project.draft === 'v1',
    JSON.stringify(last),
  );
  s.act = async (h) => {
    await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }' });
  };
  await s.ready();
  assert.equal((await s.pick('build')).project.step, 'preview');
  assert.equal(s.agent.jobs[1]!.request, s.agent.jobs[0]!.request, 'nothing is lost, and nothing is asked twice');
});

test('the listing that was approved with the preview is kept, whatever the person writes before they approve the app', async (t) => {
  const s = await studio(t, [show(), propose(), propose()]);
  s.act = async (h) => {
    await h.write({
      'src/App.tsx': 'export function App() { return <p>Made</p>; }',
      'listing.json': JSON.stringify(LISTING),
    });
  };
  await s.say('A mood a day');
  await s.ready();
  assert.equal((await s.pick('build')).events.at(-1)!.type, 'preview');
  // They ask for a change in words that the listing happens to hold, give it up, and take the app they were shown.
  s.fails = FAILS;
  assert.equal((await s.say('Could it help me remember how each day felt')).events.at(-1)!.type, 'proposal');
  await s.pick('build');
  await s.pick('fix-1');
  assert.equal((await s.pick('fix-2')).project.step, 'preview');
  const { project } = await s.pick('approve');
  assert.deepEqual((await s.versions.latest(project.appId!))!.listing, LISTING);
});

test('a part that was left out is forgotten when the change is given up, and when the person writes something new', async (t) => {
  const s = await studio(t, [
    show(),
    propose(),
    change('v1', 'My calm year'),
    propose(),
    change('v2', 'My calmest year'),
  ]);
  await s.say('A mood a day');
  await s.ready();
  assert.equal((await s.pick('build')).events.at(-1)!.type, 'preview');
  s.fails = FAILS;
  await s.say('A calmer title');
  await s.ready();
  await s.pick('build');
  assert.deepEqual(
    (await s.pick('fix-2')).work.left,
    ['The year is one picture'],
    'left out, and the build failed again',
  );
  // Written now, the next words are about something else.
  assert.equal((await s.say('An even calmer title')).work.left, undefined);

  const other = await studio(t, [show(), propose(), propose()]);
  await other.say('A mood a day');
  await other.ready();
  await other.pick('build');
  other.fails = FAILS;
  await other.say('A calmer title');
  await other.pick('build');
  await other.pick('fix-2');
  await other.pick('fix-1');
  const given = await other.pick('fix-2');
  assert.equal(given.project.step, 'preview', 'the change was given up');
  assert.equal(given.work.left, undefined);
});

test('an unfinished listing is not said to be something that can be added later', async (t) => {
  const s = await studio(t, [show(), propose()]);
  await s.say('A mood a day');
  await s.ready();
  const { events } = await s.pick('build');
  const told = events
    .filter((e) => e.type === 'said' && e.from === 'agent')
    .map((e) => (e.type === 'said' ? e.text : ''))
    .find((text) => /Playground is not finished/.test(text));
  assert.ok(told, 'the person hears that the listing is missing');
  assert.ok(!/later/.test(told), told);
});

const HALF = {
  'src/App.tsx': 'export function App() { return <p>Half</p>; }',
  'src/half.css': '/* a comment, which is not allowed */',
};
const WHOLE = { 'src/App.tsx': 'export function App() { return <p>Whole</p>; }', 'src/half.css': '' };
/** What the agent found in its folder when it was asked to build. */
const found = (h: Hands) => readFile(join(h.job.folder, 'src/App.tsx'), 'utf8');
/** One scenario for each statement that the person agreed to. */
const testsOf = (s: { store: Store }) =>
  JSON.stringify({
    scenarios: s.store
      .all()[0]!
      .work.plan!.statements.map((name) => ({ name, data: 'empty', steps: [{ do: 'expectText', text: name }] })),
  });
const forever = () => new Promise<never>(() => {});
async function built(t: TestContext, testsFirst = false) {
  const s = await studio(t, [show(), propose(), propose(), propose()], testsFirst);
  await s.say('A mood a day');
  await s.ready();
  return s;
}

test('when the AI service fails, the person can go on from what was made', async (t) => {
  const s = await built(t);
  s.act = async (h) => {
    await h.write(HALF);
    throw new Error('The line is dead');
  };
  const failed = await s.pick('build'),
    asked = failed.events.at(-1)!;
  assert.ok(asked.type === 'question' && /What was made so far is kept\.$/.test(asked.problem), JSON.stringify(asked));
  assert.deepEqual(
    asked.choices.map((c) => c.label),
    ['Go on', 'Start over'],
  );
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('go-on')).project.step, 'preview');
  assert.match(was, /Half/, 'also when the files break a rule for code');
  assert.match(s.agent.jobs[1]!.request, /holds an earlier try that was not finished/);
});

test('starting over forgets what was made and keeps the agreed design', async (t) => {
  const s = await built(t);
  s.act = async (h) => {
    await h.write(HALF);
    throw new Error('The line is dead');
  };
  await s.pick('build');
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await h.write({ 'src/App.tsx': 'export function App() { return <p>New</p>; }' });
  };
  assert.equal((await s.pick('start-over')).project.step, 'preview');
  assert.doesNotMatch(was, /Half/);
  assert.equal(s.agent.jobs[1]!.request, s.agent.jobs[0]!.request);
});

test('an AI service that fails before anything was made leaves nothing to go on from', async (t) => {
  const s = await built(t);
  s.act = async () => {
    throw new Error('The line is dead');
  };
  const { events, work } = await s.pick('build');
  assert.equal(events.at(-1)!.type, 'stopped');
  assert.equal(work.attempt, undefined);
});

test('a crash in the middle of a build loses neither the files of the last check nor what they cost', async (t) => {
  const s = await built(t);
  const before = s.store.all()[0]!.work.totalUsd ?? 0;
  let checked = false;
  s.fails = FAILS;
  s.act = async (h) => {
    await h.write(HALF);
    h.job.budget.reserve(0.4)!(0.4);
    await h.call('check_app');
    checked = true;
    await forever();
  };
  const { events, work, project } = await s.crash(async () => {
    await s.start('build');
    await until(() => checked);
  });
  const asked = events.at(-1)!;
  assert.ok(asked.type === 'question' && /^The computer stopped/.test(asked.problem), JSON.stringify(asked));
  assert.equal(project.running, false, 'nothing is spent until the person says so');
  assert.ok(Math.abs((work.totalUsd ?? 0) - before - 0.4) < 1e-9, `${work.totalUsd}`);
  s.fails = [];
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('go-on')).project.step, 'preview');
  assert.match(was, /Half/);
  assert.match(s.agent.jobs[1]!.request, /The last check said this, and some of it may be mended already:\n\[rules\]/);
});

test('a crash before any code was written keeps the locked tests, and one before that offers another try', async (t) => {
  const s = await built(t, true);
  const planned = async (h: Hands) => {
    await h.write({ 'scenario.json': testsOf(s) });
    const reply = await h.call('hand_in_tests', { saves: 'A mood.', edges: ['Midnight: a new day begins.'] });
    assert.ok(!reply.isError, reply.text);
  };
  let begun = false;
  s.act = async () => {
    begun = true;
    await forever();
  };
  const nothing = await s.crash(async () => {
      await s.start('build');
      await until(() => begun);
    }),
    first = nothing.events.at(-1)!;
  assert.ok(first.type === 'question' && /before anything was made\.$/.test(first.problem), JSON.stringify(first));
  assert.deepEqual(
    first.choices.map((c) => c.label),
    ['Try again'],
  );
  // A reply that costs money ends after the plan, and then the power goes.
  let done = false;
  s.act = async (h) => {
    await planned(h);
    h.job.budget.reserve(0.1)!(0.1);
    await h.call('check_app');
    done = true;
    await forever();
  };
  const { events, work } = await s.crash(async () => {
      await s.pickOnly('start-over');
      await until(() => done);
    }),
    asked = events.at(-1)!;
  assert.ok(asked.type === 'question' && /What was made so far is kept/.test(asked.problem), JSON.stringify(asked));
  assert.equal(work.technical!.saves, 'A mood.');
  let tests = '';
  s.act = async (h) => {
    tests = await readFile(join(h.job.folder, 'scenario.json'), 'utf8');
    assert.match(String(h.job.mayWrite!('scenario.json')), /locked/);
    await h.write(WHOLE);
  };
  const ready = await s.pick('go-on');
  assert.equal(ready.project.step, 'preview');
  assert.equal(ready.work.technical, undefined, 'it is done, so the next change is not told of it');
  assert.equal(tests, testsOf(s), 'the same tests, not paid for again');
  assert.ok(
    s.agent.jobs.some((job) => /were locked in an earlier try[\s\S]*Midnight: a new day begins/.test(job.request)),
  );
});

test('locked tests are not used for a draft that is agreed to later', async (t) => {
  const s = await built(t, true);
  s.act = async (h) => {
    await h.write({ 'scenario.json': testsOf(s) });
    await h.call('hand_in_tests', { saves: 'The old plan.', edges: [] });
    await h.write(HALF);
    throw new Error('The line is dead');
  };
  assert.equal((await s.pick('build')).work.technical!.saves, 'The old plan.');
  await s.ready();
  s.act = async (h) => {
    assert.match(String(h.job.mayWrite!('src/App.tsx')), /^The tests come first/);
    await h.write({ 'scenario.json': testsOf(s) });
    const reply = await h.call('hand_in_tests', { saves: 'The new plan.', edges: [] });
    assert.ok(!reply.isError, reply.text);
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('build')).project.step, 'preview');
  assert.doesNotMatch(s.agent.jobs[1]!.request, /The old plan/);
});

test('a shutdown in the middle of a build counts its cost once, and it can be gone on with', async (t) => {
  const s = await built(t);
  const before = s.store.all()[0]!.work.totalUsd ?? 0;
  let wrote = false;
  s.act = async (h) => {
    await h.write(HALF);
    h.job.budget.reserve(0.4)!(0.4);
    await h.call('check_app');
    wrote = true;
    await forever();
  };
  const { events, work } = await s.restart(async () => {
    await s.start('build');
    await until(() => wrote);
  });
  assert.equal(events.at(-1)!.type, 'question');
  assert.ok(Math.abs((work.totalUsd ?? 0) - before - 0.4) < 1e-9, `${work.totalUsd}`);
});

test('a build that the person cancelled is not gone on with, not even after a crash while the next one waits', async (t) => {
  const s = await built(t);
  let wrote = false;
  s.act = async (h) => {
    await h.write(HALF);
    await h.call('check_app');
    wrote = true;
    await forever();
  };
  await s.start('build');
  await until(() => wrote);
  assert.equal((await s.cancel()).work.attempt, undefined);
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await forever();
  };
  await s.ready();
  const { events } = await s.crash(async () => {
    await s.start('build');
    await until(() => was !== '');
  });
  assert.doesNotMatch(was, /Half/);
  const last = events.at(-1)!;
  assert.ok(last.type === 'question' && last.choices.map((c) => c.label).join() === 'Try again', JSON.stringify(last));
});

test('a crash while the widget is made keeps the finished app, and only the widget is made again', async (t) => {
  const s = await built(t);
  s.act = async (h) => {
    await h.write(WHOLE);
  };
  let drawing = false;
  s.widget = async () => {
    drawing = true;
    await forever();
  };
  const { events, work } = await s.crash(async () => {
    await s.start('build');
    await until(() => drawing);
  });
  assert.equal(events.at(-1)!.type, 'question');
  assert.equal(work.finished, 'app');
  s.act = async () => {
    throw new Error('The app must not be made again');
  };
  s.widget = ownWidget;
  assert.equal((await s.pick('go-on')).project.step, 'preview');
  assert.deepEqual(s.agent.jobs.map(forWidget), [false, true, true]);
  const done = await s.pick('approve'),
    made = await s.versions.read(done.project.appId!, 1);
  assert.match(made.source.get('src/App.tsx')!.toString(), /Whole/);
  assert.match(made.source.get('src/Widget.tsx')!.toString(), /Own/);
});

test('going on can be tried again when it fails before anything new was made', async (t) => {
  const s = await built(t);
  s.act = async (h) => {
    await h.write(HALF);
    throw new Error('The line is dead');
  };
  await s.pick('build');
  s.act = async () => {
    throw new Error('Out of credit');
  };
  const again = await s.pick('go-on');
  assert.equal(again.events.at(-1)!.type, 'question');
  assert.equal(again.work.attempt, 1, 'still the try that made something');
  let waits = false;
  s.act = async () => {
    waits = true;
    await forever();
  };
  const { events } = await s.crash(async () => {
    await s.pickOnly('go-on');
    await until(() => waits);
  });
  assert.equal(events.at(-1)!.type, 'question');
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('go-on')).project.step, 'preview');
  assert.match(was, /Half/);
});

// Until 2026-12-29, four agents could build an app in steps (brief 017, D-118). A project from then has other files in the
// folder of its run, and must still open. The agreement around them is the same, so an ordinary build that failed makes it.
async function builtInSteps(t: TestContext, plant: (entry: Entry, run: string, source: Source) => Promise<void>) {
  const s = await built(t);
  s.act = async () => {
    throw new Error('The line is dead');
  };
  await s.pick('build');
  const id = s.store.all()[0]!.project.id,
    run = join(s.store.home(id), 'runs/1');
  const source = withFiles(await template(), {
    'src/App.tsx': HALF['src/App.tsx'],
    'src/Drawing.tsx': 'export const Year = () => <p>A year</p>;',
  });
  await rm(join(run, 'checkpoint.json'));
  await rm(join(run, 'work'), { recursive: true });
  await writeSource(source, join(run, 'steps/02-app/source'));
  await writeFile(
    join(run, 'steps/02-app/state.json'),
    JSON.stringify({
      key: 'k',
      step: 'app',
      at: '2026-12-28T10:00:00.000Z',
      rewrites: 0,
      notes: [],
      spentUsd: 0.4,
      files: hashes(source),
      technical: {
        saves: 'One mood a day.',
        drawing: 'The year.',
        edges: [],
        proofs: [{ statement: 1, how: 'Try it.' }],
      },
    }),
  );
  const { events } = await s.restart(async () => {
    const entry = structuredClone(s.store.get(id)) as Entry;
    await plant(entry, run, source);
    await s.store.change(id, (now) => Object.assign(now, entry));
  });
  return { s, asked: events.at(-1)! };
}

test('a build in steps that failed its tests is gone on with from the files it left', async (t) => {
  const { s, asked } = await builtInSteps(t, async (entry, run, source) => {
    await writeSource(source, join(run, 'work'));
    await writeFile(
      join(run, 'report.json'),
      JSON.stringify({
        outcome: 'checks-failed',
        steps: [{ step: 'app', seconds: 2, usd: 0.3 }],
        rewrites: 1,
        unproven: true,
        notes: ['It is slow.'],
      }),
    );
    Object.assign(entry.work, {
      attempt: 1,
      fix: { choice: '', problems: ['[scenario] "One mood a day." at 08:00: no.'], asked: 'It fails.' },
    });
    entry.project.step = 'building';
    emit(entry, { type: 'said', from: 'agent', text: 'This is how far it is.', photos: [] });
    emit(entry, {
      type: 'question',
      problem: 'It fails.',
      question: 'What should I do?',
      stillWorks: null,
      choices: [{ id: 'fix-1', label: 'Try again' }],
    });
  });
  assert.equal(asked.type, 'question');
  let was = '';
  s.act = async (h) => {
    was = await found(h);
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('fix-1')).project.step, 'preview');
  assert.match(was, /Half/);
});

test('a build in steps that a crash ended is offered once more', async (t) => {
  const { s, asked } = await builtInSteps(t, async (entry) => {
    entry.work.building = { run: 1 };
    Object.assign(entry.project, { step: 'building', running: true, openEventId: null });
  });
  assert.ok(
    asked.type === 'question' && asked.choices.map((c) => c.label).join() === 'Try again',
    JSON.stringify(asked),
  );
  s.act = async (h) => {
    await h.write(WHOLE);
  };
  assert.equal((await s.pick('start-over')).project.step, 'preview');
});
