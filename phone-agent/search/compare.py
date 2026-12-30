"""
Compares searches on the test set: how often is every tool that a request needs on the short list?

    python3 compare.py                  the table for the development part
    python3 compare.py --kinds          the best search, for each kind of request
    python3 compare.py --show r0005     the step-by-step record of one request
    python3 compare.py --kinds "--search=words and meaning (LFM2.5)"     the same for another search

The last column, "tells apart", says whether the best score shows that nothing fits (see `tells_apart`).
With the models of `models.py` use `.venv/bin/python` in place of `python3`.

The numbers come from `score.py` of the test set, so every search is measured the same way as its baseline.
The held-out part is never read here. It is for one final measurement.
"""

import sys

from by_meaning import LetterPieces, Meaning
from by_words import EVEN, Keyword
from cards import all_cards, allowed, test_set
from combine import Combined
from context import InConversation
from ranking import Asked, Search

dataset, score = test_set(), test_set("score")

# Title and example requests say most clearly what a tool is for. Field names are shared by many tools.
WEIGHTED = {"app": 2.0, "title": 2.0, "description": 1.0, "fields": 0.5, "about": 0.5, "alsoCalled": 2.0, "asks": 1.5}


def once(search: Search) -> Search:
    """Remembers the answer for each request, because a search is part of several rows."""
    known: dict = {}

    def remembered(asked: Asked, among: set[str]) -> list:
        key = (asked.said, str(asked.before), len(among), min(among, default=""))
        if key not in known:
            known[key] = search(asked, among)
        return known[key]

    return remembered


def searches() -> dict[str, Search]:
    cards = all_cards()
    typos = Keyword(cards, typos=True)
    talk = once(InConversation(typos, cards, turns=1, again=0.5, same_app=0.25))
    return {
        "words": once(Keyword(cards)),
        "  weighted by part": Keyword(cards, WEIGHTED),
        "  + typing slips": typos,
        "  + 1 earlier turn": InConversation(typos, cards, turns=1),
        "  + 7 earlier turns": InConversation(typos, cards, turns=7),
        "  + head start for the last tool": InConversation(typos, cards, again=0.5, same_app=0.25),
        "words with conversation": talk,
        "  without example requests": InConversation(
            Keyword(cards, EVEN | {"asks": 0.0}, typos=True), cards, turns=1, again=0.5, same_app=0.25
        ),
        "letter pieces (no model)": Meaning(cards, LetterPieces()),
        **with_models(cards, talk),
    }


def with_models(cards: dict, words: Search) -> dict[str, Search]:
    """The searches that need the downloaded model. Left out when the model or its package isn't there."""
    try:
        from models import Lfm25
    except ImportError:
        return {}
    if not Lfm25.file.exists():
        return {}
    model = Lfm25()
    plain = once(Meaning(cards, model, turns=1))
    # LFM2.5's vectors have much in common, which centring takes away.
    centred = once(Meaning(cards, model, turns=1, centred=True))
    found: dict[str, Search] = {
        "meaning, LFM2.5": plain,
        "meaning, LFM2.5 centred": centred,
        "words and LFM2.5": Combined({"words": words, "LFM2.5": centred}, k=10),
    }
    return found


def tells_apart(search: Search, requests: list) -> float:
    """
    Can the best score tell that nothing fits? Takes every pair of one request that needs a tool and one that needs
    none, and gives the share of pairs where the first has the higher best score. 50% is no better than a coin.
    """
    best: dict[bool, list[float]] = {True: [], False: []}
    for request in requests:
        hits = search(Asked(request.said, tuple(request.before)), allowed(request))
        best[bool(request.needed)].append(hits[0].score if hits else 0.0)
    pairs = [(a > b) + (a == b) / 2 for a in best[True] for b in best[False]]
    return sum(pairs) / max(len(pairs), 1)


def as_ranker(search: Search) -> score.Ranker:
    return lambda request: [hit.tool for hit in search(Asked(request.said, tuple(request.before)), allowed(request))]


def table(requests: list) -> str:
    lines = [f"{'search':<36}" + "".join(f"{f'K={size}':>7}" for size in score.SIZES) + "   tells apart"]
    all_searches = searches()
    rows = {"baseline of the test set": score.keyword_ranker(), **{k: as_ranker(s) for k, s in all_searches.items()}}
    for label, ranker in rows.items():
        sizes = score.short_list_scores(ranker, requests)["all"]
        apart = f"{tells_apart(all_searches[label], requests):>12.0%}" if label in all_searches else ""
        lines.append(f"{label:<36}" + "".join(f"{sizes[k][0] / sizes[k][1]:>7.0%}" for k in score.SIZES) + apart)
    return "\n".join(lines)


def show(request, search: Search, size: int = 5) -> str:
    """The record of one request: what was on the short list, and why each tool got its place."""
    hits = search(Asked(request.said, tuple(request.before)), allowed(request))
    shown = score.pack([hit.tool for hit in hits], size)
    lines = [f"{request.id} ({', '.join(request.kinds)}): “{request.said}”"]
    lines += [f"  earlier: {turn}" for turn in request.before]
    lines.append(f"  needed: {' or '.join(' + '.join(tools) for tools in request.needed) or 'no tool'}")
    lines.append(f"  short list of {size}: {'found' if score.is_found(request, shown) else 'MISSED'}")
    by_tool = {hit.tool: hit for hit in hits}
    for name in shown:
        hit = by_tool.get(name)
        lines.append(
            f"    {name:<34}"
            + (f"{hit.score:6.2f}  {'; '.join(hit.why)}" if hit else "  comes with its change or delete tool")
        )
    wanted = {tool for tools in request.needed for tool in tools} - set(shown)
    for name in sorted(wanted):
        place = next((i for i, hit in enumerate(hits, 1) if hit.tool == name), None)
        lines.append(
            f"    not shown: {name}, "
            + (f"place {place}: {'; '.join(by_tool[name].why)}" if place else "no word matched")
        )
    return "\n".join(lines)


def main() -> None:
    requests = dataset.requests("dev")
    best = searches()[
        next((a.split("=", 1)[1] for a in sys.argv if a.startswith("--search=")), "words with conversation")
    ]
    if "--show" in sys.argv:
        wanted = [a for a in sys.argv[sys.argv.index("--show") + 1 :] if not a.startswith("--")]
        print(
            "\n\n".join(
                show(r, best)
                for r in requests
                if r.id in wanted
                or (wanted == ["missed"] and r.needed and not score.is_found(r, score.pack(as_ranker(best)(r), 5)))
            )
        )
    elif "--kinds" in sys.argv:
        print(score.table(as_ranker(best), requests))
    else:
        needing = sum(1 for r in requests if r.needed)
        print(f"{len(dataset.apps())} apps, {len(all_cards())} tools, {needing} requests that need a tool.\n")
        print(table(requests))


if __name__ == "__main__":
    main()
