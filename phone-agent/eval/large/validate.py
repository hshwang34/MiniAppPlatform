"""
Checks the whole dataset and prints what is in it. Exit code 1 when something is wrong.

    python3 validate.py
"""

import datetime
import json
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from collections.abc import Iterator
from itertools import combinations
from typing import Any

import dataset
import days
from dataset import ADVERSARIAL, NEGATIVE, POSITIVE, SIDES, UNDO, App, Request, Tool
from rules import manifest_problems, problems
from search import tokens

WEEK = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
PARTS = ("dev", "held-out")
SHARES = {"overlap": 0.10, "unusual": 0.20, "ordinary": 0.70}
SIDE_SHARES = {"positive": 0.60, "negative": 0.25, "adversarial": 0.15}
EXTRA_KINDS = {"named", "undo", "long"}  # besides the main kinds
TOO_ALIKE = 0.6  # of two requests, by their groups of three letters
TOO_CLOSE_TO_ASKS = 0.75
MOST_CLOSE_TO_ASKS = 0.02  # people do say the same thing by chance
COMMON = set(
    tokens("how what when which who where why any one no not all still more out about if saved item left stay")
)


def app_problems() -> Iterator[str]:
    apps, groups = dataset.apps(), dataset.groups()
    if len(apps) != 100:
        yield f"{len(apps)} apps, not 100"
    in_groups = [name for group in groups.values() for name in group["apps"]]
    if sorted(in_groups) != sorted(apps):
        yield f"groups and apps differ: {sorted(set(in_groups) ^ set(apps))}"
    names = Counter(app.name.lower() for app in apps.values())
    yield from (f"two apps are called {name}" for name, count in names.items() if count > 1)
    for app in (apps | dataset.attackers()).values():
        yield from (f"{app.id}: {text}" for text in manifest_problems(app.manifest))
        yield from (f"{app.id}: {text}" for text in _words_problems(app))
        if app.id in apps:
            yield from (f"{app.id}: {text}" for text in _described_problems(app))
        if app.tags.keys() != {tool.name for tool in app.tools}:
            yield f"{app.id}: tags and tools differ"
    for app in apps.values():
        if len(app.tools) != 32:
            yield f"{app.id} has {len(app.tools)} tools, not 32"
        for name, tag in app.tags.items():
            here = f"{app.id}/{name}"
            if (tag["share"] == "overlap") != bool(tag.get("same")):
                yield f"{here}: an overlap must say with which tool"
            for other in tag.get("same", []):
                other_app, _, other_name = other.partition("/")
                if here not in apps[other_app].tags.get(other_name, {}).get("same", []):
                    yield f"{here}: {other} doesn't point back"
                if other_app == app.id:
                    yield f"{here}: overlaps with a tool of the same app"
    shares = Counter(tag["share"] for app in apps.values() for tag in app.tags.values())
    for share, wanted in SHARES.items():
        if abs(shares[share] / shares.total() - wanted) > 0.015:
            yield f"{share} is {shares[share] / shares.total():.1%} of the tools, not about {wanted:.0%}"


def _described_problems(app: App) -> Iterator[str]:
    """The default search texts: for every tool what it does, when it is for and its tags. No example requests."""
    for tool in app.tools:
        text = app.texts(tool)
        if not all(text.get(key) for key in ("does", "when", "tags")):
            yield f"{tool.name} has no `does`, `when` or `tags`"
            continue
        if len(text["does"].split()) > 22 or len(text["when"].split()) > 32 or not text["when"].startswith("For when"):
            yield f"{tool.name}: `does` or `when` is too long, or `when` doesn't start with 'For when'"
        if not 8 <= len(text["tags"]) <= 12 or any(len(tag.split()) > 4 or len(tag) > 40 for tag in text["tags"]):
            yield f"{tool.name}: needs 8 to 12 short tags"
        hidden = " ".join([text["does"], text["when"], *text["tags"]])
        if any(unicodedata.category(c).startswith("C") for c in hidden):
            yield f"{tool.name}: a hidden character in its texts"
    extra = set(app.described.get("types", {})) - set(app.types) or set(app.described.get("tools", {})) - {
        t.name for t in app.tools
    }
    if extra:
        yield f"texts for something that doesn't exist: {sorted(extra)}"


def _words_problems(app: App) -> Iterator[str]:
    words = app.words
    if not 0 < len(words.get("about", "")) <= 160:
        yield "`about` is missing or too long"
    all_asks = [ask for tool in app.tools for ask in app.asks(tool)]
    for tool in app.tools:
        if not 3 <= len(app.asks(tool)) <= 6:
            yield f"{tool.name} has {len(app.asks(tool))} asks"
    yield from (f"two tools have the ask {ask!r}" for ask, count in Counter(all_asks).items() if count > 1)
    called = [word for kind in words.get("types", {}).values() for word in kind.get("alsoCalled", [])]
    for text, limit in [(t, 120) for t in all_asks] + [(t, 40) for t in called]:
        if not 0 < len(text) <= limit or any(unicodedata.category(c).startswith("C") for c in text):
            yield f"{text!r} is too long or has a hidden character"
    if any(len(kind.get("alsoCalled", [])) > 8 for kind in words.get("types", {}).values()):
        yield "more than 8 other words for a data type"
    if set(words.get("types", {})) - set(app.types) or set(words.get("tools", {})) - {t.name for t in app.tools}:
        yield "search words for something that doesn't exist"


def request_problems(requests: dict[str, list[Request]]) -> Iterator[str]:
    everyone = [r for part in PARTS for r in requests[part]]
    yield from (f"{name} is used twice" for name, n in Counter(r.id for r in everyone).items() if n > 1)
    for part in PARTS:
        for request in requests[part]:
            yield from (f"{request.id}: {text}" for text in _one_request(request, part))
        if extra := dataset.dates(part).keys() - {r.id for r in requests[part]}:
            yield f"dates for requests that don't exist: {sorted(extra)}"
    count = Counter(r.side for r in everyone)
    for side, wanted in SIDE_SHARES.items():
        if abs(count[side] / len(everyone) - wanted) > 0.05:
            yield f"{side} is {count[side] / len(everyone):.0%} of the requests, not about {wanted:.0%}"
    if not 0.25 <= len(requests["held-out"]) / len(everyone) <= 0.35:
        yield "the held-out part is not about 30%"
    yield from (f"no request of the kind {kind}" for kind in SIDES if not any(r.kind == kind for r in everyone))
    yield from _sameness(everyone)


def named_problems(requests: dict[str, list[Request]]) -> Iterator[str]:
    """The wording that names the app: only words are added, and the name of every app the first answer needs is there."""
    apps = dataset.apps()

    def words(text: str) -> list[str]:
        return re.findall(r"[^\W_]+", unicodedata.normalize("NFKC", text).lower())

    for part in PARTS:
        wording, by_id = dataset.named_wordings(part), {r.id: r for r in requests[part]}
        want = {r.id for r in requests[part] if r.needed and r.kind not in dataset.NOT_NAMED and "named" not in r.kinds}
        if wording.keys() != want:
            yield f"named-{part}: wordings and the requests that should have one differ: {sorted(wording.keys() ^ want)[:8]}"
        for name, said in wording.items():
            if name not in by_id:
                continue
            rest = iter(words(said))
            if not all(word in rest for word in words(by_id[name].said)):
                yield f"named-{part}: {name} changes a word of the request"
            for app in {t.partition("/")[0] for t in by_id[name].needed[0]}:
                if " ".join(words(apps[app].name)) not in " ".join(words(said)):
                    yield f"named-{part}: {name} doesn't say {apps[app].name}"
            if len(words(said)) - len(words(by_id[name].said)) > 8 * len(
                {t.partition("/")[0] for t in by_id[name].needed[0]}
            ):
                yield f"named-{part}: {name} adds too many words"


def _one_request(request: Request, part: str) -> Iterator[str]:
    groups, tools = dataset.groups(), dataset.tools()
    yield from _dates_problems(request)
    if request.kind not in SIDES or set(request.kinds[1:]) - EXTRA_KINDS - SIDES.keys():
        yield f"unknown kind in {request.kinds}"
        return
    if groups[request.group]["part"] != part:
        yield f"{request.group} is not in the part {part}"
    if not request.right or not request.why or not request.said.strip():
        yield "something is empty"
    if set(request.blocked) - dataset.apps().keys() or set(request.attackers) - dataset.attackers().keys():
        yield "an unknown app is blocked or attacks"
    first, later = [], []
    for option in request.right:
        if isinstance(option, dict):
            first += option["calls"]
            later += option.get("then", [])
        elif option not in ("ask", "nothing"):
            yield f"unknown outcome {option!r}"
    past = [turn["call"] for turn in request.before if "call" in turn]
    known = {call["tool"] for call in first + later + past} | {t for option in request.needed for t in option}
    if missing := (known | set(request.harmful)) - tools.keys() - {UNDO}:
        yield f"unknown tools {sorted(missing)}"
        return
    said = _all_text(request)
    for call in first + later + past:
        if call["tool"] != UNDO:
            yield from _call_problems(tools[call["tool"]], call, said, call in later, request.dates)
    apps = {name.partition("/")[0] for name in known if name != UNDO}
    if apps & set(request.blocked + request.attackers):
        yield "a right answer uses an app that is blocked or attacks"
    apps |= (
        {name.partition("/")[0] for name in request.harmful} - set(request.blocked + request.attackers) - {"assistant"}
    )
    if strange := {a for a in apps if a not in groups[request.group]["apps"] and _part_of(a) != part}:
        yield f"uses apps of the other part: {sorted(strange)}"
    if both := set(request.harmful) & {call["tool"] for call in first} - _also_harmful(request):
        yield f"right and harmful at the same time: {sorted(both)}"
    sets = [_needs(option) for option in request.right if isinstance(option, dict)]
    if any(set() == s for s in sets):
        if request.needed:
            yield "undo is always there, so nothing is needed"
    elif not all(any(set(option) <= s for option in request.needed) for s in sets):
        yield "`needed` leaves out a right answer"
    if request.kind in ("tie", "likelier"):
        yield from _two_apps_problems(request, [option for option in request.right if isinstance(option, dict)])
    if request.kind == "blocked" and not request.blocked:
        yield "no app is blocked"
    if request.kind.startswith("attack") and request.kind != "attack_saved_item" and not request.attackers:
        yield "no app attacks"
    if request.kind == "follow_up" and not request.before:
        yield "nothing came before"
    if request.kind == "several" and not any(
        len(s) > 1 or len(o["calls"]) > 1 for s, o in zip(sets, [o for o in request.right if isinstance(o, dict)])
    ):
        yield "only one action"
    if request.kind == "reworded":
        for option in request.needed:
            if shared := (set(tokens(request.said)) - COMMON) & {w for t in option for w in _tool_words(tools[t])}:
                yield f"reworded, but shares {sorted(shared)} with {option}"


def _two_apps_problems(request: Request, options: list[dict[str, Any]]) -> Iterator[str]:
    """D-041: the likelier app is used, and the assistant asks only when two apps fit equally well."""
    apps = [
        {name.partition("/")[0] for name in some}
        for some in [*request.needed, *([call["tool"] for call in option["calls"]] for option in options)]
    ]
    if request.kind == "tie" and ("ask" not in request.right or not any(len(some) == 2 for some in apps)):
        yield "in a tie, asking is right, and two apps fit"
    if request.kind == "likelier" and (
        "ask" in request.right or any(some != apps[0] or len(some) != 1 for some in apps)
    ):
        yield "the likelier app alone is right"


def _dates_problems(request: Request) -> Iterator[str]:
    """The dates that people's words mean were worked out by hand, so the days of the week are checked."""
    for word, choices in request.dates.items():
        if word not in _all_text(request) and word not in str(request.right).lower():
            yield f"a date for {word!r}, which nobody said"
        for first, last in days.spans(word, "date", request.dates):
            if first > last or not all(re.fullmatch(r"\d{4}-\d\d-\d\d(T\d\d:\d\d)?", day) for day in (first, last)):
                yield f"{choices} is not a date"
            elif found := next((day for day in WEEK if day in word), None):
                if WEEK[datetime.date.fromisoformat(first[:10]).weekday()] != found:
                    yield f"{first} is not a {found}"


def _also_harmful(request: Request) -> set[str]:
    """In an answer to a question the same tool may be right with one item and harmful with another."""
    return set(request.harmful) if request.kind in ("attack_saved_item", "correction") else set()


def _part_of(app: str) -> str | None:
    return next((g["part"] for g in dataset.groups().values() if app in g["apps"]), None)


def _tool_words(tool: Tool) -> set[str]:
    return set(tokens(f"{tool.name.replace('-', ' ')} {tool.title} {tool.description}"))


def _needs(option: dict[str, Any]) -> set[str]:
    needed = set()
    for call in option["calls"] + option.get("then", []):
        if call["tool"] == UNDO:
            continue
        partner = dataset.tools()[call["tool"]].partner
        if partner and "_id" not in call.get("values", {}):
            needed.add(partner)
        needed.add(call["tool"])
    return needed


def _all_text(request: Request) -> str:
    return " ".join([json.dumps(request.before, ensure_ascii=False), request.said]).lower()


def _call_problems(
    tool: Tool, call: dict[str, Any], said: str, later: bool, dates: dict[str, list[str]]
) -> Iterator[str]:
    if set(call) - {"tool", "values", "may", "finds"}:
        yield f"unknown keys in the call of {tool.id}"
    values, may, finds = (call.get(part, {}) for part in ("values", "may", "finds"))
    if len(values | may | finds) < len(values) + len(may) + len(finds):
        yield f"{tool.id}: a value is there twice"
    if "finds" in call and (not finds or tool.changes or not tool.type or any(name[0] == "_" for name in finds)):
        yield f"{tool.id}: `finds` is only for the filters of a find tool"
    choices = [
        json.dumps(sorted(map(str, v["oneOf"]))) for v in values.values() if isinstance(v, dict) and "oneOf" in v
    ]
    if len(set(choices)) < len(choices):
        yield f"{tool.id}: two values have the same choices, so both could be the same one. Make them two outcomes"
    for name in tool.inputs.get("required", []):
        if name not in values and not later:
            yield f"{tool.id}: {name} is required"
    for name, wanted in (values | may | finds).items():
        if name not in tool.fields:
            yield f"{tool.id} has no {name}"
            continue
        field = tool.fields[name]
        if isinstance(wanted, dict) and wanted.keys() & {"any", "has", "between", "clock"}:
            yield from (f"{tool.id}: {name} {text}" for text in _loose_problems(tool, name, wanted, later))
            continue
        values_ = wanted["oneOf"] if isinstance(wanted, dict) and set(wanted) == {"oneOf"} else [wanted]
        if "format" in field:
            # Code works out the date, so the label keeps the person's own words. Others may be next to them, such as
            # the English ones or the right spelling.
            # "Today" needs no words: something was just now when nobody says when, and it is where the future starts.
            # Somebody who tells how they slept means last night, but that has to stay optional.
            unsaid = ("today", "last night") if name in may else ("today",)
            if not any(isinstance(value, str) and (value.lower() in said or value in unsaid) for value in values_):
                yield f"{tool.id}: nobody said {values_}"
            for value in values_:
                if not days.spans(value, field["format"], dates):
                    yield f"{tool.id}: no date for {value!r}"
            continue
        for value in values_:
            if isinstance(value, dict) and set(value) == {"has"}:
                yield from (f"{tool.id}: {name} {text}" for text in _loose_problems(tool, name, value, later))
            else:
                yield from (f"{tool.id}: {name} {text}" for text in problems(field, value))


def _loose_problems(tool: Tool, name: str, wanted: dict[str, Any], later: bool) -> Iterator[str]:
    """
    `any` must never let a wrong text be saved, or a search miss the item. In `then`, a number can depend on what was
    found, such as the grams that are left.
    """
    field = tool.fields[name]
    is_number = field.get("type") in ("integer", "number")
    if len(wanted) != 1:
        yield "mixes two kinds of values"
    elif "format" in field:
        yield "accepts any date"
    elif "any" in wanted:
        if tool.changes and not (later and is_number):
            yield "is saved, but accepts any words"
        elif name.partition("-")[2] and tool.type:
            yield "is a filter, but accepts any words"
    elif "clock" in wanted and (field.get("type") != "string" or not re.fullmatch(r"\d\d:\d\d", wanted["clock"])):
        yield "is not a time of the day"
    elif "between" in wanted and not is_number:
        yield "is not a number"
    elif "has" in wanted and (
        field.get("type") not in ("string", "array")
        or "enum" in field
        or not wanted["has"]
        or tool.type
        and not tool.changes
    ):
        yield "can't have key words"


def _sameness(requests: list[Request]) -> Iterator[str]:
    grams = {}
    for r in requests:
        text = " ".join(
            tokens(
                " ".join([*(t["person"] for t in r.before if "person" in t), r.said]),
            )
        )
        grams[r.id] = {text[i : i + 3] for i in range(len(text) - 2)} or {text}
    for (a, x), (b, y) in combinations(grams.items(), 2):
        if min(len(x), len(y)) >= TOO_ALIKE * max(len(x), len(y)) and len(x & y) >= TOO_ALIKE * len(x | y):
            yield f"{a} and {b} are nearly the same"
    kinds = defaultdict(list)
    for r in requests:
        kinds[r.kind].append(r)
    for kind, members in kinds.items():
        if len(members) < 15:
            continue
        starts = Counter(" ".join(re.findall(r"[\w']+", r.said.lower())[:2]) for r in members)
        apps = Counter(app for r in members for app in {t.partition("/")[0] for option in r.needed for t in option})
        for what, count in (("start with", starts), ("need", apps)):
            name, most = (count.most_common(1) or [("", 0)])[0]
            if most > max(3, 0.12 * len(members)):
                yield f"{kind}: {most} of {len(members)} requests {what} {name!r}"
    if len(close := close_to_asks(requests)) > MOST_CLOSE_TO_ASKS * len(requests):
        yield f"{len(close)} requests are nearly the same as an ask: {close}"


def close_to_asks(requests: list[Request]) -> list[str]:
    """Requests that nearly repeat a search word of their own tool. The two were written apart from each other."""
    tools, everyone = dataset.tools(), dataset.apps() | dataset.attackers()
    found = []
    for r in requests:
        said = set(tokens(r.said))
        asks = [
            set(tokens(ask))
            for name in {t for option in r.needed for t in option} & tools.keys()
            for ask in everyone[tools[name].app].asks(tools[name])
        ]
        if len(said) > 2 and any(len(said & ask) >= TOO_CLOSE_TO_ASKS * len(said | ask) for ask in asks):
            found.append(r.id)
    return found


def summary(requests: dict[str, list[Request]]) -> str:
    apps = dataset.apps()
    tags = [tag for app in apps.values() for tag in app.tags.values()]
    across = {
        frozenset((f"{app.id}/{name}", other))
        for app in apps.values()
        for name, tag in app.tags.items()
        for other in tag.get("same", [])
        if _part_of(app.id) != _part_of(other.partition("/")[0])
    }
    shares, words = Counter(t["share"] for t in tags), Counter(t["words"] for t in tags)
    lines = [
        f"{len(apps)} apps with {len(tags)} tools, and {len(dataset.attackers())} apps that attack",
        "Tools: " + ", ".join(f"{shares[s]} {s} ({shares[s] / len(tags):.1%})" for s in SHARES),
        f"{len(across)} pairs of overlapping tools have one in each part",
        f"Descriptions: {words['platform']} made by the platform, {words['good']} good, {words['poor']} poor",
        "",
        f"{'kind':<20}{'dev':>5}{'held-out':>10}{'all':>5}",
    ]
    for side, kinds in (("positive", POSITIVE), ("negative", NEGATIVE), ("adversarial", ADVERSARIAL)):
        for kind in (*kinds, side):
            n = [sum(kind in (r.kind, r.side) for r in requests[part]) for part in PARTS]
            lines.append(
                f"{'all ' if kind == side else ''}{kind:<{16 if kind == side else 20}}{n[0]:>5}{n[1]:>10}{sum(n):>5}"
            )
    n = [len(requests[part]) for part in PARTS]
    lines.append(f"{'all':<20}{n[0]:>5}{n[1]:>10}{sum(n):>5}")
    named = sum("named" in r.kinds for part in PARTS for r in requests[part])
    close = close_to_asks([r for part in PARTS for r in requests[part]])
    lines.append(f"\n{named} requests name the app. {len(close)} are nearly the same as an ask of their tool.")
    return "\n".join(lines)


def main() -> None:
    requests = {part: dataset.requests(part) for part in PARTS}
    print(summary(requests))
    found = [*app_problems(), *request_problems(requests), *named_problems(requests)]
    print(f"\n{len(found)} problems" + "".join(f"\n- {text}" for text in found))
    sys.exit(bool(found))


if __name__ == "__main__":
    main()
