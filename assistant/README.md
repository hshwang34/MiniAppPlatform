# The companion app

MiniApps Assistant: the panel that opens over any app. It has the internet and microphone access that the platform
does not have, and it holds no mini-app data. It talks to the platform only through [the door](door/), and to the
[voice agent](../voice-agent/README.md) through LiveKit.

It can list the mini-apps that you allowed, list their tools and call one. It cannot approve, decline or undo a
change. Those happen on the platform's own screen.

## Try it on the emulator

Both apps must be signed with the same key, or Android refuses the door.

1. Install both: `./gradlew :app:installDebug :assistant:installDebug`
2. Start the [voice agent](../voice-agent/README.md) on the same computer.
3. Open **MiniApps Assistant** and follow its three steps. The agent prints the address and the pairing code.
4. In MiniApps, turn on assistant access for a mini-app.
5. In any app, swipe up from a bottom corner, then talk or type.

If the panel stops opening after a reinstall, choose the assistant again in Android's settings.

## How it fits together

| Part | What it does |
| --- | --- |
| `Conversation.kt` | What is going on, and what each side may ask. No Android in it, so it is tested on the computer |
| `DoorClient.kt` | The way to the platform, also after one of the two has stopped |
| `LiveKitLine.kt`, `Computer.kt` | The way to the voice agent |
| `Panel.kt`, `Theme.kt` | What you see |
| `AssistantService.kt` | Android's side of being the assistant |

```bash
./gradlew :assistant:testDebugUnitTest
```
