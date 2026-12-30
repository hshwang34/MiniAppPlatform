// Checks that files and functions stay short enough to read: node tools/sizes.mjs
// What was too long already is in sizes.json, with its size and why. It may shrink but not grow, and the list never needs
// a new line for new code: split it instead.
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

export const LIMITS = { files: 500, functions: 80 };

const root = resolve(import.meta.dirname, '..');
const LIST = 'tools/sizes.json';

const depth = (line) => line.length - line.trimStart().length;

/** Lines that say something to the computer. A comment makes no function harder to read, and an empty line neither. */
export const codeLines = (lines) => lines.filter((line) => line.trim() && !/^\s*(\/\/|\/\*|\*)/.test(line)).length;

/**
 * The functions of a Kotlin file and how long they are. It needs no parser, because ktlint keeps the indentation right: a
 * function ends before the next line that is not deeper than its first one, except for the brackets that close it.
 */
export function kotlinFunctions(text) {
  const lines = text.split('\n');
  // The lines of a text in """ have any indentation.
  let open = false;
  const inText = lines.map((line) => {
    const began = open;
    if (line.split('"""').length % 2 === 0) open = !open;
    return began;
  });
  return lines.flatMap((line, start) => {
    const name =
      !inText[start] && /^\s*(?:@\S+ |[a-z]+ )*fun (?:<.*?> )?(?:[\w.<>?, *]+\.)?(\w+|`[^`]+`)\(/.exec(line)?.[1];
    if (!name) return [];
    const goesOn = (i) =>
      inText[i] ||
      !lines[i].trim() ||
      depth(lines[i]) > depth(line) ||
      (depth(lines[i]) === depth(line) && /^\s*[)}\]]/.test(lines[i]));
    let end = start + 1;
    while (end < lines.length && goesOn(end)) end++;
    return [{ name: name.replaceAll('`', ''), lines: codeLines(lines.slice(start, end)) }];
  });
}

/** What to call a function of TypeScript that begins on this line: its name, or that of the test or call it is given to. */
export const nameOf = (line) =>
  /\b(?:test|describe)\((['"`])(.*?)\1/.exec(line)?.[2] ??
  /(?:\bfunction\*? |\b(?:const|let) )(\w+)/.exec(line)?.[1] ??
  /^\s*(?:(?:async|static|private|override|get|set|return|await) )*\*?([\w.]+)/.exec(line)?.[1] ??
  line.trim();

/** Compares what was found with the list. Both are { 'path' or 'path: function': lines }. */
export function judge(found, listed, limit) {
  const problems = [];
  for (const [name, lines] of Object.entries(found)) {
    const allowed = listed[name]?.[0];
    if (lines <= (allowed ?? limit)) continue;
    problems.push(
      `${name} has ${lines} lines. ${allowed ? `It had ${allowed}, and may only shrink.` : `The limit is ${limit}.`}`,
    );
  }
  for (const name of Object.keys(listed)) {
    if ((found[name] ?? 0) <= limit) problems.push(`${name} is not over ${limit} lines any more. Take it off ${LIST}.`);
  }
  return problems;
}

/** The functions of TypeScript and JavaScript that Biome calls long. It counts a little less than we do, and begins at 50. */
function longFunctions() {
  const { stdout, error } = spawnSync(
    join(root, 'tools/node_modules/.bin/biome'),
    ['lint', '--only=complexity/noExcessiveLinesPerFunction', '--max-diagnostics=none', '--reporter=github'],
    { cwd: root, encoding: 'utf8', maxBuffer: 2 ** 26 },
  );
  if (error) throw error;
  return [...stdout.matchAll(/noExcessiveLinesPerFunction,file=([^,]+),line=(\d+),endLine=(\d+)/g)];
}

function measure() {
  const git = spawnSync('git', ['ls-files', '--cached', '--others', '--exclude-standard'], {
    cwd: root,
    encoding: 'utf8',
  });
  const paths = git.stdout.split('\n').filter((path) => /\.(kts?|ts|js|mjs|py)$/.test(path));
  const ours = paths.filter((path) => /\.(kts?|py)$/.test(path) || /^(builder\/(src|test\/[^/]+$)|tools\/)/.test(path));
  const files = {},
    functions = {};
  const add = (name, lines) => {
    functions[name] = Math.max(lines, functions[name] ?? 0);
  };
  for (const path of ours) {
    const text = readFileSync(join(root, path), 'utf8');
    files[path] = text.split('\n').length - 1;
    if (/\.kts?$/.test(path)) for (const { name, lines } of kotlinFunctions(text)) add(`${path}: ${name}`, lines);
  }
  for (const [, file, from, to] of longFunctions()) {
    const path = resolve(root, file).slice(root.length + 1),
      lines = readFileSync(join(root, path), 'utf8').split('\n');
    add(`${path}: ${nameOf(lines[from - 1])}`, codeLines(lines.slice(from - 1, to)));
  }
  return { files, functions };
}

if (import.meta.main) {
  const listed = JSON.parse(readFileSync(join(root, LIST), 'utf8')),
    found = measure();
  const problems = Object.entries(LIMITS).flatMap(([kind, limit]) => judge(found[kind], listed[kind], limit));
  for (const problem of problems) console.error(problem);
  console.log(`${Object.keys(found.files).length} files looked at, ${problems.length} problems with their size.`);
  if (problems.length) process.exitCode = 1;
}
