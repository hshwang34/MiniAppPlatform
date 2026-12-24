import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { test } from 'node:test';
import { fauxAssistantMessage, fauxProvider, fauxText, fauxToolCall, type FauxResponseStep } from '@earendil-works/pi-ai/providers/faux';
import { chromium } from 'playwright';
import { Ai } from '../src/ai/ai.ts';
import { MockupChat, MOCKUP_LIMITS, type Preview } from '../src/mockup/chat.ts';
import { mistakes, change, changeLines, numbered, type Mockup } from '../src/mockup/mockup.ts';
import { OWN, paint } from '../src/mockup/looks.ts';
import { drawScreens } from '../src/browser/pictures.ts';
import { tappable } from '../src/mockup/tap.ts';
import { planTool } from '../src/plan.ts';

const APP = { summary: 'A mood a day.', statements: ['One mood a day.', 'The year is one picture.', 'Moods can be changed.'], assumptions: ['The week starts on Monday.'] };
const YEAR = { id: 'year', title: 'Year', html: '<h1 id="title">My year</h1><button id="today" data-go="day">Today</button>' };
const DAY = { id: 'day', title: 'Day', html: '<h1>Today</h1><label><input type="checkbox"> Calm</label><button data-go="year">Back</button>' };
const LOOK = { theme: 'soft', color: 'green' } as const;
const mockup = (name: string, screens = [YEAR, DAY]) => ({ name, design: 'A quilt.', css: 'h1{color:var(--accent)}', screens, description: 'Different.', ...LOOK });
const own = (name: string, css = '.x-quilt{font:700 40px/1 Newsreader}', screens = [YEAR, DAY]) => { const { theme: _, color: __, ...m } = mockup(name, screens); return { ...m, css }; };
const kept = (name: string) => { const { theme: _, color: __, ...m } = mockup(name); return { ...m, look: LOOK }; };
const call = (name: string, input: object) => fauxAssistantMessage([fauxToolCall(name, input as never)], { stopReason: 'toolUse' });
const LEARNED = [{ about: 'for', text: 'To see a year of moods.' }, { about: 'moment', text: 'In bed.', guess: true }, { about: 'does', text: 'Pick one mood.' }, { about: 'keeps', text: 'A mood for each day.' }, { about: 'feel', text: 'Soft and green.' }];
const OPTIONS = [{ label: 'Just me' }, { label: 'My family', detail: 'Everyone has a color' }];
const show = (...mockups: object[]) => fauxAssistantMessage([fauxToolCall('show_mockups', { say: 'Two ideas.', mockups, app: APP } as never)], { stopReason: 'toolUse' });
const edit = (from: string, more: object = {}) => fauxAssistantMessage([fauxToolCall('change_mockup', {
  from, say: 'Calmer now.', parts: [{ screen: 'year', part: 'title', do: 'replace', html: '<h1 id="title">Calm year</h1>' }], description: 'Softer.', ...more } as never)], { stopReason: 'toolUse' });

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
    (context) => { seen.push(JSON.stringify(context.messages)); return edit('v2', { parts: [], name: 'Plain', lines: [{ line: 's2', text: 'The year is one calm picture.' }] }); },
  ]);
  const first = await chat.say({ text: 'My year in moods', photos: [Buffer.from('photo')] });
  assert.equal(first.outcome, 'shown', first.text);
  assert.deepEqual(first.versions.map((v) => [v.id, v.pictures.length]), [['v1', 2], ['v2', 2]]);
  assert.equal(one.state.callCount, 1, 'one request for one round');

  chat.look('v2');
  const second = await chat.say({ text: 'Calmer, please' });
  const v3 = second.versions[0]!;
  assert.deepEqual([v3.id, v3.from, v3.name, v3.screens[1]!.html], ['v3', 'v2', 'Day first', YEAR.html.replace('My year', 'Calm year')]);
  assert.equal(v3.screens[0], chat.versions[1]!.screens[0], 'a screen that was not mentioned is the same one');
  assert.deepEqual(v3.app, chat.versions[1]!.app, 'nothing about the app was said again');
  assert.match(seen[0]!, /looking at v2, \\"Day first\\"/);
  assert.ok(seen[0]!.includes(`Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`), 'example dates can be near today');
  assert.equal(v3.description, 'Softer.', 'the build also reads it, so it must fit the new version');
  assert.match(seen[0]!, /My year in moods/, 'the conversation goes on');
  assert.match(seen[0]!, /image\/jpeg/, 'with its photos');
  assert.equal(chat.versions[1]!.screens[1]!.html, YEAR.html, 'the older version is as it was');

  const third = (await chat.say({ text: 'One picture' })).versions[0]!;
  assert.deepEqual(third.app.statements.map((l) => l.text), ['One mood a day.', 'The year is one calm picture.', 'Moods can be changed.'], 'one line changed');
  const [before, after] = seen.map((m) => m.slice(0, -1)) as [string, string];
  assert.ok(after.startsWith(before), 'what was sent before stays as it was, so reading it again is cheap');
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
  await assert.rejects(chat.submit(), /no mockup/);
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
  assert.equal((await chat.say({ text: 'x' }, { signal: AbortSignal.abort() })).outcome, 'stopped');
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
  assert.deepEqual(again.versions, chat.versions.map(({ sharp: _, ...kept }) => kept), 'all but the sharp pictures, which are only for showing');
  assert.deepEqual([chat.versions[0]!.sharp?.length, chat.versions[0]!.parts?.length], [chat.versions[0]!.screens.length, chat.versions[0]!.screens.length]);
  let sent = '';
  two.setResponses([(context) => { sent = JSON.stringify(context.messages); return edit('v1'); }]);
  again.use('two/m');
  assert.equal((await again.say({ text: 'Calmer' })).versions[0]!.id, 'v2');
  assert.match(sent, /A plant list/);
});

test('submitting gives a full build the agreed plan and every screen', async () => {
  const { chat } = start([show(mockup('One'))]);
  await chat.say({ text: 'x' });
  const { plan, layout } = await chat.submit();
  let taken: unknown;
  assert.ok(!(await planTool('', (p) => { taken = p; }).run(plan)).isError);
  assert.deepEqual(taken, { decision: 'build', ...APP });
  assert.ok(layout.html.includes(YEAR.html) && layout.html.includes(DAY.html));
});

test('a change touches one part and nothing else', () => {
  const html = '<h1 id="t">A &amp; B</h1>\n<ul id="l"><li id="one">1<li id="two">2</ul><input id="i" value="x"><p>End</p>';
  const base: Mockup = { ...kept('One'), screens: [{ ...YEAR, html }, DAY], css: '.a{top:0}' };
  const after = (...parts: object[]) => {
    const next = change(base, { description: 'New.', parts: parts.map((p) => ({ screen: 'year', ...p })) as never });
    return Array.isArray(next) ? next : next.screens[0]!.html;
  };
  assert.equal(after({ part: 't', do: 'replace', html: '<h1 id="t">$&$1</h1>' }), html.replace('<h1 id="t">A &amp; B</h1>', () => '<h1 id="t">$&$1</h1>'));
  assert.equal(after({ part: 'one', do: 'remove' }), html.replace('<li id="one">1', ''));
  assert.equal(after({ part: 'two', do: 'before', html: '<li>x</li>' }, { part: 'l', do: 'end', html: '<li>3</li>' }), html.replace('<li id="two">2', '<li>x</li><li id="two">2<li>3</li>'));
  assert.equal(after({ part: 'i', do: 'after', html: '<p id="n">New</p>' }, { part: 'n', do: 'remove' }), html, 'a later step sees the earlier one');
  assert.match(after({ part: 'gone', do: 'remove' })[0]!, /no part "gone" in the screen "year"/);
  assert.match(after({ screen: 'gone', part: 't', do: 'remove' })[0]!, /no screen "gone"/);
  assert.match(after({ part: 't', do: 'after', html: '<b id="t">x</b>' }, { part: 't', do: 'remove' })[0]!, /2 parts/);
  assert.match(after({ part: 'i', do: 'end', html: 'x' })[0]!, /hold anything/);
  assert.equal((change(base, { description: 'New.', parts: [], css: '.a{top:1px}' }) as Mockup).css, '.a{top:0}\n.a{top:1px}', 'later rules win, so nothing is written again');
});

test('the description of the app changes line by line', () => {
  const app = numbered(APP);
  assert.deepEqual(app.statements.map((l) => l.id), ['s1', 's2', 's3']);
  const next = changeLines(app, [{ line: 's1', text: '' }, { line: 'new-statement', text: 'Works at night.' }, { line: 'a1', text: 'The week starts on Sunday.' }]);
  assert.ok(!Array.isArray(next));
  assert.deepEqual(next.statements, [{ id: 's2', text: APP.statements[1] }, { id: 's3', text: APP.statements[2] }, { id: 's4', text: 'Works at night.' }]);
  assert.deepEqual(next.assumptions, [{ id: 'a1', text: 'The week starts on Sunday.' }]);
  assert.equal(next.summary, APP.summary);
  assert.match((changeLines(app, [{ line: 's9', text: 'x' }]) as string[])[0]!, /no line "s9"/);
  assert.match((changeLines(app, [{ line: 's1', text: '' }]) as string[])[0]!, /3 to 8/);
  assert.match((changeLines(app, [{ line: 'summary', text: '' }]) as string[])[0]!, /summary/);
});

test('a draft is seen while it is still being written', async () => {
  const { chat } = start([show(mockup('One'), mockup('Two')), edit('v1', { lines: [{ line: 's1', text: 'One mood a day, at most.' }] })]);
  const seen: Preview[] = [];
  const words: string[] = [];
  const first = await chat.say({ text: 'x' }, { onSay: (w) => { assert.equal(seen.length, 0, 'the words come first'); words.push(w); }, onShow: (p) => { assert.equal(chat.versions.length, 0, 'before the round ends'); seen.push(p); } });
  assert.deepEqual(seen.map((p) => [p.id, p.screens.length]).slice(0, 2), [['v1', 1], ['v1', 2]], 'one screen at a time');
  assert.equal(seen.at(-1)!.id, 'v2');
  assert.deepEqual(words, ['Two ideas.']);
  assert.ok(seen.every((p) => p.say === 'Two ideas.'));
  for (const v of first.versions) assert.deepEqual(seen.findLast((p) => p.id === v.id)!.screens, v.screens, 'and then exactly what is kept');
  seen.length = 0;
  const { versions: [v3] } = await chat.say({ text: 'Calmer' }, { onShow: (p) => seen.push(p) });
  assert.deepEqual(seen.map((p) => [p.id, p.screens]), [['v3', v3!.screens]], 'once, as soon as the drawing is whole');
});

test('a half-written draft is never seen, whatever order the AI writes in', async () => {
  const { chat } = start([
    call('show_mockups', { say: 'One.', app: APP, mockups: [mockup('One')] }),
    call('change_mockup', { say: 'Done.', from: 'v1', description: 'Everything about it is new, and this is long enough to arrive in several pieces.', parts: [{ screen: 'year', part: 'title', do: 'replace', html: '<h1 id="title">A long new title</h1>' }], css: 'h1{margin:0}' }),
    call('change_mockup', { say: 'Done.', from: 'v2', parts: [], description: 'Only the arrangement is new, which arrives after this text and its several pieces.', css: 'h1{margin:9px}' }),
  ]);
  const seen: Preview[] = [];
  const { versions: [v1] } = await chat.say({ text: 'x' }, { onShow: (p) => seen.push(p) });
  for (const p of seen) for (const [i, s] of p.screens.entries()) assert.deepEqual(s, v1!.screens[i]);
  seen.length = 0;
  const { versions: [v2] } = await chat.say({ text: 'y' }, { onShow: (p) => seen.push(p) });
  assert.deepEqual(seen.map((p) => [p.screens, p.css]), [[v2!.screens, v2!.css]], 'never the old drawing under a new name');
  seen.length = 0;
  const { versions: [v3] } = await chat.say({ text: 'z' }, { onShow: (p) => seen.push(p) });
  assert.deepEqual(seen.map((p) => p.css), [v3!.css]);
});

test('a look that is still being written, or comes last, stops nothing', async () => {
  const { theme, color, ...rest } = mockup('One');
  const { chat } = start([call('show_mockups', { say: 'One.', app: APP, mockups: [{ ...rest, theme: 'notebook', color }, { ...rest, name: 'Two', color, theme }] })]);
  const seen: Preview[] = [];
  const round = await chat.say({ text: 'x' }, { onShow: (p) => seen.push(p) });
  assert.equal(round.outcome, 'shown');
  assert.deepEqual(chat.versions.map((v) => v.look.theme), ['notebook', 'soft']);
  assert.deepEqual(seen.filter((p) => p.id === 'v1').at(-1)!.look, chat.versions[0]!.look);
});

test('a new design is all its own, is seen as soon as it can be, and reaches the real app whole', async () => {
  const { chat } = start([show(own('One')), edit('v1', { css: ':root{--board:#e4572e}' })]);
  const seen: Preview[] = [];
  const { versions: [v1] } = await chat.say({ text: 'x' }, { onShow: (p) => seen.push(p) });
  assert.deepEqual([v1!.look.theme, v1!.design], ['own', 'A quilt.']);
  assert.ok(seen.length && seen.every((p) => p.css === v1!.css), 'never without its style sheet');
  const { versions: [v2] } = await chat.say({ text: 'Orange' });
  assert.deepEqual([v2!.look.theme, v2!.design, v2!.css], ['own', 'A quilt.', `${v1!.css}\n:root{--board:#e4572e}`]);
  const page = await tappable(v2!);
  assert.ok(page.includes("font-family: 'Newsreader'") && !page.includes("font-family: 'Nunito'"), 'only the letters it uses');
  assert.ok(!page.includes('.hero'), 'no ready-made parts');
  const { layout, design } = await chat.submit();
  assert.match(design, /^@layer theme, base, components, utilities;\n@import '\.\/kit\/font-sans\.css';\n@import '\.\/kit\/font-label\.css';\n@import '\.\/kit\/font-title\.css';\n@import '\.\/kit\/font-dots\.css';\n@import '\.\/kit\/font-serif\.css';\n@layer components\{/);
  assert.ok(design.includes('--board:#e4572e') && !design.includes('@font-face'));
  assert.match(layout.description, /A quilt\./);
});

test('what looks broken is mended alone, once, and then the person judges', async () => {
  const said: string[] = [];
  const over = [{ ...YEAR, html: `<h1 id="title">My year</h1><p id="low" class="x-low">So far</p><button data-go="day">Today</button>` }, DAY];
  const css = '.x-low{margin-top:-24px}';
  const keep = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { said.push(JSON.stringify(context.messages.at(-1))); return step; };
  const { chat } = start([show(own('One', css, over)), keep(edit('v1', { parts: [], css: '.x-low{margin-top:9px}' })), edit('v1', { parts: [], css: '.x-low{margin-top:-24px}' }), edit('v2', { parts: [], css: '.x-low{color:#222}' })]);
  const first = await chat.say({ text: 'x' });
  assert.match(said[0]!, /run into .*change_mockup with from \\"v1\\"/);
  assert.deepEqual(first.versions.map((v) => [v.id, v.from, v.css]), [['v1', undefined, `${css}\n.x-low{margin-top:9px}`]]);
  const second = await chat.say({ text: 'Closer' });
  assert.deepEqual([second.outcome, second.versions[0]?.id, second.versions[0]?.from, second.versions[0]?.pictures.length], ['shown', 'v2', 'v1', 2], 'one more try, and it is shown as it is');
});

test('going back, or many changes, starts from a clean copy', async () => {
  const sent: string[] = [];
  const keep = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { sent.push(JSON.stringify(context.messages)); return step; };
  const { chat } = start([
    keep(show(mockup('One'), mockup('Two'))), keep(edit('v1')), keep(fauxAssistantMessage([fauxText('Which color?')])), keep(edit('v1')),
    ...Array.from({ length: MOCKUP_LIMITS.changesUntilCopy + 1 }, (_, i) => keep(edit(`v${i + 4}`))),
  ]);
  await chat.say({ text: 'First idea', photos: [Buffer.from('photo')] });
  await chat.say({ text: 'Calmer' });
  await chat.say({ text: 'Another color' });
  chat.look('v1');
  await chat.say({ text: 'From here' });
  const messages = JSON.parse(sent[3]!) as { role: string }[];
  assert.deepEqual(messages.map((m) => m.role), ['system', 'user'], 'the small steps are gone');
  for (const words of ['Rules.', 'First idea', 'Calmer', 'Another color', 'Which color?', 'From here', 'My year', 'One mood a day.', '"Two\\"', 'image/jpeg']) assert.ok(sent[3]!.includes(words.replace('"Two\\"', '\\"Two\\"')), words);
  assert.ok(!sent[3]!.includes('Calm year'), 'only the version they look at is copied');
  for (let i = 0; i <= MOCKUP_LIMITS.changesUntilCopy; i++) assert.equal((await chat.say({ text: `Step ${i}` })).outcome, 'shown');
  const lengths = sent.slice(4).map((m) => (JSON.parse(m) as unknown[]).length);
  assert.equal(lengths.filter((n) => n === 2).length, 1, `a clean copy after ${MOCKUP_LIMITS.changesUntilCopy} changes`);
});

test('a drawing kept for repeating takes no room, and things side by side line up', async (t) => {
  const browser = await chromium.launch({ channel: 'chrome', ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER, channel: undefined } : {}) });
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
  await page.setContent(await tappable({ name: 'x', look: LOOK, screens: [{ id: 'one', title: 'One', html: '<svg hidden><symbol id="leaf" viewBox="0 0 9 9"><circle r="4"/></symbol></svg><h1>Plants</h1><div class="row"><button>-</button><label><input aria-label="kg" value="80"></label><button>+</button></div>' }] }));
  assert.ok((await page.locator('h1').boundingBox())!.y < 60, 'nothing above the title');
  const [button, field] = [(await page.locator('main .row button').first().boundingBox())!, (await page.locator('main .row input').boundingBox())!];
  assert.ok(Math.abs(button.y + button.height / 2 - field.y - field.height / 2) < 1);
});

test('a draft only uses letters that the phone has too', () => {
  const draft = (css: string) => mistakes({ screens: [{ id: 'one', title: 'One', html: '<p>x</p>' }], css });
  assert.match(draft('b{font-family:casual,cursive}').join(), /font-family/);
  assert.match(draft("b{color:red;font-family : Impact}").join(), /font-family/);
  assert.deepEqual(draft('b{font-family:var(--text-font);font-weight:900}i{font-family:inherit}'), []);
  const free = (css: string) => mistakes({ screens: [{ id: 'one', title: 'One', html: '<p>x</p>' }], css, look: OWN });
  assert.match(free('b{font:700 40px/1 Impact}').join(), /Impact.*Newsreader/);
  assert.match(free('@import "x.css";').join(), /load/);
  assert.deepEqual(free("b{font:700 40px/1 'Newsreader',serif}i{font-family:Doto}u{font:inherit;font-size:9px}"), []);
});

test('the designer sees the screen that someone means', async () => {
  const pictures: number[] = [];
  const keep = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { const { content } = context.messages.at(-1)!; pictures.push((content as { type: string }[]).filter((c) => c.type === 'image').length); return step; };
  const { chat } = start([show(mockup('One')), keep(edit('v1')), keep(edit('v2')), keep(edit('v3'))]);
  await chat.say({ text: 'x' });
  await chat.say({ text: 'This one', on: { screen: 'day' } });
  await chat.say({ text: 'And the first', on: { screen: 'year' } });
  chat.wear('v3', { theme: 'plain', color: 'gray' });
  await chat.say({ text: 'And this', on: { screen: 'day' } });
  assert.deepEqual(pictures, [1, 0, 0], 'not twice, and not in a look it no longer has');
});

test('a clean copy is sent once, also when the answer was only words', async () => {
  const lengths: number[] = [];
  const keep = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { lengths.push(context.messages.length); return step; };
  const words = () => fauxAssistantMessage([fauxText('Which color?')]);
  const { chat, ai } = start([keep(show(mockup('One'))), keep(edit('v1')), keep(words()), keep(words()), keep(edit('v1'))]);
  await chat.say({ text: 'x' });
  await chat.say({ text: 'Calmer' });
  chat.look('v1');
  await chat.say({ text: 'Hm' });
  const again = new MockupChat({ ai, model: 'one/m', instructions: 'Rules.', saved: chat.save() });
  await again.say({ text: 'Not sure' });
  assert.equal((await again.say({ text: 'Blue' })).outcome, 'shown');
  assert.deepEqual(lengths.slice(2), [2, 4, 6]);
});

test('the AI can read a version that is no longer in the conversation', async () => {
  let answer = '';
  const { chat, one } = start([
    show(mockup('One'), mockup('Two', [{ ...YEAR, html: YEAR.html.replace('My year', 'Second') }, DAY])),
    fauxAssistantMessage([fauxToolCall('read_version', { version: 'v2' })], { stopReason: 'toolUse' }),
    (context) => { answer = JSON.stringify(context.messages.at(-1)); return edit('v2'); },
  ]);
  await chat.say({ text: 'x' });
  assert.equal((await chat.say({ text: 'The title of the second one' })).versions[0]!.from, 'v2');
  assert.match(answer, /Second/);
  assert.equal(one.state.callCount, 3);
});

test('each draft has its own look, and changing it needs no AI', async () => {
  const { chat, one } = start([show(mockup('One'), { ...mockup('Two'), theme: 'poster', color: undefined }), edit('v2', { parts: [], theme: 'arcade' }), edit('v2')]);
  await chat.say({ text: 'x' });
  assert.deepEqual(chat.versions.map((v) => v.look), [LOOK, { theme: 'poster', color: 'orange' }], 'a theme brings a color');
  assert.equal((await chat.say({ text: 'Like a game' })).versions[0]!.look.theme, 'arcade');
  chat.wear('v2', { theme: 'receipt', color: 'blue' });
  assert.equal(one.state.callCount, 2);
  chat.look('v2');
  assert.deepEqual((await chat.say({ text: 'Calmer' })).versions[0]!.look, { theme: 'receipt', color: 'blue' }, 'the next draft keeps what they put on');
  assert.throws(() => chat.wear('v2', { theme: 'nothing', color: 'blue' }), /no such look/i);
  const { layout, design } = await chat.submit();
  assert.ok(design.includes(paint({ theme: 'receipt', color: 'blue' }, 'light').board!) && design.includes('h1{color:var(--accent)}'));
  assert.match(design, /^@layer theme, base, components, utilities;\n@import '\.\/kit\/font-mono\.css';/, 'the real app gets its font from the kit');
  assert.ok(!design.includes('/*') && !design.includes('@font-face'), 'the checks refuse these in an app');
  assert.equal(layout.css, '', 'the design is a file, so it is not told twice');
});

test('the designer asks first, a few times at most, and the answers go along', async () => {
  const seen: string[] = [];
  const keep = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { seen.push(JSON.stringify(context.messages.at(-1))); return step; };
  const ask = (question: string) => call('ask', { question, options: OPTIONS, learned: LEARNED.slice(0, 1) });
  const { chat } = start([ask('Who is it for?'), keep(ask('When?')), keep(ask('What else?')), keep(ask('One more?')), keep(show(mockup('One')))]);
  const first = await chat.say({ text: 'A mood thing' });
  assert.deepEqual([first.outcome, first.ask?.question, first.ask?.options], ['asked', 'Who is it for?', OPTIONS]);
  assert.deepEqual(chat.brief, { for: { text: 'To see a year of moods.' } });
  assert.deepEqual(chat.missing, ['moment', 'does', 'keeps', 'feel']);
  await chat.say({ text: 'Just me' });
  assert.match(seen[0]!, /don't know yet: .*When you use it/);
  await chat.say({ text: 'At night' });
  assert.equal((await chat.say({ text: 'Nothing' })).outcome, 'shown', 'the fourth question is refused');
  assert.match(seen[3]!, /[Ss]how/);
  assert.deepEqual(chat.said, ['A mood thing', 'After the question “Who is it for?”: Just me', 'After the question “When?”: At night', 'After the question “What else?”: Nothing']);
  const again = new MockupChat({ ai: start([]).ai, model: 'one/m', instructions: 'Rules.', saved: chat.save() });
  assert.deepEqual([again.brief, again.said], [chat.brief, chat.said]);
});

const DIRECTIONS = [
  { name: 'Year wall', design: 'A wall.', css: '', theme: 'soft', color: 'green', idea: 'The year is all you see.', html: '<h1>2026</h1><b class="big">Calm</b>' },
  { name: 'One question', design: 'A lamp.', css: 'b{font-size:90px}', theme: 'signal', idea: 'It asks once a day.', html: '<p class="mark">Today</p><b class="big">?</b>' },
];

test('directions are different ideas, each with a look and a picture of its own, and can be seen one by one', async () => {
  const { chat } = start([call('offer_directions', { say: 'Which one is closest?', directions: DIRECTIONS, learned: LEARNED.slice(0, 1) }), show(mockup('Year wall'))]);
  const seen: number[] = [];
  const round = await chat.say({ text: 'A mood a day' }, { onOffer: ({ say, directions }) => { assert.equal(say, 'Which one is closest?'); seen.push(directions.length); } });
  assert.equal(round.outcome, 'directions');
  assert.deepEqual(round.directions!.map((d) => [d.name, d.look, d.html]), [['Year wall', LOOK, DIRECTIONS[0]!.html], ['One question', { theme: 'signal', color: 'red' }, DIRECTIONS[1]!.html]]);
  assert.equal(seen[0], 1, 'the first can be seen while the second is written');
  assert.equal(chat.versions.length, 0, 'a direction is no draft yet');
  assert.equal((await chat.say({ text: 'Year wall' })).outcome, 'shown');
});

test('a draft that looks broken goes back to the AI', async () => {
  const problems: string[] = [];
  const wide = { ...YEAR, html: '<h1 id="title">My year</h1><p id="long">Donaudampfschifffahrtsgesellschaftskapitaensmuetzenabzeichen</p><button data-go="day">Today</button>' };
  const { chat } = start([show({ ...mockup('One', [wide, DAY]), css: '#long{font-size:40px;overflow-wrap:normal}' }), (context) => { problems.push(JSON.stringify(context.messages.at(-1))); return show(mockup('One')); }]);
  assert.equal((await chat.say({ text: 'x' })).outcome, 'shown');
  assert.match(problems[0]!, /wider than the screen/);
  const night = start([show({ ...mockup('One'), css: ':root{--board:#111}h1{color:#222}' }), (context) => { problems.push(JSON.stringify(context.messages.at(-1))); return show(mockup('One')); }]);
  assert.equal((await night.chat.say({ text: 'x' })).outcome, 'shown');
  assert.match(problems[1]!, /By day, this text is hard to read/);
});

test('a direction without words, or with a name that is taken, goes back to the AI', async () => {
  const problems: string[] = [];
  const next = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { problems.push(JSON.stringify(context.messages.at(-1))); return step; };
  const offer = (...directions: object[]) => call('offer_directions', { say: 'Which?', directions });
  const { chat } = start([offer(DIRECTIONS[0]!, { ...DIRECTIONS[1]!, html: '<div></div>' }), next(offer(DIRECTIONS[0]!, { ...DIRECTIONS[1]!, name: 'year wall' })), next(offer(...DIRECTIONS))]);
  assert.equal((await chat.say({ text: 'x' })).outcome, 'directions');
  assert.match(problems[0]!, /One question.*no text/);
  assert.match(problems[1]!, /own name/);
});

test('a draft comes with things to try next', async () => {
  const ideas = ['Droop when thirsty', 'Sort by room'];
  const { chat } = start([call('show_mockups', { say: 'One.', mockups: [mockup('One')], app: APP, ideas }), edit('v1', { ideas: ['Show last year'] })]);
  assert.deepEqual((await chat.say({ text: 'x' })).ideas, ideas);
  assert.deepEqual((await chat.say({ text: 'Droop when thirsty' })).ideas, ['Show last year']);
});

test('someone who is ready gets the check before the build, and nothing else', async () => {
  const problems: string[] = [];
  const next = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { problems.push(JSON.stringify(context.messages.at(-1))); return step; };
  const { chat } = start([
    show(mockup('One')),
    call('ask', { question: 'What happens at midnight?', options: OPTIONS }), next(edit('v1')),
    next(call('propose_build', { say: 'Good to go?', learned: LEARNED, lines: [{ line: 'new-assumption', text: 'A new day starts at midnight.' }, { line: 's1', text: 'One mood a day, at most.' }] })),
  ]);
  await chat.say({ text: 'x' });
  const round = await chat.say({ text: 'I like it', ready: true });
  assert.equal(round.outcome, 'ready');
  for (const p of problems) assert.match(p, /propose_build/);
  assert.equal(chat.versions.length, 1, 'the draft they like stays as it is');
  assert.deepEqual(chat.current!.app.assumptions.map((l) => l.text), ['The week starts on Monday.', 'A new day starts at midnight.'], 'what was open is a guess they can read');
  assert.equal(chat.current!.app.statements[0]!.text, 'One mood a day, at most.');
});

test('nothing is ready to build before the designer knows enough', async () => {
  const problems: string[] = [];
  const next = (step: ReturnType<typeof show>): FauxResponseStep => (context) => { problems.push(JSON.stringify(context.messages.at(-1))); return step; };
  const ready = (more: object = {}) => call('propose_build', { say: 'Good to go?', ...more });
  const { chat } = start([
    ready(), next(show(mockup('One'))), ready({ learned: LEARNED.slice(0, 3) }), next(ready({ learned: LEARNED })),
    ready(), next(ready({ changes: ['The title is calmer.'] })),
  ]);
  assert.equal((await chat.say({ text: 'Build it' })).outcome, 'shown');
  assert.match(problems[0]!, /no mockup/i);
  const round = await chat.say({ text: 'Good to go?' });
  assert.match(problems[1]!, /What it remembers/);
  assert.equal(round.outcome, 'ready');
  assert.equal(round.versions.length, 0);
  assert.equal(chat.missing.length, 0);

  // After the build, the same conversation goes on.
  const { plan } = await chat.submit();
  assert.deepEqual(plan.assumptions, ['The week starts on Monday.', 'When you use it: In bed.'], 'the person agrees to every guess');
  chat.delivered(1, 'v1');
  assert.deepEqual(chat.said, [], 'a later build hears only what is new');
  const change = await chat.say({ text: 'A calmer title' });
  assert.match(problems[2]!, /changes/);
  assert.deepEqual([change.outcome, change.changes], ['ready', ['The title is calmer.']]);
  assert.deepEqual(chat.said, ['A calmer title']);
});

test('the designer knows about the real app', async () => {
  let sent = '';
  const { chat } = start([show(mockup('One')), (context) => { sent = JSON.stringify(context.messages.at(-1)); return edit('v1'); }]);
  await chat.say({ text: 'x' });
  chat.delivered(2, 'v1');
  await chat.say({ text: 'The total is wrong', usingApp: true });
  assert.match(sent, /version 2, was made from v1/);
  assert.match(sent, /using the real app/);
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
  // Names like these can stand in front of the page's own functions, and <use> could hide a link from its events.
  const shadows = '<img name="body"><img name="addEventListener"><form name="createElement"><input name="attributes"></form>'
    + `<svg width="200" height="60"><defs><a id="l" href="http://127.0.0.1:${(server.address() as AddressInfo).port}/"><text y="30">Hidden</text></a></defs><use href="#l"/></svg>`;
  page.setDefaultTimeout(3000);
  await page.setContent(await tappable({ ...kept('One'), screens: [{ ...YEAR, html: YEAR.html + shadows }, { ...DAY, html: DAY.html + link + hostile }] }));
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

test('a repeated drawing is copied, so nothing in the page points anywhere', async (t) => {
  const browser = await chromium.launch({ channel: 'chrome', ...(process.env.MINIAPP_BROWSER ? { executablePath: process.env.MINIAPP_BROWSER, channel: undefined } : {}) });
  t.after(() => browser.close());
  const page = await browser.newPage();
  const leaf = (id: string, html: string) => ({ id, title: id, html: `<p>${id}</p><svg hidden><symbol id="leaf" viewBox="0 0 9 9"><circle id="c" r="4"/></symbol></svg>${html}` });
  await page.setContent(await tappable({ name: 'x', look: LOOK, screens: [leaf('one', '<svg id="two" viewBox="0 0 9 9"><use href="#leaf"/></svg>'), leaf('two', '<svg viewBox="0 0 9 9"><use href="#leaf" width="4"/></svg>')] }));
  assert.equal(await page.locator('use, [href]').count(), 0);
  assert.equal(await page.locator('main svg svg circle').count(), 2);
  assert.equal(await page.locator('main svg svg circle[id]').count(), 0);
});

test('only known elements and attributes are accepted, whatever tricks surround them', async () => {
  const out = 'https://other.example';
  const refused = [
    `<p>x</p><a href="${out}">x</a>`,
    `<p>x</p><img name="body"><a href="${out}">x</a>`,
    `<p>x</p><img name="querySelectorAll"><img name="createElement"><a href="${out}">x</a>`,
    '<p>x</p><form name="body"><input name="attributes"><input name="localName"></form>',
    `<p>x</p><svg><defs><a id="l" href="${out}"><text>x</text></a></defs><use href="#l"/></svg>`,
    '<p>x</p><svg><g id="g"><circle r="4"/></g><use href="#g"/></svg>',
    '<p>x</p><svg><symbol id="a"><circle r="4"/></symbol><symbol id="b"><use href="#a"/><use href="#a"/></symbol><use href="#b"/></svg>',
    `<p>x</p><svg><symbol id="a"><circle r="4"/></symbol><use href="${out}/x.svg#a"/></svg>`,
    '<p>x</p><svg><use href="#nowhere"/></svg>',
    '<p>x</p><svg><symbol id="a"><circle r="4"/></symbol><g id="a"><circle r="4"/></g><use href="#a"/></svg>',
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
    + '<svg hidden><symbol id="leaf" viewBox="0 0 9 9"><circle r="4"/></symbol></svg><svg viewBox="0 0 9 9"><use href="#leaf"/></svg>'
    + '<img alt="" src="data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw=="></section>';
  const check = async (html: string) => (await drawScreens([{ id: 'one', html }], '', AbortSignal.timeout(20_000))).problems;
  assert.deepEqual(await check(fine), []);
  const found = await Promise.all([refused.slice(0, 5), refused.slice(5, 10), refused.slice(10)].map(async (part) => {
    const all: [string, string][] = [];
    for (const html of part) all.push([html, (await check(html)).join()]);
    return all;
  }));
  for (const [html, problems] of found.flat()) assert.match(problems, /can't be used/, html);
  // What the check reads and what a page reads can differ. Only what the check kept is drawn.
  assert.deepEqual(await check('<col><meta http-equiv="refresh" content="0"><iframe srcdoc="x"></iframe><h1>Hidden from the check</h1>'), ['Screen "one": It shows no text.']);
  assert.deepEqual(await check('<h1>Hi</h1><body onload="go()" style="display:none">'), [], 'a second body adds nothing');
});
