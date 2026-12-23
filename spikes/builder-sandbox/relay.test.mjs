import assert from 'node:assert/strict';
import { connect } from 'node:net';
import { test } from 'node:test';
import { claudeApi, startRelay } from './relay.mjs';

const send = (port, target, key) => new Promise((done, fail) => {
  const socket = connect(port, '127.0.0.1', () => socket.end(
    `POST ${target} HTTP/1.1\r\nHost: relay\r\nx-api-key: ${key}\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}`));
  let text = '';
  socket.on('data', (d) => { text += d; }).on('error', fail).on('close', () => done(Number(text.split(' ')[1])));
});

test('the real key only ever goes to the Claude API', async (t) => {
  const sent = [];
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    sent.push({ url: new URL(url), options });
    return new Response('{}', { headers: { 'content-type': 'application/json' } });
  });
  const relay = await startRelay({ token: 'throwaway', upstream: claudeApi('REAL') });
  t.after(relay.close);

  assert.equal(await send(relay.port, '/v1/messages?beta=true', 'throwaway'), 200);
  assert.equal(sent[0].url.href, 'https://api.anthropic.com/v1/messages?beta=true');
  assert.equal(sent[0].options.headers['x-api-key'], 'REAL');
  assert.equal(sent[0].options.redirect, 'error');

  for (const target of ['x://other.example/v1/messages', 'http://a@other.example/v1/messages', '//other.example/v1/messages',
    '/v1/files', '/v1/messages/../files']) await send(relay.port, target, 'throwaway');
  assert.equal(await send(relay.port, '/v1/messages', 'wrong'), 403);
  assert.deepEqual([...new Set(sent.map((s) => s.url.origin + s.url.pathname))], ['https://api.anthropic.com/v1/messages']);
});
