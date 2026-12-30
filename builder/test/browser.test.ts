import assert from 'node:assert/strict';
import { test } from 'node:test';
import { chromium, type BrowserServer } from 'playwright';
import { AppBrowser } from '../src/browser/browser.ts';

test('a Chrome that starts but can not be reached is ended before the next try', async (t) => {
  const started: BrowserServer[] = [],
    launch = chromium.launchServer.bind(chromium);
  t.mock.method(chromium, 'launchServer', async (...options: Parameters<typeof launch>) => {
    assert.ok(
      started.every((server) => server.process().signalCode ?? server.process().exitCode !== null),
      'the one before has ended',
    );
    const server = await launch(...options);
    started.push(server);
    return server;
  });
  t.mock.method(chromium, 'connect', async () => {
    throw new Error('No connection.');
  });
  t.after(() => Promise.all(started.map((server) => server.kill())));
  await assert.rejects(AppBrowser.launch(), /No connection/);
  assert.equal(started.length, 3);
  assert.ok(started.every((server) => server.process().signalCode ?? server.process().exitCode !== null));
});
