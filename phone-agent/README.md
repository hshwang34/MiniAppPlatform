# The assistant on the phone

An agent of our own, with a small model that runs on the phone. So far there is only a first test of two models.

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
