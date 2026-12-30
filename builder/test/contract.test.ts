// The Android code decides. These tests fail when this folder's copies fall behind it.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { PACKAGE_LIMITS } from '../src/app/bundle.ts';
import { LIMITS, RECORDS_CHANGED, TOOL_TIMEOUT_MS } from '../src/gateway/fake.ts';
// @ts-expect-error A plain script without types.
import { current } from '../contract/refresh.mjs';
import { openBrowser } from './fixtures.ts';

const core = (name: string) =>
  readFileSync(join(import.meta.dirname, '../../core/src/main/kotlin/dev/miniapp/core', name), 'utf8');

test('the test browser uses the Android page rules', () => {
  assert.equal(
    readFileSync(join(import.meta.dirname, '../contract/page-rules.json'), 'utf8'),
    current(),
    'run: node contract/refresh.mjs',
  );
});

test('the limits are the ones in the Android code', () => {
  const code = ['Bridge.kt', 'AppSession.kt', 'Gateway.kt', 'PackageReader.kt', 'Paging.kt'].map(core).join('\n');
  const value = (name: string) => {
    const found = new RegExp(`const val ${name} = ([\\d_L* ]+)\\n`).exec(code);
    assert.ok(found, `${name} is no longer there`);
    return found[1]!
      .replaceAll(/[_L ]/g, '')
      .split('*')
      .reduce((product, n) => product * Number(n), 1);
  };
  for (const [name, mine] of Object.entries({ ...LIMITS, ...PACKAGE_LIMITS, TOOL_TIMEOUT_MILLIS: TOOL_TIMEOUT_MS }))
    assert.equal(mine, value(name), name);
});

test('the change message is the one the platform sends', () => {
  assert.ok(core('Bridge.kt').includes(`"""${RECORDS_CHANGED}"""`));
});

test('the page rules leave script no way to make a frame, in a desktop Chrome', async (t) => {
  // A frame would bring back a window with everything the start script took away. This is not Android's WebView,
  // where the same routes are tried by the hostile app of the platform's own tests.
  const { headers, startScript } = JSON.parse(current()) as { headers: Record<string, string>; startScript: string };
  const browser = await openBrowser();
  t.after(() => browser.close());
  const page = await browser.newPage();
  await page.route('http://app.test/**', (route) =>
    route.request().url().endsWith('/start.js')
      ? route.fulfill({ contentType: 'text/javascript', body: startScript })
      : route.fulfill({
          contentType: 'text/html',
          headers,
          body: '<!doctype html><html><head><script src="/start.js"></script></head><body></body></html>',
        }),
  );
  await page.goto('http://app.test/');
  const frames = await page.evaluate(() => {
    const xhtml = 'http://www.w3.org/1999/xhtml';
    const routes: Record<string, () => Node | null | undefined> = {
      createElement: () => document.createElement('iframe'),
      createElementNS: () => document.createElementNS(xhtml, 'h:iframe'),
      'other document': () => document.implementation.createHTMLDocument('').createElement('iframe'),
      createDocument: () => document.implementation.createDocument(xhtml, 'iframe').documentElement,
      'createDocument prefix': () => document.implementation.createDocument(xhtml, 'h:iframe').documentElement,
      'two colons': () => document.createElementNS(xhtml, 'a:b:iframe'),
      'two colons, frame in the middle': () => document.createElementNS(xhtml, 'h:iframe:x'),
      'capitals in the middle': () => document.createElementNS(xhtml, 'h:IFRAME:x'),
      'three colons': () => document.createElementNS(xhtml, 'a:b:iframe:c'),
      'createDocument frame in the middle': () =>
        document.implementation.createDocument(xhtml, 'h:iframe:x').documentElement,
      'createDocument two colons': () => document.implementation.createDocument(xhtml, 'a:b:iframe').documentElement,
      'createDocument object': () => document.implementation.createDocument(xhtml, 'object').documentElement,
      'new document': () => new Document().createElementNS(xhtml, 'iframe'),
      innerHTML: () => {
        document.body.innerHTML = '<iframe></iframe>';
        return null;
      },
      parser: () =>
        new DOMParser().parseFromString('<iframe xmlns="http://www.w3.org/1999/xhtml"/>', 'application/xhtml+xml')
          .documentElement,
    };
    const made: string[] = [];
    for (const [name, make] of Object.entries(routes)) {
      try {
        const node = make();
        if (node) document.body.append(node);
      } catch {
        /* Refused, which is what should happen. */
      }
      if (window.length || document.querySelector('iframe, object, embed')) made.push(name);
      document.body.replaceChildren();
    }
    return {
      made,
      rest: document.implementation.createDocument(xhtml, 'p').documentElement.localName,
      svg: document.createElementNS('http://www.w3.org/2000/svg', 'svg:rect').localName,
      none: document.implementation.createDocument(null, null).documentElement,
    };
  });
  assert.deepEqual(frames.made, []);
  assert.equal(frames.rest, 'p', 'other documents can still be made');
  assert.equal(frames.svg, 'rect', 'names with a prefix still work');
  assert.equal(frames.none, null, 'a document without a first element can still be made');
});
