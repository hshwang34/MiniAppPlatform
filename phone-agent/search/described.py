"""
Search by meaning over the written texts of a tool, without example requests (the test set's default since 334e226).

What is embedded, all as documents:
- for a tool: its title with what it does, when it is for, and its tags in one line. Three vectors. The tool counts
  with the closest one. What it is not for is left out.
- for an app: its name and purpose.
- a tool without written texts (an attacker's): its title and description, and each of its example requests.

With [examples], each example request of a tool is a vector too, embedded as a request because it is compared with
requests. The tool then counts with the closest of all its vectors, or, with [ask_share], with that share of its
closest example and the rest of its closest written text.

A tool's score is its closest vector plus [app_share] of its app's purpose. The app of the turn before gets a head
start. The earlier message is not added to the request.
"""

import numpy as np

from by_meaning import Embedder
from cards import Card
from ranking import Asked, Hit


def texts_of(card: Card) -> list[str]:
    title = card.parts["title"][-1]
    if card.phrases(("does",)):
        return [f"{title}. {card.parts['does'][0]}", *card.phrases(("when",)), ", ".join(card.phrases(("tags",)))]
    return [f"{title}. {' '.join(card.phrases(('description',)))}"]


def _length_one(vectors: np.ndarray) -> np.ndarray:
    return vectors / np.linalg.norm(vectors, axis=-1, keepdims=True)


def _closeness(vectors: np.ndarray, wanted: np.ndarray) -> np.ndarray:
    """
    Row by row and not with `@`, which may work out some rows in another way. On some processors two equal texts then
    differ in the last digit, and their names no longer decide which comes first.
    """
    return (vectors * wanted).sum(axis=1)


class ByDescribed:
    """
    :param app_share: how much the app's purpose counts, against 1 for the tool's own closest text.
    :param head_start: what the app of the turn before gets, as a share of the best score. Its last tool gets twice.
    :param request_average: for a model whose vectors share a large part (LFM2.5): the average vector of some
        requests, which is taken away from every request. The average of the documents is taken away from them.
    """

    def __init__(
        self,
        cards: dict[str, Card],
        embedder: Embedder,
        *,
        app_share: float = 0.25,
        head_start: float = 0.1,
        request_average: np.ndarray | None = None,
        examples: bool = False,
        ask_share: float | None = None,
    ):
        self.embedder, self.app_share, self.head_start = embedder, app_share, head_start
        self.tools = list(cards)
        self.place = {name: i for i, name in enumerate(self.tools)}
        apps = sorted({card.app for card in cards.values()})
        about = {
            card.app: f"{card.parts['app'][0]}. {' '.join(card.phrases(('about',)))}".strip() for card in cards.values()
        }
        self.app_of = np.array([apps.index(cards[name].app) for name in self.tools])
        self.texts, owner, asks, asker = [], [], [], []
        for i, name in enumerate(self.tools):
            for text in texts_of(cards[name]):
                self.texts.append(text)
                owner.append(i)
            # An attacker's tool has no written texts, so its example requests always count.
            for ask in cards[name].phrases(("asks",)) if examples or not cards[name].phrases(("does",)) else []:
                asks.append(ask)
                asker.append(i)
        self.vectors = np.stack(embedder.embed(self.texts))
        self.ask_vectors = np.stack(embedder.embed(asks, "query")) if asks else np.zeros((0, self.vectors.shape[1]))
        self.written, self.ask_share = len(self.texts), ask_share
        self.texts, self.owner = self.texts + asks, np.array(owner + asker)
        self.apps = np.stack(embedder.embed([about[app] for app in apps]))
        self.request_average = request_average
        if request_average is not None:
            documents = np.concatenate([self.vectors, self.apps]).mean(axis=0)
            self.vectors, self.apps = _length_one(self.vectors - documents), _length_one(self.apps - documents)
            if len(self.ask_vectors):
                self.ask_vectors = _length_one(self.ask_vectors - request_average)
        self.vectors = np.concatenate([self.vectors, self.ask_vectors])

    def count(self) -> int:
        return len(self.texts) + len(self.apps)

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        wanted = self.embedder.embed([asked.said], "query")[0]
        if self.request_average is not None:
            wanted = _length_one(wanted - self.request_average)
        close = _closeness(self.vectors, wanted)
        best = np.full(len(self.tools), -np.inf)
        np.maximum.at(best, self.owner, close)
        if self.ask_share is not None:
            text, ask = np.full(len(self.tools), -np.inf), np.full(len(self.tools), -np.inf)
            np.maximum.at(text, self.owner[: self.written], close[: self.written])
            np.maximum.at(ask, self.owner[self.written :], close[self.written :])
            mixed = self.ask_share * ask + (1 - self.ask_share) * text
            best = np.where(np.isinf(ask), text, mixed)
        by_app = _closeness(self.apps, wanted)[self.app_of]
        score = (best + self.app_share * by_app) / (1 + self.app_share)
        allowed = np.array([name in among for name in self.tools])
        if not allowed.any():
            return []
        top = float(score[allowed].max())
        extra = np.zeros(len(self.tools))
        for back, used in enumerate(asked.called_before()):
            if used in self.place:
                share = self.head_start * 0.5**back * top
                extra[self.app_of == self.app_of[self.place[used]]] += share
                extra[self.place[used]] += share
        which: dict[int, str] = {}
        for j in np.argsort(-close)[:300]:  # the text behind each of the best tools, for the record
            which.setdefault(int(self.owner[j]), self.texts[j])
        hits = []
        for i in np.flatnonzero(allowed):
            why = [
                f"“{which[i][:60]}” {best[i]:.2f}" if i in which else f"closest text {best[i]:.2f}",
                f"app {by_app[i]:.2f}",
            ]
            if extra[i]:
                why.append(f"app of the last turn +{extra[i]:.2f}")
            hits.append(Hit(self.tools[i], float(score[i] + extra[i]), why))
        hits.sort(key=lambda hit: (-hit.score, hit.tool))
        return hits
