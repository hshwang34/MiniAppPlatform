# Writing the search texts of a mini-app without example requests: draft rules, version 2

Version 1 found that example requests help most. They are also guesses about how people will talk. This version
tests how far descriptions alone can go, when they are written for the search. The four fields follow "Tools are
under-documented" (arXiv 2510.22670): what it does, when to use it, what it is not for, and tags.

A person talks to one voice assistant that has about 100 mini-apps and 3,000 tools. They do not say the app's name.
They say what happened or what they want, in their own words. Your texts are what their sentence is compared with.

## What to write

For each action a data type has (find, add, change, delete), and for each of the app's own tools, four texts.
None of them is a request, and none is something a person would say.

**`does`**: one sentence, at most 20 words, that starts with a verb. Everyday words. It names the thing, and says
what changes or what the person gets.

> Saves a new bag of coffee beans with its roast and how much is in it.

**`when`**: one sentence, at most 30 words, that starts "For when". Two or three situations in which a person
would want this: what has just happened, what they want, or what they wonder about. General: no names of people,
no amounts, no dates.

> For when you have bought or been given a new bag of coffee, or start keeping track of one you already own.

**`not_for`**: one sentence, at most 20 words, that starts "Not for". It names the nearest other tool's job, in
words, without its id.

> Not for taking coffee off a bag you have used, or for correcting a bag that is already saved.

**`tags`**: eight to twelve everyday words or phrases of two or three words that a person may use when they want
this. Include the verbs they would use and other names for the thing. No sentences, no app name, and no word that
fits another tool of the app better.

> new bag, bought beans, coffee beans, got coffee, add, save, roast, fresh bag, picked up

## The file

One JSON file for each app, `v2/<app id>.json`:

```json
{
  "types": {"<type name>": {"find": {"does": "…", "when": "For when …", "not_for": "Not for …", "tags": ["…"]},
                            "add": {}}},
  "tools": {"<tool name>": {"does": "…", "when": "For when …", "not_for": "Not for …", "tags": ["…"]}}
}
```
