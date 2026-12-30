import { constants } from 'node:fs';
import { cp, lstat, mkdir, open, opendir, readFile, realpath, rename, rm, symlink, writeFile } from 'node:fs/promises';
import { dirname, join, relative } from 'node:path';
import { deflateRawSync } from 'node:zlib';
import { KIT_BLOCKS, kitModule } from './kit.ts';
import type { Manifest } from './manifest.ts';
import { run } from '../system/process.ts';
import { prepareSandbox } from '../system/sandbox.ts';
import { WIDGET, writeSource, type Problem, type Source } from './source.ts';

const builder = join(import.meta.dirname, '../..');
const toolchain = join(builder, 'toolchain');
const template = join(builder, 'template');
const nodeHome = dirname(dirname(process.execPath));
const BUILD_MS = 60_000;

/** The built web files, by path from the web folder. */
export type Web = Map<string, Buffer>;

export interface BuildOptions {
  signal?: AbortSignal;
  timeoutMs?: number;
  /** Tests only: leaves the sandbox as the single line of defence. */
  withoutImportRules?: boolean;
}

/** Type checks and builds a clean copy of `source` in `folder`, which must be empty. Both steps are sandboxed. */
export async function buildApp(
  source: Source,
  manifest: Manifest,
  folder: string,
  options: BuildOptions = {},
): Promise<{ web?: Web; problems: Problem[] }> {
  const root = await realpath(folder);
  const app = join(root, 'app'),
    out = join(root, 'web'),
    tmp = join(root, 'tmp');
  for (const path of [app, out, tmp]) await mkdir(path);
  await writeSource(source, app);
  // The kit, page and settings always come from the builder, whatever the agent left in its folder.
  await rm(join(app, 'src/kit'), { recursive: true, force: true });
  await cp(join(template, 'src/kit'), join(app, 'src/kit'), { recursive: true });
  await writeFile(join(app, 'src/kit', KIT_BLOCKS), kitModule());
  // An app from before there were widgets has no src/Widget.tsx. It gets no widget page, and nothing that imports one.
  const pages = source.has(WIDGET) ? PAGES : [PAGES[0]];
  if (!source.has(WIDGET)) await rm(join(app, 'src/kit/widget.tsx'));
  for (const name of pages) {
    const page = await readFile(join(template, name), 'utf8');
    await writeFile(
      join(app, name),
      page.replace('%APP_NAME%', () => escapeHtml(manifest.name)),
    );
  }
  await cp(join(toolchain, 'app.tsconfig.json'), join(app, 'tsconfig.json'));
  await symlink(join(toolchain, 'node_modules'), join(app, 'node_modules'));

  const sandboxed = await prepareSandbox({ read: [nodeHome, toolchain, app], write: [out, tmp] }, tmp);
  const env: Record<string, string> = {
    PATH: `${join(nodeHome, 'bin')}:/usr/bin:/bin`,
    HOME: tmp,
    TMPDIR: tmp,
    NODE_ENV: 'production',
    ...(options.withoutImportRules ? { APP_RULES: 'off' } : {}),
  };
  const step = async (group: 'types' | 'build', argv: string[]): Promise<Problem[]> => {
    const done = await run(sandboxed({ argv, cwd: app, env }), {
      timeoutMs: options.timeoutMs ?? BUILD_MS,
      signal: options.signal,
    });
    if (done.ended === 'timeout') return [{ group, message: 'This took too long and was stopped.' }];
    if (done.ended === 'stopped') return [{ group, message: 'Stopped.' }];
    if (done.code === 0) return [];
    return [{ group, message: tidy(done.output, app) || `It ended with code ${done.code}.` }];
  };
  const problems = await step('types', [
    process.execPath,
    join(toolchain, 'node_modules/typescript/bin/tsc'),
    '-p',
    app,
    '--pretty',
    'false',
  ]);
  if (problems.length) return { problems };
  problems.push(
    ...(await step('build', [process.execPath, join(toolchain, 'build.mjs'), app, out, join(tmp, 'cache')])),
  );
  if (problems.length) return { problems };
  // A process that outlived the build may write only to the old path, so the files can't change from here on.
  const built = join(root, 'built');
  await rename(out, built);
  if (!(await lstat(built)).isDirectory())
    return { problems: [{ group: 'build', message: 'The build replaced its output folder.' }] };
  return readWeb(built);
}

/** The pages a package can hold: the app, and its widget for Home. PackageReader.kt reads both for pages inside them. */
export const WIDGET_PAGE = 'widget.html';
const PAGES = ['index.html', WIDGET_PAGE] as const;

const escapeHtml = (text: string) => text.replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);

/** Errors go to the agent and so to the AI provider. Paths on this computer stay out of them. */
function tidy(output: string, app: string) {
  return output
    .replaceAll(`${app}/`, '')
    .replaceAll(app, '.')
    .replaceAll(builder, '<builder>')
    .replaceAll(nodeHome, '<node>')
    .replace(/\u001b\[[0-9;]*m/g, '')
    .trim()
    .split('\n')
    .slice(0, 40)
    .join('\n')
    .slice(0, 4000);
}

// PackageReader.kt refuses anything beyond these.
export const PACKAGE_LIMITS = {
  MAX_PACKAGE_BYTES: 10 * 1024 * 1024,
  MAX_FILE_BYTES: 5 * 1024 * 1024,
  MAX_CONTENT_BYTES: 20 * 1024 * 1024,
  MAX_FILES: 500,
};
const { MAX_PACKAGE_BYTES, MAX_FILE_BYTES, MAX_CONTENT_BYTES, MAX_FILES } = PACKAGE_LIMITS;
const WEB_PATH = /^[A-Za-z0-9_][A-Za-z0-9._-]*(\/[A-Za-z0-9_][A-Za-z0-9._-]*)*$/;
const EMBEDDED_PAGE = /<(iframe|frame|frameset|fencedframe|portal|object|embed)\b/i;

/** Sizes are checked before anything is read, because a hostile build can claim a file of any size. */
export async function readWeb(
  out: string,
  onRead: (bytes: number) => void = () => {},
): Promise<{ web?: Web; problems: Problem[] }> {
  const web: Web = new Map();
  const problems: Problem[] = [];
  const refuse = (message: string) => void problems.push({ group: 'build', message });
  let content = 0,
    packed = 0;
  let entries = 0;
  for await (const entry of await opendir(out, { recursive: true })) {
    if (++entries > MAX_FILES) {
      refuse('The build made too many files.');
      break;
    }
    if (entry.isDirectory()) continue;
    const full = join(entry.parentPath, entry.name);
    const path = relative(out, full);
    if (!entry.isFile() || !WEB_PATH.test(path) || path.length > 190) {
      refuse(`The build made ${path}, which a package can't hold.`);
      continue;
    }
    if ([...web.keys()].some((other) => other.toLowerCase() === path.toLowerCase()))
      refuse(`The build made ${path} twice with different capitals.`);
    const file = await open(full, constants.O_RDONLY | constants.O_NOFOLLOW);
    let bytes: Buffer;
    try {
      const { size } = await file.stat();
      if (size > MAX_FILE_BYTES) {
        refuse(`${path} is larger than 5 MB.`);
        continue;
      }
      content += size;
      if (content > MAX_CONTENT_BYTES) break;
      // Never more than was announced, even if something still adds to the file.
      bytes = Buffer.alloc(size);
      let at = 0;
      for (let got = 1; got && at < size; at += got) got = (await file.read(bytes, at, size - at, at)).bytesRead;
      bytes = bytes.subarray(0, at);
      onRead(at);
    } finally {
      await file.close();
    }
    packed += deflateRawSync(bytes).length;
    web.set(path, bytes);
  }
  if (web.size > MAX_FILES - 3) refuse('The build made too many files.');
  if (content > MAX_CONTENT_BYTES || packed > MAX_PACKAGE_BYTES - 200_000)
    refuse('The built app is too large. A package can hold 10 MB.');
  if (!web.has('index.html')) refuse('The build made no index.html.');
  for (const name of PAGES) {
    if (EMBEDDED_PAGE.test(web.get(name)?.toString('latin1') ?? ''))
      refuse(`${name === WIDGET_PAGE ? 'The widget' : 'The page'} contains another page, which is not allowed.`);
  }
  return problems.length ? { problems } : { web, problems };
}
