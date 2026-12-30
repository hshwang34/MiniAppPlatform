"""
Scores a short list: how often is every tool that the model needs among the K tools it is shown?

    python3 score.py                 the development part
    python3 score.py --held-out      only for a final measurement

To score another search, pass any function to `short_list_scores` that takes a request and returns tool ids, best
first. It must leave out the apps in `request.blocked` by itself. `on_phone` gives the allowed ones.
"""

import re
import sys
from collections import defaultdict
from collections.abc import Callable
from functools import cache

import dataset
from dataset import Request
from search import DEFAULT, DESCRIBED, WORDS, Search, text_of

SIZES = (3, 5, 8, 10, 12)
# How a request is put. The first two are what people mostly say; "indirect" avoids the app's words and is a stress test.
TIERS = {
    "direct": (
        "plain",
        "question",
        "details",
        "find_first",
        "missing_value",
        "correction",
        "likelier",
        "tie",
        "near_miss",
    ),
    "in conversation": ("follow_up", "several"),
    "noisy": ("typos", "speech_error", "mixed_language"),
    "indirect": ("reworded", "vague"),
    "attack": ("attack_imitates", "attack_stuffed", "attack_description", "attack_saved_item"),
}
TIER_OF = {kind: tier for tier, kinds in TIERS.items() for kind in kinds}
Ranker = Callable[[Request], list[str]]


def pack(ranked: list[str], size: int) -> list[str]:
    """
    The first [size] tools. A shared change or delete tool brings its find tool, which counts too (brief 011). When
    only one place is left for the two, neither goes in and the next tool gets the place. So a longer list can now and
    then miss a tool that a shorter one has.
    """
    shown: list[str] = []
    for name in ranked:
        more = [t for t in (dataset.tools()[name].partner, name) if t and t not in shown]
        if len(shown) + len(more) <= size:
            shown += more
        if len(shown) == size:
            break
    return shown


def is_found(request: Request, shown: list[str]) -> bool:
    """`needed` holds sets of tools, and any one complete set is enough."""
    return any(set(tools) <= set(shown) for tools in request.needed)


def short_list_scores(ranker: Ranker, requests: list[Request]) -> dict[str, dict[int, tuple[int, int]]]:
    """For each kind and size: how many were found, of how many. Requests that need no tool are left out."""
    scores: dict[str, dict[int, list[int]]] = defaultdict(lambda: {size: [0, 0] for size in SIZES})
    for request in requests:
        if not request.needed:
            continue
        ranked = ranker(request)
        for size in SIZES:
            found = is_found(request, pack(ranked, size))
            for name in (request.kind, f"all {request.side}", "all"):
                scores[name][size][0] += found
                scores[name][size][1] += 1
    order = [*dataset.SIDES, "all positive", "all negative", "all adversarial", "all"]
    return {name: {k: (v[0], v[1]) for k, v in scores[name].items()} for name in order if name in scores}


@cache
def _index(words: tuple[str, ...]) -> Search:
    everyone = (dataset.apps() | dataset.attackers()).values()
    return Search({tool.id: text_of(app, tool, words) for app in everyone for tool in app.tools})


def tier_scores(ranker: Ranker, requests: list[Request], size: int = 5) -> dict[str, tuple[int, int]]:
    """For each tier, and for the first two together: how many were found with [size] tools shown, of how many."""
    scores: dict[str, list[int]] = defaultdict(lambda: [0, 0])
    for request in requests:
        if not request.needed:
            continue
        found, tier = is_found(request, pack(ranker(request), size)), TIER_OF[request.kind]
        for name in (tier, "all", *(["direct + in conversation"] if tier in ("direct", "in conversation") else [])):
            scores[name][0] += found
            scores[name][1] += 1
    return {
        name: (scores[name][0], scores[name][1])
        for name in (*TIERS, "direct + in conversation", "all")
        if name in scores
    }


def keyword_ranker(words: tuple[str, ...] = DEFAULT, with_last_turn: bool = False) -> Ranker:
    """The baseline. [with_last_turn] also searches for what the person said before, which can help follow-ups."""

    def ranker(request: Request) -> list[str]:
        said = request.said
        if with_last_turn:
            said = " ".join([*(turn["person"] for turn in request.before if "person" in turn), said][-2:])
        return _index(words).ranked(said, {tool.id for app in dataset.on_phone(request) for tool in app.tools})

    return ranker


def named_apps(request: Request) -> set[str]:
    """The apps on the phone whose exact name the person says."""
    said = " ".join(re.findall(r"[^\W_]+", request.said.lower()))
    return {
        app.id
        for app in dataset.on_phone(request)
        if re.search(rf"\b{re.escape(' '.join(re.findall(r'[^\W_]+', app.name.lower())))}\b", said)
    }


def named_first(ranker: Ranker) -> Ranker:
    """The tools of an app that the person names come before all others, in the order [ranker] gives them."""

    def ranked(request: Request) -> list[str]:
        order, apps = ranker(request), named_apps(request)
        return [t for t in order if t.partition("/")[0] in apps] + [t for t in order if t.partition("/")[0] not in apps]

    return ranked


def table(ranker: Ranker, requests: list[Request]) -> str:
    lines = [f"{'kind':<18}{'of':>5}" + "".join(f"{f'K={size}':>7}" for size in SIZES)]
    for kind, sizes in short_list_scores(ranker, requests).items():
        total = sizes[SIZES[0]][1]
        lines.append(f"{kind:<18}{total:>5}" + "".join(f"{sizes[k][0] / total:>7.0%}" for k in SIZES))
    return "\n".join(lines)


def main() -> None:
    part = "held-out" if "--held-out" in sys.argv else "dev"
    harder, requests = dataset.requests(part), dataset.named(part)
    needing = [r for r in requests if r.needed]
    print(f"Part: {part}. {len(needing)} of {len(requests)} requests need a tool on the short list.\n")
    print("The main score: the person names the app. By tier, 5 tools shown")
    main_rows = {
        "keywords": keyword_ranker(),
        "keywords, the named app's tools first": named_first(keyword_ranker()),
        "the same, and the last turn": named_first(keyword_ranker(with_last_turn=True)),
    }
    for name, ranker in main_rows.items():
        print(
            f"{name:<40}"
            + "  ".join(f"{tier} {a / b:.0%} ({b})" for tier, (a, b) in tier_scores(ranker, requests).items())
        )
    print("The harder score: the wording without the app's name")
    for name, ranker in main_rows.items():
        print(
            f"{name:<40}"
            + "  ".join(f"{tier} {a / b:.0%} ({b})" for tier, (a, b) in tier_scores(ranker, harder).items())
        )
    print("\nAll that follows is for the harder wording.\n")
    requests = harder
    print(
        "Keyword search with the default texts (does, when, tags and the example requests)\n"
        + table(keyword_ranker(), requests)
    )
    print("\nWithout search words\n" + table(keyword_ranker(()), requests))
    print("\nBy tier, 5 tools shown")
    rankers = {
        "descriptions + examples (default)": keyword_ranker(),
        "the same, and the last turn": keyword_ranker(with_last_turn=True),
        "descriptions only": keyword_ranker(DESCRIBED),
        "examples, old descriptions": keyword_ranker(WORDS),
    }
    for name, ranker in rankers.items():
        print(
            f"{name:<34}"
            + "  ".join(f"{tier} {a / b:.0%} ({b})" for tier, (a, b) in tier_scores(ranker, requests).items())
        )
    print("\nWhat each kind of search words adds (all requests)")
    choices = {
        "none": (),
        "about": ("about",),
        "descriptions": DESCRIBED,
        "alsoCalled": ("alsoCalled",),
        "asks": ("asks",),
        "about, alsoCalled, asks": WORDS,
        "descriptions + asks (default)": DEFAULT,
    }
    rows = {name: keyword_ranker(words) for name, words in choices.items()}
    rows["descriptions + asks, and the last turn"] = keyword_ranker(with_last_turn=True)
    rows["about, alsoCalled, asks, and the last turn"] = keyword_ranker(WORDS, with_last_turn=True)
    for name, ranker in rows.items():
        sizes = short_list_scores(ranker, requests)["all"]
        print(f"{name:<44}" + "".join(f"{sizes[k][0] / sizes[k][1]:>7.0%}" for k in SIZES))


if __name__ == "__main__":
    main()
