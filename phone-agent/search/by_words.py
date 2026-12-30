"""
Ranked keyword search (BM25). A tool scores for each word it shares with the request. Rare words count more than
common ones, and a word counts more in some parts of the card than in others.

Options, each of which can be switched off to measure what it adds:
- [weights]: how much a word counts in each part of the card. A part with weight 0 isn't searched.
- [typos]: a word that no card has may stand for a card's word that is one or two typing slips away.
"""

import math
from collections import Counter, defaultdict

from cards import PARTS, Card
from ranking import Asked, Hit, best_first
from text import slips, words

K1, B = 1.2, 0.75
EVEN = dict.fromkeys(PARTS, 1.0)
TYPO_WORTH = 0.6  # a word found through a typing slip counts less than the word itself


class Keyword:
    def __init__(self, cards: dict[str, Card], weights: dict[str, float] = EVEN, typos: bool = False):
        self.typos = typos
        self.counts: dict[str, Counter[str]] = {}
        for name, card in cards.items():
            count: Counter[str] = Counter()
            # A card that has none of the searched texts of its own, as an attacker's, is searched with all it has.
            written = any(card.phrases((part,)) for part in weights if part in ("does", "description"))
            for part, weight in (weights if written else EVEN).items():
                for word in words(" ".join(card.parts.get(part, []))):
                    count[word] += weight
            self.counts[name] = count
        self.lengths = {name: sum(count.values()) for name, count in self.counts.items()}
        self.having: dict[str, list[str]] = defaultdict(list)
        for name, count in self.counts.items():
            for word in count:
                self.having[word].append(name)

    def _stands_for(self, word: str) -> list[str]:
        """The card words that [word] is probably a typing slip of. Short words are too easily confused."""
        if not self.typos or word in self.having or len(word) < 4:
            return []
        most = 1 if len(word) < 8 else 2
        near = [(slips(word, known, most), known) for known in self.having if known[0] == word[0] or most == 2]
        closest = min((d for d, _ in near), default=most + 1)
        return [known for d, known in near if d == closest] if closest <= most else []

    def scores(self, wanted: dict[str, float], among: set[str]) -> list[Hit]:
        """[wanted] gives each word of the request and how much it counts."""
        average = sum(self.lengths[name] for name in among) / max(len(among), 1) or 1.0
        hits: dict[str, Hit] = {}
        for word, worth in wanted.items():
            for known, factor in (
                [(word, 1.0)] if word in self.having else [(k, TYPO_WORTH) for k in self._stands_for(word)]
            ):
                having = [name for name in self.having[known] if name in among]
                rarity = math.log(1 + (len(among) - len(having) + 0.5) / (len(having) + 0.5))
                for name in having:
                    count = self.counts[name][known]
                    points = (
                        worth
                        * factor
                        * rarity
                        * count
                        * (K1 + 1)
                        / (count + K1 * (1 - B + B * self.lengths[name] / average))
                    )
                    hit = hits.setdefault(name, Hit(name, 0.0))
                    hit.score += points
                    hit.why.append(f"{known}{'' if known == word else f' (for {word})'} +{points:.2f}")
        return best_first(list(hits.values()))

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        return self.scores(dict(Counter(words(asked.said))), among)
