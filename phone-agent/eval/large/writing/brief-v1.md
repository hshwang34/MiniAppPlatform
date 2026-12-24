# Writing the search texts of a mini-app: draft rules, version 1

These are the rules under test. A writer gets an app's definition and writes the texts below. The writer never sees
the test requests. `compare.py` then measures which parts help a person's request find the right tool.

A person talks to one voice assistant that has about 100 mini-apps and 3,000 tools. They do not say the app's name.
They say what happened or what they want, in their own words. Your texts are what their sentence is compared with.

## What to write for each app

**`about.plain`**: one sentence, at most 25 words. What a person keeps or does in the app, in everyday nouns. No
marketing, no "helps you".

**`about.when`**: one sentence that starts "Use it when you" and names three to five everyday situations.

**For each data type**
- `holds`: one sentence. "One <everyday name>: <what is saved about it>."
- `alsoCalled`: four to eight everyday names for one item. Include the plain general word and the specific kinds
  people name (for a cup of coffee: coffee, latte, espresso). No word that mainly means another data type of this app.
- `asks`: for each action the type has (find, add, change, delete), eight example requests (see below).

**For each of the app's own tools**
- `plain`: one sentence, at most 20 words. Starts with a verb. Everyday words. Names the thing, and says what changes
  or what the person gets.
- `full`: the same sentence, then " Use when <the situation, in the person's words>. Not for <what the nearest
  other tool of this app does>." Describe the other tool's job in words. Don't write its id.
- `asks`: eight example requests.

## Example requests

Each is one sentence a person might say out loud. Every one must fit this tool and no other tool of the app.
Use realistic names and amounts. At most one of the eight names the app. No two start with the same two words.
At most two reuse the wording of the tool's title.

Write the eight in this order, each with its form:

1. `direct`: a plain command with typical details. "add a medium roast, 250 grams"
2. `casual`: says what happened, with no command word. "I just opened the Kenya bag"
3. `question`: a question. "how much of the dark roast is left?"
4. `indirect`: the need or the situation, without the item's usual name. "I'm nearly out of coffee at home"
5. `short`: two to four words, as in the middle of a conversation. "another espresso"
6. `direct`: a command in other words than number 1, with another everyday name for the thing.
7. `casual`: as number 2, another situation.
8. `indirect`: as number 4, another situation.

For a tool that only reads, numbers 2 and 7 say what the person wonders about ("I can't remember which cafe had
the good flat white").

## The file

One JSON file for each app, `v1/<app id>.json`:

```json
{
  "about": {"plain": "…", "when": "Use it when you …"},
  "types": {"<type name>": {"holds": "…", "alsoCalled": ["…"],
            "asks": {"find": [{"form": "direct", "text": "…"}], "add": []}}},
  "tools": {"<tool name>": {"plain": "…", "full": "…", "asks": [{"form": "direct", "text": "…"}]}}
}
```
