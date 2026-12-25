// From the agreed draft to the build, in the real Studio service: prepared replies stand in for the designer, a script
// for the build agent and a stand-in for the checks. Nothing leaves this computer.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { fauxAssistantMessage, fauxProvider, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { ScriptedAgent, type Hands } from '../src/agent/scripted.ts';
import { Ai } from '../src/ai/ai.ts';
import type { Checker } from '../src/checks.ts';
import { describeApp } from '../src/manifest.ts';
import { MockupChat } from '../src/mockup/chat.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { Store } from '../src/service/store.ts';
import { Studio } from '../src/service/studio.ts';
import { Versions } from '../src/versions.ts';
import { tempFolder, template } from './helpers.ts';

after(closeSandbox);
type Act = (hands: Hands) => Promise<void>;
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');
const DARK = Buffer.concat([PNG, Buffer.from([0])]);
const LISTING = {
  tagline: 'Mood diary',
  card: { purpose: 'Remember how each day felt', action: 'Pick one mood for today', keeps: 'One mood for each day', words: ['mood', 'feelings', 'diary', 'journal', 'how was my day', 'mood log', 'year in moods', 'emotions'] },
  wish: 'A diary with one mood for every day of the year', asks: [],
};
const APP = { summary: 'A mood a day.', statements: ['One mood a day.', 'The year is one picture.', 'Moods can be changed.'], assumptions: ['The week starts on Monday.'] };
const YEAR = { id: 'year', title: 'Year', html: '<main class="page"><h1 id="title">My year</h1><button id="today" data-go="day">Today</button></main>' };
const DAY = { id: 'day', title: 'Day', html: '<main class="page"><h1 id="t">Today</h1><button id="back" data-go="year">Back</button></main>' };
const LEARNED = [{ about: 'for', text: 'A year of moods.' }, { about: 'moment', text: 'In bed.', guess: true }, { about: 'does', text: 'Pick one mood.' }, { about: 'keeps', text: 'A mood a day.' }, { about: 'feel', text: 'Calm.' }];
const call = (name: string, input: object) => fauxAssistantMessage([fauxToolCall(name, input as never)], { stopReason: 'toolUse' });
const show = (more: object = {}, screens: object[] = [YEAR, DAY]) => call('show_mockups', { say: 'Here it is.', mockups: [{ name: 'One', design: 'A quilt.', css: '', screens, description: 'Plain.' }], app: APP, learned: LEARNED, ...more });
const propose = (more: object = {}) => call('propose_build', { say: 'Good to go?', ...more });

function talk(responses: FauxResponseStep[]) {
  const faux = fauxProvider({ provider: 'one', models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 5, cacheRead: 0.1, cacheWrite: 1 } }] });
  faux.setResponses(responses);
  const ai = new Ai(new Map([['one', 'stand-in']]), [faux.provider]);
  return { faux, make: (saved?: string) => new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', ...(saved ? { saved } : {}) }) };
}
async function studio(t: TestContext, responses: FauxResponseStep[]) {
  const home = await tempFolder(t);
  const store = await Store.open(join(home, 'studio'));
  const versions = new Versions(join(home, 'apps'));
  const { make } = talk(responses);
  let act: Act = async (h) => { await h.write({ 'src/App.tsx': `export function App() { return <p>${randomUUID()}</p>; }` }); };
  const agent = new ScriptedAgent(() => ({ act: (h) => act(h) }));
  let fails: { group: 'scenario'; message: string }[] = [];
  let replaced: { scenario: string; because: string }[] = [];
  const checker = async (id: string): Promise<Checker> => ({
    async check(source) {
      const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id, versionCode: ((await versions.latest(id))?.number ?? 0) + 1 });
      if (fails.length) return { passed: false, ran: ['scenario'], shots: [], problems: fails };
      return { passed: true, problems: [], ran: ['rules'], shots: [{ name: 'First screen, light', png: PNG }, { name: 'First screen, dark', png: DARK }], app: { source, description: app!, manifest: manifest!, web: new Map([['index.html', Buffer.from(`<p>${randomUUID()}</p>`)]]) }, ...(replaced.length ? { replaced } : {}) };
    },
  });
  const s = new Studio({ store, versions, agent, model: 'x', instructions: { design: '', build: '' }, template: await template(), checker, designers: async (saved) => make(saved),
    sign: async (v) => { const f = join(home, `p${v.number}`); await writeFile(f, 'x'); return f; } });
  t.after(() => s.close());
  const wait = async (id: string) => {
    for (let i = 0; i < 600; i++) { const e = store.get(id); if (!e.project.running) return e; await new Promise((r) => setTimeout(r, 50)); }
    throw new Error('still running');
  };
  let id = '';
  const req = () => ({ requestId: `request-${randomUUID()}` });
  return {
    store, agent, versions,
    set act(v: Act) { act = v; }, set fails(v: typeof fails) { fails = v; }, set replaced(v: typeof replaced) { replaced = v; },
    async say(text: string, about?: { version: string }) { if (id) await s.message(id, { ...req(), text, ...(about ? { about } : {}) } as never); else id = (await s.start({ ...req(), text } as never)).projectId; return wait(id); },
    async sayAndCancel(text: string) { await s.message(id, { ...req(), text } as never); await new Promise((r) => setTimeout(r, 20)); await s.cancel(id, req()); return wait(id); },
    async ready(version?: string) { await s.ready(id, { ...req(), ...(version ? { version } : {}) } as never); return wait(id); },
    async pick(choice: string) { await s.choose(id, { ...req(), eventId: store.get(id).project.openEventId!, choice } as never); return wait(id); },
  };
}

test('the agreed design reaches the finished app unchanged, whatever the agent writes into its file', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.act = async (h) => { await h.write({ 'src/design.css': '.page{color:red}', 'src/App.tsx': 'export function App() { return <p>Made</p>; }' }); };
  await s.say('A mood a day');
  await s.ready();
  assert.equal((await s.pick('build')).project.step, 'preview');
  const done = await s.pick('approve');
  const made = await s.versions.read(done.project.appId!, 1);
  assert.match(made.source.get('src/design.css')!.toString(), /\.tile/);
});

test('a build from an agreed plan can still say that a part is not possible, and the person is asked', async (t) => {
  const s = await studio(t, [show({ app: { ...APP, statements: ['It sends you a notification every evening at 9.', 'One mood a day.', 'The year is one picture.'] } }), propose()]);
  s.act = async (h) => {
    await h.call('not_possible', { reason: "A mini-app can't send notifications.", summary: 'The same, and the assistant can remind you when you ask it.', statements: ['One mood a day.', 'The year is one picture.', 'You can ask the assistant for a reminder.'] });
  };
  await s.say('Remind me every evening');
  await s.ready();
  const asked = await s.pick('build');
  assert.ok(s.agent.jobs[0]!.tools.some((x) => x.name === 'not_possible'), 'the builder has a way to say it');
  const question = asked.events.at(-1)!;
  assert.ok(question.type === 'question' && question.problem === "A mini-app can't send notifications." && question.question === 'Shall I make this instead?');
  assert.ok(asked.events.some((e) => e.type === 'plan' && e.statements.includes('You can ask the assistant for a reminder.')), 'what is offered instead is shown');
  assert.equal(asked.project.appId ?? null, null, 'nothing was made');
  s.act = async (h) => { await h.call('submit_plan', { decision: 'build', summary: 'x', assumptions: [], statements: ['a', 'b', 'c'] }); await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }' }); };
  assert.equal((await s.pick('yes')).project.step, 'preview');
  assert.match(s.agent.jobs.at(-1)!.request, /They agreed to this instead: The same, and the assistant can remind you/);
});

test('what a change does away with is said to the person before they approve it', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.replaced = [{ scenario: 'A full shelf', because: 'They asked for a screen\u202e without numbers.' }];
  await s.say('A mood a day');
  await s.ready();
  const shown = (await s.pick('build')).events;
  const told = shown.findLast((e) => e.type === 'said' && e.from === 'agent' && e.text.includes('no longer'))!;
  assert.ok(told.type === 'said' && /no longer does this: A full shelf\. They asked for a screen without numbers\./.test(told.text), JSON.stringify(told));
  assert.ok(shown.indexOf(told) < shown.findLastIndex((e) => e.type === 'preview'), 'before the preview, which stays the open question');
  assert.equal(shown.at(-1)!.type, 'preview');
});

test('the preview shows the tagline, and the approved version keeps its listing and the pictures of its first screen', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.act = async (h) => { await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }', 'listing.json': JSON.stringify(LISTING) }); };
  await s.say('A mood a day');
  await s.ready();
  const { events } = await s.pick('build');
  const preview = events.at(-1)!;
  assert.ok(preview.type === 'preview' && preview.tagline === 'Mood diary', JSON.stringify(preview));
  const { project } = await s.pick('approve');
  const version = (await s.versions.latest(project.appId!))!;
  assert.deepEqual(version.listing, LISTING);
  const pictures = await s.versions.pictures(version);
  assert.ok(pictures.light?.equals(PNG) && pictures.dark?.equals(DARK), 'the pictures the checks took of exactly this version');
});

test('an app whose listing is not complete is still shown for approval, says so, and can be completed later without a build', async (t) => {
  const s = await studio(t, [show(), propose()]);
  let built = 0;
  s.act = async (h) => { built++; await h.write({ 'src/App.tsx': 'export function App() { return <p>Made</p>; }', 'listing.json': JSON.stringify({ ...LISTING, tagline: 'New app' }) }); };
  await s.say('A mood a day');
  await s.ready();
  const { events } = await s.pick('build');
  const preview = events.at(-1)!;
  assert.ok(preview.type === 'preview' && preview.tagline === undefined, 'a listing with a problem is never shown in part');
  const told = events.findLast((e) => e.type === 'said' && e.from === 'agent')!;
  assert.ok(told.type === 'said' && /app works.*Playground.*tagline.*later/s.test(told.text), JSON.stringify(told));
  const { project } = await s.pick('approve');
  const id = project.appId!;
  assert.equal((await s.versions.latest(id))!.listing, undefined);

  const builds = built;
  assert.match((await s.versions.complete(id, 1, JSON.stringify({ ...LISTING, tagline: '' }), [])).problems.join('\n'), /tagline is empty/);
  assert.equal((await s.versions.latest(id))!.listing, undefined, 'a wrong listing is not kept');
  assert.deepEqual((await s.versions.complete(id, 1, JSON.stringify(LISTING), ['A mood a day'])).problems, []);
  assert.deepEqual((await s.versions.latest(id))!.listing, LISTING);
  assert.match((await s.versions.complete(id, 1, JSON.stringify({ ...LISTING, tagline: 'Other' }), [])).problems.join('\n'), /already has its listing/);
  assert.equal(built, builds, 'nothing was built for it');
});

test('a change keeps the listing where it is still true, and each version keeps its own', async (t) => {
  const s = await studio(t, [show(), propose(), show(), propose(), show(), propose()]);
  const build = async (text: string, files: Record<string, string>) => {
    s.act = async (h) => { await h.write(files); };
    await s.say(text);
    await s.ready();
    await s.pick('build');
    return (await s.pick('approve')).project;
  };
  const first = await build('A mood a day', { 'src/App.tsx': 'export function App() { return <p>One</p>; }', 'listing.json': JSON.stringify(LISTING) });
  // The agent starts from the app as it is, listing included, and here changes only the screen.
  await build('Larger letters please', { 'src/App.tsx': 'export function App() { return <p>Two</p>; }' });
  const renamed = { ...LISTING, tagline: 'Feelings log' };
  const third = await build('Call it a feelings log', { 'src/App.tsx': 'export function App() { return <p>Three</p>; }', 'listing.json': JSON.stringify(renamed) });
  assert.equal(third.version, 3);
  const read = async (number: number) => (await s.versions.read(first.appId!, number)).listing;
  assert.deepEqual([await read(1), await read(2), await read(3)], [LISTING, LISTING, renamed]);
});

const FAILS = [{ group: 'scenario' as const, message: '"The year is one picture" at 2026-07-15 08:00 in Auckland: step 1 (tap): There is no button.' }];

test('"Leave that part out" takes the part out of what must be true, and the preview says what is missing', async (t) => {
  const s = await studio(t, [show(), propose()]);
  s.fails = FAILS;
  await s.say('A mood a day');
  await s.ready();
  const asked = (await s.pick('build')).events.at(-1)!;
  assert.ok(asked.type === 'question' && asked.choices[1]!.label === 'Leave that part out', JSON.stringify(asked));
  s.fails = [];
  const { events } = await s.pick('fix-2');
  const request = s.agent.jobs.at(-1)!.request;
  assert.ok(!/Must be true: The year is one picture/.test(request), 'the part is no longer asked for');
  assert.match(request, /Must be true: One mood a day/, 'the rest still is');
  assert.match(request, /leave out.*The year is one picture/is, 'and the builder is told to take it out');
  const told = events.filter((e) => e.type === 'said' && e.from === 'agent').map((e) => (e.type === 'said' ? e.text : ''));
  assert.equal(told.filter((text) => /^Left out, as you chose: The year is one picture\.$/.test(text)).length, 1, JSON.stringify(told));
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
  assert.ok(!second.choices.some((c) => c.label === 'Try again'), 'the way that just failed twice is not offered a third time');
  assert.match(second.problem, /still/i);
  assert.deepEqual(second.choices.map((c) => c.label), ['Leave that part out', 'Leave the app as it is']);
  // Another failure is a new question, and may be tried again.
  s.fails = [{ group: 'scenario', message: '"Moods can be changed" at 2026-07-15 08:00 in Auckland: step 2 (tap): There is no button.' }];
  const other = (await s.pick('fix-1')).events.at(-1)!;
  assert.ok(other.type === 'question' && other.choices[0]!.label === 'Try again', JSON.stringify(other));
});
