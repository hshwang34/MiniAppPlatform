// Runs the Claude Agent SDK's program inside the sandbox.
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, realpathSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { createSdkMcpServer, query, tool } from '@anthropic-ai/claude-agent-sdk';
import { prepare } from './sandbox.mjs';
import { startScriptedRelay } from './relay.mjs';

const program = createRequire(import.meta.url)
  .resolve(`@anthropic-ai/claude-agent-sdk-${process.platform}-${process.arch}/package.json`);

export const MODEL = 'claude-opus-5-6';
/** Every request reserves the price of this many output tokens. This task needs far fewer. */
export const MAX_OUTPUT_TOKENS = 4000;

/** The agent program sends this path to the API, so it must not be in the home folder, which holds the user name. */
export const newRunFolder = () => mkdtempSync(join(realpathSync(tmpdir()), 'miniapp-trial-'));

/** Uses the scripted API in `upstream`, or the relay that `openRelay` starts for the throwaway key it is given. */
export async function runAgent({ run, prompt, upstream, openRelay, abortController, maxTurns = 12, maxBudgetUsd = 0.5, sandboxed = true, onSpawn }) {
  const work = join(run, 'work');
  const state = join(run, 'state');
  const tmp = join(run, 'tmp');
  for (const folder of [work, state, tmp]) mkdirSync(folder, { recursive: true });

  const token = randomBytes(24).toString('hex');
  const relay = await (openRelay ?? ((key) => startScriptedRelay({ token: key, upstream })))(token);
  const start = sandboxed
    ? await prepare({ read: [dirname(program)], write: [work, state, tmp], localPorts: [relay.port] })
    : ([command, ...args], options) => spawn(command, args, { ...options, stdio: 'pipe' });

  const checks = [];
  let stderr = '';
  const host = createSdkMcpServer({
    name: 'host',
    tools: [tool('check_app', 'Checks the app.', {}, async () => {
      checks.push(process.pid);
      return { content: [{ type: 'text', text: 'All checks passed.' }] };
    })],
  });
  const tools = ['Read', 'Write', 'Edit', 'Glob', 'Grep'];
  const messages = [];
  let failure;
  try {
    for await (const message of query({
      prompt,
      options: {
        cwd: work, model: MODEL, tools, maxTurns, maxBudgetUsd, abortController,
        allowedTools: [...tools, 'mcp__host__check_app'],
        permissionMode: 'dontAsk',
        mcpServers: { host }, strictMcpConfig: true, settingSources: [],
        pathToClaudeCodeExecutable: join(dirname(program), 'claude'),
        env: {
          PATH: '/usr/bin:/bin', HOME: state, TMPDIR: tmp, RUN_TMP: tmp, CLAUDE_CODE_TMPDIR: tmp, CLAUDE_CONFIG_DIR: state,
          ANTHROPIC_BASE_URL: `http://127.0.0.1:${relay.port}`, ANTHROPIC_API_KEY: token,
          ENABLE_TOOL_SEARCH: 'false', // The relay refuses tool references.
          CLAUDE_CODE_MAX_OUTPUT_TOKENS: String(MAX_OUTPUT_TOKENS),
          CLAUDE_CODE_DISABLE_AUTO_MEMORY: '1', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
        },
        spawnClaudeCodeProcess: ({ command, args, cwd, env, signal }) => {
          const child = start([command, ...args], { cwd, env, signal });
          child.stderr.on('data', (data) => { stderr += data; });
          onSpawn?.(child);
          return child;
        },
      },
    })) messages.push(message);
  } catch (error) {
    failure = error;
  } finally {
    relay.close();
  }
  return { messages, checks, stderr, failure, requests: relay.seen ?? [], result: messages.find((m) => m.type === 'result') };
}
