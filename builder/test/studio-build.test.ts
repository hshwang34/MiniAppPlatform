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
      return { passed: true, problems: [], ran: ['rules'], shots: [{ name: 'First', png: PNG }], app: { source, description: app!, manifest: manifest!, web: new Map([['index.html', Buffer.from(`<p>${randomUUID()}</p>`)]]) }, ...(replaced.length ? { replaced } : {}) };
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
  const told = shown.findLast((e) => e.type === 'said' && e.from === 'agent')!;
  assert.ok(told.type === 'said' && /no longer does this: A full shelf\. They asked for a screen without numbers\./.test(told.text), JSON.stringify(told));
  assert.ok(shown.indexOf(told) < shown.findLastIndex((e) => e.type === 'preview'), 'before the preview, which stays the open question');
  assert.equal(shown.at(-1)!.type, 'preview');
});
