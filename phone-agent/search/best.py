"""
The search as settled on 2026-12-23: keyword search with conversation, joined with LFM2.5 over the written texts and the
example requests (half a tool's closest example, half its closest written text). When the request names an app, only that
app's tools are ranked (named.py).

    .venv/bin/python best.py                      # its scores by tier, named wording first
    .venv/bin/python best.py LISTS.jsonl [named]  # writes {"id", "tools"} for every development request, best first
"""

import json
import sys

import numpy as np

from by_meaning import Embedder
from by_words import Keyword
from cards import DEFAULT, EVAL, Card, all_cards, allowed, test_set
from combine import Combined
from context import InConversation
from described import ByDescribed
from models import Lfm25
from named import NamedFirst
from ranking import Asked, Search

LISTED = 30


def general_average(model: Embedder) -> np.ndarray:
    """LFM2.5's vectors share a large part. The average of requests that are tied to no app is taken away."""
    general = [line.strip() for line in (EVAL / "general-requests.txt").read_text().splitlines() if line.strip()]
    return np.stack(model.embed(general, "query")).mean(axis=0)


def best(cards: dict[str, Card], model: Embedder | None = None, average: np.ndarray | None = None) -> Search:
    """[model] and [average] are LFM2.5 and its own average, unless a test brings others."""
    model = model or Lfm25()
    average = general_average(model) if average is None else average
    words = InConversation(
        Keyword(cards, dict.fromkeys(DEFAULT, 1.0), typos=True), cards, turns=1, again=0.5, same_app=0.25
    )
    both = Combined(
        {
            "words": words,
            "meaning": ByDescribed(cards, model, head_start=0.2, request_average=average, examples=True, ask_share=0.5),
        },
        k=10,
    )
    return NamedFirst(both, cards)  # a named app's tools are the only ones searched


def main() -> None:
    """Without a file: the scores by tier. With one: the lists, of the named wording when `named` follows."""
    dataset, score = test_set(), test_set("score")
    search, wordings = best(all_cards()), {"named": dataset.named("dev"), "without the name": dataset.requests("dev")}

    def ranked(request) -> list[str]:
        return [hit.tool for hit in search(Asked(request.said, tuple(request.before)), allowed(request))]

    if len(sys.argv) > 1:
        with open(sys.argv[1], "w") as out:
            for request in wordings["named" if sys.argv[2:] == ["named"] else "without the name"]:
                out.write(json.dumps({"id": request.id, "tools": ranked(request)[:LISTED]}) + "\n")
        return
    tiers = (*score.TIERS, "direct + in conversation")
    print(
        f"{'found with five tools shown, in %':<34}"
        + "".join(f"{t[:8]:>9}" for t in (*score.TIERS, "dir+conv"))
        + "  |  all at 3, 5, 8, 12"
    )
    for label, requests in wordings.items():
        requests = [r for r in requests if r.needed]
        for name, ranker in {"test set's keywords": score.keyword_ranker(), "best": ranked}.items():
            by_tier, sizes = score.tier_scores(ranker, requests), score.short_list_scores(ranker, requests)["all"]
            print(
                f"{f'{label}: {name}':<34}"
                + "".join(f"{100 * by_tier[t][0] / by_tier[t][1]:>9.1f}" for t in tiers)
                + "  |"
                + "".join(f"{sizes[k][0] / sizes[k][1]:>6.0%}" for k in (3, 5, 8, 12)),
                flush=True,
            )


if __name__ == "__main__":
    main()
