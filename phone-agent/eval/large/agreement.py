"""
How often did the first and the second labelling agree? The second one was made without seeing the first.

    python3 agreement.py

`second-labels.jsonl` keeps, for each request that was labelled twice: the first label as it was before any fix
(`first`), the second one (`second`, best answer first), what was done about it (`done`), and which tools the second
labeller was shown (`tools_shown`). Everybody could also search all tools. `said_then` is the text before it was
rewritten.
"""

import json
from collections import Counter
from typing import Any

import dataset
from dataset import SIDES
from outcome import same


def rows() -> list[dict[str, Any]]:
    path = dataset.HERE / "second-labels.jsonl"
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]


def _tools(answer: Any) -> Any:
    return answer if isinstance(answer, str) else sorted(call["tool"] for call in answer["calls"])


def _values_fit(wanted: dict[str, Any], got: dict[str, Any]) -> bool:
    """
    Both sides are labels here, so either may say that any words are fine or give several choices. Two labels also agree
    when one looks for a whole title and the other for a part of it. For an answer, outcome.py is stricter about that.
    """
    must, may = (_plain_names(wanted.get(part, {})) for part in ("values", "may"))
    known = must | may
    plain: dict[str, Any] = {}
    for name, value in _plain_names(got.get("values", {})).items():
        if isinstance(value, dict):
            options = value.get("oneOf") or [known.get(name)]
            value = next((v for v in options if v is not None and same(v, known.get(name, v))), options[0])
            if isinstance(value, dict):
                value = (value.get("oneOf") or ["any"])[0]
        plain[name] = value
    return (
        wanted["tool"] == got["tool"]
        and must.keys() <= plain.keys() <= known.keys()
        and all(same(value, known[name]) for name, value in plain.items())
    )


def _plain_names(values: dict[str, Any]) -> dict[str, Any]:
    return {name.removesuffix("-contains"): value for name, value in values.items()}


def agreed(first: list[Any], second: list[Any]) -> str:
    """`full`: the best second answer is one of the first ones. `tools`: only its tools are. `no`: neither."""
    best = second[0]
    fitting = [answer for answer in first if _tools(answer) == _tools(best)]
    if not fitting:
        return "no"
    if isinstance(best, str):
        return "full"
    for answer in fitting:
        if all(any(_values_fit(wanted, got) for got in best["calls"]) for wanted in answer["calls"]):
            return "full"
    return "tools"


def main() -> None:
    count: dict[str, Counter[str]] = {}
    ways = sorted({row["tools_shown"] for row in rows()})
    for row in rows():
        side = SIDES[row["kind"]]
        for name in (row["kind"], f"all {side}", "all", row["tools_shown"]):
            count.setdefault(name, Counter())[agreed(row["first"], row["second"])] += 1
    print(f"{'kind':<42}{'of':>5}{'decision':>10}{'and values':>12}")
    for name in [*SIDES, "all positive", "all negative", "all adversarial", "all", *ways]:
        if name in count:
            c = count[name]
            print(f"{name:<42}{c.total():>5}{1 - c['no'] / c.total():>10.1%}{c['full'] / c.total():>12.1%}")
    print(
        "\nWhat was done: " + ", ".join(f"{n} {what}" for what, n in Counter(r["done"] for r in rows()).most_common())
    )


if __name__ == "__main__":
    main()
