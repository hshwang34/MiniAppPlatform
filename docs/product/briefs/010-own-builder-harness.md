# 010: Our own harness for building apps

**Status:** draft · **Owner:** PM · **PR:** none · **Updated:** 2026-12-23

This is a design. No code has been written for it and no paid AI run was made. API facts come from the official docs, read on 2026-12-23 and linked at the end. Amounts marked "calculated" are arithmetic from published prices, not measurements.

## Problem
A coding agent is a model plus a program around it. The model only reads text and writes text. The program, called the **harness**, sends the requests, runs the tools, keeps the history, and decides when to stop.

Today most of our harness is somebody else's. [`claude.ts`](../../../builder/src/agent/claude.ts) starts the Claude Agent SDK, which runs the loop inside a separate program of about 324 MB. We can't see or change much of how it works, and a build that is cut off can't continue. The loop is also the part of an agent most worth understanding, and here it is hidden.

## Who it's for
- The person making an app, who wants it to work, cost little, and survive a computer restart.
- Anyone reading this repository to learn how a coding agent works.

## What success looks like
- The same description gives an app at least as good as today's, for about the same money and time.
- If the computer stops halfway through a build, the build continues where it was.
- A newcomer can read the loop from top to bottom and explain every line.

## Words used here

| Word | Meaning |
|---|---|
| Token | A piece of text, often part of a word. The API charges per token. |
| Tool call | A structured request from the model, such as "write this file". Our code does the work. |
| Tool result | Our answer to a tool call, sent in the next request. |
| Turn | One request to the model and one reply. |
| Step | One turn plus running every tool it asked for. |
| Context | Everything the model sees in one request: instructions, tools and the whole history. |
| Prompt cache | The API's short-term copy of the start of a request. Reading it costs far less than sending it new. |
| Effort | A setting for how much the model thinks and writes. We use `medium`. |

## 1. What the Agent SDK does for us today

The API remembers nothing between requests. Each request must carry the whole conversation so far. An agent is a loop around that:

1. We give the SDK the instructions, the request, photos, tools and limits.
2. It sends them to Claude, together with the definitions of its own file tools.
3. Claude replies with text, tool calls, or both.
4. The SDK checks that each tool is allowed, runs it, and adds the result to the history.
5. It sends the longer history again.
6. When Claude replies without a tool call, or a limit is reached, it reports a result.

| Job | What the SDK does | What we would do |
|---|---|---|
| **Loop** | Repeats steps 2 to 5 | **Build it.** The basic loop is short. The failure cases are most of the work. |
| **File tools** | Supplies `Read`, `Write`, `Edit`, `Glob` and `Grep` | **Build** reading, writing and editing. Our apps are small enough to do without search. |
| **Our tools** | Passes calls to `submit_plan`, `check_app` and `offer_layouts` | **Build** a small dispatcher. The tools are already ours. |
| **History** | Keeps it, and summarizes it when it gets very long | **Build** keeping it. Leave out summaries (see part 2). |
| **Retries** | Tries again after a temporary failure and tells us. We stop it when the key or the credit is the problem | **Build it.** |
| **Permissions** | Runs only the tools we listed and refuses the rest | **Build**, but simpler: a tool that doesn't exist can't be called. |
| **Prompt caching** | Marks what to cache | **Build it.** Two markers on each request. |
| **Stopping** | Limits turns and money, and reports why it ended | **Build** the turn limit and the reasons. Our own budget is already stricter. |
| **Sessions** | Saves the conversation in a file and can resume it by ID | **Build it**, together with the app's files. |
| **Extras** | Subagents, skills, hooks, web search, shell | **Skip.** We already turn these off. |

These parts are ours already and stay:

- **The relay** ([`relay.ts`](../../../builder/src/relay.ts)) is the only way to the API. It holds the real key, refuses unknown fields, and sets money aside *before* each request. The SDK's own money limit is compared after a reply arrives, so it can be passed by one reply.
- **The budget, the checks, the sandbox for building and trying out apps, signing and versions.**
- **The final check and repair rounds** in [`run.ts`](../../../builder/src/run.ts). The agent can't skip or change them.

**What nothing does today:** continue after a crash. The SDK saves its conversation, but `run.ts` keeps the files, plan, budget and counters in a temporary folder or in memory. After a restart, [`studio.ts`](../../../builder/src/service/studio.ts) reports the build as interrupted. This is a gap in our code, not in the SDK. It could be fixed with either harness.

## 2. The design

### The loop

This is the idea, not the final code:

```ts
while (true) {
  if (overLimit(build)) return stop('limit');

  await save.requestStarted(build);              // save point 1
  const reply = await askClaude(build.history);  // through the relay
  await save.replyReceived(build, reply);        // save point 2

  if (!['tool_use', 'end_turn'].includes(reply.stop_reason)) return handleOther(reply);

  build.history.push({ role: 'assistant', content: reply.content }); // exactly as it arrived
  if (reply.stop_reason === 'end_turn') return 'finished';           // the final check decides if it is done

  const results = [];
  for (const call of toolCalls(reply)) results.push(await runTool(call, build));

  build.history.push({ role: 'user', content: results }); // one result for each call
  await save.stepFinished(build);                // save point 3
}
```

It becomes a second `CodingAgent`, next to the SDK one, behind the [interface](../../../builder/src/agent/types.ts) we already have. Drawing layouts and building apps can then use either one, which also makes the comparison in part 3 fair.

### States

The loop is always the same. The state says what is allowed now and what the person sees.

```mermaid
stateDiagram-v2
  [*] --> plan
  plan --> write: plan accepted
  plan --> stopped: not possible, or declined
  write --> check: Claude asks, or says it is finished
  check --> write: Claude's own check passed
  check --> repair: problems found
  repair --> check
  check --> done: final check passed
  check --> stopped: no repairs left
  write --> stopped: limit, cancel or error
  repair --> stopped: limit, cancel or error
```

| State | Allowed | Leaves when |
|---|---|---|
| **plan** | `submit_plan` | The plan is accepted, or the app isn't possible or is declined |
| **write** | File tools, `check_app` | Claude asks for a check or ends its reply |
| **check** | Nothing. Our code is working | The checks pass or fail |
| **repair** | File tools, `check_app` | Claude asks for a check or ends its reply |
| **done** | Nothing | The app goes on to approval and signing |
| **stopped** | Nothing | The reason and the cost are shown |

Search words and test requests for the assistant are made in these states too. Part 6 shows where.

Two rules matter here:

- **"Finished" is a claim, not a fact.** Only the final check, run by our code, leads to `done`.
- **The list of tools never changes during a build.** A tool used in the wrong state gets an error such as "Call submit_plan first." Changing the list would lose the cache, and could make the API refuse the conversation.

### Tools

| Tool | What it does | Errors it gives back |
|---|---|---|
| `submit_plan` | Records the plan (exists) | The plan is incomplete |
| `read_file` | Returns one file | No such file, with the list of files that exist |
| `write_file` | Creates or replaces one file | The path isn't allowed, or the app is too large |
| `edit_file` | Replaces one exact piece of text | Found 0 times, or more than once |
| `check_app` | Runs our checks, returns problems or pictures (exists) | No checks left |

Choice 5 below could change `write_file` and `edit_file`.

**File tools can't reach the computer.** The SDK's program needs a sandbox because it opens real files. Ours can keep the app's files in memory, as a list of names and contents, and accept only the names [`source.ts`](../../../builder/src/source.ts) already allows. Our code then writes them to the build folder. There is no path that leads outside the app, because no path from Claude is ever opened. Building and trying out the app still happens in the sandbox. This changes a safety boundary, so it needs its own tests and a security review.

**Input is never trusted.** Every tool checks its input before doing anything. A bad call gets a result marked as an error that says what to do instead. If one reply has several calls, they run in order, so "write two files, then check" works in one turn.

### How check results go back to Claude

1. **Claude calls `check_app`.** The answer is the tool result: a list such as `[types] src/App.tsx: …`, or pictures of the app if everything passed. A failure is marked as an error.
2. **Claude says it is finished, but the final check fails.** There is no open call to answer, so the problems go in a new user message. This is a repair round. We allow two, as today.

The checker stops at the first group that fails, so Claude doesn't see layout problems while the code doesn't compile. Text from the app is only ever placed inside tool results, because the API docs advise treating it as untrusted there.

### Keeping the context small

The best way is to not put things in:

- Show the three supplied files once in the instructions, as today.
- Answer a write with "Saved", not with the file.
- Shorten a long list of problems *before* it is first sent, and say how many were left out.
- Make pictures small before they are first sent.

What we must not do is tidy up later. Claude Opus 5.6 returns its reasoning in sealed blocks, tied to everything before them. If we change the instructions, the tools or an old message, the API answers with a 400 error. So the history **only grows**. Replies go back exactly as they came, including blocks that look empty.

We don't need summaries at first. The model accepts 1 million tokens, and a build should stay far below that. We will record the size at each step to confirm it.

### Prompt caching

Without a cache, every turn pays full price for the whole history again. For Claude Opus 5.6, a million input tokens cost $4 new, $5 when written to the cache, and $0.20 when read from it.

*Calculated example:* 25 requests that start at 15,000 tokens and grow by 2,000 each time. Input costs about **$3.90** without a cache and **$0.50** with one.

We put two markers in each request: one after the instructions, and one on the last message. Three rules keep it working:

- The start of the request must be identical every time. The date goes in the first message once, not in the instructions.
- The cache lasts 5 minutes and each use renews it. A longer pause costs one full write.
- The API looks back only 20 positions for an earlier entry, so one step must not add more than that. A run of tool calls, or of results, counts as one.

Every reply says how much came from the cache. We save that number, because a broken cache gives no error, only a higher bill.

### Limits

Limits are checked by our code. Asking a model to stop is not a limit.

| Limit | Value today | When it is checked |
|---|---|---|
| Money | $5 per app, $0.50 of it kept for a later review | Before each request, by the relay |
| Turns | 80 in each round | Before each request |
| Time | 20 minutes | All the time. It cancels a request that is running |
| Checks Claude can ask for | 12 | Before each check |
| Repair rounds | 2 | After each final check |
| Size of one reply | 16,000 tokens | By the API |
| Continuing after a crash (new) | 3 times, *Proposed* | At the start |

All of them are saved, so a restart doesn't reset them. Time while the computer was off doesn't count.

### When a reply isn't normal

| What happens | What we do |
|---|---|
| `tool_use` | Run the tools and go on |
| `end_turn` | Run the final check |
| `max_tokens`: the reply was cut off | Discard it and run none of its tools. Ask once more for smaller pieces, then stop |
| `refusal`: Claude declined | Run none of its tools. Stop and say so |
| `model_context_window_exceeded` | Stop. This would mean a mistake in our limits |
| `schema_enforcement_failed` | Only with strict tools, which we don't plan to use. Treat as an error |
| Errors 429, 500 and above, or a lost connection | Wait and try again, up to 4 times. Follow the API's `retry-after` and `x-should-retry` when present |
| Errors 400, 401, 402, 403 | Stop at once. Trying again can't help |
| An answer from our own relay that the money is gone | Stop with the reason "limit" |
| Anything unknown | Stop with an error. Never guess |

A reply can also break off in the middle. Its tools never run, because a tool runs only after the whole reply has arrived with the reason `tool_use`. The full amount set aside for it counts as spent.

### What is saved, and how a build continues

There are three save points in each step. Each save is written to a new file, forced to disk, then renamed, so a half-written save can't replace a good one.

| The computer stops… | What is on disk | What happens next |
|---|---|---|
| after save 1, waiting for Claude | "Request sent, up to $X set aside" | Count $X as spent and send the same request again |
| after save 2, running tools or the final check | The full reply, and the files from *before* it | Go back to those files and run the same tools, or the final check, again |
| after save 3 | The whole step | Send the next request |

Running a tool twice is safe because we first go back to the earlier files. A check can simply run again. `submit_plan` must not show the plan to the person twice, so it looks at whether one is already saved.

A save holds:

- the exact instructions, tool list, model and settings the build began with, even if the builder has been updated since
- the whole history, unchanged
- the app's files, the plan, and the state
- money spent and set aside, turns, checks, repairs and time used

It never holds the API key. It does hold the person's request and photos, so it stays in the builder's private folder and is deleted when the build ends.

This also needs a change in `run.ts`, which must accept a saved build, and in the service, which must offer to continue it.

### Changes to our own parts
- **Relay:** pass on `retry-after`, `x-should-retry` and the request ID. It drops them today. Cache markers on individual blocks already get through, but the API's shorter form, one `cache_control` for the whole request, is refused.
- **Budget:** it must be able to start from saved amounts.
- **New direct dependency:** the official client `@anthropic-ai/sdk`. Version 1.25.0 is current, is licensed Apache-2.0, and is already installed because the Agent SDK uses it. It assembles streamed replies correctly, which is easy to get wrong. We turn off its own retries, so that each try is saved and counted.

### Why not the client's ready-made loop?
The official client has a "tool runner" that does the loop for you. It is in beta, and its docs suggest writing the loop yourself when you need approval steps, your own logging or conditions. We need to save between the reply and the tools, and we want every part of the loop to be readable.

## 3. How we compare it with the SDK version

### First, without money
A **scripted model** plays prepared replies through the real relay. [`claude.test.ts`](../../../builder/test/claude.test.ts) already does this for the SDK. It proves that the harness works. It says nothing about how good the apps are.

It must cover:
- a whole build: plan, write, failed check, repair, pass
- every row of the "isn't normal" table
- each limit, including one reached during a repair
- bad tool input, a path outside the app, and a tool in the wrong state
- the history only growing: each request begins with exactly the previous one
- the program being killed at every save point, then continuing to the same app without passing any limit

### Then, with real Claude
Both versions get the same 10 descriptions, model, effort, instructions, limits and checks. They take turns going first.

| # | Description | What it tests |
|---|---|---|
| 1 | Log my mood every day and see my year as colored squares | The app we know best |
| 2 | Count the glasses of water I drink each day | Very simple |
| 3 | Track habits and show how many days in a row I kept them | Dates |
| 4 | Keep a list of books: want to read, reading, finished | Moving items between groups |
| 5 | Write down my workouts with sets, repetitions and weight | Items with several fields |
| 6 | Show which plants need water today | Results worked out from dates |
| 7 | A packing list I can reuse for each trip | Copying and resetting |
| 8 | Split shared costs between friends and show who owes whom | Correct arithmetic |
| 9 | Add a note to each day (a change to app 1) | Changing an app without losing data |
| 10 | Take a photo of each meal with the camera | Not possible yet, so it must say so before writing code |

| Measure | How |
|---|---|
| Passes every check | Final check, no hand edits. For 10: explained without writing code |
| Repairs needed | Failed checks and repair rounds |
| Cost | The relay's total, the same for both |
| Time | From request to result |
| Use of the cache | Share of input read from it |
| The assistant finds the tools | Share of test requests that find the right tool (part 6) |
| Recovery | Three of the builds are killed halfway. Do they finish, and at what extra cost? |
| Would you use it? | The owner looks at the apps without knowing which harness made them |

**Recovery needs care.** Today the SDK version can only start over, so its extra cost is the lost work. That compares our two pieces of code. It doesn't show that the SDK can't recover.

**What 10 descriptions can show.** Results differ from run to run. 9 against 4 means something. 9 against 8 doesn't. We will report both numbers and not call a small difference a win.

**What it would cost (calculated).** 20 builds cost about $17 at the $0.86 our one real build took after its layout was chosen, or $30 at our earlier $1.50 estimate. If every build reached its limit, it would be $100, which is more than the whole $75 for this stage. The three recovery tests add to that. Nothing runs until the owner approves an amount.

*Proposed* rule for switching: ours passes at least as many descriptions, less one; its middle cost and time are no more than a quarter higher; and all three stopped builds finish. Until then the SDK stays the default.

## Acceptance criteria
- [ ] The scripted model takes a sample app from description to passing the real checks, using our loop.
- [ ] A build killed at any save point continues and gives the same app, without passing any limit.
- [ ] No request changes anything that was sent earlier in the same conversation.
- [ ] A tool from a cut-off, declined or broken reply is never run.
- [ ] No file tool can read or write anything outside the app.
- [ ] The API key is never in a save, a log or a report.
- [ ] The SDK version still works and can be chosen with one setting.
- [ ] The comparison gives a table for both versions from one command, with the scripted model.
- [ ] The real comparison runs only after the owner approves its cost.

For teaching the assistant (part 6):
- [ ] A new app without search words, or without two test requests for each tool, doesn't pass.
- [ ] A test request copied from a search word is refused, and so is changing or removing one from the plan.
- [ ] The scripted model fixes a miss after one message from the check.
- [ ] A miss that remains is in the report and doesn't stop the app.
- [ ] No test request is in a signed package.

## Out of scope
- The assistant's harness and its search, which are separate work. The words it searches are in part 6.
- Other AI providers and models on the phone. The design doesn't prevent them.
- Several agents working together, a shell, or web access for the agent.
- Removing the SDK. That is decided after the comparison.

## 4. Choices for the owner

Choices 1 to 5 are about the harness. Choice 6 belongs to part 6. Each has a real cost on both sides. The recommendations are only that.

1. **Who decides when to check the app?** This is the central question of agent design: how much freedom does the model get?
   - **A. Claude decides**, by calling `check_app`. Our final check always follows. *For:* flexible, and the same as today, so the comparison is fair. *Against:* it can check too early or too often. In the first real build it checked six times before the final one.
   - **B. Our code decides**, and checks after every reply that changed files. *For:* predictable, and Claude can't forget. *Against:* it checks half-written apps.
   - **C. Fixed stages**, each with its own request: plan, write everything, check, repair. *For:* easiest to understand and test. *Against:* Claude can't look at its work and change its mind.

   **Recommendation:** A first, then try B as an experiment. Changing the loop and the control at once would hide which one made the difference.
   → *Answer:*

2. **What does Claude see after a failed check?** Feedback is what lets an agent correct itself.
   - **A. The list of problems**, as today. *For:* short and simple. *Against:* Claude can't tell whether its last fix helped.
   - **B. The list, compared with the last check:** fixed, still there, new. The lines of code around each problem are included when we know them. *For:* shows progress, and saves reading the file again. *Against:* more code, and slightly longer messages.
   - **C. A second model explains the problems first.** *For:* may help with confusing errors. *Against:* costs more, is slower, and can be wrong.

   **Recommendation:** B, for both harnesses, so the comparison stays fair.
   → *Answer:*

3. **What happens to old history?** A long history costs money and can distract the model.
   - **A. Keep everything.** *For:* simplest, and the cache makes it cheap. *Against:* old errors and old file versions stay in view.
   - **B. Let the API hide old tool results.** This is a beta feature that doesn't break the sealed reasoning. *For:* a smaller context. *Against:* it breaks the cache each time. Calculated: hiding 20,000 tokens when 30,000 follow them pays for itself only after about 36 more requests.
   - **C. Start a new conversation for each repair round**, with only the plan, the files and the problems. *For:* a fresh look. *Against:* Claude forgets why it wrote the code that way.

   **Recommendation:** A. Try C later if repairs go in circles.
   → *Answer:*

4. **What do we save, so that a build can continue?**
   - **A. The conversation and the files, at three points in each step.** *For:* loses at most one reply. *Against:* the most code, and the most cases to test.
   - **B. Only the plan and files, after each step.** Claude continues in a new conversation. *For:* much simpler, and still works if the model or tools change. *Against:* it forgets its reasoning and may repeat work.
   - **C. Nothing. Start over.** *For:* no work. *Against:* loses up to 20 minutes and $5.

   **Recommendation:** A. It teaches the most, and it shows why "write it down before you do it" matters. B is a good fallback if a saved conversation is refused.
   → *Answer:*

5. **How does Claude change a file?**
   - **A. It always writes the whole file.** *For:* one tool, and it can't fail to match. *Against:* a small fix to a long file costs as much as writing it, and output is the most expensive kind of token.
   - **B. Whole files for new ones, exact replacement for changes.** *For:* small fixes are cheap. *Against:* a replacement fails if the text isn't exactly right, which costs a turn.
   - **C. The API's built-in text editor tool.** *For:* its format is built into the model. *Against:* it adds 974 tokens, works only with Claude, and our relay refuses it today. We still have to write the file handling.

   **Recommendation:** B, and count how often a replacement fails.
   → *Answer:*

6. **Who writes the test requests for the assistant?** A test is worth little if its author knows the answer. Part 6 explains what they are for.
   - **A. The same Claude, before it writes the tools.** The first requests are part of the plan and can't be changed later. *For:* almost free, and written before any search words exist. *Against:* the same model still writes both, so they share its habits.
   - **B. The same Claude, together with the tools.** *For:* simplest. *Against:* it can write requests that its own words are sure to match.
   - **C. A second, cheaper model that sees only the plan and the list of tools.** *For:* the fairest test. *Against:* another model to call and pay for, and its odd requests can cause needless repairs.

   **Recommendation:** A, then compare it once with C to see how much A flatters us.
   → *Answer:*

## 5. Build order

Each step runs by itself and ends with something to look at. Steps 1 to 7 use the scripted model and cost nothing.

| Step | What we build | What you can run at the end | What it teaches |
|---|---|---|---|
| 1 | One request through the relay, with no tools | A command that prints one reply and its cost | What the API sends and returns |
| 2 | The loop, the plan and the file tools | The scripted model plans and writes a small app | What an agent is |
| 3 | Checks and repair, as a second `CodingAgent` | A sample app that fails, is repaired and passes the real checks | Feedback, and who decides "done" |
| 4 | Limits, retries and every unusual reply | A run for each failure, with the reason shown | Why most of a harness is about failure |
| 5 | Caching, with a report of size and cost at each step | A table showing what was read from the cache | Why the history only grows |
| 6 | Saving and continuing, and the button for it | Kill the build, start it again, see it finish | Saving before acting |
| 7 | The comparison tool | The full table for both versions, with the scripted model | How to measure an agent |
| 8 | The real comparison, after approval of its cost | The real table, then a decision about the default | Whether it was worth it |

**Teaching the assistant (part 6)** is a second track. It is in the code that both harnesses share, so neither track waits for the other. Only T3 has to come before step 8, so that both harnesses are measured with it. All three steps cost nothing.

| Step | What we build | What you can run at the end | What it teaches |
|---|---|---|---|
| T1 | The check alone, with plain keyword search. Words and requests are written by hand for our two test apps and kept beside them. No change to the manifest | A command that prints each request, what it found, and what it should have found | Why finding a tool is a search problem |
| T2 | The new fields, after both sides agree. First the phone accepts them, then the builder writes them | The scripted model writes poor words, gets the misses back, and improves them | Feedback about words instead of code |
| T3 | The check among many other apps, and the same cases run through the assistant's own search | One table: found in the builder's search, and found in the assistant's | Whether a test predicts real use |

Until step 6 is done, a cut-off build still starts over, as today. Step 3 changes the safety boundary for files, so the security review happens there.

## 6. Teaching the assistant

The builder makes apps, and the assistant uses their tools. With 100 apps there may be 2,000 tools, so the assistant first searches and shows its model about five. A tool that isn't found might as well not exist. The builder knows best what an app is for, so it writes the words for that search.

The format is agreed in a separate brief, *011: How new apps teach the assistant their tools*. It is *Proposed*, so names here may change. The builder writes two things:

- **Search words** go into the manifest and to the phone: what the app is for, other names for its data, and ways a person would ask for each tool.
- **Test requests** stay with the builder: sentences a person might say, and the tool each one should find.

*Example:* a mood app has the shared "Change Day entry" tool. A search word for it is "Correct my mood from Monday". A test request is "I got yesterday wrong, it was fine". They share no important word, which is what makes it a fair test.

### Where it happens

| State | What is made |
|---|---|
| **plan** | 3 to 6 requests the person might make of the assistant, and two that this app can't do. No tools exist yet, so these can't be fitted to them. From here on they can't be changed or removed |
| **write** | The tools, then their search words in `app.json`. In `scenario.json`, Claude names the right tool for each request from the plan and adds more, until each tool has two |
| **check** | Our code tests the words. It needs no model, no browser and no internet |
| **repair** | Claude changes the words, a description, or the tools themselves |

`scenario.json` is a good place because it never goes into the signed package, and it is already saved with each version of the app.

### What the check does

**First, the rules.** These block the app, like any other mistake in `app.json`:

- Every tool has its words and its test requests, within the limits.
- No test request is the same as a search word, or nearly the same.
- Two tools don't share a search word.
- Every request from the plan is still there, word for word.
- No search word repeats a long text from the example items.

**Then, the search.** Each request is searched twice:

1. **Among this app's tools.** The right one must be in the first two. Five would prove nothing, because a small app may have only five tools.
2. **Among a fixed set of other apps that we wrote (from step T3).** The right one must be in the first five. The set is the same for everybody. The builder never learns which apps a person has.

A request may name two right tools. "Yesterday was good" adds an entry if there is none, and changes it if there is.

The first version uses SQLite's keyword search, which is already part of Node, so it adds no dependency. Node still calls that part a release candidate.

**What a first trial showed.** This search was tried on one made-up mood app with five tools and ten possible requests:

| | Right tool first | Right tool in the first two |
|---|---|---|
| Name and description only | 3 of 10 | 4 of 10 |
| With search words | 5 of 10 | 8 of 10 |

This is one app, with words and requests by the same author, so it is a hint and not a result. It suggests that the words help and that asking for first place is too strict. It also showed a limit: of two *impossible* requests, one still found something. A keyword search nearly always finds something. So the requests an app can't do are kept for testing the assistant's model, and the builder's check only reports them.

### What Claude gets back

A miss is sent with the reason, not only the fact:

```text
[assistant] "Switch Tuesday from sad to calm" should find change-day.
It found find-day, then add-day. change-day came third.
Matched in find-day: "How was I feeling last Tuesday?"
Fix the words of change-day or find-day, or their descriptions. Don't copy the request.
```

Often the best repair is not a new word. If two tools are always confused, they may be one tool, or their descriptions may not say when to use which.

**A miss doesn't stop the app** *(Proposed)*. The app still works by touch, and a keyword search makes mistakes of its own. Misses are added to the result of a check that Claude asked for. It gets at most two tries. If some remain, the app goes on, and the report lists them. A miss in the final check never starts a repair round. We can make this stricter once we know how well the check predicts the assistant's own search.

### What it costs

*Calculated*, at Claude Opus 5.6's price for output and about 20 tokens for a sentence:

| | Small app (1 kind of data, 1 own tool) | Larger app (3 kinds, 4 own tools) |
|---|---|---|
| Tools, with the shared ones | 5 | 16 |
| Sentences to write | 27 | 82 |
| Writing them | about $0.01 | about $0.03 |
| Each extra try, with 60,000 tokens of history in the cache | about $0.04 | about $0.04 |

So it adds about $0.01 to $0.11 to an app. The one we made cost $1.45. Running the check costs nothing. Option C of choice 6 would add a small extra call.

### When Studio changes an app

- **The check always runs on every request**, old and new. It is free, and a new tool can take requests away from an old one.
- **Claude writes words only for tools that are new or changed**, and for those that now miss. The rest stay.
- **Old requests stay**, because they are saved with the version. If a tool is removed on purpose, its requests go with it or move to the tool that replaces it.
- **An app made before this gets words for everything** the next time it is changed. Until then it is found by its names and descriptions.
- **New words alone shouldn't turn the assistant's access off.** Today any difference in a data type or tool does that, on the phone and in the builder. Search words give no new rights, so both sides should leave them out of that comparison. Changed tools and descriptions still turn it off, as today.

### What it doesn't prove
- The assistant may use a different search. T3 compares the two with the same cases.
- Finding a tool is only the first step. Choosing it and filling it in depend on the assistant's model, and are measured on that side.
- The same model writes the words and most of the requests. Real requests will be stranger. A way to learn from those, with the person's permission, is not designed yet.
- Words in languages other than English need another way to split and shorten words. The trial was only in English.

## Engineering decisions (filled in by the lead while building)
- *Proposed:* put the new harness behind the existing `CodingAgent` interface, beside the SDK one.
- *Proposed:* keep the app's files in memory, so that no path from Claude is opened.
- *Proposed:* use the official API client, but neither its loop nor its retries.
- *Proposed:* a request that finds the wrong tool is reported and tried again, but doesn't stop the app.
- *Proposed:* the assistant check is in the shared checks, so it works with either harness.
- If the owner approves this brief, D-010 (use the Claude Agent SDK) needs a new entry beside it. It chose the SDK because our own loop is "much more work". That is still true. What changed is that we want to understand and control the loop, and to continue after a crash.

## Risks / what could go wrong for users
- **Worse apps at first.** The SDK's tools and defaults have had far more use than ours will have. That is why it stays the default until the comparison.
- **Higher cost without an error.** A broken cache changes only the bill. The report in step 5 and the budget guard against it.
- **A saved build that can't continue.** The sealed reasoning works only in the same account and with an unchanged history. If the API refuses it, we fall back to a new conversation with the saved files.
- **Private data on disk.** Saves hold the request and photos. They stay in a private folder and are deleted when the build ends.
- **Words written for the test.** Claude could fit its words to the test requests. Fixed requests in the plan, the copying rule and the set of other apps make that harder, not impossible.
- **Private words in a package.** A search word could repeat a name from the person's request, and packages can be shared. The instructions forbid it, but our code can't recognize every name.
- **More to maintain.** The API changes, and the SDK follows it for us today. Afterwards we must do that ourselves.

## Not checked yet
- How large the context of a real build gets, and how much of it the cache covers. The first run didn't record either.
- How often the SDK retries. We only see that it does.
- Whether apps really stay small enough to work without a search tool. A change to a large app is the case to watch.
- Whether the builder's keyword search predicts what the assistant will find. The trial in part 6 used one made-up app.

## Sources
- Messages API: [handling tool calls](https://platform.claude.com/docs/en/agents-and-tools/tool-use/handle-tool-calls), [stop reasons](https://platform.claude.com/docs/en/build-with-claude/handling-stop-reasons), [errors and retries](https://platform.claude.com/docs/en/api/errors), [tool runner](https://platform.claude.com/docs/en/agents-and-tools/tool-use/tool-runner), [text editor tool](https://platform.claude.com/docs/en/agents-and-tools/tool-use/text-editor-tool)
- Context: [prompt caching and prices](https://platform.claude.com/docs/en/build-with-claude/prompt-caching), [what must not change in a conversation](https://platform.claude.com/docs/en/build-with-claude/preserved-thinking/prefix-checks), [context editing](https://platform.claude.com/docs/en/build-with-claude/context-editing), [compaction](https://platform.claude.com/docs/en/build-with-claude/compaction)
- Search: [SQLite's keyword search](https://www.sqlite.org/fts5.html), [SQLite in Node](https://nodejs.org/docs/latest-v24.x/api/sqlite.html)
- Agent SDK: [how its loop works](https://code.claude.com/docs/en/agent-sdk/agent-loop), [sessions](https://code.claude.com/docs/en/agent-sdk/sessions), [permissions](https://code.claude.com/docs/en/agent-sdk/permissions)
