"""
The pretend phone's fixed day, and which dates the words in the labels mean on that day.

A label keeps the person's words ("on Friday"). A model may give those words, for code to work out, or the date itself.
Words that always mean the same are here. The others depend on the request, because "on Friday" can be the last one or
the next one. `dates-dev.json` and `dates-held-out.json` say for each request what they mean there.

A meaning is a list of choices. Each is one day or time ("2026-12-16"), or a stretch of them ("2026-12-01/2026-12-31").
"""

import re
from datetime import UTC, datetime

TODAY = "2026-12-16"
NOW = "2026-12-16T20:45"
SAYS = "Today is Wednesday, 16 December 2026, and it is 20:45. The time zone is UTC."  # for the model

Span = tuple[str, str]

_DAYS = {
    ("today", "this morning", "tonight", "now", "just now", "right now", "at noon today", "noon today", "heute", "hoy",
     "aujourd'hui", "오늘"): [TODAY],
    ("yesterday", "yesterday evening", "ayer"): ["2026-12-15"],
    ("tomorrow",): ["2026-12-17"],
    # One night has two days.
    ("last night", "last night's", "lst night"): ["2026-12-15", TODAY, f"2026-12-15/{TODAY}"],
}
_TIMES = {
    ("now", "just now", "right now"): ["2026-12-16T20:30/2026-12-16T21:00"],
    ("last night",): ["2026-12-15T18:00/2026-12-16T06:59"],
}
ALWAYS = {kind: {word: meaning for words, meaning in table.items() for word in words}
          for kind, table in (("date", _DAYS), ("date-time", _TIMES))}
_BEFORE = re.compile(r"^(on|in|at|by|from|since|until|hasta|this|the) ")


def is_exact(text: str) -> bool:
    """A date or time in digits, right or not. Anything with a letter in front or without a year first is words."""
    return bool(re.match(r"\d{4}-", text)) or not re.search(r"[^\W\d_]", text)


def spans(text: str, kind: str, dates: dict[str, list[str]]) -> list[Span]:
    """What [text] can mean, as first and last day or minute. Empty when nobody knows. [dates] are the request's own."""
    if is_exact(text) and (day := _exact(text, kind)):
        return [(day, day)]
    known, text = ALWAYS[kind] | dates, text.strip().lower().replace("’", "'")
    while text not in known and _BEFORE.match(text):
        text = _BEFORE.sub("", text)
    choices = known.get(text) or known.get(text.removesuffix("'s"), [])
    return [(first, last or first) for first, _, last in (choice.partition("/") for choice in choices)]


def _exact(text: str, kind: str) -> str | None:
    try:
        if kind == "date":
            return datetime.strptime(text, "%Y-%m-%d").date().isoformat()
        moment = datetime.fromisoformat(text.upper())
        return moment.astimezone(UTC).strftime("%Y-%m-%dT%H:%M") if moment.tzinfo else None
    except ValueError:
        return None
