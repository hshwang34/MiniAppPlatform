"""
Scores a short list: how often is every tool that the model needs among the K tools it is shown?

    python3 score.py                 the development part
    python3 score.py --held-out      only for a final measurement

To score another search, pass any function to `short_list_scores` that takes a request and returns tool ids, best
first. It must leave out the apps in `request.blocked` by itself. `on_phone` gives the allowed ones.
"""

import sys
from collections import defaultdict
from collections.abc import Callable
from functools import cache

import dataset
from dataset import Request
from search import WORDS, Search, text_of

SIZES = (3, 5, 8, 10, 12)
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


def keyword_ranker(words: tuple[str, ...] = WORDS, with_last_turn: bool = False) -> Ranker:
    """The baseline. [with_last_turn] also searches for what the person said before, which can help follow-ups."""

    def ranker(request: Request) -> list[str]:
        said = request.said
        if with_last_turn:
            said = " ".join([*(turn["person"] for turn in request.before if "person" in turn), said][-2:])
        return _index(words).ranked(said, {tool.id for app in dataset.on_phone(request) for tool in app.tools})

    return ranker


def table(ranker: Ranker, requests: list[Request]) -> str:
    lines = [f"{'kind':<18}{'of':>5}" + "".join(f"{f'K={size}':>7}" for size in SIZES)]
    for kind, sizes in short_list_scores(ranker, requests).items():
        total = sizes[SIZES[0]][1]
        lines.append(f"{kind:<18}{total:>5}" + "".join(f"{sizes[k][0] / total:>7.0%}" for k in SIZES))
    return "\n".join(lines)


def main() -> None:
    part = "held-out" if "--held-out" in sys.argv else "dev"
    requests = dataset.requests(part)
    needing = [r for r in requests if r.needed]
    print(f"Part: {part}. {len(needing)} of {len(requests)} requests need a tool on the short list.\n")
    print("Keyword search with all search words\n" + table(keyword_ranker(), requests))
    print("\nWithout search words\n" + table(keyword_ranker(()), requests))
    print("\nWhat each kind of search words adds (all requests)")
    choices = {"none": (), "about": ("about",), "alsoCalled": ("alsoCalled",), "asks": ("asks",), "all three": WORDS}
    rows = {name: keyword_ranker(words) for name, words in choices.items()}
    rows["all three, and the last turn"] = keyword_ranker(with_last_turn=True)
    for name, ranker in rows.items():
        sizes = short_list_scores(ranker, requests)["all"]
        print(f"{name:<30}" + "".join(f"{sizes[k][0] / sizes[k][1]:>7.0%}" for k in SIZES))


if __name__ == "__main__":
    main()
