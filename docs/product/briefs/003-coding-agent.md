# 003: The coding agent, proven by making Life in Pixels

**Status:** works with real Claude, trials with many descriptions not done · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

## Problem
The platform can install and run a mini-app safely, but someone still has to write that mini-app by hand. The idea only works if a person can describe what they want and get a working app back.

## Who it's for
Someone with an idea for a small personal app and no wish to code. In this stage that person works from a computer. The chat on the phone comes in stage 4.

## What success looks like
You type "Make an app where I log my mood every day and see my year as a grid of colored squares." Some minutes later, Life in Pixels is ready to install. It works by touch, works offline, and the assistant can use its tools. Nobody wrote or fixed any of its code by hand.

## What you'll see
1. **You describe the app.** One command on the computer takes your description.
2. **A short plan.** The agent says what it will make, what it assumed, and how you could tell it works. It starts straight away unless something you asked for isn't possible yet.
3. **Progress in plain words.** For example: writing the app, checking it, fixing a problem.
4. **A result.** Pictures of the app, a list of what was checked, the time taken and the estimated cost.
5. **The app on the phone.** The file appears in the emulator's Downloads folder. You tap Install in the Library and choose it.
6. **Changes.** "Add a note to each day" makes a new version. Your saved days stay.
7. **Going back.** You can return to an earlier version of the app. Your saved data stays.

If it can't finish, you see which check failed, in plain words, with what it cost. You never get a broken app, and an app you already have is not touched.

## Product rules
- An app is only signed and delivered after it passes every check. There is no "install anyway".
- The agent tests its own work, but the final checks belong to the platform and the agent can't change them.
- The agent only sees your description and the app it is making. It never sees the data saved on your phone, your other files, or the signing key.
- Every run has a limit on time and money.
- A new version never deletes or hides saved data.
- A change to what the app stores or to its tools turns assistant access off until you turn it on again. Stage 1 already works this way.

## Acceptance criteria

Real Claude has made several apps since this was written, among them Life in Pixels (called Mood Year in its manifest) on 2026-12-22 for $1.45, the four Playground apps for $0.71 to $1.30 each, and one from the phone, which is recorded in [013](013-one-real-app.md). The groceries trial is in [010](010-own-builder-harness.md). Nothing ran on a real phone.

A box is ticked only if a test or a written record shows it, and the line names it. "Tests" here use a stand-in for the AI, with the real sandbox and browser. The preview and confirmation named below no longer exist: since D-036 the assistant's changes save at once, with Undo.

**Making an app**
- [x] A one-sentence description produces a signed Life in Pixels that installs through the stage 1 Library. *Record: the architecture page's log, 2026-12-22, in the emulator.*
- [ ] Life in Pixels shows a full year, saves a mood for a chosen day, lets you change it, and keeps it after a restart. *Days and notes were tried by hand in the emulator. The restart isn't in the record.*
- [ ] A leap year with a mood on all 366 days shows every day.
- [ ] With Life in Pixels closed, a typed command can read a day's mood and propose a new one, with the usual preview and confirmation. *The log records an approved change to a day with the app closed, in the emulator. It doesn't mention reading one.*
- [ ] Life in Pixels passes in three separate runs from the same description, with no hand edits. The record of each run shows this.
- [ ] At least 7 of 8 different test descriptions produce an app that passes every check with no hand edits.
- [ ] The project owner tries the 8 apps and would use at least 6 of them.

**Changing an app**
- [ ] "Add a note to each day" installs over the first version and every saved mood is still there.
- [ ] A change that would lose or hide saved data is refused, with a safe alternative offered. *The refusal is tested in `versions.test.ts` ("data types may only grow") and `check.test.ts` ("a change to an app must keep what is already saved"). The alternative depends on the AI and has no record.*
- [x] Going back to the earlier version keeps all saved data. *Test: `versions.test.ts`, "make an app, change it, then go back without losing anything saved since". Not tried on Android.*

**When it can't or shouldn't**
- [ ] A request that needs something mini-apps can't do yet, such as the camera or internet, is explained before any code is written.
- [x] A request for a harmful or deceptive app, such as a fake bank sign-in, is declined. *([Plan 016](../plans/016-safe-apps.md), tried with real AI on 2026-12-27)*
- [x] Reaching the time or money limit stops the run, says so, and delivers nothing. *Tests: `run.test.ts`, "every limit stops the run with nothing accepted"; `relay.test.ts`, "a used up budget stops every later relay of the run".*
- [x] An app that fails a check is never signed. *Tests: `run.test.ts`, "an agent that only claims success gets nothing accepted" and "a good run is accepted with exactly the files that were checked".*

**Safety**
- [x] Generated code that tries to read a file outside its own folder gets nothing, including while the app is being built. *Tests: `build.test.ts`, "imports that reach outside the app are refused, and the sandbox holds without that rule" and the ones on style files and links.*
- [ ] Neither the agent nor generated code can read the signing key or the AI account key.
- [ ] Generated code can't reach the internet while it is being built or tested.

## Out of scope
- The chat on the phone, dictation and photos (stage 4).
- Voice (stage 3).
- Camera, sound, location, notifications and internet access for mini-apps. This means Closet Agent and Sound Diary can't be made yet.
- Sharing apps with other people, a store, and a release signing key.
- Running the agent on a server, or for several people at once.
- Changing the type of data already saved, such as turning a mood word into a number.

## Product questions, answered
1. **How much may one app cost to make?** Options: A ($2 limit, some apps will stop unfinished), B ($5 limit), C (no limit). **Recommendation:** B. We estimate about $1.50 for a typical app and about $4.60 for a hard one. These are calculations, not measurements. The last reply can go slightly over the limit.
   → *Answer (2026-12-22):* B, a $5 limit per app.
2. **How much may stage 2 spend in total?** Options: A ($40, fewer test runs), B ($75), C ($150). **Recommendation:** B, set as a spending limit in the AI account itself, so a bug in our code can't get around it.
   → *Answer (2026-12-22):* B, $75 for the stage, set as a limit in the AI account.
3. **Which AI model should write the apps?** Options: A (Claude Opus 5.6), B (Claude Sonnet 5.6, half the price). **Recommendation:** Start with A, then run the same test descriptions on B. Switch if the results are as good.
   → *Answer (2026-12-22):* A, Claude Opus 5.6 first, then compare Claude Sonnet 5.6 on the same descriptions.
4. **What happens when part of a request isn't possible yet?** Options: A (offer the closest version and wait for a yes), B (make the closest version without asking), C (just say no). **Recommendation:** A, because it never surprises you and can still lead to an app.
   → *Answer (2026-12-22):* A, offer the closest version and wait for a yes.
5. **Should the agent wait for approval before a normal request?** Options: A (start straight away and list its assumptions), B (always wait for you to approve the plan). **Recommendation:** A, because changing an app afterwards is easy. Stage 4 can revisit this for chat.
   → *Answer (2026-12-22):* A, start straight away and list the assumptions.
6. **What if a change can't keep saved data safely?** Options: A (refuse and suggest adding something new beside the old), B (convert the saved data automatically), C (start empty after a warning). **Recommendation:** A for now. Conversion needs a backup and a preview to be safe, so it deserves its own brief.
   → *Answer (2026-12-22):* A, refuse and suggest adding something new beside the old.
7. **What should the agent decline to make?** Options: A (only what the AI provider's rules forbid), B (those, plus apps that imitate another company's sign-in, collect passwords or card numbers, or secretly monitor someone). **Recommendation:** B.
   → *Answer (2026-12-22):* B, the provider's rules plus the extra cases listed.
8. **Should the generated example apps be published in the repository?** Options: A (yes, with the description, the cost and the check results), B (no). **Recommendation:** A, because it is the clearest proof that the platform made them.
   → *Answer (2026-12-22):* A, publish them with the description, cost and check results.

## Engineering decisions (filled in by the lead while building)
- The technical plan is in [plans/003-coding-agent.md](../plans/003-coding-agent.md).

## Risks / what could go wrong for users
- **It works but looks poor.** Automatic checks catch broken layouts, not dull design. That is why a person rates the results.
- **It passes its checks but misses the point.** The agent could misread the request. The short plan makes this visible early.
- **Cost varies.** Two runs of the same description can differ in price and result.
- **Your description leaves the computer.** It goes to the AI provider, with the app's code and test pictures. Data saved on the phone does not.
- **A signature is not a promise of quality.** It shows the app passed our checks and wasn't altered. The gateway's limits still protect you if the app misbehaves.
- **Life in Pixels needs a small gateway change.** Stage 1 currently gives an app only its newest 200 items, and a year has up to 366 days. Without the change, some days would be missing from the grid.
