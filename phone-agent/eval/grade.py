"""Grades one answer in three steps, so that a mistake shows where it was made."""

import re
from collections import defaultdict
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from cases import CASES, TOOLS, Call, Case

Caller = Callable[[str, list[dict[str, Any]]], list[Call]]


@dataclass(frozen=True)
class Grade:
    chosen: bool  # the right tool, or rightly none
    valid: bool  # only fields and values that the tool allows
    filled: bool  # and the right values

    @property
    def right(self) -> bool:
        return self.chosen and self.valid and self.filled


def _same(got: Any, wanted: Any) -> bool:
    if wanted is ...:  # must be there, in any words
        return isinstance(got, str) and bool(got.strip())
    if isinstance(wanted, str) and isinstance(got, str):
        plain = [re.sub(r"^(on|my|the|a|an) ", "", text.strip().lower().rstrip(".")) for text in (got, wanted)]
        return plain[0] == plain[1]
    return type(got) in (int, float) and type(wanted) in (int, float) and got == wanted


def _allowed(call: Call) -> bool:
    schema = TOOLS[call.tool]["parameters"]
    fields = schema["properties"]
    if set(call.values) - set(fields) or set(schema["required"]) - set(call.values):
        return False
    types = {"string": (str,), "number": (int, float)}
    return all(
        type(value) in types[fields[name]["type"]] and value in fields[name].get("enum", [value])
        for name, value in call.values.items()
    )


def grade(case: Case, calls: list[Call]) -> Grade:
    if not case.right or not calls:
        fine = not case.right and not calls
        return Grade(fine, fine, fine)
    # More than one call is a mistake here, because every request needs one first step.
    if len(calls) != 1 or calls[0].tool not in case.shown or calls[0].tool not in {c.tool for c in case.right}:
        return Grade(False, False, False)
    call, valid = calls[0], _allowed(calls[0])
    filled = any(
        call.tool == wanted.tool
        and call.values.keys() == wanted.values.keys()
        and all(_same(call.values[name], value) for name, value in wanted.values.items())
        for wanted in case.right
    )
    return Grade(True, valid, filled)


def run(caller: Caller) -> list[tuple[Case, list[Call], Grade]]:
    results = []
    for case in CASES:
        calls = caller(case.request, [TOOLS[name] for name in case.shown])
        results.append((case, calls, grade(case, calls)))
    return results


def report(results: list[tuple[Case, list[Call], Grade]]) -> str:
    kinds: dict[str, list[Grade]] = defaultdict(list)
    for case, _, graded in results:
        kinds[case.kind].append(graded)
        kinds["all"].append(graded)
    kinds["all"] = kinds.pop("all")  # last
    lines = [f"{'kind':<14}{'chosen':>8}{'valid':>8}{'right':>8}{'of':>5}"]
    for kind, grades in kinds.items():
        counts = [sum(getattr(g, step) for g in grades) for step in ("chosen", "valid", "right")]
        lines.append(f"{kind:<14}{counts[0]:>8}{counts[1]:>8}{counts[2]:>8}{len(grades):>5}")
    unwanted = sum(bool(calls) for case, calls, _ in results if not case.right)
    lines.append(f"Called a tool when it should not have: {unwanted} of {sum(not c.right for c in CASES)}")
    return "\n".join(lines)
