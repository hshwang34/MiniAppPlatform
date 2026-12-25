# License texts for the Android apps

The build writes the licenses of all libraries in an app into its assets, from the app's real dependencies. `ThirdPartyNotices` in [`build.gradle.kts`](../build.gradle.kts) does it for each app and build type.

| In the app | What it is |
|---|---|
| `licenses/third-party.txt` | Every library with its version, the Apache license, and the texts from this folder that apply |
| `licenses/<library>.txt` | Notices that a library brings in its own package, such as LiteRT-LM's list of the code inside it. Android would leave these out |
| `licenses/instrument-sans-OFL.txt` | The font. It comes from `design/` |

People read them in both apps: under **You** in the platform app, and at the end of the companion's set-up. The same screen shows both ([`Licenses.kt`](../screens/src/main/kotlin/dev/miniapp/screens/Licenses.kt)), and loads a text only when it is opened.

A library that says it is only under Apache-2.0 needs nothing. For any other, the build stops until `<group>.txt` exists here. Before you add one, read the license: GPL and AGPL are not allowed. Take the text from the library's own repository, with its copyright line.

```sh
./gradlew :app:writeReleaseThirdPartyNotices :companion:writeReleaseThirdPartyNotices
```

## Why not a plugin

[AboutLibraries](https://github.com/mikepenz/AboutLibraries) and [Licensee](https://github.com/cashapp/licensee) (both Apache-2.0) were looked at on 2026-12-24. Both read what a library declares. Neither packs the notice files inside a library's package, and for the two LiteRT libraries those are what matters: 2 MB each, about the code in their native parts.

## Known gaps

- `io.github.webrtc-sdk.txt` is the newest list that the WebRTC packager publishes, and it is from 2021. The library in the app is newer, so parts may be missing.
- LiveKit's native library (`livekit-ffi-android`) contains Rust code, and its package has no list of it.
- LiteRT's own notices also contain GPL texts: for Autoconf's `config.guess` and for Bison, both with an exception, and for an entry called "Google Runtime Environment", with the Classpath exception. The list seems to cover its whole source tree and not only what is in the app. Somebody should ask the project before a public release.
