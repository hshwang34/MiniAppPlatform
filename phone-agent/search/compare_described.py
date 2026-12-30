"""
Measures the searches on the test set's default texts (written descriptions and example requests), by tier:

    python3 compare_described.py                  # keyword search only, needs no model
    .venv/bin/python compare_described.py LFM2.5   # with the embedding model

Development part only.
"""

import sys

from by_words import Keyword
from cards import DEFAULT, DESCRIBED, EVAL, PARTS, all_cards, allowed, test_set
from combine import Combined
from compare import once
from context import InConversation
from ranking import Asked

dataset, score = test_set(), test_set("score")
TIERS = (*score.TIERS, "direct + in conversation")


def row(label: str, ranker, requests: list) -> None:
    tiers, sizes = score.tier_scores(ranker, requests), score.short_list_scores(ranker, requests)["all"]
    print(
        f"{label:<38}"
        + "".join(f"{100 * tiers[t][0] / tiers[t][1]:>9.1f}" for t in TIERS)
        + "  |"
        + "".join(f"{sizes[k][0] / sizes[k][1]:>6.0%}" for k in (3, 5, 8, 12)),
        flush=True,
    )


def of(search):
    search = once(search)
    return lambda r: [hit.tool for hit in search(Asked(r.said, tuple(r.before)), allowed(r))]


def main() -> None:
    cards = all_cards()
    requests = [r for r in dataset.requests("dev") if r.needed]

    def by_words(parts):
        alone = Keyword(cards, dict.fromkeys(parts, 1.0), typos=True)
        return alone, once(InConversation(alone, cards, turns=1, again=0.5, same_app=0.25))

    print(f"{len(requests)} requests, found with five tools shown, in %")
    print(f"{'':<38}" + "".join(f"{t[:8]:>9}" for t in (*score.TIERS, "dir+conv")) + "  |  all at 3, 5, 8, 12")
    row("baseline of the test set", score.keyword_ranker(), requests)
    (alone, words), (_, without) = by_words(DEFAULT), by_words(DESCRIBED)
    row("words", of(alone), requests)
    row("words with conversation", of(words), requests)
    row("  without examples", of(without), requests)
    row("before: old texts with examples", of(by_words(PARTS)[1]), requests)
    if len(sys.argv) < 2:
        return
    import numpy as np

    from described import ByDescribed
    from models import Lfm25

    model = Lfm25()
    # LFM2.5's vectors share a large part. The average of requests that are tied to no app is taken away.
    general = [line.strip() for line in (EVAL / "general-requests.txt").read_text().splitlines() if line.strip()]
    average = np.stack(model.embed(general, "query")).mean(axis=0)

    def new(**how):
        return once(ByDescribed(cards, model, request_average=average, **how))

    def both(meaning, keywords=words):
        return of(Combined({"words": keywords, "m": meaning}, k=10))

    print("LFM2.5, centred on the general requests, head start 20%")
    plain = new(head_start=0.2)
    row("  without examples: meaning", of(plain), requests)
    row("  without examples: meaning and words", both(plain, without), requests)
    for title, how in {
        "closest of all": {},
        "half example, half text": {"ask_share": 0.5},
        "60% example": {"ask_share": 0.6},
        "30% example": {"ask_share": 0.3},
    }.items():
        design = new(head_start=0.2, examples=True, **how)
        row(f"  {title}: meaning", of(design), requests)
        row(f"  {title}: and words", both(design), requests)
    row("  closest, examples only in meaning", both(new(head_start=0.2, examples=True), without), requests)
    row("  closest, examples only in words", both(plain), requests)
    row(
        "  closest, without conversation",
        of(Combined({"words": once(alone), "m": new(head_start=0.0, examples=True)}, k=10)),
        requests,
    )


if __name__ == "__main__":
    main()
