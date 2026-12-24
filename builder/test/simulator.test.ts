import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { request } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fauxAssistantMessage, fauxProvider, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { chromium } from 'playwright';
import { demoAgent } from '../src/agent/demo.ts';
import { Ai } from '../src/ai/ai.ts';
import { closeSandbox } from '../src/sandbox.ts';
import { startSimulator, type State } from '../src/simulator/simulator.ts';

const APP = { summary: 'Books.', statements: ['Books can be added.', 'Each shows its day.', 'The list stays.'], assumptions: ['One reader.'] };
const HOME = { id: 'home', title: 'Home', html: '<h1 id="title">My books</h1><div class="card" id="moss"><p>Moss</p></div><button id="more" data-go="add">Add a book</button>' };
const ADD = { id: 'add', title: 'Add', html: '<h1 id="title">Add a book</h1><button id="save" data-go="home">Save</button>' };
const reply = (name: string, input: object) => fauxAssistantMessage([fauxToolCall(name, input as never)], { stopReason: 'toolUse' });
const show = () => reply('show_mockups', { say: 'One idea.', mockups: [{ name: 'Shelf', screens: [HOME, ADD], description: 'Short.' }], app: APP });
const edit = (title: string) => reply('change_mockup', { from: 'v1', say: 'Renamed.', parts: [{ screen: 'add', part: 'title', do: 'replace', html: `<h1 id="title">${title}</h1>` }], description: 'Clearer.', lines: [{ line: 's1', text: 'A book can be added.' }] });

async function start(t: { after: (done: () => Promise<void>) => void }, responses: FauxResponseStep[]) {
  const faux = fauxProvider({ provider: 'one', models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 5, cacheRead: 0.1, cacheWrite: 1 } }] });
  faux.setResponses(responses);
  const folder = await mkdtemp(join(tmpdir(), 'simulator-'));
  const simulator = await startSimulator({ ai: new Ai(new Map([['one', 'secret']]), [faux.provider]), agent: demoAgent(), folder, draftModel: 'one/m', buildModel: 'one/m', port: 0, appPort: 0 });
  t.after(async () => { await simulator.close(); await closeSandbox(); await rm(folder, { recursive: true, force: true }); });
  const post = async (path: string, body: object = {}) => {
    const answer = await fetch(simulator.url + path, { method: 'POST', headers: { 'content-type': 'application/json', origin: simulator.url }, body: JSON.stringify(body) });
    return { status: answer.status, body: await answer.json() as Record<string, never> };
  };
  const state = async () => await (await fetch(`${simulator.url}/state`)).json() as State;
  const until = async (ready: (s: State) => boolean) => {
    for (;;) {
      const now = await state();
      if (ready(now)) return now;
      await new Promise((done) => setTimeout(done, 100));
    }
  };
  return { ...simulator, folder, post, state, until };
}

test('only its own page can use it, and what the AI drew is kept apart', async (t) => {
  const { url, appUrl, post, until } = await start(t, [show()]);
  const send = (headers: Record<string, string>, path = '/say') => new Promise<number>((done, failed) => {
    const sent = request(url + path, { method: 'POST', headers }, (answer) => { answer.resume(); done(answer.statusCode!); });
    sent.on('error', failed);
    sent.end('{"text":"x"}');
  });
  const json = { 'content-type': 'application/json' };
  assert.equal(await send({ ...json, origin: 'https://other.example' }), 403);
  assert.equal(await send({ ...json, origin: appUrl(1) }), 403, 'an app that was built is another site');
  assert.equal(await send(json), 403);
  assert.equal(await send({ ...json, origin: url, host: 'other.example' }), 403);
  assert.equal((await post('/say', { text: 'A book list' })).status, 202);
  await until((s) => !s.drawing && s.versions.length === 1);
  const page = await fetch(`${url}/draft/v1`);
  assert.match(page.headers.get('content-security-policy')!, /sandbox allow-scripts(;|$)/);
  assert.match(await page.text(), /My books/);
  assert.ok(!JSON.stringify(await until(() => true)).includes('secret'));
});

test('the AI hears which screen and part someone means', async (t) => {
  let sent = '';
  const { post, until, state } = await start(t, [show(), (context) => { sent = JSON.stringify(context.messages.at(-1)); return edit('New book'); }]);
  await post('/say', { text: 'A book list' });
  await until((s) => s.versions.length === 1);
  assert.equal((await post('/say', { text: 'Rename this', at: 'v1', screen: 'add', part: 'title' })).status, 202);
  const now = await until((s) => s.versions.length === 2);
  assert.match(sent, /on the screen \\"add\\"/);
  assert.match(sent, /point at the part \\"title\\"/);
  assert.equal(now.current, 'v2');
  const { log } = await state();
  assert.deepEqual(log.map((l) => l.who), ['you', 'ai', 'you', 'ai']);
  assert.ok(log[3]!.seconds! >= 0 && log[3]!.usd! > 0);
  assert.deepEqual(log[3]!.versions, ['v2']);
  assert.equal((await post('/say', { text: 'x', at: 'v9' })).status, 400);
});

test('pressing Build it twice pays for one build', async (t) => {
  const { post, until } = await start(t, [show()]);
  await post('/say', { text: 'A book list' });
  await until((s) => !s.drawing && s.versions.length === 1);
  const answers = await Promise.all([post('/build', { at: 'v1' }), post('/build', { at: 'v1' })]);
  assert.deepEqual(answers.map((a) => a.status).sort(), [202, 409]);
  assert.equal((await until(() => true)).log.filter((l) => l.who === 'build').length, 1);
  await post('/stop', { what: 'building' });
  await until((s) => !s.building);
});

test('a note is kept with what was on the screen', async (t) => {
  const { post, folder } = await start(t, []);
  assert.equal((await post('/note', { text: 'The button is too small', at: 'v3', screen: 'add' })).status, 200);
  assert.match(await readFile(join(folder, 'notes.md'), 'utf8'), /v3, screen add[\s\S]*The button is too small/);
});

test('in the browser: say, tap, point, build, and use the real app', async (t) => {
  const { url, until } = await start(t, [show(), edit('New book')]);
  const browser = await chromium.launch({ channel: 'chrome', ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER, channel: undefined } : {}) });
  t.after(() => browser.close());
  // Tall enough to show the phone at full size. Playwright can't click inside a frame that is scaled down.
  const page = await browser.newPage({ viewport: { width: 1440, height: 1100 } });
  page.setDefaultTimeout(10_000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  await page.goto(url);
  await page.getByRole('textbox', { name: 'Message' }).fill('A book list');
  await page.keyboard.press('Enter');
  const draft = page.frameLocator('iframe[data-shown]');
  await draft.getByRole('button', { name: 'Add a book' }).click();
  await until((s) => !s.drawing);
  await draft.getByRole('heading', { name: 'Add a book' }).waitFor();

  await page.getByRole('button', { name: 'Point at something' }).click();
  await draft.getByRole('button', { name: 'Save' }).click();
  await draft.getByRole('heading', { name: 'Add a book' }).waitFor();
  await page.getByText('About “Save”').waitFor();
  await page.getByRole('textbox', { name: 'Message' }).fill('Rename the title');
  await page.keyboard.press('Enter');
  await draft.getByRole('heading', { name: 'New book' }).waitFor();

  await page.getByRole('button', { name: 'Market' }).click();
  await until((s) => !s.drawing);
  await page.getByRole('button', { name: 'Build it' }).click();
  const done = await until((s) => !s.building && s.built.length === 1);
  assert.equal(done.log.at(-1)!.who, 'build');
  const app = page.frameLocator('iframe[data-shown]');
  const today = new Date().toLocaleDateString('en-GB', { day: 'numeric', month: 'long' });
  await app.getByText(`Added ${today}`).first().waitFor(); // Examples are written around the day our checks pretend it is.
  await app.getByRole('textbox').first().fill('Moss for beginners');
  await app.getByRole('button', { name: /add/i }).first().click();
  await app.getByText('Moss for beginners').first().waitFor();
  assert.deepEqual(errors, []);
});
