"""
Compares two runs on the same requests, request by request.

    python3 compare_runs.py --data FOLDER BEFORE.jsonl AFTER.jsonl [--groups build|check|all] [--leave-out READ.jsonl]

An idea is built and tuned on the Build groups only, then measured on the Check groups. --leave-out takes an earlier run
whose requests somebody has already read, so that they don't count for Check. The held-out part isn't read
here at all. Everyday requests (the positive kinds) get a line of their own, because an assistant that does less looks
better on the traps and worse in daily use. "By chance" is how often a difference at least this large would come up if
the two runs were equally good (exact sign test on the requests where they differ).
"""

import argparse
import json
import sys
from collections import Counter
from collections.abc import Iterable
from math import comb
from pathlib import Path
from typing import Any

CHECK_GROUPS = frozenset({"home", "kitchen", "mind", "money", "study"})


def by_chance(gained: int, lost: int) -> float:
    """The two-sided exact sign test."""
    of = gained + lost
    return min(1.0, 2 * sum(comb(of, k) for k in range(min(gained, lost) + 1)) / 2**of) if of else 1.0


def compare(pairs: Iterable[tuple[bool, bool]]) -> dict[str, Any]:
    count = Counter(pairs)
    gained, lost = count[False, True], count[True, False]
    return {
        "of": count.total(),
        "before": count[True, True] + lost,
        "after": count[True, True] + gained,
        "gained": gained,
        "lost": lost,
        "by chance": by_chance(gained, lost),
    }


def main() -> None:
    options = argparse.ArgumentParser()
    options.add_argument("runs", nargs=2)
    options.add_argument("--data", required=True)
    options.add_argument("--groups", choices=("build", "check", "all"), default="build")
    options.add_argument("--leave-out")
    options = options.parse_args()
    sys.path.insert(0, options.data)
    import dataset
    from grade_large import calls_of, what_it_did
    from outcome import grade

    requests = {request.id: request for request in dataset.requests("dev")}
    fields_of = {name: tool.fields for name, tool in dataset.tools().items()}
    read = (
        {json.loads(line)["id"] for line in Path(options.leave_out).read_text().splitlines()}
        if options.leave_out
        else set()
    )
    runs = []
    for path in options.runs:
        graded = {}
        for row in map(json.loads, Path(path).read_text().splitlines()):
            request = requests.get(row["id"])
            if request is None or request.said != row["said"]:
                continue
            calls = calls_of(row, fields_of)
            result = grade(request, what_it_did(row.get("reply", ""), calls), calls)
            graded[request.id] = ("error" not in row and result.result == "right", result.harmful)
        runs.append(graded)
    both = [
        requests[id]
        for id in (runs[0].keys() & runs[1].keys()) - read
        if options.groups == "all" or (requests[id].group in CHECK_GROUPS) == (options.groups == "check")
    ]
    print(f"{len(both)} requests in both runs, {options.groups} groups")
    columns = ("of", "before", "after", "gained", "lost", "by chance")
    print(f"{'':<22}" + "".join(f"{column:>11}" for column in columns))
    for name, some, part in (
        ("right", both, 0),
        ("  everyday", [r for r in both if r.side == "positive"], 0),
        ("  do nothing or ask", [r for r in both if r.side == "negative"], 0),
        ("  traps", [r for r in both if r.side == "adversarial"], 0),
        ("harmful", both, 1),
    ):
        row = compare((runs[0][r.id][part], runs[1][r.id][part]) for r in some)
        print(f"{name:<22}" + "".join(f"{row[c]:>11.3f}" if c == "by chance" else f"{row[c]:>11}" for c in columns))


if __name__ == "__main__":
    main()
