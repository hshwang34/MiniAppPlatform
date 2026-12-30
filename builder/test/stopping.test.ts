// Work that is stopped has to end, and to leave nothing running beside whatever comes next.
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { describeApp } from '../src/app/manifest.ts';
import { buildApp } from '../src/app/bundle.ts';
import { collect } from '../src/app/source.ts';
import { BRIEFS } from '../src/benchmark/briefs.ts';
import { Grader } from '../src/benchmark/grade.ts';
import { AppBrowser, pause } from '../src/browser/browser.ts';
import { AppChecker } from '../src/check/checker.ts';
import { FakeGateway } from '../src/gateway/fake.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { tempFolder, withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: books } = await collect(join(import.meta.dirname, 'apps/books'));
const identity = { id: 'dev.miniapp.made.books', versionCode: 1 };

/** Stops while the browser starts, and counts the pages that are opened all the same. */
function stopAtLaunch(t: TestContext): { signal: AbortSignal; opened: () => number } {
  const stop = new AbortController(),
    launch = AppBrowser.launch.bind(AppBrowser);
  let opened = 0;
  t.mock.method(AppBrowser, 'launch', async () => {
    const browser = await launch(),
      open = browser.open.bind(browser);
    browser.open = (...about) => {
      opened++;
      return open(...about);
    };
    stop.abort();
    return browser;
  });
  return { signal: stop.signal, opened: () => opened };
}

test('a stop while the browser starts is heard by a check', async (t) => {
  const { signal, opened } = stopAtLaunch(t);
  const { problems } = await new AppChecker({ identity }).check(books, signal);
  assert.deepEqual(
    problems.map((p) => p.message),
    ['Stopped.'],
  );
  assert.equal(opened(), 0);
});

test('a stop while the browser starts is heard when the tests are tried on an empty app', async (t) => {
  const { signal, opened } = stopAtLaunch(t);
  await assert.rejects(new AppChecker({ identity }).tests(books, signal), { name: 'AbortError' });
  assert.equal(opened(), 0);
});

test('a stop ends a tool call that would never answer', async (t) => {
  const stop = new AbortController(),
    openTool = FakeGateway.prototype.openTool;
  let stopped = 0;
  t.mock.method(FakeGateway.prototype, 'openTool', function (this: FakeGateway, ...about: Parameters<typeof openTool>) {
    if (!stopped) {
      stopped = Date.now() + 2500;
      setTimeout(() => {
        stopped = Date.now();
        stop.abort();
      }, 2500);
    }
    return openTool.apply(this, about);
  });
  const hangs = books
    .get('src/tools.ts')!
    .toString()
    .replace(
      '    const books = await allBooks();',
      '    await new Promise(() => {});\n    const books = await allBooks();',
    );
  const { problems } = await new AppChecker({ identity, groups: ['tools'] }).check(
    withFiles(books, { 'src/tools.ts': hangs }),
    stop.signal,
  );
  assert.deepEqual(
    problems.map((p) => p.message),
    ['Stopped.'],
  );
  assert.ok(Date.now() - stopped < 5000, `it went on for ${Date.now() - stopped} ms`);
});

test('a check of the benchmark whose time is up opens nothing more and leaves no page open', async (t) => {
  const { manifest } = describeApp(books.get('app.json')!.toString(), identity);
  const { web } = await buildApp(books, manifest!, await tempFolder(t));
  const browser = await AppBrowser.launch();
  t.after(() => browser.close());
  const open = new Set<unknown>();
  let late = 0,
    wentOn = false;
  const really = browser.open.bind(browser);
  browser.open = async (...about) => {
    const page = await really(...about),
      close = page.close.bind(page);
    open.add(page);
    page.close = async () => {
      await close();
      open.delete(page);
    };
    return page;
  };
  const brief = {
    ...BRIEFS[0]!,
    own: [
      {
        id: 'slow',
        says: 'It takes too long',
        run: async (g: Grader) => {
          await g.open(g.gateway(), () => pause(4000)).catch(() => {});
          await g
            .open(g.gateway(), async () => {
              late++;
            })
            .catch(() => {});
          wentOn = true;
        },
      },
    ],
  };
  const grades = await new Grader(browser, brief, web!, manifest!).run({ only: ['slow'], again: false, checkMs: 2500 });
  assert.match(grades.find((g) => g.id === 'slow')!.why!, /took too long and was stopped/);
  assert.equal(open.size, 0, 'pages that are still open');
  while (!wentOn) await pause(100);
  assert.equal(late, 0, 'pages that were opened after its time');
});
