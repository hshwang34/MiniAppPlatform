// What the designer says reaches the phone whole: nothing that is agreed to is cut without a word.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { join } from 'node:path';
import { test, type TestContext } from 'node:test';
import { demoAgent } from '../src/agent/demo.ts';
import type { AgentJob, CodingAgent } from '../src/agent/types.ts';
import type { Round, Said } from '../src/mockup/chat.ts';
import { ScriptedDesigner } from '../src/mockup/scripted.ts';
import type { StudioEvent } from '../src/contract/events.ts';
import { Store } from '../src/service/store.ts';
import { Studio } from '../src/service/studio.ts';
import { Versions } from '../src/deliver/versions.ts';
import { PNG_TEXT as PNG } from './fixtures.ts';
import { tempFolder, template } from './helpers.ts';

const requestId = () => `request-${randomUUID()}`;

async function studio(t: TestContext, designer: ScriptedDesigner, agent: CodingAgent = demoAgent()) {
  const home = await tempFolder(t);
  const store = await Store.open(join(home, 'studio'));
  const logs: string[] = [];
  const s = new Studio({
    guard: null,
    store,
    versions: new Versions(join(home, 'apps')),
    agent,
    model: 'test',
    instructions: { design: '', build: '' },
    template: await template(),
    designers: async () => designer,
    sign: () => Promise.reject(new Error('Nothing is signed here.')),
    log: (text) => void logs.push(text),
  });
  t.after(() => s.close());
  /** What came after `from`, once the work has ended. */
  const news = async (id: string, from = 0): Promise<StudioEvent[]> => {
    for (let i = 0; i < 400 && store.get(id).project.running; i++) await new Promise((r) => setTimeout(r, 50));
    assert.ok(!store.get(id).project.running, 'it ended');
    return store.get(id).events.slice(from);
  };
  return { s, store, logs, news };
}
const told = (events: StudioEvent[]) =>
  events.flatMap((e) => (e.type === 'said' && e.from === 'agent' ? [e.text] : [])).join('\n');
const LONG = (about: string) =>
  `${about} ${'is told here with every single word of it '.repeat(5)}`.slice(0, 190).trim();

test('an idea that has no place among the pictures is told in words, and pictures that exist are not drawn again', async (t) => {
  const idea = (name: string, html = `<main class="page"><h1>${name}</h1></main>`) => ({
    name,
    idea: `${name} opens at once.`,
    look: { theme: 'gone' } as never,
    html,
  });
  class Four extends ScriptedDesigner {
    override async say(): Promise<Round> {
      return {
        outcome: 'directions',
        text: 'Which is closer?',
        versions: [],
        costUsd: 0,
        directions: ['Shelf', 'Diary', 'Wall', 'Map'].map((n) => idea(n)),
        pictures: [1, 2, 3, 4].map(() => Buffer.from(PNG, 'base64')),
      };
    }
  }
  const { s, news, logs } = await studio(t, new Four());
  const events = await news((await s.start({ requestId: requestId(), text: 'Books' })).projectId);
  const last = events.at(-1)!;
  assert.ok(last.type === 'layouts', JSON.stringify(last));
  assert.deepEqual(
    last.layouts.map((l) => [l.name, l.picture.width]),
    [
      ['Shelf', 1],
      ['Diary', 1],
      ['Wall', 1],
    ],
  );
  assert.match(told(events), /Map: Map opens at once\./);
  assert.deepEqual(logs, []);
});

test("the check before a build shows every guess and change, also when the designer can't be reached", async (t) => {
  class Away extends ScriptedDesigner {
    override get guesses() {
      return ['Short.', LONG('Guess one') + LONG('and more')];
    }
    override get changes() {
      return Array.from({ length: 12 }, (_, i) => LONG(`Change ${i}`));
    }
    override async say(said: Said, options: { signal?: AbortSignal } = {}): Promise<Round> {
      return said.ready
        ? { outcome: 'failed', text: "The designer can't be reached.", versions: [], costUsd: 0 }
        : super.say(said, options);
    }
  }
  const { s, news } = await studio(t, new Away());
  const { projectId: id } = await s.start({ requestId: requestId(), text: 'Books' });
  await news(id);
  for (const text of ['Just me', 'List first']) {
    await s.message(id, { requestId: requestId(), text });
    await news(id);
  }
  const { lastEventId } = await s.ready(id, { requestId: requestId() });
  const events = await news(id, lastEventId),
    last = events.at(-1)!;
  assert.ok(last.type === 'proposal', JSON.stringify(last));
  assert.ok(
    last.guesses.length === 2 &&
      last.changes.length === 10 &&
      last.guesses.every((g) => g.length <= 300) &&
      last.changes.every((c) => c.length <= 200),
  );
  const seen = [...last.guesses, ...last.changes, told(events)].join('\n');
  for (const line of [
    LONG('Guess one') + LONG('and more'),
    ...Array.from({ length: 12 }, (_, i) => LONG(`Change ${i}`)),
  ])
    assert.ok(seen.includes(line), line);
});

test('the designer hears which photo is which, so that a cancelled one can be left out', async (t) => {
  const heard: Said[] = [];
  class Listens extends ScriptedDesigner {
    override async say(said: Said, options: { signal?: AbortSignal } = {}): Promise<Round> {
      heard.push(said);
      return super.say(said, options);
    }
  }
  const { s, store, news } = await studio(t, new Listens());
  const { projectId: id } = await s.start({
    requestId: requestId(),
    text: 'Books',
    photos: [{ type: 'image/png', data: PNG }],
  });
  await news(id);
  assert.deepEqual([heard[0]!.photos!.length, heard[0]!.photoNames], [1, store.get(id).work.said[0]!.photos]);
});

/** Stands in for the agent that builds. It keeps what it was given, and builds nothing. */
function builds() {
  const jobs: AgentJob[] = [];
  const agent: CodingAgent = {
    name: 'keeps',
    async *run(job) {
      jobs.push(job);
      yield { type: 'finished', reason: 'error', session: 's', costUsd: 0 };
    },
  };
  return { jobs, agent };
}

test('the build gets the photos of the wishes that count, not one that was sent with a cancelled wish', async (t) => {
  class Waits extends ScriptedDesigner {
    override async say(said: Said, options: { signal?: AbortSignal } = {}): Promise<Round> {
      if (said.text === 'Cancel this')
        await new Promise((stopped) => options.signal!.addEventListener('abort', stopped, { once: true }));
      return super.say(said, options);
    }
  }
  const { jobs, agent } = builds();
  const { s, store, news } = await studio(t, new Waits(), agent);
  const photos = [{ type: 'image/png' as const, data: PNG }];
  const { projectId: id } = await s.start({ requestId: requestId(), text: 'Books', photos });
  await news(id);
  for (const text of ['Just me', 'List first']) {
    await s.message(id, { requestId: requestId(), text });
    await news(id);
  }
  await s.message(id, { requestId: requestId(), text: 'Cancel this', photos });
  for (let i = 0; i < 100 && store.get(id).events.at(-1)!.type !== 'progress'; i++)
    await new Promise((r) => setTimeout(r, 20));
  await s.cancel(id, { requestId: requestId() });
  assert.ok((await news(id)).at(-1)!.type === 'stopped');
  const [kept, cancelled] = store
    .get(id)
    .events.flatMap((e) => (e.type === 'said' && e.from === 'person' && e.photos ? e.photos.map((p) => p.fileId) : []));
  assert.ok(kept && cancelled && kept !== cancelled);
  await s.ready(id, { requestId: requestId() });
  const open = (await news(id)).at(-1)!;
  assert.ok(open.type === 'proposal', JSON.stringify(open));
  await s.choose(id, { requestId: requestId(), eventId: open.id, choice: 'build' });
  await news(id);
  assert.deepEqual([store.get(id).work.said.flatMap((w) => w.photos), jobs[0]!.photos.length], [[kept], 1]);
  assert.ok(!jobs[0]!.request.includes('Cancel this') && jobs[0]!.request.includes('1 photos'), jobs[0]!.request);
});

test('the build gets every change in full, just as the person read it before they agreed', async (t) => {
  const changes = [
    ...Array.from({ length: 11 }, (_, i) => `Change ${i} is short.`),
    `${LONG('The long change')} ${LONG('goes on')}`,
  ];
  changes.unshift(changes.pop()!);
  class Tells extends ScriptedDesigner {
    override get changes() {
      return changes;
    }
  }
  const { jobs, agent } = builds();
  const { s, news } = await studio(t, new Tells(), agent);
  const { projectId: id } = await s.start({ requestId: requestId(), text: 'Books' });
  await news(id);
  for (const text of ['Just me', 'List first']) {
    await s.message(id, { requestId: requestId(), text });
    await news(id);
  }
  // An older check of the same draft says nothing about what was agreed to in the end.
  const last = changes.pop()!;
  changes.push('This was only in the first check.');
  await s.ready(id, { requestId: requestId() });
  const old = (await news(id)).at(-1)!;
  assert.ok(old.type === 'proposal', JSON.stringify(old));
  await s.choose(id, { requestId: requestId(), eventId: old.id, choice: 'not-yet' });
  changes.splice(-1, 1, last);
  await s.ready(id, { requestId: requestId() });
  const open = (await news(id)).at(-1)!;
  assert.ok(open.type === 'proposal' && open.id !== old.id && open.changes[0] !== changes[0], JSON.stringify(open));
  await s.choose(id, { requestId: requestId(), eventId: open.id, choice: 'build' });
  await news(id);
  const { request } = jobs[0]!;
  for (const line of changes) assert.equal(request.split(line).length, 2, `once and whole: ${line}`);
  assert.ok(!request.includes('only in the first check') && !request.includes(open.changes[0]!), request);
});

test('the prepared designer forgets a wish that was cancelled while it was being drawn, and its photo too', async () => {
  const designer = new ScriptedDesigner(),
    stop = new AbortController();
  for (const [i, text] of ['Books', 'Just me'].entries()) await designer.say({ text, photoNames: [`photo-${i}`] });
  const round = designer.say({ text: 'List first', photoNames: ['cancelled'] }, { signal: stop.signal });
  stop.abort();
  assert.equal((await round).outcome, 'stopped');
  const again = new ScriptedDesigner(designer.save());
  assert.deepEqual(
    [again.said, again.photoNames],
    [
      ['Books', 'Just me'],
      ['photo-0', 'photo-1'],
    ],
  );
  again.delivered();
  assert.deepEqual([again.said, again.photoNames], [[], []]);
});
