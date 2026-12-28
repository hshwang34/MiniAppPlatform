# 012: A harness for the small model on the phone

**Status: running with LFM3 on a laptop, not reliable enough yet.** The harness finds, checks, saves and undoes through the real
gateway code, and remembers the conversation. Its results and rules are in
[`phone-agent/harness`](../../../phone-agent/harness/README.md). It is built into the Android app and
has run there with the real model in the emulator, but never on a phone.

What was decided or learned on 2026-12-23, after this brief was written:

- **Accuracy, memory and reliable execution come first,** speed later. Easy requests that fail come before hard ones.
- **It remembers one conversation and nothing beyond it.** The owner said "not yet" to lasting facts about people.
- **The main score names the app in the request.** The wording without a name stays as a harder score.
- **Whole tasks are graded by what is saved at the end,** because a right first call says little.
- **The search finds tools by keywords and by meaning (LFM2.5),** and the model sees eight tools. The text below still says five, as first planned.
- **Fixes for 27 studied tasks didn't help 27 unread ones** (17 right before and after). So we now study 60 more, and keep 60 others closed.

## Why

LFM3 1.7B gets 48% of our hard test requests right, and 61% when it thinks first. Until now it gets one try, and nothing
checks what it says. Its 69 failures out of 110 requests, with quick answers and five tools:

| What went wrong | Failures |
|---|---|
| Used a tool when only words were needed | 22 |
| The needed tool wasn't on the list (search) | 16 |
| Right tool, wrong values | 12 |
| Only words were needed, but it asked or answered in the wrong way | 10 |
| Wrong tool, although the right one was listed | 6 |
| Did only a part, or nothing | 3 |

The goal is an assistant that works for apps and people we haven't seen. A higher score on our own test is not the goal.

## How we avoid fitting the test

Research says that this is the main danger. In one study a harness that was improved on a benchmark gained nothing on new
tasks (63.2 before and after) [1]. In another, about half of the gain was overfitting [2]. So:

1. **Three sets of our own requests, by app group.**
   - *Build* (drinks, garden, making, movement, music, odd, outside, people, stories): read failures and try things.
   - *Check* (home, kitchen, mind, money, study): only scores, no reading, to decide whether a step stays. The 112 requests that were
     already read are left out. The search was tuned on these groups, so for the search they aren't new.
   - *Held out* (six groups, 319 requests): once, at the very end.
2. **Requests that no Claude model wrote.** All of ours were written by one family of models, and that flatters any result.
   The owner and a few other people say about 50 requests in their own words, and those stay closed until a step is done.
   A public set for "should it call a tool at all" (When2Call or BFCL) comes on top, once its license is checked.
3. **Every step fixes a general cause and is written down before it is tested.** No lists of phrases, no app names, and no
   example taken from a test request. A reviewer who hasn't seen the test asks: would this help a stranger's app?
4. **One change at a time, against a fair opponent.** Each step is compared with the same model given the same extra time,
   such as more thinking, or three answers and a vote. Otherwise we only measure that more time helps.
5. **A step stays only if** it gains more on *Check* than chance explains (compared request by request), ordinary requests
   don't get worse, and it is worth its time. Otherwise it is taken out.
6. **It has to help a second model too.** A step that helps only LFM3 is a patch for LFM3, and is marked as one.
7. **Ordinary requests get their own score.** Most of our set is tricks and traps, and a real day isn't.

## The harness

**The model is small and makes mistakes, so it gets as few jobs as possible.** It picks one of five tools and copies values
from what was said. It is never asked how sure it is. Everything else is code.

| The model | Code |
|---|---|
| Picks a tool, or none | Finds the five tools |
| Copies the values that were said | Works out dates, checks numbers, names and types |
| Writes a short answer when no tool fits | Runs the call, limits the rounds, stops repeats |
| | Shows what was saved, in which app, with Undo, after **every** change (D-042) |

```
what the person said
  -> search: five tools
  -> the model proposes: a call, a question, or words
  -> reads run at once
  -> a change goes through: check in code -> save -> code shows what was saved, with Undo
  -> result goes back to the model, up to a few rounds
```

| Step | What it does | Why we think so |
|---|---|---|
| **1. Short thinking** | Limits of 64, 128 and 256 tokens. Until now it was 512. | Thinking cut wrong calls from 22 to 14, but takes 27 s. The runtime has the limit built in [3]. Nobody has published how short is enough. |
| **2. Code checks the values** | Code finds the date in what the person said and works it out. Numbers and names must come from what was said or from a saved item. App names that the person said decide between lookalikes. | Small models are bad at dates, and code isn't. Checks of the format alone miss values that look fine but are wrong [6]. |
| **3. One retry with a short reason** | After a failed check, the failed call is taken out and one line says what was wrong. At most one retry. | Small models repeat a failed call that they can still see. Taking it out removed 76% of that effect [7], but the reason must stay [8]. |
| **4. Several rounds** | Find the item, look at it, then change it. At most four rounds, never the same call twice. | A change needs the item's number and version, which only a find gives. |

**Acting on remarks is the largest fault, and code alone can't solve it.** No rule tells a joke from a wish. Two things are
tried as experiments, and stay out unless they prove themselves:

- *One yes or no question before a change:* "Did the person say that this happened, or ask for it?" Only a clear no stops
  the change. This leans on the model again. Small models are known to call too much [4], [5], and a prompt that asks for
  care also stops good calls: one study gained 45 points and lost 56 [5].
- *A small classifier* that is trained for this one question, on data that isn't from our test.

**Forcing the output format is not in the plan.** It makes every call well-formed, but for models under 3B it made the
content worse (91.5% to 48.0% in one test [9]) and stopped them from saying "nothing fits" [4]. Our calls are rarely
malformed. The runtime uses such rules for tool calls by default, so we first find out whether they were on in our runs.

Repairs by code are always counted and shown in the results, because silent repair hides how good the model is [10].

## Order

0. **The fair test:** the three sets, the comparison request by request, the opponents, and the scores for ordinary requests.
1. **Short thinking,** because it is only a setting.
2. **Dates and value checks.** Plain code with its own tests, also for dates that aren't in our set.
3. **Retry and several rounds.**
4. **The two experiments against acting on remarks.**
5. **All of it together,** each step also taken out once, then the closed requests and the held-out part.

The harness is written in Kotlin from the start, so nothing has to be moved later. Then the best version is measured on a
phone. The gateway keeps its own checks in any case.

**First look at the checks (2026-12-23, no model was run).** They were given calls that already existed:

| Calls | Passed | Stopped |
|---|---|---|
| Right answers from the labels, Build groups | 403 | 1 |
| Right answers from the labels, Check groups (only counted, not read) | 218 | 2 |
| LFM3, quick, five tools: right | 32 | 0 |
| LFM3, quick, five tools: wrong | 45 | 12, of which 6 were harmful |

The rules were adjusted after reading four false stops in the Build groups, and one in LFM3's thinking run. So the checks
are safe on our set, but they catch only a small part of the mistakes: 23 of 29 harmful calls passed. Whether a stopped
call becomes a right one after the retry isn't measured yet.

We looked for a date library first. ML Kit reads dates in 15 or so languages, Korean too, and takes a reference time, but
it is a beta and not known to be open source [11]. Duckling is written in Haskell, and Hawking is under the GPL, so neither
fits. So the harness has its own small finder. It says all days that the words can mean and doesn't guess.

## What would make us stop

- A check before changes stops more good ones than bad ones on *Check*. Then that check is taken out.
- An ordinary request takes longer than 10 seconds in the middle on the target phone.
- The closed requests gain less than half of what *Check* gained. Then we have fitted the test, and go back.

## Open: how the model gets onto a phone

The app has the harness but not the model files. Developers copy them with a script. For everyone else this is undecided:

- **1.44 GB for LFM3 and 0.37 GB for the search.** LiteRT-LM may keep a prepared copy of each, so up to twice that on the phone.
- **The platform app has no internet permission and shouldn't get one.** So the companion could download the files and pass them
  through a door, or the person could pick a file, or the store could deliver them. The platform checks size and checksum in any case.
- **Which phones can run it.** LFM3 probably needs around 2 GB of free memory. That and the speed have to be measured on a real phone.
- **The models' licenses** have to allow whichever way we pass them on.

## For the owner

- **About 25 requests in your own words,** and a few from friends, without looking at ours first.

## Sources

Read as web pages on 2026-12-23. Long papers were partly read through summaries, so check a number before building on it.

1. [Rethinking the Evaluation of Harness Evolution](https://arxiv.org/abs/2607.12227)
2. [Harness-Delta Attribution](https://arxiv.org/abs/2610.22466): 54% on average, where the first gain was significant
3. [LiteRT-LM for Android](https://developers.google.com/edge/litert-lm/android.md)
4. [Repair, Not Improvement](https://arxiv.org/abs/2608.13959): Qwen3 0.6B to 4B
5. [To Call or Not to Call](https://arxiv.org/abs/2605.18882): the prompt test was with an 8B model
6. [Try, Check and Retry](https://arxiv.org/abs/2603.11495)
7. [Feedback That Backfires](https://arxiv.org/abs/2608.23651): models up to 1.7B
8. [Retry, Repeat or Quit](https://arxiv.org/abs/2612.08648): 0.36B to 8B
9. [The Constraint Tax](https://arxiv.org/abs/2605.26128): made-up calendar requests, 1.5B
10. [The Parser Is Part of the Agent](https://neurips.cc/virtual/2026/171301): only the abstract was read
11. [ML Kit entity extraction](https://developers.google.com/ml-kit/language/entity-extraction)
