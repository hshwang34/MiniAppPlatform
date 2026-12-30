# Decision log

Generated from `index.html` by `export-decisions.mjs`. Edit the data there.

## D-001: The product is the platform, not a set of mini-apps

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Four app ideas were suggested. They could be built by hand or used to prove the platform.

- **Build the platform; users make the apps** (chosen): Proves the real idea, but depends on the coding agent working well
- Hand-build the example apps: Easier to polish, but doesn't show app creation

**Why:** Closet Agent, Sound Diary, Life in Pixels and Side Quest become tests of what the platform can create.

## D-002: Build for Android

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The development Mac had Xcode but no Android tools.

- **Android app in an emulator** (chosen): Real Android behavior, at the cost of a large setup and more memory use
- iPhone app that imitates Android: Tools were ready, but the Android experience would be fake
- Web mockup: Easy to share, but the weakest proof

**Why:** Shortcuts and a system-wide assistant need to be shown on Android itself.

## D-003: Create sandboxed mini-apps inside one Android app

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Generated apps need to install quickly and have limited access.

- **Sandboxed mini-apps** (chosen): Open without an Android build, but only use features the gateway offers
- A separate Android app each time: Broadest abilities, but slower builds and an install prompt each time

**Why:** Fast creation and editing matter more than unrestricted access.

## D-004: The agent writes code and a tool list

**Status:** Accepted · **Date:** 2026-12-22

**Context:** An early brief limited the agent to a structured definition. That conflicted with the goal of highly customizable apps.

- **Sandboxed code plus a manifest** (chosen): Custom interfaces and logic, but needs stronger testing and isolation
- Definition only: More predictable, but every app is a variation on lists and forms
- Code only: Flexible, but the voice agent has no dependable way to use the app

**Why:** Code gives each app freedom, while the manifest keeps voice control predictable. This replaced the definition-only idea.

## D-005: Leave sketch-to-app out for now

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The first idea was drawing a widget with a finger and turning it into a working one.

- **Voice, text, photos and chat** (chosen): Covers the main experience with less input work
- Finger sketching: Distinctive, but adds work before the platform is proven

**Why:** App creation and voice control are the bigger questions. Sketching can return later.

## D-006: Develop in the open

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The project will be public on GitHub.

- **Open source** (chosen): Others can inspect and extend it, but secrets, personal details and licenses need care from the start
- Private: Less care needed, but no public record or contributions

**Why:** Chosen by the project owner, with work pushed to a develop branch at every stage. See D-016 for the license.

## D-007: Use our own gateway, with AppFunctions as a later entry point

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The voice agent needs tools from apps that did not exist when the platform was built.

- **Own gateway and live registry** (chosen): Updates with each mini-app, but we must build permissions and undo
- AppFunctions as the core: A system standard, but needs Android 16 or later, is experimental, limits outside callers and requires function IDs declared in advance

**Why:** Tools must change whenever a mini-app changes. A few fixed AppFunctions could later let outside assistants in.

**Evidence:** [AppFunctions overview](https://developer.android.com/ai/appfunctions), [AppFunctionManager reference](https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager)

## D-008: Make the voice agent the phone's default assistant

**Status:** Accepted · **Date:** 2026-12-22

**Context:** It should be available from any part of Android.

- **Default assistant** (chosen): Uses the phone's own gesture, but replaces the current assistant and needs setup
- Floating button: Works from any screen, but is always visible and needs a special permission
- Inside the platform only: Simplest, but loses the system-wide idea

**Why:** It fits Android best. In the emulator, the corner gesture opened a test panel over Settings and Clock, and closing it returned to the same app. This has not been tried on a real phone.

**Evidence:** [VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService)

## D-009: Run mini-apps in WebView with React and Vite

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Generated code needs an interface, isolation and a controlled route to phone features.

- **WebView with our own bridge** (chosen): Per-app control, but we connect each phone feature ourselves
- Capacitor: Ready-made phone features, but we found nothing on separate permissions for several apps in one host

**Why:** Separate access for each mini-app is central to the design.

**Evidence:** [Android's bridge guidance](https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge), [Capacitor](https://github.com/ionic-team/capacitor)

## D-010: Use the Claude Agent SDK behind a replaceable interface

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The agent must write, run, inspect and repair code.

- **Claude Agent SDK** (chosen): Coding tools included, but its terms are proprietary and it needs an API key
- opencode: MIT licensed and works with several providers, but not yet tested for this job
- Our own agent loop: More control and easier provider choice, but much more work

**Why:** The original work is the platform, so we should reuse a coding loop. A small interface lets us change agents if terms or needs change.

**Evidence:** [Agent SDK overview](https://code.claude.com/docs/en/agent-sdk/overview), [Claude Code legal terms](https://code.claude.com/docs/en/legal-and-compliance)

## D-011: Use LiveKit Agents for voice

**Status:** Superseded · **Date:** 2026-12-22

**Context:** The assistant needs live speech and tool calls.

- **LiveKit Agents** (recommended): Familiar and Apache-2.0 licensed, but its turn-detection model has a separate license and fully local use takes more setup
- Pipecat: Open source, with more ready-made local speech services, but new to this project

**Why:** Prior experience lowers the risk. Superseded by D-116: LiveKit is no longer in the project.

**Evidence:** [LiveKit Agents](https://github.com/livekit/agents), [Pipecat](https://github.com/pipecat-ai/pipecat), [LiveKit calls to the phone](https://docs.livekit.io/transport/data/rpc.md)

## D-012: Start fresh instead of forking an app builder

**Status:** Proposed · **Date:** 2026-12-22

**Context:** Open-source projects cover much of this idea. Jenny is the closest: an Android agent that builds mini-apps in chat and can call their functions.

- **New project using focused libraries** (recommended): A clean fit, but more to set up
- Fork bolt.diy: MIT licensed and mature, but made for building web apps in a browser
- Fork Jenny: Already has chat-built apps, callable functions and undo, but its AGPL license conflicts with our MIT license, and app Python code runs without a real sandbox

**Why:** Jenny's license and isolation do not fit this project. In the projects we checked, we did not find a default voice assistant that uses people's generated apps, or a preview and tap before every assistant change. That does not prove none exists. We read source code but did not run these projects.

**Evidence:** [Jenny, ideas only](https://github.com/flagdizero/jenny-android-ai-agent), [bolt.diy](https://github.com/stackblitz-labs/bolt.diy), [openclaw-assistant](https://github.com/yuga-hashimoto/openclaw-assistant)

## D-013: Use cloud AI to create and on-device AI for small private tasks

**Status:** Proposed · **Date:** 2026-12-22

**Context:** On-device AI was requested, but Gemini Nano is reported not to run in the emulator.

- **Use both** (recommended): Strong coding plus private local tasks, but two kinds of model to support
- On-device only: Private and offline, but small models are unlikely to code and repair whole apps
- Cloud only: Simplest, but no offline or private AI

**Why:** A small Gemma model on the processor should work in the emulator. This is untested here.

**Evidence:** [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM), [Emulator guidance in issue 1448](https://github.com/google-ai-edge/LiteRT-LM/issues/1448)

## D-014: Use existing libraries before writing our own

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The platform spans Android, web code, voice and AI. Building every layer would be slow.

- **Maintained libraries first** (chosen): Faster and better tested, but adds dependencies, licenses and updates to manage
- Custom code throughout: Full control, but far more work and more bugs to own

**Why:** Custom work is reserved for the mini-app format, gateway and Studio flow. Each dependency is checked for license, activity and Android support.

## D-015: Use MCP's tool format inside our own app package

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Mini-apps must list their tools before they open, and store data and versions. MCP Apps already defines sandboxed interfaces that talk to a host.

- **MCP tool format in our own package** (chosen): Works with a known standard and leaves us in control of installs, data and access, but the package format is ours to maintain
- MCP Apps as the full format: Closest existing standard, but it assumes an MCP server and iframes. Tools offered by the app itself are only in its draft
- A completely custom format: Exact fit, but repeats work and makes other tools harder to connect

**Why:** The voice agent must see tools while an app is closed, so the package needs a fixed list. Following MCP's shape and messages keeps later compatibility realistic.

**Evidence:** [MCP Apps specification](https://github.com/modelcontextprotocol/ext-apps/blob/main/specification/2026-01-26/apps.mdx), [MCP Apps draft](https://github.com/modelcontextprotocol/ext-apps/blob/main/specification/draft/apps.mdx)

## D-016: License the project under MIT

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The repository is public, but others could not legally reuse it without a license.

- **MIT** (chosen): Short, familiar and permissive, but does not mention patents
- Apache 2.0: Also permissive and covers patents, but longer and asks for notices of changes

**Why:** Chosen by the project owner. GPL and AGPL code stays out so the project can remain MIT licensed. Libraries keep their own licenses.

**Evidence:** [License text](https://github.com/hshwang34/MiniAppPlatform/blob/develop/LICENSE)

## D-017: Studio is a chat with dictation. Only the master agent has live voice

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Earlier plans did not separate making a mini-app from using one. Both were described as voice experiences.

- **Text chat with dictation and photos** (chosen): Simpler and cheaper, easy to correct before sending, and leaves a record of each change, but is not hands-free
- Live voice agent in Studio too: Hands-free, but adds cost and delay, and spoken back-and-forth suits visual editing poorly

**Why:** Building is visual and iterative, so chat fits it. Live conversation belongs to the master agent, which uses finished mini-apps from anywhere on the phone. LiveKit is therefore needed only for the master agent.

## D-018: Let the gateway provide basic data tools for every mini-app

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Most mini-apps need to add, find, change and delete saved items. Today each app's own code would provide those tools, which means starting a hidden web page when the app is closed.

- **Basic tools from the gateway, custom tools from app code** (chosen): Common requests are faster and more dependable, but there are two ways for a tool to run
- All tools run in the app's code: One path to build and test, but simple requests depend on starting a hidden page
- Only basic data tools: Simplest and most predictable, but too limited for capable apps

**Why:** An app already declares its data types, so the gateway can offer these actions without running generated code. Custom tools still cover everything else. This would follow stage 1.

**Evidence:** [Jenny, ideas only](https://github.com/flagdizero/jenny-android-ai-agent)

## D-019: Send all mini-app web traffic to a dead end

**Status:** Proposed · **Date:** 2026-12-22

**Context:** Page rules and WebView's own network switch did not stop connection hints, a browser feature that connects to a site early. A hostile test app reached a test server this way.

- **Point every WebView at a closed proxy** (recommended): Covers normal web traffic with an Android library feature, but it applies to every web page in the app
- Rely on the missing internet permission: Already blocks everything today, but that ends when the platform needs the internet
- Filter hints out of each page: Easy to miss a variant

**Why:** Two layers are safer than one. Live voice will need a stronger separation, because WebRTC is still blocked only by a script.

## D-020: Run one mini-app page at a time

**Status:** Proposed · **Date:** 2026-12-22

**Context:** A script in an endless loop kept running after its page closed. Ending the process that runs it is the only reliable way to stop it, and pages can share that process.

- **One page at a time, and end its process on close** (recommended): Runaway code always stops, but a tool call pauses the mini-app on screen
- Let pages run side by side: Smoother, but one broken app can slow or stop the others

**Why:** Safety first for generated code. The basic data tools in D-018 need no page, so most requests will not pause anything.

## D-021: Approve only what was shown in full

**Status:** Proposed · **Date:** 2026-12-22

**Context:** A mini-app writes the values that the person approves, so it could hide or disguise a change.

- **The platform draws the preview, limits its size and requires reaching the end** (recommended): Hard to mislead, but long changes take more effort and very large ones are refused
- Shorten long previews: Quicker to read, but it can hide what matters
- Let the mini-app draw its own preview: Looks nicer, but cannot be trusted

**Why:** Confirmation is the main protection between the assistant and saved data. Deletions come first, and hidden characters are made visible.

## D-022: Use Blue pencil as the design direction

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The platform needs one look for making apps, trusting them and approving what the assistant wants to change. Three directions were drawn with the same eight screens.

- **Blue pencil: anything undecided is drawn in blue and turns solid when approved** (chosen): One rule covers sketches, builds and assistant changes, but blue can't be used for anything else
- Plain words: the screen is a sentence with words you can tap: Strong for voice and approvals, but harder to scan and translate
- Clear case: every app has a see-through back showing its data and access: Strong for trust, but harder to keep fast and readable

**Why:** It makes approval easy to see and leaves mini-apps free to look different. Exact colors, sizes and timings stay a draft until tried on a real phone.

## D-023: The platform draws every preview and approval

**Status:** Accepted · **Date:** 2026-12-22

**Context:** A mini-app that draws its own approval could show one thing and save another.

- **Always drawn by the platform** (chosen): Can't be faked, but approvals look the same in every mini-app
- Drawn by the mini-app: Fits the app's style, but can't be trusted

**Why:** Approval is the main protection for saved data. D-021 covers how much must be shown.

## D-024: Studio offers two or three layouts before building

**Status:** Accepted · **Date:** 2026-12-22

**Context:** A person often knows what they want only after seeing options, and a full build takes minutes and costs money.

- **Two or three different layouts first** (chosen): Catches a wrong layout before any code is written, but adds a step
- Build straight away: Faster when the first guess is right, costly when it is wrong

**Why:** Choosing between pictures is easier than describing a layout. In stage 2, which has no Studio yet, the agent still starts straight away.

## D-025: A failed check asks for one decision

**Status:** Accepted · **Date:** 2026-12-22

**Context:** When a build can't pass its checks, a list of errors means little to someone who doesn't code.

- **One question with at most two fixes** (chosen): Easy to act on, but hides detail behind a link
- Show every error: Complete, but only useful to developers

**Why:** The last working version always stays usable, so nobody has to rush.

## D-026: Mini-apps start with the platform's look and can change it

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Mini-apps should look good by default and still be able to look like nothing else.

- **Default look, free to change, accessibility checks required** (chosen): Creative freedom with a floor, but some designs will be refused
- One fixed look: Consistent, but every app feels the same
- No default: Most freedom, but uneven quality

**Why:** Customizing is the point of the product, and readable text and usable controls are not optional.

## D-027: Use Instrument Sans in the platform

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The platform needs a typeface that is open source, readable at small sizes and can be bundled for offline use.

- **Instrument Sans** (chosen): Open license and its own character, but adds a font file and needs fallbacks for other alphabets
- Android's default font: No extra file, but no identity

**Why:** It carries the Blue pencil design with one family. Other languages are still untested.

## D-028: Ignore Android's wallpaper colors in the platform

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Android can tint apps to match the wallpaper. In Blue pencil, blue has a meaning.

- **Fixed platform colors** (chosen): Blue always means a draft, but the platform ignores a personal setting
- Follow the wallpaper: Feels more personal, but a blue wallpaper would make everything look undecided

**Why:** Approvals must be unmistakable. Light and dark mode still follow the phone.

## D-029: A save must survive a power loss

**Status:** Proposed · **Date:** 2026-12-22

**Context:** The database's usual setting confirms a save before it has reached storage. In a test, cutting the emulator's power four seconds after a save lost the entry.

- **Wait for storage on every save** (recommended): Saved means saved, at the cost of a slightly slower save
- Keep the usual setting: Faster, but the last few saves can vanish

**Why:** People save one thing at a time here, so the extra wait is not noticeable, and losing a diary entry is.

## D-030: Changing or deleting an item by assistant also needs read access

**Status:** Proposed · **Date:** 2026-12-22

**Context:** Read and change access are separate switches. With only change access, the answers could be used to guess what an item holds.

- **Need both switches** (recommended): No guessing, but one more switch to turn on
- Need only change access: Simpler, but leaks saved values

**Why:** An item has to be found before it can be changed, so nothing useful is lost. Adding still needs only change access.

## D-031: One tool for each action

**Status:** Proposed · **Date:** 2026-12-22

**Context:** A mini-app can bring its own tool for something the platform already offers, such as adding an entry. Two similar tools confuse people and the voice agent.

- **The mini-app leaves out the basic tool that it replaces** (recommended): One clear choice, but it relies on the coding agent to follow the rule
- Offer both: Nothing to configure, but easy to pick the wrong one

**Why:** Every tool also says whether the platform or the mini-app provides it.

## D-032: A mini-app can allow only one item per value

**Status:** Proposed · **Date:** 2026-12-22

**Context:** The assistant added a second entry for a day that already had one, and the first was hidden. A year of moods needs one entry per day.

- **The app names the fields that must be unique and the gateway checks them** (recommended): Works for touch, tools and voice, at the cost of one more rule in the format
- Each app checks for itself: Nothing to add, but the basic tools go around it

**Why:** The gateway is the only place that sees every save.

## D-033: Keep the internet in a second Android app

**Status:** Superseded · **Date:** 2026-12-22

**Context:** Voice and Studio need internet access, and today mini-apps are blocked because the platform has none.

- **A companion app with internet and microphone, joined to the platform by signature** (recommended): Android keeps blocking mini-apps, but there are two apps to install
- One app that denies internet to the mini-app process: Only one app to install, but the block sits inside the process it protects
- One app, with mini-app traffic blocked by our own code: Simpler to install, but one mistake could let a mini-app send saved data out

**Why:** In two emulator runs, nothing a mini-app page tried got out with a separate app, even with our own guards removed: web requests, WebRTC, media or DNS. A second process in one app leaked everything. One app that denies internet to a single process also held, and stays the second choice, but Android's kernel would still allow that app. Superseded by D-096: the owner wants one app to install.

## D-034: Pair the phone with the builder through an encrypted connection

**Status:** Proposed · **Date:** 2026-12-22

**Context:** The phone sends its pairing code, words and photos to the builder on the person's computer. Another app on the phone could take over that address.

- **Encrypted, and the phone remembers the computer's certificate** (recommended): The person types a code once. Anything else that answers is refused before the phone sends anything
- A check first, then a plain connection: Simpler, but in a test another app could take over after the check and collect the code
- Sign every request: Protects the code, but leaves words and photos readable, and is more code on both sides

**Why:** In a test script, the plain version gave the code away in two different ways. The encrypted version refused an impostor before it received anything. Not tried on Android yet.

**Evidence:** [Studio contract, Pairing](https://github.com/hshwang34/MiniAppPlatform/tree/develop/builder/contract/studio-api)

## D-035: Add a gallery of mini-apps to start from, before moving the builder to the cloud

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Studio starts with an empty text box, and people may not know what to ask for. The builder also runs on the person's computer for now, which is a prototype shortcut.

- **Gallery first, then a cloud builder** (chosen): Smaller job, works with today's builder and shows what is possible from the first screen
- Cloud builder first: Makes apps with only a phone, but needs accounts, hosting, storage and a decision on who pays for the AI
- Only the text box: Nothing to build, but a harder start for new people

**Why:** The owner chose this on 2026-12-22. Each gallery app is made through the platform. People get their own copy with its own data, and each card says what the assistant can do with the app. No copies of well-known apps.

## D-036: Save every assistant change at once, and make undo easy

**Status:** Accepted · **Date:** 2026-12-22

**Context:** Every change by the assistant opened an approval screen. Asking for something small, such as setting today's mood, took over the screen and needed a tap.

- **Save every change at once, with easy undo** (chosen): Fast and works in the background, but a mistake, even a deletion, is saved until the person undoes it
- Save simple changes, ask before deletions and several items: Catches the bigger mistakes first, but still interrupts
- Ask before every change: Safest, but slow, and it interrupts whatever is on screen

**Why:** The owner decided on 2026-12-22 that the assistant should just make the change it was asked for, deletions included, because the last task is easy to undo. Undo therefore has to cover a whole request, by voice, from a notice or from the history. App access stays off until the person turns it on, and a limit stops the assistant after many changes in a short time. For assistant changes this replaces the approvals in D-021 and D-023. Installing an app and giving access still ask. Built on 2026-12-23, and tried by typing with real Claude in the emulator.

## D-037: Use the Board as the homepage

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The homepage was a plain grid of equal cards. The owner compared different homepages on 2026-12-22.

- **Board** (chosen): Tiles of different sizes, one per app, that the person can arrange. Tiles stay plain until apps can supply pictures
- A blank page to write the next idea on, with apps below: Puts making first, but gives your own apps less room
- Plain grid of equal cards: Already built, but every app looks the same

**Why:** The owner chose the Board on 2026-12-22 and wants people to change it by pressing a tile, which comes later. Each app's place and size is saved from the start. New apps go to the end, so that nothing moves by itself. Still open: how an app supplies its tile picture, and how an app that is still being made appears.

## D-038: Use the Drawer layout for the gallery

**Status:** Accepted · **Date:** 2026-12-22

**Context:** The gallery (D-035) needed a layout. Two were drawn with the same eight apps.

- **Drawer: pictures in a two-column grid, with the text box always at the top** (chosen): You see what an app is before reading, but past about twenty apps it needs groups or search
- Index: one list in large type: Calm and has room for many apps, but shows mostly names that people don't know yet

**Why:** The owner chose this on 2026-12-22.

## D-039: Let each app make its own widget, and run each one in its own process

**Status:** Proposed · **Date:** 2026-12-22

**Context:** The owner wants each tile on the Board to be a real widget: made with the app, always showing its current state, and later something to touch. By default Android runs all of our web pages in one process. In a test, one widget in an endless loop froze four, and stopping it closed all four.

- **A process for each widget, with a limit on how many run at once** (recommended): A broken widget can't affect the others, and touch works. Each one used about 78 MB, so the rest show their last picture
- Run one widget at a time and show the results: Uses the least memory, but only the widget being drawn is live
- The app describes a picture and the platform draws it: Runs no app code on the homepage, but apps can only use shapes the platform knows
- All widgets in one process: Uses the least memory for live widgets, but one broken widget stops them all

**Why:** On 2026-12-22 the owner asked for widgets made by the app that match its state, and said that no widget may affect another. Those two points are decided. The way to do it is proposed and passed a first test in the emulator, whose numbers may differ on a phone. At most four widgets run at once, and none while a mini-app is open. If accepted, it changes D-020: a mini-app page still runs alone, but widgets may run beside each other. The details are in docs/product/plans/008-widgets.md. On 2026-12-24 D-060 was recommended instead for how widgets run. This stays as the fallback.

## D-040: Try LFM3 1.7B first for the assistant on the phone, with MiniCPM5 2B as the backup

**Status:** Accepted · **Date:** 2026-12-23

**Context:** The assistant should work with a small model on the phone, inside an agent loop of our own. With 100 apps there may be 2,000 tools. The model has to pick the right one from a few, fill it in, and do nothing when none fits.

- **LFM3 1.7B first, MiniCPM5 2B as the backup** (chosen): The two highest published tool scores of the models we compared (71 and 63 to 67 on BFCL v4). LFM3 is trained to search for tools. Both need about 2 GB of memory
- Only models with an open license, so MiniCPM5 2B first: Nobody is excluded, but it lists only English and Chinese, and has no training for searching tools that we know of
- Gemma 4 E2B: Needs the least memory, about 1.7 GB, but in an outside study it acted on 87% of the requests that it should have refused
- Qwen3.5 2B: Open license, but a lower tool score (44) and about 3.2 GB of memory

**Why:** The owner chose these two candidates on 2026-12-23, after a comparison of published results. Most scores come from the makers of the models, and an outside, partial run of the same test gave LFM3 54. In our own first test of 30 requests, on a laptop, LFM3 got 23 right and 28 with thinking, and MiniCPM5 got 20 and 22. Thinking took about three times as long. A larger test comes next, and nothing has run on a phone yet. LFM3 has a license of its own that excludes commercial use by companies with 10 million dollars or more in yearly revenue. So the model stays a separate download that can be replaced, and is never part of this repository.

**Evidence:** [LFM3 1.7B](https://huggingface.co/LiquidAI/LFM3-1.7B), [Outside test of LFM3](https://huggingface.co/fabriciocarraro/LFM3-1.7B-BR), [MiniCPM5 2B](https://huggingface.co/openbmb/MiniCPM5-2B), [Study of small models in a home](https://arxiv.org/abs/2610.09021), [Study of choosing among 70 tools](https://arxiv.org/abs/2609.18672)

## D-041: When two apps fit a request, use the likelier one and offer Undo

**Status:** Accepted · **Date:** 2026-12-23

**Context:** On a phone with many apps, some requests fit two of them. "Slept seven hours last night" fits a sleep app, and also an app for resting the eyes that keeps sleep as well. The assistant can ask, or decide by itself.

- **Use the likelier app, and ask only when it is a real tie** (chosen): Fewer questions, and it fits saving at once with an easy undo. Now and then something lands in the wrong app, so the answer has to name the app
- Always ask: Nothing lands in the wrong app, but it interrupts often on a phone with many apps

**Why:** The owner chose this on 2026-12-23. An app is likelier when its main purpose fits, while the other app keeps such a thing only on the side. When both fit equally, the assistant asks before it saves. To answer a question it may look in both, because looking changes nothing. How the assistant tells the two cases apart is still open.

## D-042: Undo is made by code for every change, and never depends on the model

**Status:** Accepted · **Date:** 2026-12-23

**Context:** The assistant runs on a small model on the phone. It makes mistakes, and it can't be trusted to know when it is wrong.

- **Code shows Undo after every change that the assistant saves** (chosen): Every change can be taken back, also when the model is sure and wrong. Somebody still has to notice a wrong change
- Ask "Save this?" first when the model is unsure: Fewer unwanted entries, but it relies on the model to judge itself, and it interrupts

**Why:** The owner chose this on 2026-12-23. The gateway already keeps a receipt of each change, and the notice with Undo is made from that receipt and names the app. The model isn't asked how sure it is. The same holds for the rest of the harness: what code can do isn't left to the model.

## D-043: We build the assistant's harness ourselves, with Google's ADK as a model for the design

**Status:** Accepted · **Date:** 2026-12-23

**Context:** Ready-made agent frameworks exist for small models on a phone. The best fit is Google's Agent Development Kit for Kotlin, which uses the same LiteRT-LM runtime.

- **Our own small harness, with ideas from ADK** (chosen): Little code, made for a small model, and the owner learns how it works. We maintain it ourselves
- ADK as a dependency: The loop, retries and storage are ready. It has no setting for thinking, wasn't tried with LFM3, and its retry shows the model the failed call again
- JetBrains Koog: Good graphs and tests. Its LiteRT part is a beta and seems to be for Android only

**Why:** The owner chose this on 2026-12-23. No framework solves the mistakes of a small model, such as wrong dates, values that nobody said, or acting on a remark. That is the part we have to build in any case. Tools that differ for each request, code that can stop a call, and hard limits come from ADK's design. No code was copied.

## D-044: Stay with LFM3 1.7B for the assistant, and improve the harness instead

**Status:** Accepted · **Date:** 2026-12-23

**Context:** Qwen3 4B was tried on the same 110 hard requests as LFM3, on a laptop and without the harness.

- **LFM3 1.7B** (chosen): 48% right, 16% harmful, about 6 seconds a request. With thinking 61% right and 7% harmful, but 27 seconds
- Qwen3 4B: 48% right, 10% harmful, about 26 seconds. It asks more often. It took up to 7.8 GB of memory in this test
- Gemma 4 E4B: Its test was stopped early

**Why:** The owner chose this on 2026-12-23. The larger model didn't get more right and is about four times slower. The harness takes any model, so this can be changed later.

## D-045: Design and build apps with cloud AI, never with on-device AI

**Status:** Accepted · **Date:** 2026-12-23

**Context:** The project has two kinds of agents: one designs and builds the mini-apps, the other uses the finished ones. Work on small on-device models could be mistaken for a plan for both.

- **Cloud AI for design and building, on-device AI only for the assistant** (chosen): Strong design and coding, but making or changing an app needs a connection and costs money
- On-device AI for both: Private and offline, but small models are unlikely to design, write and repair whole apps

**Why:** The owner chose this on 2026-12-23. It settles the first half of D-013. The assistant stays on the device, as in D-044.

## D-046: The assistant remembers one conversation, and no lasting facts about people yet

**Status:** Accepted · **Date:** 2026-12-23

**Context:** A small model can follow "make that two instead" only if it still has what was said and found before.

- **Only the current conversation** (chosen): Follow-up requests work, and nothing about the person is kept. It can't learn preferences
- Lasting facts too: More personal, but wrong facts stay, and people need a place to see and delete them

**Why:** The owner said not yet to lasting facts on 2026-12-23. The conversation is also forgotten when an app's data may no longer be read.

## D-047: Find tools by words and meaning together, with search words in each app

**Status:** Proposed · **Date:** 2026-12-24

**Context:** A phone with many apps can have 2,000 tools, and the model can only look at a few.

- **Words and a small embedding model together, eight tools shown, and search words written with each app** (recommended): The search runs on the phone. Each app has to bring its search words, and the platform has to limit them
- Pick the app first, then its tools: Fewer steps to compare, but a wrong app can't be repaired
- Words only: No second model to load, but it misses requests that use other words

**Why:** It put the right tools forward more often in our tests of 100 apps. Without the embedding model it still works, by words only. Two of the eight places stay free for other apps, so that one app can't take them all.

## D-048: The assistant on the phone runs in the platform app, which has no internet

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The assistant reads what people saved. The panel it is opened from belongs to the online companion app.

- **Model and harness in the platform app** (recommended): Saved items never pass through an online app. The companion gets the answer and the Undo notice only. The platform app gets about 19 MB larger for each processor type
- In the companion app: Next to the panel, but everything the model reads would sit in an app with internet access

**Why:** Android itself keeps the platform app offline. Since D-116 the panel is there too, and no other assistant can be chosen.

## D-049: Judge the assistant by whole tasks that name the app, and keep some that nobody reads

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Good scores on requests that we studied say little about new ones: once it was 26 of 27 against 17 of 27.

- **Whole tasks, scored by what is saved at the end, with a group that only gives a number** (recommended): Shows whether it really works, but a miss in the unread group can't be looked at
- Score each tool call: Easier to look into, but a right call can still end in a wrong result

**Why:** Fixes have to come from the practice group and be general rules. The owner wants most requests to name the app, as people do when apps overlap.

## D-050: Design an app in a conversation with pictures, and build only after Build it

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Studio wrote a text plan and built at once, so people first saw their app after the expensive part.

- **Three ideas, then drafts that can be changed, then a check, then the build** (recommended): People see and correct the app for a few cents before the build. More steps before the first real app
- Plan and build at once: Quicker, but a misunderstanding costs a whole build

**Why:** Four apps were made this way on 2026-12-24. The design took 9 to 38 cents each, the build 62 to 92 cents. Drafts reach the phone as pictures and plain words, never as code.

## D-051: One hard cost limit for each app

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Designing, building and later changes all cost money, and a repair can go on for long.

- **One limit for the whole app, with all its versions** (recommended): Nobody pays more than they agreed to, but a build can stop shortly before it is done
- A limit for each build: A build is less likely to stop, but changes add up without anyone noticing

**Why:** The limit is $3 unless the person says otherwise. The first four apps cost $0.71 to $1.30.

## D-052: The first apps in the gallery are made through the platform itself

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The gallery needs apps that really work, and nothing in it may be pretended.

- **Four apps designed and built by the platform from one description each** (recommended): Shows what people can expect. They have the same limits as everybody's apps
- Apps made by hand: More polished, but it would promise more than the platform can do

**Why:** Year wall, Side quest, Wardrobe and Sounds passed their checks in the first build. Year wall was then changed once in the same way.

## D-053: Changed search words or a new name turn the assistant's access off until the person allows it again

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Search words and the name of an app decide which requests reach it. An update could change them without anyone noticing.

- **Treat them like a changed tool** (recommended): An update can't quietly pull in requests meant for another app. But every update that only improves the words makes the person allow the assistant again
- Leave them out of the comparison: Fewer questions after an update, but what the person tells one app could end up in another

**Why:** A security check of the code found it. Nothing could leave the phone, because apps have no internet, but it could land in the wrong app.

## D-054: Show the written values after every change by the assistant

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The assistant's model is small and sometimes writes a wrong value. The message only named the item, so a wrong name in it stayed hidden.

- **Name each value that was written, with Undo below** (recommended): Mistakes can be seen and taken back at once. The message is a few lines longer
- Name only the item: Shorter, but hides exactly what goes wrong
- Ask before every change: Safe, but the owner decided against it, because small requests took too long

**Why:** Trying it by hand showed it: it saved "I" as the person who had borrowed a tent, and the message looked right.

## D-055: An app's tile shows its last screen only while nothing has changed since

**Status:** Superseded · **Date:** 2026-12-24

**Context:** Home should show what is in each app. Live widgets (D-039) aren't built.

- **The last screen, until something is saved elsewhere** (recommended): Looks alive today and never shows old data. After a change by the assistant the tile is plain until the app is opened
- Always the last screen: Simple, but can show something that isn't true any more
- Wait for live widgets: The better end state, but Home stays plain until then

**Why:** It was a step before live widgets. On 2026-12-24 the owner turned it down: a tile has to show the app's real current state. D-060 replaces it. Until widgets are built, the app still works as described here.

## D-056: Leave out values that nobody said when something saved is changed

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The small model filled in today as the day something came back, though nobody had said that it did. It also wrote "I" where a name had been said.

- **Code leaves out such a day, and asks the model again when it wrote "I" and a name is missing** (recommended): No extra tap. It covers only these two mistakes, and a day that was meant but not said can be lost
- Ask before each change of something saved: Safer, but one more tap every time
- Only show the values, with Undo: Nothing is lost, but every mistake has to be noticed

**Why:** Showing a wrong value isn't enough if code can tell that nobody said it.

## D-057: One model run for a simple change, and code does the rest

**Status:** Accepted · **Date:** 2026-12-24

**Context:** A change takes about four model runs and 58 seconds on a laptop: find the item, propose the change, think again.

- **The model fills in one form with the item in the person's words, and code finds it, checks and saves** (chosen): Fewer runs and fewer chances for mistakes, but the model no longer sees the item first. The slower way stays for an app's own tools and values that depend on the old one
- Keep the steps and only shorten them: Less to build, but a run takes about 16 seconds however short its answer is
- A larger model: Qwen3 4B was not more often right, and four times slower

**Why:** The owner approved it with brief 016. The rule was that no more wrong things may be saved than before. The first try failed it on 60 unread requests: 54 right and 3 wrong saves, against 58 and 1. After general fixes it got 40 of 40 new unread requests right with nothing wrong saved, typically in 5 seconds and not 40.

## D-058: Ask before an unclear deletion, and before saving a remark that names no app

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Changes are saved at once (D-036). But the model can pick a deletion that nobody asked for, or save small talk.

- **Ask only when no word for deleting was said, or when nothing points to an app** (chosen): Clear requests are still saved at once. Some real requests in unusual words get a question
- Save at once, with Undo: Never interrupts, but the person has to notice every mistake
- Ask before every deletion and addition: Safest, but goes against saving at once

**Why:** The owner approved it with brief 016. It is a small exception to D-036 for requests that are not clear.

## D-059: Measure the assistant with clear, direct requests that name the app

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Requests can be tested in many wordings, from direct commands to hints, small talk and sentences that fit two items.

- **Only direct requests that name the app and say what is wanted** (chosen): Shows whether the basics work every time. It says nothing about people who speak less clearly
- Tricky and ambiguous requests too: Finds more holes, but the scores are about cases that the owner doesn't expect

**Why:** The owner decided it: the assumption is that the person says explicitly what they want. The form is the action and the app's name in either order, or now and then a very clear action without the name.

## D-060: Every app's tile is a widget, drawn again each time something changes

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The owner wants every app to have a widget: a simpler version of the app that always shows its real state, and opens the app when tapped. Keeping widgets running took about 78 MB each in the emulator. Everything an app saves goes through the gateway, so the platform knows when a picture is out of date.

- **One hidden page draws each widget when its data changes, and the tile shows the picture** (recommended): Looks exactly like the app, needs almost no memory at rest and has room for many apps. It can't be touched or move by itself, so a countdown stands still, and it still has to be proven on a phone
- The app describes a picture and the platform draws it: Light and safe, but apps can only use shapes the platform knows, and the widget can disagree with the app
- Keep each widget running (D-039): Can be touched and move, but memory allows about four

**Why:** That every app has a widget and that it is accurate is the owner's decision of 2026-12-24. How it runs is proposed. A prototype with 16 demo apps worked in the emulator: about 0.2 seconds for each tile, 0.9 to 1.2 seconds from a single change to its new tile, 160 to 190 MB while drawing and nothing at rest. A stuck widget didn't stop another. It has not been tried on a phone. The widget is the same drawing the app shows on its own first screen, so the two can't disagree. The details and what to test first are in docs/product/plans/008-widgets.md.

**Evidence:** [Apple: Keeping a widget up to date](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date), [Chromium: WebView renderer processes](https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/renderer/README.md)

## D-061: Keep the Playground's apps in a server database, and search them by meaning and by words

**Status:** Accepted · **Date:** 2026-12-24

**Context:** The Playground was a folder inside the app. Nobody could add to it, and its search compared words only.

- **Postgres on Supabase, with embeddings and a word search together** (chosen): One service for apps, vectors, files and later accounts, and plain Postgres can be moved. It needs a server, and the free plan pauses after a quiet week
- A separate vector database: Made for millions of vectors, but a second database for a size we are far from
- The assistant's search on the phone: Works offline, but each phone would need every app of the store

**Why:** The owner chose this on 2026-12-24. The Playground is how people discover apps, so it belongs on the server. The model on the phone has no part in it.

**Evidence:** [Brief 014](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/014-playground-search-and-remix.md)

## D-062: Describe every app and every wish in one short form, and embed only that

**Status:** Accepted · **Date:** 2026-12-24

**Context:** People write "plants", and authors write slogans. Embedding a whole card also blurs what is compared.

- **Three lines (purpose, action, what it keeps), with search words for the word search only** (chosen): Like is compared with like. In a small test the right app came first for 24 of 24 requests. Each wish has to be rewritten first, which the designer does
- The whole card: Nothing to leave out, but the right app led by less
- The author's own sentence: No extra work, but it found 7 to 9 of 24

**Why:** The owner asked for one standard and for embedding only a part, and approved the form on 2026-12-24.

## D-063: Look for similar apps before drawing, and offer to remix them

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Someone can pay for a new app that exists already.

- **The designer checks first and offers at most two: use it, remix it or start fresh** (chosen): Saves a build and never blocks a new idea. A wrong suggestion costs a moment
- Search only in the Playground: Nothing to build, but people who start with a wish never look there
- Refuse copies: A tidy store, but it stops people from making their own

**Why:** The owner chose this on 2026-12-24. An app's creator decides whether it may be remixed, and that is on by default.

## D-064: Only we add apps to the Playground at first

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Apps from everybody need accounts, a review, reports and a way to take an app down.

- **Only us, with a command** (chosen): Safe to start with, but the store grows slowly
- Everybody: More apps, but strangers' apps would reach people without a review

**Why:** The owner chose this on 2026-12-24.

## D-065: Try the embedding model built into Supabase first

**Status:** Accepted · **Date:** 2026-12-24

**Context:** A person's wish, rewritten in the form of a card, is sent to the embedding model.

- **Supabase's own gte-small, and Voyage only if it falls short** (chosen): No further company sees the wish. It is made for English, and so are the cards
- Voyage from the start: Probably better, but one more company and key

**Why:** The owner chose this on 2026-12-24. In a test with 150 made-up apps it put the right one first for 20 of 20 requests, so Voyage isn't needed.

**Evidence:** [Supabase semantic search](https://supabase.com/docs/guides/ai/semantic-search)

## D-066: Every build also makes the app's listing

**Status:** Proposed · **Date:** 2026-12-24

**Context:** An app without a card, a tagline and pictures can't be shown or found. They were written by hand or in a second AI call.

- **The builder writes the listing in the same run, and code checks it** (recommended): No extra AI call, and each request to the assistant is checked against a real tool. A few more things can fail, so an app that works is kept even if only its listing doesn't
- A separate step after the build: Can't disturb the build, but costs another call and can be forgotten
- The person writes it: In their own words, but it is work, and private details could get into the Playground

**Why:** The owner asked on 2026-12-24 that the builder produces everything an app needs. How it does that was chosen by the delegated lead. The person's own words are never used in a listing.

## D-067: The agreed look wins over the usual rules for light and dark

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The checks refused apps whose agreed picture had one look for both light and dark.

- **Keep the agreed look, and still require readable text, field edges and touch sizes** (recommended): People get what they agreed to. Such an app stays light at night
- Always require a dark look: The same rule for every app, but it changes what was agreed or fails the build

**Why:** Chosen by the delegated lead. A picture that someone said yes to is a promise.

## D-068: Removing an app deletes everything it saved, after one question

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Apps could be added but never removed.

- **Ask once, then delete the app, its data, its history and the assistant's access** (recommended): Clear, and nothing stays behind. It can't be undone
- Keep the data for some days: A mistake can be repaired, but data stays after someone asked for it to be gone
- Only hide the app: Easy to take back, but it isn't removing

**Why:** Chosen by the delegated lead. It is the one step without Undo, so the question names the app and says so.

## D-069: After an app is added, lead to the assistant's access

**Status:** Proposed · **Date:** 2026-12-24

**Context:** A new app can't be used by the assistant until the person allows it, and nothing said so.

- **Show it once, with a button to choose** (recommended): The person decides at the moment they care. One more thing to read after adding
- Allow it by itself: Works at once, but nobody agreed to it
- Leave it in the settings: Quiet, but people think that the assistant is broken

**Why:** Chosen by the delegated lead. Access stays off until the person turns it on.

## D-070: Listed services go through the companion app, from a catalog the platform owns, called under the project's public repository address

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Mini-apps are offline, so somebody else has to fetch the weather for them.

- **Listed services go through the companion app, from a catalog the platform owns, called under the project's public repository address** (chosen): Generated code never picks a destination, and Android keeps it offline. It works with the computer off
- The paired computer as the fetcher: Considered and not chosen
- Internet in the platform app: Considered and not chosen
- Only services free for commercial use: Considered and not chosen

**Why:** Generated code never picks a destination, and Android keeps it offline. It works with the computer off

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-071: Release 1 is the base with notifications, location, health reading, eleven listed services and other web services

**Status:** Proposed · **Date:** 2026-12-24

**Context:** The first plan was narrow. The owner asked for health, location and internet services.

- **Release 1 is the base with notifications, location, health reading, eleven listed services and other web services** (recommended): The owner asked for experiences around health, location and the internet. Photos need a file store first
- The narrow first draft: reminders, weather and rates: Considered and not chosen
- Everything at once: Considered and not chosen

**Why:** The owner asked for experiences around health, location and the internet. Photos need a file store first

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-072: Blocks are items in access, in manifest format 2

**Status:** Proposed · **Date:** 2026-12-24

**Context:** An app must say what it wants to use before a person adds it.

- **Blocks are items in access, in manifest format 2** (recommended): access is already what the person agrees to and what an update is compared by
- A separate list beside access: Considered and not chosen
- Stretching format 1: Considered and not chosen

**Why:** access is already what the person agrees to and what an update is compared by

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-073: A block asks at first use, for each app, on the visible screen

**Status:** Proposed · **Date:** 2026-12-24

**Context:** People agree without reading when everything is asked at once.

- **A block asks at first use, for each app, on the visible screen** (recommended): "Not now" stays until the person switches it on. Notifications are not asked for (D-087)
- Allow everything when the app is added: Considered and not chosen
- Let apps ask again: Considered and not chosen

**Why:** It follows Android's habit, and an app can't nag

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-074: A tool in the hidden page gets saved data only

**Status:** Proposed · **Date:** 2026-12-24

**Context:** An assistant runs an app's tools in a page nobody sees.

- **A tool in the hidden page gets saved data only** (recommended): The assistant then has no way to send anything out
- Let read-only tools fetch or read the phone: Considered and not chosen

**Why:** The assistant then has no way to send anything out

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-075: What can't be undone outside the phone is shown in full and confirmed first

**Status:** Proposed · **Date:** 2026-12-24

**Context:** A sent message has no Undo.

- **What can't be undone outside the phone is shown in full and confirmed first** (recommended): D-036 rests on Undo. Where there is none, D-021 applies again
- Send at once, as D-036 does for saved changes: Considered and not chosen

**Why:** D-036 rests on Undo. Where there is none, D-021 applies again

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-076: Weather, air and places come from Open-Meteo, behind one class each

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Weather and place search need a service without an account.

- **Weather, air and places come from Open-Meteo, behind one class each** (recommended): No key and no account. Replaced if the project earns money
- MET Norway: Considered and not chosen
- A paid plan now: Considered and not chosen

**Why:** No key and no account. Replaced if the project earns money

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-077: Mini-app code never runs in the background

**Status:** Proposed · **Date:** 2026-12-24

**Context:** A reminder has to come while the app is closed.

- **Mini-app code never runs in the background** (recommended): A notification is fixed words that the platform shows
- Run the app's code at the notification's time: Considered and not chosen

**Why:** It keeps one page at a time (D-020) and can't be used to work unseen

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-078: Every operation has a stand-in

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Checks must be free and repeatable, and the builder works with a cloud AI.

- **Every operation has a stand-in** (recommended): Checks never go live, and the builder and its cloud AI see only made-up values or the shape of an answer
- Record live answers during a build: Considered and not chosen

**Why:** Checks stay free and repeatable, and no health value, position or stranger's text reaches the builder

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-079: An update asks only for what is new, and keeps the other grants

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Asking again for everything teaches people to stop reading.

- **An update asks only for what is new, and keeps the other grants** (recommended): Fewer questions that people stop reading
- Ask for everything again after every update: Considered and not chosen

**Why:** Fewer questions that people stop reading

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-080: Answers are cached for each app, with their age, and shown when offline

**Status:** Proposed · **Date:** 2026-12-24

**Context:** A phone is often offline, and services limit how often they can be asked.

- **Answers are cached for each app, with their age, and shown when offline** (recommended): An app must not learn what another one asked
- One cache for all apps: Considered and not chosen
- No cache: Considered and not chosen

**Why:** An app must not learn what another one asked

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-081: Health is a block: read through Health Connect, by type, as daily summaries, for the 30 days Android gives and what follows, only while the app is open

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Steps, sleep and heart rate are among the most private data on a phone.

- **Health is a block: read through Health Connect, by type, as daily summaries, for the 30 days Android gives and what follows, only while the app is open** (recommended): It is what the owner asked for. Summaries are enough for these apps and keep the amounts small
- Refuse health: Considered and not chosen
- Raw samples: Considered and not chosen
- The history permission: Considered and not chosen

**Why:** It is what the owner asked for. Summaries are enough for these apps and keep the amounts small

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-082: Location only while the app is open, approximate unless the person chooses precise

**Status:** Proposed · **Date:** 2026-12-24

**Context:** One Android permission covers the whole platform, so it covers every mini-app at once.

- **Location only while the app is open, approximate unless the person chooses precise** (recommended): No arrive-at-a-place alerts. A recorded route started by the person comes in release 2
- Location all the time: Considered and not chosen
- Geofences: Considered and not chosen

**Why:** One Android grant covers every mini-app, so "all the time" is too much. A person-started recording with a lasting notice is the narrow safe form

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-083: Apps get a ready-made list of services, and any other web service the person approves

**Status:** Accepted · **Date:** 2026-12-24

**Context:** A ready-made list can never hold every service a person wants.

- **Apps get a ready-made list of services, and any other web service the person approves** (chosen): Such an app shows the address first, and needs a separate yes before it may also use health or location
- The list only: Considered and not chosen
- Any address approved once by whoever installs: Considered and not chosen

**Why:** A list can't hold everything, and the person should know where their data can go

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-084: The older assistant on the computer gets nothing of an app that has ever held health or location, and no switch is built for it

**Status:** Superseded · **Date:** 2026-12-24

**Context:** The older assistant on the computer sends what it reads to a cloud AI.

- **The older assistant on the computer gets nothing of an app that has ever held health or location, and no switch is built for it** (recommended): That assistant is deprecated. The assistant on the phone reads them without anything leaving
- A switch for each app: Considered and not chosen
- Treat them like any item: Considered and not chosen

**Why:** That assistant is deprecated. The assistant on the phone reads them without anything leaving. Superseded by D-116: the older assistant is gone.

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-085: One catalog and one bridge method for every block

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Each new block could touch the bridge, the builder and the screens.

- **One catalog and one bridge method for every block** (recommended): Adding a block must not touch the bridge, the builder or the screens
- A method and hand-written instructions for each block: Considered and not chosen

**Why:** Adding a block must not touch the bridge, the builder or the screens

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-086: Keys and sign-in tokens live in the companion, tied to one block or address, and are added there

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Some services need a key or a sign-in.

- **Keys and sign-in tokens live in the companion, tied to one block or address, and are added there** (recommended): The page never sees a secret, and the companion already keeps one in the Keystore. Built in release 3
- In the platform app: Considered and not chosen
- In the page: Considered and not chosen

**Why:** The page never sees a secret, and the companion already keeps one in the Keystore. Built in release 3

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-087: Notifications are part of every mini-app, like saved items: no declaration and no question for each app

**Status:** Accepted · **Date:** 2026-12-24

**Context:** Reminders are useful in almost every app.

- **Notifications are part of every mini-app, like saved items: no declaration and no question for each app** (chosen): The owner: "Obviously notifications will be something that is provided by default"
- A block that each app declares and the person allows: Considered and not chosen

**Why:** The owner: "Obviously notifications will be something that is provided by default"

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-088: How D-083 and D-087 are made safe

**Status:** Proposed · **Date:** 2026-12-24

**Context:** An open address and notifications for every app can both be misused.

- **How D-083 and D-087 are made safe** (recommended): An own address is fixed at build time, read-only, logged, and asked in stronger words when the app comes from someone else. No assistant writes into an app that has one, and the private mark follows what an assistant copies. Notifications are quiet, named, limited to 6 a day, switched off per app, and only scheduled from the open app. Notifications that depend on data are one declared rule that the platform checks, from release 2
- Let apps write and send to their address: Considered and not chosen
- Sound by default: Considered and not chosen
- App code that decides in the background: Considered and not chosen

**Why:** Nobody is asked about notifications and anything can go to an own address, so the limits carry the weight

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-089: What the emulator tests changed, on 2026-12-24

**Status:** Proposed · **Date:** 2026-12-24

**Context:** Ten tests in the emulator showed where the plan was wrong.

- **What the emulator tests changed, on 2026-12-24** (recommended): The page rules also close motion sensors, battery level and network kind. Late answers go to the page object that asked. A notification comes "around" a time, with no right to exact alarms. An offline answer is never saved. "No position yet" and a position's age are normal answers, and an app gets one location provider. The platform shows a service's credit link. Rates use Frankfurter version 2 with a date for each rate, or wait
- Leave the sensors open: Considered and not chosen
- Exact alarms: Considered and not chosen
- Treat no position as an error: Considered and not chosen

**Why:** Each was measured, with a control, in spikes/connections/

**Evidence:** [Brief 015](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/015-connections.md)

## D-090: Motion has one small system: springs for what travels, and nothing that loops or delays a tap

**Status:** Proposed · **Date:** 2026-12-25

**Context:** Every screen change was the same fade, and waits showed a looping line.

- **Springs for screens, sheets and tiles; timed fades for what only appears; a tile grows into its app; back follows the gesture** (recommended): Each movement says where something came from or what changed, and a tap or a back gesture can turn it around at any point
- Timed transitions everywhere: Simple, but a second tap has to wait for the first movement
- A motion library: Compose and Android already have what is needed

**Why:** The owner asked for Android motion with a purpose and no jitter. The values are in the design system and in one file of code. With animations removed, the final state appears at once. Seen in the emulator only.

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-091: Words are cut first: one name for one thing, buttons of one to three words

**Status:** Proposed · **Date:** 2026-12-25

**Context:** Most screens explained what they already showed, and the same thing had several names.

- **A writing guide with rules, a list of names and examples** (recommended): Shorter screens. Access, cost and deletion texts keep every fact a decision needs
- Polish each text where it stands: Keeps the length, and the names drift apart again

**Why:** The owner asked for concise writing. The guide is the Words section of the design system. People read "app", never "mini-app".

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-092: The build wait lists only the steps the computer really reported

**Status:** Proposed · **Date:** 2026-12-25

**Context:** A build takes about seven minutes with real AI, and the wait was one line of text.

- **The reported steps in order, finished ones in ink, with the minutes so far** (recommended): True progress, and something to follow. How much is left stays unknown
- A progress bar or a percentage: Nobody knows how long a build takes, so it would be made up
- Example steps while waiting: Would claim work that may not be happening

**Why:** It never shows more than is known. Approving a build and installing it stay two separate taps, and the platform's own question stays, so nothing is installed by one mistaken tap.

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-093: App notifications stay silent, and Access says so plainly

**Status:** Proposed · **Date:** 2026-12-25

**Context:** Reminders from apps arrive without sound and were missed in a hand test.

- **Keep them silent, and write "Without sound" in Access** (recommended): Keeps what D-088 decided. People may still miss a reminder
- A sound for reminders: Easier to notice, but D-088 turned down sound by default, and Android can't raise an existing channel
- A choice for each app: Fits both, but needs a new channel and a new switch

**Why:** Only the words changed. Whether reminders should make a sound is open for the owner.

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-094: After Approve, the platform's install question opens by itself

**Status:** Proposed · **Date:** 2026-12-25

**Context:** Making an app ended with four confirmations: Build it, Approve, Install on a card, Install in the platform's question.

- **Open the platform's question as soon as the approved build is ready, while the chat is in front** (recommended): One tap less. The question itself and its Install button stay, so nothing installs without a tap
- Keep the card with its own Install button always: A tap that decides nothing
- Install on Approve: Would skip the platform's own question, which is the real consent

**Why:** The card with Install stays for every other case: the chat was closed, the answer was Not now, the install failed, or another app would be replaced. An app that is already on the phone is only opened.

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-095: A chat can be removed from the phone, and the assistant's offer is a card on Home

**Status:** Proposed · **Date:** 2026-12-25

**Context:** Unfinished chats piled up in Studio, and a sheet about the assistant interrupted the way back to Home after every install.

- **Long-press a chat to remove it after a yes; show the offer as a card above the tiles until it is closed or access is given** (recommended): Nothing piles up and nothing interrupts. The computer keeps its copy of a removed chat
- Leave both as they were: A list that only grows, and a question at the wrong moment

**Why:** Removing a chat never removes the installed app, and the question says so. The card changes no permission: access still starts off and is given in Access only.

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-096: One app to install, with the internet denied to the process that runs mini-apps

**Status:** Accepted · **Date:** 2026-12-25

**Context:** The owner wants people to install one app. D-033 split MiniApps in two so that Android itself keeps mini-apps offline.

- **One app with an offline main process and an online process** (chosen): One install, and on Android 12 and 17 emulators Android still stopped everything a page tried. A mini-app that also breaks out of the WebView could probably get past it, and only our code keeps the online part away from saved data
- Keep two apps: The strongest wall, but two installs that must match in version and signature
- One app, with mini-app traffic blocked by our own code: Simplest to build, but one gap in a script could let a mini-app send saved data out

**Why:** The owner chose the single install. It keeps a block that doesn't depend on our own guards: Android refuses the internet to the process that runs mini-apps, the build fails if that changes, and no mini-app opens if Android hands out a network socket anyway. It has not run on a real phone. It replaces D-033.

**Evidence:** [Plan](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/plans/010-one-app.md), [Isolation probe](https://github.com/hshwang34/MiniAppPlatform/blob/develop/spikes/internet-isolation/README.md)

## D-097: Harmful apps are stopped at five places that don't depend on each other

**Status:** Proposed · **Date:** 2026-12-27

**Context:** The owner chose on 2026-12-22 that fake sign-ins, apps that collect passwords or card numbers, and secret monitoring are declined. The agents never got that rule, and nothing tried a harmful request.

- **A separate safety check on the words, the plan and the finished app, with the agents' own refusal and rules in plain code** (recommended): One gap doesn't let a harmful app through, and no answer counts as no. It adds about two seconds and a small part of a cent to each message, and an AI can still be wrong
- Only a rule in the agents' instructions: Free, but the same AI that wants to please decides, and nothing looks at what it made
- A list of forbidden words: Simple, but it stops a murder mystery and misses anyone who asks politely
- A finished moderation service or model: Made for judging text such as posts. It doesn't know what a harmful app is, for example a sign-in page that looks like a bank's

**Why:** With real AI on made-up requests, Claude Haiku 5.5 stopped all 55 harmful ones and let all 54 harmless ones through, three times in a row. It did the same with 30 and 30 that a separate reviewer wrote. With the check switched off, the designer and the builder also declined, or the AI service did. No real people have tried to get past it.

**Evidence:** [Plan](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/plans/016-safe-apps.md)

## D-098: The app is made first, then a widget that is a world of its own

**Status:** Accepted · **Date:** 2026-12-26

**Context:** The owner turned down tiles that show a cut-out of the app's screen, and asked that the builder makes a real widget with each app, with design rules of its own. D-060 said how a widget is drawn, and described it as the drawing from the app's first screen.

- **After the app passes its checks, the coding agent writes src/Widget.tsx from a picture of the app. It takes the look from a library of worlds, by rules in WIDGET.md, and the build checks it** (chosen): One personality in all of them, and a character that belongs to one app. At two sizes that differ. A widget that never passes doesn't cost the app. Costs a second round with the agent and about a dozen page loads
- Reuse a drawing from the app's first screen: Can't disagree with the app, but it is laid out for a screen, not for a tile
- The app describes a picture and the platform draws it: Safe and light, but only shapes the platform knows

**Why:** The owner confirmed the order, app first and then widget, and turned down a first set of widgets that all looked the same: a widget has to reflect its app. Two more sets still looked alike or generic to the owner. What the owner asked for on 2026-12-27 is one underlying personality with a character of its own for each widget, and a builder that can study how good widgets are made. The owner confirmed a board of sixteen drawn that way. So every widget borrows a whole world, such as a fish tank, a departure board or an old computer: its ground, lettering, colors, layout and voice. builder/worlds/ describes 31 of them in our own words, eight with a finished example. The agent opens a few, names three ideas that have nothing in common and chooses one. It is refused if another app of the person already has it, and the widget file says which one it is. Code checks that a world was chosen and is not taken; whether it looks good is judged by the agent from the pictures. The build draws the widget small and wide, empty and with examples, light and dark and at twice the text size, and refuses one that is blank, cut off, saves while it is drawn, has no spoken words, reads nothing saved, or is the small one stretched. An app has a widget exactly when its package holds widget.html, so the manifest did not change and older packages stay valid. This changes one sentence of D-060: the widget is no longer the first screen's drawing.

**Evidence:** [Widget rules](https://github.com/hshwang34/MiniAppPlatform/blob/develop/builder/template/WIDGET.md), [Library of worlds](https://github.com/hshwang34/MiniAppPlatform/blob/develop/builder/worlds/WORLDS.md), [Apple: Widgets](https://developer.apple.com/design/human-interface-guidelines/widgets), [Android: Widget quality](https://developer.android.com/docs/quality-guidelines/widget-quality)

## D-099: Home draws widgets in the main process, read-only, and never beside an app someone can see

**Status:** Proposed · **Date:** 2026-12-26

**Context:** D-060 proposed one hidden page that draws each widget when its data changes. D-020 allows one mini-app page at a time, and D-096 keeps the main process offline.

- **A queue in the main process: one widget at a time through the read-only tile session, giving way to any app or tool call** (recommended): No new process or permission, and a widget can't save while it is drawn. Tiles update only while no app is on screen, and a stuck widget costs the others four seconds twice
- A separate process for drawing: Could draw while an app is open, but it would be a third process to keep offline
- Keep widgets running (D-039): Live and touchable, but memory allows about four

**Why:** Decided by the lead under the owner's delegation. A picture is kept for each tile by version, saved state, day, light or dark, text size and tile size, so an old one is never shown as current. A widget that fails twice is left alone until its data or version changes. At first a widget waited until no app page existed. On the phone's home screen that left an old picture, because the app someone leaves stays open. Now it is also drawn while that app is out of sight, in a browser profile of its own, which runs in another process, and it stops when the person comes back. This is the one exception to D-020. Once in the emulator a picture came out empty, because the browser said too early that the page was on the display. A picture of one single color is now taken again. The unit tests and the emulator tests pass, also with a widget stuck in a loop beside an open app. It has not run on a phone, and no screen reader was used.

**Evidence:** [Plan](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/plans/008-widgets.md)

## D-100: Make lists only drafts, and Change starts from the app's tile

**Status:** Proposed · **Date:** 2026-12-26

**Context:** The owner found "Change one you made" under the + button confusing: + is for making a new app.

- **+ shows the idea box and drafts only; holding a tile offers Change, which opens the chat the app was made in** (recommended): Each place does one thing. An app without a chat on this phone can't be changed, and Studio says so
- Keep finished apps in the list under +: Two jobs behind one button

**Why:** Decided by the lead after the owner's complaint. "Not finished yet" became "Drafts".

**Evidence:** [Design system](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/design/DESIGN-SYSTEM.md)

## D-101: An app's widget can go on the phone's home screen, as a picture that opens the app

**Status:** Proposed · **Date:** 2026-12-26

**Context:** The owner asked to use the apps' widgets on the Android home screen too, not only on Home inside MiniApps.

- **One Android widget of MiniApps: the person picks an app, and it shows the picture that app's widget draws** (recommended): Nothing of a mini-app runs on the home screen, and no new process or permission. While MiniApps is closed, a new day or dark mode shows only when Android asks, about twice an hour
- A widget built from Android's own views for each app: Could have real buttons, but an app could only use shapes the platform knows
- Shortcuts only, as before: Opens the app but shows nothing

**Why:** Decided by the lead after the owner's request. The picture is drawn at the widget's own size and kept beside the tile's, so neither replaces the other. A tap opens the app. Buttons that save came a day later, with D-102. Two cells by two are higher there than a tile on Home, so the builder also checks each small widget in that box. In the emulator a widget was added, opened its app, followed a change and dark mode, and was resized. It has not run on a phone.

**Evidence:** [Plan](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/plans/008-widgets.md), [Android: App widgets](https://developer.android.com/develop/ui/views/appwidgets/overview)

## D-102: A widget may have buttons, and a press is saved as the person's own change

**Status:** Proposed · **Date:** 2026-12-27

**Context:** The owner asked to log things with buttons on the widgets, also from the phone's home screen, without opening the app. Until now a widget could only be drawn and never saved.

- **A press opens the hidden page once more, runs the app's own press code, saves everything at once and draws the widget anew** (recommended): The app decides what a press means and how its button looks. Nothing runs between presses. A press takes about a second or two to show
- The app declares fixed actions and the platform draws the buttons: Simpler to judge, but every widget gets the same buttons
- A press opens the app and does it there: Safe, but it is not logging from the home screen

**Why:** That widgets get buttons is the owner's decision. How they work was decided by the lead. A button is part of the picture, and the platform puts an invisible Android button exactly over it. Only a tap by the person starts a press. It reaches only its own app's saved data, and no block, address or notification. Everything it changes counts at once or not at all, runs at most once and is never repeated by itself. It is kept in Activity as the person's change, with Undo. The build presses every button and refuses one that is smaller than 48 by 48, saves nothing, fails, or changes nothing that can be seen. In the emulator, presses were counted right on Home and on the phone's home screen, also with MiniApps closed, and undo reached the widget. It has not run on a phone, and no screen reader was used.

**Evidence:** [Widget rules](https://github.com/hshwang34/MiniAppPlatform/blob/develop/builder/template/WIDGET.md), [Android: App widgets](https://developer.android.com/develop/ui/views/appwidgets/overview)

## D-103: An open app has the whole screen, without a bar of the platform

**Status:** Accepted · **Date:** 2026-12-28

**Context:** A bar with Back, the app's name and its access stood above every open app. Apps have a title of their own, and a Back button on inner screens, so both were there twice.

- **No bar: Android's Back leaves, and holding the tile on Home leads to access** (chosen): The app looks whole, up to the clock. Nothing on an app's first screen shows the way out
- A small line at the top that opens a menu: Everything one tap away, but easy to miss and one more thing on every app
- Only the two buttons, on the app's own color: The smallest change, but it takes the same space and inner screens still show two Back buttons

**Why:** Chosen by the owner from three pictures. Back also presses an app's own Back button if the app told the phone of no inner screen, as apps from before 2026-12-24 do, and still always leaves after eight presses.

## D-104: On the Board a tile is only its picture, with the words below

**Status:** Accepted · **Date:** 2026-12-28

**Context:** Each tile was a card with the widget, the name and a line inside, and a sentence counted everything that was saved. The owner asked why that count matters, and chose the Board drawing with its widgets.

- **The widget fills the tile, and the name and one line stand below on the background** (chosen): The apps are what you see. The line says what the widget shows, such as Today is empty
- A card around the widget, the name and a count: Already built, but the card and the numbers take attention from the apps

**Why:** The owner chose this look from the drawing. The rest was decided while building it: the title is Your apps, with search beside Activity. One tile in the draft frame shows the newest app that was begun and never installed, and goes on with it in Studio. An app that was built but not installed is not shown, so a removed app never comes back as a draft. This settles what D-037 left open.

## D-105: Playground uses the grid of Home, and the bar is one block

**Status:** Accepted · **Date:** 2026-12-28

**Context:** The owner liked the simple look of the Board and asked for it on Playground and You, with a bottom bar and a plus that match.

- **Playground on the same grid as Home, with search behind a magnifier. The three places and the plus in one block with small corners** (chosen): Home and Playground read as one. The box to describe an app is one tap further away, which changes D-038
- Playground with the box always on top and one large picture first: Describing an app stays in view, but fewer apps are on the first screen
- Playground as a wall of three columns, names only: Shows the most apps, but not what each is for
- A bar with three bare icons and a Make button: The lightest, but the places lose their names
- A bar with a wide Make an app button and the places as words below: Closest to the Board drawing, but the tallest

**Why:** The owner chose both from drawings. Ideas stand on the same grid as the apps, as blue drawings. What You shows is still open.

## D-106: You is a maker's profile with their days, momentum and reviews

**Status:** Accepted · **Date:** 2026-12-28

**Context:** You showed a count of changes and a long list of what the assistant may do. The owner wanted a page for people who make apps, like a GitHub profile with stars, downloads and followers.

- **All three together: the profile, the days under the numbers, then the apps, the momentum and the reviews** (chosen): Social and alive, but a long page. Tapping an app shows how that app does
- A profile: the name, the numbers and then your apps on the grid of Home: The cleanest, and closest to Home. Nothing shows what changed since yesterday
- One large number with its last two weeks, then who starred, remixed or followed: A reason to come back every day, but flat until people use the apps
- The profile with a dot for each day an app was made or changed: Alive before anyone else is there, but more on the page

**Why:** The owner first chose the plain profile, and after seeing it built asked for the days front and center, the momentum below, reviews at the end, and made-up numbers for now. Decided by the lead: nobody can share an app yet, so the numbers, people and reviews are examples that only a test build shows. A build that people get shows the name, the face and the apps, and says that they are only on this phone. Real numbers need accounts and sharing, and a new decision about D-064. Your apps are those that don't come from the Playground. The name and the face are kept only on the phone. Sharing the page sends its words through Android's share sheet, never an example. The assistant, its access and the licenses moved to Settings.

## D-107: The designer only draws, and the plan for the build is written at Finish

**Status:** Accepted · **Date:** 2026-12-28

**Context:** Every new drawing also carried the list of what the app does and which outside data it uses. In a weather app, one setting for the weather that doesn't exist made the service refuse the whole drawing, and the designer had to write it again while the owner waited.

- **Drawings carry no plan and no data settings. The list is written and checked once, at Finish** (chosen): A setting can never stop a drawing. Finish takes a little longer, and some problems show up only there
- Keep the plan in the drawing and mend only the wrong setting: A smaller change, but every new drawing still waits for words nobody sees yet

**Why:** The owner wants the design conversation to be about design only, and nothing whole to be written twice. Whatever was drawn is now kept before it is checked. After a mistake, a failure of the browser or the AI service, an answer that is cut off, or a restart, the designer goes on from what is kept and sends only what is wrong or missing. Only a cancel throws it away. Decided by the lead: a setting that means nothing is left out without asking the AI. The designer still knows what an app can't do, so it says so while designing. When the designer can't be reached at Finish, the person gets a short list made without it, which says that nothing from outside is included.

## D-108: A build is saved while it is made, and goes on from there after a failure or a crash

**Status:** Accepted · **Date:** 2026-12-28

**Context:** Work went on from unfinished files only after a limit or failed repairs. When the AI service failed or the computer stopped, the next build started again, although most of it was made and paid for. What a crashed build had cost was not counted either.

- **Save the files, the stage, the problems and the cost while it is made, and ask before going on** (chosen): At most the reply that was being written is lost in a crash. The agent reads its files again, which costs a little
- Also save the talk with the agent: Nothing is read again, but a talk that went wrong is kept too, and each service keeps its talk in another form
- Go on without asking: One tap less, but it spends money while nobody is there

**Why:** The code is what counts, and the checks can prove it again. One file for each build is replaced as a whole, so a crash never leaves half of one. A saved app is never believed: it passes every check and the safety check again. If the app was done and only its widget was missing, only the widget is made. A cancelled build and one that was turned away are not gone on with. Files are saved after every reply of the agent, not only at a check, and its technical plan with them. A crash in the first minute offers another try. A reply that is cut off in the middle is still lost, with what it cost: about a minute of work, and that cost is not in our count. Tried with real AI: four builds were broken off six times. Three were finished. The fourth showed that nothing offered to go on when only the plan was saved, which is repaired.

## D-109: One agent builds an app, and the widget is the app's own picture

**Status:** Accepted · **Date:** 2026-12-28

**Context:** Two weather apps stopped at the limit and were never finished. The owner asked for a builder that works in fixed steps with a separate verifier, approved brief 017 with a rule for deciding, and allowed up to $30 of real AI to compare it with the builder of today.

- **Keep one agent, repair the checks, and make the widget from the app's own drawing** (chosen): Finished all six apps it was given, for $0.62 to $1.83 each. The same agent writes the app and its tests
- Four steps with a planner, a builder, a verifier and a finisher: Nobody can bend a test, and each step is saved. Cost 40 to 130 percent more for the same four apps, and one was left without a widget at the limit
- The steps only for apps that use outside information: The two weather apps were not finished more often, and cost more

**Why:** By the owner's rule, the steps had to finish more weather apps and cost simple apps no more than a quarter more. They did neither. What had stopped the weather apps were the checks: a kept forecast was held to the rules of a diary, and made-up sunrises followed Berlin's clock on a phone in Auckland. With those repaired, one agent finished both. A reader who didn't know which was which preferred its app in three of four pairs and saw no difference in the fourth. Four pairs show a direction, not a proof, so the steps stay behind --builder steps to be measured again. D-118 removed them later. The widget of a new app now uses the drawing, the colors and the lettering of its app, as the owner asked. This replaces the world of its own in D-098 for new apps. Apps that already have such a widget keep it. A widget that passed is also no longer lost when the money runs out before the agent's last word.

**Evidence:** [Brief 017 with the numbers](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/017-builder-in-steps.md)

## D-110: The builder writes a technical plan before it writes a new app

**Status:** Superseded · **Date:** 2026-12-29

**Context:** The one agent went from the agreed plan straight to the code. The owner asked for a technical implementation plan first. A build that broke off also left nothing that said what was meant.

- **The builder writes the plan itself, and no file can be written before it** (recommended): What is saved, the drawing, the files, easily missed cases, and how each statement is shown to be true. It takes about a minute and 15 cents
- A planner of its own writes it: Part of the builder in steps, which cost more and was not better (D-109)
- No plan: Starts sooner, and leaves nothing to go on from when the first files are lost

**Why:** With the plan, a weather app cost $1.14 in 5 minutes, after $1.43 and $1.55 in 9 and 10 minutes without it. A sleep diary and a calendar cost the same as before, $0.75 on average, and passed 16 of 16 independent checks each. That is one build of each, so it shows a direction and no proof. Code refuses every file until the plan covers each agreed statement. It is saved with the build. A new plan is taken only after a failed check. Changes to an app do without it. Replaced by D-117, and its code was removed with D-118.

**Evidence:** [Brief 017 with the numbers](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/017-builder-in-steps.md)

## D-111: The Studio's own work is traced when its owner asks for it

**Status:** Accepted · **Date:** 2026-12-29

**Context:** Only the paid trials kept a trace. When a real build in the Studio went wrong, the report said which check failed, but not what the agent had tried. The owner asked for proper tracing of normal builds.

- **A switch, --trace, that is off unless it is given. Traces are kept in the project's private folder** (chosen): A whole trace of the design talk and of each build. What went wrong before the switch was on is not there
- Always on: Nothing is ever missing, but private words are kept a second time without anyone asking for it
- Send traces to a service such as Langfuse: Charts over many builds, but private words leave the computer, or another server has to be run

**Why:** It uses the trace that the trials have, so there is one format and one page. A trace holds everything a person wrote, also what they took back, so keeping it must be a choice. It stays on the computer and is deleted with its project. Tracing only listens, and a trace that can't be written never stops the work. Not included: charts over many builds, the older Claude SDK agent, and the assistant on the phone.

## D-112: The builder can try a few steps in its unfinished app

**Status:** Superseded · **Date:** 2026-12-29

**Context:** The only way for the builder to see its app was the full check, which first needs every file, the scenarios and the listing. The owner asked how the builder's harness can be improved, and chose this as the first step.

- **A tool that opens the app and does up to 15 steps** (recommended): It returns what each step did, what the screen says and one picture. At most 12 times in a build
- Only the full check: Nothing new to learn for the builder, and it finds a mistake later
- Let the builder drive a browser freely: More can be tried, but every tap is another paid reply

**Why:** It uses the same build, sandbox and closed browser as the check, and the steps that scenarios already have, so there is nothing new to keep safe. It never passes an app: only the full check does. Whether it saves money or repairs is not known yet. So it is off in the Studio, and --try turns it on for a paid comparison. It was never turned on in the Studio, and D-118 removed it.

## D-113: Somebody who did not write the rules reviews what our checks refuse

**Status:** Accepted · **Date:** 2026-12-29

**Context:** Failed builds were kept, but nothing learned from them. The owner asked for an independent verifier to look at the failures that came from our own unclear instructions and rules.

- **A free command counts what was refused in all kept builds, and a fresh reviewer judges whose fault each was** (chosen): The reviewer sees the instructions, the checks and the traces, but not our opinion. A person or the lead decides on each change
- The author of the rules reviews them: Tends to blame the app
- The builder changes its own rules after each build: It would soon remove the checks that stop broken apps

**Why:** The first review covered 25 builds and found that most repeated refusals were ours. Three were measuring faults that refused correct apps: a button measured while a finger still pressed it, a search that waits before it asks, and a saved copy replaced by a new answer. Each fix has a test that failed before it.

## D-114: An agent tries finished apps, and code decides what counts

**Status:** Accepted · **Date:** 2026-12-29

**Context:** Nothing measured the quality of a finished app and its widget. The benchmark needs a brief written by hand and never opens a widget. The checks while building say that a widget can be drawn, not that it is true.

- **An agent uses the app without its code, then reads code and tests, and code repeats all it found** (chosen): Works for any finished app. Costs up to $1 for each. Its opinion of the looks is kept apart
- Only checks written in code: Free, but they can't know what the person was promised
- An agent that gives a score: Nobody can check a score, and it changes from one time to the next

**Why:** The owner chose the first after reading brief 019. A bug needs steps that fail twice, and a promise or a rule it breaks. The builder's tests are judged by whether they notice small faults that were planted in a copy. How far the agent can be trusted is not known yet: it will be measured with 12 broken and 4 good apps before its results are used.

## D-115: A check stops an app only for what would hurt a person

**Status:** Accepted · **Date:** 2026-12-29

**Context:** In 50 kept builds, 174 of 331 checks refused the app. Many refusals were about polish, such as a word that is cut off at twice the text size, and each one cost a paid rewrite. The owner asked to drop the large text check and every check that is too rigid.

- **Drop the checks of looks and polish, and keep those for what breaks, is lost, untrue, unsafe or not as agreed** (chosen): Fewer rewrites. An app can now have a flaw in its looks that nothing reports
- Keep them as notes that don't stop the build: Nobody would read the notes, and the checks still take time
- Keep them all and only correct the wrong ones: Each correction so far uncovered another rule that refused a good app

**Why:** The builder is still told how a good app looks. Dropped are: text at 200%, reduced motion, a darker background at night, edges of fields, full contrast, names for screen readers, very long words, a button to try again, the age of an old answer, exact times of notifications, access to only a part, and rules about the style of a widget. Softened are: the size of buttons (40 instead of 48), the number of examples, and what a scenario may count. In the kept builds, 58 of the 174 refusals had no other reason. How much this saves in new builds is not measured yet.

**Evidence:** [How the kept builds were counted](https://github.com/hshwang34/MiniAppPlatform/blob/develop/builder/src/benchmark/lessons.ts)

## D-116: The assistant is offline from end to end: its panel moves to the offline part, and LiveKit and the assistant on a computer are removed

**Status:** Accepted · **Date:** 2026-12-29

**Context:** The assistant's panel ran in the process with internet access only because an older assistant used LiveKit and a cloud model. That one was no longer developed, but the set-up still offered it. The owner asked to move the panel offline and to remove LiveKit.

- **Move the panel to the main process and delete the older assistant with all that only it used** (chosen): What a person types and what the assistant answers never pass through a process with internet. There is no live voice until it can run on the phone
- Move the panel and keep the older assistant beside it: LiveKit needs the internet, so a second panel or a way between the two parts would have to stay
- Leave it and only hide the choice: Less work, but the code, its permissions and the way in from the online part stay in the app

**Why:** The panel now calls the platform directly, so the service through which the online part could list apps, call tools and undo is gone. The app no longer asks Android for the local network or for audio settings, and the build no longer uses JitPack. The microphone is only for dictation in Studio. The build fails if a part of the assistant moves back to the online process. Replaces D-011 and D-084, and settles where the panel of D-048 runs.

## D-117: A new app begins with its tests, and they are locked before the code is written

**Status:** Accepted · **Date:** 2026-12-29

**Context:** The builder wrote its tests after the app, in the same reply. In 19 finished apps we found no broken promise, but of 12 faults that we planted where we expected gaps, the apps' own tests missed 10. The owner asked for the tests to be written while planning, by the same agent, and allowed up to $10 of real AI.

- **One agent in three steps that code controls: plan and tests, app and tools, widget and listing** (chosen): The order is certain, and a test can't quietly follow the code. A weak test can still pass
- A planner of its own writes the tests: A misunderstanding is less likely to be in both, but each handover is read and paid for again (D-109)
- The technical plan first, and the tests whenever the builder likes (D-110): Four percent cheaper. Nothing says that a test came from what was agreed

**Why:** Four apps were built both ways with the same code, requests and drawings. All eight were finished and passed all their independent checks. The apps' own tests noticed 19 of 20 planted faults with the tests first and 17 without, for $2.83 and $2.72. Both extra faults were in one app, so this doesn't prove better tests. The owner chose it for the certain order at almost no extra cost. Every test has to fail on an empty app, and a locked one is corrected only with a reason that is kept. This replaces the longer plan of D-110 for new apps. No real build has needed a correction yet.

**Evidence:** [Brief 018 with the numbers](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/briefs/018-tests-before-code.md)

## D-118: Builders that were only measured are removed

**Status:** Accepted · **Date:** 2026-12-29

**Context:** Three ways of building were kept behind switches: four agents in steps (D-109), a technical plan first (D-110), and trying the unfinished app (D-112). The Studio used none of them unless its owner asked for the steps, and they made the code of the builder hard to read.

- **Delete all three, with their switches and tests** (chosen): One way to build an app. To measure one of them again, it has to be taken from the history
- Keep them behind their switches: They can be measured again at once, but every change to the builder has to keep them working
- Delete only the four agents: Two switches that nothing in the product turns on would stay

**Why:** The owner approved removing the four agents, and left the other two to whoever cleans up the code. The four agents cost more and were not better (D-109), and the tests-first way replaced the technical plan (D-117). Whether trying the unfinished app helps was never measured. What the builder of the Studio reads did not change by a single letter, which a test now checks. A project that was built in steps still opens and can be gone on with. If its files were kept, the next try begins with them, and else it begins anew.

**Evidence:** [Plan 020](https://github.com/hshwang34/MiniAppPlatform/blob/develop/docs/product/plans/020-code-structure.md)

## D-119: The designer writes nothing twice, and draws its ideas at the same time

**Status:** Accepted · **Date:** 2026-12-29

**Context:** The owner finds the rounds with the designer too slow and wants about 10 seconds at most. The conversation was cached already. In a traced conversation the time went into writing: three ideas took 9 seconds and the first draft 14, and drawing them took another 6 and 3. Each round also repeated notes about the app (what it is for, when it is used, what it does, what it keeps, how it feels) and guesses that nobody needs before the build.

- **Write the notes once at Finish, begin the draft from the idea that was picked, and draw everything at once** (chosen): Less to write and less to wait for. Until Finish, Studio no longer shows a list of what the designer knows
- A faster and smaller model: Quicker, but the first ideas decide how good the app is
- Show each picture as soon as it is ready: It feels quicker and can still be added. It needs a change in the contract and in the Android app
- Let the designer start while the safety check still reads the words: Saves about a second in each round, but the words then reach the designer before they are checked. That is for the owner to decide

**Why:** An idea that is named in the person's words is kept as the first draft, and the designer sends only the screens and parts that are missing. When they name several ideas or none, it draws anew as before. Drawing three ideas took 1.2 seconds instead of 2.9 on the same computer. One conversation with real AI was compared with the one before, for $0.23. The first draft took 9.0 seconds instead of 16.9, three ideas 10.4 instead of 15.0, and a change 5.4 instead of 10.2. Another change took 13.3, because the first try left a screen that nothing led to and had to be mended. Finish took 5.3 instead of 3.6, as the notes are written there now. The judge passed 6 of 11 checks after 7 of 12, and the person gave 3 of 5 both times. One conversation each shows a direction and no proof.

## D-120: Each app gets a design of its own, and the ready parts are tools

**Status:** Accepted · **Date:** 2026-12-29

**Context:** The owner finds that the apps made so far look the same, with large rectangles in one fixed style. The designer was told that the style is fixed, could draw at most three objects of its own with two colors, and could not restyle a ready part. Code sent a drawing back when it broke one of these limits. The owner wants the designer to design each screen freely, with its own colors, and to use the ready parts where they keep things working, such as a button that stays in its place.

- **The designer decides colors, shapes and layout for each app, and uses ready parts for what is pressed, typed into or kept at the bottom** (chosen): Apps differ from each other. The designer writes more, so three ideas take longer, and a bad design is no longer stopped by a rule
- Keep the fixed style and only raise the limit of three objects: In the traced conversations the limit was rarely reached. The instructions and the fixed style made the apps alike
- A free design without ready parts: Every button, field and bar would be written by hand, slower, and could sit in the wrong place

**Why:** The limits on objects, class names, changed parts, colors and color marks are gone, and so are the rules against other shapes, outlines, gradients and shadows. The rules in DESIGN.md are advice now, with a list of worn-out looks to avoid. The parts take their colors and corners from a few values that the designer sets for each app. Code still leaves out, without sending anything back, a rule that would move a part that is held on the screen (bar, nav, dock, toast, sheet), make a button smaller than 44 pixels, or make text smaller than 13. What protects the person stays: no scripts, nothing loaded, no words hidden in the style sheet, only the phone's letters. The letters stay the same four families in every app, and of the three ideas one is always in the classic look, exactly: the owner asked for both after seeing the first free designs. Code gives the other two ideas different starting points for ground, shapes and arrangement. The old and the new designer drew the same eight wishes with real AI, for $0.43 each. The new ideas differ in color and layout from app to app; the old ones are all gray, black and white. Three ideas took 14.1 seconds on average instead of 11.1, and the first draft 8.0 instead of 8.8. At first, half of the apps lost one free idea to the check for words that are hard to read, because small labels kept their gray on a colored area. They follow the color around them now, and seven of eight apps showed all three ideas. Three earlier tries cost $1.39. Nobody but the owner has judged the pictures, and no app was built from one of the new designs yet.

## D-121: The builder may improve the chosen design

**Status:** Accepted · **Date:** 2026-12-29

**Context:** The builder was told that the person had agreed to exactly how the app looks, and to build the same screens from the same elements and classes. A draft is drawn in a few seconds, so it has rough spots, such as an empty strip or uneven gaps. The owner wants the builder, which has more time and a stronger model, to improve the design and not to copy it word for word.

- **The builder keeps the idea, colors, shapes, screens and words of the draft, and improves how well it is made** (chosen): The finished app can look better than the draft. It can also differ from what the person saw, and only its headings and buttons are compared by code
- Build the draft exactly as drawn: What they saw is what they get, rough spots included

**Why:** Only the builder's instructions and the note that goes with the draft changed. The checks are as before: src/design.css is handed over unchanged and must be used, and the headings and buttons of each drawn screen must be in the app. The builder puts its improvements into a style sheet of its own, whose rules win. No app has been built with real AI since, so how much the builder changes is not known.
