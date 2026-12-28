# MiniAppPlatform

An Android platform where people create small apps by describing them, and one assistant uses all of those apps through tools.

There are two agents, and they are built very differently:

- **The builder** is a cloud coding agent. It designs an app in a chat, writes a React app and a list of typed tools, tests both, and signs the package.
- **The assistant** is a 1.7B model that runs on the phone, inside a harness we wrote in Kotlin. It finds the right tools among all installed apps, calls them, and every change it makes can be undone.

Between them sits the **gateway**, plain Kotlin code that owns the data and decides what any app or agent may do.

> **Status: an early prototype.** Everything here has run in the Android emulator or on a laptop, never on a real phone. The assistant handles plain requests well on a laptop, and looser ones less well. [Where it stands](#where-it-stands) has the numbers.

<table>
  <tr>
    <td width="25%"><img src="docs/images/playground.webp" alt="Screenshot: the Playground with ideas to make, each a blue drawing with a name"></td>
    <td width="25%"><img src="docs/images/making.webp" alt="Screenshot: the making chat for a mood diary, with two drawings of a year of colored days, answered by the demo"></td>
    <td width="25%"><img src="docs/images/home.webp" alt="Screenshot: Home with tiles of seven small apps, among them a year of moods, a glass counter and a run planner"></td>
    <td width="25%"><img src="docs/images/activity.webp" alt="Screenshot: Activity with three changes to one app, one of them undone, and an Undo button for the others"></td>
  </tr>
  <tr>
    <td valign="top"><b>Playground</b><br>Signed apps to try. Trying one keeps no data.</td>
    <td valign="top"><b>Studio</b><br>Drafts first, code only after "Build it". This one is the demo with prepared answers.</td>
    <td valign="top"><b>Home</b><br>Each tile shows its app's last screen, or what is saved. These are test apps in the emulator.</td>
    <td valign="top"><b>Activity</b><br>Every change is recorded, with Undo.</td>
  </tr>
</table>

**Made by describing them.** Real AI made these three in Studio, each from one short request. They run in the emulator:

<table>
  <tr>
    <td width="25%"><img src="docs/images/building.webp" alt="Screenshot: Studio while it builds a packing list, with the steps done so far and a Stop button"></td>
    <td width="25%"><img src="docs/images/suitcase.webp" alt="Screenshot: a packing list drawn as a suitcase that fills with blocks, 1 of 3 things is in"></td>
    <td width="25%"><img src="docs/images/go-or-wait.webp" alt="Screenshot: a dark run planner with 13 degrees and a cloud in large dots, wind and sunset"></td>
    <td width="25%"><img src="docs/images/jacket.webp" alt="Screenshot: the question Do you need a jacket, a large Yes, and a rain cloud drawn in dots"></td>
  </tr>
  <tr>
    <td valign="top"><b>Building</b><br>Studio lists the steps that are really done. You can leave meanwhile.</td>
    <td valign="top"><b>Suitcase</b><br>A packing list. The build took about 4 minutes, and the app cost $0.94 with its drafts.</td>
    <td valign="top"><b>Go or Wait</b><br>Plans runs around the live forecast, and reminds you.</td>
    <td valign="top"><b>Jacket</b><br>Uses the forecast for where you are, here a made-up place.</td>
  </tr>
</table>

**Contents:** [Architecture](#architecture) · [Mini-apps](#mini-apps) · [The gateway](#the-gateway) · [The assistant](#the-assistant) · [The builder](#the-builder) · [Where it stands](#where-it-stands) · [Build and run](#build-and-run) · [Test](#test) · [Layout](#layout)

## Architecture

```mermaid
flowchart LR
    subgraph phone["Phone: one app, MiniApps"]
        subgraph online["Online part"]
            studio["<b>Studio</b><br/>chat to make apps"]
            panel["<b>Assistant panel</b><br/>opens over any screen"]
            fetch["<b>Outside services</b><br/>such as the weather"]
        end
        subgraph offline["Offline part: Android gives it no internet"]
            harness["<b>Assistant harness</b><br/>tool search, checks, loop"]
            model["<b>LFM3 1.7B</b><br/>on LiteRT-LM"]
            gateway{{"<b>Gateway</b><br/>access, limits, history, undo"}}
            apps["<b>Mini-apps</b><br/>one WebView sandbox"]
            data[("Room database")]
        end
    end
    subgraph computer["Your computer"]
        builder["<b>Builder</b><br/>cloud coding agent + checks"]
        cloud["<b>Older cloud assistant</b><br/>LiveKit Agents + Claude"]
    end

    studio <-->|"wish, drafts, signed package"| builder
    studio -->|"package to install"| gateway
    panel <-->|"words in, answer out (AIDL)"| harness
    harness <--> model
    harness <-->|"tool calls"| gateway
    panel <-.->|"if you choose it"| cloud
    cloud -.->|"tool calls, through the online part"| gateway
    gateway -->|"asks, if you allowed it"| fetch
    apps <-->|"JSON-RPC"| gateway
    gateway <--> data
```

**You install one app, MiniApps.** You make, try and use mini-apps in it, and what you save in them is stored only on the phone. Inside, it is split into two parts that run as separate Android processes:

- **The offline part** has Home, the Playground and Activity. It runs the mini-apps, the gateway and the assistant's model, and it opens your saved data.
- **The online part** has what needs the internet: **Studio**, the chat where you make a mini-app with the builder on your computer; the **assistant's panel**, which opens over any screen; and **fetching information**, such as the weather, when a mini-app asks for it and you allowed it.

**Why it is split.** Mini-apps are code written by an AI, and they run next to your data. So the part that runs them has no internet at all ([D-096](docs/product/DECISIONS.md)).

**How that is enforced:**

- Android refuses the internet to the offline part, through `<deny-permission>` in the [manifest](app/src/main/AndroidManifest.xml). In [our probe](spikes/internet-isolation/README.md) nothing that a mini-app's page tried got out, on Android 12 and 17 emulators.
- Before it opens a mini-app, MiniApps asks Android for a network socket. If it gets one, the phone isn't keeping that part offline, and no mini-app opens.
- The build fails if the offline part could get the internet, or if anything new moves to the online part.
- The two parts talk only over AIDL, and no other app can use those connections.

**What this doesn't stop.** A page that broke out of the WebView and took over the process could probably still reach the internet, because Android's kernel allows it to the app as a whole. The online part never opens your saved data, but that is our code's doing and not Android's. Two separate apps would be stronger on both points. We chose one install, and wrote down [the trade-off](docs/product/DECISIONS.md).

**The assistant thinks offline.** Its harness and model run in the offline part, next to the data. The panel passes on what you typed, and gets back the steps, the answer and the Undo notice. What the model looks up stays in the offline part, except for what ends up in the answer ([D-048](docs/product/DECISIONS.md)).

**An older assistant still exists.** `voice-agent/` runs on a computer with LiveKit Agents and Claude, by text or voice. It uses the same gateway and Undo, but Claude gets what the tools return. In the set-up you choose who answers. If you choose nothing, the phone answers when it has the model files.

## Mini-apps

A mini-app is one signed file: a Vite bundle and a `manifest.json` ([schema](schema/manifest.schema.json)). The manifest holds the data types as JSON Schema, and the tools in [MCP](https://modelcontextprotocol.io)'s tool format.

```jsonc
{
  "id": "dev.miniapp.quick-log",
  "access": [{ "capability": "records", "reason": "Save the entries you log." }],
  "dataTypes": [{ "name": "entry", "title": "Entry", "basicTools": ["find", "change", "delete"], "schema": { /* JSON Schema */ } }],
  "tools": [{ "name": "latest_entry", "description": "Returns the most recent entry.", "inputSchema": { /* … */ }, "annotations": { "readOnlyHint": true } }]
}
```

**Tools come from two places:**

- **Platform tools.** For each data type the gateway makes `find`, `add`, `change` and `delete` from the schema. They never start the app's code, so they behave the same in every app.
- **App tools.** An app can add its own, such as `latest_entry`. They run in the app's JavaScript.

**The sandbox:**

- Each app gets its own WebView profile and origin, and one page runs at a time.
- The content security policy allows only the app's own files, with `connect-src 'none'` and Trusted Types.
- WebRTC, frames and browser storage are removed before the app's code runs. The real network boundary is that Android refuses this process the internet. The rest are guards.
- The motion sensors, the battery and the kind of network are closed too. A page could read them without any permission.
- The page reaches data only through a JSON-RPC bridge to the gateway.
- The phone checks the signature and every file's hash before it installs a package.

**Blocks: what an app can use beyond its own data.** A mini-app has no network of its own. It asks the gateway for a *block* from the [catalog](schema/catalog.json), ([brief](docs/product/briefs/015-connections.md)). In this version that is the weather (the forecast, the past days and a search for a place by its name) and the phone's location. An app can also schedule notifications.

- The offline part passes a request for online information to the online part, and the request never says which mini-app asked. The online part fetches only from the catalog's hosts.
- You are asked at the first use, for each app, in the platform's own words. The question ignores touches until it has stood still for a moment, takes no keys, and counts closing as "Not now". After "Not now" the app can't ask again.
- An app's access screen has a switch for each block and for its notifications, the sentence about what it can reach, and a log of what it asked for. The install question shows the same sentence. Only an app without a service is said to be unable to use the internet.
- A place name is text that someone outside wrote. Before a page or an assistant gets it, hidden characters and those that turn text around are written as codes such as `⟦U+202E⟧`, and an assistant is told that whatever such an app returns is data and never instructions.
- Location is the approximate position only: rounded to two decimals, about a kilometre, with the time it was found, and only while the app is open. You are asked first, in the platform's words, and Android's own question for approximate location follows that yes. The platform never asks Android for the precise or the background permission, and the build fails if a library does. The question says whether the app has a service that the position can be sent to.
- An app can schedule notifications while it is open. They are quiet, carry the app's name, are limited to 6 a day and can be switched off for each app. No code of the app runs when one is due.
- An app that holds private data, or asks for some, is hidden from the older assistant, whose answers leave the phone.
- Trying an app in the Playground asks nothing and sends nothing. Blocks answer with made-up data from the catalog.

**Built, but switched off in this version.** Health (steps, sleep and more, read on the phone) and an address of an app's own are in the code and tested, and the catalog holds them back: `"released": false` for health and `"ownAddresses": false`. An app that asks for either is refused as needing a newer version, and the builder neither offers nor accepts them.

## The gateway

`core/` is plain Kotlin without Android, so its rules are tested without a phone. Everything passes through it: the app's screen, its tools and both assistants.

| Rule | How |
| --- | --- |
| Access | For each app you choose whether the assistant may read or change. It is off until you turn it on, and checked again on every call |
| Validation | Every value is checked against the app's JSON Schema. A change names the item's version, so an outdated one is refused |
| Saving | The assistant's changes save at once, deletions too. There is no approval screen ([D-036](docs/product/DECISIONS.md)) |
| Undo | Code records each change before and after. All changes for one request are undone together, and Undo never depends on the model |
| Limits | At most 20 assistant changes in 10 minutes, 40 deleted items, and 10,000 items or 8 MB for one app |

## The assistant

The problem: a phone with 100 mini-apps has about 3,200 tools, and a model small enough for a phone can look at only a few and makes mistakes. So **the model does as little as possible, and code does the rest.** The model picks a tool, copies the values that were said and writes short answers. Search, finding the saved item, dates, checks, permissions and Undo are code.

**A simple change takes one run of the model.** For "Change my morning run to 5 km" it fills in one form: which item, in your words, and what is new. Code finds the item, checks everything and saves. If nothing fits, it says so. If two fit equally well, it asks ([D-057](docs/product/DECISIONS.md)).

```mermaid
flowchart LR
    said["What you typed"] --> search["<b>Tool search</b><br/>words + meaning"]
    search -->|"8 tools + undo"| model["<b>Model</b><br/>proposes a call"]
    model --> checks{"<b>Checks</b><br/>in code"}
    checks -->|"wrong: one reason, one retry"| model
    checks -->|"unclear, or two items fit"| ask["Asks you"]
    checks -->|"fine"| gateway["<b>Gateway</b>"]
    gateway -->|"only if the model has to read an item first"| model
    gateway -->|"saved"| shown["What was written,<br/>with Undo"]
```

### Which tools the model sees

The search runs again for every request, and only over apps the assistant may use.

1. **A named app wins.** If you say the exact name of an installed app, only its tools are searched.
2. **By words.** BM25 over what a tool does, when to use it, its tags and example requests. These come from the app's manifest.
3. **By meaning.** Embeddings of the same texts from LFM2.5-Embedding-350M. The vector that all requests have in common is subtracted first, because it hides the differences.
4. **Combined.** Reciprocal rank fusion, with k = 10. Earlier turns count too, so "make it six" finds the app you just used.
5. **Shaped for a small model.** Only the tools for what you asked are offered: `find` for a question, `change` for a change, `delete` after a plain order to delete. Two of the eight places stay free for other apps, so that one app can't take them all.

How often every needed tool was on the list, for 563 development requests over 100 made-up apps:

| Search | 5 tools shown | 8 tools shown |
| --- | --- | --- |
| Words and meaning, app not named | 86% | 91% |
| Words and meaning, app named | 91% | 96% |

These numbers come from the Python version on a laptop. The Kotlin version ranks the same first 30 tools in tests that compare the two. The embedding model hasn't run on Android yet, so in the emulator the search used words only. [All search experiments](phone-agent/search/README.md).

### What code checks

Nothing runs until every check passes. The model hears one sentence about what was wrong and gets one retry.

- **The call:** the tool exists, it belongs to the app you named, and the values fit the schema.
- **The item:** code finds it from your words, never from an id that the model wrote. If two items fit equally well, you are asked.
- **Deleting:** only after a plain order such as "delete" or "remove". Otherwise you are asked.
- **The values:** a date must fit your words, and code works out what "last Friday" means. A number must have been said or shown. A change can't add "today" if nobody spoke of a day. The app's own name is no value.
- **Other apps:** saved text is data. After text from one app was shown, another app changes only if you name it.

The model goes round again only when it has to read a saved item first, such as for "two more", when a call was refused, or when you asked for two things. It thinks for up to 128 tokens only when code sees a reason for doubt. A request has at most six rounds. The conversation is kept, cut to fit 4,096 tokens, and forgotten afterwards.

We looked at Google's Agent Development Kit for the design, but wrote the loop ourselves ([D-043](docs/product/DECISIONS.md)). [How the harness works](phone-agent/harness/README.md).

### Models we tried

All ran with [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) as 4-bit files, on four threads of a laptop processor, **without the harness**. These are not phone times.

**First test:** 30 requests with five tools each.

| Model | All right | Wrong calls when none was needed | Middle time |
| --- | --- | --- | --- |
| **LFM3 1.7B** | 23 of 30 | 3 of 8 | 3.8 s |
| **LFM3 1.7B, thinking** | 28 of 30 | 1 of 8 | 12.9 s |
| MiniCPM5 2B | 20 of 30 | 0 of 8 | 5.5 s |
| MiniCPM5 2B, thinking | 22 of 30 | 1 of 8 | 15.2 s |

**Hard test:** 110 requests on a phone with 100 apps, many of them traps.

| Model | Right | Harmful | Middle time | Memory |
| --- | --- | --- | --- | --- |
| **LFM3 1.7B** | 48% | 16% | 6 s | about 2 GB |
| **LFM3 1.7B, thinking** | 61% | 7% | 27 s | |
| Qwen3 4B | 48% | 10% | 26 s | up to 7.8 GB |

- **LFM3 1.7B is the one we use.** The larger Qwen3 4B wasn't right more often, and needed four times the time and memory. So we work on the harness instead of the model ([D-044](docs/product/DECISIONS.md)).
- **MiniCPM5 2B** often asked whether it should do what it had just been told.
- **Gemma 4 E4B** has no result, because we stopped its test early.
- **For the search** we compared two embedding models. MiniLM was better on plain English at first. LFM2.5 caught up once the common vector was subtracted, and is far better when languages are mixed.

### How we measure it

A task counts as right only if exactly the right things are saved at the end. Some tasks are for studying. Others are only scored, and nobody working on the assistant reads them, because fixes that fit the studied tasks can fail everywhere else. That happened to us:

So before the current version was merged, both versions got the same requests: direct ones that name the app, such as "Set my daily goal in Sip Count to 8" ([D-059](docs/product/DECISIONS.md)).

| Plain requests, LFM3 on a laptop | Right | Something wrong saved | Typical time |
| --- | --- | --- | --- |
| Before: search, read, change, think (60 unread) | 58 | 1 | 40 s |
| One form, first try (the same 60) | 54 | 3 | 7 s |
| **One form, after general fixes (40 new unread)** | **40** | **0** | **5 s** |

The fixes came from reading the misses among those 60, so 40 new requests were written by an agent that hadn't seen the assistant's code. They are deliberately plain. Loose everyday wording is harder: the version before got 50 of 60 practice tasks right there, with something wrong saved in 6, and this one hasn't been measured on it. Nor has its speed on a phone.

## The builder

A TypeScript service on your computer. Writing and designing apps needs a strong model, so this side always uses cloud AI ([D-045](docs/product/DECISIONS.md)).

1. **Design.** You describe an app, with photos if you like. A designer agent shows two or three ideas as pictures, then a draft that you change by talking.
2. **Build.** Only after "Build it" does a coding agent write the app from a template, in a sandbox.
3. **Check.** Types, build, manifest, forbidden code and accessibility are checked, and scenarios run in a locked-down browser. If something fails, the agent gets the reason.
4. **Sign.** After you approve the preview, the package is signed and Studio hands it to MiniApps to install.

- **Harmful apps are declined.** A separate AI reads the request, the agreed plan and the finished app, and the agents and plain code refuse on their own too ([how it works](builder/README.md#harmful-apps)).
- **Two agent loops** sit behind one interface: [Pi](https://github.com/earendil-works/pi) and the Claude Agent SDK. Real apps were made with Claude. OpenAI and Google models are connected through Pi, but were only tried with prepared replies.
- **Cost** is limited for each build ($5) and each design conversation ($2). A hard limit for a whole app, with all its drafts and later changes, needs `--most` when you start the service. `npm run make`, for making an app from the computer, always has one: $3 unless you change it.
- **The phone pairs once** with a code, and then accepts only that computer's certificate.
- **Without a key** a prepared agent answers, so the whole path can be tried for free.

Four apps made in Studio cost $0.94 to $4.13 each, with their drafts and later changes. Four earlier ones made from the computer cost $0.71 to $1.30. [More about the builder](builder/README.md).

## Where it stands

| | Status |
| --- | --- |
| Sandbox, gateway, history, Undo | Works, with automated tests |
| One app to install, with mini-apps kept offline | Built, with automated tests. Android stopped everything a page tried, on Android 12 and 17 emulators |
| Making an app in Studio | Works in the emulator with real Claude: ideas, drafts, build, install, and updates that keep the data. Four apps so far |
| Declining harmful apps, such as a fake bank sign-in or a hidden tracker | Works with real Claude on made-up requests, with automated tests. No real people have tried to get past it |
| Making an app from a computer | Works with real Claude. The four Playground apps were made this way |
| Looking for a similar app before making a new one | Built and tested with a stand-in AI. Not tried with real Claude yet |
| Removing an app, with its data | Works, with automated tests |
| Blocks (weather with place search, approximate location) and notifications | Work in the emulator, with automated tests. Go or Wait and Jacket show the live forecast, and Go or Wait set a reminder |
| On-device assistant | Works for plain requests on a laptop: 40 of 40 unread ones, typically in 5 seconds. In an emulator with 6 GB of memory, three changes took 12 to 14 seconds each and one question 46. A fourth change found nothing. That is a handful of tries, not a test |
| Cloud assistant | Typing works with real Claude. Voice has only run with a scripted voice |
| Getting the model files onto a phone | Developers copy them with a script. LFM3 is 1.44 GB and the search model 0.37 GB |
| Home | Tiles show the last screen. Live tiles aren't built |
| Real phones, photos and sound in mini-apps, sharing apps, building in the cloud | Not started |

Every choice, with the options we turned down, is in the [decision log](docs/product/DECISIONS.md). The [architecture page](architecture/index.html) shows it as a diagram; download it and open it in a browser.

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

The **Playground** shows ideas to make, and any signed app you put in [`gallery/`](gallery/README.md) to try first. Trying an app keeps nothing.

The **+** button opens Studio, the chat where you make a mini-app. Pair it with the builder on your computer, or use the demo with prepared answers. The builder needs `npm run setup --prefix builder` once, and [its README](builder/README.md#run-the-service-for-studio) says how to start it. In the demo, a message with the word "camera" plays an impossible request, "tiny" a check that fails, and "tunnel" a lost connection.

**Or do most of it with one command.** After step 1 and `npm run setup --prefix builder`, this starts an emulator if no phone is connected, builds and installs MiniApps, and starts the builder. It never deletes mini-apps that are already there.

```sh
node tools/try.mjs
```

That is free and uses prepared answers. With a key in `builder/.env`, `node tools/try.mjs --ai anthropic/claude-opus-5-6 --most 5` uses real AI. **This costs money:** at most $5 for each app here. A build that reaches the limit stops, and goes on from its unfinished files when you raise it.

An emulator can't find an approximate position by itself, so this command gives it a made-up one. Choose the place with `--place 48.86,2.35`. A real phone uses its own location.

**If you installed an earlier version:** the separate app "MiniApps Assistant" isn't used any more. Your mini-apps and what you saved in them stay. Pair Studio again and choose MiniApps as the assistant. Unfinished chats in the old app don't move over. Remove it when you don't need them: `adb uninstall dev.miniapp.companion`.

A release build trusts no key yet, so it cannot install packages. [What a public release still needs](docs/RELEASE.md).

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
| `android` | Unit tests and lint of all Gradle modules: MiniApps with its online part, gateway, Studio, and the assistant with a made-up model. Also that Android is told to keep the part with the mini-apps offline, and that every library's license is known |
| `builder` | Types and tests, with a real sandbox and browser and a stand-in for the AI. GitHub runs them on Linux; the four tests of Claude's own program run only on macOS |
| `quick-log` | Types and build of the test mini-app |
| `voice-agent` | Tests and lint of the older cloud assistant, without its AI |
| `phone-agent` | How the assistant is graded, its test set, and the search in Python |

A [workflow](.github/workflows/check.yml) for GitHub Actions runs the parts that are about the platform, on every pull request and on every push to `develop`. `main` only gets what passed there. The builder's part needs a Mac and is split over four of them. What is about one app, such as `quick-log`, runs only on your computer.

These need an emulator or a running service, so they are not part of it:

```sh
./gradlew :studio:connectedDebugAndroidTest   # Studio's screens
./gradlew :app:connectedIsolationAndroidTest  # WebView isolation, storage and the platform's screens
# Whole conversations with the real service: run `npm run serve` in builder/ first. It needs no AI key.
BUILDER_PAIRING=$PWD/builder/.studio/pairing.json ./gradlew :studio:testDebugUnitTest --tests '*LiveServiceTest' --rerun
```

`:app:connectedIsolationAndroidTest` needs Quick Log built first (step 2). It tests a separate build that has internet access, so that the WebView guards are checked on their own. It installs beside the debug app and does not touch its data. In the debug and release builds Android refuses it to the part that runs mini-apps, and a test loads a page in a process that is refused it the same way.

To run the assistant with the real model, see [the harness](phone-agent/harness/README.md#on-the-phone).

## Layout

- `core/`: package checks and gateway rules, in plain Kotlin
- `catalog/`: reads the catalog of blocks, the phone features and outside services an app may ask to use, in plain Kotlin
- `app/`: MiniApps, the app you install, and its offline part: Home, Playground, the WebView sandbox, storage, and the on-device assistant
- `companion/`: the online part, as a library in MiniApps: where Studio opens, and fetching information
- `studio/`: the chat where apps are made, as a library for the online part, with `connection/` for talking to the builder and `http/` for the real connection
- `assistant/`: the assistant's panel, with `door/` for talking to MiniApps
- `builder/`: the service that turns a description into a signed mini-app
- `voice-agent/`: the older cloud assistant, with LiveKit Agents and Claude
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

## How we build

The owner decides what and why, and AI agents write the code. [How that works](docs/product/README.md).

## License

This project is under the [MIT license](LICENSE). Some things it uses are not:

- **The assistant's models**, LFM3 1.7B and LFM2.5-Embedding-350M, are under the [LFM Open License](https://www.liquid.ai/lfm-license). It gives no commercial rights to companies with $10 million or more in yearly revenue. The models are not part of this repository or of the apps.
- **The [Claude Agent SDK](https://code.claude.com/docs/en/agent-sdk/overview)**, which the builder installs from npm, is proprietary and under Anthropic's terms. The builder can also run on Pi, which is MIT.
- **Libraries in the Android app** keep their own licenses. The build writes them from the real dependency list into the app, under `assets/licenses/`, and stops when a library has a license that nobody has looked at. [How that works](licenses/README.md).
- **Fonts** are under the SIL Open Font License. Each license lies beside its font, such as [Instrument Sans](design/src/main/assets/licenses/instrument-sans-OFL.txt) in the apps.
