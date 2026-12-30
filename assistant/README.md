# The assistant

The panel that opens over any app, and its set-up. It is a library in the offline part of MiniApps and runs in the main process,
which has no internet. The assistant that answers is the one [on the phone](../phone-agent/README.md). The panel shows what it
does and passes on what you type. It never reads saved data itself.

| Part | What it does |
| --- | --- |
| `Conversation.kt` | What is going on. No Android in it, so it is tested on the computer |
| `PhoneDoor.kt` | All that the panel can ask of the platform. `PanelDoor` in `app/` answers it |
| `Panel.kt`, `NoticeCard.kt` | What you see |
| `Notices.kt` | The undo notice: what is on it, and for how long |
| `AssistantService.kt` | Android's side of being the assistant |
| `door/` | Not the assistant's: what the offline and the online part of MiniApps say to each other |

## Try it on the emulator

1. Install MiniApps: `./gradlew :app:installDebug`
2. Copy the [model files](../phone-agent/harness/README.md#on-the-phone).
3. In MiniApps, open **You**, tap **Set up the assistant** and choose MiniApps as the phone's assistant.
4. In **You**, let the assistant use a mini-app.
5. In any app, swipe up from a bottom corner and type.

If the panel stops opening after a reinstall, choose the assistant again in Android's settings.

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
