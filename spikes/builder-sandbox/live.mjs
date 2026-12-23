// One small task with the real API, inside the sandbox. This costs money, at most about $0.50.
import { mkdirSync, mkdtempSync, readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { runAgent } from './agent.mjs';
import { claudeApi } from './relay.mjs';
import { closeSandbox } from './sandbox.mjs';

const key = process.env.ANTHROPIC_API_KEY;
if (!key) { console.error('Put ANTHROPIC_API_KEY in a git-ignored .env file in this folder first.'); process.exit(1); }
delete process.env.ANTHROPIC_API_KEY;

mkdirSync(join(import.meta.dirname, '.run'), { recursive: true });
const run = mkdtempSync(join(import.meta.dirname, '.run', 'live-'));
const outcome = await runAgent({
  run, upstream: claudeApi(key),
  prompt: 'Write greeting.ts in the current folder. It exports greet(name: string), which returns a friendly greeting. Then call check_app once and stop.',
});
await closeSandbox();
const files = readdirSync(join(run, 'work'));
console.log({
  result: outcome.result?.subtype, isError: outcome.result?.is_error, estimatedUsd: outcome.result?.total_cost_usd,
  checks: outcome.checks.length, files, refusedByRelay: outcome.requests.filter((r) => !r.allowed).map((r) => r.path),
  failure: outcome.failure?.message,
});
if (files.includes('greeting.ts')) console.log(readFileSync(join(run, 'work', 'greeting.ts'), 'utf8'));
process.exitCode = outcome.result?.subtype === 'success' && !outcome.result.is_error && files.includes('greeting.ts') && outcome.checks.length ? 0 : 1;
