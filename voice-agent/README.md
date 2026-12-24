# The agent

The older, cloud version of the assistant: one chat, or one voice, for every mini-app. The newer one runs on the phone, see
[`phone-agent/`](../phone-agent/README.md). This one runs on a computer, joins a LiveKit room with the phone, and
asks the phone for its tools. It has no access of its own: the phone decides which tools exist, saves each
change at once with a way back, and shows the person what was saved.

By default everything is scripted. There is no key, no account and no cost.

## Run it

Needs [uv](https://docs.astral.sh/uv/) and LiveKit's open-source server (`brew install livekit`, tried with 1.14.1).

```bash
uv sync
uv run voice-agent
```

It prints an address and a pairing code for the Assistant app. The address works from the Android emulator, and
nothing is reachable from the local network. For another address, set `PHONE_REACHES_ME_AT`; a real phone is not
supported yet, because that also needs encryption.

| Setting | Meaning |
| --- | --- |
| `SCRIPT` | What the scripted ear hears, one line after another, separated by `\|` |
| `SCRIPT_EVERY` | Hear the next line after this many seconds. Without it, any sound followed by quiet counts as a line |
| `VOICES` | See below. `scripted` by default |

| `VOICES` | Hears and speaks | Thinks | Needs |
| --- | --- | --- | --- |
| `scripted` | A script and a hum | Fixed patterns | Nothing |
| `typed-scripted` | No sound, only text | Fixed patterns | Nothing |
| `typed` | No sound, only text | Claude | `uv sync --extra typed` and `ANTHROPIC_API_KEY`. Tried with real Claude in the emulator |
| `live` | Deepgram | Claude | `uv sync --extra live`, `ANTHROPIC_API_KEY` and `DEEPGRAM_API_KEY`. **Never run** |

In a typed conversation the phone never opens its microphone, and its pass would not let it send sound. In the others,
typed text works too. The scripted mind knows a few patterns: *what did I log last, find tea, add tea with a 2,
change tea to 3, delete tea, how many moods, set today to good, add a note to today: snow, undo that*. Add *in Mood Year* to choose an app.

### Typed chat with Claude

This costs money. The key stays on this computer. What you type and what the tools return goes to Claude.

```bash
uv sync --extra typed
VOICES=typed uv run --extra typed voice-agent
```

| Setting | Meaning |
| --- | --- |
| `ANTHROPIC_API_KEY` | Required |
| `MAX_MODEL_REQUESTS` | The most requests to Claude in one run, 60 by default. Retries count. After that the agent says so and stops asking |
| `CLAUDE_MODEL` | `claude-haiku-5-5` by default |

Ctrl+C stops it and prints the requests and tokens used.

## How it fits together

| Part | What it does |
| --- | --- |
| `phone.py` | What can be asked of the phone |
| `toolbox.py` | Turns the phone's tools into tools for the model, and marks all text from apps as data |
| `master.py` | The instructions, and the same agent for scripted and real voices |
| `claude.py` | The Claude client, its limit and the tokens used |
| `voices.py` | Chooses hearing, thinking and speaking. LiveKit's own base classes are the interfaces |
| `passes.py` | Gives the phone a two-minute pass for one new room, against the pairing code |
| `dev.py` | Starts the server, the passes and the agent together |

A change is saved at once. All changes for one request of the person carry the same id, so one undo takes them all
back. The phone reports what it saved in its own words, apart from what the app says, and `toolbox.py` passes that on
as `saved`. The model words its answer itself. It is told to ask first when a request is unclear, but nothing
enforces that: access, limits and undo on the phone are what protects the person.

## Libraries

| Library | Licence | Why |
| --- | --- | --- |
| livekit-agents, livekit-api | Apache-2.0 | Turn taking, interruptions, tools and text in one maintained package. Pipecat (BSD) does the same, but has no phone-side counterpart as complete as LiveKit's Android SDK |
| aiohttp | Apache-2.0 and MIT | Already used by livekit-agents. Serves one address |

Two packages that livekit-agents asks for are left out, and `left_out.py` stands in for them:

- **av**: its ready-made builds contain x264 and x265, which are GPL.
- **livekit-local-inference**: LiveKit's own models, under a licence that limits where they may be used. The agent
  therefore relies on speech-to-text to notice when somebody has finished talking.

A new version of livekit-agents may import more of them. `uv run pytest` shows this at once.

## Test it

```bash
uv run pytest
uv run ruff check
```
