"""
When the person names an app, only that app's tools are searched.

A name counts when the request holds it exactly, as whole words. Capitals don't matter for a name of two or more
words. A one-word name needs its capitals, because "notes" or "pulse" are ordinary words too. When one name is inside
another ("Bean Notes" in "Bean Notes Plus"), only the longest counts. Several names keep the tools of all of them.

An app chooses its own name, so one called "Add a" or "I went" could catch every request. A name of everyday words needs
its capitals too, and one of them must be there only because it is a name: not "I", and not the first word of a sentence.
"""

import re

from cards import Card
from ranking import Asked, Hit, Search


EVERYDAY = set(
    (
        "a about add after again all also am an and another any are as at back be been before big but by can "
        "change could day days delete did do does done down drop eat edit find finish first for from get give go "
        "going good got had has have he help her here him his home how i i'd i'll i'm i've if in into is it it's "
        "its just last let let's like list log long look made make many me more much my new next no not note now "
        "of off oh ok okay old on one open or our out over please put record remember remove save saved say see "
        "set she show so some start started stop take tell that that's the their them then there these they thing "
        "things think this time to today tomorrow tonight too took track two until up update us use want was we "
        "week went were what when where which who why will with work would write yes yesterday you your "
    ).split()
)
WORD = re.compile(r"[^\W_]+(?:['’][^\W_]+)*")


def everyday(name: str) -> bool:
    return all(w.isdigit() or w.lower().replace("’", "'") in EVERYDAY for w in WORD.findall(name))


def shows_a_name(said: str, start: int, end: int) -> bool:
    """A capital that is neither "I" nor the first letter of a sentence."""
    for word in WORD.finditer(said, start, end):
        before = said[: word.start()].rstrip(" \t\"'“‘«(")
        starts = not before or before[-1] in ".!?:;…\n-–—"
        if word[0][0].isupper() and not re.fullmatch(r"I(['’]\w+)?", word[0]) and not starts:
            return any(c.islower() for c in said)
    return False


def named_apps(said: str, names: dict[str, str]) -> set[str]:
    """[names] gives each app id its name. Returns the ids of the apps that [said] names."""
    found: list[tuple[int, int, str]] = []
    for app, name in names.items():
        if sum(c.isalnum() for c in name) < 2:
            continue
        common = everyday(name)
        several = len(name.split()) > 1 and not common
        pattern = r"(?<!\w)" + r"\s+".join(map(re.escape, name.split())) + r"(?!\w)"
        found += [
            (m.start(), m.end(), app)
            for m in re.finditer(pattern, said, re.I if several else 0)
            if not common or shows_a_name(said, m.start(), m.end())
        ]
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
