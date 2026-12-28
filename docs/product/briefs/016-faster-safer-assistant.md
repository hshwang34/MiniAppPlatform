# 016 — A faster, safer assistant on the phone

**Status:** built, measured · **Owner:** PM · **PR:** — · **Updated:** 2026-12-28

## Result

- Unread plain requests: 40 of 40 right, nothing wrong saved, 5.4 seconds in the middle case. The version before got 58 of 60, with 1 wrong save, in 40 seconds.
- The first try got 54 of 60 with 3 wrong saves. It was fixed with general rules and then scored on new requests.
- Deletions are done in one step too, after a plain order.
- "All except" was left out: such a sentence gets a question.
- Not done: trying it by hand in the emulator, and timing it there.

## Problem

A simple request such as "In Lent Out, the broom is back" is slow, and sometimes the wrong thing is saved. The small
model does too many jobs in a row, and each one takes time and can go wrong.

Measured on 147 practice requests, with the app named, on a laptop:

| Request | Requests | Model runs (middle) | Time (middle) | Longest |
|---|---|---|---|---|
| Change something | 72 | 4 | 58 s | 125 s |
| Add something | 31 | 3 | 55 s | 193 s |
| Delete something | 10 | 3 | 60 s | 95 s |
| Only a question, or nothing to do | 34 | 2 | 21 s | 106 s |

131 of the 147 were right. A model run takes about 16 seconds, so fewer runs is the best way to get faster.

Holes found by reading the code. The practice requests don't show most of them, because they hardly test for them:

- **Delete:** nothing requires that the person asked for a deletion.
- **Opposites:** "Sam has *not* returned the broom" can be saved as returned.
- **One result:** if a search finds a single item, a change can go through although it fits badly.
- **"The oldest one":** code trusts the model's pick.
- **Nonsense:** "purple banana seven" can be saved as an item, because all of those words were said.
- **Duplicates:** in 3 of the 72 changes the model added a new item. At first it sees tools to find and to add, but none
  to change. That may be the cause.

## Who it's for

Someone who tells the assistant one quick thing about one of their apps.

## What success looks like

- A simple change needs one model run in most cases, and takes less than half the time.
- Nothing is saved from small talk or nonsense.
- Nothing is deleted unless the person asked for it.
- When two items fit equally well, the person is asked. When one clearly fits, they aren't.

## The plan

**The model fills in one form, and code does the rest.**

```
what was said
  -> code: find eight tools
  -> model, once:  change-loan   which: "broom"   returned: yes
  -> code: find the item, check everything, save, show it with Undo
```

The choice of tool already says what is wanted: find, add, change, delete, or no tool at all. So the intent needs no
model run of its own.

### Step 0: Clear requests to measure with

Changed on 2026-12-24 (D-059): the person names the app and says directly what they want. So every score uses such requests.

- They have one of three forms: the action and the app's name, the app's name and the action, or now and then a very
  clear action without the name.
- 96 new ones: change, add, ask and delete. Written by someone who hasn't seen the assistant's code.
- Half are for building. Half stay closed and only give a score.
- A set of tricky requests (small talk, "not", ties) was written first and has been taken out again.
- The rules in steps 1 and 3 stay in the code as protection. Unit tests cover them, and they may not hurt clear requests.

### Step 1: Stronger checks

First, because step 2 takes away the model's second look.

| Check | Rule |
|---|---|
| Delete | Needs a word such as "delete", "remove" or "take it out". Otherwise ask |
| Opposites | If the model sets a yes/no field to yes, and the part of the sentence about it says "not" or "never", ask. Only for yes/no fields: 17 practice requests have a "not", and most are plain corrections such as "metal, not wood" |
| One result | It has to fit what was said, also when it is the only one |
| "Oldest", "newest", "last" | Code works it out from the dates. If it can't, ask |
| Already done | Skip items that the change wouldn't alter. If only such an item fits, answer "That's already saved" |

### Step 2: The fast path

- The change tool is offered from the start, with a field `which` for the person's words about the item.
- Code looks through all items of that kind and scores them with the rules that exist (`MeantItem`).

| Found | What happens |
|---|---|
| Nothing fits | Say so. Never add a new item instead |
| One clearly fits | Check, save, show it with Undo |
| Several fit equally | Ask which one |

**The slower way stays** for deletions, for tools that an app brings itself, for requests with two parts, and when the new
value depends on the old one, such as "add two more" or "take Jonas off the list".

Two versions are measured: with and without the short thinking. Thinking stays if leaving it out saves more wrong things.

### Step 3: No action without a reason

Adding needs one of these: the person named the app, used a word such as "add" or "log", or used words that belong to that
app. Otherwise the assistant asks "Should I save this in …?" or just answers.

A search score isn't used for this. In our tests it told "something fits" from "nothing fits" only 71% of the time, where a
guess gets 50%.

### Step 4: The honest score

The closed requests, once. Then a few requests by hand in the emulator.

## Acceptance criteria

Clear requests for building, compared with today's version on the same ones:

- [ ] At least as many right, and no more wrong saves.
- [ ] Changes take at most 2 model runs in the middle case, and half the time.
- [ ] Hardly any needless questions: at most 1 in 48.
- [ ] Every rule in steps 1 to 3 has automated tests, also for an app that no test request uses.

Closed clear requests, scored once at the end:

- [ ] At least 44 of 48 right with nothing wrong saved.

## How we decide

- One step at a time. Each is compared with the version before it.
- A step stays only if wrong saves don't go up. If the fast path is quicker but less safe, it goes.
- Every rule has to work for any app. No app names, and no phrases copied from a test request.
- A run of 48 requests takes about half an hour on the laptop.

## Out of scope

- A larger or different model.
- Rules that an app sets itself, such as "only something lent out can be returned". The builder could write these later.
- Asking for confirmation before every change. The owner chose saving at once, with Undo (D-036).
- Languages other than English, voice, and memory beyond one conversation.
- Speed on a real phone. The times here are from a laptop.

## Open product questions

1. **A deletion that wasn't clearly asked for?** D-036 saves deletions at once. Options: A (ask first only when no word
   for deleting was said), B (delete at once, with Undo). **Recommendation:** A. In practice this would question 1 of 10 real
   deletions.
   → *Answer:* A, approved with the plan on 2026-12-24 (D-058).
2. **A remark that might be worth saving, with no app named?** Options: A (ask "Should I save this in …?"), B (save it, with
   Undo), C (only answer). **Recommendation:** A when an app fits, C when none does.
   → *Answer:* A, approved with the plan on 2026-12-24 (D-058).

## Risks / what could go wrong for users

- **More wrong saves,** because the model looks only once. This is why the checks come first and a step can be dropped.
- **Too many questions,** which is as annoying as slow. So they are counted.
- **The rules fit our test and not real people.** So half of the new requests stay closed.
- **People who speak less clearly** get worse results than our scores show. We accept that for now (D-059).
- **Rules about words are English,** and people say things in ways we didn't think of. Then they get a question, or the
  slower way.
