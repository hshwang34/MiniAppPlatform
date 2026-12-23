import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { readdir, readFile, utimes, writeFile } from 'node:fs/promises';
import { request as httpRequest } from 'node:http';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { Ajv2020 } from 'ajv/dist/2020.js';
import { unzipSync } from 'fflate';
import { demoAgent, prepared } from '../src/agent/demo.ts';
import { ScriptedAgent } from '../src/agent/scripted.ts';
import type { CodingAgent } from '../src/agent/types.ts';
import { packageVersion } from '../src/deliver.ts';
import type { Checked, Checker } from '../src/checks.ts';
import { describeApp, isMoment } from '../src/manifest.ts';
import { closeSandbox } from '../src/sandbox.ts';
import type { Accepted, Project, StudioEvent } from '../src/service/contract.ts';
import { startServer } from '../src/service/server.ts';
import { Store } from '../src/service/store.ts';
import { Studio } from '../src/service/studio.ts';
import { Versions, type Version } from '../src/versions.ts';
import { signingTools, tempFolder, template } from './helpers.ts';

after(closeSandbox);

const TOKEN = 't'.repeat(43);
const PNG = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
const ajv = new Ajv2020({ allowUnionTypes: true, formats: { 'date-time': isMoment } })
  .addSchema(JSON.parse(readFileSync(join(import.meta.dirname, '../contract/studio-api/schema.json'), 'utf8')), 'api');
const fits = (kind: string, body: unknown) => assert.ok(ajv.validate(`api#/$defs/${kind}`, body), `${kind}: ${ajv.errorsText()} ${JSON.stringify(body)}`);

/** Reads the description but skips the build and the browser, which have their own tests. */
const quick = (versions: Versions, compared: (number | null)[]) => async (id: string, delivered: number | null): Promise<Checker> => {
  compared.push(delivered);
  const versionCode = ((await versions.latest(id))?.number ?? 0) + 1;
  return {
    async check(source): Promise<Checked> {
      const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id, versionCode });
      if (source.get('src/App.tsx')!.includes('data-broken')) return { passed: false, ran: ['types'], shots: [], problems: [{ group: versionCode > 1 ? 'data' : 'types', message: 'missing is not defined' }] };
      const web = new Map([['index.html', Buffer.from(`<p>${versionCode}</p>`)]]);
      return { passed: true, problems: [], ran: ['rules'], shots: [{ name: 'First screen', png: Buffer.from(PNG, 'base64') }], app: { source, description: app!, manifest: manifest!, web } };
    },
  };
};

interface Setup { real?: boolean; agent?: CodingAgent; folder?: string; sign?: (version: Version) => Promise<string>; heartbeatMs?: number }
async function service(t: TestContext, { real, agent = demoAgent(), folder, sign, heartbeatMs }: Setup = {}) {
  let stop = async () => {};
  const close = async () => {
    const last = stop;
    stop = async () => {};
    await last();
  };
  t.after(close); // Before the folder is removed.
  const home = folder ?? await tempFolder(t);
  const signed: number[] = [];
  const logs: string[] = [];
  /** The version that each build was compared with. */
  const compared: (number | null)[] = [];
  const store = await Store.open(join(home, 'studio'));
  const versions = new Versions(join(home, 'apps'));
  const log = (text: string) => void logs.push(text);
  const studio = new Studio({
    store, versions, agent, model: 'test', instructions: { design: '', build: '' }, template: await template(), log,
    ...(real ? {} : { checker: quick(versions, compared) }),
    sign: real ? async (version) => packageVersion(versions, version, await signingTools(t)) : sign ?? (async (version) => {
      signed.push(version.number);
      const file = join(home, `package-${version.number}`);
      await writeFile(file, `package ${version.number}`);
      return file;
    }),
  });
  const server = await startServer({ store, studio, agent: agent.name, token: TOKEN, port: 0, heartbeatMs, log });
  await studio.resume();
  stop = async () => {
    await server.close();
    await studio.close();
  };

  const base = `http://127.0.0.1:${server.port}/v1`;
  const headers = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' };
  const get = async <T>(path: string) => (await fetch(`${base}/${path}`, { headers })).json() as Promise<T>;
  const post = async (path: string, body: object, status = 202) => {
    const response = await fetch(`${base}/${path}`, { method: 'POST', headers, body: JSON.stringify({ requestId: `request-${randomUUID()}`, ...body }) });
    const answer = await response.json() as Accepted & { error?: { code: string } };
    assert.equal(response.status, status, JSON.stringify(answer));
    fits(status === 202 ? 'accepted' : 'error', answer);
    return answer;
  };
  /** Reads events until one of `type` comes after `after`. */
  const until = async (id: string, type: string, after = 0, ms = 20_000): Promise<StudioEvent[]> => {
    const response = await fetch(`${base}/projects/${id}/events?after=${after}`, { headers, signal: AbortSignal.timeout(ms) });
    const seen: StudioEvent[] = [];
    let text = '';
    for await (const part of response.body!.pipeThrough(new TextDecoderStream())) {
      text += part;
      const blocks = text.split('\n\n');
      text = blocks.pop()!;
      for (const block of blocks) {
        const data = /^data: (.*)$/m.exec(block)?.[1];
        if (!data) continue;
        const event = JSON.parse(data) as StudioEvent;
        fits('event', event);
        assert.ok(block.startsWith(`id: ${event.id}\nevent: ${event.type}\n`));
        seen.push(event);
        if (event.type === type) return seen;
      }
    }
    throw new Error(`The stream ended without ${type}.`);
  };
  const project = async (id: string) => {
    const body = await get<Project>(`projects/${id}`);
    fits('project', body);
    return body;
  };
  return { home, base, headers, port: server.port, get, post, until, project, signed, logs, compared, close, versions, studio, store };
}

const types = (events: StudioEvent[]) => events.filter((e) => e.type !== 'progress').map((e) => e.type).join(' ');

test('from a request to a signed app, and then a second version', async (t) => {
  const s = await service(t);
  fits('status', await s.get('status'));
  const { projectId: id, lastEventId } = await s.post('projects', { text: 'A list of my books', photos: [{ type: 'image/png', data: PNG }] });
  assert.equal(lastEventId, 1);
  const planned = await s.until(id, 'layouts');
  assert.equal(types(planned), 'said plan layouts');
  const layouts = planned.at(-1)!;
  assert.ok(layouts.type === 'layouts' && planned[0]!.type === 'said');
  const [photo] = planned[0]!.type === 'said' ? planned[0]!.photos! : [];
  for (const [file, type] of [[photo!.fileId, 'image/jpeg'], [layouts.layouts[1]!.picture.fileId, 'image/png']]) {
    const response = await fetch(`${s.base}/files/${file}`, { headers: s.headers });
    assert.equal(response.headers.get('content-type'), type);
    assert.ok((await response.arrayBuffer()).byteLength > 100);
  }
  assert.deepEqual([(await s.project(id)).running, (await s.project(id)).openEventId], [false, layouts.id]);

  await s.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-2' });
  const built = await s.until(id, 'preview', layouts.id);
  assert.equal(types(built), 'answered preview', 'the plan is not made twice');
  const preview = built.at(-1)!;
  assert.ok(preview.type === 'preview');
  assert.deepEqual(preview.stores, [{ title: 'Book', fields: ['Title', 'Added', 'Status'] }]);
  assert.ok(preview.tools.some((tool) => tool.title === 'Find Book' && !tool.changes));
  assert.deepEqual([s.signed, await s.versions.numbers((await s.project(id)).appId ?? 'a.b')], [[], []], 'nothing is kept or signed before the approval');

  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const file = Buffer.from(await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer());
  assert.equal(file.toString(), 'package 1');
  assert.equal(createHash('sha256').update(file).digest('hex'), ready.package.sha256);
  assert.equal(ready.package.fileName, 'book-shelf-1.miniapp');

  await s.post(`projects/${id}/messages`, { text: 'Bigger titles' });
  const changed = await s.until(id, 'preview', ready.id);
  assert.equal(types(changed), 'said plan preview', 'a change needs no layouts');
  await s.post(`projects/${id}/choices`, { eventId: changed.at(-1)!.id, choice: 'approve' });
  await s.until(id, 'ready', changed.at(-1)!.id);
  const now = await s.project(id);
  assert.deepEqual([now.version, now.appId, now.name, now.step], [2, ready.appId, 'Book shelf', 'ready']);
  assert.deepEqual(s.logs, []);
  fits('projectList', await s.get('projects'));
});

test('photos and earlier words reach the coding agent, and a message asks for other layouts', async (t) => {
  const agent = demoAgent();
  const s = await service(t, { agent });
  const { projectId: id } = await s.post('projects', { text: 'A list', photos: [{ type: 'image/png', data: PNG }] });
  const first = (await s.until(id, 'layouts')).at(-1)!;
  await s.post(`projects/${id}/messages`, { text: 'Something calmer' });
  const again = await s.until(id, 'layouts', first.id);
  assert.equal(types(again), 'answered said plan layouts');
  assert.ok(again[0]!.type === 'answered' && again[0]!.eventId === first.id && again[0]!.choice === null);
  await s.post(`projects/${id}/choices`, { eventId: again.at(-1)!.id, choice: 'layout-1' });
  await s.until(id, 'preview', again.at(-1)!.id);
  assert.deepEqual(agent.jobs.map((job) => job.photos.length), [1, 1, 1]);
  assert.ok(Buffer.from(agent.jobs[0]!.photos[0]!).subarray(0, 2).equals(Buffer.from([0xff, 0xd8])), 'the agent gets the new drawing');
  assert.match(agent.jobs[1]!.request, /1\. A list\n2\. Something calmer/);
  assert.match(agent.jobs[2]!.request, /picked the layout "List first"[\s\S]*Must be true: You can add a book/);
  await s.post(`projects/${id}/messages`, { text: 'x', photos: [{ type: 'image/png', data: 'AAAA' }] }, 400);
});

test('web pages, strangers and bad requests are refused', async (t) => {
  const s = await service(t);
  const raw = (headers: Record<string, string>, options: { method?: string; path?: string; body?: string | Buffer } = {}) => new Promise<number>((done, failed) => {
    const request = httpRequest({ host: '127.0.0.1', port: s.port, path: options.path ?? '/v1/projects', method: options.method ?? 'GET', headers }, (response) => {
      done(response.statusCode!);
      response.resume();
    });
    request.on('error', failed);
    request.end(options.body);
  });
  const host = `127.0.0.1:${s.port}`;
  const authorization = `Bearer ${TOKEN}`;
  assert.equal(await raw({ host, authorization }), 200);
  assert.equal(await raw({ host, authorization, origin: 'null' }), 403);
  assert.equal(await raw({ host: `other.example:${s.port}`, authorization }), 403, 'a name that was pointed at this computer');
  assert.equal(await raw({ host }), 401);
  assert.equal(await raw({ host, authorization: `Bearer ${TOKEN}x` }), 401);
  const json = { host, authorization, 'content-type': 'application/json' };
  const post = (body: string | Buffer, headers: Record<string, string> = json, path?: string) => raw(headers, { method: 'POST', body, path });
  const good = '{"requestId":"abcdefgh","text":"Hi"}';
  assert.equal(await post(good, { host, authorization, 'content-type': 'text/plain' }), 400);
  assert.equal(await post(good.replace('}', ',"more":1}')), 400);
  assert.equal(await post('{'), 400);
  assert.equal(await post('{"requestId":"abcdefgh","text":" "}'), 400);
  assert.equal(await post(good, { ...json, 'content-length': String(18 * 1024 * 1024) }), 413);
  assert.equal(await post(good, json, '/v1/projects/p_0000000000000000/messages'), 404);
  for (const path of ['/v1/files/..%2f..%2ftoken', '/v1/files/f_00000000000000000000000000000000', '/v1/projects/__proto__', '/v2/status', '/']) {
    assert.equal(await raw({ host, authorization }, { path }), 404, path);
  }
  assert.deepEqual(await s.get('projects'), { projects: [] });
  // The largest photo the contract allows gets as far as the check of the photo itself.
  assert.equal(await post(JSON.stringify({ requestId: 'abcdefgh', text: 'Hi', photos: [{ type: 'image/png', data: 'A'.repeat(4_194_304) }] })), 400);
});

test('a repeated request does the work once, and an ID is never used for two things', async (t) => {
  const s = await service(t);
  const body = { requestId: 'same-request', text: 'A list' };
  const [one, two] = await Promise.all([s.post('projects', body), s.post('projects', body)]);
  assert.deepEqual(one, two);
  assert.equal((await s.get<{ projects: Project[] }>('projects')).projects.length, 1);
  assert.equal((await s.post('projects', { ...body, text: 'Other' }, 409)).error!.code, 'request_reused');
  assert.equal((await s.post(`projects/${one.projectId}/messages`, { text: 'More' }, 409)).error!.code, 'busy');
  const layouts = (await s.until(one.projectId, 'layouts')).at(-1)!;
  await s.post(`projects/${one.projectId}/choices`, { eventId: layouts.id, choice: 'layout-9' }, 400);
  await s.post(`projects/${one.projectId}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  assert.equal((await s.post(`projects/${one.projectId}/choices`, { eventId: layouts.id, choice: 'layout-2' }, 409)).error!.code, 'choice_closed');
  assert.deepEqual(await s.post('projects', body), one, 'also long after it was done');
});

test('a refusal, a closer version and a failed check are explained, with one decision at a time', async (t) => {
  const s = await service(t);
  const refused = await s.post('projects', { text: '[decline]' });
  const stopped = (await s.until(refused.projectId, 'stopped')).at(-1)!;
  assert.ok(stopped.type === 'stopped' && stopped.reason === 'declined' && stopped.stillWorks === null);

  const { projectId: id } = await s.post('projects', { text: 'A list from the internet [alternative] [problem]' });
  const offer = (await s.until(id, 'question')).at(-1)!;
  assert.ok(offer.type === 'question' && /internet/.test(offer.problem));
  await s.post(`projects/${id}/choices`, { eventId: offer.id, choice: 'yes' });
  const layouts = (await s.until(id, 'layouts', offer.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  const question = (await s.until(id, 'question', layouts.id)).at(-1)!;
  assert.ok(question.type === 'question' && question.step === 'building');
  assert.deepEqual(question.choices.map((c) => c.id), ['fix-1', 'fix-2']);
  await s.post(`projects/${id}/choices`, { eventId: question.id, choice: 'fix-1' });
  const preview = (await s.until(id, 'preview', question.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'discard' });
  const end = (await s.until(id, 'stopped', preview.id)).at(-1)!;
  assert.ok(end.type === 'stopped' && end.reason === 'discarded');
  assert.deepEqual(s.signed, []);
});

/** Waits until the test lets it go on, or until it is stopped. */
function slowAgent() {
  const inner = demoAgent();
  let started!: () => void, release!: () => void;
  const working = new Promise<void>((done) => { started = done; });
  const go = new Promise<void>((done) => { release = done; });
  let running = 0, most = 0;
  const agent: CodingAgent = {
    name: 'scripted',
    async *run(job, signal) {
      most = Math.max(most, ++running);
      started();
      await Promise.race([go, new Promise((done) => signal.addEventListener('abort', done, { once: true }))]);
      try {
        if (signal.aborted) yield { type: 'finished', reason: 'stopped', session: '', costUsd: 0 };
        else yield* inner.run(job, signal);
      } finally {
        running--;
      }
    },
  };
  return { agent, working, release, most: () => most };
}

test('one app is made at a time, and either the running or a waiting one can be cancelled', async (t) => {
  const slow = slowAgent();
  const s = await service(t, { agent: slow.agent });
  const [a, b, c] = [await s.post('projects', { text: 'A' }), await s.post('projects', { text: 'B' }), await s.post('projects', { text: 'C' })];
  await slow.working;
  const waiting = (await s.until(b.projectId, 'progress')).at(-1)!;
  assert.ok(waiting.type === 'progress' && /Waiting/.test(waiting.text) && (await s.project(b.projectId)).running);
  for (const { projectId } of [b, a]) {
    await s.post(`projects/${projectId}/cancel`, {});
    const end = (await s.until(projectId, 'stopped')).at(-1)!;
    assert.ok(end.type === 'stopped' && end.reason === 'cancelled');
    assert.equal((await s.project(projectId)).running, false);
  }
  slow.release();
  const layouts = (await s.until(c.projectId, 'layouts')).at(-1)!;
  assert.equal(slow.most(), 1);
  await s.post(`projects/${c.projectId}/cancel`, {});
  assert.equal(types(await s.until(c.projectId, 'stopped', layouts.id)), 'answered stopped', 'an open question can be cancelled too');
  const quiet = await s.project(c.projectId);
  await s.post(`projects/${c.projectId}/cancel`, {});
  assert.equal((await s.project(c.projectId)).lastEventId, quiet.lastEventId, 'cancelling twice changes nothing');
  await s.post(`projects/${a.projectId}/messages`, { text: 'Go on' });
  await s.until(a.projectId, 'layouts');
});

test('a restart loses no project, and events go on where the phone stopped', async (t) => {
  const slow = slowAgent();
  const first = await service(t, { agent: slow.agent });
  const cut = await first.post('projects', { text: 'Cut off' });
  await slow.working;
  await first.close();

  const second = await service(t, { folder: first.home });
  const events = await second.until(cut.projectId, 'stopped');
  assert.ok(events.at(-1)!.type === 'stopped' && (events.at(-1) as { reason: string }).reason === 'interrupted');
  await second.post(`projects/${cut.projectId}/messages`, { text: 'Go on' });
  const layouts = (await second.until(cut.projectId, 'layouts', events.at(-1)!.id)).at(-1)!;
  await second.close();

  const third = await service(t, { folder: first.home });
  await third.post(`projects/${cut.projectId}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  const preview = (await third.until(cut.projectId, 'preview', layouts.id)).at(-1)!;
  await third.close();

  const fourth = await service(t, { folder: first.home });
  await fourth.post(`projects/${cut.projectId}/choices`, { eventId: preview.id, choice: 'approve' });
  const all = await fourth.until(cut.projectId, 'ready');
  assert.deepEqual(all.map((e) => e.id), all.map((_, i) => i + 1));
  const resumed = await fetch(`${fourth.base}/projects/${cut.projectId}/events?after=0`, { headers: { ...fourth.headers, 'last-event-id': String(all.length - 1) } });
  const reader = resumed.body!.getReader();
  let text = '';
  while (!text.includes('data:')) text += Buffer.from((await reader.read()).value!).toString();
  await reader.cancel();
  assert.match(text, new RegExp(`^:\\n\\nid: ${all.length}\\nevent: ready\\n`));
});

test('an app that changed after its preview is not signed, and a failed signing can be tried again', async (t) => {
  let broken = true;
  const s = await service(t, { sign: async () => {
    if (broken) throw new Error('No signing key yet.');
    return join(import.meta.dirname, 'service.test.ts');
  } });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  const layouts = (await s.until(id, 'layouts')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  let preview = (await s.until(id, 'preview', layouts.id)).at(-1)!;
  const approve = async () => {
    await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  };
  await approve();
  preview = (await s.until(id, 'preview', preview.id)).at(-1)!;
  assert.match(s.logs.join(), /No signing key/);

  broken = false;
  const page = join(s.home, 'studio/projects', id, 'runs/1/web/index.html');
  const good = await readFile(page);
  await writeFile(page, 'other');
  await approve();
  preview = (await s.until(id, 'preview', preview.id)).at(-1)!;
  assert.match(s.logs.join(), /changed after its preview/);

  await writeFile(page, good);
  await approve();
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready' && ready.version === 1);
});

test('a version that could not be signed is not what the next one is compared with', async (t) => {
  let broken = false;
  // "[shelf]" adds a field, which turns off the assistant's access.
  const agent = new ScriptedAgent((job) => ({ act: async (hands) => {
    if (job.tools.some((tool) => tool.name === 'submit_plan')) await hands.call('submit_plan', { decision: 'build', summary: 's', assumptions: ['a'], statements: ['One', 'Two', 'Three'] });
    const files = await prepared('books');
    const app = JSON.parse(String(files['app.json']));
    if (job.request.includes('[shelf]')) app.dataTypes[0].schema.properties.shelf = { type: 'string', title: 'Shelf' };
    await hands.write({ ...files, 'app.json': JSON.stringify(app) });
  } }));
  const s = await service(t, { agent, sign: async () => {
    if (broken) throw new Error('No signing key yet.');
    return join(import.meta.dirname, 'service.test.ts');
  } });
  // The layouts have their own tests, so this one starts with a picked one.
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  let last = (await s.until(id, 'stopped')).at(-1)!;
  await s.store.change(id, ({ work }) => { work.layout = { name: 'n', description: 'd', html: '<p>', css: '' }; });
  const change = async (text: string) => {
    await s.post(`projects/${id}/messages`, { text });
    last = (await s.until(id, 'preview', last.id)).at(-1)!;
    return last.type === 'preview' && last.resetsAccess;
  };
  const choose = async (choice: string, then: string) => {
    await s.post(`projects/${id}/choices`, { eventId: last.id, choice });
    last = (await s.until(id, then, last.id)).at(-1)!;
  };
  assert.equal(await change('Go'), false);
  await choose('approve', 'ready');
  assert.equal(await change('[shelf]'), true);
  broken = true;
  await choose('approve', 'preview');
  await choose('discard', 'stopped');
  broken = false;
  assert.equal(await change('[shelf] again'), true, 'the phone still has version 1');
  await choose('approve', 'ready');
  assert.ok(last.type === 'ready' && last.resetsAccess && last.version === 3);
  assert.equal(await change('[shelf] once more'), false);
  assert.deepEqual(s.compared, [null, 1, 1, 3]);
});

test('what the person turned down is not asked for again', async (t) => {
  const agent = demoAgent();
  const s = await service(t, { agent });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  let last = (await s.until(id, 'layouts')).at(-1)!;
  const choose = async (choice: string, then: string) => {
    await s.post(`projects/${id}/choices`, { eventId: last.id, choice });
    last = (await s.until(id, then, last.id)).at(-1)!;
  };
  await choose('layout-1', 'preview');
  await choose('approve', 'ready');
  const photos = [{ type: 'image/png', data: PNG }];
  for (const [text, then, choice] of [['Make it pink', 'preview', 'discard'], ['Use the internet [alternative]', 'question', 'no'], ['Shake it [problem]', 'question', 'leave']] as const) {
    await s.post(`projects/${id}/messages`, { text, photos });
    last = (await s.until(id, then, last.id)).at(-1)!;
    const picked = choice !== 'leave' ? choice : last.type === 'question' ? last.choices.find((c) => c.label === 'Leave the app as it is')!.id : '';
    await choose(picked, 'stopped');
    await s.post(`projects/${id}/messages`, { text: 'Bigger titles' });
    last = (await s.until(id, 'preview', last.id)).at(-1)!;
    const job = agent.jobs.at(-1)!;
    assert.ok(job.request.includes('Bigger titles') && !job.request.includes(text), job.request);
    assert.equal(job.photos.length, 0);
    await choose('discard', 'stopped');
  }
  const said = (await s.until(id, 'stopped', last.id - 1), s.store.get(id).events).flatMap((e) => (e.type === 'said' && e.from === 'person' ? [e.text] : []));
  assert.ok(said.includes('Make it pink'), 'the person still sees what they wrote');
});

test('deleting a project removes its photos and pictures, and nothing of another project', async (t) => {
  const s = await service(t);
  const start = async (text: string) => {
    const { projectId } = await s.post('projects', { text, photos: [{ type: 'image/png', data: PNG }] });
    await s.until(projectId, 'layouts');
    return projectId;
  };
  const [gone, stays] = [await start('One'), await start('Two')];
  const lost = await s.store.putFile(Buffer.from('from a request that failed'));
  const folder = join(s.home, 'studio/files');
  assert.equal((await readdir(folder)).length, 7);
  await s.store.remove(gone!);
  assert.equal((await readdir(folder)).length, 4, 'one photo and two layouts went');
  assert.deepEqual(await readdir(join(s.home, 'studio/projects')), [stays]);
  await assert.rejects(s.store.remove(gone!), /no such project/);
  await assert.rejects(s.store.remove('../..'), /no such project/);

  await s.store.sweep();
  assert.equal((await readdir(folder)).length, 4, 'a new file may belong to a request that is still running');
  const before = new Date(Date.now() - 2 * 3_600_000);
  for (const file of await readdir(folder)) await utimes(join(folder, file), before, before);
  await s.store.sweep();
  assert.ok(!(await readdir(folder)).includes(lost));
  assert.equal((await readdir(folder)).length, 3);
});

test('with the real build, checks and signing', async (t) => {
  const s = await service(t, { real: true });
  const { projectId: id } = await s.post('projects', { text: 'A list of my books' });
  const layouts = (await s.until(id, 'layouts')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  const preview = (await s.until(id, 'preview', layouts.id, 90_000)).at(-1)!;
  assert.ok(preview.type === 'preview' && preview.pictures[0]!.width >= 360);
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const file = Buffer.from(await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer());
  assert.ok('hashes.sig' in unzipSync(file) && file.length === ready.package.bytes);
});
