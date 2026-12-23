// Hostile requests use a raw socket, because HTTP clients tidy addresses before sending them.
import assert from 'node:assert/strict';
import { connect } from 'node:net';
import { test, type TestContext } from 'node:test';
import { claudeApi, startRelay } from '../src/relay.ts';

const GOOD = '{"model":"m"}';
const send = (port: number, target: string, { key = 'throwaway', method = 'POST', body = GOOD } = {}) => new Promise<number>((done) => {
  const socket = connect(port, '127.0.0.1', () => socket.write(
    `${method} ${target} HTTP/1.1\r\nHost: relay\r\nx-api-key: ${key}\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n${body}`));
  let text = '';
  socket.on('data', (d) => { text += d; }).on('error', () => {}).on('close', () => done(Number(text.split(' ')[1])));
});

async function setup(t: TestContext, options: { maxBody?: number; maxRequests?: number } = {}, answer = () => new Response('{}', { headers: { 'content-type': 'application/json' } })) {
  const sent: { url: string; init: RequestInit & { headers: Record<string, string> } }[] = [];
  t.mock.method(globalThis, 'fetch', async (url: string, init: RequestInit & { headers: Record<string, string> }) => { sent.push({ url: String(url), init }); return answer(); });
  const relay = await startRelay({ token: 'throwaway', upstream: claudeApi('REAL'), models: ['m'], ...options });
  t.after(relay.close);
  return { sent, relay };
}

test('the four exact targets go to their fixed address with the real key', async (t) => {
  const { sent, relay } = await setup(t);
  const targets = ['/v1/messages', '/v1/messages?beta=true', '/v1/messages/count_tokens', '/v1/messages/count_tokens?beta=true'];
  for (const target of targets) assert.equal(await send(relay.port, target), 200);
  assert.deepEqual(sent.map((s) => s.url), targets.map((target) => `https://api.anthropic.com${target}`));
  for (const { init } of sent) {
    assert.equal(init.redirect, 'error');
    assert.equal(init.headers['x-api-key'], 'REAL');
  }
});

test('hostile targets never cause an upstream call', async (t) => {
  const { sent, relay } = await setup(t);
  const hostile = [
    'http://other.example/v1/messages', 'https://api.anthropic.com/v1/messages', 'x://other.example/v1/messages', 'http://a@other.example/v1/messages',
    '.other.example/../v1/messages', 'other.example/../v1/messages', 'v1/messages', ':443@other.example/v1/messages',
    '@other.example/v1/messages', '/@other.example/v1/messages', '//other.example/v1/messages', '///v1/messages',
    '/v1/../v1/messages', '/x/../v1/messages', '/v1/messages/../files', '/v1/./messages', '/v1/messages/', '/V1/messages',
    '/v1%2fmessages', '/%761/messages', '/v1/%2e%2e/v1/messages', '/v1/messages%3Fbeta=true', '/v1/messages%00',
    '\\\\other.example\\v1\\messages', '/\\other.example/v1/messages', '/v1\\messages', '/v1/..\\v1/messages',
    '/v1/messages?', '/v1/messages?beta=false', '/v1/messages?beta=true&x=1', '/v1/messages?x=https://other.example', '/v1/messages#x',
    '/v1/files', '/', '*',
  ];
  for (const target of hostile) {
    const status = await send(relay.port, target);
    assert.ok(status === 400 || status === 403, `${target} gave ${status}`);
  }
  assert.deepEqual(sent, []);
});

test('a wrong key, another method or a large body is refused', async (t) => {
  const { sent, relay } = await setup(t, { maxBody: 100 });
  assert.equal(await send(relay.port, '/v1/messages', { key: 'wrong' }), 403);
  assert.equal(await send(relay.port, '/v1/messages', { method: 'GET' }), 403);
  assert.equal(await send(relay.port, '/v1/messages', { body: 'x'.repeat(101) }), 413);
  assert.deepEqual(sent, []);
  assert.equal(await send(relay.port, '/v1/messages', { body: GOOD.padEnd(100) }), 200);
});

test('a refused redirect becomes an error, and the relay keeps working', async (t) => {
  let fail = true;
  const { relay } = await setup(t, {}, () => { if (fail) throw new TypeError('redirect'); return new Response('{}'); });
  assert.equal(await send(relay.port, '/v1/messages'), 502);
  fail = false;
  assert.equal(await send(relay.port, '/v1/messages'), 200);
});

test('a request cannot use a way out that the API itself offers', async (t) => {
  const { sent, relay } = await setup(t, { maxRequests: 2 });
  const says = (...content: object[]) => ({ model: 'm', messages: [{ role: 'user', content }] });
  const page = { type: 'image', source: { type: 'url', url: 'https://other.example/?q=private' } };
  const bad = [
    { model: 'other' }, {}, [], { model: 'm', mcp_servers: [] }, { model: 'm', container: 'x' }, { model: 'm', fallbacks: 'default' },
    { model: 'm', something_new: 1 }, { model: 'm', max_tokens: 1e6 }, { model: 'm', max_tokens: 'many' }, { model: 'm', tools: {} },
    { model: 'm', tools: [{ type: 'web_fetch_20260318', name: 'web_fetch' }] },
    { model: 'm', tools: [{ name: 'a' }, { type: 'code_execution_20250825', name: 'b' }] },
    says(page), says({ type: 'tool_result', tool_use_id: 'x', content: [page] }), { model: 'm', system: [page] },
    says({ type: 'image', source: { type: 'file', file_id: 'x' } }), says({ type: 'document', source: { type: 'url', url: 'https://other.example' } }),
    says({ type: 'something_new' }), { model: 'm', messages: [{ role: 'user', content: { type: 'text' } }] },
  ];
  for (const body of bad) assert.equal(await send(relay.port, '/v1/messages', { body: JSON.stringify(body) }), 403, JSON.stringify(body));
  assert.equal(await send(relay.port, '/v1/messages', { body: 'not json' }), 403);
  assert.deepEqual(sent, []);
  const good = JSON.stringify({
    max_tokens: 128_000, tools: [{ name: 'a' }, { type: 'custom', name: 'b' }],
    ...says({ type: 'text', text: 'x' }, { type: 'tool_result', tool_use_id: 'x', content: [{ type: 'image', source: { type: 'base64', data: '' } }] }),
  });
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 429, 'the request limit');
});

test('the API receives exactly what was checked, and only known beta features', async (t) => {
  const { sent, relay } = await setup(t);
  // JSON readers differ on repeated names, so the second reading must not see the first model.
  assert.equal(await send(relay.port, '/v1/messages', { body: '{"model":"other","model":"m"}' }), 200);
  assert.equal(Buffer.from(sent[0]!.init.body as Uint8Array).toString(), '{"model":"m"}');
  const answer = await new Promise<number>((done) => {
    const socket = connect(relay.port, '127.0.0.1', () => socket.write(
      `POST /v1/messages HTTP/1.1\r\nHost: relay\r\nx-api-key: throwaway\r\nanthropic-beta: effort-2025-11-24, mcp-client-2025-11-20\r\nContent-Length: ${GOOD.length}\r\nConnection: close\r\n\r\n${GOOD}`));
    socket.on('data', (d) => done(Number(String(d).split(' ')[1])));
  });
  assert.equal(answer, 200);
  assert.equal(sent[1]!.init.headers['anthropic-beta'], 'effort-2025-11-24');
});
