// One small task with the real API, inside the sandbox. This costs money. The builder's relay stops it at $0.50.
// Needs Node 24.16, because the relay is TypeScript.
import { mkdirSync, mkdtempSync, readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { Budget } from '../../builder/src/budget.ts';
import { claudeApi, startRelay } from '../../builder/src/relay.ts';
import { MAX_OUTPUT_TOKENS, MODEL, runAgent } from './agent.mjs';
import { closeSandbox } from './sandbox.mjs';

const key = process.env.ANTHROPIC_API_KEY;
if (!key) { console.error('Put ANTHROPIC_API_KEY in a git-ignored .env file in this folder first.'); process.exit(1); }
delete process.env.ANTHROPIC_API_KEY;

mkdirSync(join(import.meta.dirname, '.run'), { recursive: true });
const run = mkdtempSync(join(import.meta.dirname, '.run', 'live-'));
const budget = new Budget(0.5, 40);
const outcome = await runAgent({
  run, openRelay: (token) => startRelay({ token, upstream: claudeApi(key), models: [MODEL], budget, maxTokens: MAX_OUTPUT_TOKENS }),
  prompt: 'Write greeting.ts in the current folder. It exports greet(name: string), which returns a friendly greeting. Then call check_app once and stop.',
});
await closeSandbox();
const files = readdirSync(join(run, 'work'));
console.log({
  result: outcome.result?.subtype, isError: outcome.result?.is_error, estimatedUsd: outcome.result?.total_cost_usd, relayUsd: budget.spentUsd, stoppedByBudget: budget.refused,
  checks: outcome.checks.length, files,
  failure: outcome.failure?.message,
});
if (files.includes('greeting.ts')) console.log(readFileSync(join(run, 'work', 'greeting.ts'), 'utf8'));
process.exitCode = outcome.result?.subtype === 'success' && !outcome.result.is_error && files.includes('greeting.ts') && outcome.checks.length ? 0 : 1;
