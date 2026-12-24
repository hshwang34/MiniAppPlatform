# Other models in the assistant's model test

The test itself is `../eval/run_large.py` and `grade_large.py` on branch `data-tools`. This folder holds only what was
needed to put a model with another call format through it unchanged.

| File | What |
|---|---|
| `run_large.py` | A copy of the runner with one option added, `--chat-template` |
| `qwen3-chat-template.jinja` | The template of the Qwen3-4B file, corrected to read text that arrives as parts |
| `other_calls.py` | Rewrites Gemma's and Qwen's tool calls into the form the grader reads. `python3 other_calls.py` tests it |

## Qwen3-4B-Instruct-2507 against LFM3 1.7B (2026-12-23)

`qwen3_4b_instruct_2507_mixed_int4.litertlm` (2.66 GB, Apache-2.0, Hugging Face `litert-community/Qwen3-4B-Instruct-2507`,
sha256 `9e48b165…4f3ba2fd`). Development part of the large set at 3897927, the same requests, lists of five tools
(`lists-best-v5`), instructions and grader as the LFM3 run. Weighted by kind. On a Mac's processor with four threads:
not a phone result.

| | LFM3 1.7B | LFM3 1.7B with thinking | Qwen3-4B Instruct |
|---|---|---|---|
| Right | 48% | 61% | 48% |
| Asked | 10% | | 24% |
| Wrong | 37% | | 24% |
| Harmful | 16% | 7% | 10% |
| Middle time for a reply | 6.0 s | 27 s | 26.3 s |
| Most memory | about 2 GB | | 7.8 GB |

The LFM3 columns are the main session's runs (the thinking column as it reported them).

- Qwen3-4B is not more often right. It is less often wrong, because it asks more.
- Where it should do nothing or ask (26 requests): right 10 for both, wrong 7 against 13, harmful 5 against 8.
- It took 7.8 GB of memory here and four times as long, which rules it out for a phone with 3 to 4 GB for the model
  unless a smaller build behaves differently.
- The file's own template fails with LiteRT-LM 0.21.0: it expects a message's content as text, gets a list of parts,
  and then drops the person's request without an error.
