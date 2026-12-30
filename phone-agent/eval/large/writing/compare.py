"""
Which way of writing an app's search texts helps a person's request find the right tool?

The requests stay as they are. The texts of the apps in `v1/` are swapped, one part at a time, for texts that were
written by the rules in `brief-v1.md` by writers who had not seen the requests. Development part only.

    python3 writing/compare.py                 keyword search only
    MINIAPP_SEARCH=<folder of phone-agent/search> <its .venv>/bin/python writing/compare.py
                                               also search by meaning (MiniLM) and the two joined

"Rewritten" are the requests whose apps got new texts. "Others" are the requests of the remaining development
apps: if a way of writing only steals requests from the neighbours, it shows there. With `--alone` the rewritten apps
are the only ones on the phone, so every app is written the same way, and only the recipes given as arguments are
measured (`--no-examples`: against the test set's texts without example requests; `--measures`: also recall,
precision, F1, nDCG and MRR of the five shown), such as  eight=asks:new  or  two=asks:new,forms:direct+casual  or  five=asks:new,count:5.
"""

import json
import math
import os
import sys
from dataclasses import dataclass, field
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import dataset  # noqa: E402
import score  # noqa: E402
from search import Search  # noqa: E402

SHOWN = 5
FORMS = ("direct", "casual", "question", "indirect", "short")
KINDS = ("plain", "reworded", "vague", "several", "follow_up", "likelier", "typos", "mixed_language")


@dataclass(frozen=True)
class Recipe:
    """Which text each part of a rewritten app uses. "now" is what the test set has."""

    about: str = "now"  # now, plain, when, both
    types: str = "now"  # now, new (the sentence for a data type and its other names)
    tools: str = "now"  # now, plain, full (the description of an app's own tool)
    asks: str = "now"  # now, new, both, none (no example requests for any app)
    count: int = 8  # how many of the new example requests, in the brief's order
    forms: tuple[str, ...] = FORMS
    fields: tuple[
        str, ...
    ] = ()  # of `../described/`: does, when, not_for, tags. They replace the description, for every tool.
    split: bool = False  # each field is a vector of its own and the closest counts; otherwise one text
    titled: bool = False  # the app's name in front of each description
    shares: tuple[float, float, float] = (0.60, 0.25, 0.15)  # best example, description, the app's purpose


@dataclass
class Card:
    tool: str
    app: str
    app_text: str  # name and purpose
    text: str  # the description: of the own tool, or of the data type
    texts: list[str]  # the same as the search by meaning gets it: one vector for each entry
    words: list[str]  # name, title, fields and choices, for the keyword search only
    asks: list[str] = field(default_factory=list)


def new_texts() -> dict[str, dict]:
    return {path.stem: json.loads(path.read_text()) for path in sorted((HERE / "v1").glob("*.json"))}


def field_texts() -> dict[str, dict]:
    """The four fields of each app, which are now the test set's own texts in `described/`."""
    return {app.id: app.described for app in dataset.apps().values() if app.described}


def cards(recipe: Recipe, new: dict[str, dict]) -> list[Card]:
    out = []
    four = field_texts() if recipe.fields else {}
    for app in (dataset.apps() | dataset.attackers()).values():
        mine = new.get(app.id)
        about = app.words.get("about", "")
        if mine and recipe.about != "now":
            about = {
                "plain": mine["about"]["plain"],
                "when": mine["about"]["when"],
                "both": f"{mine['about']['plain']} {mine['about']['when']}",
            }[recipe.about]
        for tool in app.tools:
            words = [tool.name.replace("-", " ").replace("_", " "), tool.title]
            seen: set[str] = set()
            for name, spec in tool.fields.items():
                if name.startswith("_") or name.partition("-")[0] in seen:
                    continue
                seen.add(name)
                words += [spec.get("title", name), *map(str, spec.get("enum", []))]
            asks = list(app.asks(tool))
            action = tool.name.partition("-")[0]
            if tool.type:
                kind = app.types[tool.type]
                written = (mine or {}).get("types", {}).get(tool.type)
                if written and recipe.types == "new":
                    text = f"{written['holds']} Also called: {', '.join(written['alsoCalled'])}."
                else:
                    also = f" ({', '.join(app.also_called(tool))})" if app.also_called(tool) else ""
                    titles = [f.get("title", n) for n, f in kind["schema"].get("properties", {}).items()]
                    text = f"{kind['title']}{also}: {', '.join(titles)}"
                fresh = (written or {}).get("asks", {}).get(action, [])
            else:
                written = (mine or {}).get("tools", {}).get(tool.name)
                text = f"{tool.title}. {tool.description}"
                if written and recipe.tools != "now":
                    text = f"{tool.title}. {written[recipe.tools]}"
                fresh = (written or {}).get("asks", [])
            if mine and recipe.asks != "now":
                chosen = [a["text"] for a in fresh[: recipe.count] if a["form"] in recipe.forms]
                asks = chosen if recipe.asks == "new" else asks + chosen
            texts = [text]
            entry = four.get(app.id)
            if entry:
                entry = entry["types"][tool.type][action] if tool.type else entry["tools"][tool.name]
                texts = [", ".join(entry[f]) if f == "tags" else entry[f] for f in recipe.fields]
                texts = [f"{tool.title}. {texts[0]}", *texts[1:]]
                text = " ".join(texts)
                texts = texts if recipe.split else [text]
            if recipe.titled:
                texts = [f"{app.name}: {t}" for t in texts]
            out.append(
                Card(tool.id, app.id, f"{app.name}. {about}", text, texts, words, [] if recipe.asks == "none" else asks)
            )
    return out


def said_with_last_turn(request: dataset.Request) -> str:
    return " ".join([*(turn["person"] for turn in request.before if "person" in turn), request.said][-2:])


ONLY: set[str] = set()  # with --alone: the rewritten apps are the only ones on the phone, so all are written alike


def allowed(request: dataset.Request) -> set[str]:
    return {
        tool.id
        for app in dataset.on_phone(request)
        if not ONLY or app.id in ONLY or app.id in request.attackers
        for tool in app.tools
    }


def by_words(deck: list[Card]):
    index = Search({c.tool: " ".join([c.app_text, *c.words, c.text, *c.asks]) for c in deck})
    return lambda request: index.ranked(said_with_last_turn(request), allowed(request))


def by_meaning(deck: list[Card], model, shares=(0.60, 0.25, 0.15), head_start=0.1):
    """Best example request, the description and the app's purpose, as in the record design of the search."""
    import numpy as np

    apps = sorted({c.app_text for c in deck})
    pairs = [(i, text) for i, c in enumerate(deck) for text in c.texts]
    app_vectors, text_vectors = np.stack(model.embed(apps)), np.stack(model.embed([text for _, text in pairs]))
    app_at, text_tool = {t: i for i, t in enumerate(apps)}, np.array([i for i, _ in pairs])
    flat = [(i, ask) for i, c in enumerate(deck) for ask in c.asks]
    ask_vectors = (
        np.stack(model.embed([ask for _, ask in flat], "query")) if flat else np.zeros((0, app_vectors.shape[1]))
    )
    ask_tool = np.array([i for i, _ in flat], dtype=int)
    app_of = np.array([app_at[c.app_text] for c in deck])
    names = [c.tool for c in deck]
    place = {name: i for i, name in enumerate(names)}
    app_name = np.array([c.app for c in deck])

    def ranked(request: dataset.Request) -> list[str]:
        wanted = model.embed([request.said], "query")[0]
        best = np.full(len(deck), np.nan)
        np.fmax.at(best, ask_tool, ask_vectors @ wanted)
        described = np.full(len(deck), -np.inf)
        np.fmax.at(described, text_tool, text_vectors @ wanted)
        rest = shares[1] * described + shares[2] * (app_vectors @ wanted)[app_of]
        total = np.where(
            np.isnan(best), rest / (shares[1] + shares[2]) * sum(shares), shares[0] * np.nan_to_num(best) + rest
        )
        ok = np.array([name in among for name in names]) if (among := allowed(request)) else np.zeros(len(deck), bool)
        top = float(total[ok].max())
        called = [turn["call"]["tool"] for turn in reversed(request.before) if "call" in turn]
        for back, used in enumerate(called):
            if used in place:
                share = head_start * 0.5**back * top
                total = total + share * (app_name == deck[place[used]].app)
                total[place[used]] += share
        order = np.argsort(-np.where(ok, total, -np.inf), kind="stable")
        return [names[i] for i in order if ok[i]]

    return ranked


def joined(*rankers, k: int = 10):
    def ranked(request: dataset.Request) -> list[str]:
        points: dict[str, float] = {}
        for ranker in rankers:
            for at, name in enumerate(ranker(request)):
                points[name] = points.get(name, 0.0) + 1 / (k + at)
        return sorted(points, key=lambda name: (-points[name], name))

    return ranked


def measures(ranked: list[str], needed: list[list[str]]) -> dict[str, float]:
    """Against the set of needed tools that the list serves best."""
    best: dict[str, float] = {}
    top = ranked[:SHOWN]
    for tools in needed:
        want = set(tools)
        hits = [name in want for name in top]
        recall, precision = sum(hits) / len(want), sum(hits) / SHOWN
        ideal = sum(1 / math.log2(i + 2) for i in range(min(len(want), SHOWN)))
        first = next((i for i, name in enumerate(ranked) if name in want), None)
        now = {
            "found": float(want <= set(top)),
            "recall": recall,
            "precision": precision,
            "F1": 2 * recall * precision / (recall + precision) if recall + precision else 0.0,
            "nDCG": sum(hit / math.log2(i + 2) for i, hit in enumerate(hits)) / ideal,
            "MRR": 1 / (first + 1) if first is not None else 0.0,
        }
        if not best or (now["recall"], now["nDCG"]) > (best["recall"], best["nDCG"]):
            best = now
    return best


def found(ranker, requests) -> dict[str, bool]:
    return {r.id: score.is_found(r, score.pack(ranker(r), SHOWN)) for r in requests}


def embedder():
    folder = os.environ.get("MINIAPP_SEARCH")
    if not folder:
        return None
    sys.path.insert(0, folder)
    import models

    models.CACHE = Path(os.environ.get("MINIAPP_VECTORS") or HERE / ".cache")  # never the search folder's own
    if not hasattr(models, "MiniLm"):  # the search later kept LFM2.5 only; these tables were made with MiniLM
        sys.exit("The search folder has no MiniLM any more. The search session measures by meaning now.")
    return models.MiniLm()


RECIPES: dict[str, Recipe] = {
    "as it is now": Recipe(),
    "purpose: plain sentence": Recipe(about="plain"),
    "purpose: 'use it when'": Recipe(about="when"),
    "purpose: both": Recipe(about="both"),
    "data type: sentence + more names": Recipe(types="new"),
    "own tool: plain sentence": Recipe(tools="plain"),
    "own tool: + use when / not for": Recipe(tools="full"),
    "examples: new, first 3": Recipe(asks="new", count=3),
    "examples: new, first 5": Recipe(asks="new", count=5),
    "examples: new, all 8": Recipe(asks="new", count=8),
    "examples: old 3 + new 8": Recipe(asks="both", count=8),
    **{
        f"examples: new 8 without {form}": Recipe(asks="new", forms=tuple(f for f in FORMS if f != form))
        for form in FORMS
    },
    **{f"examples: old 3 + new {form}": Recipe(asks="both", forms=(form,)) for form in FORMS},
}


def main() -> None:
    new = new_texts()
    requests = [r for r in dataset.requests("dev") if r.needed]
    groups = json.loads((HERE.parent / "groups.json").read_text())
    rewritten_groups = {name for name, group in groups.items() if set(group["apps"]) <= set(new)}
    target = [r for r in requests if r.group in rewritten_groups]
    others = [r for r in requests if r.group not in rewritten_groups]
    model = embedder()
    recipes = dict(RECIPES)
    if "--alone" in sys.argv:
        ONLY.update(new)
        recipes = {"as it is now": Recipe(asks="none") if "--no-examples" in sys.argv else Recipe()}
    for spec in (
        a for a in sys.argv[1:] if "=" in a
    ):  # extra recipes, such as  best=about:both,types:new,tools:plain,asks:both
        name, _, parts = spec.partition("=")
        chosen = dict(part.split(":") for part in parts.split(","))
        recipes[name] = Recipe(
            **{
                k: int(v)
                if k == "count"
                else tuple(v.split("+"))
                if k in ("forms", "fields")
                else tuple(float(x) for x in v.split("/"))
                if k == "shares"
                else v == "yes"
                if k in ("split", "titled")
                else v
                for k, v in chosen.items()
            }
        )
    print(
        f"{len(new)} apps rewritten. Rewritten: {len(target)} requests, others: {len(others)}. Share with every needed "
        f"tool among {SHOWN}."
    )
    ways = ["words"] + (["meaning", "joined"] if model else [])
    print(
        f"{'':<36}"
        + "".join(f"{way + ' rewr.':>16}{'others':>8}" for way in ways)
        + "   +/- against now (rewritten, last column's search)"
    )
    base: dict[str, dict[str, bool]] = {}
    for name, recipe in recipes.items():
        deck = cards(recipe, new)
        rankers = {"words": by_words(deck)}
        if model:
            rankers["meaning"] = by_meaning(deck, model, recipe.shares)
            rankers["joined"] = joined(rankers["words"], rankers["meaning"])
        line, last = f"{name:<36}", {}
        for way in ways:
            hit = found(rankers[way], requests)
            line += f"{sum(hit[r.id] for r in target) / len(target):>16.1%}{sum(hit[r.id] for r in others) / len(others):>8.1%}"
            last = hit
            base.setdefault(way, hit)
        gained = sum(last[r.id] and not base[ways[-1]][r.id] for r in target)
        lost = sum(base[ways[-1]][r.id] and not last[r.id] for r in target)
        kinds = " ".join(
            f"{k[:6]} {sum(last[r.id] for r in target if r.kind == k)}/{sum(r.kind == k for r in target)}"
            for k in KINDS
        )
        print(f"{line}   +{gained} -{lost}   {kinds}", flush=True)
        if "--measures" in sys.argv:
            all_ = [measures(rankers[ways[-1]](r), r.needed) for r in target]
            print(
                f"{'':<36}" + "  ".join(f"{key} {sum(m[key] for m in all_) / len(all_):.1%}" for key in all_[0]),
                flush=True,
            )


if __name__ == "__main__":
    main()
