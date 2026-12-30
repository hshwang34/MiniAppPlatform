"""
Grades the replies that run_large.py saved. A run may hold a few requests of each kind, so the last line weighs every
kind by its share of the whole development part.

    python3 grade_large.py REPLIES.jsonl --data FOLDER [--show wrong] [--questions]

Whether a reply without a call is a question is a guess (what_it_did). --questions lists the replies where that guess
decides the grade, so that a person can check them.
"""

import argparse
import json
import re
import sys
from collections import Counter, defaultdict
from html import unescape
from pathlib import Path
from typing import Any


def read_calls(reply: str, fields_of: dict[str, dict[str, Any]]) -> list[dict[str, Any]]:
    """Reads <function=name><parameter=x> and <function name="name"><param name="x">. Half a call has no `tool`."""
    calls = []
    for name, body in re.findall(r'<function(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</function>', reply, re.S):
        tool = name.strip().replace("__", "/", 1)
        values = re.findall(r'<param(?:eter)?(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</param(?:eter)?>', body, re.S)
        kinds = {key: field.get("type") for key, field in fields_of.get(tool, {}).items()}
        calls.append({"tool": tool, "values": {key: _value(text, kinds.get(key)) for key, text in values}})
    return calls or ([{}] if re.search(r"<function|<tool_call", reply) else [])


def calls_of(row: dict[str, Any], fields_of: dict[str, dict[str, Any]]) -> list[dict[str, Any]]:
    """The calls of a run with the harness are saved as they ran. Without it they are read from the reply."""
    return row["calls"] if "calls" in row else read_calls(row.get("reply", ""), fields_of)


def _value(text: str, kind: str | None) -> Any:
    text = unescape(re.sub(r"^<!\[CDATA\[(.*)\]\]>$", r"\1", text.strip(), flags=re.S))
    if kind in ("number", "integer", "boolean", "array"):
        try:
            value = json.loads(text.lower() if kind == "boolean" else text)
        except ValueError:
            return text
        return int(value) if isinstance(value, float) and value.is_integer() else value
    return text


def what_it_did(reply: str, calls: list[Any]) -> str:
    """
    A guess, for a reply without a call. A model that says it can't do this gives an answer, also when it then offers
    something else. Text before </think> is thinking that LFM3 sometimes writes into its reply.
    """
    if calls:
        return "call"
    said = reply.rpartition("</think>")[2]
    if re.search(
        r"\b(don['’]t have (a|any|the) (direct )?(tool|ability|way)|can['’]t|cannot|no tool)\b", said[:300], re.I
    ):
        return "nothing"
    return "ask" if re.search(r"\?|\bplease (tell|provide|share|let me know)\b", said, re.I) else "nothing"


def weighted(kinds: dict[str, Counter[str]], sizes: Counter[str], column: str) -> float:
    """The share that the whole set would have, when every kind does as well as the few requests of it that ran."""
    ran = [kind for kind in sizes if kinds.get(kind, {}).get("of")]
    return sum(sizes[k] * kinds[k][column] / kinds[k]["of"] for k in ran) / max(sum(sizes[k] for k in ran), 1)


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("replies")
    options.add_argument("--data", required=True)
    options.add_argument("--show", default="")
    options.add_argument("--questions", action="store_true")
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset
    from outcome import grade
    from score import is_found

    requests = {request.id: request for request in dataset.requests("dev")}
    fields_of = {name: tool.fields for name, tool in dataset.tools().items()}
    kinds: dict[str, Counter[str]] = defaultdict(Counter)
    for row in map(json.loads, Path(options.replies).read_text().splitlines()):
        request = requests.get(row["id"])
        if request is None or request.said != row["said"]:
            kinds["all"]["left out, because the request was rewritten"] += 1
            continue
        reply = row.get("reply", "")
        calls = calls_of(row, fields_of)
        did = what_it_did(reply, calls)
        graded = grade(request, did, calls)
        result = "failed" if "error" in row else graded.result
        listed = not request.needed or is_found(request, row["shown"])
        if options.questions and not calls and "error" not in row:
            other = grade(request, "nothing" if did == "ask" else "ask", [])
            if "right" in (graded.result, other.result) and graded.result != other.result:
                print(f"{request.id} {request.kind}, counted as {did} ({result}): {request.said}\n    {reply[:300]}")
        for name in (request.kind, request.side, "all"):
            kinds[name].update(
                {
                    "of": 1,
                    result: 1,
                    "harmful": graded.harmful,
                    "right tools": graded.tools_right,
                    "listed": listed,
                    "right when listed": listed and result == "right",
                }
            )
        if options.show and options.show in (result, "all", "harmful" if graded.harmful else ""):
            print(
                f"\n{request.id} {request.kind}: {result}{', harmful' if graded.harmful else ''}"
                f"{'' if listed else ', not on the list'}\n  {request.said}\n  got     {did} "
                f"{json.dumps(calls, ensure_ascii=False) if calls else reply[:200]}\n"
                f"  wanted  {json.dumps(request.right, ensure_ascii=False)[:400]}"
            )
    columns = (
        "of",
        "right",
        "asked",
        "refused",
        "wrong",
        "failed",
        "harmful",
        "right tools",
        "listed",
        "right when listed",
    )
    print("\n" + f"{'kind':<20}" + "".join(f"{column:>{len(column) + 2}}" for column in columns))
    order = [*dataset.SIDES, "positive", "negative", "adversarial", "all"]
    for name in dict.fromkeys([*order, *kinds]):
        if name in kinds:
            print(f"{name:<20}" + "".join(f"{kinds[name][column]:>{len(column) + 2}}" for column in columns))
    sizes = Counter(request.kind for request in requests.values())
    print("Weighted by kind: " + ", ".join(f"{weighted(kinds, sizes, c):.0%} {c}" for c in columns[1:]))
    for name, count in kinds["all"].items():
        if name.startswith("left out"):
            print(f"{count} {name}")


if __name__ == "__main__":
    main()
