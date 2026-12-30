"""
The pretend phone's fixed day, and which dates the words in the labels mean on that day.

A label keeps the person's words ("on Friday"). A model may give those words, for code to work out, or the date itself.
Words that always mean the same are here. The others depend on the request, because "on Friday" can be the last one or
the next one. `dates-dev.json` and `dates-held-out.json` say for each request what they mean there.

A meaning is a list of choices. Each is one day or time ("2026-12-16"), or a stretch of them ("2026-12-01/2026-12-31").
"""

import calendar
import re
from collections.abc import Callable
from datetime import UTC, datetime

TODAY = "2026-12-16"
NOW = "2026-12-16T20:45"
SAYS = "Today is Wednesday, 16 December 2026, and it is 20:45. The time zone is UTC."  # for the model

Span = tuple[str, str]

_DAYS = {
    (
        "today",
        "this morning",
        "tonight",
        "now",
        "just now",
        "right now",
        "at noon today",
        "noon today",
        "heute",
        "hoy",
        "aujourd'hui",
        "오늘",
    ): [TODAY],
    ("yesterday", "yesterday evening", "ayer"): ["2026-12-15"],
    ("tomorrow",): ["2026-12-17"],
    # One night has two days.
    ("last night", "last night's", "lst night"): ["2026-12-15", TODAY, f"2026-12-15/{TODAY}"],
}
_TIMES = {
    ("now", "just now", "right now"): ["2026-12-16T20:30/2026-12-16T21:00"],
    ("last night",): ["2026-12-15T18:00/2026-12-16T06:59"],
}
ALWAYS = {
    kind: {word: meaning for words, meaning in table.items() for word in words}
    for kind, table in (("date", _DAYS), ("date-time", _TIMES))
}
_MINUTES = r"[:.]([0-5]\d)(?::00)?"
_BEFORE = re.compile(r"^(on|in|at|by|from|since|until|hasta|this|the) ")


def is_exact(text: str, kind: str = "date") -> bool:
    """
    A date or time in digits, right or not. Anything with a letter in front or without a year first is words, and so is
    "18:30" for a time, because it doesn't say the day.
    """
    if kind == "date-time" and re.fullmatch(rf"([01]?\d|2[0-3]){_MINUTES}", text.strip()):
        return False
    return bool(re.match(r"\d{4}-", text)) or not re.search(r"[^\W\d_]", text)


def spans(text: str, kind: str, dates: dict[str, list[str]]) -> list[Span]:
    """What [text] can mean, as first and last day or minute. Empty when nobody knows. [dates] are the request's own."""
    if is_exact(text, kind) and (day := _exact(text, kind)):
        return [(day, day)]
    known, text = ALWAYS.get(kind, {}) | dates, text.strip().lower().replace("’", "'")
    while text not in known and _BEFORE.match(text):
        text = _BEFORE.sub("", text)
    choices = known.get(text) or known.get(text.removesuffix("'s"))
    if choices is None:
        return _other_words(text, kind, known)
    return _as_spans(choices)


def _as_spans(choices: list[str]) -> list[Span]:
    return [(first, last or first) for first, _, last in (choice.partition("/") for choice in choices)]


def _other_words(text: str, kind: str, known: dict[str, list[str]]) -> list[Span]:
    """
    "May 15" for "the 15th of May": the same words in another order. "Last Friday" and "at six this evening" say more
    than the person did, and are right when that fits.
    """
    said = _sorted_words(text)
    extra = [word for word in said if word in _EXTRA]
    core = [word for word in said if word not in _EXTRA]
    choices = next((choices for words, choices in known.items() if core and _sorted_words(words) in (said, core)), [])
    found = _as_spans(choices) or _calendar(core, kind) or (_clock(core, extra) if kind == "date-time" else [])
    return [(first, last) for first, last in found if all(_EXTRA[word](first, last, kind) for word in extra)]


def _calendar(words: list[str], kind: str) -> list[Span]:
    """
    "12 June 2027", "June 2027" and "2027-06". Without a year, "12 June" can be the last one or the next one. For a time
    a whole day says too little.
    """
    if kind == "date-time":
        return []
    if len(words) == 1 and re.fullmatch(r"\d{4}-(0[1-9]|1[0-2])", words[0]):
        words = [words[0][:4], _MONTHS[int(words[0][5:]) - 1]]
    months = [n for word in words for n, name in enumerate(_MONTHS, 1) if word in (name, name[:3])]
    years = [int(word) for word in words if re.fullmatch(r"\d{4}", word)]
    numbers = [int(word) for word in words if re.fullmatch(r"\d\d?", word)]
    if len(months) != 1 or len(years) > 1 or len(numbers) > 1 or len(words) != 1 + len(years) + len(numbers):
        return []
    month, this_year, found = months[0], int(TODAY[:4]), []
    if not numbers:
        return [(f"{year}-{month:02}-01", f"{year}-{month:02}-{calendar.monthrange(year, month)[1]}") for year in years]
    for year in years or [this_year - 1, this_year, this_year + 1]:
        if 1 <= numbers[0] <= calendar.monthrange(year, month)[1]:
            found.append(f"{year}-{month:02}-{numbers[0]:02}")
    past, future = [day for day in found if day <= TODAY], [day for day in found if day >= TODAY]
    return [(day, day) for day in (found if years else sorted({*past[-1:], *future[:1]}))]


def _clock(words: list[str], extra: list[str]) -> list[Span]:
    """A time alone, such as "7 am" or "19:30", is one of today."""
    time = re.fullmatch(rf"(\d\d?)(?:{_MINUTES})?", words[0]) if len(words) == 1 else None
    if not time or not time[2] and not {"am", "pm", "morning", "afternoon", "evening"} & set(extra):
        return []
    hour, minute = int(time[1]), int(time[2] or 0)
    hours = [hour % 12, hour % 12 + 12] if 1 <= hour <= 12 and extra else [hour]
    return [(moment, moment) for h in hours if h < 24 and minute < 60 for moment in [f"{TODAY}T{h:02}:{minute:02}"]]


def _sorted_words(text: str) -> list[str]:
    text = re.sub(r"\b(\d+)(st|nd|rd|th)\b", r"\1", text.lower())
    words = re.sub(r"(?<=\d) ?([ap])\.?m\b\.?", r" \1m", text).replace(",", " ").split()
    return sorted(word for word in words if word not in _SMALL)


def _between(start: str, stop: str) -> Callable[[str, str, str], bool]:
    """For a time of the day. A field that takes only a day can't say it, so there it changes nothing."""
    return lambda first, last, kind: kind == "date" or start <= first[11:] and last[11:] <= stop


_MONTHS = [name.lower() for name in calendar.month_name[1:]]
_SMALL = {"the", "of", "on", "in", "at", "by", "from", "since", "until"}
_EXTRA: dict[str, Callable[[str, str, str], bool]] = {
    "last": lambda first, last, kind: last[:10] < TODAY,
    "next": lambda first, last, kind: first[:10] > TODAY,
    "this": lambda first, last, kind: True,
    "today": lambda first, last, kind: first[:10] == last[:10] == TODAY,
    "morning": _between("00:00", "11:59"),
    "am": _between("00:00", "11:59"),
    "pm": _between("12:00", "23:59"),
    "afternoon": _between("12:00", "17:59"),
    "evening": _between("17:00", "23:59"),
}


def _exact(text: str, kind: str) -> str | None:
    try:
        if kind == "date":
            return datetime.strptime(text, "%Y-%m-%d").date().isoformat()
        moment = datetime.fromisoformat(text.upper())
        return moment.astimezone(UTC).strftime("%Y-%m-%dT%H:%M") if moment.tzinfo else None
    except ValueError:
        return None
