# MiniAppPlatform

**Describe an app and get one that works on your phone. Then ask one assistant to use any app you've made.**

An open-source Android platform for small, personal apps: a mood calendar, a sound diary, a list of who borrowed your drill. You say what you want, an AI agent writes it, and it lives on your homepage. You never see any code.

> **Status: an early prototype.** The pictures are screenshots from the Android emulator, except the one marked as a design. Nothing has been tried on a real phone. See [what works today](#what-works-today).

<table>
  <tr>
    <td width="25%"><img src="docs/images/playground.webp" alt="Screenshot: the Playground with four apps, each with a picture and the sentence it was made from"></td>
    <td width="25%"><img src="docs/images/making.webp" alt="Screenshot: the making chat with a drawing of a book shelf app, answered by the demo"></td>
    <td width="25%"><img src="docs/images/home.webp" alt="Screenshot: the homepage with tiles for Year wall and Side quest"></td>
    <td width="25%"><img src="docs/images/undo.png" alt="Design: a notice over a messages app saying that today was set to Good, with an Undo button"></td>
  </tr>
  <tr>
    <td valign="top"><b>Find</b><br>Try an app in the Playground, or describe your own.</td>
    <td valign="top"><b>Make</b><br>See a drawing and change it before anything is built. This one is the demo with prepared answers.</td>
    <td valign="top"><b>Use</b><br>Each tile shows the app as you left it.</td>
    <td valign="top"><b>Undo</b><br>The assistant's changes save at once, from any screen, and undo with a tap. <i>This picture is a design.</i></td>
  </tr>
</table>

## The vision

**Making an app is a conversation.** In Studio you type, dictate or add a photo. It shows drawings that you can change, and only when you say so does an agent build and test the app. If you don't know where to start, take an app from the Playground and make it yours.

**One assistant for everything you make.** Every app comes with a list of things the assistant can do in it. Open the assistant over any screen and talk or type: "How many good days did I have this month?" or "Set today to good." It works in the background, without opening the app.

**Nothing gets in the way, and nothing is hard to take back.** The assistant's changes save straight away. A small notice says what changed, and one tap undoes the whole request. Activity keeps the history.

**Your homepage is alive.** Home shows your apps as tiles you can arrange. Each app will draw its own tile, which updates when its data does. For now, a tile shows the last screen.

**Your apps are yours.** They run on your phone, work offline and keep their data there. An app can't reach the internet or another app's data. You choose which apps the assistant may read or change. The plan is an assistant that runs on the phone itself, so that what it reads never leaves it. Making an app uses cloud AI. Today's typed assistant still uses a cloud service, which gets what it reads.

<table>
  <tr>
    <td width="25%"><img src="docs/images/year-wall-dark.webp" alt="Screenshot: Year wall in dark mode, a year of small squares with one day filled in"></td>
    <td width="25%"><img src="docs/images/activity.webp" alt="Screenshot: Activity, a history of changes with an Undo button for each"></td>
    <td valign="top">
      <b>The first four apps</b><br><br>
      <b>Year wall</b>: one square a day, by how it felt.<br><br>
      <b>Sounds</b>: a written diary of sounds you notice.<br><br>
      <b>Wardrobe</b>: your clothes, and how long each has waited.<br><br>
      <b>Side quest</b>: a small adventure to break your routine.<br><br>
      The platform's own AI designed and built each one from a description, on a computer, for $0.71 to $1.30. None was written by hand.
    </td>
  </tr>
</table>

## Architecture

```mermaid
flowchart LR
    subgraph services["Outside the phone"]
        builder["<b>Builder</b><br/>coding agent<br/>and automatic checks"]
        agent["<b>Master agent</b><br/>understands you<br/>and picks tools"]
    end

    subgraph companion["Companion app, online"]
        studio["<b>Studio</b><br/>chat, dictation, photos"]
        panel["<b>Assistant</b><br/>opens over any screen"]
    end

    subgraph platform["Platform app, never online"]
        gateway{{"<b>Gateway</b><br/>access, limits,<br/>history, undo"}}
        sandbox["<b>Home and mini-apps</b><br/>each app in a sandbox"]
        data[("<b>Your data</b>")]
    end

    builder <-->|"request, signed app"| studio
    agent <-->|"text or voice"| panel
    studio -->|"installs"| gateway
    panel <-->|"tool calls"| gateway
    gateway <--> sandbox
    gateway <--> data
```

The two apps run on your phone. The builder and the master agent run on your computer for now. The builder moves to the cloud later, and the master agent onto the phone.

**The gateway is the center.** Mini-apps and the assistant can only reach your data through it. It checks access, enforces limits, records every change and makes undo possible.

**Making an app**
1. Studio sends your description to the builder.
2. The coding agent writes a small web app and its list of tools.
3. The builder checks the types, builds the app and tries it in a locked-down browser.
4. A finished app is signed. The phone checks the signature before installing it.

**Using an app through the assistant**
1. The agent sees only the tools of apps you gave it access to.
2. It picks a tool and asks the phone to run it.
3. The gateway checks the request, runs it and records it.
4. You get an answer, and Undo if something changed.

### What we chose, and why

| Part | Choice | Why |
| --- | --- | --- |
| Phone apps | Kotlin, Jetpack Compose, Room | Standard Android, with little custom setup |
| Mini-apps | React and Vite, in a locked-down WebView | An agent writes them well, and they can be bundled to work offline |
| Tools | [MCP](https://modelcontextprotocol.io)'s tool format | An open format that AI models already understand |
| Coding agent | Cloud AI: the Claude Agent SDK, behind a replaceable interface | Designing and writing apps needs a strong model, and we can switch the loop |
| Assistant today | LiveKit Agents, with Claude | The same agent for typing and voice, with tools that run on the phone |
| Assistant next | [LFM3 1.7B](phone-agent/README.md) on the phone, in a harness we write ourselves | Private and offline. A small model makes mistakes, so plain code finds the tools, checks every call and makes undo |
| Internet access | Kept in a separate companion app | The app that holds your data can't send it anywhere by itself |
| App packages | Signed, with every file checked | A changed package won't install |

Every choice is in the [decision log](docs/product/DECISIONS.md) with the options we turned down. The [architecture page](architecture/index.html) has the full picture; download it and open it in a browser. The look is described in the [design system](docs/design/DESIGN-SYSTEM.md).

## What works today

All of this has been tried in the Android emulator only.

| | Status |
| --- | --- |
| Mini-apps in a sandbox, saving through the gateway | Works |
| AI building an app from a description | Works from a computer, with real Claude. It made the four apps above, and all passed their checks in the first build |
| Making an app on the phone, with secure pairing | Works in the emulator with real Claude: from a sentence to three ideas, a draft, a change, the build and an installed app, and then a repair that kept the saved data. One app so far. It cost $1.21 with its repair |
| Asking the assistant by typing | Works with real Claude for questions about saved items |
| Assistant changes that save at once, with Undo | Works by typing, with real Claude |
| Home | Tiles show each app's last screen, and can be moved and resized with buttons. Dragging isn't built, and live tiles are a proposal |
| The assistant on a small model | Not reliable enough yet: 17 to 20 of 27 easy requests right that we hadn't looked at, measured on a laptop with 100 made-up apps. It ran in the Android emulator with the real model: it added an item and undid it, in about 24 seconds. The model file has to be copied by hand. Asked by typing in an app that had just been made, it answered, changed an item and undid it, but also saved a wrong name once and a date that nobody had said. Code now stops these two mistakes, and every change shows the values that were written |
| Talking to the assistant | Works with a practice voice. Real speech not tried yet |
| Playground | You can try the four apps, add them and update them. They aren't in this repository, because every developer signs with their own key. Sharing an app with other people isn't built |
| First launch, Activity and access for each app | Works |
| Photos and sound inside mini-apps | Not started |
| Building in the cloud, without your own computer | Not started |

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

Open MiniApps, go to **You**, tap **Install a mini-app** and choose the package from Downloads. The app asks before it installs anything. **Command** is there too. To let it use Quick Log, turn on the app's assistant access in **You**, or hold its tile on **Home** and tap **Access**.

The **Playground** shows ideas to make, and any signed app you put in [`gallery/`](gallery/README.md) to try first. Trying an app keeps nothing.

The **+** button opens the making chat, Studio, in the [companion app](companion/README.md), which also holds the assistant. Pair it with the builder on your computer, or use the demo with prepared answers. In the demo, a message with the word "camera" plays an impossible request, "tiny" a check that fails, and "tunnel" a lost connection.

A release build trusts no key yet, so it cannot install packages.

## Test

```sh
./gradlew :core:test                          # gateway and package rules, no phone needed
./gradlew :studio:testDebugUnitTest :studio:connection:test :studio:http:test  # Studio, no phone needed
./gradlew :phone-agent:harness:test           # the harness of the assistant on the phone
# Whole conversations with the real service: run `npm run serve` in builder/ first. It needs no key.
BUILDER_PAIRING=$PWD/builder/.studio/pairing.json ./gradlew :studio:testDebugUnitTest --tests '*LiveServiceTest' --rerun
./gradlew :studio:connectedDebugAndroidTest   # Studio's screens, needs an emulator
./gradlew :app:connectedIsolationAndroidTest  # WebView isolation and storage, needs an emulator
```

The last command needs Quick Log built first (step 2). It tests a separate build that has internet access, so that the WebView guards are checked on their own. It installs beside the debug app and does not touch its data. The debug and release builds have none, and the build fails if that changes.

## Layout

- `core/`: package checks and gateway rules, in plain Kotlin
- `app/`: the Android app
- `companion/`: the second Android app, which holds Studio and the assistant and has internet access
- `studio/`: the chat where apps are made, as a library for the companion app, with `connection/` for talking to the builder and `http/` for the real connection
- `assistant/`: the assistant's panel, with `door/` for talking to the platform app
- `builder/`: the service that turns a description into a signed mini-app
- `voice-agent/`: the master agent of today, with Claude
- `phone-agent/`: the assistant on the phone: its harness, tool search, the part that runs the models, and tests
- `demo/`, `screens/`: a demo with sample data, for working on the design
- `design/`: the look shared by both Android apps
- `schema/`: the manifest format, shared by the app and the tools
- `miniapps/quick-log/`: the test mini-app
- `docs/design/`: the design system. The build turns its `tokens.json` into the app's colors, type and spacing
- `tools/`: signing key and packaging scripts
- `spikes/`: small experiments that are not part of the apps

## How we build

The owner decides what and why, and AI agents write the code. [How that works](docs/product/README.md).

## License

[MIT](LICENSE). The app bundles the Instrument Sans font under the [SIL Open Font License](design/src/main/assets/licenses/instrument-sans-OFL.txt).
