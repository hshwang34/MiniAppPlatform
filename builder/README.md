# Builder

Makes a mini-app from a request. A coding agent writes the app in a sandbox, and the builder type checks it, builds it and tries it in a locked-down browser. Only an app that passes every check is accepted.

By default a prepared agent stands in for the AI, so nothing here costs money or needs a key. Claude can be switched on. On 2026-12-22 it made its first whole app, a mood calendar, for $1.45. A separate AI checks every finished app for harm. [A quality agent](#find-out-how-good-a-finished-app-is) can judge finished apps, but is no part of a build.

## Try it

It needs macOS, Google Chrome and Node 24.16 or later. On Linux the checks and the tests run too, with `bubblewrap`, `socat` and `ripgrep`, but building with `--agent claude` doesn't: its program needs a local port, which the sandbox library opens only on macOS.

Node 24.16 must be the **active** version in your terminal, not just installed. Check with `node --version`. The commands below stop with a message if it is older.

```bash
npm run setup
```

```bash
npm test
```

```bash
npm run check-app -- template
```

The last command checks any app folder. Add `--shots <folder>` to keep the screenshots. `npm run app` lists the other commands. To use another Chromium browser, set `MINIAPP_BROWSER` to its program.

## Shape an app with your own AI key

This is new. It has been tried with Claude, but OpenAI and Google only with prepared replies. You say what you wish for. A designer asks what it needs to know, offers a few directions, and shows drafts you can tap through in a browser. You say what to change, or put on another look for free with `/wear soft pink`. This command doesn't build the app. [Brief 010](../docs/product/briefs/010-own-builder-harness.md) explains the idea.

Put a key in `builder/.env`, which git ignores: `ANTHROPIC_API_KEY`, `OPENAI_API_KEY` or `GEMINI_API_KEY`. **This costs money:** at most $1 for a conversation, unless you add `--limit`.

```bash
npm run mockup -- --model anthropic/claude-opus-5-6
```

It uses [Pi](https://github.com/earendil-works/pi) (MIT) to talk to the AI services. Your key goes only to its own service. Conversations are kept in `.mockups/`, which git ignores too.

### In the browser

This page has the whole experience without a phone: a designer that asks and offers directions, photos as part of the request, drafts you can tap, looks, the real build, and the finished app with its data.

```bash
npm run simulate
```

Open the address it prints in Google Chrome. **Photos** and **Take a photo** add pictures to what you say: a sketch of the app, something whose look you like, or a list to copy. You can also paste them or drop them on the page. Each is drawn again first, which removes its location. Click **Point at something** to show which part you mean. **Ready to build** asks the designer whether everything is clear. You then see what the app will do and what was guessed, and only **Build it** starts the build. Later wishes become a draft first too. **Note a problem** writes to `notes.md` in the conversation's folder under `.mockups/`. Add `-- --continue` to go on with the last conversation. **This costs money:** at most $5 for the drafts of one app, and $5 for each build.

The designer's instructions are in `template/MOCKUP.md`. How the apps look is decided in one file, `template/DESIGN.md`: its values become the style sheet, its rules are given to the designer, and its limits are checked after each drawing. The parts the designer composes from are in `src/mockup/house.css`, and `src/mockup/house.ts` draws the instruments (a field of dots, a ring, bars, a dial, a track, a week) from one line each. An app may add up to three objects of its own. `src/mockup/looks.ts` still holds eight ready-made themes, which only older conversations use. The fonts are Geist, Geist Mono, IBM Plex Serif and Doto, and for the older themes JetBrains Mono, Newsreader, Nunito and Pixelify Sans, all under the SIL Open Font License 1.1. Each license lies beside its font in `template/src/kit/`. [culori](https://culorijs.org) (MIT) turns the themes' colors into CSS.

The page is a tool for making the product and no part of it. Only this computer can reach it, and a finished app runs under the phone's page rules, as a separate site.

### Find out if the designer got better

Made-up people make apps in the same page, at the size of a phone. A small AI plays each one: it sees only the screen, types short messages, loses patience and leaves. A stronger AI then judges the conversation and the screenshots with 13 checks from `src/evaluate/`. Time and money are measured by code.

```bash
npm run evaluate -- --label "shorter questions" --compare .evals/<an earlier run>
```

It prints the results and writes `report.html` next to the screenshots, in `.evals/`, which git ignores. Seven people take part, and three more are held back: `--people held-back` is only for a last check, because a designer that was tuned on them proves nothing. **This costs money:** about $1.20 for seven people. All runs together stop at $10, unless you change the limit.

Look at the screenshots yourself too. Seven people are a small sample, so a difference of a few points means little, and made-up people are more patient and polite than real ones.

### Find out if the app builder got better

Twelve briefs, in the form the designer hands over, are built by the real builder. Then each finished app is used in a browser the way a person would, with 13 to 17 checks: the main task by touch, saved data after reopening, none and hundreds of items, long text, other days and time zones, a night left open, a save that fails, a small screen with large text, the assistant's tools, and errors. Controls are found by their role and name, never by how the code is written. "Could not tell" is counted apart from "failed".

Try the benchmark itself first. It uses prepared good and broken apps, takes a few minutes and is free:

```bash
npm run benchmark -- --self-test
```

**This costs money:** expect $7 to $11 for the eight open briefs, and never more than `--limit`. The most one app may cost (`--most`, $3) is set aside before it starts, so the last apps are left out when too little remains. Allow about an hour.

```bash
npm run benchmark -- --model anthropic/claude-opus-5-6 --label "before" --limit 15
```

After a change to the builder, run it again with the same words and drawings, and compare:

```bash
npm run benchmark -- --model anthropic/claude-opus-5-6 --label "after" --limit 15 --same-briefs .evals/builder/<before> --compare .evals/builder/<before>
```

An app's listing (its tagline, card, wish sentence, requests and pictures) is graded apart, so that a good app with a weak listing is not called broken: whether every part is there, whether what it says it keeps is really saved, whether a tool can do each request, and whether anything personal slipped in. An app counts as "not made" when its listing was still refused after every repair, as in the product, where such an app is finished without one.

Everything is kept in `.evals/builder/`, with a `report.html`: finished or not, checks, requests, tokens, dollars, time, and why apps were sent back. Ctrl+C stops it. `--continue <run>` makes what is missing, also with a higher `--limit`. `--grade <run>` tries the finished apps again after the checks changed, for free. `--rounds 2` builds each brief twice and costs twice as much.

- For each number, the report says whether chance alone could explain the difference. Eight apps show only large differences. A difference in a single check proves nothing.
- Four briefs are held back: `--briefs held-back` is only for a last check, because a builder that was tuned on them proves nothing.
- It can't see a fault that hides behind a special word or a rare screen, or code that ignores the agreed style sheet. Listings are compared by their words, so a person has to judge whether they read well.
- It can't tell whether an app is beautiful or pleasant, whether the assistant picks the right tool from a spoken wish, or how the app behaves on a phone. It measures only Pi, not the Claude SDK. No brief has photos, because mini-apps can't show any yet.
- The prices of the first real run may differ. The estimate comes from a few single builds.

To build a real request from the Studio once more, exactly as the person agreed to it, and to compare both ways of building with it (this costs money, at most `--most` dollars):

```bash
npm run again -- .studio/projects/<project> --model anthropic/claude-opus-5-6 --builder steps --most 3
```

It changes nothing in the project. Everything is kept in `.evals/again/`. What people write to the Studio is private, so there is no trace unless you add `--trace`, for a project of your own. `--continue <folder>` goes on from the steps that an earlier run saved.

### Break a build on purpose

### Find out how good a finished app is

The benchmark above measures the builder with prepared briefs. `npm run qa` looks at any finished app: a kept version, the newest one of an app, an app of a benchmark run, or plain files. Without `--model` it is free. It runs today's checks and compares the widget with the app in several states:

```bash
npm run qa -- .apps/<app id>
```

With `--model`, an agent first uses the app and its widget without seeing any code, and tries every promise the person agreed to. Then it reads the code and the tests, and plants a few small faults in copies to see whether the app's own tests notice. **This costs money:** at most `--most` ($1) for one app and `--limit` ($3) in all. What one app may cost is set aside before it starts.

```bash
npm run qa -- .apps/<app id> .apps/<another> --model anthropic/claude-opus-5-6 --limit 3
```

- The agent only proposes. Code repeats each finding twice from the start, and what doesn't fail both times is a note. Code also decides the verdict: works, works with problems, broken, or could not tell.
- An older app that misses a rule of today is still tried, from the files that were built then.
- The agreed plan is read from the Studio's projects beside the app. `--plans <builder folder>` looks in another copy of this repository, and `--plan <file>` names one. Without a plan, the names of the app's own tests stand in for it, and the report says so.
- Everything is kept in `.evals/quality/`, with `report.html` and a page for each app. What people agreed to is private, so there is no trace of the agent's work unless you add `--trace`. The apps themselves are never changed.

To find out how far the agent can be trusted, let it look for faults we know. `practice` is for trying changes, and `full` (12 broken and 4 good apps) is the measurement. **Both cost money.** A fault is found only when the agent's steps fail on the broken app and work on the good one.

```bash
npm run qa -- --measure practice --model anthropic/claude-opus-5-6 --limit 5
```

**Learning from builds.** `npm run lessons` reads the reports of all builds that were kept in `.evals`, or in the folders you name, and counts what our own checks refused, with the most common first. It uses no AI and costs nothing. The file it writes begins with a task for a reviewer who did not write the rules: a fresh agent or a person, who says for each problem whether the app, the instructions, the check or the message was at fault. Nothing is changed by itself. The file quotes apps and tests, so it stays on this computer.

To see what a crash costs with real AI (at most about `--most` dollars), with one of our own briefs that a benchmark run has handed over:

```bash
npm run crash -- .evals/builder/<run>/sleep-1/handed.json --model anthropic/claude-opus-5-6 --at "Working on the screen" --fail 2
```

`--at` ends the service without a warning at the first line that holds these words, as when the computer loses power. `--fail 2` lets the AI service answer two requests after that and no more. Each time the service is started again and "Go on" is chosen, until there is an app. Everything is kept in `.evals/crash/`.

`npm run benchmark` and `npm run again` build as the Studio does when `--tests` is added: the tests come first and are locked. `--plan` is the way before that, with only a technical plan first. With `--try`, the builder may also open its unfinished app and do a few steps in it (`src/tryout.ts`). The Studio doesn't offer that yet.

### Read what an agent did, step by step

Both trials keep a trace of each app or person in the run's folder, under `traces/`:

- `<name>.jsonl` holds one line for each step, written as it happens, so a crash or Ctrl+C loses nothing before it. A `request` has its purpose, model, settings and only the messages that its conversation has not had before. An `answer` has the text, reasoning and tool calls, tokens, dollars, seconds and errors. A `tool` has its input, output and time. A `check` has everything it found, and `outcome` is the end.
- `<name>.html` shows the same with a timeline. `report.html` links to it, and `--report <run>` writes it again. It holds its pictures itself, runs no script and loads nothing.
- `pictures/` and `instructions/` hold each file once, named after its SHA-256.

Each trace begins with what is needed to do it again: the commit, whether files were changed, the models, the instructions and the number of the format. In the builder's trace, a request is for the first version, a repair (after a failed check) or the last touches (after a passed one). In the designer's, it is for the designer, the person or the judge. An app that was stopped and made again has both tries in one file, and the summary counts the last. A request that failed without a known price is shown with the whole amount that was set aside for it, as the budget counts it.

Tracing only listens: agents get the same with and without it, and if it can't write, it says so once and the work goes on. It is on for these two trials and for `npm run qa -- --measure`, and with `--trace` for `npm run again` and `npm run qa`. Real work in the Studio is traced only when you ask for it (see "Keep a trace of the Studio's work"), because what people write there is private. API keys are taken out of everything it writes. Still, `.evals/` holds whole conversations and stays on this computer. The older Claude SDK agent is not traced, because the trials don't use it.

The code is small and our own (`src/trace/`), and needs no new package. Messages keep the form Pi gives them, and requests and tools are noted from Pi's own requests and events. Pi's session file belongs to its command line program, which we don't use, and has no place for our checks, budget or roles. OpenTelemetry's conventions for generative AI divide the work the same way (`chat` and `execute_tool`), so a trace could be exported later. But they are still marked as in development, and a span is written only when it ends, so a crash would lose the request that was open. Showing one would also need another program or service.

## Put an app on a phone

You need your own signing key and an Android build that trusts it. The main [README](../README.md) explains both. `ANDROID_HOME` must be set, and one phone or emulator connected.

```bash
npm run app -- add test/apps/rain
```

It prints the new app's ID. Use it here:

```bash
npm run app -- send <id>
```

Then open MiniApps on the phone, go to **You**, tap **Install a mini-app** and choose the package from Downloads. To make a second version, change the folder and run `add` with `--app <id>`. `back <id> 1` brings version 1 back as a new version.

## Harmful apps

Some apps are not made: ones that pass for a real company or person, collect passwords, PINs or card numbers, watch someone in secret, or help with violence, self-harm, hate, sexual harm, crime or a dangerous dose. Dark or sad subjects are fine. [`src/safety/policy.ts`](src/safety/policy.ts) has the whole text, and every agent reads that same text.

A request passes five stops that don't depend on each other:

1. A separate AI, the safety check, reads the words and photos before anything is drawn.
2. The designer and the builder decline by themselves.
3. The safety check reads the agreed plan before the build.
4. Plain code refuses fields that hide what is typed or ask the phone for a password, card or code. It looks in the files and on the running screen.
5. The safety check reads the finished app, with its code and pictures, before anyone sees a preview.

If the safety check gives no answer, nothing goes on. It runs with `anthropic/claude-haiku-5-5` when there is an Anthropic key, and otherwise with the model that draws. Choose another with `--safety-model`. The log holds the kind of harm and never the words.

Try it with made-up requests. **Both cost money:** about $0.03 for the first with Haiku, and about $4 for the second, which switches the safety check off to see what the designer and the builder do alone.

```bash
npm run safety -- --apps
```

```bash
npm run safety:agents
```

It has limits. An AI can be wrong in both directions, and it can't know what someone will do with a harmless app. Someone who runs their own copy of this code can take the stops out.

## Run the service for Studio

```bash
npm run serve
```

It needs your signing key and listens only on this computer. When it starts, it shows a pairing code to type or paste into Studio once. Studio uses the code to check that it really talks to this service before it sends anything, and then accepts only this service's certificate. Anyone with the code can use the service, so don't share that output. The code and the certificate's private key are in `.studio/pairing.json`, which only you can read.

If someone else may have the code, make a new one. This ends the old pairing at once, also while the service runs:

```bash
npm run app -- new-code
```

Requests, events and examples are in [`contract/studio-api/`](contract/studio-api/README.md). Projects are kept in `.studio/`, which git ignores.

The stand-in makes one of two prepared apps, whatever you describe: a run planner that uses the weather block if your first words speak of runs or weather (try "A run planner with the weather"), and else a shelf of books. To use Claude instead, put `ANTHROPIC_API_KEY` in `builder/.env`, which git also ignores. **This costs money:** at most $5 for one app, with all its drafts, builds and later changes.

```bash
npm run serve:claude
```

To build with a key from OpenAI or Google, or with Claude without its SDK, use Pi and choose a model. It has made real apps with Claude. OpenAI and Google have been tested only with prepared replies. The same $5 limit holds.

```bash
npm run serve:pi -- --model openai/gpt-6.2-sol
```

1. The person describes an app, with photos if they like. Each photo is drawn again, which removes its location and other hidden data.
2. A designer asks at most a few questions, offers two or three ideas as pictures, and draws a draft. The person changes it by talking, and can go back to any earlier draft.
3. When they say they are ready, they see what will be built. Nothing is built before they choose Build it.
4. The agreed draft is built and checked, and the person sees a preview of the real app.
5. Only after they approve it is the app signed. A later message draws the next version first, and the app they have stays as it is.

The phone never gets what the AI wrote as markup. The service draws each draft in its own closed browser and sends pictures, plain words and the places of the parts.

The stand-in designer is free too: it asks one question, shows two ideas and always draws the same shelf of books. With `serve:claude` or `serve:pi` the designer is real and draws with `anthropic/claude-sonnet-5-6`, at most $2 for each conversation. Choose another with `--draft-model`.

That limit of $5 for a whole app is the default with real AI. To set another, add `--most`. An app that reaches it stops and says so. Nothing more is drawn or built for it, but a checked app that waits for approval can still be signed.

```bash
npm run serve:pi -- --model anthropic/claude-opus-5-6 --most 3
```

To start with a plan and layouts instead, as before the design conversation existed:

```bash
npm run serve -- --flow plan
```

### Keep a trace of the Studio's work

To see what the agents did for each app, step by step, start the service with `--trace`. It works with `--agent pi`, and `npm run make -- <name> start` takes it too:

```bash
npm run serve:pi -- --model anthropic/claude-opus-5-6 --trace
```

Each project then has its own folder, `.studio/projects/<id>/traces/`, in the same form as the traces of the paid trials:

- `design.html` holds the whole conversation, with a part for each round: the designer, its drawings and the safety check.
- `build-1.html` holds the first build, `build-2.html` the second, and so on. A build that goes on after a crash is a new one. It shows the first version, repairs, last touches and the widget apart, with every check, its pictures, the time and the dollars.

The service prints where each page is. **A trace holds everything the person wrote, their photos and what the AI answered**, also words that they took back or that the safety check turned away. It stays on this computer, only your own user account can read it, and it goes when the project is deleted. Without `--trace`, none of this is kept. API keys are taken out. After a crash, the page is written at the next start with `--trace`, up to the step that was open.

Projects are kept until you delete them, with their photos. Stop the service first:

```bash
npm run app -- projects
```

```bash
npm run app -- delete-project <id>
```

This can't be undone. Finished versions of the app stay in `.apps/`.

## Make one app without a phone

`npm run make` takes the same steps as Studio, one for each command, through the same service code. Give the app a short name. Everything about it is kept in `.made/<name>/`, which git ignores, so a step can follow hours after the one before.

```bash
npm run make -- shelf start "Keep a list of my books"
```

Without `--agent` this is free: the prepared designer and the prepared app answer, and you still get a really checked and signed package. Use it to try the whole way first.

With real AI, put the key in `builder/.env` as above. The script reads it from there, takes it out of its environment at once, and never prints or saves it. **This costs money.** `--most` is a hard limit for this one app, with all its drafts, builds and later changes. It is $3 unless you say otherwise, and it is fixed when you start.

```bash
npm run make -- pixels start "A year of days, one dot for each" --agent pi --model anthropic/claude-opus-5-6 --most 3
```

If the key is kept in another file, name that file yourself. Nothing is copied:

```bash
node --env-file=<path to the file> src/make.ts pixels start "A year of days, one dot for each" --agent pi --model anthropic/claude-opus-5-6 --most 3
```

Each step prints what the designer said and what you can do next:

| Command | What it does |
|---|---|
| `npm run make -- pixels pick a1` | Answers what is open: a question, an idea (`d1`), the check before the build (`build` or `not-yet`), a failed check, or the preview (`approve` or `discard`). The choices are printed with the word to type. |
| `npm run make -- pixels say "Make the dots larger"` | Asks for a change to the newest draft. Add `v2` at the end to go back to that draft. After the app is signed, this starts its next version. |
| `npm run make -- pixels ready` | Asks for the check before the build. Nothing is built before you pick `build`. |
| `npm run make -- pixels show` | Prints everything so far. Costs nothing. |
| `npm run make -- pixels gallery` | Signs the finished app again with the key of this checkout and puts the package in `gallery/` at the top of the repository, which git ignores. Everything else comes from the version's listing, by package ID: `gallery/taglines.json` gets its tagline and `gallery/words.json` a general sentence such an app could be made from, never what the person wrote. The pictures the checks took of that version's first screen go beside it as `<package ID>.png` (light) and `<package ID>-dark.png`, 412 wide. Costs nothing. |
| `npm run make -- pixels listing <file>` | Gives a finished app the listing its build could not finish, from a `listing.json` as `template/AGENT.md` describes it. It is checked like any other, and nothing is built. |
| `npm run make -- pixels submit` | Puts the finished app in this computer's Playground, where similar wishes find it. The card is the one in its listing. It is refused while the builder's service is using that Playground. Add `--no-remix` if it may not be remixed. Needs the embedding model: `npm run playground -- model` gets it once (133 MB). Costs nothing. |

Where things end up, all in `.made/<name>/`:

- `pictures/`: every idea and draft, and the pictures of the finished app. Look at them before you pick.
- `cost.json`: what the app has cost so far, and its limit. Each step also prints "Spent $1.20 of $3".
- `<app>-<version>.miniapp`: the signed package, after you pick `approve`. Install it as in "Put an app on a phone".
- `studio/` and `apps/`: the project and its versions, as the service keeps them. Each build leaves a `report.json` with its own cost in the project's `runs/` folder.

A phone installs a package only if its Android build trusts the key that signed it. The package is signed with `.keys/dev-signing.key` of the checkout you run this in, and the Android build trusts `.keys/dev-signing.pub` of the checkout it is built in. So either run `gallery` in the checkout the app is built from, or put the same two key files in both checkouts first and build the app again. The `.made/` folder can be copied to another checkout as it is.

Run one step at a time for one name.

## How a run works

1. `src/run.ts` copies the template, or an app's latest version, into a new folder and starts the agent there.
2. The agent sends a plan, writes files and calls `check_app`, within limits on cost, time, steps and checks.
3. When it stops, the builder checks a fresh copy of the files itself. The agent's word is never enough.
4. A pass goes to `accept`. Anything else ends with a plain message, and nothing is installed.

**A build that breaks off can go on.** After every reply of the agent and with each check, the run saves its files, its technical plan, what the last check found, how far it was and what it had cost, in `checkpoint.json` in the project's `runs/` folder. When the AI service fails or the computer stops, the person is asked whether to go on or start over. Going on uses the saved files, and every check runs again. Tests that were locked stay locked, as long as neither the files nor the agreed statements have changed. If the app was done and only its widget and listing were missing, only those are made. A build that the person cancelled, or that was turned away, is not gone on with. The agent's conversation is not kept, so it reads its files again. A reply that was cut off in the middle is lost, and what it cost is not counted.

**A new app begins with its tests** (D-117, `src/tests-first.ts`). One agent works in three steps, in one conversation, and code decides when each one ends:

1. **Plan and tests.** It writes `app.json` and `scenario.json`, and hands them in with `hand_in_tests` and a short technical plan. Each agreed statement needs a scenario with its name, or a reason why no steps can show it. Every scenario runs on an empty app, and one that passes there comes back. Then both files are locked.
2. **App and tools.** Until the tests are locked, the checks refuse the app, and with Pi every other file is refused too. A locked file that was changed is put back before each check. `correct_test` changes one for a stated reason, at most six times, and the report keeps each change.
3. **Widget and listing.** Both are made from the finished app.

A change to an app has no such steps.

The agent writes `listing.json` in the last step: how the app is shown and found. It is text from an AI, so it is only data, with length limits and no unseen characters, and it never decides what an app may do. Its problems go back to the agent with all others. If the app works and only the listing still fails after the repairs, the app is handed over without one, and the person is told.

### In four steps

This is an experiment. One agent finished the same apps for less, so it stays the default ([the numbers](../docs/product/briefs/017-builder-in-steps.md#what-we-measured)).

`--builder steps`, for `npm run serve:pi`, `npm run benchmark` and `npm run again`, builds the same app another way. The order is in our code and never in the hands of an agent. Each step has an agent of its own, in a folder of its own. Only the files that belong to its job are read back, whatever it wrote.

| Step | Who | Writes | Goes on when |
|---|---|---|---|
| 1. Plan | Planner | The technical plan: what is saved, the main drawing, what is easily missed, and how each agreed statement can be shown | It covers every statement |
| 2. App | Builder | The logic, the drawing, the screen | It builds, opens at every hour, and its buttons work |
| 3. Proof | Verifier, who never hears the builder's reasons | The tests, taken from what the person agreed to | Every test and every fixed check passes |
| 4. Finish | Finisher | The widget, from the app's own drawing, and the listing | The whole app passes. If not, the app is handed over without them |

- **Nobody can bend a test.** The builder can't change the tests, and the verifier can't change the app. A finding counts only when it fails again. The builder can dispute a test, and the verifier then looks at the agreed plan once more.
- **The technical plan can be wrong.** When two repairs of the same problem fail, it is written anew, at most twice. What the person agreed to never changes without them.
- **Each step that passes is saved** in the project's `runs/<n>/steps/`, with the hashes of its files. The next try of the same request goes on from there. So do tests that were begun.
- **An app that opens but isn't proven** is shown to the person as pictures, after the safety check. It can't be approved or installed.
- **No step can use up the money of a later one.** What passed before the money ran out is handed over.

| Part | What it does |
|---|---|
| `template/` | What every app starts from, and the agent's instructions (`AGENT.md`) |
| `worlds/` | The library that older widgets are drawn from (`WORLDS.md`), with eight examples |
| `template/src/kit/theme.css` | **All colors, corners and fonts.** Replace this one file to change the look |
| `toolchain/` | The only packages an app may use |
| `src/service/`, `src/serve.ts` | The local service: requests, projects, events and the order of steps |
| `src/design.ts`, `src/plan.ts` | The layouts to choose from, and the plan that comes before any code |
| `src/browser/pictures.ts` | Draws layouts and cleans photos, in a browser without a network |
| `src/steps.ts` | The builder in four steps. `src/jobs.ts` says what each agent reads and may write, `src/technical.ts` holds the technical plan, `src/step-saves.ts` the saved steps, and `src/drawing.ts` compares the widget with its app |
| `src/agent/` | `claude.ts` runs Claude with its SDK. `pi.ts` runs any service, with the tools in `files.ts`. `scripted.ts` and `demo.ts` stand in for it |
| `src/sandbox.ts` | Runs a program that can read only listed folders and has no network |
| `src/relay.ts` | Holds the AI key. Passes on only known requests to fixed addresses, and drops them when a run stops |
| `src/checkpoint.ts` | Saves how far a build is, in one file that is replaced as a whole |
| `src/budget.ts` | The dated price table and the spending limit that every round of a run shares |
| `src/source.ts`, `src/manifest.ts` | Which files and descriptions are allowed |
| `src/build.ts` | Type check and build, both sandboxed |
| `src/gateway/fake.ts` | A small copy of the platform's gateway |
| `src/browser/` | The browser, scenarios and layout checks |
| `src/catalog.ts`, `src/kit.ts` | What an app may use of the phone and the internet, read from `schema/catalog.json`. The kit module, the agents' instructions and the agreed list are made from it each time, so a new entry needs no change here |
| `src/gateway/outside.ts` | Answers blocks, web addresses and notifications with made-up data |
| `src/browser/access.ts` | Tries an app with everything outside it that can go wrong |
| `src/compat.ts`, `src/versions.ts` | Changes that keep saved data, and going back |
| `src/safety/` | What may not be made, the AI that checks it, and the rules in plain code. See [Harmful apps](#harmful-apps) |
| `src/listing.ts`, `src/playground/card.ts` | The listing every finished version has: tagline, card, wish and three things to ask, with their checks |
| `src/playground/local.ts` | This computer's Playground. When it exists and its model is here, `npm run serve` with real AI looks in it for similar apps before it draws a new one |
| `src/gallery.ts` | Writes what the Playground reads from a listing |
| `src/explain.ts` | Turns a failed check into one question with at most two fixes |
| `src/deliver.ts` | Signs a finished version with `tools/package.mjs` and sends it to a phone |

## What stops an app, and what doesn't

A check may stop an app only for what would hurt a person: it breaks, loses something, shows something untrue, is unsafe, or isn't what was agreed. Looks and polish are advice in the instructions (D-115). An app's code can't change the checks.

| Stops an app | Only advice |
|---|---|
| It crashes, hangs, or writes an error, also with nothing saved, with 400 items and at the end of a year | Very large text |
| Something saved is lost, saved under the wrong day, or not shown | Motion, and a darker background in dark mode |
| What was agreed is missing, or a tool does something other than it says | Contrast between 3 and 4.5 to 1, and the edges of fields |
| The screen is too wide, words are cut off, or text can hardly be read (less than 3 to 1) | Names for screen readers |
| A button is covered, or smaller than 40 by 40 | Buttons between 40 and 48 |
| A refusal, no internet or a failed service leaves the screen empty or silent, or the app asks in a loop | A button to try again, the age of an old answer, and access to only a part |

A whole year can't be 366 buttons of that size. The year is a picture, each month is one button, and days are picked in the open month. The checks judge the month buttons and the open month, not the drawn days. `test/apps/rain` shows this.

Every app also has a widget for Home, in `src/Widget.tsx`: `load` reads what is saved, and `Widget` draws it for a small and a wide tile. If it has buttons, `press` runs when one is pressed, and what that changes is saved at once. The build makes a second page for it, `widget.html`, and the checks open that page with a session that can only read, press each button once with one that can save, at 170 by 136, at 170 by 200 as on the phone's home screen, and at 360 by 176. The rules are in `template/WIDGET.md`.

With real AI, a new app's widget is made from the app's own drawing in `src/Drawing.tsx`, with its colors and lettering, and the checks compare them (D-109). The stand-in, and apps that already have an older widget, use a **world**: a fish tank, a departure board, an old computer. `worlds/WORLDS.md` is a library of them in our own words, and eight have a finished example with its code, data and pictures. Once the app has passed, the agent gets the list, opens the ones it wants with `open_worlds`, and names three different ideas and its choice with `choose_world`. The worlds of the person's other apps are refused, and the widget says its own as `export const world`. `test/worlds.test.ts` runs the widget checks on every example. After a change to one, run it with `WRITE_PICTURES=1` to take its pictures again. A version from before there were widgets has no such page and stays valid.

## Limits to know about

- The checks are for quality. They are **not a security boundary**: an app could notice that it is being checked and behave differently later. The sandboxes hold a hostile build, and the phone's own rules hold a hostile app.
- The relay sets aside the most a request can cost before sending it, then charges what the reply reports. A reply that is cut off, or that doesn't report its use, keeps the whole amount. A run can therefore stop with some money unused.
- A crash loses the reply that was being written. What a build cost since it was last saved is not counted after a crash.
- Prices are in one table in `src/budget.ts`, with the date they were read. A model that isn't listed is refused. Update the table when prices change.
- `contract/page-rules.json` is copied from the Android code. A test fails when it falls behind, and `node contract/refresh.mjs` updates it.
- `contract/bridge-examples.json` runs against both gateways. After changing it, run `npm test` here and `./gradlew :core:test`.
- Both gateways also enforce `unique` in a data type, which allows only one item for each value, such as one for each day.
- The platform's basic data tools are not in the fake gateway, so a scenario can't call them. Instead, the checks open every app with the kind of items those tools can save, and make sure the screen loads again after a change.
- The checks use Chrome on a computer, not Android WebView. An app still needs a try on a phone.
- Nothing checks an app with the phone's largest text, or with TalkBack.
- After going back, an old screen that edits a newer item may drop fields it doesn't know.
