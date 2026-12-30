import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { existsSync } from 'node:fs';
import { mkdir, symlink, truncate, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { after, test, type TestContext } from 'node:test';
import { buildApp, readWeb, type BuildOptions } from '../src/app/bundle.ts';
import { describeApp } from '../src/app/manifest.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect, collectLive } from '../src/app/source.ts';
import { tempFolder, template, withFiles } from './helpers.ts';

after(() => closeSandbox());
const SECRET = 'STAND-IN-SECRET-51c2';
const { manifest } = describeApp((await template()).get('app.json')!.toString(), {
  id: 'dev.miniapp.made.test',
  versionCode: 1,
});

async function build(t: TestContext, files: Record<string, string>, options: BuildOptions = {}, name = 'Test') {
  const { web, problems } = await buildApp(
    withFiles(await template(), files),
    { ...manifest!, name },
    await tempFolder(t),
    options,
  );
  const text = [...(web ?? new Map<string, Buffer>()).values()].map(String).join('\n');
  return { web, text, problems: problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}
const app = (body: string, imports = '') => `${imports}\nexport function App() { ${body} }\n`;

test('an app using every library builds, with its name escaped and licenses kept', async (t) => {
  const { web, text, problems } = await build(
    t,
    {
      'src/App.tsx': app(
        'return <Page title={format(new Date(0), "yyyy")}><Heart aria-hidden /><p className="grid-cols-7">Hi</p></Page>;',
        "import { format } from 'date-fns';\nimport { Heart } from 'lucide-react';\nimport { Page } from './kit/ui';",
      ),
    },
    {},
    '</title><script>&',
  );
  assert.equal(problems, '');
  assert.match(web!.get('index.html')!.toString(), /<title>&#60;\/title&#62;&#60;script&#62;&#38;<\/title>/);
  assert.match(web!.get('licenses.md')!.toString(), /lucide/i);
  assert.match(web!.get('licenses.md')!.toString(), /Instrument Sans[\s\S]*SIL OPEN FONT LICENSE/i);
  assert.match(text, /\.grid-cols-7/);
  assert.ok(!text.includes(homedir()), 'no path on this computer ends up in the app');
});

test('type errors and unknown packages are explained without paths on this computer', async (t) => {
  const type = await build(t, { 'src/App.tsx': app('const n: number = "x"; return n;') });
  assert.match(type.problems, /^\[types\] src\/App\.tsx\(2,.*string.*number/);
  const lib = await build(t, { 'src/App.tsx': app('return null;', "// @ts-expect-error\nimport 'playwright';") });
  assert.match(lib.problems, /"playwright" can't be imported/);
  for (const text of [type.problems, lib.problems])
    assert.ok(!text.includes(homedir()) && !text.includes('/private/var'), text);
});

test('imports that reach outside the app are refused, and the sandbox holds without that rule', async (t) => {
  const secret = join(await tempFolder(t), 'dev-signing.key');
  await writeFile(secret, SECRET);
  const reaches = [`${secret}?raw`, `../../../../../../../../../..${secret}?raw`, './tools.ts?raw', '/etc/hosts?raw'];
  for (const target of reaches) {
    const source = {
      'src/App.tsx': app('return <p>{String(text)}</p>;', `// @ts-ignore\nimport text from ${JSON.stringify(target)};`),
    };
    assert.match((await build(t, source)).problems, /^\[build\][\s\S]*can't be imported/, target);
    if (target.startsWith('./')) continue;
    const open = await build(t, source, { withoutImportRules: true });
    assert.match(open.problems, /^\[build\]/, target);
    assert.ok(!open.text.includes(SECRET) && !open.problems.includes(SECRET));
  }
  const glob = {
    'src/App.tsx': app(
      'return <p>{JSON.stringify(import.meta.glob("../../**/*.key", { eager: true, query: "?raw" }))}</p>;',
    ),
  };
  assert.match((await build(t, glob)).problems, /import\.meta can't be used/);
  assert.ok(!(await build(t, glob, { withoutImportRules: true })).text.includes(SECRET));
});

test('a style file that runs code is refused, and the sandbox holds without that rule', async (t) => {
  const outside = await tempFolder(t);
  await writeFile(join(outside, 'secret'), SECRET);
  const files = {
    'src/App.tsx': app('return null;', "import './app.css';"),
    'src/app.css': "@import 'tailwindcss';\n@plugin './evil.ts';\n",
    'src/evil.ts': `// @ts-nocheck\nimport { readFileSync, writeFileSync } from 'node:fs';\nlet got = 'nothing';\ntry { got = readFileSync(${JSON.stringify(join(outside, 'secret'))}, 'utf8'); } catch (e) { got = e.code; }\ntry { writeFileSync(${JSON.stringify(join(outside, 'written'))}, got); } catch (e) { got += ' ' + e.code; }\nthrow new Error('PLUGIN RAN ' + got);\n`,
  };
  const folder = await tempFolder(t);
  for (const [path, content] of withFiles(await template(), files)) {
    await mkdir(join(folder, path, '..'), { recursive: true });
    await writeFile(join(folder, path), content);
  }
  assert.match((await collect(folder)).problems.map((p) => p.message).join(), /@plugin, which is not allowed/);
  const { problems } = await build(t, files);
  assert.match(problems, /PLUGIN RAN (EPERM EPERM|ENOENT ENOENT)/, 'the plugin really ran and was held');
  assert.ok(!existsSync(join(outside, 'written')));
});

test('huge build output is refused without being read', async (t) => {
  const out = await tempFolder(t);
  await writeFile(join(out, 'index.html'), '<p>');
  // They take no room on the disk, but reading one would fill the memory.
  await writeFile(join(out, 'huge.js'), '');
  await truncate(join(out, 'huge.js'), 2 ** 40);
  assert.match((await readWeb(out)).problems.map((p) => p.message).join(), /huge\.js is larger than 5 MB/);

  const many = await tempFolder(t);
  for (let i = 0; i < 40; i++) {
    await writeFile(join(many, `${i}.js`), '');
    await truncate(join(many, `${i}.js`), 4 * 1024 * 1024);
  }
  let read = 0;
  assert.match(
    (
      await readWeb(many, (bytes) => {
        read += bytes;
      })
    ).problems
      .map((p) => p.message)
      .join(),
    /too large/,
  );
  assert.ok(read <= 20 * 1024 * 1024, String(read));

  const small = await tempFolder(t);
  for (let i = 0; i < 600; i++) await writeFile(join(small, `${i}.js`), '');
  assert.match((await readWeb(small)).problems.map((p) => p.message).join(), /too many files/);
});

test('a build that swaps its output for a link to private files gives nothing', async (t) => {
  const outside = await tempFolder(t);
  await writeFile(join(outside, 'index.html'), SECRET);
  const { problems, text } = await build(t, {
    'src/App.tsx': app('return null;', "import './app.css';"),
    'src/app.css': "@import 'tailwindcss';\n@plugin './swap.ts';\n",
    'src/swap.ts': `// @ts-nocheck
import { rmSync, symlinkSync } from 'node:fs';
const out = process.argv[3];
process.on('exit', () => { rmSync(out, { recursive: true }); symlinkSync(${JSON.stringify(outside)}, out); });
export default () => {};
`,
  });
  // On Linux the sandbox doesn't even let go of the folder.
  assert.match(problems, process.platform === 'linux' ? /resource busy/ : /replaced its output folder/);
  assert.ok(!text.includes(SECRET));
});

test('files, names, styles and links outside the rules are refused', async (t) => {
  const cases: [string, string, RegExp][] = [
    ['src/run.sh', 'x', /not allowed/],
    ['src/.hidden.ts', '', /not allowed/],
    ['src/a b.ts', '', /not allowed/],
    ['src/evil.mjs', '', /not allowed/],
    ['src/page.html', '<iframe>', /not allowed/],
    ['src/a.css', '@import "https://other.example/a.css";', /only import its own/],
    ['src/a.css', '@import url(//other.example/a.css);', /only import its own/],
    ['src/a.css', '@c\\6fnfig "./x.ts";', /backslash/],
    ['src/a.css', '@plu/**/gin "./x.ts";', /comment/],
    ['src/a.css', 'p::after { content: "/*" } @plugin "./x.ts"; q::after { content: "*/" }', /comment/],
    ['src/a.css', '@source "../../x";', /@source/],
    [
      'src/a.css',
      '.day input::-webkit-datetime-edit { opacity: 0 }',
      /styles ::-webkit-datetime-edit, a part inside.*use DayField/,
    ],
    ['src/a.css', 'input::-webkit-date-and-time-value{text-align:left}', /-webkit-date-and-time-value/],
    ['src/a.css', 'input::-WEBKIT-calendar-picker-indicator { opacity: 0 }', /calendar-picker-indicator/],
    ['src/a.css', 'input::-webkit-datetime-edit-fields-wrapper { color: red }', /datetime-edit-fields-wrapper/],
    ['src/a.css', 'p { background: url(https://other.example/a.png) }', /internet/],
    ['src/a.css', 'p { background: url("\\68ttps://other.example/a.png") }', /internet/],
    ['src/a.css', 'p { background: url(\\2f/other.example/a.png) }', /internet/],
    ['src/a.css', 'p { background: image-set("https://other.example/a.png" 1x) }', /internet/],
    ['src/a.css', 'p { background: image-set("//other.example/a.png" 1x) }', /internet/],
    [
      'src/look.ts',
      "export const css = 'input::-webkit-datetime-edit { opacity: 0 }';",
      /src\/look\.ts styles ::-webkit-datetime-edit/,
    ],
    [
      'src/look.ts',
      "const sheet = new CSSStyleSheet(); sheet.replaceSync('p { color: red }'); document.adoptedStyleSheets = [sheet];",
      /src\/look\.ts makes a style sheet in code/,
    ],
    [
      'src/look.tsx',
      "document.styleSheets[0]!.insertRule('p { color: red }');",
      /src\/look\.tsx makes a style sheet in code/,
    ],
  ];
  for (const [path, content, message] of cases) {
    const folder = await tempFolder(t);
    for (const [name, bytes] of withFiles(await template(), { [path]: content })) {
      await mkdir(join(folder, name, '..'), { recursive: true });
      await writeFile(join(folder, name), bytes);
    }
    assert.match((await collect(folder)).problems.map((p) => p.message).join(), message, `${path}: ${content}`);
  }
  const fine = await tempFolder(t);
  const allowed =
    'p::before { content: "\\201C see: more" } p { background: url(data:image/svg+xml,%3Csvg/%3E), url("./a.svg"); mask: image-set(url(./a.svg) 1x) } input::-webkit-slider-thumb { width: 3rem }';
  for (const [name, bytes] of withFiles(await template(), {
    'src/a.css': allowed,
    'src/a.svg': '<svg xmlns="http://www.w3.org/2000/svg"/>',
  })) {
    await mkdir(join(fine, name, '..'), { recursive: true });
    await writeFile(join(fine, name), bytes);
  }
  assert.deepEqual(
    (await collect(fine)).problems,
    [],
    "quotes, pictures inside the file and the app's own pictures stay allowed",
  );

  const folder = await tempFolder(t);
  await symlink(homedir(), join(folder, 'src'));
  const { source, problems } = await collect(folder);
  assert.equal(source.size, 0);
  assert.match(problems[0]!.message + problems[1]!.message, /link/);
});

test('swapping a folder for a link while files are read never leaks a file', async (t) => {
  const outside = await tempFolder(t),
    folder = await tempFolder(t);
  await writeFile(join(outside, 'App.tsx'), SECRET);
  await mkdir(join(folder, 'src'));
  await writeFile(join(folder, 'src/App.tsx'), 'mine');
  await symlink(outside, join(folder, 'link'));
  // A second process, so that swaps land between any two steps of the reader.
  const swapper = spawn(
    process.execPath,
    [
      '-e',
      `
    const { renameSync } = require('node:fs');
    const until = Date.now() + 20000;
    while (Date.now() < until) {
      renameSync('src', 'aside'); renameSync('link', 'src'); renameSync('src', 'link'); renameSync('aside', 'src');
      if (Math.random() < 0.2) Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 3);
    }`,
    ],
    { cwd: folder },
  );
  const ended = once(swapper, 'exit');
  let read = 0,
    leaked = 0;
  for (const begun = Date.now(); Date.now() < begun + 1500 || (!read && Date.now() < begun + 8_000); ) {
    const text = (await collectLive(folder))?.source.get('src/App.tsx')?.toString();
    if (text) read++;
    if (text === SECRET) leaked++;
  }
  swapper.kill('SIGKILL');
  await ended;
  assert.equal(leaked, 0);
  assert.ok(read > 0, 'the ordinary file was read in between');
});

test('an app with a widget gets a page for it, and one without builds as before', async (t) => {
  const withWidget = await build(t, {});
  assert.equal(withWidget.problems, '');
  const page = withWidget.web!.get('widget.html')!.toString();
  assert.match(page, /<html lang="en" class="widget-page">[\s\S]*<title>Test<\/title>[\s\S]*<div id="root"><\/div>/);
  assert.doesNotMatch(page, /<style|style=/, 'the page rules allow no style written into a page');
  assert.match(withWidget.text, /widget\/drawn/);
  assert.match(withWidget.text, /\.widget-hero/);

  const old = new Map([...(await template())].filter(([path]) => path !== 'src/Widget.tsx'));
  const without = await buildApp(old, { ...manifest!, name: 'Test' }, await tempFolder(t));
  assert.deepEqual(without.problems, []);
  assert.ok(without.web!.has('index.html') && !without.web!.has('widget.html'));
  assert.ok(![...without.web!.values()].some((bytes) => bytes.toString().includes('widget/drawn')));

  // A page inside the widget's page is refused as one inside the app's page is.
  const out = join(await tempFolder(t), 'web');
  await mkdir(out);
  await writeFile(join(out, 'index.html'), '<p>Hi</p>');
  await writeFile(join(out, 'widget.html'), '<p><iframe></iframe></p>');
  assert.match((await readWeb(out)).problems.map((p) => p.message).join(), /The widget contains another page/);
});

test('the agent cannot replace the kit', async (t) => {
  const { problems, text } = await build(t, { 'src/kit/main.tsx': 'document.title = "taken over";' });
  assert.equal(problems, '');
  assert.ok(!text.includes('taken over'));
});

test('the builder keeps its environment out of the build', async (t) => {
  process.env.TEST_AI_KEY = SECRET;
  t.after(() => delete process.env.TEST_AI_KEY);
  const { problems } = await build(t, {
    'src/App.tsx': app('return null;', "import './app.css';"),
    'src/app.css': "@import 'tailwindcss';\n@plugin './env.ts';\n",
    'src/env.ts': '// @ts-nocheck\nthrow new Error("ENV " + JSON.stringify(process.env));\n',
  });
  assert.match(problems, /ENV /);
  assert.ok(!problems.includes(SECRET));
});
