# Sandbox trial for the coding agent

Task 1 of the [stage 2 plan](../../docs/product/plans/003-coding-agent.md). It asks one question: can the Claude Agent SDK's program and a Vite build do their work on a Mac while locked to one folder? This is a trial, not product code.

**Result, 2026-12-22:** yes, on one Mac (macOS 26.5, Apple silicon, Node 24.16). All 9 tests pass. The agent was driven by a scripted stand-in for the Claude API, so **no real model has run yet**.

## Run it

Needs macOS, with Node 24.16 or later as the active version.

```bash
npm ci --ignore-scripts
npm test
```

The tests are free. They make a temporary keychain and stand-in secrets in `.run/`, then delete them. Two attacks contact the internet: a connection to 1.1.1.1 and a lookup of example.com.

`npm run live` does one small task with the real model and costs money. It uses the builder's own [relay](../../builder/src/agent/relay.ts), which refuses any request that could take the total past $0.50. The relay in this folder only plays back a script and can't reach the real API. The command reads `ANTHROPIC_API_KEY` from a git-ignored `.env` file here. **It has not been run.**

## What was tested

Each attack marked "yes" also ran without the sandbox and succeeded there, so a block means something.

| Attempt | Worked without the sandbox | Agent sandbox | Build sandbox |
|---|---|---|---|
| Read a stand-in signing key directly, with `cat`, through a link, or by moving it | yes | blocked | blocked |
| List the home folder, `/Applications`, `/Library` or `/opt`, or read `/etc/hosts` | yes | blocked | blocked |
| Write outside the run folder or in the shared `/tmp/claude` | yes | blocked | blocked |
| Reach the internet, look up a name, or use another local port | yes | blocked | blocked |
| Read a password from an unlocked keychain in the home folder | yes | blocked | blocked |
| Read the builder's environment, or signal it | yes | blocked | blocked |
| Control Finder, or read the clipboard | not tried | blocked | blocked |
| Reach the key relay | not tried | allowed, as intended | blocked |

- **Agent program:** it wrote and read a file, and called a builder tool through the SDK. Reading the key, searching its folder, writing outside and using a shell all failed. The key never appeared in a request to the API. Without the sandbox, it did.
- **Build:** a React and Tailwind app builds. A `?raw` import of the key and a hostile Tailwind `@plugin` both work without the sandbox and fail inside it.
- **Key relay:** the agent program also ran through the builder's relay with the $0.50 budget and a scripted API. The relay's own tests are in [`builder/test/relay.test.ts`](../../builder/test/relay.test.ts).
- **Cancelling** ends the agent program and leaves nothing running.

## What the builder must do

1. **Pass its own environment.** `wrapWithSandboxArgv` returns the parent's whole environment, secrets included.
2. **Change the settings before each wrap, one at a time.** `allowLocalPorts` belongs to the session, not to one command. Otherwise a build could inherit the agent's relay port.
3. **Prepare the sandbox before calling the SDK.** `spawnClaudeCodeProcess` can't wait, but wrapping is asynchronous.
4. **Block `/tmp/claude` and set `CLAUDE_CODE_TMPDIR`.** The first is writable by default and shared between runs. Without the second, the agent program tries to use a shared temp folder and stops.

## Not covered

- A real model, and the real API through the relay.
- Reading macOS's own programs and libraries, which is still allowed. Everything else is denied unless listed.
- macOS keychain items that are not stored in a keychain file.
- The test browser, which runs outside this sandbox.
- Linux, Intel Macs and other macOS versions.
- **The run folder's full path goes to the API.** `npm run live` therefore uses the system's temporary folder, and a test checks that no request holds the home folder or the Mac user name.
- `npm audit` reports a memory problem in the zod version inside sandbox-runtime 0.0.84, with no fix yet. From its description it needs oversized input. The builder writes the settings zod checks here, not generated code.
