# Developing

How to build, run and test [MiniAppPlatform](../README.md), and where things are. To change something, read [CONTRIBUTING](../CONTRIBUTING.md) too.

## Build and run

You need JDK 21, Node 24.16 or newer, and an Android SDK with `platforms;android-37.2` and `build-tools;37.0.0`. Set `JAVA_HOME` and `ANDROID_HOME`. The build never downloads SDK packages by itself. The builder also needs macOS and Google Chrome, and the Python tests need [uv](https://docs.astral.sh/uv/).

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

Open MiniApps and go to **You**. Under **Developer**, tap **Install an app** and choose the package from Downloads. MiniApps asks before it installs anything. **Command**, also under **Developer**, lets you try the assistant's tools by hand. To let the assistant use Quick Log, tap the app in **You**, or hold its tile on **Home** and tap **Access**.

The **Playground** shows ideas to make, and any signed app you put in [`gallery/`](../gallery/README.md) to try first. Trying an app keeps nothing.

The **+** button opens Studio, the chat where you make a mini-app. Pair it with the builder on your computer, or use the demo with prepared answers. The builder needs `npm run setup --prefix builder` once, and [its README](../builder/README.md#run-the-service-for-studio) says how to start it. In the demo, a message with the word "camera" plays an impossible request, "tiny" a check that fails, and "tunnel" a lost connection.

**Or do most of it with one command.** After step 1 and `npm run setup --prefix builder`, this starts an emulator if no phone is connected, builds and installs MiniApps, and starts the builder. It never deletes mini-apps that are already there.

```sh
node tools/try.mjs
```

That is free and uses prepared answers. With a key in `builder/.env`, `node tools/try.mjs --ai anthropic/claude-opus-5-6 --most 5` uses real AI. **This costs money:** at most $5 for each app, also if you leave out `--most`. A build that reaches the limit stops, and goes on from its unfinished files when you raise it.

An emulator can't find an approximate position by itself, so this command gives it a made-up one. Choose the place with `--place 48.86,2.35`. A real phone uses its own location.

**If you installed an earlier version:** the separate app "MiniApps Assistant" isn't used any more. Your mini-apps and what you saved in them stay. Pair Studio again and choose MiniApps as the assistant. Unfinished chats in the old app don't move over. Remove it when you don't need them: `adb uninstall dev.miniapp.companion`.

A release build trusts no key yet, so it cannot install packages. [What a public release still needs](RELEASE.md).

## Test

One command runs every check that needs no phone, no AI key and no model file. Prepare it once:

```sh
npm run setup --prefix builder
npm ci --prefix miniapps/quick-log
```

```sh
node tools/check.mjs
```

It ends with one line for each part, and fails if any part fails. To run only some, name them, for example `node tools/check.mjs android builder`:

| Part | What it checks |
| --- | --- |
| `decisions` | The decision log says the same as the architecture page |
| `format` | The format of TypeScript and JavaScript, mistakes that a linter finds in them, and the size of files and functions in all code |
| `android` | The format of the Kotlin code. Unit tests and lint of all Gradle modules: MiniApps with its online part, its database with every upgrade of it, gateway, Studio, and the assistant with a made-up model. Also that Android is told to keep the part with the mini-apps offline, and that every library's license is known |
| `builder` | Types and tests, with a real sandbox and browser and a stand-in for the AI. GitHub runs them on Linux; the tests of Claude's own program run only on macOS |
| `quick-log` | Types and build of the test mini-app |
| `phone-agent` | The format of the Python code, how the assistant is graded, its test set, and the search in Python |

A [workflow](../.github/workflows/check.yml) for GitHub Actions runs the parts that are about the platform, on every pull request and on every push to `develop`. `main` only gets what passed there. The builder's part is split over four machines. The tests of Claude's own program need a Mac, so they run only on your computer. What is about one app, such as `quick-log`, runs only on your computer.

These need an emulator or a running service, so they are not part of it:

```sh
./gradlew :studio:connectedDebugAndroidTest   # Studio's screens
./gradlew :app:connectedIsolationAndroidTest  # WebView isolation and the platform's screens
# Whole conversations with the real service: run `npm run serve` in builder/ first. It needs no AI key.
BUILDER_PAIRING=$PWD/builder/.studio/pairing.json ./gradlew :studio:testDebugUnitTest --tests '*LiveServiceTest' --rerun
```

`:app:connectedIsolationAndroidTest` needs Quick Log built first (step 2). It tests a separate build that has internet access, so that the WebView guards are checked on their own. It installs beside the debug app and does not touch its data. In the debug and release builds Android refuses it to the part that runs mini-apps, and a test loads a page in a process that is refused it the same way.

To run the assistant with the real model, see [the harness](../phone-agent/harness/README.md#on-the-phone).

## Layout

- `core/`: package checks and gateway rules, in plain Kotlin
- `catalog/`: reads the catalog of blocks, the phone features and outside services an app may ask to use, in plain Kotlin
- `app/`: MiniApps, the app you install, and its offline part: Home, Playground, the WebView sandbox, storage, and the on-device assistant
- `companion/`: the online part, as a library in MiniApps: where Studio opens, and fetching information
- `studio/`: the chat where apps are made, as a library for the online part, with `connection/` for talking to the builder and `http/` for the real connection
- `assistant/`: the assistant's panel and set-up, in the offline part. Its `door/` holds what the offline and the online part say to each other
- `builder/`: the service that turns a description into a signed mini-app
- `phone-agent/`: the on-device assistant: `harness/` (loop, checks, search), `android/` (runs the models), `search/` (search experiments), `eval/` and `model-test/` (tasks, grading, other models)
- `demo/`, `screens/`: a demo with sample data, for working on the design
- `design/`: the look of every screen
- `schema/`: the manifest format, the catalog of blocks and its stand-in answers, shared by the apps and the tools
- `miniapps/quick-log/`: the test mini-app
- `docs/design/`: the design system. The build turns its `tokens.json` into the app's colors, type and spacing
- `tools/`: the check command, signing key and packaging scripts
- `supabase/`: the database for finding a similar app in the Playground
- `keys/`: the project's public key. Private keys are never in the repository
- `licenses/`: license texts of libraries, which the build packs into the app
- `gallery/`: signed apps for the Playground of your own debug build
- `architecture/`: the architecture page and the data of the decision log
- `spikes/`: small experiments that are not part of the apps

## Licenses

This project is under the [MIT license](../LICENSE). Some things it uses are not:

- **The assistant's models**, LFM3 1.7B and LFM2.5-Embedding-350M, are under the [LFM Open License](https://www.liquid.ai/lfm-license). It gives no commercial rights to companies with $10 million or more in yearly revenue. The models are not part of this repository or of the apps.
- **The [Claude Agent SDK](https://code.claude.com/docs/en/agent-sdk/overview)**, which the builder installs from npm, is proprietary and under Anthropic's terms. The builder can also run on Pi, which is MIT.
- **Libraries in the Android app** keep their own licenses. The build writes them from the real dependency list into the app, under `assets/licenses/`, and stops when a library has a license that nobody has looked at. [How that works](../licenses/README.md).
- **Fonts** are under the SIL Open Font License. Each license lies beside its font, such as [Instrument Sans](../design/src/main/assets/licenses/instrument-sans-OFL.txt) in the apps.
