// The fake platform answers blocks, web addresses and notifications as the examples say that the Kotlin one shares with it.
import './everything.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { FakeGateway, type Session } from '../src/gateway/fake.ts';
import { OUTSIDE_LIMITS, type Conditions } from '../src/gateway/outside.ts';
import type { Access, JsonObject, Manifest, Tool } from '../src/app/manifest.ts';

interface Refused {
  code: number;
  reason: string;
  retryAfterSeconds?: number;
}
interface Exchange {
  send?: object;
  result?: unknown;
  error?: Refused;
  later?: { ticket: string; result?: unknown; error?: Refused }[];
  person?: 'allow' | 'not_now';
  operations?: string[];
  change?: Conditions;
  wait?: number;
}
const examples = JSON.parse(readFileSync(join(import.meta.dirname, '../contract/block-examples.json'), 'utf8')) as {
  now: string;
  access: Access[];
  sessions: {
    name: string;
    as: 'screen' | 'readOnlyTool' | 'changingTool';
    given?: Conditions & { access?: Access[] };
    exchanges: Exchange[];
  }[];
};
const tool = (readOnlyHint: boolean): Tool => ({
  name: 't',
  description: 't',
  inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  annotations: { readOnlyHint },
});
const manifestOf = (access: Access[]): Manifest => ({
  formatVersion: 2,
  id: 'dev.miniapp.made.days',
  name: 'Days',
  version: '1.0',
  versionCode: 1,
  access,
  dataTypes: [],
  tools: [tool(true)],
});
const NOW = Date.parse(`${examples.now}:00Z`);
const soon = () => new Promise((done) => setTimeout(done, 5));

for (const session of examples.sessions) {
  test(`shared example: ${session.name}`, async () => {
    const { access, ...conditions } = session.given ?? {};
    const gateway = new FakeGateway(manifestOf(access ?? examples.access), {
      now: () => NOW,
      zone: 'UTC',
      conditions,
      answerMs: 0,
    });
    const page: Session =
      session.as === 'screen' ? gateway.openScreen() : gateway.openTool(tool(session.as === 'readOnlyTool'), {});
    const pushed: {
      method: string;
      params: { ticket: string; result?: unknown; error?: { code: number; data: JsonObject } };
    }[] = [];
    page.push = (text) => void pushed.push(JSON.parse(text));
    const names = new Map<string, unknown>();
    const fill = (value: unknown): unknown => {
      if (typeof value === 'string' && names.has(value)) return names.get(value);
      if (Array.isArray(value)) return value.map(fill);
      if (value && typeof value === 'object')
        return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, fill(v)]));
      return value;
    };
    const match = (want: unknown, got: unknown, place: string): void => {
      if (want === '*') return assert.notEqual(got, undefined, place);
      if (typeof want === 'string' && want.startsWith('$') && !names.has(want)) return void names.set(want, got);
      if (Array.isArray(want)) {
        assert.ok(Array.isArray(got) && got.length === want.length, `${place}: ${JSON.stringify(got)}`);
        return want.forEach((w, i) => match(w, got[i], `${place}[${i}]`));
      }
      if (want && typeof want === 'object') {
        assert.ok(got && typeof got === 'object', `${place}: ${JSON.stringify(got)}`);
        assert.deepEqual(Object.keys(got).sort(), Object.keys(want).sort(), place);
        return Object.entries(want).forEach(([k, w]) => match(w, (got as JsonObject)[k], `${place}.${k}`));
      }
      assert.deepEqual(got, fill(want), place);
    };
    const refused = (want: Refused, got: { code: number; data?: JsonObject } | undefined, place: string) => {
      assert.ok(got, `${place} is refused`);
      assert.equal(got.code, want.code, place);
      assert.equal(got.data?.reason, want.reason, place);
      if (want.retryAfterSeconds !== undefined) match(want.retryAfterSeconds, got.data?.retryAfterSeconds, place);
    };
    for (const [i, exchange] of session.exchanges.entries()) {
      const place = `exchange ${i}`;
      if (exchange.send) {
        const answer = JSON.parse(
          page.receive(JSON.stringify({ jsonrpc: '2.0', id: i, ...(fill(exchange.send) as object) }))!,
        );
        assert.deepEqual(pushed, [], `${place}: the reply comes before anything else`);
        if (exchange.error) refused(exchange.error, answer.error, place);
        else {
          assert.equal(answer.error, undefined, `${place}: ${JSON.stringify(answer.error)}`);
          match(exchange.result, answer.result, place);
        }
      } else if (exchange.person) gateway.outside.person(exchange.person, exchange.operations);
      else if (exchange.change) gateway.outside.change(exchange.change);
      else if (exchange.wait !== undefined) gateway.outside.wait(exchange.wait);
      else assert.fail(`${place} is none of the four`);
      await soon();
      const got = pushed.splice(0),
        want = exchange.later ?? [];
      assert.equal(got.length, want.length, `${place}: ${JSON.stringify(got)}`);
      want.forEach((w, at) => {
        assert.equal(got[at]!.method, 'notifications/blocks/answer');
        assert.equal(got[at]!.params.ticket, fill(w.ticket), place);
        if (w.error) refused(w.error, got[at]!.params.error, place);
        else match(w.result, got[at]!.params.result, place);
      });
    }
  });
}

const ask = (page: Session, method: string, params: object = {}) =>
  JSON.parse(page.receive(JSON.stringify({ jsonrpc: '2.0', id: 1, method, params }))!) as {
    result?: JsonObject;
    error?: { data: JsonObject };
  };
const own: Access[] = [
  { capability: 'block', name: 'health', operations: ['steps', 'sleep'], days: 30, reason: 'r' },
  { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'r' },
];
const steps = { block: 'health', operation: 'steps', params: { from: '2026-07-10', to: '2026-07-16' } };
const open = (access: Access[], conditions: Conditions = {}) => {
  const gateway = new FakeGateway(manifestOf(access), { now: () => NOW, zone: 'UTC', conditions, answerMs: 0 });
  const page = gateway.openScreen(),
    got: { method: string; params: JsonObject }[] = [];
  page.push = (text) => void got.push(JSON.parse(text));
  return { gateway, outside: gateway.outside, page, got };
};

test('an app with private data and an own address is asked about both together, and "keep apart" leaves the newer one off', async () => {
  for (const order of [
    ['health', 'web'],
    ['web', 'health'],
  ]) {
    const { outside, page } = open(own, { web: { 'https://api.example.org/v1/a': { data: 1 } } });
    const go = (name: string) =>
      name === 'web' ? ask(page, 'web/get', { url: 'https://api.example.org/v1/a' }) : ask(page, 'blocks/call', steps);
    go(order[0]!);
    assert.equal(outside.question!.about, order[0]);
    outside.person('allow');
    assert.equal(outside.question, undefined, 'one of them alone needs no second question');
    go(order[1]!);
    outside.person('allow');
    assert.deepEqual([outside.question!.sending, outside.question!.main], [true, 'no']);
    outside.person('not_now');
    await soon();
    const list = ask(page, 'access/list').result!.access as { name: string; state: string }[];
    assert.deepEqual(
      order.map((name) => list.find((a) => a.name === name)!.state),
      ['allowed', 'off'],
    );
  }
});

test('loading the page again drops its answers and its question', async () => {
  const { outside, page, got } = open(own);
  ask(page, 'blocks/call', steps);
  assert.ok(outside.question);
  page.reload();
  assert.equal(outside.question, undefined);
  outside.change({ grants: { health: 'allowed' } });
  ask(page, 'blocks/call', steps);
  page.reload();
  await soon();
  assert.deepEqual(got, []);
});

test('no more than so many notifications are set, and no more are shown in a day', () => {
  const { outside, page } = open([]);
  const set = (i: number, at = `2026-07-16T${String(13 + (i % 8)).padStart(2, '0')}:00`) =>
    ask(page, 'notifications/set', { id: `n${i}`, text: 'Words', at, repeat: 'none' });
  for (let i = 0; i < OUTSIDE_LIMITS.MAX_SCHEDULED; i++) assert.ok(set(i).result);
  assert.equal(set(99).error!.data.reason, 'LIMIT_REACHED');
  assert.ok(set(3).result, 'the same ID replaces the one before');
  outside.wait(12 * 3600);
  assert.equal(outside.shown.length, OUTSIDE_LIMITS.MAX_SHOWN_A_DAY);
  assert.equal(outside.dropped, OUTSIDE_LIMITS.MAX_SCHEDULED - OUTSIDE_LIMITS.MAX_SHOWN_A_DAY);
});

test('the made-up sun rises by the clock of the phone, so an app can tell day from night wherever the checks run', async () => {
  for (const [zone, sunrise] of [
    ['UTC', '05:02:00+00:00'],
    ['Pacific/Auckland', '05:02:00+12:00'],
    ['America/Los_Angeles', '05:02:00-07:00'],
  ]) {
    const gateway = new FakeGateway(
      manifestOf([{ capability: 'block', name: 'weather', operations: ['forecast'], reason: 'r' }]),
      {
        now: () => Date.parse('2026-07-15T12:00:00Z'),
        zone: zone!,
        conditions: { grants: { weather: 'allowed' } },
        answerMs: 0,
      },
    );
    const page = gateway.openScreen(),
      got: string[] = [];
    page.push = (text) => void got.push(text);
    ask(page, 'blocks/call', {
      block: 'weather',
      operation: 'forecast',
      params: { latitude: 1, longitude: 1, days: 2 },
    });
    await soon();
    assert.ok(got.join().includes(sunrise!), `${zone}: ${got.join().slice(0, 300)}`);
  }
});
