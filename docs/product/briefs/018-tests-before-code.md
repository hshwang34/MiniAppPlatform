# 018 — The builder writes the tests before the code

**Status:** accepted on 2026-12-29 (D-116), the default for new apps · **Owner:** PM · **PR:** — · **Updated:** 2026-12-29

## Problem
The builder writes the app and also the tests that show it does what the person asked. In the builds whose traces we
read, it usually wrote both in one reply, with the tests near the end. So the tests can follow the code instead of what
was agreed.

We looked at 19 finished apps, without any AI:
- We found no broken promise where we checked the code.
- About 22 of 108 agreed statements were not fully tested, by our own reading.
- We put 12 faults into finished apps, in places where we expected gaps. The apps' own tests missed 10. For example, a
  diary in the wrong order still passed.

So the known problem is weak tests, not broken apps. That the late order causes it is our guess, and this tries it.

## Who it's for
Anyone who approves a plan, taps "Build it" and trusts "Tried in the app, and it works".

## What success looks like
- When we say that a statement was tried, its test would notice if it were not true.
- At least as many apps are finished.
- A build costs at most a quarter more than today.

## The design
One agent and one conversation, in an order that our code decides.

| Step | The agent writes | Goes on when |
|---|---|---|
| 1. Plan and tests | A short plan, `app.json` and `scenario.json` | Every agreed statement has a test or a reason why it can't have one, and every test fails on the empty app. Then both files are locked |
| 2. App and tools | The code | The locked tests and today's fixed checks pass |
| 3. Widget and listing | Both, from the finished app | Today's checks for them pass |

- **One agent.** Four agents cost 62 percent more for four apps ($7.75 and not $4.78), and much of that was reading the
  work again at each handover ([brief 017](017-builder-in-steps.md)).
- **The app and its tools stay together,** because they share the code that saves. What the tools are called and what
  they take is settled in step 1, since the tests call them.
- **The plan is shorter.** It says what is saved and which cases are easily missed. The list of files and the description
  of the drawing are gone, and real tests take the place of the "proofs".
- **A wrong test can be corrected,** with one of four reasons: a better name, more than was agreed, impossible, or a
  mistake in the test. At most six times in a build. Each correction is recorded, and goes through step 1's checks again.
- **A statement that no steps can show** is named with the reason, and the person is told that it was not tried.

**What this does not solve.** A weak test can still fail on the empty app and pass in a wrong one. If the agent
misunderstands the person, the tests and the app are wrong together. Tests don't say whether an app looks good.

## Decided by the owner
- One agent in three steps, and not a planner of its own.
- No new fixed checks for the order of a list or for pictures.
- The design should inspire the builder and not bind it. That is a separate change, so that we can tell the effects apart.
- At most $10 of AI for this work.
- After the results below: the three steps are the default for new apps.

## Acceptance criteria
- [x] No code is written before the plan, `app.json` and `scenario.json` have passed step 1.
- [x] Every agreed statement has a test named after it, or a reason why not.
- [x] A test that passes on the empty app is sent back.
- [x] After that the agent can't change either file, with its tools or in the folder.
- [x] A correction needs a reason, is recorded, and can't leave a statement without its test.
- [x] A build that breaks off after step 1 goes on with the same tests, still locked.
- [x] The listing is asked for in the last step.
- [x] A widget that fails for good doesn't take the listing with it.
- [x] No app is handed over before its tests are locked, and a try that goes on never locks tests that nobody checked.
- [x] Without the switch, the builder works as before.

Each of these has an automated test, in `builder/test/tests-first.test.ts`. Most use a scripted stand-in for the AI.

## How we decide
Start with one app, and read what it did. Then build the same requests both ways, with the same code, model and drawings.
Within $10 that is only a few pairs, so it can show a big difference or a clear fault, and no small one.

| What we measure | Why |
|---|---|
| Faults that the app's own tests notice, with the same faults in both | This is the problem above |
| Apps finished, and the independent checks they pass | An app that is never finished helps nobody |
| Cost and time | More order may mean more replies |
| Corrections, and how many were justified | Shows whether the lock is worth having |

## Results
**Four apps both ways, 2026-12-29.** A sleep diary, a family calendar, a running log and a plant diary. Same code, model,
requests and drawings. Today's builder ran as in the Studio, with its technical plan.

| | Today's builder | Three steps |
|---|---|---|
| Apps finished | 4 of 4 | 4 of 4 |
| Independent checks passed | 64 of 64 | 64 of 64 |
| Planted faults that the app's own tests noticed | 17 of 20 | 19 of 20 |
| Cost | $2.72 | $2.83 (4 percent more) |
| Time | 776 s | 869 s (12 percent more) |
| Requests to the AI | 27 | 27 |
| Locked tests corrected | – | 0 |

We chose five faults for each app from its agreed statements, before we read the code or the tests. All eight apps passed
their tests without a fault.

- **The order held in all four builds.** Today's builder wrote its tests after the app's code in all four, in the same reply.
- **Today's builder didn't bend its tests here.** It wrote them once and never changed them.
- **The gain is small.** Both extra faults are in the plant diary: a diary in the wrong order, and any care counted as
  watering. In the other three apps both sides noticed the same 14 of 15.
- **Both missed the same one:** the sleep diary in the wrong order. Writing tests first doesn't prevent a weak test.

**What this can't tell.**
- Four small apps can't show a small difference. Two faults in one app can be chance.
- The three steps also bring new rules on how to write a good test. We can't tell the order and the rules apart.
- The plant diary with three steps was built first, and its result was known before the comparison began.
- No build needed a correction, so that part has only been tested with the stand-in.

An older build of the plant diary, without a technical plan, noticed 3 of the same 5 faults.

Spent: $5.55 of $10. The runs are in `builder/.evals/builder/` of the worktree `tests-first`, with their traces.

## Out of scope
- Changes to an app that is already there. They keep today's way.
- A second agent that plans or verifies.
- More freedom in the design, and the house style as a guide. Next, if this is settled.

## What others found
- [AgentCoder](https://arxiv.org/html/2312.13010v3): a tester that never saw the code wrote 88 to 90 percent correct tests.
  One agent that wrote both got 52 to 61 percent. These were small functions, with older models.
- [A study of tests given before the code](https://arxiv.org/html/2402.13521v2): GPT-4 Turbo solved 9 to 13 points more
  small tasks, and 3 points more of the harder ones. The tests for the small tasks were written by people.
- [A study of agents that write their own tests](https://arxiv.org/html/2602.07900v2): asking for more or fewer made no
  significant difference to the bugs they fixed.
- [Anthropic](https://www.anthropic.com/engineering/harness-design-long-running-apps): the builder and an evaluator agreed
  on what "done" means before the code. They warn that a mistake in a detailed technical plan spreads.

None of them tried tests by an AI for small phone apps, so our own comparison decides.

## Risks / what could go wrong for users
- **A wrong test bends the app.** The builder may follow a bad test and never correct it. We look for this by hand.
- **Clumsy names.** Names chosen before the screen may read badly.
- **More waiting before anything is seen.** The plan and the tests come first. The wait has to say so.

## Engineering notes
- The switch is `testsFirst` in `src/run.ts`. The Studio turns it on, and the benchmark has `--tests`.
- The order and the lock are in `src/tests-first.ts`. The rules for the agent are in `template/STEPS.md`.
