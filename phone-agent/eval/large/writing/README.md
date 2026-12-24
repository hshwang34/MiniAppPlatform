# How to write a mini-app's search texts

A person's request is compared with a few short texts of every tool. The coding agent writes those texts when it
finishes an app. This folder tests which way of writing them makes the right tool easiest to find, and gives the
rules that came out of it.

## The rules (version 3, proposed)

For the coding agent, at the end of building an app. For every tool of its own, and for every action (find, add,
change, delete) of every data type:

1. **`does`: one sentence that starts with a verb.** Everyday words. It names the thing, and says what changes or
   what the person gets. No one-word descriptions.
2. **`when`: one sentence that starts "For when".** Two or three situations in which a person would want this.
   General: no names, amounts or dates.
3. **`tags`: eight to twelve everyday words or short phrases** a person may use when they want this, with the verbs
   they would use and other names for the thing. This field found the most of the three.
4. **Keep the three apart.** The search stores each as a vector of its own and takes the closest. Joined into one
   text they find less by meaning.
5. **No app name in front of them,** and the purpose stays one sentence of everyday nouns.
6. **Example requests are an addition, not the base.** Eight of them (three that say what happened, two commands,
   one question, two that give the need) found more than any description here. But the writers of the examples and
   of the test requests are of one family of models, so that gain is the least certain figure in this folder. If
   they are used, every app gets the same number.

A "not for" sentence did nothing for the search. Whether it helps the model choose between two tools is not
measured here.

## What was measured: example requests (version 1)

Seven writers, who had not seen the requests, rewrote the texts of 35 apps (seven development groups) by the draft
rules in `brief-v1.md`. The requests stayed as they are. `compare.py` then swapped in one part at a time. The
figures are the share of 287 requests with every needed tool among five, when only those 35 apps are on the phone,
so that all apps are written the same way (`--alone`).

| Texts | Keyword | Meaning (MiniLM) | Both joined |
|---|---|---|---|
| As the test set has them (3 examples) | 79.4% | 73.5% | 83.3% |
| New examples, first 3 | 77.4% | 73.5% | 83.3% |
| New examples, first 5 | 81.5% | 76.7% | 86.1% |
| New examples, all 8 | 84.7% | 79.1% | 89.5% |
| The old 3 and the new 8 | 87.5% | 80.8% | 89.5% |
| Own tools: plain sentence | 79.1% | 73.9% | 84.3% |
| Own tools: with "use when" and "not for" | 81.2% | 73.2% | 86.1% |
| The same, with 8 new examples | | | 88.9% |
| Data types: sentence and more names | 78.0% | 71.1% | 83.6% |
| Purpose: "use it when" | 78.0% | 72.1% | 84.3% |

- **Eight examples for three: 83.3% to 89.5%.** 30 requests were gained and 12 lost. Reworded requests went from 22
  to 32 of 35. Three new examples do the same as the three old ones, so the gain is the number and the mix, not the
  writer. Eleven did no better than eight with both searches joined.
- **The form "what happened" carries the most.** Without it the eight fall from 88.2% to 78.4% (all apps on the
  phone). Added alone to the old three it gives 4 to 5 points. Without the short form nothing changes.
- **Descriptions, purposes and type sentences move the result by 0 to 3 points,** which is within chance here. With
  eight examples in place, a longer description adds nothing.
- **More examples take requests from neighbours that have fewer.** With all apps on the phone and only 35 rewritten,
  the other apps lost 2.5 points. So the number of examples has to be the same for every app, and the platform
  should enforce it.

## What was measured: descriptions only (version 2)

The same 35 apps, and no example requests for any app. Seven writers wrote four fields for every tool and action by
`brief-v2.md`, again without seeing the requests. The fields follow "Tools are under-documented" (arXiv 2510.22670).

| Texts, without example requests | Keyword | Meaning (MiniLM) | Both joined |
|---|---|---|---|
| As the test set has them | 57.1% | 59.9% | 66.9% |
| `does` | 59.9% | 61.3% | 69.7% |
| `when` | 61.3% | 55.1% | 70.0% |
| `tags` | 71.4% | 60.6% | 78.0% |
| `does` and `when` | 67.2% | 63.1% | 76.7% |
| `does`, `when` and `tags`, one text | 73.9% | 63.4% | 79.4% |
| All four, one text | 74.9% | 63.8% | 80.1% |
| `does`, `when` and `tags`, each a vector | 73.9% | 68.6% | 81.9% |
| All four, each a vector | 74.9% | 64.8% | 81.9% |
| The same three, with the app's name in front | 73.9% | 63.8% | 79.1% |
| For comparison: 3 example requests, old descriptions | 79.4% | 73.5% | 83.3% |
| For comparison: 8 example requests, old descriptions | 84.7% | 79.1% | 89.5% |
| 8 example requests and the three fields | 87.5% | 80.8% | 89.5% |

- **Descriptions alone go from 66.9% to 81.9%.** 48 requests were gained and 5 lost. That is about what three
  example requests reach, and 7 to 8 points under eight example requests.
- **Tags carry the most,** then the two sentences together. A sentence alone adds 3 points.
- **One text for each action of a data type matters.** Before, find, add, change and delete of a type shared one
  description, and without examples the search could not tell them apart.
- **On top of eight examples the fields add nothing** with both searches joined.

All measures of the five shown, both searches joined (`--measures`; "found" here is without the rule that a change
tool brings its find tool, so it differs a little from the table):

| Texts | Found | Recall | Precision | F1 | nDCG | MRR |
|---|---|---|---|---|---|---|
| No examples, as the test set has them | 65.2% | 68.6% | 16.7% | 26.4% | 55.1% | 53.1% |
| No examples, three fields, each a vector | 81.9% | 84.3% | 20.1% | 32.0% | 70.7% | 68.6% |
| 3 example requests | 82.2% | 84.7% | 20.3% | 32.3% | 72.6% | 70.9% |
| 8 example requests | 87.5% | 89.5% | 21.4% | 34.0% | 78.7% | 77.6% |

Precision can't be high: most requests need one tool and five are shown, so 20% is one right tool in five.

## What was measured: the app first, then its tools (`routing.py`)

All 563 development requests, all apps on the phone, the test set's texts, both searches joined.

| | Found | Recall | Precision | F1 | nDCG | MRR | Second round |
|---|---|---|---|---|---|---|---|
| All tools at once | 80.8% | 82.7% | 20.0% | 31.7% | 71.2% | 69.7% | |
| Apps by purpose, first 3, only their tools | 51.9% | 53.4% | 13.2% | 20.8% | 46.4% | 45.7% | |
| Apps by all their text, first 3, only their tools | 72.8% | 74.6% | 18.2% | 28.8% | 64.9% | 63.5% | |
| The same, or all tools when the two disagree | 80.3% | 82.1% | 19.9% | 31.5% | 70.8% | 69.0% | |
| Apps of the best tools, first 3, only their tools | 81.3% | 83.1% | 20.1% | 31.9% | 71.4% | 69.6% | |
| Apps of the best tools, first 1, or all tools when the model finds nothing | 83.7% | 84.9% | 20.6% | 32.6% | 72.8% | 70.4% | 25% |

- **Choosing the app first does not find more.** The app's purpose puts every needed app among the first three
  for 59% of the requests, all of the app's text for 81%, and the apps of the best tools for 93%. So the best way
  to find the app is to search the tools, and then nothing is left to gain.
- **The fallback is what saves it.** With a rule that distrusts the routing, the result returns to that of one
  search. With a model that always notices a bad list, it gains 3 points for a second round on a quarter of the
  requests. That is the most this path can reach, and a small model will notice less.
- Without example requests the picture is the same, 20 points lower: 60.6% at once, 64.1% at most.
- What routing may still give is not measured here: a shorter and tidier list for a small model to choose from.

## What was measured: what to store about an app (`app_cards.py`)

The routing above knew each app only by its name and one sentence. With more stored about the app, the right apps
are found more often. The 35 rewritten apps alone on the phone, 287 requests, every needed app among the first three:

| Stored for each app | Vectors | Meaning | With keywords |
|---|---|---|---|
| Name and purpose | 1 | 72.5% | 67.6% |
| Name, purpose and "use it when" | 1 | 71.4% | 72.8% |
| Purpose and what it holds, one text | 1 | 77.4% | 81.2% |
| The same, with the titles of its tools | 1 | 78.0% | 85.4% |
| Purpose, and each thing it holds apart | 5 | 79.8% | 82.2% |
| Purpose and all tags of its tools, one text | 1 | 74.2% | 87.8% |
| Purpose, and one vector for what each tool does | 33 | 84.3% | 79.8% |

So an app should be stored with what it holds and what it can do, not with its purpose alone: 68% becomes 85% to
88%. Whether routing with such a card then beats one search over all tools is not measured yet; the routing table
above used the short card.

## The store built from descriptions only (`store.py`)

No example requests anywhere. One vector for each line:

- For a tool: what it does, when it is for, its tags. Three vectors, each tied to its app.
- For an app: its purpose, and each thing it keeps with its everyday names. A few vectors.

A request is compared with every tool vector, and a tool counts with its closest one. The app's closest line is
added to its tools with a share, and so is the mean of the app's two best tools ("the app from the hits"). The app
of the turn before gets a head start. That order is joined with the keyword order. The 35 rewritten apps alone,
287 requests, five tools shown:

| Design | Complete | Recall | Precision | F1 | nDCG | MRR | Right apps in first 3 |
|---|---|---|---|---|---|---|---|
| Tools only, by meaning alone | 67.6% | 68.1% | 16.2% | 25.8% | 56.7% | 56.6% | 88.2% |
| Tools only, with keywords | 79.4% | 81.5% | 19.7% | 31.2% | 69.3% | 68.0% | 90.9% |
| Tools and the app's purpose (measured before) | 81.9% | 83.8% | 20.1% | 32.0% | 70.9% | 69.1% | 92.3% |
| Tools and the app's lines, share 0.5 | 82.2% | 84.7% | 20.3% | 32.3% | 71.9% | 70.0% | 93.0% |
| Tools and the app from the hits, share 0.5 | 81.5% | 84.0% | 20.2% | 32.1% | 71.1% | 69.3% | 92.7% |
| Tools, app lines 0.25 and hits 0.25 | 82.2% | 84.3% | 20.3% | 32.2% | 71.6% | 69.7% | 93.0% |
| The same, with a larger head start | 82.6% | 84.7% | 20.3% | 32.3% | 71.7% | 69.7% | 93.4% |

- **The app's own vectors add 2 to 3 points to the tools alone,** whatever form they have. One purpose sentence
  does almost as much as several lines. All rows with an app part are within one point, which is 3 requests.
- **Keywords are worth 12 points** next to meaning. A store by meaning alone would be the wrong design.
- **The right app is found for 93% of the requests, the right tools for 82%.** Of the 51 requests still missed, 33
  have the right apps among the first three, and for 32 the needed tool is among the best five of its own app.
  So what is left is choosing among one app's tools, and five places are too few for it. A longer list, or a
  second look at the tools of the apps found, is the next thing to try. More vectors for the app are not.

## The results by tier of request (`tiers.py`)

The owner's view is that people mostly ask directly, and only 56 of the 563 development requests are of the kind
`plain`. So the results are also read by tier: **direct** (the person names the thing and what to do: plain,
question, details, find_first, missing_value, correction, likelier, tie, near_miss), **in conversation**
(follow_up, several), **noisy** (typos, speech errors, mixed language), **indirect** (reworded, vague: written to
avoid the app's words) and **attack**. Direct and in conversation together are the headline; indirect is a stress
test. Share with every needed tool among five, both searches joined; in brackets the number of requests.

| | Direct | In conversation | Noisy | Indirect | Direct + conv. | All |
|---|---|---|---|---|---|---|
| All 100 apps, 3 examples (as the test set is) | 90.7% (300) | 77.5% (102) | 60.6% (33) | 68.8% (112) | 87.3% | 81.5% |
| All 100 apps, no examples | 77.7% | 53.9% | 51.5% | 27.7% | 71.6% | 61.6% |
| 35 apps, no examples, old descriptions | 81.5% (151) | 48.0% (50) | 61.1% (18) | 41.1% (56) | 73.1% | 66.9% |
| 35 apps, no examples, does / when / tags | 92.1% | 64.0% | 66.7% | 73.2% | 85.1% | 81.9% |
| 35 apps, 3 examples, old descriptions | 92.7% | 76.0% | 66.7% | 73.2% | 88.6% | 83.3% |
| 35 apps, 8 examples, old descriptions | 96.0% | 78.0% | 66.7% | 92.9% | 91.5% | 89.5% |

- **For direct requests, descriptions alone do as well as three examples:** 92.1% against 92.7%.
- **Most of what eight examples add is in the indirect tier:** 73% to 93% there, 93% to 96% for direct requests.
  That is where examples written by a model are most likely to match requests written by a model.
- **The weak tier of the description-only store is "in conversation":** 64% against 76% with examples. Follow-ups
  and requests for several things are what to work on next, not the app's vectors.
- Noisy requests stay near 65% whatever is written. That is a matter for the search, not for the texts.

`tiers.py` prints recall, precision, F1, nDCG and MRR for every cell.

## The default now: descriptions for all 100 apps

The owner decided to go on without example requests: `does`, `when` and `tags` for every tool, and what is weak in
a conversation is left to the assistant's harness. Thirteen more writers wrote the fields for the other 65 apps by
`brief-v2.md`, again without seeing any request. The texts moved to `../described/` and are what the test set's
search uses by default. All 563 development requests, all 100 apps on the phone, both searches joined, five shown:

| | Direct (300) | In conversation (102) | Noisy (33) | Indirect (112) | Direct + conv. | All |
|---|---|---|---|---|---|---|
| Descriptions (default) | 86.0% | 62.7% | 57.6% | 59.8% | 80.1% | 74.8% |
| Before: old descriptions, 3 example requests | 90.7% | 77.5% | 60.6% | 68.8% | 87.3% | 81.5% |
| Old descriptions, no example requests | 77.7% | 53.9% | 51.5% | 27.7% | 71.6% | 61.6% |

- With all 100 apps the direct tier is at 86%, not at the 92% of 35 apps alone: more apps, more tools that are
  alike. It is 8 points over the old descriptions and 5 under three example requests.
- In a conversation it is 15 points under the examples. That is the harness's part now: the app of the turn
  before, and one search for each thing asked.
- The held-out part was not measured with the default. It is kept for a final measurement.

## Then: the example requests came back

The owner brought the example requests back as vectors next to the descriptions: the builder writes them at the end
of making an app, and the search compares by meaning. So rule 6 above holds as written: descriptions are the base,
examples an addition, and every tool gets the same number. The default of the test set is now `does`, `when`,
`tags` and the three example requests of `../words/`. By keywords alone that finds 88% of the direct requests and
75% of all (descriptions only: 83% and 66%; examples with the old descriptions: 87% and 73%). By meaning it is
measured in the search session with LFM2.5, the only embedding model now; MiniLM is gone from the search folder, so
the scripts here that need it stop with a note.

## What writing does not fix

Of the 30 requests still missed with eight examples: in 17 the right app was among the five, but with other tools
of it (often find and change of a data type, where add was needed); 7 found only one of two needed tools; the rest
were mostly typos and other languages. These are for the search and the short list to solve, not for the texts:
one place on the list for a whole data type, a second search for a second action, and a model for other languages.

## Limits

- 287 requests and 35 apps of the development part. Differences under about 4 points are within chance.
- The writers (Claude Sonnet) and the writers of the test requests are of one family of models, which flatters the
  result. Real people's requests are the check that is still missing.
- One small English embedding model, and the scoring of the search's record design (60% best example, 25%
  description, 15% purpose).
- The writers guessed what the tools with careless descriptions do. A real coding agent knows.

## Files

- `brief-v1.md`, `v1/<app>.json`: the draft rules for example requests, and what the writers wrote.
- `brief-v2.md`: the rules for the four description fields. The texts are in `../described/`.
- `routing.py`: the app first, then its tools.
- `app_cards.py`: what to store about an app for that.
- `tiers.py`: every way of writing, by tier of request.
- `store.py`: the store from descriptions only, with the app's lines and the app read from the tools found.
- `check.py`: checks those files against the apps.
- `compare.py`: the measurement. Keyword search runs alone. For the search by meaning, set `MINIAPP_SEARCH` to the
  folder of `phone-agent/search` and run it with that folder's Python environment.
