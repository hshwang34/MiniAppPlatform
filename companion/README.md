# The online part

What MiniApps does with the internet and the microphone: where [Studio](../docs/product/briefs/006-studio.md) opens, the
[assistant's panel](../assistant/README.md), and fetching from outside services. It is a library in MiniApps and runs in
a process of its own, `:online`. The main process runs the mini-apps and holds the saved data, and Android refuses it
the internet ([D-096](../docs/product/DECISIONS.md)). The two talk only through [the doors](../assistant/door/).

The assistant that answers is either the one [on the phone](../phone-agent/README.md), which runs in the main process, or
the [voice agent](../voice-agent/README.md) on a computer, through LiveKit. It can list the mini-apps that you allowed,
list their tools and call one. A change is saved at once by the platform, which keeps the history and limits how much can
change in a short time. The assistant can undo only its own last request, as a whole.

## Try the assistant on the emulator

1. Install MiniApps: `./gradlew :app:installDebug`
2. Choose who answers. For the assistant on the phone, copy its [model files](../phone-agent/harness/README.md#on-the-phone).
   For the older one, start the [voice agent](../voice-agent/README.md) on the same computer.
3. In MiniApps, open **You**, tap **Set up the assistant** and follow the steps. The voice agent prints the address and
   the pairing code they ask for.
4. In **You**, let the assistant use a mini-app.
5. In any app, swipe up from a bottom corner, then talk or type.

If the panel stops opening after a reinstall, choose the assistant again in Android's settings.

## Rules for code in this process

- It never opens the database or a mini-app. `PlatformApp` starts `OnlineParts` here and nothing else, and WebView is
  switched off.
- Every screen and service here is named in `CheckNoInternet` in [`app/build.gradle.kts`](../app/build.gradle.kts). The
  build fails when one is added or moved, until somebody has looked at it.
- Nothing here can depend on `:app`, because `:app` depends on this.

## How it fits together

`connections/` is where the main process asks for an outside service
([brief 015](../docs/product/briefs/015-connections.md)). `ConnectionsService` lets in only MiniApps itself, checked on
every call. The request is written here in code, by one small connector for each service, and goes out through one
guarded web client: HTTPS only, the hosts of the catalog only, no redirects, and no name or number that leads into the
phone or its network. Nothing of a request or an answer is kept. The test build holds no web client and answers from the
stand-ins in [`schema/stand-ins`](../schema/stand-ins), so no test on a phone goes live.

`StudioActivity` is where Studio opens, and `PlatformLink` is all that Studio can ask of the platform: whether one app is
installed, to install a package and to open an app. `HandOverTest` in `app/` goes the whole way. There Studio runs in the
main process, because a test can't start a screen in another one.
