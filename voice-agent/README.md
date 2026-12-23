# The voice agent

The master agent: one voice for every mini-app. It runs on a computer, joins a LiveKit room with the phone, and
asks the phone for its tools. It has no access of its own: the phone decides which tools exist, and every change
waits for a tap on the phone.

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
| `VOICES=live` | Deepgram and Claude instead of the script. **Never run.** Needs `uv sync --extra live` and two keys |

Typed text always works. The scripted mind knows a few patterns: *what did I log last, find tea, add tea with a 2,
change tea to 3, delete tea, how many moods, set today to good*. Add *in Mood Year* to choose an app.

## How it fits together

| Part | What it does |
| --- | --- |
| `phone.py` | What can be asked of the phone |
| `toolbox.py` | Turns the phone's tools into tools for the model, and marks all text from apps as data |
| `master.py` | The instructions, and the same agent for scripted and real voices |
| `voices.py` | Chooses hearing, thinking and speaking. LiveKit's own base classes are the interfaces |
| `passes.py` | Gives the phone a two-minute pass for one new room, against the pairing code |
| `dev.py` | Starts the server, the passes and the agent together |

Sentences about a change ("nothing is saved until you approve it", "added", "nothing was saved") are written in
`toolbox.py` and spoken as they are. The model never gets to word them, and does not see the outcome as a tool result.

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
