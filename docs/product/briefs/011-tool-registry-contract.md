# 011: How new apps teach the assistant their tools

- **Status:** Proposed. The search words are built on both sides, in a different shape (see below). The test requests, the check that uses them and the comparison among apps are not. **Updated:** 2026-12-24.
- **Written by:** the builder. **Read by:** the assistant.
- **Changes to this file** are agreed by both sides, and made in one place, by the lead.

## Problem

The builder makes apps, and the assistant uses their tools. With 100 apps there may be 2,000 tools. A small model on
the phone can't read them all, so the assistant searches first and shows the model only a few. A search is only as
good as the words it can search. Today a tool has a name, a title and a description. Nothing says how a person would
ask for it, or which other tool it is easily confused with.

## How the two sides connect

1. The builder writes the app, its tools and the **search words** below, in the same manifest.
2. The builder writes **test requests** and checks them before the app is signed.
3. The person approves the app. The phone checks the manifest again, because a package can come from anywhere.
4. The phone adds the app to the **registry**: an index made from the manifests of installed apps. It can always be
   made again from them. An update replaces the app's entries, and removing the app removes them.
5. For each request the assistant searches the registry, but only among apps that the person lets it use. The model
   sees about five tools (eight since 2026-12-23), or none, and asks when two are close. A shared change or delete tool needs the item's id
   from the find tool, so the find tool of the same data type always comes with it and counts as one of the five.
6. The gateway checks the call, as it does today. The registry finds tools. It never gives permission.

## What the builder writes

**What was built** differs from the proposal below. [`schema/manifest.schema.json`](../../../schema/manifest.schema.json) is what counts:

| Field | Where | What | Limit |
|---|---|---|---|
| `about` | the app | One sentence: what the app is for | 160 characters |
| `alsoCalled` | a data type | Other words for the item | 8, of 40 characters |
| `search` | a tool, or one shared action of a data type (`find`, `add`, `change`, `delete`) | The three below | |
| `search.when` | | When to use the tool | 160 characters |
| `search.tags` | | Single words for it | 12 |
| `search.asks` | | Ways a person would ask for it | 6, of 120 characters |

They are optional in the format. The builder requires them for new apps (`builder/src/manifest.ts`, tested in `builder/test/words.test.ts`), and the phone checks and searches them.

**The proposal** had these fields:

| Field | Where | What | Limit |
|---|---|---|---|
| `about` | the app | One sentence: what the app is for | 160 characters |
| `alsoCalled` | a data type | Other words for the item, such as "mood" for a day entry | 8, of 40 characters |
| `asks` | a tool | Ways a person would ask for it | 3, or up to 6 after a miss, of 120 characters |
| `asks` | a data type | The same for each shared action it offers: `{ "find": [...], "add": [...] }` | the same |

Rules for the words:

- Use the shared find, add, change and delete tools whenever they fit. Write a special tool only for something they
  can't do. This keeps the number of different tools small.
- One tool does one thing. The description says what it does, and when another tool of the app is the right one.
- `asks` are varied and natural. Some don't name the app. None contains real saved data, a person's name, or words
  from the person's own request that identify somebody, because a package can be shared.
- They are in the language of the person's request. `alsoCalled` may add words in another language.
- Each is one line without invisible characters, and no two tools of an app have the same one.
- They are not the `examples` of the app's description. Those are made-up items, not requests.
- A field has a title and a description that say what goes in it. Use a list of choices where there is one.

## What is searched

The app's name and `about`, the title and description of each tool, the title and `alsoCalled` of each data type, the
titles of fields, their lists of choices, and `asks`. Choices matter: "sad" may be a choice in a mood app.

## What the builder checks

- **Within the app:** the right tool is one of the first two for each test request. Among five would prove nothing,
  because a small app has only five.
- **Among other apps:** it is one of the first five, together with a fixed, public set of other apps.
- A test request may have two right tools: "yesterday was good" can add a day or change it.
- **Test requests are not in the manifest and never copied from `asks`.** Otherwise the test only proves that a
  sentence matches itself. There are at least two for each tool.
- **Two more ask for something the app can't do.** The builder only writes these. A word search nearly always finds
  something, so whether the assistant rightly does nothing is measured with the model.
- **A miss goes back to the builder** with the reason, at most twice. What still misses is reported, and doesn't stop
  the app.
- **Against the person's other apps:** this happens on the phone, because the builder must not learn which other
  apps somebody has. If a new tool is too close to an existing one, the person is told, and the assistant asks which
  app is meant. It doesn't stop the app from being installed.

## Words from apps are data

An app could fill its words with every topic, to be found for everything, or write instructions to the model.

- The limits above are enforced on the phone.
- `asks` and `alsoCalled` are only for the search. They are never shown to the model.
- An app gets no better place for having more words. Only its best match counts.
- A tool that was found still needs the person's permission, and every change can still be undone.

## Another name or other words turn access off (Proposed)

The phone turns the assistant's access off when an update changes a tool, a data type, the app's name or any search word:
`about`, `alsoCalled`, `when`, `tags` or `asks`. The question before an update also says the old name.

This contract first left the search words out, so that better words wouldn't turn access off. A security review found
the gap: words give no new right, but with other words an app can be found for requests that were meant for another
app, and nobody would notice. The cost is that the person has to allow the assistant again after such an update.

## Older apps and older phones

The phone refuses fields that it doesn't know. So it learns the new ones first, and the builder writes them only after
that version is out.

The new fields are optional in the format, so apps made before still install. Their entries use the name, title and
description, and are found less well. The builder must always write them for a new app.

## Measured together

The same three numbers, for every change on either side:

1. **Found:** the right tool is among those the model sees.
2. **Chosen:** the model picks it, or correctly picks none.
3. **Filled in:** the values are right.

A miss in 1 is usually fixed by the builder's words or by the search. A miss in 2 is fixed by clearer descriptions or
a better model. A miss in 3 is fixed by clearer fields, or by letting code work out the value.

## Shared test cases

The builder and the phone each have their own search. One file of made-up apps, requests and right tools is run by
both, like `contract/bridge-examples.json`, so that they can't drift apart.

## Who writes the words again

The same build that changes the app. All its test requests run on every change, because the word search is free.
Claude writes again only the words of new or changed tools, and of misses.

## Open questions

- Do `asks` help enough? One small trial is a hint: with one made-up app and 10 requests, the right tool was one of
  the first two for 4 without `asks` and `alsoCalled`, and for 8 with them. Measure each of the two by itself.
- Does the model see `about`?
- Is the word search of Android's own database good enough, and is it in every Android version we support?
