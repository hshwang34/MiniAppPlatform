"""
When the person names an app, only that app's tools are searched.

A name counts when the request holds it exactly, as whole words. Capitals don't matter for a name of two or more
words. A one-word name needs its capitals, because "notes" or "pulse" are ordinary words too. When one name is inside
another ("Bean Notes" in "Bean Notes Plus"), only the longest counts. Several names keep the tools of all of them.
"""

import re

from cards import Card
from ranking import Asked, Hit, Search


def named_apps(said: str, names: dict[str, str]) -> set[str]:
    """[names] gives each app id its name. Returns the ids of the apps that [said] names."""
    found: list[tuple[int, int, str]] = []
    for app, name in names.items():
        if not name.strip():
            continue
        several = len(name.split()) > 1
        pattern = r"(?<!\w)" + r"\s+".join(map(re.escape, name.split())) + r"(?!\w)"
        found += [(m.start(), m.end(), app) for m in re.finditer(pattern, said, re.I if several else 0)]
    inside = lambda a, b: b[0] <= a[0] and a[1] <= b[1] and (a[1] - a[0]) < (b[1] - b[0])  # noqa: E731
    return {one[2] for one in found if not any(inside(one, other) for other in found)}


class NamedFirst:
    """Narrows a search to the apps that the request names. Without a name the search is unchanged."""

    def __init__(self, search: Search, cards: dict[str, Card]):
        self.search, self.cards = search, cards

    def __call__(self, asked: Asked, among: set[str]) -> list[Hit]:
        names = {self.cards[tool].app: self.cards[tool].parts["app"][0] for tool in among if tool in self.cards}
        apps = named_apps(asked.said, names)
        if apps:
            among = {tool for tool in among if tool in self.cards and self.cards[tool].app in apps}
        hits = self.search(asked, among)
        for hit in hits if apps else []:
            hit.why.append("its app is named")
        return hits
