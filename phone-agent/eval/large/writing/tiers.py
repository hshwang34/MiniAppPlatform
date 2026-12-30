"""
The search by tier of request: how it does on what people most likely say, and on the harder kinds apart.

    MINIAPP_SEARCH=<folder of phone-agent/search> <its .venv>/bin/python writing/tiers.py

Tiers, from the kind each request has in the test set:
- direct: the person names the thing and what to do with it (plain, question, details, find_first, missing_value,
  correction, likelier, tie, near_miss).
- in conversation: it leans on the turn before, or asks for several things at once (follow_up, several).
- noisy: typing mistakes, speech recognition errors, another language mixed in.
- indirect: written to avoid the app's own words (reworded, vague). A stress test, not the headline.
- attack: a hostile app tries to be found instead.

Keyword and meaning (MiniLM) joined, five tools shown, all apps on the phone. With `--all` also the 35 apps of the
first writing test alone, with each way of writing.
"""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import compare  # noqa: E402
import dataset  # noqa: E402
import score  # noqa: E402

TIERS, TIER_OF = score.TIERS, score.TIER_OF
KEYS = ("complete", "recall", "precision", "F1", "nDCG", "MRR")


def table(title: str, recipe: compare.Recipe, requests, model, new) -> None:
    deck = compare.cards(recipe, new)
    ranker = compare.joined(compare.by_words(deck), compare.by_meaning(deck, model, recipe.shares))
    rows: dict[str, list[dict]] = {}
    for r in requests:
        order = ranker(r)
        m = compare.measures(order, r.needed)
        m["complete"] = float(score.is_found(r, score.pack(order, compare.SHOWN)))
        rows.setdefault(TIER_OF[r.kind], []).append(m)
        rows.setdefault("all", []).append(m)
        if TIER_OF[r.kind] in ("direct", "in conversation"):
            rows.setdefault("direct + in conversation", []).append(m)
    print(f"\n{title}\n{'':<28}{'requests':>9}" + "".join(f"{key:>10}" for key in KEYS))
    for tier in (*TIERS, "direct + in conversation", "all"):
        got = rows.get(tier, [])
        if got:
            print(
                f"  {tier:<26}{len(got):>9}" + "".join(f"{sum(m[key] for m in got) / len(got):>10.1%}" for key in KEYS),
                flush=True,
            )


def main() -> None:
    model = compare.embedder()
    if model is None:
        sys.exit("Set MINIAPP_SEARCH.")
    needing = [r for r in dataset.requests("dev") if r.needed]
    three = ("does", "when", "tags")
    table(
        "All 100 apps, the default: does / when / tags each a vector, and the 3 example requests as vectors",
        compare.Recipe(fields=three, split=True),
        needing,
        model,
        {},
    )
    table(
        "All 100 apps, does / when / tags each a vector, no example requests",
        compare.Recipe(asks="none", fields=three, split=True),
        needing,
        model,
        {},
    )
    table("All 100 apps, before: the old descriptions with 3 example requests", compare.Recipe(), needing, model, {})
    table(
        "All 100 apps, the old descriptions without example requests", compare.Recipe(asks="none"), needing, model, {}
    )
    if "--all" not in sys.argv:
        return

    new = compare.new_texts()
    compare.ONLY.update(new)
    groups = json.loads((HERE.parent / "groups.json").read_text())
    mine = {name for name, group in groups.items() if set(group["apps"]) <= set(new)}
    some = [r for r in needing if r.group in mine]
    for title, recipe in {
        "35 apps alone, no examples, descriptions as the test set has them": compare.Recipe(asks="none"),
        "35 apps alone, no examples, does / when / tags each a vector": compare.Recipe(
            asks="none", fields=three, split=True
        ),
        "35 apps alone, 3 example requests, old descriptions": compare.Recipe(),
        "35 apps alone, 8 example requests, old descriptions": compare.Recipe(asks="new"),
    }.items():
        table(title, recipe, some, model, new)


if __name__ == "__main__":
    main()
