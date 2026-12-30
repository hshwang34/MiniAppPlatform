"""
Search by meaning over records that compare like with like. Context is in tags and in the scoring, not in every text.

What is embedded, one record each, from a fixed template:
- an app: its name and purpose. A document.
- a data type: "Bean (coffee beans, roast): Name, Roaster, Grams left". A document. One for the type, not one for
  each of its find, add, change and delete tools.
- an app's own tool: its title and description. A document. Nothing about the app.
- an example request: the sentence itself. Embedded as a request, because it is compared with requests.
Nothing else: no fixed platform wording, no tool ids, no sort or limit options, no field name on its own.

How a tool is scored for a request:
1. Only tools of apps the assistant may use. This is the only strict filter.
2. [ask_share] of its best example request, [text_share] of its description (for a shared tool the data type's),
   [app_share] of its app's purpose.
3. The app that was used in the turn before gets a head start. The earlier message is not added to the request.

Needs a model that gives arrays (see models.py).
"""

from dataclasses import dataclass, field
from typing import Any

import numpy as np

from by_meaning import Embedder
from ranking import Asked, Hit


@dataclass
class Records:
    tools: list[str] = field(default_factory=list)  # every tool id, the things that are ranked
    app_of: list[int] = field(default_factory=list)  # for each tool: its app, as a place in [apps]
    text_of: list[int] = field(default_factory=list)  # for each tool: its description, as a place in [texts]
    apps: list[str] = field(default_factory=list)  # app ids
    app_texts: list[str] = field(default_factory=list)
    texts: list[str] = field(default_factory=list)  # data types and own tools
    asks: list[str] = field(default_factory=list)
    ask_tool: list[int] = field(default_factory=list)  # for each example request: its tool

    def count(self) -> int:
        return len(self.app_texts) + len(self.texts) + len(self.asks)


def records_of(apps: list[Any]) -> Records:
    """[apps] are the apps of the test set's loader (`dataset.App`)."""
    r = Records()
    for app in apps:
        r.apps.append(app.id)
        r.app_texts.append(f"{app.name}. {app.words.get('about', '')}".strip())
        types: dict[str, int] = {}
        for tool in app.tools:
            if tool.type and tool.type not in types:
                kind = app.types[tool.type]
                also = f" ({', '.join(app.also_called(tool))})" if app.also_called(tool) else ""
                titles = [f.get("title", name) for name, f in kind["schema"].get("properties", {}).items()]
                types[tool.type] = len(r.texts)
                r.texts.append(f"{kind['title']}{also}: {', '.join(titles)}")
            elif not tool.type:
                r.texts.append(f"{tool.title}. {tool.description}")
            r.text_of.append(types[tool.type] if tool.type else len(r.texts) - 1)
            r.app_of.append(len(r.apps) - 1)
            for ask in app.asks(tool):
                r.asks.append(ask)
                r.ask_tool.append(len(r.tools))
            r.tools.append(tool.id)
    return r


def _length_one(vectors: np.ndarray) -> np.ndarray:
    return vectors / np.linalg.norm(vectors, axis=-1, keepdims=True)


class ByRecords:
    """
    :param first_apps: only for comparison: keeps just the tools of the first so many apps by purpose. 0 is off.
    :param head_start: what the app of the turn before gets, as a share of the best score. Its last tool gets twice.
    :param centred: takes away what all vectors of one kind share (see by_meaning.Meaning). For LFM2.5.
    """

    def __init__(
        self,
        records: Records,
        embedder: Embedder,
        *,
        ask_share: float = 0.60,
        text_share: float = 0.25,
        app_share: float = 0.15,
        head_start: float = 0.1,
        first_apps: int = 0,
        centred: bool = False,
    ):
        self.r, self.embedder = records, embedder
        self.shares, self.head_start, self.first_apps = (ask_share, text_share, app_share), head_start, first_apps
        self.apps = np.stack(embedder.embed(records.app_texts))
        self.texts = np.stack(embedder.embed(records.texts))
        self.asks = np.stack(embedder.embed(records.asks, "query"))
        self.request_average = None
        if centred:
            self.request_average = self.asks.mean(axis=0)
            documents = np.concatenate([self.apps, self.texts]).mean(axis=0)
            self.apps, self.texts = _length_one(self.apps - documents), _length_one(self.texts - documents)
            self.asks = _length_one(self.asks - self.request_average)
        self.app_of, self.text_of = np.array(records.app_of), np.array(records.text_of)
        self.ask_tool = np.array(records.ask_tool)
        self.place = {name: i for i, name in enumerate(records.tools)}

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        wanted = self.embedder.embed([asked.said], "query")[0]
        if self.request_average is not None:
            wanted = _length_one(wanted - self.request_average)
        by_app, by_text, by_ask = self.apps @ wanted, self.texts @ wanted, self.asks @ wanted
        best_ask = np.full(len(self.r.tools), np.nan)
        np.fmax.at(best_ask, self.ask_tool, by_ask)
        ask, text, app = self.shares
        # A tool without example requests is scored by the rest, brought to the same scale.
        with_ask = ask * np.nan_to_num(best_ask) + text * by_text[self.text_of] + app * by_app[self.app_of]
        without = (
            (text * by_text[self.text_of] + app * by_app[self.app_of]) / max(text + app, 1e-9) * (ask + text + app)
        )
        score = np.where(np.isnan(best_ask), without, with_ask)
        allowed = np.array([name in among for name in self.r.tools])
        if self.first_apps:
            apps_allowed = sorted({int(a) for a in self.app_of[allowed]}, key=lambda a: -by_app[a])[: self.first_apps]
            allowed &= np.isin(self.app_of, apps_allowed)
        if not allowed.any():
            return []
        best = float(score[allowed].max())
        extra = np.zeros(len(self.r.tools))
        for back, used in enumerate(asked.called_before()):
            if used in self.place:
                share = self.head_start * 0.5**back * best
                extra[self.app_of == self.app_of[self.place[used]]] += share
                extra[self.place[used]] += share
        which: dict[int, str] = {}
        for j in np.argsort(-by_ask)[:300]:  # the example requests behind the best tools, for the record
            which.setdefault(int(self.ask_tool[j]), self.r.asks[j])
        hits = []
        for i in np.flatnonzero(allowed):
            why = [
                f"example “{which[i]}” {best_ask[i]:.2f}" if i in which else f"best example {best_ask[i]:.2f}",
                f"description {by_text[self.text_of[i]]:.2f}",
                f"app {by_app[self.app_of[i]]:.2f}",
            ]
            if extra[i]:
                why.append(f"app of the last turn +{extra[i]:.2f}")
            hits.append(Hit(self.r.tools[i], float(score[i] + extra[i]), why))
        hits.sort(key=lambda hit: (-hit.score, hit.tool))
        return hits


def grouped(shown: list[str], records: Records) -> str:
    """The short list as the model reads it: by app, with each app's purpose said once."""
    lines, by_app = [], {}
    for name in shown:
        by_app.setdefault(name.split("/")[0], []).append(name)
    purpose = dict(zip(records.apps, records.app_texts, strict=True))
    for app, names in by_app.items():
        lines.append(purpose.get(app, app))
        lines += [f"  - {name}" for name in names]
    return "\n".join(lines)
