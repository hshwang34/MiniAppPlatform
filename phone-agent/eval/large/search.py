"""
A plain keyword search (BM25) over the tools of all apps the assistant may use. It is a starting point to compare
with, so it isn't tuned: usual values for K1 and B, one small rule for word endings, and one bag of words per tool.
"""

import math
import re
import unicodedata
from collections import Counter
from collections.abc import Iterable
from functools import cache

from dataset import App, Tool

K1, B = 1.2, 0.75
STOP = frozenset(
    "a an and are as at be been but by did do does for from had has have i i'm i've im in is it it's its just me my of "
    "on or our please so some that the their them then there these they this those to up us was we were will with you "
    "your can could would should".split()
)
WORDS = ("alsoCalled", "asks", "about")  # the search words of brief 011, with example requests
DESCRIBED = ("about", "described")       # what a tool does, when it is for and its tags, no examples
DEFAULT = ("about", "described", "asks")  # the default: the written descriptions and the example requests


def tokens(text: str) -> list[str]:
    text = unicodedata.normalize("NFKC", text).lower().replace("’", "'").replace("_", " ")
    return [stem(word) for word in re.findall(r"[^\W_]+(?:'[^\W_]+)?", text) if word not in STOP]


@cache
def stem(word: str) -> str:
    """Takes off the commonest English endings, so that "watered" finds "water"."""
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


def text_of(app: App, tool: Tool, words: Iterable[str] = DEFAULT) -> str:
    """
    What is searched. [words] are the kinds of search words to include. With "described", the written texts of the
    tool take the place of its description. An app that has none, as the attackers, is searched with all it has.
    """
    written = app.texts(tool) if "described" in words else {}
    if "described" in words and not written:
        words = WORDS
    described = [written["does"], written["when"], *written["tags"]] if written else [tool.description]
    parts = [app.name, tool.name.replace("-", " "), tool.title, *described]
    seen = set()
    for name, field in tool.fields.items():
        if name.startswith("_") or name.partition("-")[0] in seen:
            continue
        seen.add(name)
        parts += [field.get("title", name), *map(str, field.get("enum", []))]
        parts += map(str, field.get("items", {}).get("enum", []))
    if "about" in words:
        parts.append(app.words.get("about", ""))
    if "alsoCalled" in words:
        parts += app.also_called(tool)
    if "asks" in words:
        parts += app.asks(tool)
    return " ".join(parts)


class Search:
    def __init__(self, texts: dict[str, str]):
        self.counts = {name: Counter(tokens(text)) for name, text in texts.items()}
        self.lengths = {name: count.total() for name, count in self.counts.items()}
        self.postings: dict[str, list[str]] = {}
        for name, count in self.counts.items():
            for word in count:
                self.postings.setdefault(word, []).append(name)

    def ranked(self, said: str, allowed: set[str] | None = None) -> list[str]:
        """The names of the texts that share a word with [said], best first. Only [allowed] ones exist for it."""
        names = self.counts.keys() if allowed is None else allowed
        average = sum(self.lengths[name] for name in names) / max(len(names), 1)
        scores: Counter[str] = Counter()
        for word, times in Counter(tokens(said)).items():
            having = [name for name in self.postings.get(word, []) if name in names]
            rarity = math.log(1 + (len(names) - len(having) + 0.5) / (len(having) + 0.5))
            for name in having:
                count = self.counts[name][word]
                scores[name] += times * rarity * count * (K1 + 1) / (
                    count + K1 * (1 - B + B * self.lengths[name] / average)
                )
        return sorted(scores, key=lambda name: (-scores[name], name))
