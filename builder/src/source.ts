import { createHash } from 'node:crypto';
import { constants } from 'node:fs';
import { lstat, mkdir, open, readdir, realpath, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';

/** The files an agent wrote, by path from the app folder. Everything later works from this copy. */
export type Source = Map<string, Buffer>;

export interface Problem {
  group: 'rules' | 'types' | 'build' | 'start' | 'data' | 'tools' | 'scenario' | 'layout' | 'compatibility';
  message: string;
}

const MAX_FILES = 200;
const MAX_BYTES = 2 * 1024 * 1024;
const APP_FILES = ['app.json', 'scenario.json'];
const NAME = /^src(\/[A-Za-z0-9_][A-Za-z0-9._-]*)+\.(ts|tsx|css|svg|png|jpg|webp)$/;
/** Supplied by the builder, so whatever the agent left there is ignored. */
export const KIT = 'src/kit/';

/** Reads what the agent wrote. It follows no links and reads nothing outside `folder`. */
export async function collect(folder: string): Promise<{ source: Source; problems: Problem[] }> {
  const root = await realpath(folder);
  const source: Source = new Map();
  const problems: Problem[] = [];
  const refuse = (message: string) => void problems.push({ group: 'rules', message });
  let bytes = 0;

  async function visit(path: string): Promise<void> {
    const full = join(root, path);
    const info = await lstat(full).catch(() => undefined);
    if (!info || (path + '/').startsWith(KIT)) return;
    if (info.isDirectory()) {
      for (const name of (await readdir(full)).sort()) {
        if (source.size > MAX_FILES) return;
        await visit(`${path}/${name}`);
      }
      return;
    }
    if (!info.isFile()) return refuse(`${path} is a link or a special file. Only ordinary files are allowed.`);
    if (!APP_FILES.includes(path) && !NAME.test(path)) {
      return refuse(`${path} is not allowed. Use .ts, .tsx, .css, .svg, .png, .jpg or .webp files in src/ with simple names.`);
    }
    const file = await open(full, constants.O_RDONLY | constants.O_NOFOLLOW).catch(() => undefined);
    if (!file) return refuse(`${path} changed while it was being read.`);
    try {
      // The agent may still be running and could swap a folder for a link at any moment. So the open file
      // itself must be the one at the real path, and must have no second name.
      const opened = await file.stat();
      const [real, now] = await Promise.all([realpath(full).catch(() => ''), lstat(full).catch(() => undefined)]);
      if (real !== full || !now || now.dev !== opened.dev || now.ino !== opened.ino || !opened.isFile() || opened.nlink !== 1) {
        return refuse(`${path} leads outside the app folder.`);
      }
      if (bytes + opened.size > MAX_BYTES) { bytes = MAX_BYTES + 1; return; }
      const content = await file.readFile();
      bytes += content.length;
      source.set(path, content);
    } finally {
      await file.close();
    }
  }

  for (const path of [...APP_FILES, 'src']) await visit(path);
  if (source.size > MAX_FILES) refuse(`The app has more than ${MAX_FILES} files.`);
  if (bytes > MAX_BYTES) refuse('The app is larger than 2 MB.');
  for (const path of [...APP_FILES, 'src/App.tsx', 'src/tools.ts']) {
    if (!source.has(path)) refuse(`${path} is missing.`);
  }
  for (const [path, content] of source) if (path.endsWith('.css')) checkCss(path, content.toString(), refuse);
  return { source, problems };
}

/** These lines run code or read files while the app is built. The build's sandbox is the real protection. */
function checkCss(path: string, css: string, refuse: (message: string) => void) {
  // CSS tools disagree about comments inside names and quotes, which could hide a rule from these checks.
  if (css.includes('/*')) return refuse(`${path} has a comment. Comments are not allowed in .css files.`);
  if (/@[\w-]*\\/.test(css)) refuse(`${path} hides a rule name with a backslash.`);
  const banned = /@(plugin|config|source|tailwind|use|forward)\b/i.exec(css);
  if (banned) refuse(`${path} uses ${banned[0]}, which is not allowed.`);
  for (const [, quoted] of css.matchAll(/@(?:import|reference)\s*([^;]*)/gi)) {
    if (!/^(['"])\.\.?\/[A-Za-z0-9_./-]+\.css\1\s*$/.test(quoted!)) {
      refuse(`${path} may only import its own .css files, written as './name.css'.`);
    }
  }
  if (/url\(\s*['"]?\s*(?!data:image\/)[a-z][a-z0-9+.-]*:|url\(\s*['"]?\s*\/\//i.test(css)) refuse(`${path} loads something from the internet.`);
}

export async function writeSource(source: Source, folder: string) {
  for (const [path, content] of source) {
    await mkdir(dirname(join(folder, path)), { recursive: true });
    await writeFile(join(folder, path), content);
  }
}

export function hashes(files: Map<string, Uint8Array>): Record<string, string> {
  return Object.fromEntries([...files].sort(([a], [b]) => (a < b ? -1 : 1))
    .map(([path, content]) => [path, createHash('sha256').update(content).digest('hex')]));
}
