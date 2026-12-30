"""
A search store from descriptions only: no example requests anywhere.

    MINIAPP_SEARCH=<folder of phone-agent/search> <its .venv>/bin/python writing/store.py

What is stored, one vector for each line:
- for a tool:  what it does / when it is for / its tags       (three vectors, each tied to its app)
- for an app:  its purpose / each thing it keeps, with its everyday names / what it can do   (a few vectors)

How a request is answered:
1. The request is compared with every tool vector. A tool counts with its closest vector.
2. It is compared with every app vector. An app counts with its closest vector, and that is added to the app's
   tools with a share (`app`).
3. The app is also read from the tools found: the mean of an app's two best tools is added to all its tools with a
   share (`hits`). So two good tools of one app pull that app's other tools up.
4. The app of the turn before gets a head start, for follow-ups.
5. The order by meaning is joined with the keyword order.

The 35 rewritten apps alone on the phone, the requests of their groups. The shares are tried on the same requests,
so the best row is a little too good; the differences between designs are what to read.
"""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import compare  # noqa: E402
import dataset  # noqa: E402
import score  # noqa: E402
from search import Search  # noqa: E402

FIELDS = ("does", "when", "tags")


def app_lines(app: dataset.App, written: dict | None) -> dict[str, list[str]]:
    """The few lines an app is stored with. An app without written texts has its purpose only."""
    purpose = f"{app.name}. {app.words.get('about', '')}"
    if not written:
        return {"purpose": [purpose], "things": [], "can": []}
    things = [f"{t['holds']} Also called: {', '.join(t['alsoCalled'])}." for t in written["types"].values()]
    can = ", ".join(tool.title for tool in app.tools if not tool.type)
    return {"purpose": [purpose], "things": things, "can": [f"{app.name} can: {can}."] if can else []}


def main() -> None:
    import numpy as np

    model = compare.embedder()
    if model is None:
        sys.exit("Set MINIAPP_SEARCH.")
    v1 = compare.new_texts()
    compare.ONLY.update(v1)
    groups = json.loads((HERE.parent / "groups.json").read_text())
    mine = {name for name, group in groups.items() if set(group["apps"]) <= set(v1)}
    requests = [r for r in dataset.requests("dev") if r.needed and r.group in mine]

    deck = compare.cards(compare.Recipe(asks="none", fields=FIELDS, split=True), {})
    names = [c.tool for c in deck]
    place = {name: i for i, name in enumerate(names)}
    tool_app = np.array([c.app for c in deck])
    pairs = [(i, text) for i, c in enumerate(deck) for text in c.texts]
    tool_vectors, owner = np.stack(model.embed([t for _, t in pairs])), np.array([i for i, _ in pairs])

    every = dataset.apps() | dataset.attackers()
    lines = {a: app_lines(every[a], v1.get(a)) for a in sorted(set(tool_app))}
    app_ids = sorted(lines)
    app_at = np.array([app_ids.index(a) for a in tool_app])
    stores = {
        "purpose": ("purpose",),
        "purpose, things": ("purpose", "things"),
        "purpose, things, can": ("purpose", "things", "can"),
    }
    app_vectors = {}
    for label, parts in stores.items():
        rows = [(n, text) for n, a in enumerate(app_ids) for part in parts for text in lines[a][part]]
        app_vectors[label] = (np.stack(model.embed([t for _, t in rows])), np.array([n for n, _ in rows]))

    words = compare.by_words(deck)
    rich = Search({c.tool: " ".join([c.app_text, *lines[c.app]["things"], *c.words, c.text]) for c in deck})

    # Each request once: the parts every design is put together from.
    parts = []
    for r in requests:
        wanted = model.embed([r.said], "query")[0]
        among = compare.allowed(r)
        ok = np.array([name in among for name in names])
        tool = np.full(len(deck), -np.inf)
        np.fmax.at(tool, owner, tool_vectors @ wanted)
        app = {}
        for label, (vectors, whose) in app_vectors.items():
            best = np.full(len(app_ids), -np.inf)
            np.fmax.at(best, whose, vectors @ wanted)
            app[label] = best[app_at]
        hits = np.zeros(len(deck))
        for a in set(tool_app[ok]):
            of_app = (tool_app == a) & ok
            hits[tool_app == a] = np.sort(tool[of_app])[-2:].mean()
        before = np.zeros(len(deck))
        for back, used in enumerate(turn["call"]["tool"] for turn in reversed(r.before) if "call" in turn):
            if used in place:
                before += 0.5**back * (tool_app == deck[place[used]].app)
                before[place[used]] += 0.5**back
        said = compare.said_with_last_turn(r)
        parts.append((r, ok, tool, app, hits, before, words(r), rich.ranked(said, among)))

    def run(app_store: str, app: float, hits: float, head: float = 0.1, keywords: str = "plain"):
        rows = []
        for r, ok, tool, apps, from_hits, before, plain, with_things in parts:
            total = tool + app * apps[app_store] + hits * from_hits
            total = total + head * float(total[ok].max()) * before
            meaning = [names[i] for i in np.argsort(-np.where(ok, total, -np.inf), kind="stable") if ok[i]]
            keyword = with_things if keywords == "things" else plain
            points: dict[str, float] = {}
            for order in (meaning,) if keywords == "none" else (meaning, keyword):
                for at, name in enumerate(order):
                    points[name] = points.get(name, 0.0) + 1 / (10 + at)
            order = sorted(points, key=lambda name: (-points[name], name))
            shown = score.pack(order, compare.SHOWN)
            m = compare.measures(order, r.needed)
            apps_found = list(dict.fromkeys(name.partition("/")[0] for name in order))[:3]
            m["app in 3"] = float(any({t.partition("/")[0] for t in tools} <= set(apps_found) for tools in r.needed))
            m["complete"] = float(score.is_found(r, shown))
            worst = max(min(max(order.index(t) for t in tools) for tools in r.needed), 0)
            mine_only = [
                name
                for name in order
                if name.partition("/")[0] in {t.partition("/")[0] for tools in r.needed for t in tools}
            ]
            m["place"] = worst
            m["place in its apps"] = min(max(mine_only.index(t) for t in tools) for tools in r.needed)
            rows.append((r, m))
        return rows

    keys = ("complete", "recall", "precision", "F1", "nDCG", "MRR", "app in 3")
    print(f"{len(v1)} apps, {len(requests)} requests, no example requests. Five tools shown.\n")
    print(f"{'':<58}" + "".join(f"{key:>10}" for key in keys) + "   several  follow-up")
    designs = {
        "tools only, by meaning alone": ("purpose", 0, 0, 0.1, "none"),
        "tools only": ("purpose", 0, 0),
        "tools only, no head start": ("purpose", 0, 0, 0.0),
        "tools + purpose 0.25 (the design measured before)": ("purpose", 0.25, 0),
        "tools + app lines (purpose, things) 0.25": ("purpose, things", 0.25, 0),
        "tools + app lines (purpose, things) 0.5": ("purpose, things", 0.5, 0),
        "tools + app lines (purpose, things, can) 0.25": ("purpose, things, can", 0.25, 0),
        "tools + app lines (purpose, things, can) 0.5": ("purpose, things, can", 0.5, 0),
        "tools + app from the hits 0.25": ("purpose", 0, 0.25),
        "tools + app from the hits 0.5": ("purpose", 0, 0.5),
        "tools + app lines 0.25 + hits 0.25": ("purpose, things", 0.25, 0.25),
        "tools + app lines 0.5 + hits 0.25": ("purpose, things", 0.5, 0.25),
        "tools + app lines 0.25 + hits 0.25, head start 0.2": ("purpose, things", 0.25, 0.25, 0.2),
        "the same, keywords also see the things": ("purpose, things", 0.25, 0.25, 0.1, "things"),
        "the same, by meaning alone": ("purpose, things", 0.25, 0.25, 0.1, "none"),
    }
    for label, design in designs.items():
        rows = run(*design)
        kinds = {kind: [m["complete"] for r, m in rows if r.kind == kind] for kind in ("several", "follow_up")}
        print(
            f"{label:<58}"
            + "".join(f"{sum(m[key] for _, m in rows) / len(rows):>10.1%}" for key in keys)
            + "".join(f"{int(sum(v)):>7}/{len(v)}" for v in kinds.values()),
            flush=True,
        )

    rows = [(r, m) for r, m in run("purpose, things", 0.25, 0.25) if not m["complete"]]
    print(f"\nThe {len(rows)} requests the chosen design (app lines 0.25, hits 0.25) misses:")
    print("  right apps among the first three: " + str(int(sum(m["app in 3"] for _, m in rows))))
    for limit in (10, 20):
        print(f"  the last needed tool is among the first {limit}: " + str(sum(m["place"] < limit for _, m in rows)))
    print("  it is among the first 5 of its own apps' tools: " + str(sum(m["place in its apps"] < 5 for _, m in rows)))
    by_kind: dict[str, int] = {}
    for r, _ in rows:
        by_kind[r.kind] = by_kind.get(r.kind, 0) + 1
    print("  by kind: " + ", ".join(f"{kind} {n}" for kind, n in sorted(by_kind.items(), key=lambda x: -x[1])))


if __name__ == "__main__":
    main()
