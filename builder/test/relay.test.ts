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
  const bad = [
    { model: 'other' }, {}, { model: 'm', mcp_servers: [] }, { model: 'm', container: 'x' }, { model: 'm', max_tokens: 1e6 }, { model: 'm', max_tokens: 'many' },
    { model: 'm', fallbacks: 'default' }, { model: 'm', tools: [{ type: 'web_fetch_20260318', name: 'web_fetch' }] },
    { model: 'm', tools: [{ name: 'a' }, { type: 'code_execution_20250825', name: 'b' }] }, { model: 'm', tools: {} }, [],
  ];
  for (const body of bad) assert.equal(await send(relay.port, '/v1/messages', { body: JSON.stringify(body) }), 403, JSON.stringify(body));
  assert.equal(await send(relay.port, '/v1/messages', { body: 'not json' }), 403);
  assert.deepEqual(sent, []);
  const good = JSON.stringify({ model: 'm', max_tokens: 100, tools: [{ name: 'a' }, { type: 'custom', name: 'b' }] });
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 429, 'the request limit');
});
