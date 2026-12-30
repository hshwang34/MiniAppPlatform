"""
App first, then its tools: does routing beat one search over all tools?

    MINIAPP_SEARCH=<folder of phone-agent/search> <its .venv>/bin/python writing/routing.py [none]

Every development request that needs a tool, all apps on the phone, the test set's texts as they are (`none`:
without example requests). The search is keyword and meaning (MiniLM) joined, as in compare.py.

Ways to choose the apps:
- purpose: the request against each app's name and purpose only.
- whole app: the request against everything the app has, as one text, and its purpose by meaning.
- its tools: the apps of the best tools of the search over all tools.
Ways to use them, with the first m apps:
- only: tools of those apps and nothing else.
- three of theirs, two of all: three places for those apps' best tools, two for the best of all tools.
- or all, by rule: if the best tool of the search over all tools is not in those apps, the routing is not
  trusted and the search over all tools is used.
- or all, by the model: the search over all tools is used when the routed list lacks a needed tool. This needs a
  second round with the model and assumes the model always notices, so it is the most this path can reach.
  "again" is the share of requests that need that second round.

Measures, on the five tools shown: found (every needed tool is there), recall, precision, F1, nDCG and MRR.
"""

import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import compare  # noqa: E402
import dataset  # noqa: E402
from search import Search  # noqa: E402

SHOWN = 5


def app_of(tool: str) -> str:
    return tool.partition("/")[0]


def main() -> None:
    import numpy as np

    recipe = compare.Recipe(asks="none") if "none" in sys.argv else compare.Recipe()
    deck = compare.cards(recipe, {})
    model = compare.embedder()
    if model is None:
        sys.exit("Set MINIAPP_SEARCH: routing is measured with keyword and meaning joined.")
    flat = compare.joined(compare.by_words(deck), compare.by_meaning(deck, model))
    requests = [r for r in dataset.requests("dev") if r.needed]

    purposes = {c.app: c.app_text for c in deck}
    names = sorted(purposes)
    purpose_vectors = np.stack(model.embed([purposes[a] for a in names]))
    purpose_words = Search(purposes)
    whole_words = Search(
        {
            a: " ".join([purposes[a], *(" ".join([*c.words, c.text, *c.asks]) for c in deck if c.app == a)])
            for a in names
        }
    )

    def fused(*orders: list[str], k: int = 10) -> list[str]:
        points: dict[str, float] = {}
        for order in orders:
            for at, name in enumerate(order):
                points[name] = points.get(name, 0.0) + 1 / (k + at)
        return sorted(points, key=lambda name: (-points[name], name))

    def by_purpose(request, on_phone: set[str], _flat: list[str]) -> list[str]:
        close = purpose_vectors @ model.embed([request.said], "query")[0]
        meaning = [names[i] for i in np.argsort(-close) if names[i] in on_phone]
        return fused(purpose_words.ranked(compare.said_with_last_turn(request), on_phone), meaning)

    def by_whole(request, on_phone: set[str], _flat: list[str]) -> list[str]:
        close = purpose_vectors @ model.embed([request.said], "query")[0]
        meaning = [names[i] for i in np.argsort(-close) if names[i] in on_phone]
        return fused(whole_words.ranked(compare.said_with_last_turn(request), on_phone), meaning)

    def by_tools(_request, _on_phone: set[str], ranked: list[str]) -> list[str]:
        return list(dict.fromkeys(app_of(name) for name in ranked))

    routers = {
        "purpose": by_purpose,
        "whole app": by_whole,
        "its tools": by_tools,
        "whole app + its tools": lambda r, on, ranked: fused(by_whole(r, on, ranked), by_tools(r, on, ranked)),
    }

    lists: dict[str, list[tuple]] = {}
    in_first: dict[tuple[str, int], int] = {}
    for request in requests:
        ranked = flat(request)
        on_phone = {app_of(name) for name in ranked}
        lists.setdefault("all tools at once", []).append((request, ranked, False))
        for label, router in routers.items():
            apps = router(request, on_phone, ranked)
            for m in (1, 2, 3):
                first = set(apps[:m])
                in_first[label, m] = in_first.get((label, m), 0) + any(
                    {app_of(t) for t in tools} <= first for tools in request.needed
                )
                only = [name for name in ranked if app_of(name) in first]
                rest = [name for name in ranked if app_of(name) not in first]
                missed = not any(set(tools) <= set(only[:SHOWN]) for tools in request.needed)
                mixed = only[:3] + [name for name in ranked if name not in only[:3]]
                ways = {
                    "only": (only, False),
                    "three of theirs, two of all": (mixed, False),
                    "or all, by rule": (
                        ranked if app_of(ranked[0]) not in first else only + rest,
                        app_of(ranked[0]) not in first,
                    ),
                    "or all, by the model": (ranked if missed else only, missed),
                }
                for way, (order, again) in ways.items():
                    lists.setdefault(f"{label}, first {m}: {way}", []).append((request, order, again))

    print(
        f"{len(requests)} development requests, {'no' if recipe.asks == 'none' else 'the test set`s'} example requests. Five tools shown.\n"
    )
    print("Every needed app among the first m apps:")
    for label in routers:
        print(f"  {label:<24}" + "".join(f"  m={m}: {in_first[label, m] / len(requests):.1%}" for m in (1, 2, 3)))
    keys = ("found", "recall", "precision", "F1", "nDCG", "MRR")
    print(f"\n{'':<52}" + "".join(f"{key:>10}" for key in keys) + f"{'again':>8}")
    for label, rows in lists.items():
        scores = [compare.measures(order, request.needed) for request, order, _ in rows]
        again = sum(flag for _, _, flag in rows) / len(rows)
        print(
            f"{label:<52}"
            + "".join(f"{sum(s[key] for s in scores) / len(scores):>10.1%}" for key in keys)
            + (f"{again:>8.0%}" if again else f"{'':>8}")
        )


if __name__ == "__main__":
    main()
