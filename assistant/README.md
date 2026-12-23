# The assistant

The panel that opens over any app, and its set-up. It is a library inside the [companion app](../companion/README.md),
which explains how to try it. It talks to the platform only through [the door](door/).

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
