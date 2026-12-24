# 013: One real app

**Status:** building · **Owner:** PM · **PR:** none · **Updated:** 2026-12-23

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
- [ ] First launch, Home, the gallery and You are the designed screens, filled with what is really saved and installed.
- [ ] Every app in the gallery that can be tried is a real package made through the platform. The others are marked as ideas, and nothing suggests other people made or use them.
- [ ] Making an app uses the design conversation: questions, directions, draft, changes, older versions, Build it.
- [ ] Nothing is built before Build it is pressed, and nothing is installed without the platform's own install screen.
- [ ] The platform app still has no internet permission, and mini-apps still can't reach the network.
- [ ] The assistant works through the harness, with Undo on every change. Which model answered is visible in settings.
- [ ] Where something isn't connected yet, the screen says so or leaves it out. It never shows a made-up result.
- [ ] All tests, lint and both builds pass.

## Who builds what

| Lane | Part | Starts from |
|---|---|---|
| Builder | The design conversation and the build behind the phone's connection, with a scripted version for tests | `stage-2-coding-agent` |
| App | The designed screens in the two real Android apps | `demo-app` |
| Assistant | The harness on Android, and easy tasks made reliable | `harness-tasks` |

The connection between phone and builder is agreed first, as files in `builder/contract/studio-api`. The builder lane writes it and the app lane builds against it.

The internet stays in the companion app (D-033, Proposed). So the gallery, Home and You live in the platform app, and making an app lives in the companion app. Both use the same screens and design, so moving between them should feel like one app.

## Limits
- **Money:** at most $20 of AI use for all lanes together. $13 for designing and building apps, $4 for testing the assistant, and $3 kept back.
- **The computer:** one heavy job at a time, meaning the emulator, a model run or a full test run.
- **Not in this brief:** accounts, sharing with other people, building in the cloud, photos and sound inside mini-apps, live voice, and lasting facts the assistant remembers beyond one conversation.
