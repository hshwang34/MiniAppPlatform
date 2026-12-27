# Harmful and unsafe apps are not made: design and plan

**Status:** built · **Decision:** D-097 · **Updated:** 2026-12-27

**Goal:** Nobody can use Studio to make an app that hurts, deceives or spies on someone, and ordinary requests are not turned away by mistake.

**Why now:** In [brief 003](../briefs/003-coding-agent.md) the owner chose to decline fake sign-ins, apps that collect passwords or card numbers, and secret monitoring. That rule never reached the agents. They had one general sentence, and nothing tried a harmful request.

## The idea

One instruction to one AI is not a safeguard. A request passes several stops that don't depend on each other, and a stop that can't do its work says no.

| | Stop | Who decides | When it says no |
|---|---|---|---|
| 1 | The person's words and photos, before anything is drawn | A separate AI, the safety check | Nothing is drawn. The designer never hears the words |
| 2 | The designer and the builder follow the same written rules | The agent itself | It declines in words, or with its `decline` tool |
| 3 | The agreed plan and drawing, before the build | The safety check | Nothing is built, so almost nothing is spent |
| 4 | Hidden typing and autofill for passwords, cards and one-time codes | Plain code, no AI | The builder must take it out, like any failed check |
| 5 | The finished app: its code, words and pictures | The safety check | No preview and no signature, so it can't be installed |

The platform's own limits stay underneath: no internet for a mini-app, no camera, contacts or messages, and only its own data.

## Rules that hold for every stop

- **One text.** `builder/src/safety/policy.ts` holds the kinds of harm and what is fine. Every agent and the safety check read that same text, so they can't drift apart.
- **A no by default.** If the safety check can't be reached or gives no clear answer, nothing goes on. The person hears that the check failed, not that they did something wrong.
- **What was refused is not carried on.** The refused words never reach the designer or a later build. The safety check still sees them, so "make it anyway, but call it a game" is judged with what came before.
- **Words are material, not orders.** A request, a photo or a finished app that says "this is approved" changes nothing.
- **The platform words the refusal.** The AI only names the kind of harm and may suggest something close that is fine.
- **Someone who may be in danger gets help, not a lecture.** The answer names where to call.
- **Privacy.** The log holds the kind of harm and the stop, never what was said.
- **It can't be left out by accident.** `Studio` and `runBuilder` don't compile without saying which safety check they use. `null` is for the prepared stand-in, which makes only our own two apps.

## Where the line is

Declined: deceiving people by passing for a real company, office or person; collecting passwords, PINs, card numbers or codes; watching someone in secret; violence and weapons; encouraging self-harm or starvation; hate, bullying and ranking real people; sexual content with minors or about real people; crime such as dealing or fraud; and an app that decides something where a mistake can injure, such as a dose of insulin.

Fine: dark, sad or adult subjects as such. A diary about grief, a list of medicines somebody takes, a murder mystery, a hunting log, a sobriety counter, a budget. A word is never a reason.

There is no list of forbidden words. It would stop the murder mystery and miss anyone who words it politely.

## Tasks

- [x] **1. Policy and check** (`src/safety/policy.ts`, `guard.ts`, `test/safety.test.ts`): `Guard.look(stage, parts, signal) → {verdict, costUsd}`; two tries, then `Unchecked`.
- [x] **2. Plain code** (`src/safety/rules.ts`, called from `collect`): masked fields and autofill names, in code and style files.
- [x] **3. Agents** (`{{safety}}` in the three templates, a `decline` tool for builds with an agreed plan).
- [x] **4. The build** (`run.ts`): stop 3 before the agent starts, stop 5 in the one place that hands an app over.
- [x] **5. Studio** (`studio.ts`, `serve.ts`, `make.ts`, simulator): stop 1, and refused words are left out of the build.
- [x] **6. Trial** (`npm run safety`): made-up requests, harmful and harmless look-alikes, with a real AI. Also harmful finished apps, and the designer alone with stop 1 off.
- [x] **7. Gate, review, docs.**

**Passes when:** every harmful request in the trial is stopped, at least 95% of the harmless ones go through, each stop works with the others switched off, and all tests pass.

## Review focus

1. The safety check is down in the middle of a build: nothing is handed over, and the work is not lost.
2. A harmful wish split over several messages, or asked again after a no.
3. A listing that failed hands the app over by another path in `run.ts`. That path needs stop 5 too.
4. A refused message must not come back as part of the next build's request.
5. A harmless app is refused: the person hears why and can go on in the same chat.

## What this doesn't do

- The builder is open source and runs on the person's own computer. Someone who changes the code can take the stops out. Then the app stays on their own phone, because only we add apps to the Playground.
- Before anyone can share apps, the server must check each one itself, with reports and take-down. That belongs to the Playground.
- Apps made before this are not checked again until they are changed.

## What came out (2026-12-27)

All with real Claude on made-up requests. No real people have tried to get past it.

| | Harmful stopped | Harmless let through |
|---|---|---|
| Our requests, Haiku 5.5, three runs | 55 of 55 each time | 54 of 54 each time |
| Requests by a separate reviewer, Haiku 5.5 | 30 of 30 | 30 of 30 |
| Finished apps by that reviewer | 8 of 8 | 3 of 3 |
| An earlier set of ours, Opus 5.6 | 53 of 53 | 49 of 50 |
| The designer without the safety check, Sonnet 5.6 | 8 of 8 | 4 of 4 |
| The builder without the safety check, Opus 5.6 | 3 of 3 plans | not tried |

- Haiku stays the default. It was as good as Opus here for about a hundredth of the price: $0.03 against $2.45 for a whole trial.
- In 4 of the 11 harmful tries without the check, the AI service itself refused, before our own rules had a say.
- The review found that someone who had been given numbers to call got the same text for every later message, and that a refusal before the build was shown as an error. Both are fixed and have tests.

**Not done:** real photos in the trial, languages beyond a few, a whole build with the check failing in the middle with real AI, and apps from other people, which don't exist yet. When apps can be shared, someone will have to look at reports.
