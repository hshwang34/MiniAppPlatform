import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { test } from 'node:test';
import { fauxAssistantMessage, fauxProvider, fauxText, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { chromium } from 'playwright';
import { Ai } from '../src/ai/ai.ts';
import { MockupChat, MOCKUP_LIMITS } from '../src/mockup/chat.ts';
import { change, type Mockup } from '../src/mockup/mockup.ts';
import { drawScreens } from '../src/browser/pictures.ts';
import { tappable } from '../src/mockup/tap.ts';
import { planTool } from '../src/plan.ts';

const APP = { summary: 'A mood a day.', statements: ['One mood a day.', 'The year is one picture.', 'Moods can be changed.'], assumptions: ['The week starts on Monday.'] };
const YEAR = { id: 'year', title: 'Year', html: '<h1>My year</h1><button data-go="day">Today</button>' };
const DAY = { id: 'day', title: 'Day', html: '<h1>Today</h1><label><input type="checkbox"> Calm</label><button data-go="year">Back</button>' };
const mockup = (name: string, screens = [YEAR, DAY]) => ({ name, description: 'Different.', screens, css: 'h1{color:var(--accent)}' });
const show = (...mockups: object[]) => fauxAssistantMessage([fauxToolCall('show_mockups', { say: 'Two ideas.', mockups, app: APP } as never)], { stopReason: 'toolUse' });
const edit = (from: string, more: object = {}) => fauxAssistantMessage([fauxToolCall('change_mockup', {
  say: 'Calmer now.', from, description: 'Softer.', edits: [{ in: 'css', old: 'var(--accent)', new: 'var(--ink-soft)' }], app: APP, ...more } as never)], { stopReason: 'toolUse' });

function start(responses: FauxResponseStep[], limitUsd?: number) {
  const faux = (['one', 'two'] as const).map((provider) => fauxProvider({ provider, models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 5, cacheRead: 0.1, cacheWrite: 1 } }] }));
  faux[0]!.setResponses(responses);
  const ai = new Ai(new Map([['one', 'secret-one'], ['two', 'secret-two']]), faux.map((f) => f.provider));
  return { ai, one: faux[0]!, two: faux[1]!, chat: new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', limitUsd }) };
}

test('an idea becomes mockups, a reaction changes one, and going back keeps both', async () => {
  const seen: string[] = [];
  const { chat, one } = start([
    show(mockup('Year first'), mockup('Day first', [DAY, YEAR])),
    (context) => { seen.push(JSON.stringify(context.messages)); return edit('v2'); },
    (context) => { seen.push(JSON.stringify(context.messages)); return edit('v1', { edits: [], name: 'Plain' }); },
  ]);
  const first = await chat.say({ text: 'My year in moods', photos: [Buffer.from('photo')] });
  assert.equal(first.outcome, 'shown', first.text);
  assert.deepEqual(first.versions.map((v) => [v.id, v.pictures.length]), [['v1', 2], ['v2', 2]]);
  assert.equal(one.state.callCount, 1, 'one request for one round');

  chat.look('v2');
  const second = await chat.say({ text: 'Calmer, please' });
  assert.deepEqual(second.versions.map((v) => [v.id, v.from, v.name, v.css]), [['v3', 'v2', 'Day first', 'h1{color:var(--ink-soft)}']]);
  assert.match(seen[0]!, /looking at v2, \\"Day first\\"/);
  assert.ok(seen[0]!.includes(`Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`), 'example dates can be near today');
  assert.equal(second.versions[0]!.description, 'Softer.', 'the build also reads it, so it must fit the new version');
  assert.match(seen[0]!, /My year in moods/, 'the conversation goes on');
  assert.match(seen[0]!, /image\/png/, 'the model sees what was shown');
  assert.equal(chat.versions[1]!.css, 'h1{color:var(--accent)}', 'the older version is as it was');

  chat.look('v1');
  assert.equal((await chat.say({ text: 'From this one' })).versions[0]!.from, 'v1');
  const [before, after] = seen.map((s) => s.slice(0, -1)) as [string, string];
  assert.ok(after.startsWith(before), 'what was sent before never changes');
});

test('a mistake goes back to the model and never to the person', async () => {
  const results: string[] = [];
  const next = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { results.push(JSON.stringify(context.messages.at(-1))); return step; };
  const { chat } = start([
    show(mockup('Bad', [{ ...YEAR, html: '<h1>Hi</h1><button data-go="nowhere">Go</button>' }])),
    next(show(mockup('Bad', [YEAR, { ...DAY, html: '<h1>Hi</h1><a href="https://other.example">x</a><b onclick="x()">y</b><svg><a><set attributeName="href" to="https://other.example"/></a></svg>' }]))),
    next(show(mockup('Bad', [{ ...YEAR, html: '<h1>Hi</h1>' }, DAY]))),
    next(show(mockup('Good'))),
  ]);
  const round = await chat.say({ text: 'An app' });
  assert.equal(round.outcome, 'shown');
  assert.deepEqual(chat.versions.map((v) => v.name), ['Good']);
  assert.match(results[0]!, /nowhere.*leads to no screen/);
  assert.match(results[1]!, /href/);
  assert.match(results[1]!, /onclick/);
  assert.match(results[1]!, /<set>/);
  assert.match(results[2]!, /Nothing leads to the screen/);
});

test('words alone are an answer, and a round without an end is stopped', async () => {
  const bad = edit('v9');
  const { chat, one } = start([fauxAssistantMessage([fauxText('Should others see it?')]), ...Array.from({ length: 9 }, () => bad)]);
  assert.deepEqual(await chat.say({ text: 'Hm' }).then((r) => [r.outcome, r.text]), ['said', 'Should others see it?']);
  assert.throws(() => chat.submit(), /no mockup/);
  assert.equal((await chat.say({ text: 'Go' })).outcome, 'limit');
  assert.equal(one.state.callCount, 1 + MOCKUP_LIMITS.requestsInRound);
});

test('what was said in a failed round is not lost, and its error is not shown', async () => {
  let sent = '';
  const { chat } = start([
    fauxAssistantMessage('', { stopReason: 'error', errorMessage: 'secret detail' }),
    (context) => { sent = JSON.stringify(context.messages); return show(mockup('One')); },
  ]);
  const failed = await chat.say({ text: 'A water counter' });
  assert.equal(failed.outcome, 'failed');
  assert.ok(!failed.text.includes('secret'));
  assert.equal((await chat.say({ text: 'Try again' })).outcome, 'shown');
  assert.match(sent, /1\. A water counter\\n2\. Try again/);
  assert.ok(!sent.includes('secret'));
});

test('stopping and the spending limit change nothing', async () => {
  const { chat, one } = start([show(mockup('One'))]);
  assert.equal((await chat.say({ text: 'x' }, AbortSignal.abort())).outcome, 'stopped');
  const poor = start([show(mockup('One'))], 0.01);
  const round = await poor.chat.say({ text: 'x' });
  assert.equal(round.outcome, 'limit');
  assert.match(round.text, /spending limit/);
  assert.equal(one.state.callCount + poor.one.state.callCount, 0);
  assert.equal(chat.versions.length + poor.chat.versions.length, 0);
});

test('a saved conversation goes on, also with a model from another service', async () => {
  const { chat, ai, two } = start([show(mockup('One'))]);
  await chat.say({ text: 'A plant list' });
  const saved = chat.save();
  assert.ok(!saved.includes('secret'));
  const again = new MockupChat({ ai, model: 'one/m', instructions: 'Newer rules.', saved });
  assert.equal(again.spentUsd, chat.spentUsd);
  assert.deepEqual(again.versions, chat.versions);
  let sent = '';
  two.setResponses([(context) => { sent = JSON.stringify(context.messages); return edit('v1'); }]);
  again.use('two/m');
  assert.equal((await again.say({ text: 'Calmer' })).versions[0]!.id, 'v2');
  assert.match(sent, /A plant list/);
});

test('submitting gives a full build the agreed plan and every screen', async () => {
  const { chat } = start([show(mockup('One'))]);
  await chat.say({ text: 'x' });
  const { plan, layout } = chat.submit();
  let taken: unknown;
  assert.ok(!(await planTool('', (p) => { taken = p; }).run(plan)).isError);
  assert.deepEqual(taken, { decision: 'build', ...APP });
  assert.ok(layout.html.includes(YEAR.html) && layout.html.includes(DAY.html));
});

test('a change is exact or refused', () => {
  const base: Mockup = mockup('One');
  const css = (old: string, text: string) => change(base, { description: 'New.', edits: [{ in: 'css', old, new: text }] });
  assert.equal((css('var(--accent)', '$&$1') as Mockup).css, 'h1{color:$&$1}');
  assert.match((css('nothing', '') as string[])[0]!, /0 times/);
  assert.match((change(base, { description: 'New.', edits: [{ in: 'year', old: 'a', new: '' }] }) as string[])[0]!, /exactly once/);
  assert.match((change(base, { description: 'New.', edits: [{ in: 'gone', old: 'a', new: '' }] }) as string[])[0]!, /no screen/);
});

test('a mockup can be tapped through, and nothing in it can run or load', async (t) => {
  const browser = await chromium.launch({ channel: 'chrome', ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER, channel: undefined } : {}) });
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
  let asked = 0;
  const server = createServer((_, response) => { asked++; response.end(); });
  await new Promise<void>((done) => server.listen(0, '127.0.0.1', done));
  t.after(() => { server.closeAllConnections(); server.close(); });
  // Our check refuses this kind of content. The page has to hold without it too.
  const hostile = `</script><script>window.bad = 1</script><img src="http://127.0.0.1:${(server.address() as AddressInfo).port}/x.png" onerror="window.bad = 1">`;
  const link = `<svg width="200" height="60"><a><set attributeName="href" to="http://127.0.0.1:${(server.address() as AddressInfo).port}/"/><text y="30">Leave</text></a></svg>`;
  // Names like these can stand in front of the page's own functions, and <use> hides a link from its events.
  const shadows = '<img name="body"><img name="addEventListener"><form name="createElement"><input name="attributes"></form>'
    + `<svg width="200" height="60"><defs><a id="l" href="http://127.0.0.1:${(server.address() as AddressInfo).port}/"><text y="30">Hidden</text></a></defs><use href="#l"/></svg>`;
  page.setDefaultTimeout(3000);
  await page.setContent(await tappable(mockup('One', [{ ...YEAR, html: YEAR.html + shadows }, { ...DAY, html: DAY.html + link + hostile }])));
  assert.equal(await page.locator('[href], use, form, [name]:not(meta)').count(), 0);
  assert.equal(await page.locator('h1:visible').innerText(), 'My year');
  await page.getByText('Today').first().click();
  await page.locator('input:visible').check();
  await page.getByText('Back').click();
  await page.locator('button:visible').click();
  assert.ok(await page.locator('input:visible').isChecked(), 'what was ticked stays');
  await page.getByText('Leave').click();
  await page.getByText('Leave').click({ button: 'middle' });
  await page.waitForTimeout(300);
  assert.equal(await page.locator('h1:visible').innerText(), 'Today', 'a link leads nowhere');
  assert.equal(await page.evaluate(() => (window as { bad?: number }).bad), undefined);
  assert.equal(asked, 0);
});

test('only known elements and attributes are accepted, whatever tricks surround them', async () => {
  const out = 'https://other.example';
  const refused = [
    `<p>x</p><a href="${out}">x</a>`,
    `<p>x</p><img name="body"><a href="${out}">x</a>`,
    `<p>x</p><img name="querySelectorAll"><img name="createElement"><a href="${out}">x</a>`,
    '<p>x</p><form name="body"><input name="attributes"><input name="localName"></form>',
    `<p>x</p><svg><defs><a id="l" href="${out}"><text>x</text></a></defs><use href="#l"/></svg>`,
    `<p>x</p><svg><a><animate attributeName="href" values="${out}"/><text>x</text></a></svg>`,
    `<p>x</p><svg><a xlink:href="${out}"><text>x</text></a></svg>`,
    '<p>x</p><math><mi>x</mi></math>',
    `<p>x</p><img src="${out}/x.png">`,
    '<p onclick="x()">x</p>',
    '<p style="color:red">x</p>',
  ];
  const fine = '<h1 id="t" class="big">Hi</h1><section aria-labelledby="t"><label for="i">Name</label><input id="i" type="text" placeholder="Me" value="a">'
    + '<label><input type="radio" name="mood" checked> Calm</label><select><option selected>One</option></select><details open><summary>More</summary><p>Text</p></details>'
    + '<svg viewBox="0 0 10 10" width="48" height="48" role="img" aria-label="Dot"><defs><linearGradient id="g"><stop offset="0" stop-color="red"/></linearGradient></defs><circle cx="5" cy="5" r="4" fill="url(#g)" stroke-width="1"/><path d="M0 0L5 5"/></svg>'
    + '<img alt="" src="data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw=="></section>';
  const check = async (html: string) => (await drawScreens([{ id: 'one', html }], '', AbortSignal.timeout(20_000))).problems;
  assert.deepEqual(await check(fine), []);
  const found = await Promise.all([refused.slice(0, 4), refused.slice(4, 8), refused.slice(8)].map(async (part) => {
    const all: [string, string][] = [];
    for (const html of part) all.push([html, (await check(html)).join()]);
    return all;
  }));
  for (const [html, problems] of found.flat()) assert.match(problems, /can't be used/, html);
});
