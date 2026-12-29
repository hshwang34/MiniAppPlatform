# 017 — A builder that works in steps, with a separate verifier

**Status:** building, approved by the owner on 2026-12-28 · **Owner:** PM · **PR:** — · **Updated:** 2026-12-28

## Problem
Some apps never get finished, and the person waits without knowing why. On 2026-12-28 a weather app was checked 11
times in 8 minutes, cost $1.52 to build, and stopped at the limit for one app. Nothing was installed. Another weather
app had stopped the same way earlier that evening. Simpler apps finished in four to six minutes, for $0.84 to $1.13.

What the run's report shows:

- **One agent does everything.** It writes the logic, the screen, the tests and the listing before the first check. A
  mistake in a test and a mistake in the app land in the same loop.
- **It tests its own work.** It wrote sample data that did not fit its own test, and then kept changing the sample.
- **A rule did not fit.** The app kept the latest forecast. The checks treated it as something the person had saved, and
  asked for the date rules of a diary. One of those rules failed in five checks in a row.
- **An error hid its cause.** Tests run in Auckland and Los Angeles. The same sample meant today in one and yesterday in
  the other. The error only said that a word was missing.
- **The limit stops a build early.** Before each request the most it could cost is set aside. The build ended with $1.36
  unspent.

## Who it's for
Anyone who taps "Build it" and waits. Most of all someone who asks for an app with live information, such as weather.

## What success looks like
- More apps are finished, and a simple app is not slower or more expensive than today.
- An app that stops halfway keeps what already works, and says in plain words what is wrong.
- The person can follow what is being tried, instead of reading "Checking the app" for minutes.
- A widget clearly belongs to its app.

## The design
Our code decides the order. An agent gets one job at a time, with only the files and tools for that job.

| Step | Who | Makes | Goes on when |
|---|---|---|---|
| 1. Technical plan | Planner (the strongest model) | What is saved, edge cases, and how each approved statement can be shown to be true | Every statement is covered |
| 2. App | Builder | The logic first, then the screen that uses it | It compiles, opens, fits the phone and follows the agreed design |
| 3. Proof | Verifier, then the builder for fixes | Tests written from the plan and run on the real app | The tests and all fixed checks pass |
| 4. Widget and listing | Builder | Both, from the working app | The widget and listing checks pass |

**Checkpoints.** After each step the files, the plan, the results and the cost are saved and never changed. A stop, a
crash or a limit goes on from the last checkpoint. A later step that breaks something can go back to one. Today a retry
gets the unfinished files as they were left, with no version known to be good.

**Two plans.**
- *The agreed plan* is what the person read before "Build it". Only the person can change it.
- *The technical plan* belongs to the planner and stays short. It may be rewritten after findings, at most twice. If a
  finding shows that the agreed plan can't be kept, the person is asked.

**The verifier.**
- It starts with a memory of its own. It gets the agreed plan, the technical plan, the code and the running app, but not
  the builder's explanations.
- It can't change the app, and the builder can't change its tests.
- A finding needs steps, what was expected and what happened. Our code runs the steps again before it counts.
- Only a broken statement or a failed fixed check blocks an app. Everything else is a note.
- If the builder says a test is wrong, the verifier must name the statement that the test proves, or drop the test.

**The fixed checks keep the last word.** Safety, saving, permissions, undo and layout are still judged by code. The
verifier adds to them and replaces none.

**No circles.** When the same problem is left after two repairs, the technical plan is looked at again. If it is still
there after that, the person gets one question.

**The widget** is made from the app's own parts. Step 2 puts the app's main drawing in a file that the screen and the
widget both use, with the same colors and fonts. The widget is still laid out for its own size, because it can't scroll
and is much smaller. This replaces "a world of its own" (D-098) for new apps.

**What we keep.** Pi still runs each agent. The relay, the hard limit, the file tools and the browser checks stay.

## Fixes that come first
They help today's builder too, and don't depend on the steps.
1. An app can mark a data type as a copy of outside information. The rules for a person's own entries then skip it. The
   checks confirm that the data really comes from outside, so the mark can't be used to get around them.
2. A failed test says which place and time it ran in, and which sample it read.
3. A retry is offered only when enough of the limit is left to do something.

## Acceptance criteria
- [ ] A step never starts before the one before it has passed. A test proves this for every step.
- [ ] After a stop at any step, the next run starts at the last checkpoint and does not pay for earlier steps again.
- [ ] The verifier's request holds none of the builder's messages.
- [ ] The builder can't write test files, and the verifier can't write app files. Tests try both.
- [ ] A finding that can't be repeated never blocks an app.
- [ ] A rewritten technical plan leaves the agreed plan unchanged, word for word.
- [ ] The same problem is never repaired more than twice in a row without a new plan or a question.
- [ ] The whole build stays within the limit for one app, whatever the steps do.
- [ ] An app that keeps a forecast passes. A diary that saves under the wrong day after midnight is still refused.
- [ ] A new app's widget uses a drawing, the colors and the fonts of its app.
- [ ] The build wait names the step, and what is being tried or fixed, using only steps that were really reported.

## How we decide
Build the same six requests with the old and the new builder: two simple lists, two that save by day and two with
weather. Compare finished apps, time, cost and problems found by hand.

- **Switch** if at least as many apps of every kind are finished, more weather apps are, and simple apps cost no more
  than a quarter more.
- **If only hard apps gain,** use the verifier for apps with outside information and skip it for simple ones.
- **If nothing gains,** keep the three fixes and leave the rest.

Six requests with two builders and a limit of $3 for each app cost at most $36, and probably about half. This needs the
owner's yes before it runs. Six requests show a direction, not a proof.

## Out of scope
- More services, and reading any web address.
- Several agents that write at the same time.
- Changing the designer, apart from asking it for statements that can be checked.
- Building in the cloud.

## Open product questions
1. **Should every app get the verifier?** Options: A (all), B (only apps with outside information or several screens).
   **Recommendation:** A for the comparison, then decide from the numbers.
   → *Answer:* A for the comparison. The rest is decided from its numbers. (approved 2026-12-28)
2. **When a build stops after step 2, may the person try the unproven app?** Options: A (no), B (yes, as a preview that
   can't be installed). **Recommendation:** B, because a working screen is worth seeing.
   → *Answer:* B, as a preview that can't be installed. (approved 2026-12-28)
3. **Should the limit for one app go up?** Options: A (keep $3), B ($6). **Recommendation:** A until the comparison shows
   what is needed, because more money hides a builder that goes in circles.
   → *Answer:* A, it stays at $3. (approved 2026-12-28)

## What others do
- **Anthropic** describes [a planner, a generator and an evaluator](https://www.anthropic.com/engineering/harness-design-long-running-apps)
  for long builds. A separate judge helped, because an agent is too kind to its own work. The judge also needed several
  rounds of tuning. With a newer model they removed the small build steps and judged at the end. They warn against
  technical detail in the plan, because a mistake there spreads. Their full setup cost $200 against $9 for one agent, for
  much larger apps than ours.
- **Replit** runs [tests in a separate agent](https://frontier.replit.com/automated-self-testing/) with a memory of its
  own, against apps that look finished and do nothing. It gives a median cost of $0.20 for a test session.

Neither describes rewriting the plan after findings. That part is our own idea and needs to prove itself.

## Risks / what could go wrong for users
- **Slower and more expensive.** Every hand-over costs time and loses some context. The comparison decides, not the idea.
- **A verifier that approves too easily, or never stops finding things.** Fixed checks, repeatable findings and the limit
  on repairs guard against both.
- **A wrong technical plan** misleads every later step. It stays short and can be rewritten.
- **The mark for outside information** could hide a real mistake in saving. The checks confirm where the data comes from.
- **Widgets that all look alike.** They follow their app, so two apps in the same style may have similar widgets.

## Engineering decisions (filled in by the lead while building)
- **The new builder stands beside the old one.** `src/steps.ts` takes the same options and gives the same report as
  `src/run.ts`. A switch chooses, and it stays on the old builder until the comparison has decided.
- **The checker works in parts.** `check(source, signal, step)`: `app` leaves out the tests, widget and listing. `proof`
  adds the tests. `all` is the check of today and always runs last.
- **Each agent gets a folder of its own,** written from the last checkpoint. Only the files that belong to its job are
  read back. So a file it may not change can't get in, whichever agent runs. The file tools refuse it as well.
- **Instructions are cut to the job.** AGENT.md stays the one source, and each step gets the parts it needs, with a short
  text of its own.
- **A checkpoint is a folder** with the files, the technical plan and a key made from the request, the agreed plan and the
  starting files. It is written under another name and then renamed, so a half-written one is never used. A run goes on
  from the newest one with the same key.
- **A finding is a scenario that fails.** Our code runs the tests again before a finding counts. A failing scenario that
  proves no statement of the agreed plan is taken out and kept as a note.
- **An argument about a test** reaches the verifier only as the name of the test, never with the builder's reasons.
- **A copy of outside information** is marked with `copyOf` in app.json. It is taken off before the manifest, so the format
  on the phone is the same. The checks refuse the mark when the data is saved without the service, or holds typed words.
