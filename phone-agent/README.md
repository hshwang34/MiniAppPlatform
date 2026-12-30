# The assistant on the phone

An agent of our own, with a small model that runs on the phone. The loop, the checks and the tool search are in
[`harness/`](harness/README.md). This page has the tests of the models alone, with short lists of tools and without the harness:
a small one with two models, and a larger one with LFM3.

`eval/` has 30 requests. Each comes with five tools, as if a search had already found them. An answer is graded in
three steps: was the right tool **chosen** (or rightly none), is the call **valid**, and are the values **right**.
Eight requests must not lead to a call.

```
cd phone-agent/eval && python3 -m unittest test_grade test_run_model
```

This checks the grading and how a model's answer is read. It also shows what plain word matching reaches without a
model: 1 of 30.

## Results so far

One run of each on 2026-12-23, on a laptop (Apple M1 Pro, processor only, 4 threads), with `run_model.py`,
LiteRT-LM 0.21.0 and 4-bit model files. Always the likeliest word, and at most 512 tokens for thinking.

| Model | Right tool | All right | Calls that should not have been made | Middle time | Slowest |
| --- | --- | --- | --- | --- | --- |
| LFM3 1.7B | 26 of 30 | 23 of 30 | 3 of 8 | 3.8 s | 6.4 s |
| LFM3 1.7B, thinking | 28 of 30 | 28 of 30 | 1 of 8 | 12.9 s | 24.3 s |
| MiniCPM5 2B | 23 of 30 | 20 of 30 | 0 of 8 | 5.5 s | 7.8 s |
| MiniCPM5 2B, thinking | 25 of 30 | 22 of 30 | 1 of 8 | 15.2 s | 40.6 s |

- Without thinking, LFM3 makes up a value rather than ask, and mixes up the old and the new value of a change.
- MiniCPM5 often asks whether it should do what was just asked for.
- "Remind me to water the fern on Sunday" marks the fern as watered in three of the four runs.

These are not times on a phone. The test is small, in English and written by us, so it can show that a model is not
good enough, but not that it is. The models are not part of this repository. Decision D-040 has the reasons for
choosing these two.

## The large test

A phone with 100 apps and about 3,200 tools. A search picks a few tools for each request, and the model gets only those.
The requests are from the 745 development requests in [`eval/large/requests-dev.jsonl`](eval/large/README.md), as they were at commit 3897927.

```
python run_large.py MODEL.litertlm --data FOLDER --lists LISTS.jsonl --out REPLIES.jsonl --size 5 --each 4
python3 grade_large.py REPLIES.jsonl --data FOLDER --show harmful
```

LFM3 1.7B on 2026-12-23, on the same laptop, one run each. 110 requests, about four of each kind, and every kind
weighs as much as it does in the whole set. The search combines words and meaning (MiniLM).

| | Right | Harmful | Middle time | Slowest |
| --- | --- | --- | --- | --- |
| 5 tools | 48% | 16% | 6.0 s | 15 s |
| 10 tools | 46% | 16% | 9.4 s | 17 s |
| 5 tools, the needed ones always among them | 53% | 17% | 5.9 s | 13 s |
| 5 tools, thinking | 61% | 7% | 27 s | 79 s |
| 5 tools, thinking only when the quick answer would change something | 54% | 7% | 8.9 s | not measured |

The last line isn't a run. It was put together from the replies of the first and the fourth, and adds both times.

- **The model is the limit, more than the search.** A perfect list adds about 5 points, and thinking adds 13.
- **It acts when it shouldn't.** It called a tool for 22 of 40 requests that need only words, and for 15 with thinking.
  Quotes, "if" and other people's news are the hardest.
- **It gets dates wrong.** "On Sunday" became 17 December (tomorrow), and 14 December with thinking. It should pass on
  the person's words, and code should work out the date.
- **Lookalike apps fool it,** also with thinking.

What a tool was given in the 16 saves that were graded right with thinking was read by hand, and all fit. The times
don't include the search. With about four requests of each kind, differences of a few points can be chance.
