# The online part

What MiniApps does with the internet and the microphone: where [Studio](../docs/product/briefs/006-studio.md) opens, and
fetching from outside services. It is a library in MiniApps and runs in a process of its own, `:online`. The main process runs
the mini-apps and [the assistant](../assistant/README.md) and holds the saved data, and Android refuses it the internet
([D-096](../docs/product/DECISIONS.md)). The two talk only through [the doors](../assistant/door/), and none of them leads to
the assistant ([D-116](../docs/product/DECISIONS.md)).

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
