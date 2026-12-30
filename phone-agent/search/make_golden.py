"""
Writes what this search answers, so that the one in Kotlin can be compared with it.

    .venv/bin/python make_golden.py              # the file of the Kotlin test: made-up apps, and vectors that need no model
    .venv/bin/python make_golden.py --dev OUT    # all development requests in both wordings, for `./gradlew compareSearch`

Two files: OUT.json with the cards, the requests and the full rankings, and OUT.f32 with a vector for each of its texts.
With --dev, a request whose vector isn't in `.cache` gets the vector of another one, so that the model needn't be
loaded. The comparison is as strict, because both searches get the same vector.
"""

import json
import sys
import zlib
from pathlib import Path

import numpy as np

from best import best, general_average
from cards import Card, all_cards, allowed, test_set
from ranking import Asked
from text import plain, words

TEST = Path(__file__).resolve().parent.parent / "harness/src/test/resources/search-golden"


class Noting:
    """Passes the texts on and remembers their vectors."""

    def __init__(self, model):
        self.model, self.vectors = model, {}

    def embed(self, phrases, kind="document"):
        found = self.model.embed(phrases, kind)
        self.vectors.update({(kind, phrase): vector for phrase, vector in zip(phrases, found, strict=True)})
        return found


class MadeUp:
    """Sixteen numbers for each text. Words give the direction, and all texts share a part, as with LFM2.5."""

    def embed(self, phrases, kind="document"):
        return [self._one(phrase, kind) for phrase in phrases]

    @staticmethod
    def _one(phrase, kind):
        vector = 3 * np.random.default_rng(1 if kind == "query" else 2).normal(size=16)
        for word in plain(phrase).split():
            vector += np.random.default_rng(zlib.crc32(word.encode())).normal(size=16)
        return (vector / np.linalg.norm(vector)).astype(np.float32)


def export(out, cards, cases, model, average, texts=()):
    model = Noting(model)
    search = best(cards, model, average)
    rows = []
    for said, before, among in cases:
        hits = search(Asked(said, tuple(before)), among)
        rows.append(
            {
                "said": said,
                "before": [turn for turn in before if "person" in turn or "call" in turn],
                "without": [name for name in cards if name not in among],
                "tools": [hit.tool for hit in hits],
            }
        )
    model.embed([row["said"] for row in rows], "query")
    whole = {
        "average": [float(x) for x in average],
        "cards": [as_kotlin(card) for card in cards.values()],
        "requests": rows,
        "words": {text: words(text) for text in texts},
        "texts": [list(key) for key in model.vectors],
    }
    Path(f"{out}.json").write_text(json.dumps(whole, ensure_ascii=False, indent=1) + "\n")
    Path(f"{out}.f32").write_bytes(np.stack(list(model.vectors.values())).astype("<f4").tobytes())
    print(f"{len(cards)} tools, {len(rows)} requests, {len(model.vectors)} vectors")


def as_kotlin(card: Card) -> dict:
    """A card has one text for what a tool does. A tool without written texts is searched with its description."""
    parts = card.parts
    own = bool(card.phrases(("does",)))
    # Otherwise the two would read different texts.
    assert not own or card.phrases(("when",)) and card.phrases(("tags",))
    return {
        "tool": card.tool,
        "app": card.app,
        "appName": parts["app"][0],
        "about": parts["about"][0],
        "name": card.tool.split("/")[1],
        "title": parts["title"][-1],
        "does": parts["does" if own else "description"][0],
        "when": parts["when"][0] if own else "",
        "tags": parts["tags"] if own else [],
        "asks": parts["asks"],
        "fields": parts["fields"],
        "alsoCalled": parts["alsoCalled"],
    }


# Made-up apps for the test: (id, name, about, {tool: (title, does, when, tags, asks)}, fields, other words)
APPS = [
    (
        "kettle",
        "Kettle",
        "Keeps the teas you drink and how you made them.",
        {
            "add-cup": (
                "Add Cup",
                "Saves a cup of tea with its kind and minutes.",
                "For when you made or drank a tea.",
                ["brewed", "tea time", "oolong"],
                ["I just had a sencha", "log a cup of thé glacé"],
            ),
            "find-cup": (
                "Find Cup",
                "Shows saved cups of tea.",
                "For when you wonder what you drank.",
                ["past teas", "how many cups"],
                ["how many teas did I have"],
            ),
            "change-cup": (
                "Change Cup",
                "Corrects a saved cup of tea.",
                "For when a saved tea was wrong.",
                ["fix the tea", "wrong minutes"],
                ["that was four minutes, not three"],
            ),
        },
        ["Kind", "Minutes", "green", "black", "oolong"],
        [],
    ),
    (
        "kettle-plus",
        "Kettle Bell Plus",
        "Notes your training with weights.",
        {
            "add-set": (
                "Add Set",
                "Saves a set with its weight and repeats.",
                "For when you finished a set of swings.",
                ["swings", "reps", "lifting"],
                ["twenty swings with 16 kilos"],
            ),
            "best_set": (
                "Best set",
                "Shows the heaviest set so far.",
                "For when you want to know your record.",
                ["personal best", "record"],
                ["what's my heaviest swing"],
            ),
        },
        ["Weight", "Repeats"],
        [],
    ),
    (
        "bell",
        "Kettle Bell",
        "Reminds a class when the round is over.",
        {
            "start_round": (
                "Start round",
                "Starts the bell for one round.",
                "For when the class begins a round.",
                ["ring", "timer"],
                ["ring the bell in two minutes"],
            ),
        },
        ["Minutes"],
        [],
    ),
    (
        "walks",
        "산책 노트",
        "강아지와 걸은 길을 적어 둡니다.",
        {
            "add-walk": (
                "Add 산책",
                "산책한 곳과 시간을 저장합니다.",
                "산책을 다녀왔을 때.",
                ["걸었어", "공원", "강아지"],
                ["오늘 공원에서 걸었어", "강아지랑 한 시간 산책했어"],
            ),
            "find-walk": (
                "Find 산책",
                "저장한 산책을 보여 줍니다.",
                "언제 걸었는지 궁금할 때.",
                ["지난 산책"],
                ["어제 어디를 걸었지"],
            ),
        },
        ["장소", "시간"],
        [],
    ),
    (
        "garten",
        "Blumen Gießen",
        "Merkt sich, wann welche Pflanze Wasser bekam.",
        {
            "add-watering": (
                "Add Wässern",
                "Speichert, dass eine Pflanze gegossen wurde.",
                "Wenn du gerade gegossen hast.",
                ["Gießkanne", "Straße", "ΟΔΟΣ", "İzmir"],
                ["ich habe die Fensterbank-Kräuter gegossen"],
            ),
            "delete-watering": (
                "Delete Wässern",
                "Löscht einen Eintrag.",
                "Wenn ein Eintrag falsch ist.",
                ["weg damit"],
                ["lösch das letzte Gießen"],
            ),
        },
        ["Pflanze", "Ort"],
        [],
    ),
    # The same words twice, so that only the names decide.
    (
        "twins",
        "Twin Lists",
        "Two lists that are the same.",
        {
            name: (
                "Add line",
                "Puts a line on the list.",
                "For when a line is missing.",
                ["line", "list"],
                ["put milk on the list"],
            )
            for name in ("second_list", "first_list")
        },
        ["Line"],
        [],
    ),
    # Without words of its own, so the other words for its item count.
    (
        "plain",
        "Shoe Box",
        "",
        {
            "add-shoe": ("Add Shoe", "", "", [], []),
            "find-shoe": ("Find Shoe", "", "", [], []),
            "polish_all": ("Polish all", "", "", [], ["shine my boots"]),
        },
        ["Model", "Colour"],
        ["sneaker", "trainers", "boot"],
    ),
]
PLAIN = {
    "add-shoe": "Saves a new Shoe.",
    "find-shoe": "Finds and shows saved Shoe items.",
    "polish_all": "Marks every pair as polished.",
}


def made_up_cards() -> dict[str, Card]:
    cards = {}
    for app, name, about, tools, fields, also in APPS:
        for tool, (title, does, when, tags, asks) in tools.items():
            cards[f"{app}/{tool}"] = Card(
                f"{app}/{tool}",
                app,
                {
                    "does": [does],
                    "when": [when],
                    "tags": tags,
                    "app": [name],
                    "title": [tool.replace("-", " "), title],
                    "description": [does or PLAIN[tool]],
                    "fields": fields,
                    "about": [about],
                    "alsoCalled": also,
                    "asks": asks,
                },
            )
    return cards


def made_up_cases(cards):
    everything = set(cards)
    said_tea = [{"person": "I just had a sencha"}, {"call": {"tool": "kettle/add-cup"}}, {"assistant": "Saved."}]
    longer = [
        {"person": "ring the bell"},
        {"call": {"tool": "bell/start_round"}},
        *said_tea,
        {"call": {"tool": "gone/tool"}},
    ]
    for said in (
        "I had a cup of tea",
        "brewd an ooolong",
        "twnety swigns",
        "what was my personall recrod",
        "add milk to the list",
        "Kettle: that was five minutes",
        "kettle, please",
        "start a kettle  bell round",
        "Kettle Bell Plus and Kettle",
        "in kettle bell plus, my best",
        "Kettles are hot",
        "오늘 강아지랑 공원",
        "산책  노트에 어제 산책",
        "thé glacé",
        "the",
        "",
        "Kräuter in der strasse gegossen",
        "BLUMEN GIESSEN",
        "blumen gießen: lösch das",
        "οδος",
        "izmir",
        "My ﬁrst ｓｎｅａｋｅｒ",
        "shine the boots",
        "trainrs",
        "something else entirely",
        "It’s the teas' minutes that weren’t right",
    ):
        yield said, [], everything
    for before in (said_tea, longer):
        for said in ("and another one", "make that four minutes", "ring it again", "Twin Lists: a line"):
            yield said, before, everything
        yield "another one", before, {name for name in everything if not name.startswith("kettle/")}
        yield "another one", before, everything - {"kettle/add-cup"}
    yield "Kettle, another tea", [], {name for name in everything if not name.startswith("kettle/")}
    yield "sencha", [], set()


WORDS = [
    "I watered the plants",
    "Thé glacé",
    "don’t they've o'clock 'quoted' rock'n'roll it's Anna's",
    "running rolled passes fizzed boxes ties studies dying",
    "snake_case and-dash",
    "ΟΔΟΣ ΣΑΣ",
    "İzmir ISPARTA",
    "Straße STRASSE",
    "ﬁnal ① ½ x² Ⅳ ５km",
    "ｶﾞｷﾞ がぎ カ゚",
    "산책했어 노트",
    "नमस्ते दुनिया क़लम",
    "ภาษาไทย น้ำ",
    "ஔவை",
    "ဦး",
    "𐐀𐐁𐐂𐐂𐐂𐐂ed 𝒳yz",
    "ǅungla ŉ",
    "naïve cafés",
    "a\u200bb a\u00adb",
    "e\u0301te\u0301s",
    "🌱🌱 plant🌱ed",
    "",
]


class Saved:
    """The vectors in `.cache`. A request that isn't there gets one that is."""

    def __init__(self, instead):
        from models import CACHE, Lfm25

        self.model, self.instead = Lfm25(), instead
        self.keys = set(np.load(CACHE / f"{Lfm25.name}.npz")["keys"].tolist())
        self.replaced = set()

    def embed(self, phrases, kind="document"):
        return self.model.embed([self._known(phrase, kind) for phrase in phrases], kind)

    def _known(self, phrase, kind):
        if kind == "document" or self._has(phrase):
            return phrase
        self.replaced.add(phrase)
        return self.instead[zlib.crc32(phrase.encode()) % len(self.instead)]

    def _has(self, phrase):
        import hashlib

        return hashlib.sha256(f"query: {phrase}".encode()).hexdigest()[:24] in self.keys


def export_made_up(out) -> None:
    cards, model = made_up_cards(), MadeUp()
    average = np.stack(
        model.embed(["what did I do today", "add this", "take that out", "how many are left"], "query")
    ).mean(axis=0)
    export(out, cards, list(made_up_cases(cards)), model, average, WORDS)


def main() -> None:
    if sys.argv[1:2] != ["--dev"]:
        TEST.parent.mkdir(parents=True, exist_ok=True)
        return export_made_up(TEST)
    dataset = test_set()
    requests = [*dataset.requests("dev"), *dataset.named("dev")]
    model = Saved([])
    model.instead = sorted({r.said for r in requests if model._has(r.said)})
    export(
        sys.argv[2],
        all_cards(),
        [(r.said, r.before, allowed(r)) for r in requests],
        model,
        general_average(model.model),
    )
    print(f"{len(model.replaced)} texts of requests got another one's vector")


if __name__ == "__main__":
    main()
