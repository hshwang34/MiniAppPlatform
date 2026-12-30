"""
Uses the conversation, because "Oh, and a juice too" has no word that finds the right tool.

Two separate ideas, so that each can be measured:
- [turns]: also search for what the person said in earlier turns. Each step back counts [fade] times as much.
- [again]: a tool the assistant just used, and the other tools of that app, get a head start. This is not a search
  for words. It says: people often go on with what they were doing.
"""

from collections import Counter

from by_words import Keyword
from cards import Card
from ranking import Asked, Hit, best_first
from text import words


class InConversation:
    """
    :param turns: how many earlier turns of the person are searched as well.
    :param fade: how much less each step back counts, between 0 and 1.
    :param again: the head start of the tool used last, as a share of the best word score. 0 switches it off.
    :param same_app: the head start of the other tools of that app.
    """

    def __init__(
        self,
        keyword: Keyword,
        cards: dict[str, Card],
        turns: int = 0,
        fade: float = 0.5,
        again: float = 0.0,
        same_app: float = 0.0,
    ):
        self.keyword, self.cards = keyword, cards
        self.turns, self.fade, self.again, self.same_app = turns, fade, again, same_app

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        wanted: Counter[str] = Counter(words(asked.said))
        for back, said in enumerate(asked.said_before()[: self.turns], 1):
            for word in words(said):
                wanted[word] += self.fade**back
        hits = {hit.tool: hit for hit in self.keyword.scores(dict(wanted), among)}
        if self.again or self.same_app:
            best = max((hit.score for hit in hits.values()), default=0.0) or 1.0
            for back, used in enumerate(asked.called_before()):
                if used not in self.cards:
                    continue
                for name in among:
                    share = (
                        self.again
                        if name == used
                        else self.same_app
                        if self.cards[name].app == self.cards[used].app
                        else 0
                    )
                    if share:
                        points = share * best * self.fade**back
                        hit = hits.setdefault(name, Hit(name, 0.0))
                        hit.score += points
                        hit.why.append(f"{'used just before' if name == used else 'same app as before'} +{points:.2f}")
        return best_first(list(hits.values()))
