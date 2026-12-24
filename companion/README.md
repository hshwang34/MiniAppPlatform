# The companion app

MiniApps Assistant: the panel that opens over any app. It has the internet and microphone access that the platform
does not have, and it holds no mini-app data. It talks to the platform only through [the door](../assistant/door/). The
assistant that answers is either the one [on the phone](../phone-agent/README.md), which runs in the platform app, or the
[voice agent](../voice-agent/README.md) on a computer, through LiveKit.

It can list the mini-apps that you allowed, list their tools and call one. A change is
saved at once by the platform, which keeps the history and limits how much can change in a short time. The assistant
can undo only its own last request, as a whole.

## Try it on the emulator

Both apps must be signed with the same key, or Android refuses the door.

1. Install both: `./gradlew :app:installDebug :companion:installDebug`
2. Choose who answers. For the assistant on the phone, copy its [model files](../phone-agent/harness/README.md#on-the-phone).
   For the older one, start the [voice agent](../voice-agent/README.md) on the same computer.
3. Open **MiniApps Assistant** and follow its steps. The voice agent prints the address and the pairing code it asks for.
4. In MiniApps, turn on assistant access for a mini-app.
5. In any app, swipe up from a bottom corner, then talk or type.

If the panel stops opening after a reinstall, choose the assistant again in Android's settings.

## How it fits together

This folder is only the shell: the app's identity, its permissions and its network rules. The panel is in
[`assistant/`](../assistant/README.md), and the look is in `design/`.

[Studio](../docs/product/briefs/006-studio.md) is the other part of this app. `StudioActivity` is where it opens, and
`PlatformLink` is all that Studio can ask of the platform: whether one app is installed, to install a package and to
open an app. The test goes through both apps on a running phone or emulator. It uses test builds of both, which are
installed beside the real ones and never touch your library:

```sh
./gradlew :app:installIsolation
./gradlew :companion:connectedIsolationAndroidTest
```
