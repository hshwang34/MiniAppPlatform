# The assistant's harness

The loop around the small model on the phone, in plain Kotlin without Android or a model runtime, so the same code can
run on a phone and on a laptop. **No model is connected yet.** The plan is in
[brief 012](../../docs/product/briefs/012-on-device-harness.md).

| File | What it does |
|---|---|
| `Agent.kt` | The loop: search, ask the model, check, run, give the result back. At most four rounds and one correction. |
| `Checks.kt` | Six checks in code before a call runs: known tool, the app that was named, fitting values, an item that was shown, a day and a number that were said. |
| `DateFinder.kt` | Finds "last Friday" in a sentence and works out the days it can mean. |

- A wrong call never runs. The model hears one sentence about what was wrong and doesn't see the wrong call again.
- If one call of an answer is wrong, none of that answer runs.
- After a change the request ends. What was saved is shown from the app's own record, with Undo, never from the model's words.
- Corrections made by code are always reported.

## What was taken from ADK

Google's [Agent Development Kit for Kotlin](https://github.com/google/adk-kotlin) was read for its design. No code was
copied, and it isn't a dependency (D-043).

| Same idea | Different here |
|---|---|
| Tools can differ for each request | They always come from the search |
| Code can stop or correct a call before it runs | A fixed list of checks, and each one can be measured alone |
| A limit on rounds, and a retry with a reason | One correction instead of three. ADK repeats the wrong arguments and adds a long guide. Small models tend to repeat a failed call that they can see, so here they get one sentence |

## Known limits

- Words for days and numbers are English. Names of weekdays and months come from the system for any language that is
  switched on. Numbers in another script aren't checked, and German or Spanish number words can be stopped wrongly.
- Days are checked, times of day aren't. Texts and names aren't checked against what was said.
- "From the 3rd to the 17th" of next month: the 17th is taken for this month's or last month's.
- The checks can't tell a remark from a wish, which is the model's largest fault.

## Tests

    ./gradlew :phone-agent:harness:test
    cd phone-agent/eval && python3 replay_checks.py --data large --right     # do the checks stop right answers?
    cd phone-agent/eval && python3 compare_runs.py --data large BEFORE.jsonl AFTER.jsonl
