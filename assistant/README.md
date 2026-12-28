# The assistant

The panel that opens over any app, and its set-up. It is a library in the [online part](../companion/README.md) of MiniApps,
which explains how to try it. It talks to the platform only through [the door](door/).

| Part | What it does |
| --- | --- |
| `Conversation.kt` | What is going on, and what each side may ask. No Android in it, so it is tested on the computer |
| `DoorClient.kt` | The way to the platform, also after one of the two has stopped |
| `LiveKitLine.kt`, `Computer.kt` | The way to the voice agent |
| `Panel.kt`, `NoticeCard.kt` | What you see |
| `Notices.kt` | The undo notice: what is on it, and for how long |
| `AssistantService.kt` | Android's side of being the assistant |

## The undo notice

After each task a notice says what was saved, with Undo. The platform writes its words from the saved change, and Undo
goes to the platform, which undoes that task only if it is still the newest. An addition or edit stays for ten
seconds, a deletion until you undo it, swipe it away or ask for something else. `NoticeTimes` holds the times.

It is drawn in the assistant's own window, so it needs no permission to draw over other apps. When the panel closes,
that window stays with only the notice in it, and touches elsewhere go to the app behind. Android takes the window
away when the phone is locked. The platform's quiet notification, with the same Undo, is what is left then. On
Android 13 and later that one needs the notification permission.

```bash
./gradlew :assistant:testDebugUnitTest
```
