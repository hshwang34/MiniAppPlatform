import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { request } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fauxAssistantMessage, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { demoAgent } from '../src/agent/demo.ts';
import { Ai } from '../src/ai/ai.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { startSimulator, type State } from '../src/simulator/simulator.ts';
import { openBrowser, standIn } from './fixtures.ts';

const APP = {
  summary: 'Books.',
  statements: ['Books can be added.', 'Each shows its day.', 'The list stays.'],
  assumptions: ['One reader.'],
};
const HOME = {
  id: 'home',
  title: 'Home',
  html: '<h1 id="title">My books</h1><div class="card" id="moss"><p>Moss</p></div><button id="more" data-go="add">Add a book</button>',
};
const ADD = {
  id: 'add',
  title: 'Add',
  html: '<h1 id="title">Add a book</h1><button id="save" data-go="home">Save</button>',
};
const reply = (name: string, input: object) =>
  fauxAssistantMessage([fauxToolCall(name, input as never)], { stopReason: 'toolUse' });
const show = () =>
  reply('show_mockups', {
    say: 'One idea.',
    mockups: [
      { name: 'Shelf', design: 'A shelf.', css: '', theme: 'notebook', screens: [HOME, ADD], description: 'Short.' },
    ],
  });
const LEARNED = ['for', 'moment', 'does', 'keeps', 'feel'].map((about) => ({ about, text: 'Known.' }));
const ready = (more: object = {}) =>
  reply('propose_build', { say: 'Everything is clear.', app: APP, learned: LEARNED, ...more });
const edit = (title: string, from = 'v1') =>
  reply('change_mockup', {
    from,
    say: 'Renamed.',
    parts: [{ screen: 'add', part: 'title', do: 'replace', html: `<h1 id="title">${title}</h1>` }],
    description: 'Clearer.',
  });

async function start(t: { after: (done: () => Promise<void>) => void }, responses: FauxResponseStep[]) {
  const faux = standIn();
  faux.setResponses(responses);
  const folder = await mkdtemp(join(tmpdir(), 'simulator-'));
  const simulator = await startSimulator({
    ai: new Ai(new Map([['one', 'secret']]), [faux.provider]),
    agent: demoAgent(),
    guard: null,
    folder,
    draftModel: 'one/m',
    buildModel: 'one/m',
    port: 0,
    appPort: 0,
  });
  // As a browser does after the printed address was opened: every request here carries the cookie it got there.
  const entered = await fetch(simulator.entry, { redirect: 'manual' });
  const cookie = entered.headers.get('set-cookie')!.split(';')[0]!;
  const plain = globalThis.fetch;
  globalThis.fetch = (input, init = {}) =>
    plain(
      input,
      String(input).startsWith(simulator.url)
        ? { ...init, headers: { cookie, ...(init.headers as Record<string, string>) } }
        : init,
    );
  t.after(async () => {
    globalThis.fetch = plain;
    await simulator.close();
    await closeSandbox();
    await rm(folder, { recursive: true, force: true });
  });
  const post = async (path: string, body: object = {}) => {
    const answer = await fetch(simulator.url + path, {
      method: 'POST',
      headers: { 'content-type': 'application/json', origin: simulator.url },
      body: JSON.stringify(body),
    });
    return { status: answer.status, body: (await answer.json()) as Record<string, never> };
  };
  const state = async () => (await (await fetch(`${simulator.url}/state`)).json()) as State;
  const until = async (ready: (s: State) => boolean) => {
    for (;;) {
      const now = await state();
      if (ready(now)) return now;
      await new Promise((done) => setTimeout(done, 100));
    }
  };
  return { ...simulator, folder, post, state, until, cookie, plain };
}

test('only its own page can use it, and what the AI drew is kept apart', async (t) => {
  const { url, appUrl, post, until, cookie } = await start(t, [show()]);
  const send = (headers: Record<string, string>, path = '/say') =>
    new Promise<number>((done, failed) => {
      const sent = request(url + path, { method: 'POST', headers }, (answer) => {
        answer.resume();
        done(answer.statusCode!);
      });
      sent.on('error', failed);
      sent.end('{"text":"x"}');
    });
  const json = { 'content-type': 'application/json', cookie };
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

test('nothing is shown or done without the key of the printed address', async (t) => {
  const { url, entry, plain, cookie } = await start(t, [show()]);
  const status = async (path: string, init: RequestInit = {}) =>
    (await plain(url + path, { redirect: 'manual', ...init })).status;
  for (const path of ['/', '/state', '/events', '/page.js', '/draft/v1', '/photo/1-0.jpg', '/?key=', '/?key=guess'])
    assert.equal(await status(path), 403, path);
  const say = { method: 'POST', body: '{"text":"A book list"}' };
  assert.equal(await status('/say', { ...say, headers: { 'content-type': 'application/json', origin: url } }), 403);
  assert.equal(
    await status('/say', {
      ...say,
      headers: { 'content-type': 'application/json', origin: url, cookie: 'simulator=guess' },
    }),
    403,
  );
  const spent = (await (await fetch(`${url}/state`)).json()) as State;
  assert.equal(spent.log.length, 0, 'nothing was said, so nothing was paid for');

  const entered = await plain(entry, { redirect: 'manual' });
  assert.equal(entered.status, 303);
  assert.equal(entered.headers.get('location'), '/', 'the key leaves the address bar');
  assert.match(entered.headers.get('set-cookie')!, /; HttpOnly; SameSite=Strict/);
  assert.equal(await status('/', { headers: { cookie } }), 200);
  // Another program on this computer could ask for a second one, and must not get the same.
  const other = await start(t, []);
  assert.notEqual(other.cookie.split('=')[1], cookie.split('=')[1]);
});

test('the AI hears which screen and part someone means', async (t) => {
  let sent = '';
  const { post, until, state } = await start(t, [
    show(),
    (context) => {
      sent = JSON.stringify(context.messages.at(-1));
      return edit('New book');
    },
  ]);
  await post('/say', { text: 'A book list' });
  await until((s) => s.versions.length === 1);
  assert.equal((await post('/say', { text: 'Rename this', at: 'v1', screen: 'add', part: 'title' })).status, 202);
  const now = await until((s) => s.versions.length === 2);
  assert.match(sent, /on the screen \\"add\\"/);
  assert.match(sent, /point at the part \\"title\\"/);
  assert.equal(now.current, 'v2');
  const { log } = await state();
  assert.deepEqual(
    log.map((l) => l.who),
    ['you', 'ai', 'you', 'ai'],
  );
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

test('looks change without the AI, and the person can build when the designer fails', async (t) => {
  const { url, post, until } = await start(t, [
    show(),
    fauxAssistantMessage('', { stopReason: 'error', errorMessage: 'x' }),
  ]);
  await post('/say', { text: 'A book list' });
  await until((s) => !s.drawing && s.versions.length === 1);
  const before = await (await fetch(`${url}/draft/v1`)).text();
  assert.equal((await post('/look', { at: 'v1', theme: 'arcade', color: 'teal' })).status, 200);
  assert.deepEqual((await until(() => true)).versions[0]!.look, { theme: 'arcade', color: 'teal' });
  assert.notEqual(await (await fetch(`${url}/draft/v1`)).text(), before);
  assert.equal((await post('/look', { at: 'v1', theme: 'arcade', color: 'constructor' })).status, 400);
  assert.equal((await post('/ready', { at: 'v1' })).status, 202);
  const { log } = await until((s) => !s.drawing && s.log.length === 4);
  assert.deepEqual([log[3]!.problem, log[3]!.ready], [true, { version: 'v1' }]);
});

test('a note is kept with what was on the screen', async (t) => {
  const { post, folder } = await start(t, []);
  assert.equal((await post('/note', { text: 'The button is too small', at: 'v3', screen: 'add' })).status, 200);
  assert.match(await readFile(join(folder, 'notes.md'), 'utf8'), /v3, screen add[\s\S]*The button is too small/);
});

test('a photo from the camera goes along, and suggestions and the way on are one tap away', async (t) => {
  const { entry, until } = await start(t, [
    reply('show_mockups', {
      say: 'One idea.',
      mockups: [
        { name: 'Shelf', design: 'A shelf.', css: '', theme: 'notebook', screens: [HOME, ADD], description: 'Short.' },
      ],
      app: APP,
      ideas: ['Show the cover'],
    }),
    edit('New book'),
    ready(),
  ]);
  const browser = await openBrowser({ args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] });
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
  page.setDefaultTimeout(30_000);
  await page.goto(entry);
  await page.getByRole('button', { name: 'Take a photo' }).click();
  await page.waitForFunction(() => document.querySelector<HTMLVideoElement>('#lens')!.videoWidth > 0);
  await page.getByRole('button', { name: 'Take it' }).click();
  await page.locator('#added img').waitFor();
  assert.equal(
    await page.evaluate(() => document.querySelector<HTMLVideoElement>('#lens')!.srcObject),
    null,
    'the camera is off again',
  );
  await page.getByRole('button', { name: 'Remove photo 1' }).click();
  assert.ok(await page.getByRole('button', { name: 'Send' }).isDisabled());
  await page.getByRole('textbox', { name: 'Message' }).fill('A book list');
  await page.keyboard.press('Enter');
  await page.getByRole('button', { name: 'Show the cover' }).click();
  await until((s) => !s.drawing && s.versions.length === 2);
  await page.getByRole('button', { name: 'I’m happy with v2' }).click();
  await page.getByRole('button', { name: 'Build it' }).waitFor();
  const box = (await page.getByRole('button', { name: 'Build it' }).boundingBox())!;
  assert.ok(box.y + box.height < 915, 'without scrolling');
});

test('in the browser: answer, pick a look, point, agree, build, and change the real app', async (t) => {
  let photo = false;
  const { entry, until } = await start(t, [
    reply('ask', {
      question: 'Which books?',
      options: [{ label: 'Books I own' }, { label: 'Books I want', detail: 'With a price' }],
      learned: LEARNED.slice(0, 1),
    }),
    reply('offer_directions', {
      say: 'Which is closest?',
      directions: [
        {
          name: 'The pile',
          design: 'A shelf.',
          css: '',
          theme: 'notebook',
          html: '<h1>Next to my bed</h1>',
          idea: 'The next book is on top.',
        },
        {
          name: 'The race',
          design: 'A shelf.',
          css: '',
          theme: 'poster',
          color: 'teal',
          html: '<b class="big">212</b><p>pages to go</p>',
          idea: 'You see how far you are.',
        },
      ],
    }),
    (context) => {
      photo = JSON.stringify(context.messages.at(-1)).includes('image/jpeg');
      return show();
    },
    edit('New book'),
    ready(),
    edit('Newer book', 'v2'),
    ready({ changes: ['The title is new.'] }),
  ]);
  const browser = await openBrowser();
  t.after(() => browser.close());
  // Tall enough to show the phone at full size. Playwright can't click inside a frame that is scaled down.
  const page = await browser.newPage({ viewport: { width: 1440, height: 1100 } });
  page.setDefaultTimeout(30_000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  await page.goto(entry);
  const message = page.getByRole('textbox', { name: 'Message' });
  await message.fill('A book list');
  await page.keyboard.press('Enter');
  await page.getByText('Which books?').waitFor();
  await page.getByRole('button', { name: 'Books I want' }).click();
  await page.frameLocator('.offer iframe[title="The race"]').last().getByText('212').waitFor();
  assert.ok(await page.getByRole('button', { name: 'Books I own' }).isDisabled(), 'an answered question is closed');
  // Any picture the browser can read will do, and it can go without words.
  await page.locator('#photos').setInputFiles([
    {
      name: 'dot.gif',
      mimeType: 'image/gif',
      buffer: Buffer.from('R0lGODlhAQABAIAAAAAAAP///yH5BAAAAAAALAAAAAABAAEAAAIBRAA7', 'base64'),
    },
    { name: 'broken.heic', mimeType: 'image/heic', buffer: Buffer.from('no') },
  ]);
  await page.getByText("“broken.heic” can't be read here").waitFor();
  assert.equal(await page.locator('#added img').count(), 1);
  await page.getByRole('button', { name: 'Send' }).click();
  await page.getByRole('img', { name: 'Your photo 1' }).waitFor();

  const draft = page.frameLocator('#phone iframe[data-shown]');
  // While it is still being drawn, a newer picture takes the place of the last one, and a tap in that moment is lost.
  await page.locator('#phone iframe[data-shown][src*="&n=#"]').waitFor();
  await draft.getByRole('button', { name: 'Add a book' }).click();
  await until((s) => !s.drawing);
  assert.ok(photo, 'the designer sees the photo');
  await draft.getByRole('heading', { name: 'Add a book' }).waitFor();
  await page.getByRole('button', { name: 'Point at something' }).click();
  await draft.getByRole('button', { name: 'Save' }).click();
  await draft.getByRole('heading', { name: 'Add a book' }).waitFor();
  await page.getByText('About “Save”').waitFor();
  await message.fill('Rename the title');
  await page.keyboard.press('Enter');
  await draft.getByRole('heading', { name: 'New book' }).waitFor();
  await until((s) => !s.drawing);
  await page.getByRole('button', { name: 'Arcade', exact: true }).click();
  await until((s) => s.versions[1]!.look.theme === 'arcade');

  await page.getByRole('button', { name: 'Ready to build' }).click();
  await page.getByRole('button', { name: 'Build it' }).click();
  const done = await until((s) => !s.building && s.built.length === 1);
  assert.equal(done.log.at(-1)!.who, 'build');
  const app = page.frameLocator('#phone iframe[data-shown]');
  const today = new Date().toLocaleDateString('en-GB', { day: 'numeric', month: 'long' });
  await app.getByText(`Added ${today}`).first().waitFor(); // Examples are written around the day our checks pretend it is.
  await app.getByRole('textbox').first().fill('Moss for beginners');
  await app.getByRole('button', { name: /add/i }).first().click();
  await app.getByText('Moss for beginners').first().waitFor();

  // A wish about the real app is drawn first, and the app changes only when they agree.
  await message.fill('Another title');
  await page.keyboard.press('Enter');
  assert.equal((await until((s) => !s.drawing && s.versions.length === 3)).built.length, 1);
  await page.getByRole('button', { name: 'Ready to build' }).click();
  await page.getByText('The title is new.').waitFor();
  await page.getByRole('button', { name: 'Change the app' }).waitFor();
  assert.deepEqual(errors, []);
});
