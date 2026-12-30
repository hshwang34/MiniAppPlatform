// Hostile requests use a raw socket, because HTTP clients tidy addresses before sending them.
import assert from 'node:assert/strict';
import { connect } from 'node:net';
import { test, type TestContext } from 'node:test';
import { createServer, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { Budget, costUsd, mostUsd } from '../src/ai/budget.ts';
import { claudeApi, startRelay, type RelayOptions } from '../src/agent/relay.ts';

const MODEL = 'claude-opus-5-6';
const GOOD = JSON.stringify({ model: MODEL, max_tokens: 1000 });
const send = (port: number, target: string, { key = 'throwaway', method = 'POST', body = GOOD } = {}) =>
  new Promise<number>((done) => {
    const socket = connect(port, '127.0.0.1', () =>
      socket.write(
        `${method} ${target} HTTP/1.1\r\nHost: relay\r\nx-api-key: ${key}\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n${body}`,
      ),
    );
    let text = '';
    socket
      .on('data', (d) => {
        text += d;
      })
      .on('error', () => {})
      .on('close', () => done(Number(text.split(' ')[1])));
  });

async function setup(
  t: TestContext,
  options: Partial<RelayOptions> = {},
  answer = () => new Response('{"input_tokens":10}', { headers: { 'content-type': 'application/json' } }),
) {
  const sent: { url: string; init: RequestInit & { headers: Record<string, string> } }[] = [];
  t.mock.method(globalThis, 'fetch', async (url: string, init: RequestInit & { headers: Record<string, string> }) => {
    sent.push({ url: String(url), init });
    return answer();
  });
  const relay = await startRelay({
    token: 'throwaway',
    upstream: claudeApi('REAL'),
    models: [MODEL],
    budget: new Budget(5),
    ...options,
  });
  t.after(relay.close);
  return { sent, relay };
}

test('the four exact targets go to their fixed address with the real key', async (t) => {
  const { sent, relay } = await setup(t);
  const targets = [
    '/v1/messages',
    '/v1/messages?beta=true',
    '/v1/messages/count_tokens',
    '/v1/messages/count_tokens?beta=true',
  ];
  for (const target of targets) assert.equal(await send(relay.port, target), 200);
  const count = targets[3]!; // Asked by the relay itself before each paid request.
  assert.deepEqual(
    sent.map((s) => s.url),
    [count, targets[0], count, targets[1], targets[2], count].map((target) => `https://api.anthropic.com${target}`),
  );
  for (const { init } of sent) {
    assert.equal(init.redirect, 'error');
    assert.equal(init.headers['x-api-key'], 'REAL');
  }
});

test('hostile targets never cause an upstream call', async (t) => {
  const { sent, relay } = await setup(t);
  const hostile = [
    'http://other.example/v1/messages',
    'https://api.anthropic.com/v1/messages',
    'x://other.example/v1/messages',
    'http://a@other.example/v1/messages',
    '.other.example/../v1/messages',
    'other.example/../v1/messages',
    'v1/messages',
    ':443@other.example/v1/messages',
    '@other.example/v1/messages',
    '/@other.example/v1/messages',
    '//other.example/v1/messages',
    '///v1/messages',
    '/v1/../v1/messages',
    '/x/../v1/messages',
    '/v1/messages/../files',
    '/v1/./messages',
    '/v1/messages/',
    '/V1/messages',
    '/v1%2fmessages',
    '/%761/messages',
    '/v1/%2e%2e/v1/messages',
    '/v1/messages%3Fbeta=true',
    '/v1/messages%00',
    '\\\\other.example\\v1\\messages',
    '/\\other.example/v1/messages',
    '/v1\\messages',
    '/v1/..\\v1/messages',
    '/v1/messages?',
    '/v1/messages?beta=false',
    '/v1/messages?beta=true&x=1',
    '/v1/messages?x=https://other.example',
    '/v1/messages#x',
    '/v1/files',
    '/',
    '*',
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
  const { relay } = await setup(t, {}, () => {
    if (fail) throw new TypeError('redirect');
    return new Response('{"input_tokens":10}');
  });
  assert.equal(await send(relay.port, '/v1/messages'), 502);
  fail = false;
  assert.equal(await send(relay.port, '/v1/messages'), 200);
});

test('a request cannot use a way out that the API itself offers', async (t) => {
  const { sent, relay } = await setup(t, { budget: new Budget(5, 2) });
  const says = (...content: object[]) => ({ model: MODEL, messages: [{ role: 'user', content }] });
  const page = { type: 'image', source: { type: 'url', url: 'https://other.example/?q=private' } };
  const bad = [
    { model: 'other' },
    {},
    [],
    { model: MODEL, mcp_servers: [] },
    { model: MODEL, container: 'x' },
    { model: MODEL, fallbacks: 'default' },
    { model: MODEL, something_new: 1 },
    { model: MODEL, max_tokens: 16_001 },
    { model: MODEL, max_tokens: 'many' },
    { model: MODEL, max_tokens: 0 },
    { model: MODEL, max_tokens: 1.5 },
    { model: MODEL },
    { model: MODEL, tools: {} },
    { model: MODEL, tools: [{ type: 'web_fetch_20260318', name: 'web_fetch' }] },
    { model: MODEL, tools: [{ name: 'a' }, { type: 'code_execution_20250825', name: 'b' }] },
    says(page),
    says({ type: 'tool_result', tool_use_id: 'x', content: [page] }),
    { model: MODEL, system: [page] },
    says({ type: 'image', source: { type: 'file', file_id: 'x' } }),
    says({ type: 'document', source: { type: 'url', url: 'https://other.example' } }),
    says({ type: 'something_new' }),
    says({ type: 'tool_reference', tool_name: 'a' }),
    says({ type: 'tool_result', tool_use_id: 'x', content: [{ type: 'tool_reference', tool_name: 'a' }] }),
    ...[
      { edits: [{ type: 'compact_20260112' }] },
      { edits: [{ type: 'clear_tool_uses_20250919' }, { type: 'compact_20260112' }] },
      { edits: [{}] },
      { edits: {} },
      { edits: [], other: 1 },
      [],
    ].map((context_management) => ({ model: MODEL, context_management })),
    { model: MODEL, messages: [{ role: 'user', content: { type: 'text' } }] },
  ];
  for (const body of bad)
    assert.equal(await send(relay.port, '/v1/messages', { body: JSON.stringify(body) }), 403, JSON.stringify(body));
  for (const body of bad.filter((b) => 'model' in b && !('max_tokens' in b) && Object.keys(b).length > 1)) {
    assert.equal(
      await send(relay.port, '/v1/messages', { body: JSON.stringify({ max_tokens: 10, ...body }) }),
      403,
      JSON.stringify(body),
    );
  }
  assert.equal(await send(relay.port, '/v1/messages', { body: 'not json' }), 403);
  assert.deepEqual(sent, []);
  const good = JSON.stringify({
    max_tokens: 16_000,
    context_management: {
      edits: [{ type: 'clear_thinking_20251015', keep: 'all' }, { type: 'clear_tool_uses_20250919' }],
    },
    tools: [{ name: 'a' }, { type: 'custom', name: 'b' }],
    ...says(
      { type: 'text', text: 'x' },
      { type: 'tool_result', tool_use_id: 'x', content: [{ type: 'image', source: { type: 'base64', data: '' } }] },
    ),
  });
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 200);
  assert.equal(await send(relay.port, '/v1/messages', { body: good }), 402, 'the request limit');
});

test('the API receives exactly what was checked, and only known beta features', async (t) => {
  const { sent, relay } = await setup(t);
  // JSON readers differ on repeated names, so the second reading must not see the first model.
  assert.equal(await send(relay.port, '/v1/messages', { body: GOOD.replace('{', '{"model":"other",') }), 200);
  assert.equal(Buffer.from(sent[1]!.init.body as Uint8Array).toString(), GOOD);
  const answer = await new Promise<number>((done) => {
    const socket = connect(relay.port, '127.0.0.1', () =>
      socket.write(
        `POST /v1/messages HTTP/1.1\r\nHost: relay\r\nx-api-key: throwaway\r\nanthropic-beta: effort-2025-11-24, mcp-client-2025-11-20\r\nContent-Length: ${GOOD.length}\r\nConnection: close\r\n\r\n${GOOD}`,
      ),
    );
    socket.on('data', (d) => done(Number(String(d).split(' ')[1])));
  });
  assert.equal(answer, 200);
  assert.equal(sent[3]!.init.headers['anthropic-beta'], 'effort-2025-11-24');
});

// From here on, a real local server plays the API, so that its side of each connection can be watched.
const START = {
  type: 'message_start',
  message: {
    usage: {
      input_tokens: 1000,
      cache_creation_input_tokens: 3000,
      cache_creation: { ephemeral_5m_input_tokens: 1000, ephemeral_1h_input_tokens: 2000 },
      cache_read_input_tokens: 10_000,
      output_tokens: 1,
    },
  },
};
const END = [{ type: 'message_delta', usage: { output_tokens: 500 } }, { type: 'message_stop' }];
const say = (response: ServerResponse, ...events: object[]) => {
  for (const e of events) response.write(`data: ${JSON.stringify(e)}\n\n`);
};
const until = async (ready: () => boolean, what: string) => {
  for (const end = Date.now() + 5000; !ready(); await new Promise((done) => setTimeout(done, 10)))
    assert.ok(Date.now() < end, what);
};

async function fakeApi(t: TestContext, options: Partial<RelayOptions>, answer: (response: ServerResponse) => unknown) {
  const seen = { started: 0, closedEarly: 0, counted: 0, tokens: 100 };
  const api = createServer((request, response) => {
    if (request.url === '/v1/messages/count_tokens?beta=true') {
      seen.counted++;
      return void request.resume().on('end', () => response.end(JSON.stringify({ input_tokens: seen.tokens })));
    }
    seen.started++;
    response.on('close', () => {
      if (!response.writableFinished) seen.closedEarly++;
    });
    request.resume().on('end', () => {
      response.setHeader('content-type', 'text/event-stream');
      void answer(response);
    });
  });
  await new Promise<void>((done) => api.listen(0, '127.0.0.1', done));
  const real = globalThis.fetch;
  t.mock.method(globalThis, 'fetch', (url: string, init: RequestInit) =>
    real(url.replace('https://api.anthropic.com', `http://127.0.0.1:${(api.address() as AddressInfo).port}`), init),
  );
  const budget = options.budget ?? new Budget(5);
  const relay = await startRelay({
    token: 'throwaway',
    upstream: claudeApi('REAL'),
    models: [MODEL],
    ...options,
    budget,
  });
  t.after(() => {
    relay.close();
    api.closeAllConnections();
    api.close();
  });
  return { seen, relay, budget };
}

const open = (port: number, body = GOOD) =>
  connect(port, '127.0.0.1')
    .on('error', () => {})
    .on('connect', function (this: ReturnType<typeof connect>) {
      this.write(
        `POST /v1/messages HTTP/1.1\r\nHost: relay\r\nx-api-key: throwaway\r\nContent-Length: ${body.length}\r\n\r\n${body}`,
      );
    });
const near = (actual: number, expected: number) =>
  assert.ok(Math.abs(actual - expected) < 1e-9, `${actual} is not ${expected}`);
const RESERVED = mostUsd(MODEL, 100 * 1.05 + 1000, 1000);

for (const phase of ['before the reply', 'during the reply']) {
  for (const who of ['the agent goes away', 'the relay closes', 'the run is cancelled']) {
    test(`a paid request stops when ${who} ${phase}`, async (t) => {
      const cancel = new AbortController();
      const { seen, relay, budget } = await fakeApi(t, { signal: cancel.signal }, (response) => {
        if (phase === 'during the reply') say(response, START);
      });
      const agent = open(relay.port).resume();
      await until(() => seen.started === 1, 'the request arrived');
      if (phase === 'during the reply') await until(() => agent.bytesRead > 0, 'the reply began');
      if (who === 'the agent goes away') agent.destroy();
      else if (who === 'the relay closes') relay.close();
      else cancel.abort();
      await until(() => seen.closedEarly === 1, 'the API saw the connection close');
      await until(() => budget.spentUsd > 0, 'the request was settled');
      near(budget.spentUsd, RESERVED);
    });
  }
}

test('a slow reader holds back the API, and leaving still stops it', async (t) => {
  let sent = 0;
  const total = 200;
  const { seen, relay } = await fakeApi(t, {}, async (response) => {
    response.setMaxListeners(0);
    const part = Buffer.alloc(1024 * 1024, 'x');
    for (; sent < total && !response.destroyed; sent++)
      if (!response.write(part))
        await new Promise((done) => {
          response.once('drain', done).once('close', done);
        });
  });
  const agent = open(relay.port).pause();
  await until(() => sent > 0, 'the reply began');
  await new Promise((done) => setTimeout(done, 1000));
  assert.ok(sent < total / 2, `${sent} MB were read for an agent that reads nothing`);
  agent.destroy();
  await until(() => seen.closedEarly === 1, 'the API saw the connection close');
});

test('a reply is charged by its usage, with cache writes and reads', async (t) => {
  // $4, $5, $8, $0.20 and $20 for a million tokens.
  const expected = (1000 * 4 + 1000 * 5 + 2000 * 8 + 10_000 * 0.2 + 500 * 20) / 1e6;
  const { relay, budget } = await fakeApi(t, {}, (response) => {
    say(response, START, ...END);
    response.end();
  });
  assert.equal(await send(relay.port, '/v1/messages'), 200);
  near(budget.spentUsd, expected);
  const usage = { ...START.message.usage, output_tokens: 500 };
  near(costUsd(MODEL, { ...usage, inference_geo: 'us' })!, expected * 1.1);
  near(costUsd(MODEL, { ...usage, cache_creation: undefined })!, expected + (1000 * 3) / 1e6);
  assert.equal(costUsd(MODEL, { input_tokens: 5 }), undefined);
});

test('a reply in one piece is charged too, and a refusal by the API is free', async (t) => {
  let status = 200;
  const { relay, budget } = await fakeApi(t, {}, (response) => {
    response
      .writeHead(status, { 'content-type': 'application/json' })
      .end(status === 200 ? '{"usage":{"input_tokens":1000,"output_tokens":100}}' : '{"type":"error"}');
  });
  assert.equal(await send(relay.port, '/v1/messages'), 200);
  near(budget.spentUsd, 0.006);
  status = 429;
  assert.equal(await send(relay.port, '/v1/messages'), 429);
  near(budget.spentUsd, 0.006);
  status = 500;
  assert.equal(await send(relay.port, '/v1/messages'), 500);
  near(budget.spentUsd, 0.006 + RESERVED);
});

test('a cut stream or a missing usage keeps the whole reservation', async (t) => {
  let cut = true;
  const { relay, budget } = await fakeApi(t, {}, (response) => {
    if (!cut) return response.end('data: {"type":"message_stop"}\n\n');
    say(response, START);
    setTimeout(() => response.destroy(), 50);
  });
  await send(relay.port, '/v1/messages');
  await until(() => budget.spentUsd > 0, 'the cut request was settled');
  near(budget.spentUsd, RESERVED);
  cut = false;
  await send(relay.port, '/v1/messages');
  near(budget.spentUsd, RESERVED * 2);
});

test('requests that run together cannot pass the limit, and held money comes back', async (t) => {
  const waiting: ServerResponse[] = [];
  const { seen, relay, budget } = await fakeApi(t, { budget: new Budget(RESERVED * 2.5) }, (response) => {
    waiting.push(response);
  });
  const sending = [1, 2, 3].map(() => send(relay.port, '/v1/messages'));
  await until(() => waiting.length === 2 && seen.counted === 3, 'three were counted and two were sent');
  await Promise.race(sending);
  assert.equal(waiting.length, 2);
  assert.equal(budget.refused, false, 'the money may come back');
  const small = { type: 'message_start', message: { usage: { input_tokens: 50, output_tokens: 1 } } };
  for (const response of waiting) {
    say(response, small, ...END);
    response.end();
  }
  assert.deepEqual((await Promise.all(sending)).sort(), [200, 200, 429]);
  assert.ok(budget.spentUsd < budget.limitUsd);
});

test('no more than four requests run at once', async (t) => {
  const waiting: ServerResponse[] = [];
  const { relay } = await fakeApi(t, {}, (response) => {
    waiting.push(response);
  });
  const sending = [1, 2, 3, 4].map(() => send(relay.port, '/v1/messages'));
  await until(() => waiting.length === 4, 'four arrived');
  assert.equal(await send(relay.port, '/v1/messages'), 429);
  for (const response of waiting) response.end();
  await Promise.all(sending);
});

test('a used up budget stops every later relay of the run', async (t) => {
  const budget = new Budget(RESERVED * 1.5);
  const first = await fakeApi(t, { budget }, (response) => {
    response.end();
  });
  assert.equal(await send(first.relay.port, '/v1/messages'), 200);
  near(budget.spentUsd, RESERVED);
  first.relay.close();
  const repair = await startRelay({ token: 'throwaway', upstream: claudeApi('REAL'), models: [MODEL], budget });
  t.after(repair.close);
  assert.equal(await send(repair.port, '/v1/messages'), 402);
  assert.equal(budget.refused, true);
  assert.equal(first.seen.started, 1, 'only the free count was sent');
});

test('a large request is counted before it is refused', async (t) => {
  const body = JSON.stringify({
    model: MODEL,
    max_tokens: 1000,
    messages: [{ role: 'user', content: 'x'.repeat(200_000) }],
  });
  const { seen, relay, budget } = await fakeApi(t, { budget: new Budget(0.5) }, (response) => {
    say(response, START, ...END);
    response.end();
  });
  assert.equal(await send(relay.port, '/v1/messages', { body }), 200);
  seen.tokens = 100_000;
  assert.equal(await send(relay.port, '/v1/messages', { body }), 402);
  assert.equal(seen.started, 1);
  assert.ok(budget.spentUsd < 0.05);
});

test('asking for the longer cache reserves its higher price', async (t) => {
  const { relay, budget } = await fakeApi(t, {}, (response) => {
    response.end();
  });
  const body = JSON.stringify({
    model: MODEL,
    max_tokens: 1000,
    system: [{ type: 'text', text: 'x', cache_control: { type: 'ephemeral', ttl: '1h' } }],
  });
  await send(relay.port, '/v1/messages', { body });
  near(budget.spentUsd, mostUsd(MODEL, 1105, 1000, true));
  assert.ok(budget.spentUsd > mostUsd(MODEL, 1105, 1000));
});

test('the reservation follows the count, not the size, for a picture', async (t) => {
  const { seen, relay, budget } = await fakeApi(t, {}, (response) => {
    response.end();
  });
  seen.tokens = 50_000;
  const picture = { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'AAAA' } };
  for (const content of [[picture], [{ type: 'tool_result', tool_use_id: 'x', content: [picture] }]]) {
    const before = budget.spentUsd;
    await send(relay.port, '/v1/messages', {
      body: JSON.stringify({ model: MODEL, max_tokens: 1000, messages: [{ role: 'user', content }] }),
    });
    near(budget.spentUsd - before, mostUsd(MODEL, 50_000 * 1.05 + 1000, 1000));
  }
});

test('a model without a known price is refused at the start', async () => {
  await assert.rejects(
    startRelay({ token: 'x', upstream: claudeApi('REAL'), models: ['claude-unknown'], budget: new Budget(5) }),
    /No price/,
  );
});
