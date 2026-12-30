import assert from 'node:assert/strict';
import { createHash, randomBytes, randomUUID, X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { readdir, readFile, utimes, writeFile } from 'node:fs/promises';
import { request as httpRequest } from 'node:http';
import { Agent, createServer, request as httpsRequest, type RequestOptions } from 'node:https';
import type { AddressInfo } from 'node:net';
import { join } from 'node:path';
import { getCACertificates, setDefaultCACertificates, TLSSocket, type ConnectionOptions } from 'node:tls';
import { after, test, type TestContext } from 'node:test';
import { Ajv2020 } from 'ajv/dist/2020.js';
import { unzipSync } from 'fflate';
import { demoAgent, ideasFor, prepared } from '../src/agent/demo.ts';
import { ScriptedAgent } from '../src/agent/scripted.ts';
import type { CodingAgent } from '../src/agent/types.ts';
import { pngSize } from '../src/browser/pictures.ts';
import { scriptedDesigner, type Designers } from '../src/mockup/scripted.ts';
import { packageVersion } from '../src/deliver/send.ts';
import type { Checked, Checker } from '../src/check/result.ts';
import { describeApp, isMoment } from '../src/app/manifest.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import type { StudioEvent } from '../src/contract/events.ts';
import type { Accepted, Project } from '../src/service/contract.ts';
import { answersAs, fingerprint, followPairing, newPairing, prove, savePairing } from '../src/service/pairing.ts';
import { startServer } from '../src/service/server.ts';
import { Store } from '../src/service/store.ts';
import { Studio } from '../src/service/studio.ts';
import { Versions, type Version } from '../src/deliver/versions.ts';
import { PNG_TEXT as PNG } from './fixtures.ts';
import { forWidget, signingTools, tempFolder, template } from './helpers.ts';

after(() => closeSandbox());

const pairing = await newPairing();
const TOKEN = pairing.token;
// So that fetch accepts this one certificate, as a paired phone does.
setDefaultCACertificates([...getCACertificates('default'), pairing.certificate]);
const ajv = new Ajv2020({ allowUnionTypes: true, formats: { 'date-time': isMoment } }).addSchema(
  JSON.parse(readFileSync(join(import.meta.dirname, '../contract/studio-api/schema.json'), 'utf8')),
  'api',
);
const fits = (kind: string, body: unknown) =>
  assert.ok(ajv.validate(`api#/$defs/${kind}`, body), `${kind}: ${ajv.errorsText()} ${JSON.stringify(body)}`);

/** Reads the description but skips the build and the browser, which have their own tests. */
const quick =
  (versions: Versions, compared: (number | null)[]) =>
  async (id: string, delivered: number | null): Promise<Checker> => {
    compared.push(delivered);
    const versionCode = ((await versions.latest(id))?.number ?? 0) + 1;
    return {
      async check(source): Promise<Checked> {
        const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id, versionCode });
        if (source.get('src/App.tsx')!.includes('data-crash')) throw new Error('ENOENT /Users/someone/private');
        if (source.get('src/App.tsx')!.includes('data-broken'))
          return {
            passed: false,
            ran: ['types'],
            shots: [],
            problems: [{ group: versionCode > 1 ? 'data' : 'types', message: 'missing is not defined' }],
          };
        const web = new Map([['index.html', Buffer.from(`<p>${versionCode}</p>`)]]);
        return {
          passed: true,
          problems: [],
          ran: ['rules'],
          shots: [{ name: 'First screen, light', png: Buffer.from(PNG, 'base64') }],
          app: { source, description: app!, manifest: manifest!, web },
        };
      },
    };
  };

interface Setup {
  real?: boolean;
  designers?: Designers;
  agent?: CodingAgent;
  folder?: string;
  sign?: (version: Version) => Promise<string>;
  heartbeatMs?: number;
  mostUsd?: number /** What the phone does while the service is still starting. */;
  early?: (studio: Studio) => Promise<unknown>;
}
async function service(
  t: TestContext,
  { real, designers, agent = demoAgent(), folder, sign, heartbeatMs, mostUsd, early }: Setup = {},
) {
  let stop = async () => {};
  const close = async () => {
    const last = stop;
    stop = async () => {};
    await last();
  };
  t.after(close); // Before the folder is removed.
  const home = folder ?? (await tempFolder(t));
  const signed: number[] = [];
  const logs: string[] = [];
  /** The version that each build was compared with. */
  const compared: (number | null)[] = [];
  const store = await Store.open(join(home, 'studio'));
  const versions = new Versions(join(home, 'apps'));
  const log = (text: string) => void logs.push(text);
  const studio = new Studio({
    guard: null,
    store,
    versions,
    agent,
    model: 'test',
    instructions: { design: '', build: '' },
    template: await template(),
    log,
    ...(real ? {} : { checker: quick(versions, compared) }),
    ...(designers ? { designers } : {}),
    ...(mostUsd === undefined ? {} : { mostUsd }),
    sign: real
      ? async (version) => packageVersion(versions, version, await signingTools(t))
      : (sign ??
        (async (version) => {
          signed.push(version.number);
          const file = join(home, `package-${version.number}`);
          await writeFile(file, `package ${version.number}`);
          return file;
        })),
  });
  const server = await startServer({ store, studio, agent: agent.name, pairing, port: 0, heartbeatMs, log });
  await early?.(studio);
  await studio.resume();
  stop = async () => {
    await server.close();
    await studio.close();
  };

  const base = `https://127.0.0.1:${server.port}/v1`;
  const headers = { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' };
  const get = async <T>(path: string) => (await fetch(`${base}/${path}`, { headers })).json() as Promise<T>;
  const post = async (path: string, body: object, status = 202) => {
    const response = await fetch(`${base}/${path}`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ requestId: `request-${randomUUID()}`, ...body }),
    });
    const answer = (await response.json()) as Accepted & { error?: { code: string } };
    assert.equal(response.status, status, JSON.stringify(answer));
    fits(status === 202 ? 'accepted' : 'error', answer);
    return answer;
  };
  /** Reads events until one of `type` comes after `after`. */
  const until = async (id: string, type: string, after = 0, ms = 90_000): Promise<StudioEvent[]> => {
    const response = await fetch(`${base}/projects/${id}/events?after=${after}`, {
      headers,
      signal: AbortSignal.timeout(ms),
    });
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
  return {
    home,
    base,
    headers,
    port: server.port,
    get,
    post,
    until,
    project,
    signed,
    logs,
    compared,
    close,
    versions,
    studio,
    store,
    server,
  };
}

const types = (events: StudioEvent[]) =>
  events
    .filter((e) => e.type !== 'progress')
    .map((e) => e.type)
    .join(' ');

test('from a request to a signed app, and then a second version', async (t) => {
  const s = await service(t);
  fits('status', await s.get('status'));
  const { projectId: id, lastEventId } = await s.post('projects', {
    text: 'A list of my books',
    photos: [{ type: 'image/png', data: PNG }],
  });
  assert.equal(lastEventId, 1);
  const planned = await s.until(id, 'layouts');
  assert.equal(types(planned), 'said plan layouts');
  const layouts = planned.at(-1)!;
  assert.ok(layouts.type === 'layouts' && planned[0]!.type === 'said');
  const [photo] = planned[0]!.type === 'said' ? planned[0]!.photos! : [];
  for (const [file, type] of [
    [photo!.fileId, 'image/jpeg'],
    [layouts.layouts[1]!.picture.fileId, 'image/png'],
  ]) {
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
  assert.deepEqual(
    [s.signed, await s.versions.numbers((await s.project(id)).appId ?? 'a.b')],
    [[], []],
    'nothing is kept or signed before the approval',
  );

  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const file = Buffer.from(
    await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer(),
  );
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
  assert.deepEqual(
    agent.jobs.map((job) => job.photos.length),
    [1, 1, 1, 1],
  );
  assert.ok(
    forWidget(agent.jobs[3]!) && Buffer.from(agent.jobs[3]!.photos[0]!).equals(Buffer.from(PNG, 'base64')),
    "the widget is made from the app's first screen, not from the photo",
  );
  assert.ok(
    Buffer.from(agent.jobs[0]!.photos[0]!)
      .subarray(0, 2)
      .equals(Buffer.from([0xff, 0xd8])),
    'the agent gets the new drawing',
  );
  assert.match(agent.jobs[1]!.request, /1\. A list\n2\. Something calmer/);
  assert.match(agent.jobs[2]!.request, /picked the layout "List first"[\s\S]*Must be true: You can add a book/);
  await s.post(`projects/${id}/messages`, { text: 'x', photos: [{ type: 'image/png', data: 'AAAA' }] }, 400);
});

test('web pages, strangers and bad requests are refused', async (t) => {
  const s = await service(t);
  const raw = (
    headers: Record<string, string>,
    options: { method?: string; path?: string; body?: string | Buffer } = {},
  ) =>
    new Promise<number>((done, failed) => {
      const request = httpsRequest(
        {
          host: '127.0.0.1',
          servername: 'localhost',
          port: s.port,
          path: options.path ?? '/v1/projects',
          method: options.method ?? 'GET',
          headers,
        },
        (response) => {
          done(response.statusCode!);
          response.resume();
        },
      );
      request.on('error', failed);
      request.end(options.body);
    });
  const host = `127.0.0.1:${s.port}`;
  const authorization = `Bearer ${TOKEN}`;
  assert.equal(await raw({ host, authorization }), 200);
  assert.equal(await raw({ host, authorization, origin: 'null' }), 403);
  assert.equal(
    await raw({ host: `other.example:${s.port}`, authorization }),
    403,
    'a name that was pointed at this computer',
  );
  assert.equal(await raw({ host }), 401);
  assert.equal(await raw({ host, authorization: `Bearer ${TOKEN}x` }), 401);
  const json = { host, authorization, 'content-type': 'application/json' };
  const post = (body: string | Buffer, headers: Record<string, string> = json, path?: string) =>
    raw(headers, { method: 'POST', body, path });
  const good = '{"requestId":"abcdefgh","text":"Hi"}';
  assert.equal(await post(good, { host, authorization, 'content-type': 'text/plain' }), 400);
  assert.equal(await post(good.replace('}', ',"more":1}')), 400);
  assert.equal(await post('{'), 400);
  assert.equal(await post('{"requestId":"abcdefgh","text":" "}'), 400);
  assert.equal(await post(good, { ...json, 'content-length': String(18 * 1024 * 1024) }), 413);
  assert.equal(await post(good, json, '/v1/projects/p_0000000000000000/messages'), 404);
  for (const path of [
    '/v1/files/..%2f..%2ftoken',
    '/v1/files/f_00000000000000000000000000000000',
    '/v1/projects/__proto__',
    '/v2/status',
    '/',
  ]) {
    assert.equal(await raw({ host, authorization }, { path }), 404, path);
  }
  assert.deepEqual(await s.get('projects'), { projects: [] });
  // The largest photo the contract allows gets as far as the check of the photo itself.
  assert.equal(
    await post(
      JSON.stringify({
        requestId: 'abcdefgh',
        text: 'Hi',
        photos: [{ type: 'image/png', data: 'A'.repeat(4_194_304) }],
      }),
    ),
    400,
  );
});

/** One request on its own connection, with whatever certificate check is given. */
const ask = (port: number, path: string, body: string, options: RequestOptions & ConnectionOptions = {}) =>
  new Promise<{
    status: number;
    body: { proof?: string; error?: { code: string } };
    certificate: Buffer;
    protocol: string | null;
  }>((done, failed) => {
    const request = httpsRequest(
      {
        host: '127.0.0.1',
        servername: 'localhost',
        port,
        path,
        method: 'POST',
        agent: false,
        ...options,
        headers: { 'content-type': 'application/json', ...options.headers },
      },
      async (response) => {
        const socket = response.socket as TLSSocket;
        const [certificate, protocol] = [socket.getPeerCertificate().raw, socket.getProtocol()];
        let text = '';
        for await (const part of response) text += part;
        done({ status: response.statusCode!, body: JSON.parse(text), certificate, protocol });
      },
    );
    request.on('error', failed);
    request.end(body);
  });

/** What the contract tells a phone to do first. It returns the certificate to keep, or nothing. */
async function pairWith(port: number, token: string) {
  const nonce = randomBytes(32).toString('base64url');
  const { body, certificate } = await ask(port, '/v1/hello', JSON.stringify({ nonce }), { rejectUnauthorized: false });
  return body.proof === prove(token, nonce, certificate) ? certificate : undefined;
}

test('hello proves the service without a token, and nothing else works without one', async (t) => {
  const s = await service(t);
  const seen = await pairWith(s.port, TOKEN);
  assert.equal(fingerprint(seen!), fingerprint(new X509Certificate(pairing.certificate).raw));
  assert.equal(await pairWith(s.port, (await newPairing()).token), undefined, 'the phone has another code');
  const nonce = 'A'.repeat(43);
  const hello = (body: string, headers = {}) => ask(s.port, '/v1/hello', body, { headers });
  const good = await hello(JSON.stringify({ nonce }));
  fits('hello', { nonce });
  fits('proof', good.body);
  assert.deepEqual([good.status, good.protocol], [200, 'TLSv1.3']);
  for (const body of [
    '{}',
    '{',
    JSON.stringify({ nonce: 'A' }),
    JSON.stringify({ nonce: `${nonce.slice(1)}B` }),
    JSON.stringify({ nonce, more: 1 }),
  ])
    assert.equal((await hello(body)).status, 400, body);
  assert.equal((await hello(JSON.stringify({ nonce, more: 'x'.repeat(2_000) }))).status, 413);
  assert.equal((await hello(JSON.stringify({ nonce }), { origin: 'null' })).status, 403);
  assert.equal((await hello(JSON.stringify({ nonce }), { host: 'other.example' })).status, 403);
  assert.equal((await ask(s.port, '/v1/hello/', JSON.stringify({ nonce }))).status, 401);
  await assert.rejects(ask(s.port, '/v1/hello', '{}', { maxVersion: 'TLSv1.2' }), 'only TLS 1.3');
  await assert.rejects(
    new Promise((done, failed) =>
      httpRequest({ host: '127.0.0.1', port: s.port, path: '/v1/status' }, done).on('error', failed).end(),
    ),
    'no plain HTTP',
  );
  assert.ok(![...s.logs, JSON.stringify(good.body)].join().includes(TOKEN));
});

test('an impostor gets no token, whether it passes hello on or takes the port later', async (t) => {
  const s = await service(t);
  const own = await newPairing();
  let requests = 0;
  const impostor = createServer({ key: own.key, cert: own.certificate }, async (request, response) => {
    requests++;
    let body = '';
    for await (const part of request) body += part;
    response.end(JSON.stringify((await ask(s.port, request.url!, body)).body));
  });
  await new Promise<void>((done) => impostor.listen(0, '127.0.0.1', done));
  t.after(() => new Promise((done) => impostor.close(done)));
  const { port } = impostor.address() as AddressInfo;
  assert.equal(await pairWith(port, TOKEN), undefined);
  assert.equal(requests, 1, 'the impostor did answer');
  // A paired phone accepts only the kept certificate, so the impostor never gets the request.
  await assert.rejects(ask(port, '/v1/projects', '{}', { headers: { authorization: `Bearer ${TOKEN}` } }));
  assert.equal(requests, 1);
  assert.deepEqual([await answersAs(port, pairing), await answersAs(s.port, pairing)], [false, true]);
});

test('too many hellos are refused for a moment, and a paired phone notices nothing', async (t) => {
  const s = await service(t);
  const body = JSON.stringify({ nonce: 'A'.repeat(43) });
  const agent = new Agent({ keepAlive: true, maxSockets: 8 });
  t.after(() => agent.destroy());
  const answers = await Promise.all(Array.from({ length: 400 }, () => ask(s.port, '/v1/hello', body, { agent })));
  const refused = answers.find((a) => a.status === 429)!;
  fits('error', refused.body);
  assert.equal(refused.body.error!.code, 'too_many');
  fits('status', await s.get('status'));
  await new Promise((done) => setTimeout(done, 1_050));
  assert.ok(await pairWith(s.port, TOKEN));
});

test('a new code ends the old pairing and closes open event streams', async (t) => {
  const s = await service(t);
  const path = join(s.home, 'pairing.json');
  await savePairing(path, pairing);
  t.after(
    followPairing(
      path,
      (next) => s.server.pair(next),
      (error) => assert.fail(String(error)),
      50,
    ),
  );
  const { projectId } = await s.post('projects', { text: 'A list' });
  const { id: last } = (await s.until(projectId, 'layouts')).at(-1)!;
  const stream = await fetch(`${s.base}/projects/${projectId}/events?after=${last}`, { headers: s.headers });
  const next = await newPairing();
  await new Promise((done) => setTimeout(done, 100));
  await savePairing(path, next);
  await assert.rejects(stream.text(), 'the stream is cut');
  await assert.rejects(ask(s.port, '/v1/projects', '{}'), 'the old certificate is gone');
  assert.equal(await pairWith(s.port, TOKEN), undefined);
  assert.ok(await pairWith(s.port, next.token));
  const status = (token: string) =>
    ask(s.port, '/v1/status', '', {
      method: 'GET',
      ca: next.certificate,
      headers: { authorization: `Bearer ${token}` },
    });
  assert.deepEqual([(await status(TOKEN)).status, (await status(next.token)).status], [401, 200]);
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
  assert.equal(
    (await s.post(`projects/${one.projectId}/choices`, { eventId: layouts.id, choice: 'layout-2' }, 409)).error!.code,
    'choice_closed',
  );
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
  assert.deepEqual(
    question.choices.map((c) => c.id),
    ['fix-1', 'fix-2'],
  );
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
  const working = new Promise<void>((done) => {
    started = done;
  });
  const go = new Promise<void>((done) => {
    release = done;
  });
  let running = 0,
    most = 0;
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
  const [a, b, c] = [
    await s.post('projects', { text: 'A' }),
    await s.post('projects', { text: 'B' }),
    await s.post('projects', { text: 'C' }),
  ];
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
  assert.equal(
    types(await s.until(c.projectId, 'stopped', layouts.id)),
    'answered stopped',
    'an open question can be cancelled too',
  );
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
  assert.deepEqual(
    all.map((e) => e.id),
    all.map((_, i) => i + 1),
  );
  const resumed = await fetch(`${fourth.base}/projects/${cut.projectId}/events?after=0`, {
    headers: { ...fourth.headers, 'last-event-id': String(all.length - 1) },
  });
  const reader = resumed.body!.getReader();
  let text = '';
  while (!text.includes('data:')) text += Buffer.from((await reader.read()).value!).toString();
  await reader.cancel();
  assert.match(text, new RegExp(`^:\\n\\nid: ${all.length}\\nevent: ready\\n`));
});

test('what the phone starts while the service is still starting is not taken for work that was cut off', async (t) => {
  const slow = slowAgent();
  const first = await service(t, { agent: slow.agent });
  const cut = await first.post('projects', { text: 'Cut off' });
  await slow.working;
  await first.close();

  // One gets its turn at once and one waits, before the service has looked at what was cut off.
  const next = slowAgent(),
    early: string[] = [];
  const second = await service(t, {
    agent: next.agent,
    folder: first.home,
    early: async (studio) => {
      for (const text of ['Now', 'After that'])
        early.push((await studio.start({ requestId: `request-${randomUUID()}`, text })).projectId);
    },
  });
  assert.equal((await second.project(cut.projectId)).step, 'stopped');
  for (const id of early) assert.equal((await second.project(id)).running, true, 'it goes on');
  next.release();
  for (const id of early) assert.ok(!types(await second.until(id, 'layouts')).includes('stopped'));
  assert.equal(next.most(), 1);
});

test('an app that is approved while the service is still starting is signed once', async (t) => {
  const first = await service(t);
  const { projectId: id } = await first.post('projects', { text: 'Books' });
  const layouts = (await first.until(id, 'layouts')).at(-1)!;
  await first.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  const preview = (await first.until(id, 'preview')).at(-1)!;
  await first.close();

  const signed: number[] = [],
    gate = Promise.withResolvers<void>();
  const second = await service(t, {
    folder: first.home,
    sign: async (version) => {
      signed.push(version.number);
      await gate.promise;
      const file = join(first.home, 'package');
      await writeFile(file, 'package');
      return file;
    },
    early: (studio) =>
      studio.choose(id, { requestId: `request-${randomUUID()}`, eventId: preview.id, choice: 'approve' }),
  });
  gate.resolve();
  await second.until(id, 'ready');
  // The one after it gets its turn only when nothing is left of the first.
  await second.until((await second.post('projects', { text: 'More books' })).projectId, 'layouts');
  assert.deepEqual(
    [signed, (await second.project(id)).step, second.logs],
    [[1], 'ready', []],
    'a second try would find nothing to sign, and show the preview again',
  );
});

test('an app that changed after its preview is not signed, and a failed signing can be tried again', async (t) => {
  let broken = true;
  const s = await service(t, {
    sign: async () => {
      if (broken) throw new Error('No signing key yet.');
      return join(import.meta.dirname, 'service.test.ts');
    },
  });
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
  const agent = new ScriptedAgent((job) => ({
    act: async (hands) => {
      if (forWidget(job)) return void (await hands.call('choose_world', ideasFor(await prepared('books')))); // The files already hold one.
      if (job.tools.some((tool) => tool.name === 'submit_plan'))
        await hands.call('submit_plan', {
          decision: 'build',
          summary: 's',
          assumptions: ['a'],
          statements: ['One', 'Two', 'Three'],
        });
      const files = await prepared('books');
      const app = JSON.parse(String(files['app.json']));
      if (job.request.includes('[shelf]'))
        app.dataTypes[0].schema.properties.shelf = { type: 'string', title: 'Shelf' };
      // Each request leaves a line of its own, because an app that is still what the build started from is refused.
      await hands.write({
        ...files,
        'app.json': JSON.stringify(app),
        'src/App.tsx': `${String(files['src/App.tsx'])}// ${JSON.stringify(job.request).length}\n`,
      });
    },
  }));
  const s = await service(t, {
    agent,
    sign: async () => {
      if (broken) throw new Error('No signing key yet.');
      return join(import.meta.dirname, 'service.test.ts');
    },
  });
  // The layouts have their own tests, so this one starts with a picked one.
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  let last = (await s.until(id, 'stopped')).at(-1)!;
  await s.store.change(id, ({ work }) => {
    work.layout = { name: 'n', description: 'd', html: '<p>', css: '' };
  });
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
  for (const [text, then, choice] of [
    ['Make it pink', 'preview', 'discard'],
    ['Use the internet [alternative]', 'question', 'no'],
    ['Shake it [problem]', 'question', 'leave'],
  ] as const) {
    await s.post(`projects/${id}/messages`, { text, photos });
    last = (await s.until(id, then, last.id)).at(-1)!;
    const picked =
      choice !== 'leave'
        ? choice
        : last.type === 'question'
          ? last.choices.find((c) => c.label === 'Leave the app as it is')!.id
          : '';
    await choose(picked, 'stopped');
    await s.post(`projects/${id}/messages`, { text: 'Bigger titles' });
    last = (await s.until(id, 'preview', last.id)).at(-1)!;
    const job = agent.jobs.filter((made) => !forWidget(made)).at(-1)!;
    assert.ok(job.request.includes('Bigger titles') && !job.request.includes(text), job.request);
    assert.equal(job.photos.length, 0);
    await choose('discard', 'stopped');
  }
  const said = (await s.until(id, 'stopped', last.id - 1), s.store.get(id).events).flatMap((e) =>
    e.type === 'said' && e.from === 'person' ? [e.text] : [],
  );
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
  const preview = (await s.until(id, 'preview', layouts.id, 240_000)).at(-1)!;
  assert.ok(preview.type === 'preview' && preview.pictures[0]!.width >= 360);
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const file = Buffer.from(
    await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer(),
  );
  assert.ok('hashes.sig' in unzipSync(file) && file.length === ready.package.bytes);
});

test('Build it starts the real build from the agreed draft, checks it, signs it and hands over the package', async (t) => {
  const s = await service(t, { real: true, designers: scriptedDesigner });
  const { projectId: id } = await s.post('projects', { text: 'A list of my books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  const ideas = (await s.until(id, 'layouts', ask.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd1' });
  const draft = (await s.until(id, 'draft', ideas.id)).at(-1)!;
  await s.post(`projects/${id}/ready`, {});
  const proposal = (await s.until(id, 'proposal', draft.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: proposal.id, choice: 'build' });
  const preview = (await s.until(id, 'preview', proposal.id, 240_000)).at(-1)!;
  assert.ok(preview.type === 'preview' && preview.pictures[0]!.width >= 360);
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const file = Buffer.from(
    await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer(),
  );
  const files = unzipSync(file);
  assert.ok(
    'hashes.sig' in files &&
      file.length === ready.package.bytes &&
      createHash('sha256').update(file).digest('hex') === ready.package.sha256,
  );
  assert.deepEqual(s.logs, []);
});

// About one prepared app and not about the platform, so not on GitHub.
test('a request for runs gets the prepared run planner: it uses the weather block, passes every check and is signed', {
  skip: Boolean(process.env.CI),
}, async (t) => {
  const s = await service(t, { real: true, designers: scriptedDesigner });
  const { projectId: id } = await s.post('projects', { text: 'A run planner with the weather' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  const ideas = (await s.until(id, 'layouts', ask.id)).at(-1)!;
  assert.ok(ideas.type === 'layouts');
  assert.deepEqual(
    ideas.layouts.map((l) => l.name),
    ['Forecast first', 'Search first'],
  );
  await s.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd2' });
  const draft = (await s.until(id, 'draft', ideas.id)).at(-1)!;
  assert.ok(draft.type === 'draft' && draft.name === 'Search first');
  await s.post(`projects/${id}/ready`, {});
  const proposal = (await s.until(id, 'proposal', draft.id)).at(-1)!;
  assert.ok(
    proposal.type === 'proposal' && proposal.statements.includes('Uses Weather (Open-Meteo).'),
    JSON.stringify(proposal),
  );
  await s.post(`projects/${id}/choices`, { eventId: proposal.id, choice: 'build' });
  const preview = (await s.until(id, 'preview', proposal.id, 120_000)).at(-1)!;
  assert.ok(preview.type === 'preview' && preview.name === 'Run planner');
  assert.deepEqual(preview.uses, ['Weather (Open-Meteo)']);
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const files = unzipSync(
    Buffer.from(await (await fetch(`${s.base}/files/${ready.package.fileId}`, { headers: s.headers })).arrayBuffer()),
  );
  assert.ok('hashes.sig' in files);
  const manifest = JSON.parse(Buffer.from(files['manifest.json']!).toString()) as {
    formatVersion: number;
    access: unknown[];
  };
  assert.equal(manifest.formatVersion, 2);
  assert.deepEqual(
    manifest.access.filter((a) => (a as { capability: string }).capability === 'block'),
    [
      {
        capability: 'block',
        name: 'weather',
        operations: ['find_place', 'forecast'],
        reason: 'Finds the place where you run and shows the weather of the next days there.',
      },
    ],
  );
  assert.deepEqual(s.logs, []);

  // A change keeps the same app, though the words no longer speak of runs.
  await s.post(`projects/${id}/messages`, { text: 'Make it calmer' });
  const again = (await s.until(id, 'draft', ready.id)).at(-1)!;
  assert.ok(again.type === 'draft' && again.name === 'Search first');
});

test('the design conversation: a question, ideas, drafts, going back, the check, a build with one decision, and a change to the finished app', async (t) => {
  const s = await service(t, { designers: scriptedDesigner });
  const status = await s.get<{ flow: string }>('status');
  fits('status', status);
  assert.equal(status.flow, 'design');
  const { projectId: id } = await s.post('projects', { text: 'A list of my books [problem]' });
  const asked = await s.until(id, 'ask');
  assert.equal(types(asked), 'said notes ask');
  const ask = asked.at(-1)!;
  assert.ok(ask.type === 'ask' && ask.step === 'designing');
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: ask.choices[0]!.id });

  const offered = await s.until(id, 'layouts', ask.id);
  assert.equal(types(offered), 'answered notes said layouts');
  const ideas = offered.at(-1)!;
  assert.ok(ideas.type === 'layouts' && ideas.step === 'designing' && ideas.layouts.length === 2);
  await s.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd2' });

  const first = await s.until(id, 'draft', ideas.id);
  assert.equal(types(first), 'answered notes said draft');
  const v1 = first.at(-1)!;
  assert.ok(v1.type === 'draft');
  assert.deepEqual(
    [v1.version, v1.from, v1.name, v1.screens.map((screen) => screen.id), v1.ideas.length],
    ['v1', null, 'Add first', ['shelf', 'add'], 2],
  );
  const { picture, parts } = v1.screens[0]!;
  const png = Buffer.from(
    await (await fetch(`${s.base}/files/${picture.fileId}`, { headers: s.headers })).arrayBuffer(),
  );
  assert.deepEqual(
    [pngSize(png), picture.width, picture.height],
    [{ width: 824, height: 1830 }, 824, 1830],
    'twice as sharp as the phone is wide',
  );
  const add = parts.find((part) => part.id === 'add-book')!;
  assert.ok(
    add.leadsTo === 'add' && add.width > 400 && add.x + add.width <= 824 && add.y + add.height <= 1830,
    JSON.stringify(add),
  );
  assert.ok(!JSON.stringify(first).includes('<'), 'no markup reaches the phone');
  assert.deepEqual([(await s.project(id)).draft, (await s.project(id)).step, s.compared], ['v1', 'designing', []]);

  await s.post(`projects/${id}/messages`, {
    text: 'Bigger <b>titles</b>',
    about: { version: 'v1', screen: 'shelf', part: 'title' },
  });
  const second = await s.until(id, 'draft', v1.id);
  assert.equal(types(second), 'said said draft');
  await s.post(`projects/${id}/messages`, { text: 'No, start again from the first', about: { version: 'v1' } });
  const third = (await s.until(id, 'draft', second.at(-1)!.id)).at(-1)!;
  assert.ok(third.type === 'draft');
  assert.deepEqual(
    [third.version, third.from, (await s.project(id)).draft],
    ['v3', 'v1', 'v3'],
    'a message about an older draft goes on from it',
  );
  assert.equal(
    (await s.post(`projects/${id}/messages`, { text: 'x', about: { version: 'v9' } }, 400)).error?.code,
    'bad_request',
  );

  await s.post(`projects/${id}/ready`, { version: 'v2' });
  const checked = await s.until(id, 'proposal', third.id);
  const proposal = checked.at(-1)!;
  assert.ok(proposal.type === 'proposal');
  assert.deepEqual(
    [proposal.version, proposal.statements.length, proposal.changes, proposal.guesses.length],
    ['v2', 3, [], 3],
  );
  await s.post(`projects/${id}/choices`, { eventId: proposal.id, choice: 'not-yet' });
  assert.deepEqual(
    [(await s.project(id)).running, (await s.project(id)).openEventId, s.compared],
    [false, null, []],
    'nothing is built before Build it',
  );

  await s.post(`projects/${id}/ready`, {});
  const again = (await s.until(id, 'proposal', proposal.id + 1)).at(-1)!;
  assert.ok(again.type === 'proposal' && again.version === 'v2');
  await s.post(`projects/${id}/choices`, { eventId: again.id, choice: 'build' });
  const failed = await s.until(id, 'question', again.id);
  assert.equal(types(failed), 'answered question', 'a failed check comes as one decision');
  const question = failed.at(-1)!;
  assert.ok(question.type === 'question');
  await s.post(`projects/${id}/choices`, { eventId: question.id, choice: question.choices[0]!.id });
  const preview = (await s.until(id, 'preview', question.id)).at(-1)!;
  assert.deepEqual(s.signed, []);
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.ok(ready.type === 'ready');
  const made = await s.versions.read(ready.appId, 1);
  assert.match(made.source.get('src/design.css')!.toString(), /\.page/, 'the build starts with the agreed design');

  await s.post(`projects/${id}/messages`, { text: 'Count the books I read' });
  const fourth = (await s.until(id, 'draft', ready.id)).at(-1)!;
  assert.ok(fourth.type === 'draft' && fourth.version === 'v4' && fourth.step === 'designing');
  assert.deepEqual(
    [(await s.project(id)).version, (await s.project(id)).step],
    [1, 'designing'],
    'the finished app stays while its next version is drawn',
  );
  await s.post(`projects/${id}/ready`, {});
  const change = (await s.until(id, 'proposal', fourth.id)).at(-1)!;
  assert.ok(change.type === 'proposal' && change.changes.length === 1);
  await s.post(`projects/${id}/choices`, { eventId: change.id, choice: 'build' });
  const next = (await s.until(id, 'preview', change.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: next.id, choice: 'approve' });
  await s.until(id, 'ready', next.id);
  assert.deepEqual([(await s.project(id)).version, s.signed, s.logs], [2, [1, 2], []]);
  await s.post(`projects/${id}/ready`, { version: 'v1' }, 202);

  const plain = await service(t);
  assert.equal((await plain.get<{ flow: string }>('status')).flow, 'plan');
  const { projectId: other } = await plain.post('projects', { text: 'A list of my books' });
  await plain.until(other, 'layouts');
  assert.equal((await plain.post(`projects/${other}/ready`, {}, 400)).error?.code, 'bad_request');
});

test('the conversation goes on after a restart, and can be cancelled while the designer works', async (t) => {
  const folder = await tempFolder(t);
  const s = await service(t, { designers: scriptedDesigner, folder });
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  const ideas = (await s.until(id, 'layouts', ask.id)).at(-1)!;
  await s.close();

  const later = await service(t, { designers: scriptedDesigner, folder });
  await later.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd1' });
  const draft = (await later.until(id, 'draft', ideas.id)).at(-1)!;
  assert.ok(draft.type === 'draft' && draft.version === 'v1' && draft.name === 'List first', 'it did not start over');
  await later.post(`projects/${id}/messages`, { text: 'Another one' });
  await later.post(`projects/${id}/cancel`, {});
  const stopped = (await later.until(id, 'stopped', draft.id)).at(-1)!;
  assert.ok(stopped.type === 'stopped' && stopped.reason === 'cancelled');
  await later.post(`projects/${id}/messages`, { text: 'Go on' });
  const after = (await later.until(id, 'draft', stopped.id)).at(-1)!;
  assert.ok(after.type === 'draft' && after.from === 'v1');
  assert.deepEqual(later.logs, []);
});

test('what breaks because the person stopped is not an error, and what breaks by itself still is', async (t) => {
  let fail: 'when stopped' | 'now' | undefined;
  let entered = () => {};
  const working = new Promise<void>((resolve) => {
    entered = resolve;
  });
  const s = await service(t, {
    designers: async (saved) => {
      const designer = await scriptedDesigner(saved);
      const say = designer.say.bind(designer);
      designer.say = async (heard, options) => {
        if (fail === 'now') throw new Error('The drawing broke.');
        // A page that is closed under a drawing fails with an error of its own, not with the stop itself.
        if (fail === 'when stopped') {
          entered();
          await new Promise((_, reject) =>
            options!.signal!.addEventListener('abort', () => reject(new Error('Target page was closed.')), {
              once: true,
            }),
          );
        }
        return say(heard, options);
      };
      return designer;
    },
  });
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  fail = 'when stopped';
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  await working;
  await s.post(`projects/${id}/cancel`, {});
  const stopped = (await s.until(id, 'stopped', ask.id)).at(-1)!;
  assert.ok(stopped.type === 'stopped' && stopped.reason === 'cancelled');
  assert.deepEqual(s.logs, []);
  fail = 'now';
  await s.post(`projects/${id}/messages`, { text: 'Go on' });
  for (let i = 0; i < 100 && !s.logs.length; i++) await new Promise((resolve) => setTimeout(resolve, 50));
  assert.match(s.logs.join(), /The drawing broke/);
});

test('an app stops at its own cost limit, whatever each draft and build may spend', async (t) => {
  const allowed: number[] = [];
  const folder = await tempFolder(t);
  const s = await service(t, {
    mostUsd: 1,
    folder,
    designers: async (saved) => {
      const designer = await scriptedDesigner(saved);
      const say = designer.say.bind(designer);
      designer.allow = (usd: number) => void allowed.push(Math.round(usd * 100) / 100);
      designer.say = async (...heard) => ({ ...(await say(...heard)), costUsd: 0.4 });
      return designer;
    },
  });
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  const ideas = (await s.until(id, 'layouts', ask.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd1' });
  const draft = (await s.until(id, 'draft', ideas.id)).at(-1)!;
  assert.deepEqual(allowed, [1, 0.6, 0.2], 'each round may spend only what is left');
  await s.post(`projects/${id}/messages`, { text: 'Make the titles larger' });
  const stopped = (await s.until(id, 'stopped', draft.id)).at(-1)!;
  assert.ok(stopped.type === 'stopped' && stopped.reason === 'limit');
  assert.match(stopped.text, /reached its limit of \$1\.00 for everything made for it.*--most/);
  assert.equal((await s.until(id, 'draft')).filter((e) => e.type === 'draft').length, 1, 'nothing more was drawn');
  assert.equal(stopped.usedUp, true, 'the phone can tell this from an attempt that took too long');
  await s.close();

  // Started again with the same limit, the app stays closed. With a higher one, the conversation opens again.
  const same = await service(t, { mostUsd: 1, folder, designers: scriptedDesigner });
  assert.equal((await same.until(id, 'stopped')).at(-1)!.id, stopped.id);
  await same.close();
  const raised = await service(t, { mostUsd: 5, folder, designers: scriptedDesigner });
  const open = (await raised.until(id, 'stopped', stopped.id)).at(-1)!;
  assert.ok(open.type === 'stopped' && open.reason === 'interrupted' && !open.usedUp);
  assert.match(open.text, /limit is now \$5\.00.*message to go on/);
  await raised.post(`projects/${id}/messages`, { text: 'Make the titles larger' });
  assert.equal((await raised.until(id, 'draft', open.id)).at(-1)!.type, 'draft');
});

test('the cost of an app is kept across its versions, and the events say whose turn it is and what was meant', async (t) => {
  const s = await service(t, {
    mostUsd: 10,
    designers: async (saved) => {
      const designer = await scriptedDesigner(saved);
      const say = designer.say.bind(designer);
      designer.say = async (...heard) => ({ ...(await say(...heard)), costUsd: 0.4 });
      return designer;
    },
  });
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  assert.equal(ask.yourTurn, true);
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  const ideas = (await s.until(id, 'layouts', ask.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: ideas.id, choice: 'd1' });
  const first = await s.until(id, 'draft', ideas.id);
  const draft = first.at(-1)!;
  assert.ok(draft.type === 'draft');
  assert.deepEqual(
    (await s.until(id, 'draft')).filter((e) => e.yourTurn).map((e) => e.type),
    ['ask', 'layouts', 'draft'],
    'only the last event of each answer',
  );
  const named = draft.screens.flatMap((screen) => screen.parts).filter((part) => part.name);
  assert.ok(named.length > 0, 'parts have names');
  for (const part of named) assert.match(part.name!, /^\S[^\n\u200b]{0,59}$/);

  await s.post(`projects/${id}/messages`, {
    text: 'Newest first',
    about: { version: 'v1', screen: draft.screens[0]!.id },
  });
  const second = (await s.until(id, 'draft', draft.id)).at(-1)!;
  const said = (await s.until(id, 'draft', draft.id)).find(
    (e) => e.type === 'said' && e.from === 'person' && e.text === 'Newest first',
  );
  assert.deepEqual(said?.type === 'said' && said.about, { version: 'v1', screen: draft.screens[0]!.id });

  await s.post(`projects/${id}/ready`, {});
  const proposal = (await s.until(id, 'proposal', second.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: proposal.id, choice: 'build' });
  const preview = (await s.until(id, 'preview', proposal.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', preview.id)).at(-1)!;
  assert.equal(ready.yourTurn, true);
  const total = s.store.get(id).work.totalUsd!;
  assert.ok(
    Math.abs(total - 2) < 0.001,
    `five rounds with the designer were paid for, and ${total} is kept after signing`,
  );
});

test('a checked app can still be approved after a change to it fails and is given up, or meets the cost limit', async (t) => {
  // "[nothing]" is a change that the agent never makes, so its check fails.
  let idle = false;
  const agent = new ScriptedAgent((job) => ({
    act: async (hands) => {
      if (job.tools.some((tool) => tool.name === 'submit_plan'))
        await hands.call('submit_plan', {
          decision: 'build',
          summary: 's',
          assumptions: ['a'],
          statements: ['One', 'Two', 'Three'],
        });
      // Also when it is asked to repair that build.
      if (!job.resume) idle = job.request.includes('[nothing]');
      if (idle) return;
      const files = await prepared('books');
      await hands.write({
        ...files,
        'src/App.tsx': `${String(files['src/App.tsx'])}// ${JSON.stringify(job.request).length}\n`,
      });
    },
  }));
  const s = await service(t, { agent, mostUsd: 5 });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  let last = (await s.until(id, 'stopped')).at(-1)!;
  await s.store.change(id, ({ work }) => {
    work.layout = { name: 'n', description: 'd', html: '<p>', css: '' };
  });
  await s.post(`projects/${id}/messages`, { text: 'Go' });
  const first = (await s.until(id, 'preview', last.id)).at(-1)!;
  assert.ok(first.type === 'preview');

  await s.post(`projects/${id}/messages`, { text: 'Now [nothing]' });
  const question = (await s.until(id, 'question', first.id)).at(-1)!;
  assert.ok(question.type === 'question');
  await s.post(`projects/${id}/cancel`, {});
  const failed = (await s.until(id, 'stopped', question.id)).at(-1)!;
  assert.ok(failed.type === 'stopped' && failed.reason === 'cancelled');
  const again = (await s.until(id, 'preview', failed.id)).at(-1)!;
  assert.ok(again.type === 'preview' && again.version === first.version && again.id === failed.id + 1);
  assert.deepEqual(again.pictures, first.pictures);
  assert.deepEqual(await s.project(id).then((p) => [p.step, p.running, p.openEventId]), ['preview', false, again.id]);

  await s.store.change(id, ({ work }) => {
    work.totalUsd = 5;
  });
  await s.post(`projects/${id}/messages`, { text: 'A larger title' });
  const limit = (await s.until(id, 'stopped', again.id)).at(-1)!;
  assert.ok(limit.type === 'stopped' && limit.reason === 'limit');
  assert.match(limit.text, /can still be approved/);
  last = (await s.until(id, 'preview', limit.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: last.id, choice: 'approve' });
  const ready = (await s.until(id, 'ready', last.id)).at(-1)!;
  assert.ok(ready.type === 'ready' && ready.version === 1);
  assert.deepEqual(s.signed, [1]);
  assert.equal((await s.until(id, 'ready')).filter((e) => e.type === 'preview').length, 3);
});

test('a discarded app is not offered again', async (t) => {
  const s = await service(t);
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const layouts = (await s.until(id, 'layouts')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: layouts.id, choice: 'layout-1' });
  const preview = (await s.until(id, 'preview', layouts.id)).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: preview.id, choice: 'discard' });
  const end = (await s.until(id, 'stopped', preview.id)).at(-1)!;
  assert.deepEqual(await s.project(id).then((p) => [p.step, p.openEventId, p.lastEventId]), ['stopped', null, end.id]);
});

test('what a stopped round has cost is counted, whether the person stopped it or the computer was shut down', async (t) => {
  let entered = () => {};
  let hold = false;
  const folder = await tempFolder(t);
  const designers = async (saved?: string) => {
    const designer = await scriptedDesigner(saved);
    const say = designer.say.bind(designer);
    designer.say = async (heard, options) => {
      if (!hold) return { ...(await say(heard, options)), costUsd: 0.4 };
      entered();
      await new Promise((resolve) => options!.signal!.addEventListener('abort', resolve, { once: true }));
      return { outcome: 'stopped' as const, text: '', versions: [], costUsd: 0.3 };
    };
    return designer;
  };
  const s = await service(t, { mostUsd: 10, folder, designers });
  const { projectId: id } = await s.post('projects', { text: 'Books' });
  const ask = (await s.until(id, 'ask')).at(-1)!;
  const spent = () => Math.round(s.store.get(id).work.totalUsd! * 100) / 100;
  assert.equal(spent(), 0.4);
  hold = true;
  let working = new Promise<void>((resolve) => {
    entered = resolve;
  });
  await s.post(`projects/${id}/choices`, { eventId: ask.id, choice: 'a1' });
  await working;
  await s.post(`projects/${id}/cancel`, {});
  const stopped = (await s.until(id, 'stopped', ask.id)).at(-1)!;
  assert.equal(spent(), 0.7, 'the cancelled round was paid for');

  working = new Promise<void>((resolve) => {
    entered = resolve;
  });
  await s.post(`projects/${id}/messages`, { text: 'Go on' });
  await working;
  await s.close();
  const later = await service(t, { mostUsd: 10, folder, designers: scriptedDesigner });
  await later.until(id, 'stopped', stopped.id);
  assert.equal(
    Math.round(later.store.get(id).work.totalUsd! * 100) / 100,
    1,
    'and so was the round that the shutdown ended',
  );
});

test('a build that was stopped has cost what its agent spent', async (t) => {
  let entered = () => {};
  const working = new Promise<void>((resolve) => {
    entered = resolve;
  });
  const agent: CodingAgent = {
    name: 'scripted',
    async *run(_, signal) {
      entered();
      await new Promise((resolve) => signal.addEventListener('abort', resolve, { once: true }));
      yield { type: 'finished', reason: 'stopped', session: '', costUsd: 0.6 };
    },
  };
  const s = await service(t, { agent, mostUsd: 10 });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  await working;
  await s.post(`projects/${id}/cancel`, {});
  await s.until(id, 'stopped');
  assert.equal(Math.round(s.store.get(id).work.totalUsd! * 100) / 100, 0.6);
});

test('with less left than a build needs, nothing is started, and money is said with two decimals', async (t) => {
  const agent = demoAgent();
  let runs = 0;
  const counting: CodingAgent = {
    name: agent.name,
    run(job, signal) {
      runs++;
      return agent.run(job, signal);
    },
  };
  const s = await service(t, { agent: counting, mostUsd: 1 });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  const first = (await s.until(id, 'layouts')).at(-1)!;
  await s.store.change(id, ({ work }) => {
    work.totalUsd = 0.7;
  });
  const before = runs;
  await s.post(`projects/${id}/choices`, { eventId: first.id, choice: 'layout-1' });
  const stopped = (await s.until(id, 'stopped', first.id)).at(-1)!;
  assert.ok(
    stopped.type === 'stopped' && stopped.reason === 'limit' && stopped.usedUp === true,
    JSON.stringify(stopped),
  );
  assert.match(stopped.text, /limit of \$1\.00 for everything made for it/);
  assert.ok(!/\d\.\d{3}/.test(stopped.text), stopped.text);
  assert.equal(runs, before, 'no build was started with money that could not pay for its checks');
});

test('going on after the limit starts from the unfinished files and what their last check said', async (t) => {
  const demo = demoAgent();
  const builds: { request: string; found: string | undefined }[] = [];
  const agent: CodingAgent = {
    name: demo.name,
    async *run(job, signal) {
      const check = job.tools.find((tool) => tool.name === 'check_app');
      if (!check) return yield* demo.run(job, signal);
      const file = join(job.folder, 'src/half.ts');
      builds.push({ request: job.request, found: await readFile(file, 'utf8').catch(() => undefined) });
      await writeFile(file, 'export const half = 1;\n');
      for (const mark of ['data-broken', 'data-crash']) {
        await writeFile(join(job.folder, 'src/App.tsx'), `export const App = () => <p ${mark} />;\n`);
        await check.run({});
      }
      yield { type: 'finished', reason: 'cost', session: '', costUsd: 0.6 };
    },
  };
  const s = await service(t, { agent });
  const { projectId: id } = await s.post('projects', { text: 'A list' });
  const drawn = (await s.until(id, 'layouts')).at(-1)!;
  await s.post(`projects/${id}/choices`, { eventId: drawn.id, choice: 'layout-1' });
  const stopped = (await s.until(id, 'stopped', drawn.id)).at(-1)!;
  assert.ok(stopped.type === 'stopped' && stopped.reason === 'limit', JSON.stringify(stopped));
  await s.post(`projects/${id}/messages`, { text: 'Go on' });
  await s.until(id, 'stopped', stopped.id);
  assert.equal(builds.length, 2, JSON.stringify(s.store.get(id).events.slice(-3)));
  assert.equal(builds[0]!.found, undefined);
  assert.doesNotMatch(builds[0]!.request, /earlier try/);
  assert.equal(builds[1]!.found, 'export const half = 1;\n');
  assert.match(
    builds[1]!.request,
    /holds an earlier try that was not finished[\s\S]*The last check said this, and some of it may be mended already:\n.*missing is not defined/,
  );
  assert.doesNotMatch(builds[1]!.request, /ENOENT|someone/, 'the error of a check that broke can name folders here');
});
