# 010: Shaping and building an app, on Pi

**Status:** parts 3 to 5 are built and work with Claude, part 7 is built in part · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

The owner chose two things on 2026-12-23: build on [Pi](https://github.com/earendil-works/pi), an open-source agent toolkit, instead of writing our own loop, and let people bring their own AI keys from several services. The first part, the mockup conversation, is built. **A first trial with real Claude models worked**, and its results are in part 4. OpenAI and Google have not been tried. An earlier version of this brief planned a loop written from scratch. It is in this file's history.

## Problem
People find out what they want by reacting to something. Today Studio lets them react once: it draws two or three layouts, and picking one starts the full build. Three things are missing:

- **It forgets.** If someone answers "make the second one calmer", the AI gets the words but not the earlier layouts, and starts over.
- **It is early to commit.** The slow and expensive part, up to 20 minutes and $5, starts after one look at a still picture.
- **It only works with Claude.** Someone with a key from another service can't use it.

## Who it's for
- Someone with an idea for a small app and no wish to code, who has one AI key from any of the services we support.
- Anyone reading this repository to learn how an agent is put together.

## What success looks like
- Someone goes from an idea to "yes, that one" in a few quick rounds, and changes their mind for cents and not dollars.
- What they submit is what gets built.
- The same conversation works with Claude, OpenAI and Google, and can move from one to another.

## 1. The experience

```mermaid
flowchart LR
  idea[Idea] --> known{Is the idea clear?}
  known -->|no| ask[One question]
  ask --> known
  known -->|yes| offer[3 ideas<br/>as small pictures]
  offer -->|pick or mix| show[Draft<br/>to tap through]
  show --> react{Reaction}
  react -->|change this| edit[New version]
  react -->|something else| offer
  react -->|go back| older[Older version]
  edit --> react
  older --> react
  react -->|I like it| check[Good to go?<br/>What it will do, and guesses]
  check -->|not yet| react
  check -->|Build it| build[Full build<br/>and checks]
  build --> use[Use the app]
  use -->|change this| react
```

| Step | What the person does | What they get |
|---|---|---|
| **Idea** | Writes or dictates a wish, with photos from the phone or the camera if they like | At most three questions, one at a time, with answers to tap. None if the idea is clear |
| **Directions** *(Proposed)* | Picks one of three small pictures, mixes them, or asks for a surprise | Three ideas that solve the wish in different ways, each in its own look. Someone who sends a drawing of their own app skips this |
| **First draft** | Taps through it | The idea they picked, finished enough to judge |
| **React** | Taps a suggested next step, says what to change, or points at it | A new version of the one they are looking at. Everything else stays |
| **Go back** | Picks any older version | It is exactly as it was. Later versions stay too |
| **Agree** | Reads what the app will do and what the designer guessed, and presses Build it | Only now is the app built, from that version |
| **Later** | Says what should be different in the real app | A draft in seconds first. The app changes when they agree |

Six rules behind this:

1. **Looks and behavior change together.** Every version has two halves: the screens, and a short list of what the app will do, such as "One mood a day". The person agrees to both. That list becomes the plan the finished app is checked against.
2. **Fast beats perfect.** A round ends as soon as there is something to show. The AI doesn't look at its own drawing and polish it, because the person is about to judge it anyway. A change sends only what is different, and a draft appears while the rest is still being written. *Proposed goal: something to look at within 10 seconds, every time.*
3. **Nothing is lost.** Versions never change. If a round fails, what the person said is sent again with the next message.
4. **Mistakes stay behind the curtain.** A button that leads nowhere, or a screen nobody can reach, goes back to the AI and is never shown.
5. **One designer to talk to** *(Proposed)*. The person talks to a designer, never to the agent that writes code. The designer keeps the brief, draws, and can only *propose* a build. The person starts it, because it costs money and minutes.
6. **Nothing the AI writes runs before Submit.** A mockup can be tapped because *our* small script moves between its screens. The AI only marks a button with the screen it leads to.

## 2. Why Pi

| Option | For | Against |
|---|---|---|
| **Pi** (chosen) | MIT. TypeScript, like the builder. The loop, the AI services and the terminal app are separate packages, so we take only the first two. Supports many services | Young: version 1.0 is from October 2026, with 7 releases in the last month. No permission system |
| Claude Agent SDK (D-010, still used for the full build) | Proven here. Strong at long builds | Only Claude. Its terms are proprietary. A separate 324 MB program that hides the loop |
| Fork OpenCode or Codex | Complete coding agents | Mostly Rust, and we would have to follow their changes forever |
| Vercel AI SDK | Good at connecting services | We would write more of the agent ourselves |
| Our own loop | We would control and understand all of it | Every service changes its API, and we would have to follow each one |

**Checked before adding it:** version 1.11.0 of `pi-ai` and `pi-agent-core`, pinned. Together with what they need, they add 101 packages under MIT, Apache-2.0, BSD-3-Clause and 0BSD, about 107 MB. No package we already used changed. `npm audit` reports nothing in the new ones.

**What we set differently from Pi's defaults:**

| Pi can | We | Why |
|---|---|---|
| Look for keys and accounts on the computer | Turn that off | Only a key the person gave us may be used |
| Use a ChatGPT or Claude account login | Refuse it | Anthropic doesn't let other products offer its login without approval, and Pi leaves out the limit on a reply's length for ChatGPT logins |
| Keep the conversation on Anthropic's side | Turn that off | It lives on the person's computer |
| Name itself and the computer's system in requests | Send only "miniapp-builder" | It is nobody's business |
| Run any tool it is given | Give it six of ours, and no files or commands | It can't touch the computer, so it needs no sandbox |

## 3. How the mockup conversation works

The code is in [`builder/src/mockup/`](../../../builder/src/mockup) and [`builder/src/ai/`](../../../builder/src/ai).

**The AI sends small changes, and our code does the rest.** AI models remember nothing between requests. So our code keeps every version, applies each change to it, checks the result, shows it, and can go back. Every version is the one before it and a small change:

| What changes | What the AI sends | What stays |
|---|---|---|
| Something on a screen | The part's name and its new content. Every heading, card, list and button has a name | Every other character of the mockup |
| What the app does | Only the lines that are different, such as "s3". Nothing at all when only the layout changed | All other lines |
| How things are arranged | Rules to add. Later rules win | Earlier rules |

**An agent, not only a chatbot.** A chatbot could ask questions. This one also has to draw, change and judge whether it knows enough. It has six tools, and all but the last end the round:

| Tool | What the person sees |
|---|---|
| `ask` | One question with two to four answers to tap |
| `offer_directions` | Two to four small pictures of different ideas, each with a design of its own |
| `show_mockups` | A new draft, with two or three next steps to tap |
| `change_mockup` | A new version of an older one, with next steps to tap |
| `propose_build` | "Good to go?", with everything the app will do and all guesses |
| `read_version` | Nothing. The AI reads an older version in full |

**Our code holds the designer to its job.** The AI decides what to ask. These rules don't depend on it:

- The designer keeps notes on five things: what the app is for, when it is used, what you do in it, what it remembers, and how it feels. Each is something the person said, or a guess marked as one. They see this list fill up.
- It can't propose a build while one of the five is missing, or without a draft. A guess is enough, so nobody is stuck. The person sees every guess before they agree.
- It gets three questions before the first draft *(Proposed)*. After that it must show something.
- If the AI can't be reached, the person can still build the version they have.

If a part isn't there exactly once, nothing changes and the AI hears why. When the AI only needs to ask or explain something, it answers in words. [parse5](https://github.com/inikulin/parse5) 8.1.1 (MIT) finds where a part begins and ends. The other choice was to do that ourselves, and HTML has too many special cases for that.

**One house style, from our own parts.** The owner chose this on 2026-12-23. Every app is drawn in one style, which is written down once in `template/DESIGN.md`: exact values, short rules and a list of what never to do. Code reads that file three ways. The values become the style sheet. The rules go to the designer. The limits are checked after each drawing, and a drawing that breaks one is sent back with the reason.

The designer composes each screen from ready parts (tiles, a card of rows, pills, round buttons, switches) and from instruments that our code draws exactly from one short line, such as a field of 365 dots with 102 filled. So the AI writes far less, and what it writes can't drift from the style. An app may still have up to three objects of its own, drawn by the AI, because one memorable object is what people like about a small app. Before it draws, the designer writes one line, `design`: the one large thing, the layout, and what the mark of color means. A first drawing gets more thought than a change.

We tried two other ways first. Until 2026-12-23 the AI arranged ready-made parts in one of eight themes. That was quick and safe, but every app had the same skeleton, and the owner turned the results down. Then it wrote a whole style sheet for each app on an empty canvas. That was bolder, but slow to write, sometimes broken, and each app looked unrelated to the next. Other platforms that make apps from a description have settled on the same answer as this one: fixed values written first, a kit of parts, one file for the look that goes with every request, and a check by code.

*Proposed:* after a draft is shown, the designer looks at a picture of it and offers a better version, while the person is already trying the first. It is not built yet.

**It draws with HTML and CSS** *(Proposed)*. We also looked at image models. One takes a new picture for every change, nobody can tap it, and the build would have to draw it all again. Tools such as v0 and Lovable write React and Tailwind, which end up as the same HTML and CSS on the screen.

**What looks broken is mended alone, once.** The check finds words that run into other words, are cut off or can't be read, and buttons that are covered. The AI then changes only that part. If something is still wrong after one more try, the person sees the draft anyway and judges it.

**The design is a file, not a description.** A build gets the screens, and the finished CSS as `src/design.css`. The coding agent uses it and may not change it. So nobody has to draw the agreed design a second time.

**What the designer knows about taste** is in [`MOCKUP.md`](../../../builder/template/MOCKUP.md), and comes first there. The house style is modern, clean and exact: black, white and gray, one signal color, large dotted numbers, simple shapes on a strict grid. Each app then gets an idea from its own subject, reduced to a few exact shapes. The person's own words, drawing or photo win over all of it.

**The instructions and the model both matter.** On 2026-12-23 the same wish, a countdown to a wedding, was drawn three times. This is one try each, judged by the AI that built this:

| Instructions | Model | First screen after | Cost | Result |
|---|---|---|---|---|
| Ready-made themes | Sonnet 5.6 | not measured in this trial | not measured in this trial | A title, a number and much empty room |
| New | Sonnet 5.6 | 9 s | $0.05 | Clean and bold, but an ordinary layout |
| New | Opus 5.6 | 48 s | $0.20 | An idea of its own: the days are seats along an aisle |

**A draft is seen while it is written.** The AI writes the drawing first and the text about the app last. Each screen is shown as soon as it is whole, before the full check. This is safe, because the page it is shown in runs and loads nothing from the AI. It becomes a version only after the check, so an early draft can still change or disappear.

**A round** is normally one request and one reply. Our code draws every screen in the locked-down browser. If something is wrong, the reply goes back to the AI, at most four times.

**The conversation grows, and sometimes starts from a clean copy.** Normally earlier messages are never changed, so the service can reuse what it has already read, which costs far less. A long row of small changes is hard for the AI to piece together, though. So after 8 changes *(Proposed)*, or when the person goes back to an older version, the AI gets a new and shorter conversation: everything that was said, the photos, a list of all versions, and the current one in full. The person notices nothing. The unfinished end of a failed round is dropped.

**Other models can take over.** Pi translates the conversation. The new model sees what was said and shown, but not the first model's private reasoning.

**Limits** *(Proposed)*:

| Limit | Value |
|---|---|
| Money for all mockups of one app | $2 |
| Questions before the first draft | 3 |
| Requests in one round | 5 |
| Time for one round | 4 minutes |
| Length of one reply | 16,000 tokens |

Before a request leaves, the most it can cost is set aside, for every service in the same way. A request without a limit on its reply is not sent. A model without a known price can't be used. The prices are in Pi's list, so a wrong price there would make our limit wrong too. A spending limit on the person's own AI account is the second stop.

**Keys** stay in the builder on the person's computer. Each goes only to its own service. They are taken out of the environment at the start, and are never in a saved conversation. *Proposed:* later the computer's own keychain stores them, and the phone never sees them.

## 4. The first trial with real AI

On 2026-12-23, three made-up ideas each got a first request, a change to the look and a change to how the app works. The words were written before the trial. Everything together cost $1.22. The mockups were judged by the AI that built this, not by the owner or by users.

| Idea | Model | First mockups | Changes | Cost |
|---|---|---|---|---|
| A year in moods | Claude Opus 5.6 | 39 s | 20 s, 35 s | $0.30 |
| Keeping plants alive | Claude Opus 5.6 | 36 s | 12 s, 15 s | $0.20 |
| Shared groceries | Claude Opus 5.6 | 66 s | 15 s, 9 s | $0.29 |
| A year in moods, after the fixes below | Claude Opus 5.6 | 98 s | 14 s | $0.37 |
| Shared groceries, after the fixes | Claude Sonnet 5.6 | 19 s | 11 s, 2 s | $0.07 |
| Shared groceries, after the fixes | Claude Haiku 5.5 | 44 s | 10 s, 9 s | $0.01 |

**What worked.** All 17 rounds that ran gave a useful answer, and 16 of them took one request. In the other, Haiku used something that isn't allowed, heard why, and fixed it. The mockups of one idea really differ. When asked for a notification, which these apps can't send, the AI said so and showed a warning inside the app.

**What we fixed.**
- After a change, the description of a version could be wrong, because the AI had no way to update it. The full build reads that text too.
- The AI didn't know the date and drew 2025. Each message now says what day it is.
- Some days in the year picture had two colors. The instructions now forbid that. The next first round was right, but took 98 seconds. One run can't show whether the new line caused that.

**How the models compare**, from one idea each. Opus made the most finished designs, and its example amounts added up. Sonnet was quicker and cost about a quarter as much, but it was plain and its amounts didn't add up. Haiku cost almost nothing, but it drew checkboxes that can't be tapped and got some weekdays wrong.

**What this means.** Changes are quick enough. The first mockups are not: 36 to 98 seconds with Opus. This trial used the first design of the conversation. Part 3 describes the second one, where the AI writes much less.

**One chat with the second design** *(2026-12-23, shared groceries, Claude Sonnet 5.6, in the browser page below)*:

| Round | Something to see after | Done after | Cost |
|---|---|---|---|
| First two drafts | 4.5 s | 21.9 s | $0.034 |
| Put adding on the first screen | 2.8 s * | 8.5 s | $0.015 |
| Show this month's spending | 2.6 s * | 7.2 s | $0.009 |
| Make the buttons bigger | 1.5 s * | 6.5 s | $0.006 |
| Show a photo of each roommate, after the fix below | 4.3 s | 7.2 s | $0.036 |
| Split a purchase between two people | Answered in words: it already can | 1.5 s | $0.005 |

\* Too early: the page showed the old drawing under the new name, because the AI wrote its description before the change. That is fixed. Only one change was measured after it.

This is one chat about one idea. It shows that changes can be done in under 10 seconds, not that they always are.

The draft was then built on Pi with Claude Opus 5.6: it passed every check after 274 seconds, for $0.85. "Put this month's spending above who owes whom" changed the finished app in 94 seconds, for $0.15, while the drafts above were still being changed.

**Solved since:** a change to the finished app didn't reach the drafts. Now every change starts as a draft.

**The designer, tried on 2026-12-23** with Claude Sonnet 5.6 and six ideas in nine chats. The AI that built this played the person, so it shows that the steps work and not that people like them.

| Idea | Before the first draft | Whole chat |
|---|---|---|
| "Something for my plants" | One question, then looks | about $0.09 |
| "Notify me every hour to drink water" | Said that it can't, and asked what else would help. Then looks | $0.08 |
| "A mood a day, so my year becomes one picture" | Looks | $0.12 |
| "Counting down to our trip to Lisbon" | One question, then looks | $0.08 |
| "Shared groceries…, like a till receipt" | Nothing. It drew at once | $0.08 |
| "Something fun with my cat. Surprise me" | Nothing. It drew at once | $0.08 to $0.10 |

A question took 2 to 6 seconds. The first draft could be seen after 4 to 7 seconds, and both were done after 15 to 22. In the chats we timed, changes could be seen after 1.5 to 6 seconds and were done after 4 to 10.

**Made-up people, tried on 2026-12-23.** Seven people played by Claude Haiku 5.5 made apps in the real page, at the size of a phone. Claude Opus 5.6 judged each chat and its screenshots with 13 yes-or-no checks. After each round we read the chats, looked at the screenshots and changed the designer. All of it together cost $7.56.

| | First version | Now | Three people held back until the end |
|---|---|---|---|
| Agreed to a draft | 6 of 7 | 6 of 7 | 3 of 3 |
| Messages each | 6.7 | 4.0 | 6.0 |
| First reaction *(middle value)* | 4.9 s | 3.3 s | 3.1 s |
| First draft can be seen *(middle value)* | 5.7 s | 4.9 s | 3.9 s |
| A change can be seen *(middle value)* | 5.3 s | 5.9 s | 4.2 s |
| Drafts, per person | $0.11 | $0.07 | $0.07 |
| Checks passed | 59% | 68% | 59% |
| Rating by the person, of 5 | 2.9 | 2.9 | 3.7 |

**It got quicker to a first draft, shorter and cheaper. That people like it more isn't shown.** The ratings didn't move, and the checks went up and down between 58% and 75% from round to round. Two of the seven in the middle column ran a slightly later version. What we learned:

- **Half of what the designer wrote was thinking that nobody sees.** More rules made it think longer. Telling it to draw at once cut the wait for its first words from about 3.8 to 1.6 seconds for new drafts, in a small test with two ideas.
- **A cheaper model isn't good enough yet.** Haiku 5.5 showed drafts in 2 to 3 seconds for about a fifteenth of the cost, but drew 7 plants instead of 11 and said it had changed things that it hadn't.
- **Many faults were ours.** A blank band above some drafts and cramped list buttons came from our ready-made parts and rules.
- **Still weak:** the judge found something careless in every chat, such as empty lower halves or uneven rows. Few drafts feel like they could only belong to that person.
- **The players make mistakes too.** One complained that it never got a plain answer about reminders, after three answers that began with "No". Made-up people show where to look. They don't replace real ones.

**From the draft to the real app.** The plant draft was built on Pi with Claude Opus 5.6. It passed every check after 165 seconds, for $0.49, and looks almost the same as the draft. Claude first saw the wrong colors and had to work around them. The cause was ours: the design file was read before the kit's defaults and lost to them. After the fix, the same app passes every check without the workaround. "Show me how many days in a row nothing was thirsty" was then drawn in 5.7 seconds, agreed, and built into the same app in 233 seconds, for $0.65. That is slow for one line: three of the rounds fixed mistakes in the code.

## 5. The full build

It can run in two ways. The Claude Agent SDK is still the default for Claude. Pi is new, and works with every service. Submitting gives either one the agreed list as its plan, and the HTML and CSS of every screen. Studio on the phone uses the new conversation since 2026-12-24 ([013](013-one-real-app.md)).

**On Pi**, the full build is a second `CodingAgent` behind the [interface](../../../builder/src/agent/types.ts) we had. Pi runs the loop. We added four tools, to list, read, write and edit files, that accept only names an app may have. The checks, repair rounds and limits are the same ones the SDK uses. Somebody who has only an OpenAI or Google key needs this.

**Tested with prepared replies:** a whole build that makes a mistake, reads the check's answer, fixes it and passes every real check, and a shorter build in the message format of each of the three services.

**First builds with real AI** *(2026-12-23, $2.84 in all)*. The groceries mockup from part 4 was submitted and built by both, with Claude Opus 5.6 and the same instructions, checks and limits:

| Build | Result | Time | Cost | Failed checks it fixed by itself |
|---|---|---|---|---|
| Claude Agent SDK | Passed every check | 302 s | $0.91 | 2 |
| Pi, first try | Passed every check | 324 s | $1.11 | 3 |
| Pi, after a fix | Passed every check | 262 s | $0.82 | 3 |

- All three look like the mockup, in the lead's judgment. The amounts on their first screens are right when worked out separately from the same example data.
- On the first try with Pi, Claude wrote every file in one reply. It was cut off at 16,000 tokens and lost, which took about two minutes. A build on Pi may now use 32,000.
- Pi then said nothing for three minutes while it wrote. It now names each part as it starts on it. *That change was tested only with prepared replies.*
- With both, every failed check was about the rules for `app.json`, `scenario.json` or comments in `.css`. Clearer instructions could save time with every agent.

**What this shows:** Pi can do the job with Claude. One app and three builds are too few to say which is better, and they say nothing about OpenAI's or Google's models.

**The comparison** gives both the same 10 descriptions, from a water counter to splitting shared costs, with the same limits and checks. We compare apps that pass, repairs, cost, time, and whether the owner would use them without knowing which is which. 20 builds would cost about $17 to $30 *(calculated)*. Nothing runs until the owner approves an amount.

## 6. Build order

| Step | What | State |
|---|---|---|
| 1 | Pi, several keys, and one money limit for all | **Done**, with prepared replies |
| 2 | The mockup conversation: show, change, go back, submit, save and continue | **Done**, with prepared replies |
| 2b | Small changes on top of each version, blue drafts and looks, early drafts, clean copies | **Done**, and tried in one real chat |
| 2d | A designer that asks, offers looks and checks before a build. Eight themes, and the design handed over as a file | **Done**, and tried in nine real chats |
| 2e | Directions, next steps to tap, photos from the phone or camera, and made-up people who test it all *(Proposed)* | **Done**. Real people come next |
| 2c | A page in the browser with the whole experience, so the owner can judge it before the phone app changes | **Done**. The owner's criticism comes next |
| 3 | A trial with real AI, from the command line, to judge quality and speed | **Done with Claude**. OpenAI and Google need a key |
| 4 | Studio on the phone: tap through mockups, versions and Submit. This changes the [contract](../../../builder/contract/studio-api/README.md), so both sides agree first | **Done**, and tried once with Claude in the emulator ([013](013-one-real-app.md)) |
| 5 | The full build on Pi, for people without a Claude key | **Done**, and tried with Claude. OpenAI and Google need a key |
| 6 | The comparison, then a decision about the SDK | Started with one app. More need an approved amount |

Step 3 comes before step 4 on purpose. If the mockups aren't good or quick enough, it is cheaper to find out before changing the phone app.

Teaching the assistant (part 7) is a second track in code that every agent shares. Only the fields of T2 exist: the builder must write search words for each tool of a new app, and the phone reads them ([011](011-tool-registry-contract.md)). Test requests and the check that uses them (T1, T3) aren't built.

| Step | What we build | What you can run at the end |
|---|---|---|
| T1 | The check alone, with plain keyword search. Words and requests are written by hand for our two test apps. No change to the manifest | A command that prints each request, what it found, and what it should have found |
| T2 | The new fields, after both sides agree. First the phone accepts them, then the builder writes them | Prepared replies with poor words, which get the misses back and improve them |
| T3 | The check among many other apps, and the same cases run through the assistant's own search | One table: found in the builder's search, and found in the assistant's |

### Try it

It needs a key in `builder/.env`: `ANTHROPIC_API_KEY`, `OPENAI_API_KEY` or `GEMINI_API_KEY`. **Each round costs money.** It stops at $1 unless you choose another `--limit`.

```bash
npm run mockup -- --model anthropic/claude-opus-5-6
```

Or try everything in Chrome, with the real build and the finished app. The limits there are higher: $5 for the drafts of one app, and $5 for each build.

```bash
npm run simulate
```

## Acceptance criteria
Checked with prepared replies, not real AI:
- [x] A reaction changes the version the person is looking at, and older versions stay as they were.
- [x] A change sends only what is different, and everything else stays the same to the letter.
- [x] A draft is seen before the round ends, and what is kept is what was shown.
- [x] The AI knows everything that was said, also after a clean copy, and between copies nothing sent earlier changes.
- [x] Changing a look needs no AI, and the build gets the design as a file that passes our checks.
- [x] A fourth question before the first draft is refused.
- [x] A build can't be proposed without a draft, or while one of the five things is unknown, and guesses are shown.
- [x] Only the person can start a build, and they can also do it when the designer fails.
- [x] After a build, a wish becomes a draft first, and a change to the app says what will be different.
- [x] All looks have enough contrast, by day and by night.
- [x] A normal round is one request.
- [x] A mockup with code, web addresses, a dead button or an unreachable screen is never shown.
- [x] A mockup can be tapped through, and code or web addresses in it do nothing even without that check.
- [x] What was said in a failed round reaches the AI in the next one.
- [x] A saved conversation continues, also with a model from another service.
- [x] No request leaves without enough money set aside.
- [x] Each key goes only to its own service.
- [x] A submitted mockup is accepted as a plan by the full build.
- [x] The full build on Pi finds and fixes a mistake, and passes every real check.
- [x] The full build on Pi can touch only the app's own files.
- [x] The full build works in the message format of each service.

With real AI:
- [ ] There is something to look at within 10 seconds in most rounds *(Proposed target)*.
- [x] Most changes appear in under 30 seconds *(Proposed target)*. In the trial, 10 of 11 were answered in time, and the slowest took 35 seconds.
- [ ] The owner gets from an idea to "yes, that one" with each of the three services.
- [ ] The finished app looks and behaves like the mockup that was submitted. *One app does, in the lead's judgment. The owner hasn't judged it yet.*

For teaching the assistant (part 7):
- [ ] A new app without search words, or without two test requests for each tool, doesn't pass. *Half: missing search words are refused (`words.test.ts`, "a new app must say how people ask for each of its tools"). Test requests don't exist.*
- [ ] A test request copied from a search word is refused, and so is changing or removing one from the plan.
- [ ] Prepared replies fix a miss after one message from the check.
- [ ] A miss that remains is in the report and doesn't stop the app.
- [ ] No test request is in a signed package.

## Out of scope
- The assistant's own agent and its search. The words it searches are in part 7.
- Models on the phone. The owner decided that designing and building apps always uses cloud AI. On-device AI is only for the assistant that uses the finished apps.
- Models on the person's own computer. Pi can use them through tools such as Ollama, but they need their own trial.
- Several agents working together, a shell, or web access.

## Choices for the owner

About shaping an app:

1. **What do people see first?** Options: A (two or three different mockups), B (one, to be faster and cheaper). **Recommendation:** A, because comparing is easier than imagining.
   → *Answer:* The owner wants the designer to find out enough first, and then offer different options (2026-12-23).
2. **What happens to a request made after Submit, while the app is being built?** Options: A (it waits and becomes the first change afterwards), B (the build stops and goes back to mockups). **Recommendation:** A, with a Stop button for B.
   → *Answer:*
3. **How much may the mockups of one app cost at most?** **Recommendation:** $2, and show the running total. In the trial, three rounds cost at most $0.30, so $2 leaves room for about 15 or more.
   → *Answer:*

About the full build, not urgent until step 5:

4. **Who decides when to check the app?** Options: A (the AI asks, and our final check always follows), B (our code checks after every reply that changed files), C (fixed stages). **Recommendation:** A, as today.
   → *Answer:*
5. **What does the AI see after a failed check?** Options: A (the list of problems), B (the list, marked as fixed, still there or new). **Recommendation:** B.
   → *Answer:*
6. **Who writes the test requests for the assistant?** Part 7 explains what they are for. Options: A (the same AI, before it writes the tools), B (the same AI, together with the tools), C (a second, cheaper model that sees only the plan and the tools). **Recommendation:** A, then compare it once with C to see how much A flatters us.
   → *Answer:*

Three earlier choices are settled by using Pi or by the mockup conversation: the whole history is kept, the conversation and versions are saved after each round, and changes replace whole named parts.

## 7. Teaching the assistant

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
- **New words turn the assistant's access off, like a changed description** (D-053, Proposed). This brief first said the opposite. But words decide which requests reach an app, so an update could quietly pull in requests that are meant for another one.

### What it doesn't prove
- The assistant may use a different search. T3 compares the two with the same cases.
- Finding a tool is only the first step. Choosing it and filling it in depend on the assistant's model, and are measured on that side.
- The same model writes the words and most of the requests. Real requests will be stranger. A way to learn from those, with the person's permission, is not designed yet.
- Words in languages other than English need another way to split and shorten words. The trial was only in English.

## Engineering decisions (filled in by the lead while building)
- The mockup conversation runs inside the builder and not in the sandbox, because its two tools can't reach files, commands or the network.
- The full build on Pi also runs inside the builder. The model gets no shell, no search and no network, only file tools that take the names an app may have. Nothing it can do makes a link, so a name can't lead out of the folder. What it wrote is still copied, checked and built in the sandbox, as with the SDK. *An independent security review is still open.*
- A reply that breaks off is asked for again up to two times. Without that, one lost connection would throw away a build that already cost money. A refused key or an empty account ends the build at once.
- One look at the picture goes back to the AI with each round, so that it sees what the person saw.
- A mockup may use only elements and attributes from a list of allowed ones. The check refuses the rest before drawing anything, and the page that shows it leaves them out again. A list of forbidden ones was tried first, and reviews kept finding ways around it.
- Submitting gives the same plan and layout that Studio's build takes today, so step 4 doesn't change the build.
- *Proposed:* a request that finds the wrong tool is reported and tried again, but doesn't stop the app.
- *Proposed:* the assistant check is in the shared checks, so it works with every agent.
- D-010 (use the Claude Agent SDK) needs a new entry beside it: Pi for shaping an app now, and for the full build once it is as good.

## Risks / what could go wrong for users
- **Models differ.** The same words can give a good mockup with one and a poor one with another. We offer three services and try each before promising it.
- **A mockup can promise too much.** It looks like an app but does nothing. The list of what the app will do is there to keep the promise honest, and the finished app is checked against it.
- **Pi changes often.** The version is pinned, everything about it is in two folders, and the tests check what is really sent to each service.
- **A changed history can go unnoticed.** With Claude, Pi asks the service to drop reasoning that no longer fits instead of refusing the request. That costs quality and money without an error, so a test checks that nothing sent earlier changes.
- **Private data on disk.** A saved conversation holds the request and photos. It belongs in the builder's private folder.
- **Words written for the test.** The AI could fit its search words to the test requests. Fixed requests in the plan, the copying rule and the set of other apps make that harder, not impossible.
- **Private words in a package.** A search word could repeat a name from the person's request, and packages can be shared. The instructions forbid it, but our code can't recognize every name.

## Not checked yet
- OpenAI and Google with real requests, and photos taken with a real phone's camera. Photos were tried with two made-up pictures and a pretend camera.
- More than one kind of app built on Pi, and a change to an existing app, with real AI.
- How a mockup feels on a phone. It has been drawn and tapped only in Chrome on a computer.
- Whether the builder's keyword search predicts what the assistant will find. The trial in part 7 used one made-up app.

## Sources
- Pi: [project](https://github.com/earendil-works/pi), [AI services](https://github.com/earendil-works/pi/tree/main/packages/ai), [loop](https://github.com/earendil-works/pi/tree/main/packages/agent)
- [What must not change in a conversation with Claude](https://platform.claude.com/docs/en/build-with-claude/preserved-thinking/prefix-checks), [prompt caching and prices](https://platform.claude.com/docs/en/build-with-claude/prompt-caching)
- [Agent SDK overview, with the rule about logins](https://code.claude.com/docs/en/agent-sdk/overview)
- Search: [SQLite's keyword search](https://www.sqlite.org/fts5.html), [SQLite in Node](https://nodejs.org/docs/latest-v24.x/api/sqlite.html)
