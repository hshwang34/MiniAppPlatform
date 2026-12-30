import { createHash } from 'node:crypto';
import { constants } from 'node:fs';
import { lstat, mkdir, mkdtemp, open, readdir, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { run } from '../system/process.ts';
import { unsafeCode } from '../safety/rules.ts';
import { prepareSandbox } from '../system/sandbox.ts';

/** The files an agent wrote, by path from the app folder. Everything later works from this copy. */
export type Source = Map<string, Buffer>;

export interface Problem {
  group:
    | 'rules'
    | 'types'
    | 'build'
    | 'start'
    | 'data'
    | 'tools'
    | 'scenario'
    | 'access'
    | 'layout'
    | 'widget'
    | 'compatibility'
    | 'listing';
  message: string;
}

const MAX_FILES = 200;
const MAX_BYTES = 2 * 1024 * 1024;
const APP_FILES = ['app.json', 'scenario.json'];
/** Read when it is there. The check of the listing says so when it is missing, so that a working app is not lost to it. */
export const LISTING_FILE = 'listing.json';
const NAME = /^src(\/[A-Za-z0-9_][A-Za-z0-9._-]*)+\.(ts|tsx|css|svg|png|jpg|webp)$/;
/** Supplied by the builder, so whatever the agent left there is ignored. */
export const KIT = 'src/kit/';
/** What an app shows on Home. An app has a widget exactly when it has this file. */
export const WIDGET = 'src/Widget.tsx';

export const isAppFile = (path: string) => APP_FILES.includes(path) || path === LISTING_FILE || NAME.test(path);

/**
 * Reads a folder that a running agent may still change. The agent could swap a folder for a link between any
 * two steps, so a sandboxed copy is made first by a program that can read nothing else.
 */
export async function collectLive(
  folder: string,
  signal?: AbortSignal,
  needsWidget = true,
): Promise<{ source: Source; problems: Problem[] }> {
  const safe = await mkdtemp(join(await realpath(tmpdir()), 'miniapp-copy-'));
  try {
    const copy = join(safe, 'copy'),
      tmp = join(safe, 'tmp');
    await mkdir(copy);
    await mkdir(tmp);
    const sandboxed = await prepareSandbox({ read: [folder], write: [copy, tmp] }, tmp);
    const done = await run(
      sandboxed({ argv: ['/bin/cp', '-RP', `${folder}/.`, copy], cwd: copy, env: { PATH: '/usr/bin:/bin' } }),
      { timeoutMs: 20_000, signal },
    );
    if (done.code !== 0)
      return {
        source: new Map(),
        problems: [
          {
            group: 'rules',
            message: 'The app folder could not be read. Wait until every file is written, then check again.',
          },
        ],
      };
    return await collect(copy, false, needsWidget);
  } finally {
    await rm(safe, { recursive: true, force: true });
  }
}

/** Reads an app folder that nothing is changing. It follows no links and reads nothing outside `folder`. */
export async function collect(
  folder: string,
  stored = false,
  needsWidget = !stored,
): Promise<{ source: Source; problems: Problem[] }> {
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
    if (!isAppFile(path)) {
      return refuse(
        `${path} is not allowed. Use .ts, .tsx, .css, .svg, .png, .jpg or .webp files in src/ with simple names.`,
      );
    }
    // A folder on the way could be a link, which NOFOLLOW does not cover.
    if ((await realpath(full)) !== full) return refuse(`${path} leads outside the app folder.`);
    const file = await open(full, constants.O_RDONLY | constants.O_NOFOLLOW);
    try {
      const { size } = await file.stat();
      if (bytes + size > MAX_BYTES) {
        bytes = MAX_BYTES + 1;
        return;
      }
      const content = await file.readFile();
      bytes += content.length;
      source.set(path, content);
    } finally {
      await file.close();
    }
  }

  for (const path of [...APP_FILES, LISTING_FILE, 'src']) await visit(path);
  if (source.size > MAX_FILES) refuse(`The app has more than ${MAX_FILES} files.`);
  if (bytes > MAX_BYTES) refuse('The app is larger than 2 MB.');
  for (const path of [...APP_FILES, 'src/App.tsx', 'src/tools.ts']) {
    if (!source.has(path)) refuse(`${path} is missing.`);
  }
  // Every app that is written now has a widget. A version without one stays readable: from before there were widgets,
  // or one whose widget never passed.
  if (needsWidget && !source.has(WIDGET))
    refuse(
      `${WIDGET} is missing. Every app has a widget for Home: export \`load\` and \`Widget\` from it, as "The widget" in your instructions says.`,
    );
  // The rules for how code is written hold for what an agent has just written. A version that passed the checks of
  // its day is read as it is, or a new rule would make every older app unreadable for good.
  for (const [path, content] of stored ? [] : source) {
    if (path.endsWith('.css')) checkCss(path, content.toString(), refuse);
    // A rule can also be written into the page from code, where the phone ignores it just the same.
    else if (/\.tsx?$/.test(path) && !path.startsWith(KIT)) {
      insideField(path, content.toString(), refuse);
      // The rules for style files are checked in style files. Rules that code adds to the page would pass unseen.
      if (/\b(?:CSSStyleSheet|adoptedStyleSheets|insertRule|replaceSync)\b/.test(content.toString()))
        refuse(
          `${path} makes a style sheet in code. Write the rules in a .css file and import it, and change the look with class names or the style of one element.`,
        );
    }
  }
  if (!stored) for (const problem of unsafeCode(source)) refuse(problem);
  return { source, problems };
}

/**
 * The parts inside a browser's own date or time field. Android's WebView builds these fields from other parts
 * than a desktop browser, so a rule for them holds here and not on the phone.
 */
export function fieldInside(css: string): string | null {
  return /::?-webkit-(datetime-edit|date-and-time-value|calendar-picker-indicator)[\w-]*/i.exec(css)?.[0] ?? null;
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
  insideField(path, css, refuse);
  // An address can be spelled with escapes, and it can stand in a plain string, as in image-set().
  const plain = css.replace(/\\(?:([0-9a-f]{1,6})\s?|([^\n]))/gi, (_, hex: string | undefined, char: string) =>
    hex ? String.fromCodePoint(Math.min(parseInt(hex, 16), 0x10ffff)) : char,
  );
  if (
    /url\(\s*['"]?\s*(?!data:image\/)[a-z][a-z0-9+.-]*:|url\(\s*['"]?\s*\/\/|['"]\s*(?:[a-z][a-z0-9+.-]*:)?\/\/\w/i.test(
      plain,
    )
  )
    refuse(`${path} loads something from the internet.`);
}

function insideField(path: string, text: string, refuse: (message: string) => void) {
  const inside = fieldInside(text);
  if (!inside) return;
  refuse(
    `${path} styles ${inside}, a part inside the browser's own date field. The phone builds that field from other parts, so there the rule does nothing and the field's own text shows. ` +
      'Leave the inside of a date or time field alone. To show a day in your own words, use DayField from src/kit/ui.tsx and give it the words as `shown`.',
  );
}

export async function writeSource(source: Source, folder: string) {
  for (const [path, content] of source) {
    await mkdir(dirname(join(folder, path)), { recursive: true });
    await writeFile(join(folder, path), content);
  }
}

export function hashes(files: Map<string, Uint8Array>): Record<string, string> {
  return Object.fromEntries(
    [...files]
      .sort(([a], [b]) => (a < b ? -1 : 1))
      .map(([path, content]) => [path, createHash('sha256').update(content).digest('hex')]),
  );
}
