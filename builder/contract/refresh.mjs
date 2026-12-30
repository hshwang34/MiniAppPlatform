// Copies the page rules out of the Android code, so the test browser uses the same ones: node contract/refresh.mjs
// A test fails when the two differ.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const source = join(import.meta.dirname, '../../app/src/main/kotlin/dev/miniapp/platform/web/PageGuard.kt');

export function pageRules(kotlin) {
  const map = kotlin.slice(kotlin.indexOf('mapOf('), kotlin.indexOf('/**\n     * Removes WebRTC'));
  const policy = [...map.slice(map.indexOf('listOf('), map.indexOf(').joinToString')).matchAll(/^\s*"(.*)",$/gm)].map(
    (m) => m[1],
  );
  const headers = { 'Content-Security-Policy': policy.join('; ') };
  for (const [, name, value] of map.slice(map.indexOf('.joinToString')).matchAll(/"([\w-]+)" to\s+"([^"]*)"/g))
    headers[name] = value;
  const startScript = /START_SCRIPT = """([\s\S]*?)"""/.exec(kotlin)[1];
  if (policy.length < 10 || !headers['Cache-Control'] || startScript.includes('$'))
    throw new Error('PageGuard.kt has a new shape');
  return { headers, startScript };
}

export const current = () => JSON.stringify(pageRules(readFileSync(source, 'utf8')), null, 2) + '\n';

if (import.meta.main) writeFileSync(join(import.meta.dirname, 'page-rules.json'), current());
