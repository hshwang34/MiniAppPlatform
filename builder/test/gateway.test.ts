import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { FakeGateway, type Session } from '../src/gateway/fake.ts';
import type { DataType, JsonObject, Manifest, Tool } from '../src/manifest.ts';

interface Exchange { send: object; result?: unknown; error?: { code: number; reason?: string }; allowExtra?: string[] }
const examples = JSON.parse(readFileSync(join(import.meta.dirname, '../contract/bridge-examples.json'), 'utf8')) as {
  dataTypes: DataType[]; sessions: { name: string; as: 'screen' | 'readOnlyTool' | 'changingTool'; exchanges: Exchange[] }[];
};
const tool = (readOnlyHint: boolean): Tool => ({
  name: 't', description: 't', inputSchema: { type: 'object', properties: {}, additionalProperties: false }, annotations: { readOnlyHint },
});
const manifest: Manifest = {
  formatVersion: 1, id: 'dev.miniapp.made.moods', name: 'Moods', version: '1.0', versionCode: 1,
  access: [{ capability: 'records', reason: 'r' }], dataTypes: examples.dataTypes, tools: [tool(true)],
};

for (const session of examples.sessions) {
  test(`shared example: ${session.name}`, () => {
    const gateway = new FakeGateway(manifest);
    const page: Session = session.as === 'screen' ? gateway.openScreen() : gateway.openTool(tool(session.as === 'readOnlyTool'), {});
    const names = new Map<string, unknown>();
    const fill = (value: unknown): unknown => {
      if (typeof value === 'string' && value.startsWith('$')) return names.get(value);
      if (Array.isArray(value)) return value.map(fill);
      if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, fill(v)]));
      return value;
    };
    const match = (want: unknown, got: unknown, place: string, extra: string[] = []) => {
      if (want === '*') return assert.notEqual(got, undefined, place);
      if (typeof want === 'string' && want.startsWith('$') && !names.has(want)) return void names.set(want, got);
      if (Array.isArray(want)) {
        assert.equal((got as unknown[]).length, want.length, place);
        return want.forEach((w, i) => match(w, (got as unknown[])[i], `${place}[${i}]`));
      }
      if (want && typeof want === 'object') {
        const seen = Object.keys(got as object).filter((k) => !extra.includes(k)).sort();
        assert.deepEqual(seen, Object.keys(want).sort(), place);
        return Object.entries(want).forEach(([k, w]) => match(w, (got as JsonObject)[k], `${place}.${k}`));
      }
      assert.deepEqual(got, fill(want), place);
    };
    session.exchanges.forEach((exchange, i) => {
      const answer = JSON.parse(page.receive(JSON.stringify({ jsonrpc: '2.0', id: i, ...fill(exchange.send) as object }))!);
      assert.equal(answer.id, i);
      if (exchange.error) {
        assert.equal(answer.error?.code, exchange.error.code, JSON.stringify(exchange));
        assert.equal(answer.error.data?.reason, exchange.error.reason);
      } else match(exchange.result, answer.result, `exchange ${i}`, exchange.allowExtra);
    });
  });
}

const ask = (page: Session, method: string, params: object) => JSON.parse(page.receive(JSON.stringify({ jsonrpc: '2.0', id: 1, method, params }))!);

test('366 days are read in full, newest first, through pages', () => {
  const gateway = new FakeGateway(manifest);
  gateway.seed('mood', Array.from({ length: 366 }, (_, i) => ({ day: new Date(Date.UTC(2028, 0, 1 + i)).toISOString().slice(0, 10), mood: 'good' })));
  const page = gateway.openScreen();
  const days: string[] = [];
  let cursor: string | undefined;
  do {
    const { result } = ask(page, 'records/list', { type: 'mood', limit: 200, ...(cursor ? { cursor } : {}) });
    days.push(...result.records.map((r: { data: { day: string } }) => r.data.day));
    cursor = result.nextCursor;
  } while (cursor);
  assert.equal(new Set(days).size, 366);
  assert.equal(days[0], '2028-12-31');
  assert.equal(days.at(-1), '2028-01-01');
});

const mood = (day: number) => ({ type: 'mood', data: { day: `2026-01-${String(day).padStart(2, '0')}`, mood: 'good' } });
const answerCall = (page: Session, result: object) => {
  const call = JSON.parse(page.receive('{"jsonrpc":"2.0","method":"notifications/initialized"}')!);
  page.receive(JSON.stringify({ jsonrpc: '2.0', id: call.id, result }));
};

test('a tool saves nothing until confirmed, and nothing at all if it fails or asks for too much', async () => {
  const gateway = new FakeGateway(manifest);
  const good = gateway.openTool(tool(false), {});
  ask(good, 'records/create', mood(1));
  answerCall(good, { content: [{ type: 'text', text: 'Proposed' }] });
  const outcome = await good.outcome();
  assert.equal(gateway.all().length, 0);
  assert.equal(ask(good, 'records/list', { type: 'mood' }).error.data.reason, 'SESSION_CLOSED');
  gateway.confirm(outcome.changes);
  assert.equal(gateway.all().length, 1);

  const failed = gateway.openTool(tool(false), {});
  ask(failed, 'records/create', mood(2));
  answerCall(failed, { isError: true, content: [] });
  await assert.rejects(failed.outcome(), { reason: 'TOOL_FAILED' });

  const greedy = gateway.openTool(tool(false), {});
  for (let i = 1; i <= 21; i++) ask(greedy, 'records/create', mood(i));
  answerCall(greedy, { content: [] });
  await assert.rejects(greedy.outcome(), { reason: 'LIMIT_REACHED' });

  const silent = gateway.openTool(tool(false), {});
  await assert.rejects(silent.outcome(20), { reason: 'TOOL_TIMED_OUT' });
  assert.throws(() => gateway.openTool(tool(true), { extra: 1 }), { reason: 'INVALID_INPUT' });
  assert.equal(gateway.all().length, 1);
});

test('a proposed edit is refused if the item changed in the meantime, and only a tool\'s own token answers it', async () => {
  const gateway = new FakeGateway(manifest);
  gateway.seed('mood', [mood(1).data]);
  const [item] = gateway.all();
  const page = gateway.openTool(tool(false), {});
  page.receive(JSON.stringify({ jsonrpc: '2.0', id: 'guess', result: { content: [] } }));
  ask(page, 'records/update', { id: item!.id, expectedVersion: 1, data: { ...item!.data, mood: 'bad' } });
  assert.ok(ask(page, 'records/delete', { id: item!.id, expectedVersion: 1 }).error, 'each item once');
  answerCall(page, { content: [] });
  const { changes } = await page.outcome();
  ask(gateway.openScreen(), 'records/update', { id: item!.id, expectedVersion: 1, data: { ...item!.data, day: '2026-02-02' } });
  assert.throws(() => gateway.confirm(changes), { reason: 'RECORD_CHANGED' });
});

test('size limits and unreadable messages', () => {
  const gateway = new FakeGateway(manifest);
  gateway.seed('mood', Array.from({ length: 10_000 }, () => mood(1).data));
  assert.equal(ask(gateway.openScreen(), 'records/create', mood(2)).error.data.reason, 'LIMIT_REACHED');
  assert.equal(JSON.parse(gateway.openScreen().receive('{')!).error.code, -32700);
  assert.equal(JSON.parse(gateway.openScreen().receive(' '.repeat(256 * 1024 + 1))!).error.code, -32700);
  assert.equal(gateway.openScreen().receive('{"method":"records/list"}'), undefined);
  const noAccess = new FakeGateway({ ...manifest, access: [] });
  assert.equal(ask(noAccess.openScreen(), 'records/list', { type: 'mood' }).error.data.reason, 'APP_ACCESS_MISSING');
});
