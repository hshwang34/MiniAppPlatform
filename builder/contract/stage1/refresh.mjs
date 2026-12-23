// Copies stage 1's provisional format from a git ref: node contract/stage1/refresh.mjs [ref]
// Delete this folder's copies once stage 1 is merged and the builder can read the real files.
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';

const ref = process.argv[2] ?? 'stage-1-gateway';
const git = (...args) => execFileSync('git', args, { encoding: 'utf8', cwd: import.meta.dirname });
const show = (path) => git('show', `${ref}:${path}`);
const save = (name, text) => writeFileSync(join(import.meta.dirname, name), text);

export function pageRules(kotlin) {
  const map = kotlin.slice(kotlin.indexOf('mapOf('), kotlin.indexOf('/**\n     * Removes WebRTC'));
  const policy = [...map.slice(map.indexOf('listOf('), map.indexOf(').joinToString')).matchAll(/^\s*"(.*)",$/gm)].map((m) => m[1]);
  const headers = { 'Content-Security-Policy': policy.join('; ') };
  for (const [, name, value] of map.slice(map.indexOf('.joinToString')).matchAll(/"([\w-]+)" to\s+"([^"]*)"/g)) headers[name] = value;
  const startScript = /START_SCRIPT = """([\s\S]*?)"""/.exec(kotlin)[1];
  if (policy.length < 10 || !headers['Cache-Control'] || startScript.includes('$')) throw new Error('PageGuard.kt has a new shape');
  return { headers, startScript };
}

save('manifest.schema.json', show('schema/manifest.schema.json'));
save('page-rules.json', JSON.stringify(pageRules(show('app/src/main/kotlin/dev/miniapp/platform/web/PageGuard.kt')), null, 2) + '\n');
save('source.json', JSON.stringify({ status: 'provisional', commit: git('rev-parse', '--short', ref).trim() }, null, 2) + '\n');
