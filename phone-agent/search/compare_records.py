"""
Measures the record design (records.py) against the present searches, :

    .venv/bin/python compare_records.py

Development part only.
"""

from by_meaning import Meaning
from by_words import Keyword
from cards import all_cards, allowed, test_set
from combine import Combined
from compare import once
from context import InConversation
from models import Lfm25
from ranking import Asked
from records import ByRecords, records_of

dataset, score = test_set(), test_set("score")
KINDS = ("reworded", "several", "follow_up", "likelier", "tie", "mixed_language")


def row(label: str, search, requests: list) -> None:
    sizes = score.short_list_scores(
        lambda r: [hit.tool for hit in search(Asked(r.said, tuple(r.before)), allowed(r))], requests
    )
    kinds = "".join(f"{100 * sizes[k][5][0] / sizes[k][5][1]:>9.0f}%" if k in sizes else f"{'-':>10}" for k in KINDS)
    print(
        f"{label:<40}"
        + "".join(f"{sizes['all'][k][0] / sizes['all'][k][1]:>6.0%}" for k in (3, 5, 8, 12))
        + " |"
        + kinds,
        flush=True,
    )


def main() -> None:
    label, model = "LFM2.5", Lfm25()
    centred = True  # LFM2.5's vectors share a large part, which centring takes away.
    cards = all_cards()
    records = records_of(list((dataset.apps() | dataset.attackers()).values()))
    requests = [r for r in dataset.requests("dev") if r.needed]
    words = once(InConversation(Keyword(cards, typos=True), cards, turns=1, again=0.5, same_app=0.25))
    before = Meaning(cards, model, turns=1, centred=centred)
    old = once(before)
    print(
        f"Vectors: {len(before.phrases)} before, {records.count()} now ({len(records.app_texts)} apps, "
        f"{len(records.texts)} data types and own tools, {len(records.asks)} example requests) for {len(records.tools)} tools."
    )
    print(
        f"{label}, {len(requests)} requests. Tools shown:"
        + " " * 8
        + "     3     5     8    12 | at five:"
        + "".join(f"{k[:9]:>10}" for k in KINDS)[9:]
    )
    row("words with conversation", words, requests)
    row("present: meaning", old, requests)
    row("present: words and meaning", Combined({"words": words, "m": old}, k=10), requests)

    def new(**how) -> ByRecords:
        return ByRecords(records, model, centred=centred, **how)

    design = once(new())
    row("records: 60/25/15", design, requests)
    row("records and words", Combined({"words": words, "m": design}, k=10), requests)
    print("the two comparisons")
    no_app, strict = once(new(app_share=0.0)), once(new(first_apps=3))
    row("  app's share 0%", no_app, requests)
    row("  app's share 0%, and words", Combined({"words": words, "m": no_app}, k=10), requests)
    row("  only the first 3 apps", strict, requests)
    row("  only the first 3 apps, and words", Combined({"words": words, "m": strict}, k=10), requests)
    print("other tries")
    for name, how in {
        "  50/35/15": {"ask_share": 0.5, "text_share": 0.35},
        "  no head start": {"head_start": 0.0},
        "  head start 20%": {"head_start": 0.2},
    }.items():
        tried = once(new(**how))
        row(name, tried, requests)
        row(name + ", and words", Combined({"words": words, "m": tried}, k=10), requests)


if __name__ == "__main__":
    main()
