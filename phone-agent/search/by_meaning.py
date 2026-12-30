"""
Search by closeness of meaning. Every phrase of a card becomes a list of numbers (an embedding), and so does the
request. A tool scores by its closest phrase, so one good example phrase is enough to find it.

The model that makes the numbers is behind [Embedder], so it can be changed. The real models are in `models.py`:
- [LetterPieces] needs no download. It compares pieces of words, so it survives typing slips ("cofee"), but it knows
  nothing about meaning ("espresso" is not near "coffee"). It is here to test the plumbing and as a comparison.
"""

import math
import zlib
from collections import Counter
from typing import Any, Protocol

from cards import PARTS, Card
from ranking import Asked, Hit, best_first
from text import plain

# One sentence for the tool and one entry for each example request. Measured: better than every part on its own.
WHOLE = ("summary", "asks")
Vector = Any  # a dict of piece to weight, or a list or array of numbers


class Embedder(Protocol):
    def embed(self, phrases: list[str], kind: str = "document") -> list[Vector]:
        """[kind] is `document` for the phrases of a card and `query` for what the person said."""
        ...


class LetterPieces:
    """Counts the pieces of three letters in each word. Not a model, and not about meaning."""

    def embed(self, phrases: list[str], kind: str = "document") -> list[Vector]:
        return [self._one(phrase) for phrase in phrases]

    @staticmethod
    def _one(phrase: str) -> Vector:
        pieces: Counter[int] = Counter()
        for word in plain(phrase).split():
            padded = f"^{word}$"
            for i in range(len(padded) - 2):
                pieces[zlib.crc32(padded[i : i + 3].encode())] += 1
        length = math.sqrt(sum(n * n for n in pieces.values())) or 1.0
        return {piece: n / length for piece, n in pieces.items()}


def closeness(a: Vector, b: Vector) -> float:
    """Both have length 1, so this is the cosine: 1 for the same direction, 0 for nothing in common."""
    if isinstance(a, dict) and isinstance(b, dict):
        small, large = (a, b) if len(a) < len(b) else (b, a)
        return sum(value * large.get(key, 0.0) for key, value in small.items())
    return float(sum(x * y for x, y in zip(a, b, strict=True))) if isinstance(a, list) else float(a @ b)


class Meaning:
    """
    :param turns: how many earlier turns of the person are put in front of what they said now.
    :param centred: takes away what all vectors of a model have in common, which can hide the real differences
        (with LFM2.5 two unrelated cards are 0.34 close on average, with MiniLM 0.09). The cards lose the average of
        the cards. A request loses the average of the cards' example requests, embedded the way a request is, so that
        nothing is learned from the requests that are searched for. Needs a model that gives arrays.
    """

    def __init__(self, cards: dict[str, Card], embedder: Embedder, parts: tuple[str, ...] = WHOLE, turns: int = 0,
                 centred: bool = False):
        self.embedder, self.turns = embedder, turns
        self.phrases: list[tuple[str, str]] = [
            (name, p) for name, card in cards.items() for p in card.phrases(parts if "summary" in card.parts else PARTS)
        ]
        self.vectors = embedder.embed([phrase for _, phrase in self.phrases])
        # With a real model the vectors are arrays, and one multiplication compares the request with every phrase.
        self.matrix = None if isinstance(self.vectors[0], dict) else _stack(self.vectors)
        self.request_average = None
        if centred:
            examples = sorted({ask for card in cards.values() for ask in card.parts.get("asks", []) if ask})
            self.request_average = _stack(embedder.embed(examples, "query")).mean(axis=0)
            self.matrix = _length_one(self.matrix - self.matrix.mean(axis=0))

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        said = " ".join([*reversed(asked.said_before()[: self.turns]), asked.said])
        wanted = self.embedder.embed([said], "query")[0]
        if self.request_average is not None:
            wanted = _length_one(wanted - self.request_average)
        if self.matrix is None:
            near_all = [closeness(wanted, vector) for vector in self.vectors]
        else:
            # Rounded, so that equal phrases are equally close on every processor and the names decide their order.
            near_all = (self.matrix @ wanted).round(6).tolist()
        hits: dict[str, Hit] = {}
        for (name, phrase), near in zip(self.phrases, near_all, strict=True):
            if name in among and near > 0 and (name not in hits or near > hits[name].score):
                hits[name] = Hit(name, near, [f"closest phrase: “{phrase}” {near:.2f}"])
        return best_first(list(hits.values()))


def _stack(vectors: list[Any]) -> Any:
    import numpy

    return numpy.stack(vectors)


def _length_one(vectors: Any) -> Any:
    import numpy

    return vectors / numpy.linalg.norm(vectors, axis=-1, keepdims=True)
