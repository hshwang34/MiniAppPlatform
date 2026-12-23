# Similar projects

Reviewed 2026-12-22 by reading source and documentation. Nothing was installed or run.

| Project | What it does | Isolation | License | How we use it |
|---|---|---|---|---|
| [Jenny](https://github.com/flagdizero/jenny-android-ai-agent) | Builds mini-apps in chat, calls their functions, supports undo | Screens are sandboxed. App Python code is not | AGPL-3.0 | Ideas only. Never copy code |
| [mobileClaw](https://github.com/eggbrid2/mobileClaw) | Generates HTML mini-apps with broad phone access | Very weak | Not recognized by GitHub | An example of what to avoid |
| [openclaw-assistant](https://github.com/yuga-hashimoto/openclaw-assistant) | Default voice assistant for a remote agent | Not applicable | MIT | Reference for assistant setup |
| [Casement](https://github.com/jantursky/casement) | Shows MCP Apps on Android | Strong WebView limits, but no WebRTC handling | MIT | Reference for WebView setup |
| [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) | Runs a skill's JavaScript in a WebView | One-use result token and timeout | Apache-2.0 | Reference for running closed apps |

## Lessons
- Give a read-only tool no way to write, instead of trusting its label.
- Save a tool's changes only if it finishes successfully.
- Common data actions may not need app code at all. See D-018.
- One general "use app" tool could keep the master agent's tool list small. Consider this in stage 3.
- Capture app errors so the coding agent can repair them. Consider this in stage 2.

## What still looks different here
We did not find these in the projects above, which does not prove they are new:
- A default voice assistant that uses mini-apps people generated.
- A preview and tap before every change the assistant makes.
- Access limits that generated code cannot bypass. This is a goal to prove, not a finished feature.
