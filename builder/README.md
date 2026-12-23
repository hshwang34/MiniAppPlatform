# Builder

Makes a mini-app from a request. A coding agent writes the app in a sandbox, and the builder type checks it, builds it and tries it in a locked-down browser. Only an app that passes every check is accepted.

**Not here yet:** the Claude agent itself, the AI review, signing and installing. Until then a prepared agent stands in, and nothing here costs money or needs a key.

## Try it

It needs macOS, Node 24.16 and Google Chrome. Linux should be possible but is untested.

```bash
npm run setup
```

```bash
npm test
```

```bash
npm run check-app -- template
```

The last command checks any app folder. Add `--shots <folder>` to keep the screenshots. To use another Chromium browser, set `MINIAPP_BROWSER` to its program.

## How a run works

1. `src/run.ts` copies the template, or an app's latest version, into a new folder and starts the agent there.
2. The agent sends a plan, writes files and calls `check_app`, within limits on cost, time, steps and checks.
3. When it stops, the builder checks a fresh copy of the files itself. The agent's word is never enough.
4. A pass goes to `accept`. Anything else ends with a plain message, and nothing is installed.

| Part | What it does |
|---|---|
| `template/` | What every app starts from, and the agent's instructions (`AGENT.md`) |
| `template/src/kit/theme.css` | **All colors, corners and fonts.** Replace this one file to change the look |
| `toolchain/` | The only packages an app may use |
| `src/sandbox.ts` | Runs a program that can read only listed folders and has no network |
| `src/relay.ts` | Holds the AI key. Passes on only known requests to fixed addresses |
| `src/source.ts`, `src/manifest.ts` | Which files and descriptions are allowed |
| `src/build.ts` | Type check and build, both sandboxed |
| `src/gateway/fake.ts` | A small copy of the platform's gateway |
| `src/browser/` | The browser, scenarios and layout checks |
| `src/compat.ts`, `src/versions.ts` | Changes that keep saved data, and going back |

## Limits to know about

- `contract/stage1/` is a copy of the platform's draft format. `node contract/stage1/refresh.mjs` updates it. `contract/bridge-examples.json` is meant to run against both gateways, but only the fake one uses it so far.
- Reading more than 200 items uses a `cursor` that the platform doesn't have yet.
- The checks use Chrome on a computer, not Android WebView. An app still needs a try on a phone.
- The larger text check changes the page's base size, which only comes close to the phone's setting.
- After going back, an old screen that edits a newer item may drop fields it doesn't know.
