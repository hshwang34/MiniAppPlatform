# Plan for the structure of the code

**Status:** done, in pull requests #15, #16, #18, #19 and #21 · **Updated:** 2026-12-29

The code does what it should, and its rules are tested. It is hard to read because a few files and functions do too much,
one feature exists twice, and nothing keeps the format the same. This plan changes the shape and not what the product does.

What is still long is listed in `tools/sizes.json`, each with a reason. The longest is `builder/src/mockup/chat.ts`.

## What was wrong, measured before the work

| Where | Today | Why it is a problem |
|---|---|---|
| `builder/src/steps.ts` | One function of 514 lines | An experiment that lost (D-109), and a second copy of handing over, failing and cleaning up |
| `builder/src/run.ts` | `runBuilder` is about 400 lines, with 16 variables that are reassigned along the way | No stage can be read or tested alone |
| `builder/src/check.ts` | 1,135 lines, of which the class `Trial` is over 800 | Seven kinds of checks share one object |
| `builder/src/` | 35 files side by side, from the server to the price table | The folder doesn't say what belongs together. `check.ts` and `checks.ts` are easily confused |
| `builder/src/simulator/simulator.ts` | One function of 351 lines | State, saving, building and web requests in one closure |
| `builder/src/service/studio.ts` | 932 lines | Requests, the talk with the designer, building and signing in one class |
| `core/.../Gateway.kt` | 1,163 lines, about 40 public functions | Installing, the board, access, tools, history and undo in one class |
| `core/.../Access.kt`, `Calls.kt` | `Rights` is about 600 lines, `Calls` about 640 | Rules, questions and saving are mixed |
| `app/.../ui/PlatformUi.kt` | `Screens` is 234 lines | Navigation, opening Studio, notices and gestures in one composable |
| `phone-agent/.../Agent.kt` | `answer` is 287 lines | Over a dozen values that change in one loop |
| Format | No formatter or linter. Over 4,000 lines are longer than 140 characters, and nearly 900 lines of TypeScript are longer than 200 | The first thing a reader notices |

## Rules for every step

1. **Moving and changing are separate commits.** A commit that moves code changes nothing else, so it can be reviewed quickly.
2. **A bug gets its test first,** and the test must fail on the old code.
3. **What the AI reads stays the same, byte for byte.** A changed instruction changes the apps, and only a paid comparison
   would show it. Before step 2, a test records the hashes of the instructions, the requests and the tool descriptions.
   Only step 2 may change it, and only by removing entries.
4. **Saved data and messages stay the same:** the database, project files, checkpoints, the Studio API and `schema/`.
5. **No new layers for their own sake.** A new class or file needs a name that says its one job. No `utils`, no `helpers`,
   no interface with a single use.
6. **Existing tests are not rewritten to pass.** Only their imports change when code moves.
7. Only the affected tests run on the Mac. The full suite runs once per PR, on GitHub.

**A guide, not a law:** functions up to about 80 lines and files up to about 500. Lists of data, interfaces and simple
layouts may be longer.

## The steps

### 1. Land what is finished
The cleanup on `code-quality` has eight bug fixes and the first splits. `develop` has moved on, and a trial merge shows no
conflicts. The merged code still needs its tests.

**Done when:** all checks pass on GitHub and it is merged.

### 2. Remove what lost
- Delete `steps.ts`, `step-saves.ts`, `steps.test.ts` and the Studio tests for it.
- Take the switch `--builder` out of `serve.ts`, `studio.ts` and the benchmark, with `earlier`, `sameAs` and `onUnproven`.
- Keep what the one builder uses from `jobs.ts` and `technical.ts`: the widget's rules, the locked tests and the drawing.
  Remove the four roles, and their parts of `template/STEPS.md`.
- A project that was saved by the four-agent builder must still open. A test covers it.
- Record the removal as a decision. Brief 017 and its numbers stay.

**Done when:** nothing but the history mentions the four agents, and an old project opens.

### 3. The build, in stages
`runBuilder` becomes a short function that reads like the process. The parts get a folder, `builder/src/build/`.

| File | Its one job |
|---|---|
| `run.ts` | The order: prepare, make the app, make the widget, hand over, clean up |
| `options.ts`, `report.ts` | What goes in, what comes out, and the limits |
| `instructions.ts` | What the agent reads, now in `jobs.ts` and `run.ts` |
| `turn.ts` | One turn of the agent: its limits, its cost, and how it ended |
| `app-check.ts` | Checks, remembers what passed, and says what to repair |
| `hand-over.ts` | The safety check and handing over. The only way an app gets out |
| `run-folder.ts` | The working folder, checkpoints, the report on disk, and deleting |
| `tests-first.ts`, `technical.ts`, `checkpoint.ts` | As today |

**Bug to fix here:** when the run folder can't be written, for example because the disk is full, the working folder stays
and the report with the money spent is lost. Deleting and returning the report must not depend on that write.

**Done when:** no function is over 80 lines, each stage has a test of its own, and the test of rule 3 is unchanged.

### 4. The checks, by what they check
A folder `builder/src/check/`. `Trial` becomes a small `Stage` that opens the app with given data and a given time. The
quality agent has a class of that name too, so one of them gets another name, or they become one if they fit.

| File | Checks |
|---|---|
| `checker.ts` | The order of the checks, and the result |
| `source.ts` | Rules that need no browser: markup, effects, design |
| `screens.ts` | Opens, presses, layout, an empty app and a full one |
| `tools.ts` | Every tool, and that the screen hears about changes |
| `scenarios.ts` | The app's own tests, and whether they prove anything |
| `saving.ts` | Failed saves, midnight, data from the version before |
| `outside.ts` | Access to the phone and the internet |
| `widget.ts` | Drawing, pressing, sizes |

`checks.ts`, which only holds types, becomes `check/result.ts`.

**Bugs to look at here:** when a check is stopped, is it really stopped, and is a tool call always closed? The benchmark
also keeps running after its time is up.

**Done when:** each file can be read alone, and the same apps give the same problems in the same order.

### 5. The rest of the builder
- **Folders for the 35 files.** `app/` for the format of a mini-app (source, manifest, plan, listing, catalog, kit),
  `build/`, `check/`, `deliver/` (versions, signing, sending) and `agent/` with the sandbox, the relay and the budget.
  Only `cli.ts`, `serve.ts` and `make.ts` stay at the top.
- **`service/studio.ts`** keeps the requests and the queue. The talk with the designer, the build and the signing become
  three classes that get what they need, and not the whole Studio.
- **`simulator.ts`** becomes a class for the state and one for the web requests.
- **`mockup/chat.ts`** is split only where a part has a clear job of its own.
- The table of parts in `builder/README.md` follows the folders.

**Done when:** a new reader finds any part from the folder names, and the parts below the service don't import it. What they share, such as its events, has a file of
its own.

### 6. The core
`Gateway` stays the one door, because every permission passes it. It becomes thin and hands on to:

| Class | Its one job |
|---|---|
| `Installs` | Installing, updating, removing, left-over files |
| `Tiles` | The board |
| `ToolCalls` | Calling a tool, the changes that wait, confirming and cancelling |
| `History` | Activity and undo |
| `Saving` | Writing records with a receipt, and the limits on room and speed |

- **`Rights`** is split into the rules, which only decide, and the questions, which ask the person and save the answer.
- **`Calls`** keeps the page and its tickets. Asking, remembering and judging answers from outside become `Fetches`.

**Bug to fix here:** `confirm` marks a change as saved before the save is certain, and puts it back afterwards if it fails.
In between, a second tap can hear "already saved" when nothing was. The mark must come after the save.

**Errors nobody sees:** core ignores several without a trace. It gets one small way to report them, without private text.

**Done when:** the public functions of `Gateway` are the same, no core test needed a change, and tests for permissions,
confirming and undo cover each new class.

### 7. The Android screens
- **`PlatformUi.kt`:** the routes, a state holder for navigation and opening Studio, and the bar become three parts.
- **`LibraryScreen`, `AccessScreen`, `StudioScreen`, `Home`:** state on top, and parts that only draw below.
- **Work during drawing** moves into effects or view models.
- **`AddViewModel`** uses the same way to reload as the others. Two older kinds of small button become one.
- The 18 files in `ui/` get folders by place: home, app, access, activity, you.
- Before and after, the same screens are photographed in the emulator and compared, in light and dark.

**Done when:** the pictures are the same, and each large screen has a preview or a test without an emulator.

### 8. The phone assistant
It is good enough and parked, so only its shape changes. `Agent.answer` gets a class for the state of one answer, and one
function for each kind of reply. The 235 tests of the harness must pass unchanged.

### 9. Tests that don't run today
- The database and its migrations are only tested on an emulator, so GitHub never runs them. First we try them without
  one. If that doesn't work, GitHub gets a small emulator job for them.
- `ScreenTest.kt`, with 1,320 lines, is split by screen.

**Done when:** a broken migration fails on GitHub.

### 10. Format and guards, last
- **ktlint** for Kotlin and **Biome** for TypeScript. Before adding them, we check their licenses, activity and support
  for our versions.
- One commit only for the new format, listed in `.git-blame-ignore-revs`, when no other branch is open.
- The checks fail on wrong format, and on new functions over the limit. Today's exceptions are listed by name, so the
  list can only get shorter.
- `CONTRIBUTING.md` tells how to run both.

## Order and pull requests

| PR | Steps | Depends on |
|---|---|---|
| A | 1 | – |
| B | 2, 3, 4, 5: the builder | A |
| C | 6, 9: the core and the database tests | A |
| D | 7, 8: the screens and the assistant | C |
| E | 10: the format | B, C and D, and no other open branch |

B and C touch different files, so they can be made at the same time. The Mac runs one heavy check at a time.

**The main risk** is other work on the same files. While B is open, no other session should change `builder/src/`.

## Not in this plan
- New features, other designs, or other words in the app.
- Changes to the database or to saved files, also where a column is used for something else than its name says.
- Text in `strings.xml`. It is only worth it once the app gets a second language.
- The large lists of test requests, and the old experiments in `spikes/`.

## Questions for the owner
1. **Can two more switches of experiments go?** "The technical plan first" (D-110) lost its place to the tests (D-117), and
   "try the unfinished app" is off in the product. Only the benchmark still uses them. **Recommendation:** delete both in step 2.
2. **One reformat of all the code?** It makes the biggest visible difference, and old branches will be hard to merge after
   it. **Recommendation:** yes, as the last step.
