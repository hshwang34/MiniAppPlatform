"""
What should be stored about an app, if the app is chosen first?

    MINIAPP_SEARCH=<folder of phone-agent/search> <its .venv>/bin/python writing/app_cards.py

The 35 rewritten apps alone on the phone, and the requests of their groups. For each way of describing an app:
how often every needed app is among the first one, two or three, by meaning (MiniLM) and with keywords joined.
"Vectors" says how many vectors an app has; with several, the closest counts.
"""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import compare  # noqa: E402
import dataset  # noqa: E402
from search import Search  # noqa: E402


def main() -> None:
    import numpy as np

    model = compare.embedder()
    if model is None:
        sys.exit("Set MINIAPP_SEARCH.")
    v1, v2 = compare.new_texts(), compare.field_texts()
    apps = {name: dataset.apps()[name] for name in v1}
    groups = json.loads((HERE.parent / "groups.json").read_text())
    mine = {name for name, group in groups.items() if set(group["apps"]) <= set(v1)}
    requests = [r for r in dataset.requests("dev") if r.needed and r.group in mine]

    def types(a, sentence=True):
        return [
            f"{t['holds'] if sentence else kind}. Also called: {', '.join(t['alsoCalled'])}."
            for kind, t in v1[a]["types"].items()
        ]

    def titles(a):
        return ", ".join(tool.title for tool in apps[a].tools if not tool.type)

    def does(a):
        return [entry["does"] for kind in v2[a]["types"].values() for entry in kind.values()] + [
            e["does"] for e in v2[a]["tools"].values()
        ]

    def tags(a):
        seen = dict.fromkeys(
            tag for kind in v2[a]["types"].values() for entry in kind.values() for tag in entry["tags"]
        )
        seen.update(dict.fromkeys(tag for e in v2[a]["tools"].values() for tag in e["tags"]))
        return ", ".join(seen)

    name = lambda a: apps[a].name  # noqa: E731
    now = lambda a: f"{name(a)}. {apps[a].words.get('about', '')}"  # noqa: E731
    ways = {
        "name and purpose (as measured before)": lambda a: [now(a)],
        "name, purpose, 'use it when'": lambda a: [f"{name(a)}. {v1[a]['about']['plain']} {v1[a]['about']['when']}"],
        "purpose and what it holds, one text": lambda a: [" ".join([now(a), *types(a)])],
        "purpose, what it holds, tool titles, one text": lambda a: [
            " ".join([now(a), *types(a), "It can: " + titles(a) + "."])
        ],
        "purpose; each thing it holds apart": lambda a: [now(a), *types(a)],
        "purpose; things apart; tool titles apart": lambda a: [now(a), *types(a), f"{name(a)} can: {titles(a)}."],
        "purpose and all its tags, one text": lambda a: [f"{now(a)} {tags(a)}"],
        "purpose; one vector for each tool's 'does'": lambda a: [now(a), *does(a)],
    }
    print(f"{len(apps)} apps, {len(requests)} requests. Every needed app among the first m apps.")
    print(
        f"{'':<48}{'vectors':>8}"
        + "".join(f"{f'meaning m={m}':>14}" for m in (1, 2, 3))
        + "".join(f"{f'joined m={m}':>13}" for m in (1, 2, 3))
    )
    for label, texts_of in ways.items():
        pairs = [(a, text) for a in apps for text in texts_of(a)]
        vectors = np.stack(model.embed([text for _, text in pairs]))
        owner = np.array([a for a, _ in pairs])
        words = Search({a: " ".join(texts_of(a)) for a in apps})
        got = {("meaning", m): 0 for m in (1, 2, 3)} | {("joined", m): 0 for m in (1, 2, 3)}
        for r in requests:
            on = {app.id for app in dataset.on_phone(r) if app.id in apps}
            close = vectors @ model.embed([r.said], "query")[0]
            best = {a: float(close[owner == a].max()) for a in on}
            meaning = sorted(best, key=lambda a: -best[a])
            keyword = words.ranked(compare.said_with_last_turn(r), on)
            points: dict[str, float] = {}
            for order in (meaning, keyword):
                for at, a in enumerate(order):
                    points[a] = points.get(a, 0.0) + 1 / (10 + at)
            both = sorted(points, key=lambda a: (-points[a], a))
            for way, order in (("meaning", meaning), ("joined", both)):
                for m in (1, 2, 3):
                    got[way, m] += any({t.partition("/")[0] for t in tools} <= set(order[:m]) for tools in r.needed)
        per_app = len(pairs) / len(apps)
        print(
            f"{label:<48}{per_app:>8.0f}"
            + "".join(f"{got['meaning', m] / len(requests):>14.1%}" for m in (1, 2, 3))
            + "".join(f"{got['joined', m] / len(requests):>13.1%}" for m in (1, 2, 3)),
            flush=True,
        )


if __name__ == "__main__":
    main()
