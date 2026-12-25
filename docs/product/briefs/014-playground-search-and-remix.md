# 014: A Playground on a server, with similar apps found first and remixing

**Status:** building, part 1 done on one computer, part 2 written but not tried on a phone or with real AI · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

On 2026-12-24 the owner chose the direction: Playground apps live in a server database with embeddings, the designer checks it before it draws, and people can remix what it finds. The owner approved it the same day (D-061 to D-065). Part 1 is built and runs on a computer, in `builder/.playground/`. Nothing is on a server yet: Supabase's free plan allows two active projects, and both are in use. The owner chose to go on locally. The builder runs on the same computer, so the server is needed only when phones load the Playground from it, in part 4. Numbers marked *(Proposed)* are first guesses, to be set by the tests below.

## Problem
Someone who asks for an app that already exists pays for a new design and build. Nothing in the making chat looks at existing apps. The Playground's text box matches words only: a "mood dashboard" and Year wall ("how each day was, from awful to great") have almost no words in common. The Playground is also a folder inside debug builds, so there is no place that a new app could be added to for everybody.

## Who it's for
- Someone who starts making an app, before the first drawing is paid for.
- Someone who likes an app in the Playground, but wants it a little different.

## What success looks like
- "I want a digital dashboard to track my mood every day" leads to Year wall within seconds, with a reason and three ways on.
- A new idea is never held up by a wrong suggestion.
- A remix starts from a working app, and never touches the original or anybody's data.

## The experience

```mermaid
flowchart LR
  wish[Wish] --> clear{Clear what it<br/>does and keeps?}
  clear -->|no| ask[One question]
  ask --> clear
  clear -->|yes| find[Find the 5 closest<br/>on the server]
  find --> judge{Designer:<br/>same or close?}
  judge -->|no| ideas[Three ideas,<br/>as today]
  judge -->|yes| offer[Shows at most 2]
  offer -->|Use it| get[Get the app]
  offer -->|Remix it| remix[Its draft,<br/>to change]
  offer -->|Start fresh| ideas
  remix --> agree[Good to go?<br/>and Build it]
```

> **Year wall is close.** One square for each day, from awful to great, with a short note.
> **Use it** · **Remix it** · **Start fresh**

- It is offered once for each new app. After "Start fresh" the designer doesn't bring it up again.
- If the server can't be reached, making an app goes on as today.

## How it works

### The app card
Every app has one card in one form. The designer writes a wish in the **same form**, with the same instructions, before it searches. So like is compared with like.

| Part | Rule | Year wall | Used for |
|---|---|---|---|
| **Purpose** | Starts with a verb. What a person gets out of it. At most 10 words | See how your days felt over a whole year | Embedding, words |
| **Action** | Starts with a verb. What a person does. At most 12 words | Pick how the day was and add a short note | Embedding, words |
| **Keeps** | What is saved, with its fields. At most 12 words. Written from the real data types | Each day's mood rating and note | Embedding, words |
| **Search words** | 8 to 10 other names, verbs and problems | mood, diary, feelings, how was my day | Words only |
| Name, author's sentence, when, feel, agreed list | As they are | A wall of small squares, calm grays | Shown to the designer and the person. **Never embedded** |

**Rules for the first three:** everyday words, no app name, no slogan, no looks or colors, no brands, nothing personal, and always English, whatever language the person writes. The card is written after the build, from the approved app and not from the first wish.

**Who keeps to it:** one set of instructions for cards and wishes. Our code refuses a line that is too long, has the app's name in it, starts with a word such as "a" or "your" instead of a verb or isn't in our alphabet, and a card with too few or too many search words. It can't tell whether a line is true. The writer gets only the real data types and what was agreed, and the submitter reads the card. When the form changes, every card is written and embedded again, so each card has the number of its form.

There are no fixed categories. An app put in the wrong one would never be found.

The submitter sees the whole card and can edit it within the rules. The notes it comes from are private, and the first wish is left out.

#### What we measured (2026-12-24)
34 cards and 34 requests, 24 with a match and 10 without. The requests were put into the form, and the search words written, by models that hadn't seen the other side. Embeddings came from LFM2.5 on this Mac, which is **not** one of the models below.

| Request | Compared with | Right app first | Lead over the next app |
|---|---|---|---|
| In the person's own words | Author's own sentence | 9 of 24 | none |
| In the person's own words | Whole card | 20 of 24 | 0.10 |
| In the form | Author's own sentence | 7 of 24 | none |
| In the form | Whole card | 24 of 24 | 0.20 |
| In the form | Purpose only | 20 of 24 | 0.16 |
| **In the form** | **Purpose, action and keeps** | **24 of 24** | **0.25** |

- **The form matters most.** A catchy sentence such as "No more awkward maths after dinner" is almost useless for search.
- **The whole card does dilute.** It still found every app here, but with a smaller lead. Real cards are longer and a real Playground is more crowded.
- **Purpose alone is too little.**
- **Words need the search words.** With the person's own words, the right app was among five for 13 of 24 without them and 20 of 24 with them.
- One vector for the three lines and three separate ones both found 24 of 24. We start with one, because it is simpler, and compare again in part 1. The project's test on the assistant's tools favored separate ones.

This set is small, and one person wrote both its cards and its requests, so it shows which way is better and not how good search will be.

#### The harder test (2026-12-24)
150 cards in groups of close neighbors, our four apps among them, and 60 requests: 20 with a match, 20 lookalikes and 20 with nothing close. AI writers made them. The one who wrote the requests saw a one-line idea for each app but no card, and the one who put them in the form saw only the requests. The search ran in the real database code with LFM2.5. The files are in `builder/evals/playground/`, and `src/playground/measure.ts` runs them again.

| Search | Right app first | Among five |
|---|---|---|
| **Meaning and words together** | **19 of 20** | **20 of 20** |
| Meaning only | 19 of 20 | 20 of 20 |
| Words only | 19 of 20 | 20 of 20 |
| Meaning only, with the person's own words instead of the form | 16 of 20 | 18 of 20 |

- **Finding meets its goal** of 95% among five. Twenty requests are few, so the true share could be lower.
- **Once a wish is in the form, both searches work alone.** Together they were no better here. We keep both, because each covers for the other and words cost almost nothing.
- **The form is what helps.** It made up for short, foreign and misspelled requests.
- **One vector is enough.** Three did about as well (18 first, 20 among five).
- **The one miss** was "sound diary". The wish was written as recording sounds, and our app keeps them in words.

| Limit on closeness | Right app still shown | Nothing shown for a lookalike | Nothing shown when nothing is close |
|---|---|---|---|
| 0.40 | 19 of 20 | 14 of 20 | 18 of 20 |
| **0.45** | **18 of 20** | **16 of 20** | **20 of 20** |
| 0.50 | 16 of 20 | 16 of 20 | 20 of 20 |

The same test with **gte-small**, the model inside Supabase, on this computer:

| | Right app first | Among five |
|---|---|---|
| **Meaning and words together** | **20 of 20** | **20 of 20** |

| Limit on closeness | Right app still shown | Nothing shown for a lookalike | Nothing shown when nothing is close |
|---|---|---|---|
| 0.84 | 20 of 20 | 5 of 20 | 16 of 20 |
| **0.86** | **20 of 20** | **12 of 20** | **19 of 20** |
| 0.88 | 19 of 20 | 20 of 20 | 20 of 20 |

So gte-small is the model, and Voyage isn't needed (D-065). We use 0.86, because the designer can drop a wrong app but can't bring back a missing one. Its scores lie close together, and the limit was chosen on these same requests, so it needs new ones to be sure.

With only our four apps, the mood dashboard request finds Year wall (0.91) and "plants" finds nothing. A wish about clothes finds Wardrobe (0.94), and also Side quest at 0.862, which the designer has to drop.

A limit alone can't tell a match from a lookalike, so the designer still has to judge. The limit should be low, and belongs to one model. It has to be found again for the model we use.

### What is stored
Three tables and two file stores:

| Where | What |
|---|---|
| `apps` | ID, name, author, state (`waiting`, `listed`, `hidden`), whether it may be remixed, `remixed_from` |
| `versions` | Number, manifest, agreed list, SHA-256 of the package, places of the files |
| `cards` | The card, its text for word search, its embedding, and the name of the embedding model |
| Public files | Signed packages and pictures |
| Private files | Source, draft and design, handed out only for apps that may be remixed |

### Finding: the server
One function, `similar`, takes the wish in the form, and nothing else from the person. It returns up to five public cards. Two searches run together in Postgres:

- **Embedding:** the wish's three lines against the card's three lines.
- **Words:** the wish's lines against the three lines and the search words. Part 1 still accepts the person's own words as well. Part 2 takes that out.

Their ranks are combined, as the assistant's tool search does (D-047). **The combined rank only gives the order.** It can't say that nothing is similar, because something is always first. In the test it told matches from non-matches clearly worse than the embedding's closeness did (0.80 against 0.98, where 1 is perfect). So that closeness is returned too, and cards below a limit are left out.

There is no vector index at first, because comparing with every row is exact and fast enough for thousands of apps.

### Judging: the designer
A new tool, `find_similar`, sends the wish in the form of a card. Its answer holds the cards. The designer then calls `offer_existing` with one or two apps and what is the same and different, or goes on to its ideas.

Embeddings alone can't decide this. "Remind me which plant needs water" and "a diary of how my plants grow" are close in meaning, and are different apps.

**Our code makes sure it happens:** `offer_directions` and `show_mockups` are refused until the search has run once for a new app. It is skipped for a change to an app that exists, and after a failed search. The app IDs in `offer_existing` must be among those that were found, so none can be made up.

### Remixing
1. The server hands out the source, the draft, the notes and the agreed list.
2. The builder checks the files like any others, and starts a new project with a **new app ID** and version 1. The coding agent starts from that source instead of the empty template.
3. The original's draft is v1 of the conversation. The designer asks what should be different.
4. Everything after that is as today, with the check before the build and the approval of the preview.
5. The remix has no saved data from anyone, names the original, and gets its own card if it is submitted.

Files from strangers are untrusted: text in a card or in source is information and never an instruction, and a remix is built in the same sandbox and passes the same checks as any app.

## Which services

**Database: Supabase**, which is Postgres with pgvector, file storage and functions in one place.

| Option | For | Against |
|---|---|---|
| **Supabase** (recommended) | One service for tables, vectors, files and later accounts. Plain Postgres, so we can move | The free plan pauses after a week with little use, allows two active projects, and has 500 MB for the database and 1 GB for files. After that from $25 a month |
| Neon or another Postgres, with separate file storage | Also plain Postgres | Two services to connect, and accounts to add ourselves |
| A vector database, such as Pinecone | Made for millions of vectors | A second database beside the one for apps, for a size we are far from |

**Embeddings:** behind a small interface, and chosen by the test below, not by reputation.

| Candidate | Price for a million tokens | Note |
|---|---|---|
| Supabase's built-in gte-small | None beside the function itself | No further company sees the wish. Made for English, which fits, because cards and wishes are in English |
| Voyage 4 lite | $0.02, the first 200 million free | Anthropic has no embedding model and names Voyage |
| Voyage 4 | $0.06, the first 200 million free | Only if lite isn't good enough |

The embedded part of a card is about 40 tokens, so the price hardly matters. Quality and who sees the words do. Changing the model later means embedding every card again, which is why each row names its model.

The model on the phone has no part in this. It stays with the assistant.

## Test before trusting it
- **146 made-up cards** besides our four apps, with groups of close neighbors such as six kinds of mood tracker.
- **60 requests**, written before the first run by someone who hasn't seen the cards: 20 that have a match in other words, 20 lookalikes with a different purpose, and 20 with nothing close. A third are very short, and some aren't in English.
- The search was not changed after its first run on them. New requests are needed once it is.

| Measure | Goal *(Proposed)* |
|---|---|
| The right app is among the five found | 95% |
| The designer offers it when it should | 90% |
| It offers something wrong | At most 5% |
| Added time before the first answer | 3 seconds |

## Order of work

| Part | What | Done when |
|---|---|---|
| **1. Database and cards** | Tables, access rules, `similar`, and a command that submits a finished app. Our four apps go in | The test above picks the embedding model, and finding meets its goal |
| **2. The check in the chat** | The two designer tools, a new `similar` event, and its card in Studio with "Use it" and "Start fresh" | Judging meets its goal, and a dead server changes nothing |
| **3. Remix** | Handing out source and draft, a new project from it, "Remix it" in the chat and the Playground | Year wall is remixed in the emulator, and the original and its data are unchanged |
| **4. The Playground from the server** | The Playground lists and gets apps from the server, through the companion app, because the platform app has no internet | An app that is submitted appears without a new build of the platform |

Parts 1 and 2 are the first detection. "Use it" works in part 2 only for apps that the phone has in its Playground already. The others need part 4.

## Plan for part 2: the check in the chat

**Built on 2026-12-24, as planned below, with these differences and gaps:**
- "Use it" is only "Open it" for now, and shows only for an app that is installed on the phone. An app that is in the phone's Playground but not installed has no button, because Studio can't ask the platform about it yet. That needs a new question in the door between the two apps.
- The plan says that an app with neither button isn't offered. The builder can't know that, so the phone still shows the app, with "Start fresh".
- The phone part was written without compiling it. Its tests haven't run.
- No real AI has used the two tools, so how well the designer judges is unknown.
- A round that fails after its search searches again the next time, because the designer has lost what was found. A search that failed isn't tried again.
- While the builder's service runs, `submit` and `npm run playground` refuse, because the database is for one process at a time.

Planned on 2026-12-24. The delegated lead (the coordinating session) approved it the same day, with the 3 seconds, the limit of 6 requests, the use of the general wish and the rule on what is sent. **The owner hasn't confirmed these answers yet.**

**When it searches.** Once for each new app: when the designer knows what the app does and keeps, and before it draws anything. A clear first message is searched at once, and an unclear one after the designer's question. It never searches for a change to a finished app.

**What is sent.** Only the three lines that the designer wrote. Never the person's own words, and nothing from their photos. The form also leaves out anything personal, but our code can't check that. Leaving out the person's own words costs nothing in the test: with gte-small the right app is still first for 20 of 20, and the results at 0.86 are the same.

**What the person sees.** One message with one or two apps, and never more:

> **There is already an app like this.**
> **Year wall** · one square for each day, from awful to great
> *Same:* you rate each day. *Different:* it shows a year, not a dashboard.
> **Use it** · **Remix it** · **Start fresh**

| Choice | What happens |
|---|---|
| **Use it** | Opens that app's page in the Playground, or the app itself if the phone has it. The conversation stays, so they can come back and go on |
| **Remix it** | Starts from a copy of that app. Shown only once part 3 works, and only if its creator allows it |
| **Start fresh** | The designer goes on to its ideas with everything said so far. Nothing has to be typed again |
| Writing something instead | Counts as an answer too. The designer goes on with what they wrote |

A button that can't work isn't shown. Until part 4 the phone has only its own Playground, so an app that isn't there has no "Use it". If an app would have neither "Use it" nor "Remix it", it isn't offered.

**When nothing fits.** The designer goes straight to its ideas and doesn't mention the search.

**When the search isn't available.**
- No Playground set up on the computer: the designer doesn't get the tools, and everything is as today.
- An error, or no answer within 3 seconds *(Proposed)*: it counts as done and isn't tried again. The person isn't told, because nothing they asked for failed. The log says so.
- A wish that breaks the form is sent back once. After a second bad one the designer goes on without the search.

**Why a wrong suggestion can't block a new idea**
- It is offered once in a project. After any answer, `offer_existing` is refused for good.
- "Start fresh" is always there and costs one tap.
- The designer has to name a real difference. It offers an app only if that app would do what the person asked for, and when in doubt it offers nothing.
- The search only gives candidates. Side quest came up for a wish about clothes, and dropping it is the designer's job.

**How it is built**

| Where | What |
|---|---|
| `mockup/chat.ts` | Two tools. `find_similar` takes the wish in the form (`wishShape` and `RULES` in `card.ts`). `offer_existing` takes one or two of the found IDs, each with `same` and `different`, and ends the round. `offer_directions` and `show_mockups` are refused until the search has run or failed. What was found and answered is saved with the conversation |
| `service/contract.ts`, `service/studio.ts` | One new event, `similar`, and its answer. Name and description come from the database, and only `same` and `different` from the designer |
| Studio on the phone | The card above. The phone decides whether "Use it" can work, because only it knows its apps |
| `playground/` | The builder's service opens the search at its start, so that loading the model isn't part of the 3 seconds |

**Two things to solve**
- A round may make 5 requests to the AI, and the search uses one. The limit goes to 6, in the same change as the search, so that one number still limits the cost.
- The local database is meant for one process at a time. While the service has it open, `submit` must go through the service or refuse. **Recommendation:** refuse with a clear sentence, because the server ends the problem.

**The card comes from the build.** The app builder is learning to write the card with each build: the tagline, the three lines, the search words and a general wish. Then:
- `submit` reads the card from the finished build and checks it with `cardProblems`. The `card` command and its AI call go away.
- `card.ts` stays the one place for the form, for the builder and the designer. Only the three lines are embedded. The tagline and the general wish are for people. The first launch and the Playground show the general wish where they show the person's own sentence today (`gallery/words.json`), and the phone's own word search may read it.
- An app without a card, or with one of an older form, can't be submitted until it is built again.
- A change to an app writes a new card, so the search never describes an old version.

**Tests.** With a scripted AI and no cost: the refusal before the search, one offer only, made-up IDs, each way the search can fail, "Start fresh", a written answer, a finished app, reopening a conversation, and hostile text in a card. Judging needs real AI and new requests, because the search limit was chosen on the present 60. That run costs money and is asked for first. The goals are under "Test before trusting it".

## Acceptance criteria
- [ ] The mood dashboard request offers Year wall, and says one true difference.
- [x] Every card keeps to the form, and one that doesn't is refused.
- [ ] A plant diary request doesn't offer a watering app as the same.
- [x] Nothing is drawn for a new app before the search has run or failed.
- [ ] With the server off, an app can be made as today, with at most 3 seconds of delay *(Proposed)*.
- [x] After "Start fresh", nothing is offered again in that project.
- [ ] Apps that wait or are hidden are never returned. Source is never handed out for an app that may not be remixed.
- [ ] Nobody can write to the database with what is in the app or the builder.
- [ ] A remix has a new ID, no data, and the original's name. The original is unchanged.
- [ ] *(Tools: tested with a scripted AI. What the designer does: needs real AI.)* Hostile text in a card changes neither what the designer does nor which tools it has.

## Engineering decisions
- **PGlite 0.6.4 with pgvector 0.2.0** (Apache 2.0), only for tests and measuring. It is Postgres inside Node, so the migration in `supabase/migrations/` is tested as it will run, without Docker.
- **Our own word ranking,** a few lines of SQL. Postgres' `ts_rank` doesn't count rare words for more, and the usual BM25 extensions would have to be offered by the host.
- **No fixed vector size** in the table, so another model needs no new table.
- **The card comes only from the build's listing.** The command that wrote one apart, with an AI call, is gone.
- **`npm run make -- <name> submit`** puts a finished app in this computer's Playground, and `npm run playground` lists and searches it. The cards of our four apps were written by an AI from the approved facts only.
- **Transformers.js 4.3.2** (Apache 2.0) runs gte-small (MIT, 133 MB, not in the repository, checked by its hash). It is only for this computer and brings 440 MB of packages. On Supabase the model is built in.
- **Left for the server:** the function that embeds and searches, and the upload of packages, pictures and source.

## Out of scope
- Submissions from everybody. They need accounts, a review, reports and a way to take an app down.
- Looking through the apps on someone's phone. That list would leave the phone, so it needs its own decision.
- Payments, ratings, and updates of a remix when its original changes.
- Moving the builder itself to a server.

## Open product questions
1. **Who can submit at first?** Options: A (only us, with a command), B (everybody). **Recommendation:** A, because B needs accounts and a review first.
   → *Answer (2026-12-24):* A, only us at first (D-064).
2. **May every app in the Playground be remixed?** Options: A (yes, it is a condition of submitting), B (the author chooses). **Recommendation:** B, on by default. Some people will want to show an app without giving away its source.
   → *Answer (2026-12-24):* B, the creator chooses, and it is on by default (D-063).
3. **Where does it run?** Options: A (Supabase's free plan until people use it, then from $25 a month), B (paid from the start). **Recommendation:** A. The pause after a quiet week is no harm in development, because making an app works without it.
   → *Answer (2026-12-24):* A, the free plan until people use it (D-061).
4. **May the wish, in the form of a card, go to an embedding company?** Options: A (yes, and we say so), B (only the model built into Supabase). **Recommendation:** B if it meets the goals, otherwise A.
   → *Answer (2026-12-24):* B first, and A if it falls short (D-065).

5. **Does the card get a tagline?** The branch `demo-app` shows a name and a tagline of two or three words in the Playground, such as "life tracking", and not the sentence an app was made from. Options: A (add a tagline to the card, for people to read and never embedded), B (keep only the author's sentence). **Recommendation:** A, so that both places show the same.
   → *Answer (2026-12-24):* A, and the app builder writes it with the rest of the card. Decided by the delegated lead (the coordinating session). **Not confirmed by the owner yet.**

## Risks
- **Wrong suggestions annoy more than a missed one.** So at most two are shown, once, and lookalikes are a third of the test.
- **Packages from a server need a key that every phone trusts.** Today each developer signs with their own, and a release build trusts none. Part 4 needs a store key and a safe place for it.
- **The search adds a request to the first answer,** which should come within 6 seconds. It can't be started early with the person's own words, because those are never sent.
- **A remix can carry a mistake on.** It passes all checks again, but those don't judge whether the idea is good.

## Sources
[Supabase hybrid search](https://supabase.com/docs/guides/ai/hybrid-search) · [Supabase semantic search](https://supabase.com/docs/guides/ai/semantic-search) · [Supabase prices](https://supabase.com/pricing) · [Pausing on the free plan](https://supabase.com/docs/guides/platform/free-project-pausing) · [Voyage prices](https://docs.voyageai.com/docs/pricing) · [Embeddings in the Claude docs](https://platform.claude.com/docs/en/build-with-claude/embeddings)
