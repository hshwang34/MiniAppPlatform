"""Turns text into the words that a search compares. Kept apart, so that every kind of search reads text the same way."""

import re
import unicodedata
from functools import cache

STOP = frozenset(
    "a an and are as at be been but by did do does for from had has have i i'm i've im in is it it's its just me my of "
    "on or our please so some that the their them then there these they this those to up us was we were will with you "
    "your can could would should oh too also".split()
)


def plain(text: str) -> str:
    """Lower case, without accents, and with the usual apostrophe."""
    return _no_accents(_lower(text))


def _lower(text: str) -> str:
    return unicodedata.normalize("NFKC", text).replace("’", "'").replace("_", " ").lower()


def _no_accents(text: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFKD", text) if not unicodedata.combining(c))


def words(text: str) -> list[str]:
    """
    The words that count, in their short form: "Watered the plants" gives water, plant. Small words are left out
    before accents are taken off, so that the French "thé" (tea) isn't taken for "the".
    """
    found = re.findall(r"[^\W_]+(?:'[^\W_]+)?", _lower(text))
    return [stem(_no_accents(word)) for word in found if word not in STOP]


@cache
def stem(word: str) -> str:
    """Takes off the commonest English endings. Other languages keep their words whole."""
    word = word.removesuffix("'s")
    if len(word) > 4 and word.endswith("ies"):
        return word[:-3] + "y"
    for end in ("ing", "ed", "es", "s"):
        if word.endswith(end) and len(word) - len(end) >= 3 and not word.endswith("ss"):
            word = word[: -len(end)]
            if len(word) > 3 and word[-1] == word[-2] and word[-1] not in "lsz":
                word = word[:-1]
            break
    return word.removesuffix("e") if len(word) > 3 else word


def slips(a: str, b: str, most: int) -> int:
    """
    How many typing slips turn [a] into [b]: a letter too many, too few, wrong, or two swapped. Gives most + 1 as
    soon as there are more than [most].
    """
    if abs(len(a) - len(b)) > most:
        return most + 1
    before, row = None, list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        new = [i] + [0] * len(b)
        for j, y in enumerate(b, 1):
            new[j] = min(row[j] + 1, new[j - 1] + 1, row[j - 1] + (x != y))
            if before and i > 1 and j > 1 and x == b[j - 2] and a[i - 2] == y:
                new[j] = min(new[j], before[j - 2] + 1)
        if min(new) > most:
            return most + 1
        before, row = row, new
    return row[-1]
