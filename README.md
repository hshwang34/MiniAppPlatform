# MiniAppPlatform

An open-source Android platform where you describe an app, an agent codes it, and one voice agent can use everything you make.

**Status:** a prototype that works in the Android emulator and hasn't been tried on a real phone. You can describe an app in Studio, install it, and use it through the assistant. Claude has built one app this way, Life in Pixels, through the [builder](builder/README.md) on a computer. In Studio itself, only prepared answers have been tried so far. The [assistant](voice-agent/README.md) answers typed questions with real Claude. Real speech hasn't been tried yet.

- [Architecture](architecture/index.html)
- [Decision log](docs/product/DECISIONS.md)
- [How we build](docs/product/README.md)

## Build and run

You need JDK 21, Node 20.19 or newer, and an Android SDK with `platforms;android-37.2` and `build-tools;37.0.0`. Set `JAVA_HOME` and `ANDROID_HOME`. The build never downloads SDK packages by itself.

**1. Make your signing key, once.** The private key goes to `.keys/`, which git ignores. Never commit it. Your debug builds trust it as well as the project key in `keys/`.

```sh
npm ci --prefix tools
node tools/keygen.mjs
```

**2. Build and package Quick Log.** The package is written to `build/packages/`.

```sh
npm ci --prefix miniapps/quick-log
npm run build --prefix miniapps/quick-log
node tools/package.mjs miniapps/quick-log
```

**3. Build and install the Android app.** Do this after step 1, because your public key is built in.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb push build/packages/dev.miniapp.quick-log-2.miniapp /sdcard/Download/
```

Open MiniApps, tap **Install a mini-app** and choose the package from Downloads. To let the Command screen use Quick Log, turn on its assistant access with the switches button on its tile.

**Make an app** opens Studio in the [companion app](companion/README.md), which also holds the assistant. Pair it with the builder on your computer, or use the demo with prepared answers. In the demo, a message with the word "camera" plays an impossible request, "tiny" a check that fails, and "tunnel" a lost connection.

A release build trusts no key yet, so it cannot install packages.

## Test

```sh
./gradlew :core:test                          # gateway and package rules, no phone needed
./gradlew :studio:testDebugUnitTest :studio:connection:test :studio:http:test  # Studio, no phone needed
./gradlew :studio:connectedDebugAndroidTest   # Studio's screens, needs an emulator
./gradlew :app:connectedIsolationAndroidTest  # WebView isolation and storage, needs an emulator
```

The last command needs Quick Log built first (step 2). It tests a separate build that has internet access, so that the WebView guards are checked on their own. It installs beside the debug app and does not touch its data. The debug and release builds have none, and the build fails if that changes.

## Layout

- `core/`: package checks and gateway rules, in plain Kotlin
- `app/`: the Android app
- `studio/`: the chat where apps are made, as a library for the companion app, with `connection/` for talking to the builder and `http/` for the real connection
- `schema/`: the manifest format, shared by the app and the tools
- `miniapps/quick-log/`: the test mini-app
- `docs/design/`: the design system. The build turns its `tokens.json` into the app's colors, type and spacing
- `tools/`: signing key and packaging scripts

## License

[MIT](LICENSE). The app bundles the Instrument Sans font under the [SIL Open Font License](design/src/main/assets/licenses/instrument-sans-OFL.txt).
