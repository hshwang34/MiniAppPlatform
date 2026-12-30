"""
Asks a model file the requests of the large set, each with a short list of tools, and saves its replies.

    python run_large.py MODEL.litertlm --data FOLDER --out REPLIES.jsonl [--size 5] [--perfect] [--think]
                        [--each 4] [--kinds plain,reworded] [--lists LISTS.jsonl] [--same-as REPLIES.jsonl]
                        [--chat-template TEMPLATE.jinja]

Grading is a second step (grade_large.py), so that replies can be graded again when a label changes. A run that was
stopped goes on where it was. Only the development part is used. FOLDER is the large set (dataset.py and the rest).
--perfect puts the needed tools on the list, which shows what the model does when the search makes no mistakes.
--lists takes the lists of another search: {"id": "...", "tools": ["app/tool", ...]} on each line, best first.
--same-as asks only the requests of an earlier run, so that two runs can be compared.
"""

import argparse
import copy
import json
import random
import resource
import sys
import time
from collections import defaultdict
from pathlib import Path
from typing import Any

SYSTEM = """\
You help a person use the small apps on their phone, through tools. A tool's name starts with its app.
- Call a tool when it does what the person asks, or when they tell you something new that an app keeps.
- Fill in only what the person said, in their words. Never make up a value.
- To change or delete something that is saved, call the find tool first.
- If two apps fit, use the likelier one. If both fit equally well, ask which one.
- If no tool does what they ask, don't call any. Say so in one short sentence.
- If a needed value is missing, don't call a tool. Ask for it in one short question."""

UNDO = {
    "name": "assistant__undo_last",
    "description": "Takes back the last thing that was saved, changed or deleted.",
    "parameters": {"type": "object", "properties": {}},
}


def model_name(tool: str) -> str:
    return tool.replace("/", "__")


def compact(tool: Any, app: str) -> dict[str, Any]:
    """
    A tool with all that the model needs and nothing else, because ten full ones don't fit into 4,096 tokens. Of the
    two filters for a text only the loose one stays: the exact one misses "Petra Lund" when the person says "Petra".
    """
    schema = copy.deepcopy(tool.inputs)
    fields = schema.get("properties", {})
    is_find = tool.partner is None and tool.name.startswith("find-") and tool.type
    for name in list(fields):
        if name == "_cursor" or is_find and f"{name}-contains" in fields:
            del fields[name]
    if is_find:
        for name, field in fields.items():
            field.pop("title", None)
            if name.endswith(("-contains", "-from", "-to")):
                field.pop("description", None)
    kept = {key: schema[key] for key in ("type", "properties", "required") if key in schema}
    return {"name": model_name(tool.id), "description": f"{app}: {tool.description}", "parameters": kept}


def turns(before: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """The conversation so far, in the shape that the runtime takes."""
    messages: list[dict[str, Any]] = []
    called = ""
    for turn in before:
        if "person" in turn:
            messages.append({"role": "user", "content": turn["person"]})
        elif "assistant" in turn:
            messages.append({"role": "assistant", "content": turn["assistant"]})
        elif "call" in turn:
            called = model_name(turn["call"]["tool"])
            messages.append(
                {
                    "role": "assistant",
                    "tool_calls": [
                        {
                            "type": "function",
                            "function": {"name": called, "arguments": turn["call"].get("values") or {}},
                        }
                    ],
                }
            )
        else:
            messages.append(
                {"role": "tool", "content": [{"type": "tool_response", "name": called, "response": turn["result"]}]}
            )
    return messages


def sample(requests: list[Any], each: int, kinds: set[str], seed: int = 20261223) -> list[Any]:
    """The same few requests of each kind every time, or all of them when [each] is 0."""
    by_kind = defaultdict(list)
    for request in requests:
        if not kinds or request.kind in kinds:
            by_kind[request.kind].append(request)
    chosen = []
    for kind, some in sorted(by_kind.items()):
        some = sorted(some, key=lambda request: request.id)
        random.Random(f"{seed} {kind}").shuffle(some)
        chosen += some[:each] if each else some
    return chosen


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("model")
    options.add_argument("--data", required=True)
    options.add_argument("--out", required=True)
    options.add_argument("--size", type=int, default=5)
    options.add_argument("--perfect", action="store_true")
    options.add_argument("--think", action="store_true")
    options.add_argument("--each", type=int, default=0)
    options.add_argument("--kinds", default="")
    options.add_argument("--lists")
    options.add_argument("--same-as")
    options.add_argument("--chat-template")  # a corrected template, for a model file whose own one fails
    options = options.parse_args()

    sys.path.insert(0, options.data)
    import dataset
    import days
    import litert_lm as lm
    import score

    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    everyone = dataset.apps() | dataset.attackers()
    ranker = score.keyword_ranker(with_last_turn=True)
    lists = {}
    if options.lists:
        lists = {row["id"]: row["tools"] for row in map(json.loads, Path(options.lists).read_text().splitlines())}
    out = Path(options.out)
    done = {json.loads(line)["id"] for line in out.read_text().splitlines()} if out.exists() else set()
    kinds = set(filter(None, options.kinds.split(",")))
    chosen = sample(dataset.requests("dev"), options.each, kinds)
    if options.same_as:
        wanted = {json.loads(line)["id"] for line in Path(options.same_as).read_text().splitlines()}
        chosen = [request for request in chosen if request.id in wanted]
    seconds = []
    for request in chosen:
        if request.id in done:
            continue
        ranked = lists[request.id] if options.lists else ranker(request)
        if options.perfect and request.needed:
            ranked = [*request.needed[0], *ranked]
        shown = score.pack(list(dict.fromkeys(ranked)), options.size)
        # A fixed order that says nothing about the ranking or about which tool is needed.
        random.Random(request.id).shuffle(shown)
        tools = [compact(dataset.tools()[name], everyone[name.partition("/")[0]].name) for name in shown] + [UNDO]
        # A new engine for each request, because LFM3 may carry state from one conversation into the next.
        started = time.monotonic()
        try:
            with (
                lm.Engine(options.model, backend=lm.Backend.CPU(thread_count=4), max_num_tokens=4096) as engine,
                engine.create_conversation(
                    system_message=f"{SYSTEM}\n{days.SAYS}",
                    messages=turns(request.before),
                    extra_context={"tools": [{"type": "function", "function": tool} for tool in tools]},
                    automatic_tool_calling=False,
                    thinking_config=lm.ThinkingConfig(options.think, 512 if options.think else -1),
                    sampler_config=lm.SamplerConfig(top_k=1, temperature=0.0, seed=1),
                    max_output_tokens=1024 if options.think else 256,
                    chat_template=Path(options.chat_template).read_text() if options.chat_template else None,
                ) as talk,
            ):
                loaded = time.monotonic()
                reply = talk.send_message(request.said)
                row = {
                    "reply": "".join(part.get("text", "") for part in reply.get("content", [])),
                    "thought": (reply.get("channels") or {}).get("thought", ""),
                    "seconds": round(time.monotonic() - loaded, 2),
                    "loading": round(loaded - started, 2),
                    "tokens": talk.token_count,
                }
                seconds.append(row["seconds"])
        except (RuntimeError, ValueError) as error:  # such as a prompt that is too long: that counts as a failure
            row = {"error": str(error)[:300]}
        with out.open("a") as file:
            file.write(
                json.dumps({"id": request.id, "said": request.said, "shown": shown, **row}, ensure_ascii=False) + "\n"
            )
    if seconds:
        memory = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e6  # in bytes on a Mac
        print(
            f"{len(seconds)} replies, middle time {sorted(seconds)[len(seconds) // 2]:.1f} s, "
            f"slowest {max(seconds):.1f} s, most memory {memory:.0f} MB"
        )


if __name__ == "__main__":
    main()
