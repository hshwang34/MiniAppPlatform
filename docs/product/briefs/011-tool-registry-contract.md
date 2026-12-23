# 011: How new apps teach the assistant their tools

- **Status:** Proposed. Nothing here is built.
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
   sees about five tools, or none, and asks when two are close.
6. The gateway checks the call, as it does today. The registry finds tools. It never gives permission.

## What the builder writes

New fields, proposed names. All other fields stay as they are in `schema/manifest.schema.json`.

| Field | Where | What | Limit |
|---|---|---|---|
| `about` | the app | One sentence: what the app is for | 160 characters |
| `alsoCalled` | a data type | Other words for the item, such as "mood" for a day entry | 8, of 40 characters |
| `asks` | a tool, and each basic action of a data type | Ways a person would ask for it | 3 to 6, of 120 characters |

Rules for the words:

- Use the shared find, add, change and delete tools whenever they fit. Write a special tool only for something they
  can't do. This keeps the number of different tools small.
- One tool does one thing. The description says what it does, and when another tool of the app is the right one.
- `asks` are varied and natural. Some don't name the app. None contains real saved data.
- A field has a title and a description that say what goes in it. Use a list of choices where there is one.

## What the builder checks

- **Within the app:** each test request finds the right tool among all tools of this app.
- **Test requests are not in the manifest and never copied from `asks`.** Otherwise the test only proves that a
  sentence matches itself. There are at least two for each tool, and two that the app can't do.
- **Against the person's other apps:** this happens on the phone, because the builder must not learn which other
  apps somebody has. If a new tool is too close to an existing one, the person is told, and the assistant asks which
  app is meant. It doesn't stop the app from being installed.

## Words from apps are data

An app could fill its words with every topic, to be found for everything, or write instructions to the model.

- The limits above are enforced on the phone.
- `asks` and `alsoCalled` are only for the search. They are never shown to the model.
- An app gets no better place for having more words. Only its best match counts.
- A tool that was found still needs the person's permission, and every change can still be undone.

## Older apps

The new fields are optional in the format, so apps made before still install. Their entries use the name, title and
description, and are found less well. The builder must always write them for a new app.

## Measured together

The same three numbers, for every change on either side:

1. **Found:** the right tool is among those the model sees.
2. **Chosen:** the model picks it, or correctly picks none.
3. **Filled in:** the values are right.

A miss in 1 is usually fixed by the builder's words or by the search. A miss in 2 is fixed by clearer descriptions or
a better model. A miss in 3 is fixed by clearer fields, or by letting code work out the value.

## Open questions

- Do `asks` help the search enough to be worth the extra writing? Measure with and without them.
- Are the names of the new fields right? They can't be changed easily after apps exist.
- Who writes the words again when an app is changed in Studio: the same build, always, or only when tools changed?
