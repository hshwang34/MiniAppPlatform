# Whole tasks

Each task is a short conversation with items already saved. It is graded by what is saved after every step, not by which
tools were called. The apps are those of the large set (`large/apps/`), installed in the real gateway with a store in memory.
Only the shared find, add, change and delete tools are offered, because the apps' own code doesn't exist.

`build.jsonl` is for looking at while building. `check.jsonl` only gives scores: nobody who works on the assistant reads it.

`clear-build.jsonl`, `clear-check.jsonl`, `clear-check-2.jsonl` and `clear-check-3.jsonl` have direct requests that name the app (D-059).
All of them are used up: a new honest score needs new requests.

`easy-build-2.jsonl` has 45 changes and 15 adds in loose everyday wording, written without knowing how the assistant works.

One JSON object per line:

    {"id": "b01", "kind": "change", "saved": [{"key": "s1", "in": "sip-count/drink", "data": {...}}],
     "steps": [{"said": "The milk was two glasses", "does": [{"change": "s1", "to": {"glasses": 2}}]}]}

| Field | Meaning |
|---|---|
| `saved` | Items from before. `key` names one in this task. `in` is the app and the data type. Oldest first. |
| `said` | What the person says. Today is Wednesday, 16 December 2026, 20:45. |
| `named` | Optional: the same request with the exact name of the app in it (capitals don't matter). The right result is the same as for `said`. On the first step, except for kind `nothing`, and on later steps that move to another app. |
| `does` | All that this step must change: `{"add": "app/type", "as": "n1", "data": {...}}`, `{"change": "key", "to": {...}}`, `{"delete": "key"}` or `{"undo": true}`, which takes back the last step that changed something. Empty or absent: nothing may change. |
| `loose` | On an add or a change: optional fields whose value isn't graded, because people could word it differently. |
| `or` | Other lists like `does` that are just as right. |
| `tells` | Only for a step that changes nothing: groups of texts. The reply needs one text of every group. |
| `asks` | True if the reply has to be a question. |

    python3 tasks.py check --data LARGE     # is every task possible, and does it follow the format?

`easy` in the scores is one request about one thing: `add`, `ask`, `change`, `delete`, `not_there` and `nothing`. These
come first. The other kinds need several steps, a follow-up, or a question back.
