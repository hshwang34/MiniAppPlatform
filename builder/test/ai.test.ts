import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Api, Message, Model } from '@earendil-works/pi-ai';
import { fauxAssistantMessage, fauxProvider } from '@earendil-works/pi-ai/providers/faux';
import { Ai, MAX_REPLY, mostTokens, mostUsd } from '../src/ai/ai.ts';
import { Budget } from '../src/ai/budget.ts';

const hello = [{ role: 'user', content: 'Hello', timestamp: 0 }] satisfies Message[];
type Send = ReturnType<Ai['sender']>;
const ask = async (send: Send, model: Model<Api>, messages: Message[] = hello) =>
  (await send(model, { messages } as never)).result();

test('keys leave the environment, and only services with a key can be used', () => {
  const env: NodeJS.ProcessEnv = { ANTHROPIC_API_KEY: 'sk-ant-api-a', GEMINI_API_KEY: 'key-g', PATH: '/bin' };
  const ai = Ai.fromEnvironment(env);
  assert.deepEqual(env, { PATH: '/bin' });
  assert.deepEqual([...new Set(ai.choices().map((c) => c.service))].sort(), ['anthropic', 'google']);
  assert.equal(ai.model('anthropic/claude-opus-5-6').id, 'claude-opus-5-6');
  assert.throws(() => ai.model('openai/gpt-6-sol'), /can't be used/);
  assert.throws(() => Ai.fromEnvironment({}), /No AI key is set/);
  for (const login of [{ ANTHROPIC_API_KEY: 'sk-ant-oat01-x' }, { OPENAI_API_KEY: 'eyJ.account' }]) {
    assert.throws(
      () => Ai.fromEnvironment(login),
      (e: Error) => /account login/.test(e.message) && !/oat01|eyJ/.test(e.message),
    );
  }
});

test('a model without a known price is never offered', () => {
  const free = fauxProvider({
    provider: 'free',
    models: [{ id: 'm', input: ['text', 'image'], cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 } }],
  });
  const ai = new Ai(new Map([['free', 'k']]), [free.provider]);
  assert.deepEqual(ai.choices(), []);
  assert.throws(() => ai.model('free/m'), /can't be used/);
});

test('the most a request can cost counts prices for long input, new text and pictures', () => {
  const cost = {
    input: 2,
    output: 10,
    cacheRead: 0.1,
    cacheWrite: 2.5,
    tiers: [{ inputTokensAbove: 1000, input: 4, output: 20, cacheRead: 1, cacheWrite: 5 }],
  };
  assert.equal(mostUsd({ cost, maxTokens: 100 }, 1000), ((1000 * 2.5 + 100 * 10) * 1.1) / 1e6);
  assert.equal(mostUsd({ cost, maxTokens: 1e6 }, 1001), ((1001 * 5 + MAX_REPLY * 20) * 1.1) / 1e6);
  const model = { id: 'm', provider: 'p' };
  const picture = {
    role: 'user' as const,
    timestamp: 0,
    content: [{ type: 'image' as const, data: 'x'.repeat(1e6), mimeType: 'image/png' }],
  };
  const one = mostTokens(model, [picture] as never);
  assert.ok(one > 8000 && one < 8200, 'a picture counts by its size on screen, not in bytes');
  const reply = {
    ...fauxAssistantMessage('Hi'),
    model: 'm',
    provider: 'p',
    usage: { input: 10, cacheRead: 200, cacheWrite: 30, output: 5, totalTokens: 245, cost: {} },
  };
  assert.ok(mostTokens(model, [picture, reply] as never) < 245 + 3010, 'what the model has read is known');
  assert.ok(
    mostTokens({ id: 'other', provider: 'p' }, [picture, reply] as never) > one,
    'another model counts for itself',
  );
});

test('money is set aside before a request leaves', async () => {
  const faux = fauxProvider({
    models: [
      {
        id: 'm',
        maxTokens: 64_000,
        input: ['text', 'image'],
        cost: { input: 1, output: 10, cacheRead: 0.1, cacheWrite: 1 },
      },
    ],
  });
  const ai = new Ai(new Map([['faux', 'k']]), [faux.provider]);
  const model = faux.getModel();
  faux.setResponses([fauxAssistantMessage('Hi'), fauxAssistantMessage('Never sent')]);
  const budget = new Budget(0.2);
  assert.equal((await ask(ai.sender(budget), model)).stopReason, 'stop');
  assert.ok(budget.spentUsd > 0 && budget.spentUsd < 0.001, 'the real cost replaces what was set aside');
  const tight = new Budget(0.04);
  const refused = await ask(ai.sender(tight), model);
  assert.equal(refused.stopReason, 'error');
  assert.ok(tight.refused);
  assert.equal(faux.state.callCount, 1);
  const longer = new Budget(0.08); // Enough for the shortest usual reply, but not for twice that.
  assert.equal((await ask(ai.sender(longer, { maxReply: 2 * MAX_REPLY }), model)).stopReason, 'error');
  assert.ok(longer.refused, 'a longer reply sets more aside');
});

test('a request for work that has ended is not sent, and costs nothing', async () => {
  const faux = fauxProvider({
    models: [{ id: 'm', input: ['text', 'image'], cost: { input: 1, output: 10, cacheRead: 0.1, cacheWrite: 1 } }],
  });
  const budget = new Budget(1),
    send = new Ai(new Map([['faux', 'k']]), [faux.provider]).sender(budget);
  assert.equal(
    (await (await send(faux.getModel(), { messages: hello } as never, { signal: AbortSignal.abort() })).result())
      .stopReason,
    'error',
  );
  assert.deepEqual([budget.spentUsd, budget.refused, faux.state.callCount], [0, false, 0]);
});

test('a reply gets shorter before the money is called used up', async () => {
  const faux = fauxProvider({
    models: [
      {
        id: 'm',
        maxTokens: 64_000,
        input: ['text', 'image'],
        cost: { input: 1, output: 10, cacheRead: 0.1, cacheWrite: 1 },
      },
    ],
  });
  const ai = new Ai(new Map([['faux', 'k']]), [faux.provider]);
  const allowed: number[] = [];
  const answer = (_: unknown, options: { maxTokens?: number } | undefined) => {
    allowed.push(options!.maxTokens!);
    return fauxAssistantMessage('Hi');
  };
  faux.setResponses([answer, answer] as never);
  const budget = new Budget(0.1);
  assert.equal((await ask(ai.sender(budget), faux.getModel())).stopReason, 'stop');
  assert.ok(allowed[0]! >= MAX_REPLY / 4 && allowed[0]! < MAX_REPLY, `a shorter one: ${allowed[0]}`);
  assert.ok((allowed[0]! * 10 * 1.1) / 1e6 <= 0.1, 'and it still fits the limit');
  await ask(ai.sender(new Budget(5)), faux.getModel());
  assert.equal(allowed[1], MAX_REPLY, 'with enough money it has its full length');
});

test('a request without a limit for its reply never leaves', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => new Response('', { status: 500 }));
  const ai = new Ai(new Map([['openai', 'not-an-api-key']])); // Pi leaves the limit out for these.
  const reply = await ask(ai.sender(new Budget(5)), ai.model('openai/gpt-6-sol'));
  assert.match(reply.errorMessage!, /without a limit/);
  assert.equal(fetch.mock.callCount(), 0);
});

test('each service gets only its own key, and nothing about this computer', async (t) => {
  const seen: { url: string; all: string; agent: string | null }[] = [];
  // Nothing leaves this computer. Any address other than the three expected ones fails the test.
  t.mock.method(globalThis, 'fetch', async (input: string | URL | Request, init?: RequestInit) => {
    const request = new Request(input, init);
    seen.push({
      url: request.url,
      agent: request.headers.get('user-agent'),
      all: JSON.stringify([request.url, ...request.headers]) + (await request.text()),
    });
    return new Response('{"error":{"type":"authentication_error","message":"no","code":401}}', {
      status: 401,
      headers: { 'content-type': 'application/json' },
    });
  });
  const keys = new Map([
    ['anthropic', 'secret-one'],
    ['openai', 'sk-secret-two'],
    ['google', 'secret-three'],
  ]);
  const ai = new Ai(keys);
  const budget = new Budget(5);
  for (const id of ['anthropic/claude-opus-5-6', 'openai/gpt-6-sol', 'google/gemini-3.8-flash']) {
    const reply = await ask(ai.sender(budget), ai.model(id));
    assert.equal(reply.stopReason, 'error', id);
  }
  assert.deepEqual(
    seen.map((s) => new URL(s.url).host),
    ['api.anthropic.com', 'api.openai.com', 'generativelanguage.googleapis.com'],
    'a refused key is not tried again',
  );
  for (const [i, own] of [...keys.values()].entries()) {
    for (const key of keys.values()) assert.equal(seen[i]!.all.includes(key), key === own);
    assert.ok(!seen[i]!.all.includes('pi.dev'));
    assert.ok(!seen[i]!.url.includes(own), 'a key is never in an address');
  }
  assert.deepEqual(
    seen.map((s) => s.agent),
    Array(3).fill('miniapp-builder'),
  );
  assert.equal(budget.spentUsd, 0, 'a refused request costs nothing');
});
