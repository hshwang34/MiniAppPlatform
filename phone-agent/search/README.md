# Finding the right tools

With 100 apps there may be 2,000 tools. A small model can't read them all, so a search picks a few for each
request, and the model chooses among those. This folder compares ways to search, in Python because that is quick to
change. The settled one, `best.py`, is written again in Kotlin for the phone, in `../harness`.

| File | What it is |
|---|---|
| `cards.py` | A card: everything the search may read about one tool (brief 011) |
| `by_words.py` | Ranked keyword search (BM25), with weights for the parts of a card and an option for typing slips |
| `context.py` | Uses the conversation: earlier turns, and a head start for the tool used last |
| `by_meaning.py` | Search by closeness of meaning. The model is replaceable, and none is included yet |
| `combine.py` | Joins several searches into one ranking |
| `records.py` | Meaning search over one record per app, data type, own tool and example request |
| `compare.py` | Measures them all on the test set in `../eval/large` |
| `make_golden.py` | Writes what `best.py` answers, to compare the search in Kotlin with it |
| `make_average.py` | Writes the average vector of the general requests for the phone |
| `compare_records.py` | Measures the record design against the others, one model at a time |

```
python3 test_search.py            # needs nothing else
python3 compare.py                # the table
python3 compare.py --kinds        # by kind of request
python3 compare.py --show missed  # why each missed request was missed
```

Every search returns, for each tool, its score and **why**: the words that matched, or the closest phrase. A wrong
result can then be traced to the search or to the model.

The measure is the test set's own: is every tool that the request needs among the K tools shown? The held-out part
of the test set is never read here.

## The model

LFM2.5 is the only embedding model since 2026-12-23 (the owner's choice). all-MiniLM-L6-v2 was the comparison in
the tables below (English only, 384 numbers); its code was removed, the numbers stay as a record.

Not in the repository. `models.py` reads it from `.models/`, which git ignores:

| Model | File | From | Size |
|---|---|---|---|
| LFM2.5-Embedding-350M (LFM Open License v1.0) | `.models/lfm25-embedding/LFM2.5-Embedding-350M_wi8fc.litertlm` | Hugging Face, `litert-community/LFM2.5-Embedding-350M` | 370 MB, sha256 `e941f90e…cab5cdb3` |

```
uv venv --python 3.12 .venv && uv pip install --python .venv/bin/python -r requirements.txt
.venv/bin/python compare.py
```

## Results (2026-12-23)

Development part: 100 apps, 3,254 tools, 564 requests that need a tool. On a Mac's processor, not on a phone.
Share of requests with every needed tool on the short list (`.venv/bin/python compare.py`):

| Search | 3 | 5 | 8 | 10 | 12 |
|---|---|---|---|---|---|
| Words (the test set's baseline) | 65% | 73% | 78% | 79% | 80% |
| Words with the conversation | 69% | 77% | 83% | 85% | 86% |
| The same without example requests (`asks`) | 50% | 57% | 64% | 67% | 68% |
| Meaning only, MiniLM | 56% | 65% | 72% | 74% | 77% |
| Meaning only, LFM2.5 | 43% | 51% | 59% | 63% | 66% |
| Words and MiniLM | 72% | 80% | 85% | 88% | 89% |
| Words, MiniLM and LFM2.5 | 71% | 82% | 87% | 89% | 90% |

What was learned:

- **Example requests on the cards are worth the most:** 20 points for words, and reworded requests go from 3% to
  41%. Meaning search rises with each one added (48%, 57%, 63%, 65% at five tools for none, one, two, three).
- **The conversation is next:** follow-ups go from about 25% to 80% at five tools. With only one earlier turn in most
  test conversations, 1 and 7 turns score alike.
- **Meaning search alone is worse than words.** Combined they gain 3 to 5 points. They often disagree completely:
  for some reworded requests the right tool is first by meaning and beyond place 800 by words.
- **How to combine matters.** Rank fusion with k = 10 beat k = 60, taking turns, and counting words twice.
- **What is embedded matters:** one sentence for the tool and one entry for each example request, not every field.
- **LFM2.5** is far better on mixed languages (73–82% against 18–27% at five tools) and worse on plain English.
  The cause, found by another session: its vectors have a large part in common, which hides the differences.
  `Meaning(centred=True)` takes that part away. Reported there: 51% becomes 66% at five tools, and words with
  LFM2.5 reach 83%. The table above is from before this correction and has to be measured again.
- **A limit of tools for each app made it worse,** because many requests need several tools of one app.
- **No score tells reliably that nothing fits** ("tells apart": 71% at best, where 50% is a coin).
- **The ceiling of these three searches is 86% at five tools** (the needed tools are in the first five of at least
  one). The aim of 95% needs something more: more example requests, a second step that reorders the first 12 to 20,
  or a reworded second search.

## The record design (2026-12-23, test set at 3897927)

`records.py`, measured with `.venv/bin/python compare_records.py`. Development part, 563
requests that need a tool. 11,954 vectors for 3,254 tools, where the search above needs 13,016.

| Search | 3 | 5 | 8 | 12 |
|---|---|---|---|---|
| Words with the conversation | 69% | 78% | 83% | 86% |
| Meaning as above, MiniLM / LFM2.5 centred | 57% / 57% | 66% / 66% | 73% / 75% | 77% / 80% |
| Records, MiniLM / LFM2.5 centred | 61% / 63% | 69% / 72% | 75% / 79% | 79% / 82% |
| Words and meaning as above, MiniLM / LFM2.5 | 72% / 73% | 81% / 83% | 86% / 88% | 89% / 91% |
| Words and records, MiniLM / LFM2.5 | 72% / 75% | 82% / 84% | 88% / 89% | 90% / 92% |

- Centring is confirmed here: LFM2.5 alone goes from 51% to 66% at five tools, level with MiniLM, and ahead of it
  when joined with words.
- With LFM2.5 and words at five tools: mixed languages 91%, a tie between two apps 85%, reworded 61%.
- The app's purpose as 15% of the score adds a point or two. As a strict filter (first 3 apps) it loses 20 points
  alone and 12 with words.
- Follow-ups are better with the earlier message added to the request (88% with words) than with only a head start
  for the last app (78%).
- Weights tried: 60/25/15 (agreed), 50/35/15, and a head start of 0%, 10% and 20%. The differences are a point or two.

## Written descriptions, no example requests (2026-12-23, test set at 334e226)

The test set's default search texts are now what a tool does, when it is for and its tags. `cards.DESCRIBED` is the
keyword search over them, `described.py` the search by meaning (three vectors a tool, the closest counts, plus a
quarter of the app's purpose), `compare_described.py` measures both by tier. 563 development requests, share found
with five tools shown, on a Mac.

| | Direct | In conversation | Noisy | Indirect | Attack | All |
|---|---|---|---|---|---|---|
| Baseline of the test set | 83.0 | 44.1 | 51.5 | 46.4 | 68.8 | 66 |
| Words with conversation | 82.7 | 68.6 | 66.7 | 46.4 | 81.2 | 72 |
| Words and MiniLM | 86.3 | 66.7 | 72.7 | 61.6 | 81.2 | 77 |
| Words and LFM2.5, centred on the tags | 86.0 | 64.7 | 78.8 | 61.6 | 81.2 | 77 |
| Words and LFM2.5, centred on 296 general requests | 88.7 | 69.6 | 78.8 | 62.5 | 81.2 | 79 |
| Words and LFM2.5, centred on the old examples | 89.3 | 70.6 | 78.8 | 65.2 | 87.5 | 80 |
| Before: words with example requests | 87.0 | 74.5 | 72.7 | 56.2 | 81.2 | 78 |
| Before: words and LFM2.5 records with examples | | | | | | 84 |

- LFM2.5 needs the average request vector taken away. Which requests that average comes from is worth 3 points:
  the tags read as requests give 77%, the old example requests 80%. The second uses the examples only for that one
  average, not for finding tools. A fixed set of 296 general requests, tied to no app and written without
  sight of any app or test request (`general-requests.txt` of the test set, 53ea8b5), gives 79% and is what `best.py` uses.
- Without conversation (no earlier words, no head start) the best row falls from 80% to 76%, follow-ups from 71% to 49%.
- A head start of 20% for the app of the last turn: 80% with the general requests (follow-ups 71.6), 78% with MiniLM.
- `best.py` is the settled search (general requests, head start 20%) and writes its lists for the model test.

## Written descriptions and example requests (2026-12-23, later the same day)

The owner brought the example requests back, each as its own vector, embedded as a request. `cards.DEFAULT` is the
keyword search over both, `described.ByDescribed(examples=True)` the search by meaning. LFM2.5 centred on the general
requests, head start 20%. 563 development requests, five tools shown, from `compare_described.py LFM2.5`.

| | Direct | In conversation | Noisy | Indirect | Attack | All |
|---|---|---|---|---|---|---|
| Baseline of the test set | 87.7 | 55.9 | 63.6 | 62.5 | 81.2 | 75 |
| Words with conversation | 87.3 | 78.4 | 78.8 | 62.5 | 87.5 | 80 |
| Words and LFM2.5, without examples | 88.7 | 71.6 | 78.8 | 62.5 | 81.2 | 80 |
| Meaning alone, closest of all vectors | 77.7 | 52.0 | 84.8 | 67.9 | 50.0 | 71 |
| Meaning alone, half example and half text | 84.3 | 58.8 | 81.8 | 74.1 | 68.8 | 77 |
| Words and LFM2.5, closest of all vectors | 92.0 | 75.5 | 84.8 | 79.5 | 93.8 | 86 |
| **Words and LFM2.5, half and half (`best.py`)** | 92.0 | 75.5 | 84.8 | 78.6 | 93.8 | 86 |
| Words and LFM2.5, 30% example | 93.0 | 77.5 | 84.8 | 80.4 | 93.8 | 87 |

With `best.py`: 80% at three tools, 86% at five, 91% at eight, 94% at twelve.

- The examples are worth 6 points on top of the written texts, most of it on indirect wording (63% to 79%).
- "Closest of all vectors" lets an example outvote the written text, which hurts meaning alone (71% against 77%)
  because a request is closer to any request than to a description. Mixing the two fixes that. Joined with keywords
  the difference is gone, and 30% is within a point of 50%, so the round number is kept.
- Examples in only one of the two searches give 83% to 84%: both need them.

## A named app narrows the search (2026-12-23)

`named.py`: when the request holds the exact name of an installed app, only that app's tools are ranked. `best.py`
uses it. Only 28 of the 563 development requests name an app today; of those, 27 are found with five tools shown
(25 before). All requests: 86.3% (86.0% before), attack tier 100% (93.8%). Wordings with names are being written for
the test set, and will be the main score.

## The named wording, now the main score (2026-12-23, test set at 0ad84d9)

`.venv/bin/python best.py` prints both wordings. 563 development requests, 537 of them name an app.

| Five tools shown | Direct | In conversation | Noisy | Indirect | Attack | All |
|---|---|---|---|---|---|---|
| Named: test set's keywords | 95.0 | 82.4 | 72.7 | 87.5 | 81.2 | 90 |
| **Named: `best.py`** | 93.3 | 84.3 | 97.0 | 90.2 | 100.0 | 91 |
| Without the name: test set's keywords | 87.7 | 55.9 | 63.6 | 62.5 | 81.2 | 75 |
| Without the name: `best.py` | 92.3 | 75.5 | 84.8 | 78.6 | 100.0 | 86 |

Named, `best.py`: 83% at three tools, 91% at five, 96% at eight, 98% at twelve.

- With the app named, the search only has to order one app's tools, so the two searches are close at five tools.
  The gain is in the noisy requests and in longer lists.
- 48 requests are missed at five. The largest group (10) are corrections said without a word like "change" ("the
  Huila bag has only 120 grams left, not 250"): the add tool ranks above the change tool. Direct is 1.7 points under
  the keyword baseline for that reason.
