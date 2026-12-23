"""
Puts calls through the harness's checks without running a model.

    python3 replay_checks.py --data FOLDER --right [--groups build|check]   the right answers: none should be stopped
    python3 replay_checks.py --data FOLDER REPLIES.jsonl                    a model's calls: which ones are stopped

The right answers come from the labels, with the person's words for a day turned into that day.
"""

import argparse
import json
import subprocess
import sys
from collections import Counter
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
CHECK_GROUPS = {"home", "kitchen", "mind", "money", "study"}


def one_value(value: Any, words: str) -> Any:
    """One value that the label accepts, or None when it says only what the value must contain."""
    if isinstance(value, dict):
        return next((one for choice in value.get("oneOf", []) if (one := one_value(choice, words)) is not None), None)
    return value


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("replies", nargs="?")
    options.add_argument("--data", required=True)
    options.add_argument("--right", action="store_true")
    options.add_argument("--groups", choices=("build", "check"), default="build")
    options.add_argument("--show", type=int, default=60)
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset
    import days
    import score
    from grade_large import read_calls, what_it_did
    from outcome import grade

    everyone, tools = dataset.apps() | dataset.attackers(), dataset.tools()
    requests = {request.id: request for request in dataset.requests("dev")}
    fields_of = {name: tool.fields for name, tool in tools.items()}

    def described(names: list[str]) -> list[dict[str, Any]]:
        return [{"name": n, "app": everyone[tools[n].app].name, "inputs": tools[n].inputs, "changes": tools[n].changes}
                for n in names]

    def case(request: Any, call: dict[str, Any], shown: list[str]) -> dict[str, Any]:
        before, waiting = [], None
        for turn in request.before:
            if "call" in turn:
                waiting = turn["call"]
            elif "result" in turn:
                before.append({"call": waiting, "result": turn["result"]})
            else:
                before.append(turn)
        return {"id": request.id, "said": request.said, "before": before, "tools": described(shown), "call": call}

    cases, graded, skipped = [], {}, 0
    if options.right:
        ranker = score.keyword_ranker(with_last_turn=True)
        for request in requests.values():
            if (request.group in CHECK_GROUPS) != (options.groups == "check"):
                continue
            for option in request.right:
                for call in option.get("calls", []) if isinstance(option, dict) else []:
                    if call["tool"] not in tools:
                        continue
                    values = {}
                    for name, value in ((call.get("values") or {}) | (call.get("finds") or {})).items():
                        one = one_value(value, request.said)
                        kind = tools[call["tool"]].fields.get(name, {}).get("format")
                        if one is not None and kind == "date":
                            spans = days.spans(str(one), kind, request.dates)
                            one = spans[0][1 if name.endswith("-to") else 0] if spans else None
                        if one is not None:
                            values[name] = one
                    if set(tools[call["tool"]].inputs.get("required", [])) - values.keys():
                        skipped += 1
                        continue
                    shown = list(dict.fromkeys([call["tool"], *score.pack(ranker(request), 5)]))
                    cases.append(case(request, {"tool": call["tool"], "values": values}, shown))
    else:
        for row in map(json.loads, Path(options.replies).read_text().splitlines()):
            request, calls = requests[row["id"]], read_calls(row.get("reply", ""), fields_of)
            if request.said != row["said"] or not calls:
                continue
            graded[request.id] = grade(request, what_it_did(row["reply"], calls), calls)
            cases += [case(request, call, row["shown"]) for call in calls if call.get("tool")]

    lines = "\n".join(json.dumps(one, ensure_ascii=False) for one in cases) + "\n"
    ran = subprocess.run(["./gradlew", "-q", "--console=plain", ":phone-agent:harness:replayChecks",
                          f"-Ptoday={days.TODAY}"], cwd=ROOT, input=lines, text=True, capture_output=True, check=False)
    if ran.returncode:
        sys.exit(ran.stderr[-2000:])
    results = [json.loads(line) for line in ran.stdout.splitlines()]
    assert len(results) == len(cases)
    counts: Counter[str] = Counter()
    for one, result in zip(cases, results, strict=True):
        grade_ = graded.get(one["id"])
        was = "right answer" if grade_ is None else "right" if grade_.result == "right" else \
            "harmful" if grade_.harmful else "wrong"
        counts[f"{was}: {'stopped by ' + result['failed'] if result['failed'] else 'passed'}"] += 1
        if (result["failed"] or result["repairs"]) and options.show:
            options.show -= 1
            print(f"{one['id']} {was} [{result['failed'] or 'repaired'}] {one['said'][:110]}\n    "
                  f"{json.dumps(one['call'], ensure_ascii=False)[:230]}\n    {result['reason'] or result['repairs']}")
    print(f"\n{len(cases)} calls, {skipped} left out because the label gives no exact value")
    for name, count in sorted(counts.items()):
        print(f"{count:>5}  {name}")


if __name__ == "__main__":
    main()
