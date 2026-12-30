# 019 — A QA agent that uses, reads and grades finished apps

**Status:** approved. Built. First paid try on 2026-12-29: 3 apps, $2.33. The measurement is not done yet · **Owner:** PM · **PR:** — · **Updated:** 2026-12-29 (a trace of a person's own app needs `--trace`, as everywhere else)

## Problem
When the builder says that an app is finished, we can't say how good it is. Three things check apps today, and each
leaves a gap:

| What we have | What it proves | What it misses |
|---|---|---|
| The checks of every build | It opens, saves, fits the screen, and passes its own tests | The builder wrote those tests. Nobody checks that they prove what was promised |
| The benchmark's grader | 13 to 17 things a person would do, tried without the builder's help | It needs a brief written by hand. There are 12, so it can't grade an app that somebody really asked for |
| The widget checks | It draws, fits, can be read, and each button saves something | Whether the widget tells the truth. The grader never opens a widget, and none of its 37 planted faults is in one |

A widget could show 5 glasses while the app shows 6, and nothing would notice for certain. Whether an app looks good is
judged by the owner, app by app.

## Who it's for
First for us: to know how good the apps are, and whether a change to the builder made them better. Later for the person
who made an app, before they see it. That is not part of this brief.

## What success looks like
- One command takes any finished app and says what works, what is broken and how sure we are.
- Every reported bug can be played again by code. Nobody has to believe an AI.
- We know how good the QA agent itself is: how many planted faults it finds, and how often it raises a false alarm.
- We have a first measurement of real apps, to compare every later builder with.

## The design
An agent decides what to try. Our code does the trying, and decides what counts.

| Step | Who | What happens |
|---|---|---|
| 1. Fixed checks | Code, free | Today's checks run again on the finished app, with new ones that compare the widget with the app |
| 2. Use it | Agent, **without the code or the tests** | It gets what the person agreed to, and tries each promise and the likely mistakes in the app and the widget |
| 3. Read it | The same agent, now with the code and the tests | It looks for causes and for faults that can't be seen, and says which test proves which promise |
| 4. Test the tests | Agent and code | The agent plants up to five small faults. Code runs the builder's tests on each. A test that still passes proves little |
| 5. Play it again | Code, free | Each bug is repeated twice from the start. Only what fails both times is a bug. The rest is a note |
| 6. Report | Code | One page for each app, and one table for all |

**Using comes before reading.** An agent that has read the code tends to test what the code does, not what was promised.
Our code keeps the files closed until step 2 is handed in.

**A bug needs three things:** the steps, what should have happened, and why. The reason is a promise of the agreed plan or
one of our fixed rules, such as "what was saved is still there". Without a reason, it is only a note.

**A planted fault must be real.** It counts only if the agent's own steps for that promise fail on it. Otherwise it may
have changed nothing that a person can notice.

### What it does with widgets
- The app and its widget get the same saved items. Do their numbers, names and days agree?
- Something is changed in the app. Does the widget follow?
- A button on the widget is pressed. Does the app show it, once?
- Nothing saved, a lot saved, the next day, and dark mode.
- Side by side: do they look like one app, with the same shapes, colors and lettering?

### What the report says
There is no single score out of 100. It would hide a broken promise behind a pretty screen.

| Part | Example | Who decides |
|---|---|---|
| Verdict | Works, works with problems, broken, or could not tell | Code, from the rows below |
| Promises | 5 of 6 kept, 1 could not be tried | Replayed steps |
| Bugs | 1 serious, 2 small, with steps and pictures | Replayed steps |
| Widget | Agrees with the app in 6 of 7 cases | Replayed steps |
| Tests | They noticed 3 of 5 planted faults | Code |
| Looks | 8 yes-or-no questions, each with proof | The agent's opinion, always shown apart |

- **Broken:** a promise isn't kept, saved items are lost or wrong, or the app can't be used.
- **Works with problems:** every promise is kept, but there is a confirmed bug, or the widget is wrong.
- **Could not tell:** a promise couldn't be tried. It is never counted as passed.

## How we know that the QA agent is any good
It is measured before we believe it.

1. **Planted faults.** The benchmark has 37 broken apps, each with one known fault, and good apps too. We add about eight
   with a broken widget: an old number, the wrong day, a press that counts twice, another app's look.
2. **The mark to reach** on 12 broken and 4 good apps that it was not tuned on: at least 10 of the 12 faults found, and at
   most one false bug in the 4 good apps.
3. **The owner's eye.** The owner looks at 10 apps and says good, okay or bad for the app and for the widget, before
   seeing the report. If the agent's opinion on looks agrees in fewer than 7, we leave that part out.

If it misses the mark after two rounds of changes, we keep the free parts (steps 1 and 5) and stop there.

## Which apps
44 made apps are kept on this Mac, counted across all worktrees. 31 have a widget. Some are copies of the prepared
stand-in and don't count. At least 10 real ones still have the plan that the person agreed to, among them Stretching,
Go or Wait, Suitcase, Life in Pixels and Closet Agent. These come first.

An app without its plan can still be tried. Its promises are then guessed from its description, and the report says so.

## Build order
1. **Merge PR 8** (done 2026-12-29). Its try-out tool already opens an app and does a list of steps. Steps 2 and 5 are built on it.
2. **The free part.** `npm run qa -- <app>`: finds the app and its plan, runs the fixed checks, compares widget and app,
   and writes the report. The try-out tool learns to open the widget, press it and move the clock. Useful by itself.
3. **Replay and planted faults,** with a prepared agent in place of the AI, so that all of it is tested for free.
4. **The agent,** with its instructions, locked files, trace and money limit.
5. **The measurement** of the agent, as above. **Costs money.**
6. **The first real measurement:** 12 real apps, a table, and the most common faults. **Costs money.**

Then brief 018 can be decided. It asks how often a finished app breaks a promise although its tests passed, and this
counts exactly that. So 018 should wait for it.

## Acceptance criteria
- [ ] The command works on a kept version, on an app folder and on a benchmark run.
- [ ] The agent can't open the code or the tests before it has handed in step 2. A test tries it.
- [ ] A bug that doesn't fail twice in the replay is never counted as a bug.
- [ ] A bug without a promise or a fixed rule is listed as a note.
- [ ] A widget that shows another number than its app is found by the free part, in at least one planted app.
- [ ] A widget press that counts twice is found.
- [ ] A planted fault that changes nothing is not held against the builder's tests.
- [ ] A promise that could not be tried is shown as "could not tell".
- [ ] The app that is graded is never changed. Faults are planted in a copy.
- [ ] A session stops at its limit and still writes a report of what it has.
- [ ] Every paid session leaves a trace, its steps and its cost.

## Money
A session is estimated at $0.40 to $0.80 with Claude Opus 5.6, from the price and size of our build requests. It has not
been measured. The hard limit is $1 for each app.

| Run | Sessions | At most |
|---|---|---|
| A first try | 3 | $3 |
| Measuring the agent | 16 | $16 |
| The first real measurement | 12 | $12 |

We ask for the first $3, and then again with real prices. The free parts need nothing.

## Out of scope
- Repairing what it finds. It reports, and a person or the lead decides.
- Running in the Studio before a person sees their app. That comes only after the measurement, because a false alarm
  there would hold up a good app.
- Real phones and Android. It uses the closed browser of the checks, so it can't see how the home screen draws a widget.
- The voice assistant, apart from the app's own tools.
- Apps with a changed version. The first pass grades each app as it is now.

## Open product questions
1. **What do we build first?** Options: A (all of it, in the order above), B (only the free part, then decide).
   **Recommendation:** A. The free part comes first in any case, and it can't judge promises.
   → *Answer:* A, up to the first paid run. (approved 2026-12-29)
2. **May the first try cost up to $3?** **Recommendation:** yes, once steps 1 to 4 of the build order are done.
   → *Answer:*
3. **Will the owner judge 10 apps by eye?** **Recommendation:** yes. Without it we can't tell whether the opinion on looks
   means anything.
   → *Answer:*

## Other ways we looked at
- **Only more fixed checks.** Free and exact, but code can't know what "remind me gently" means for one person's app. We
  take this as the first step.
- **An AI that reads the code and looks at pictures.** Cheapest, and quick to build. It never uses the app, so it reports
  bugs that aren't there and misses those that need three taps. We rejected it.
- **An agent with a free browser.** It could try more, but every tap is a paid reply, and its bugs are hard to repeat. A
  list of steps can be replayed as it is.

## Risks / what could go wrong
- **It is too kind.** The same family of models builds and grades. Planted faults show it, and code decides the verdict.
- **False alarms.** A wrong expectation can fail twice too. Every bug names its promise, and good apps are part of the
  measurement.
- **We tune the builder to please it.** Four of the 12 benchmark briefs stay held back, as today.
- **It makes the Mac slow.** Planting five faults means five builds. They run one after another, in the test browser.
- **Private words.** Real apps come with what a person wrote. Reports stay in `.evals/`, which git ignores.

## Engineering decisions (proposed, for the lead to settle while building)
- New code goes to `builder/src/quality/`. It imports the checker, browser, gateway, budget and trace, and changes them
  only where a step is missing.
- The agent runs through `PiAgent` with four tools: `use_app`, `hand_in_use`, `read_file` and `report`. It gets no tool
  that writes files. A planted fault is an exact text replacement that our code applies to a copy.
- `use_app` takes the step form of `tryShape` from PR 8. New steps: open the widget, press it, move the clock, and compare
  what the widget says with what the app shows.
- A replay uses the same code as `use_app`, in a new page with new data, so what the agent saw is what is repeated.
- Tests on a planted fault run only `scenario.json`, not the whole check.
- The benchmark's `Grader` stays as it is. Where a brief exists, both run, and a disagreement is looked at by hand.
- The agreed plan comes from the project's record in the Studio, or from `handed.json` in a benchmark run.
- `LIMITS.reviewUsd` already holds back $0.50 of each build for a later review. That is where the money would come from if
  this ever runs in the Studio.

## The first paid try (2026-12-29)

Three real apps, $2.33 of the agreed $3, about 5 minutes each. The first session was cut off at $0.43 with nothing handed
in, because each request sets aside its highest price. Since then walks are handed in by number, pictures come only on
request, and the code is read in a second conversation. After that an app cost $0.62 to $0.65.

| App | Verdict | Promises | Bugs | Own tests |
|---|---|---|---|---|
| Side Quest | works | 8 of 8 | none | not judged, the money ended |
| Sound Diary | works | 8 of 8 | none | noticed 4 of 5 faults |
| Life in Pixels | could not tell | 5 of 8, 3 could not tell | 1 small, confirmed | noticed 4 of 5 faults |

What a person checked afterwards: the bug is real (a note ends at a limit without a word), and so are both missed faults
(no test looks at the order of sounds, or at the number of each kind of day).

Still open:
- **Promises about looks.** No step can prove "every month has the same squares". One session called such a promise kept,
  with steps that prove little, and another said it could not tell. They need a place of their own.
- **Later versions.** The plans that were kept are of versions 1 and 2, and the apps are versions 3 and 4. The report says so now.
- **Trust.** Three apps say nothing about how many faults the agent misses. That is what the measurement is for.
