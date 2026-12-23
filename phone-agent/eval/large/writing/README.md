# How to write a mini-app's search texts

A person's request is compared with a few short texts of every tool. The coding agent writes those texts when it
finishes an app. This folder tests which way of writing them makes the right tool easiest to find, and gives the
rules that came out of it.

## The rules (version 2, proposed)

For the coding agent, at the end of building an app:

1. **Write eight example requests for every tool, and for every action of every data type.** This is the rule that
   matters. Everything else below is small next to it.
2. **Write them as a person speaks to an assistant with a hundred apps.** They say what happened or what they want.
   They rarely name the app, and they rarely use the tool's title.
3. **Mix the forms.** Of the eight:
   - three say what happened, with no command word: "I just opened the Kenya bag". This form found the most.
   - two are plain commands with typical details: "add a medium roast, 250 grams".
   - one is a question: "how much of the dark roast is left?"
   - two give the need or the situation without the item's usual name: "I'm nearly out of coffee at home".
4. **Every example fits this tool and no other tool of the app.** Where an own tool and a shared action are close
   (marking a job done, and changing a job), give the special case to the own tool and keep it out of the shared one.
5. **Describe an own tool in one plain sentence** that starts with a verb, names the thing and says what changes or
   what the person gets. No one-word descriptions.
6. **Keep the purpose to one sentence** of everyday nouns, and give each data type four to eight everyday names.

The tested mix had two "what happened" examples and one short one. Giving the short one's place to a third
"what happened" example follows from the results, but that exact mix has not been measured yet.

Not needed: requests of two to four words, "use it when" lists in the purpose, and "not for" sentences in a
description. None of them found more.

## What was measured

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

- `brief-v1.md`: the draft rules the writers got.
- `v1/<app>.json`: what they wrote. Each example request carries its form.
- `check.py`: checks those files against the apps.
- `compare.py`: the measurement. Keyword search runs alone. For the search by meaning, set `MINIAPP_SEARCH` to the
  folder of `phone-agent/search` and run it with that folder's Python environment.
