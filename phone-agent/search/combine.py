"""
Combines several searches into one ranking (reciprocal rank fusion). Only the places count, not the scores, because
the scores of a word search and of a meaning search can't be compared. A tool that is high in both lists wins.
"""

from ranking import Asked, Hit, Search, best_first

K = 60  # the usual value. A smaller one lets the first places of each search count more.


class Combined:
    def __init__(self, searches: dict[str, Search], weights: dict[str, float] | None = None, k: int = K):
        self.searches, self.weights, self.k = searches, weights or {}, k

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        hits: dict[str, Hit] = {}
        for label, search in self.searches.items():
            for place, found in enumerate(search(asked, among), 1):
                points = self.weights.get(label, 1.0) / (self.k + place)
                hit = hits.setdefault(found.tool, Hit(found.tool, 0.0))
                hit.score += points
                hit.why.append(f"{label}: place {place}")
        return best_first(list(hits.values()))
