# 013: One real app

**Status:** works in the emulator, waiting for the owner · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

The owner asked for the full app and experience to be built next. The choices below are the lead's, and stay *Proposed* until the owner confirms them.

## Problem
Every part exists, but not together. The finished-looking screens run on sample data in the demo app. The conversation that designs an app runs on a web page on a computer. The assistant for the phone runs only in laptop tests. Nobody can yet go from an idea to an app on their homepage and ask the assistant about it, all in the real app.

## What success looks like
On the emulator, with nothing pretended:

1. A new person opens the app, meets the gallery, and tries an app that really works.
2. They describe their own app, pick a direction, change the draft, and press Build it.
3. The app is built, checked and installed, and appears on Home.
4. They ask the assistant about it by typing. A change saves at once and can be undone.

## Acceptance criteria
- [x] First launch, Home, the gallery and You are the designed screens, filled with what is really saved and installed.
- [x] Every app in the gallery that can be tried is a real package made through the platform. The others are marked as ideas, and nothing suggests other people made or use them.
- [x] Making an app uses the design conversation: questions, directions, draft, changes, older versions, Build it.
- [x] Nothing is built before Build it is pressed, and nothing is installed without the platform's own install screen.
- [x] The platform app still has no internet permission, and mini-apps still can't reach the network.
- [x] The assistant works through the harness, with Undo on every change. Which model answered is visible in settings.
- [x] Where something isn't connected yet, the screen says so or leaves it out. It never shows a made-up result.
- [x] All tests, lint and both builds pass.

Tried by hand in the emulator on 2026-12-24, with real Claude and the real small model: a sentence became an app that lists what was lent to whom. It was installed, used, repaired from the phone and updated with its data kept. The assistant on the phone then answered a question about it, changed an item and took that back.

What isn't good enough yet:

- **The assistant writes wrong values now and then.** Of three changes by hand, one saved "I" instead of the name that was said, and one added a date that nobody had said. Every change now shows what was written, with Undo below. That makes mistakes visible, not rarer. Two checks in code now stop these two mistakes. Four changes by hand after that were right, and a fifth request, which had nothing new in it, was answered with "I couldn't do that". The 147 practice requests score the same as before, because none has these mistakes.
- **It is slow:** 16 to 53 seconds for one request in the emulator. No phone has been measured.
- **Nobody gets the model files yet.** They are copied by hand, and without the smaller one, tools are found by words only.

## Who builds what

| Lane | Part | Starts from |
|---|---|---|
| Builder | The design conversation and the build behind the phone's connection, with a scripted version for tests | `stage-2-coding-agent` |
| App | The designed screens in the two real Android apps | `demo-app` |
| Assistant | The harness on Android, and easy tasks made reliable | `harness-tasks` |

The connection between phone and builder is agreed first, as files in `builder/contract/studio-api`. The builder lane writes it and the app lane builds against it.

The internet stays in the companion app (D-033, Proposed). So the gallery, Home and You live in the platform app, and making an app lives in the companion app. Both use the same screens and design, so moving between them should feel like one app.

## Limits
- **Not in this brief:** accounts, sharing with other people, building in the cloud, photos and sound inside mini-apps, live voice, and lasting facts the assistant remembers beyond one conversation.
