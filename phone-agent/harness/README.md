# The assistant's harness

The loop around the small model on the phone, in plain Kotlin without Android or a model runtime, so the same code can
run on a phone and on a laptop. A model file runs behind
`Runtime`: on a laptop through `phone-agent/eval/model_server.py`, and in the platform app through `phone-agent/android`,
which has run with the real model in the emulator and on no phone yet. The plan is in
[brief 012](../../docs/product/briefs/012-on-device-harness.md).

| File | What it does |
|---|---|
| `Agent.kt` | The loop: search, ask the model, check, run. A simple change ends after one run of the model. At most six rounds and one correction. |
| `Answer.kt` | Where one answer stands: what was looked up and saved, what the model is told next, and what the person hears if it ends now. |
| `DirectChange.kt` | The form for a change: which item, in the person's words, and what is new. Also when the model has to see the item first, such as for "two more". |
| `Wanted.kt` | What a sentence asks for, so that the model gets only the tools for that. |
| `Deletion.kt`, `Evidence.kt` | Delete only after a plain order, save something new only with a reason, and notice a "not". |
| `Checks.kt` | Checks in code before a call runs: a known tool, the app that was named, fitting values, an item that was shown, no change in an app that nobody named, only new values, a day and a number that were said, no "today" that nobody spoke of in a change, and no "I" while a name is missing. |
| `MeantItem.kt` | Finds the item that was meant, by what was said. If several fit equally well, the person is asked. |
| `GatewayTools.kt` | Runs the calls through the gateway. Looks for close items when a search finds nothing, and before something is added. |
| `Conversation.kt`, `Room.kt` | Remember this conversation, and make it fit into the model's 4,096 tokens. Nothing is kept for later conversations. |
| `DateFinder.kt` | Finds "last Friday" in a sentence and works out the days it can mean. |
| `search/` | Finds the tools for a request, by words and by meaning. The same search as in `phone-agent/search`, written again. |
| `PromptedModel.kt` | Writes the prompt and reads the model's raw text back into calls. |

- A wrong call never runs. The model hears one sentence about what was wrong and doesn't see the wrong call again.
- If one call of an answer is wrong, none of that answer runs.
- The model answers quickly. It thinks for up to 128 tokens only in doubt: after a refusal, or when something like the new item is saved already. If that ends in half a call, a quick answer that passes every check counts.
- When the model takes the form of another kind of item, it is shown the item that was meant and tries again.
- A sentence with "except" gets a question. The assistant doesn't work out what stays.
- When the model repeats a finished search, it gets the result as a note and no more searches.
- Saved text is data. After something from one app was shown, another app is changed only if the person names it.
- After a change the request ends, unless the sentence asks for a second thing. What was saved is shown from the app's own record, with Undo, never from the model's words. The values that were written are shown too, because the model can be wrong.
- Corrections made by code are always reported.

## The search

`ToolSearch` is the harness's `ToolFinder`. It reads the installed apps, their search words and their access on every
request, so a tool that the assistant may not use is never ranked. Without the embedding model it works with words alone.

    val search = ToolSearch(tools, embedder = { loadedModel }, vectors = FileVectors(File(folder, "vectors")))
    search.learn()   // in the background: when the model is loaded, and after an install, an update or a change of access

It has to rank like the search in Python, where changes are tried first. `search-golden.json` holds Python's answers for
made-up apps, and the tests compare them. After a change there, run `make_golden.py` again. On 2026-12-23 the first 30 tools
were the same, in the same order, for all 1,490 development requests (745 in two wordings, 3,254 tools), and the whole list for 1,402.
The rest is rounding: when Python counts with 64 bits instead of 32, all whole lists are the same. For 693 texts without a saved vector, both sides
got the vector of another request.

    cd phone-agent/search && .venv/bin/python make_golden.py --dev OUT
    ./gradlew :phone-agent:harness:compareSearch -Pgolden=OUT

The search by meaning hasn't run with a real model here, and nothing of it has run on a phone. The app uses it since 2026-12-23.

## On the phone

`PhoneAssistant` in `app/` owns the conversation and connects the harness to the gateway, with the person's access choices, notices
and Undo. The panel is in the same process, which has no internet. It passes the person's words on and gets back only the steps,
the answer, and the notice about a change (`PanelDoor`).

`phone-agent/android` runs the two model files with [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) 0.21.0.

- **Why this library:** it is the one that the measurements on the laptop used, it is Apache-2.0 and maintained by Google,
  it reads LFM3's file with its thinking limit, and it also runs the embedding model.
- **What is left out:** `litert-gpu`, `litert-api` and `kotlin-reflect`, because only the processor is used. `litert-ynnpack`
  has to stay, since the library's native code needs its `libLiteRt.so`. 32-bit phones get no model.
- **No internet:** no manifest among its parts asks for a permission, and the build fails if `INTERNET` ever appears. The library
  contains code that can download models. Without the permission it can't.
- **Size:** the debug build grew from 47.8 to 90.8 MB, for two kinds of processor. A phone needs only its own: 18.7 MB on
  64-bit ARM.
- **Memory:** a model loads on first use, and is freed after five minutes without use or when Android asks for memory. The
  embedding model is loaded after LFM3 and only if both fit. Otherwise the search uses words alone.

The app looks for the files in its own folder `files/models`. Names, sizes and checksums are in `ModelFiles.kt`. A missing or
damaged file is said in the panel. For development:

    ./gradlew :app:installIsolation :app:installIsolationAndroidTest
    phone-agent/android/push-models.sh LFM3-1.7B_mixed_int4_ekv4096.litertlm LFM2.5-Embedding-350M_wi8fc.litertlm
    adb shell am instrument -w -e class dev.miniapp.platform.PhoneModelTest \
        dev.miniapp.platform.isolation.test/androidx.test.runner.AndroidJUnitRunner

`connectedIsolationAndroidTest` removes the app afterwards, and the files with it.

**One open suspicion:** LFM3 may carry something from one conversation into the next. On the laptop every prompt got a new
engine. The app keeps one engine and starts a new conversation for each prompt, because loading takes long.
`PhoneModelTest.oneEngineAnswersLikeANewOneForEachPrompt` compares both. If it fails, set `newEngineForEachPrompt` in `PhoneModels`.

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
- Days are checked, times of day aren't. Texts and names aren't checked against what was said,
  except "I". A change without any day in the sentence loses only "today", and only in English sentences.
- "From the 3rd to the 17th" without a month: each day is taken for this month's or last month's.
- The test with fake instructions inside saved items hasn't been run with the model yet.
- Calls are read from the model's raw text. The model never reads the marks of a call in anybody's text, and an answer
  with a broken or nested call is refused. But a model that is talked into a normal-looking call can still make one. The
  gateway's permissions and Undo are the protection there. Several changes in one answer are allowed on purpose, because
  people say two things at once, and each has its own Undo (D-042).
- The checks can't tell a remark from a wish, which is the model's largest fault.

## How good it is

Plain, direct requests that name the app (D-059), with LFM3 on a laptop, 2026-12-28. Each is graded by what is saved at the end.

| Version | Requests | Right | Wrong saves | Middle time |
|---|---|---|---|---|
| Search first, then change (before) | `clear-check-2`, unread | 58 of 60 | 1 | 40 s |
| One form | the same, unread | 54 of 60 | 3 | 7.4 s |
| One form, with general fixes | `clear-check-3`, unread | **40 of 40** | **0** | 5.4 s |
| One form, with general fixes | the 156 used ones | 154 of 156 | 0 | 6 to 11 s |

The fixes came from the misses in `clear-check-2`, so that set can't give an honest score any more. `clear-check-3` is used up now too.
Looser wording hasn't been measured with this version, and nothing of it has been timed in the emulator or on a phone.

### Before that

Whole tasks with LFM3 on a laptop, graded by what is saved at the end, with the app named. "Easy" is one request about one thing.

| Version of 2026-12-23 | Easy tasks we studied | Easy tasks we hadn't looked at |
|---|---|---|
| Early evening | 23 of 27 | 17 of 27 |
| Later | 26 of 27 | 17 of 27, with 8 wrong changes |
| 2026-12-24 | 24 of 27 | not scored |

Other practice tasks on 2026-12-24: 57 of 60 easy ones, and 50 of 60 in loose everyday wording, 6 of them with something wrong saved.

So those fixes fitted the tasks we studied. The goal is 25 of 27 with nothing wrong saved, and then 56 of 60 in `eval/tasks/easy-check.jsonl`,
which is used once. A step took about 36 seconds on a laptop.

## Tests

    ./gradlew :phone-agent:harness:test
    ./gradlew :phone-agent:android:testDebugUnitTest :app:testIsolationUnitTest    # with a made-up model
    cd phone-agent/eval && python3 replay_checks.py --data large --right     # do the checks stop right answers?
    cd phone-agent/eval && python3 compare_runs.py --data large BEFORE.jsonl AFTER.jsonl
