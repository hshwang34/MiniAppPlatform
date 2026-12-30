"""Checks the searches on a few hand-made cards, so that they don't need the test set. Run: python3 test_search.py"""

from by_meaning import LetterPieces, Meaning
from by_words import Keyword
from cards import Card
from combine import Combined
from context import InConversation
from ranking import Asked
from text import slips, words


def card(tool: str, title: str, description: str, asks: tuple[str, ...] = ()) -> Card:
    app = tool.split("/")[0]
    return Card(
        tool, app, {"app": [app.replace("-", " ")], "title": [title], "description": [description], "asks": list(asks)}
    )


CARDS = {
    c.tool: c
    for c in [
        card("coffee-log/add-cup", "Add cup", "Saves a coffee you drank.", ("I had a latte",)),
        card("coffee-log/find-cup", "Find cup", "Finds saved coffees."),
        card("groceries/add-item", "Add item", "Puts something on the shopping list.", ("we need more coffee",)),
        card("plants/water", "Water plant", "Notes that a plant was watered."),
    ]
}
ALL = set(CARDS)


def first(search, said: str, before: tuple = (), among: set[str] = ALL) -> str | None:
    hits = search(Asked(said, before), among)
    return hits[0].tool if hits else None


def test_words_are_shortened_and_small_words_left_out():
    assert words("I watered the plants") == ["water", "plant"]
    assert words("Thé glacé") == ["the", "glac"]  # accents are taken off before comparing


def test_slips_counts_typing_errors():
    assert slips("cofee", "coffee", 2) == 1
    assert slips("strnog", "strong", 2) == 1  # two letters swapped
    assert slips("tea", "coffee", 2) == 3  # stops counting above the limit


def test_a_shared_word_finds_the_tool_and_says_why():
    hits = Keyword(CARDS)(Asked("watered my plant"), ALL)
    assert hits[0].tool == "plants/water"
    assert any(reason.startswith("water") for reason in hits[0].why)


def test_an_example_request_finds_a_tool_that_shares_no_other_word():
    assert first(Keyword(CARDS), "just had a latte") == "coffee-log/add-cup"
    without = Keyword(CARDS, {"app": 1, "title": 1, "description": 1})
    assert first(without, "just had a latte") is None


def test_a_tool_of_an_app_that_is_not_allowed_is_never_found():
    assert first(Keyword(CARDS), "watered my plant", among=ALL - {"plants/water"}) is None


def test_a_typing_slip_finds_the_word_only_when_asked_to():
    assert first(Keyword(CARDS), "watred my plnat") is None
    assert first(Keyword(CARDS, typos=True), "watred my plnat") == "plants/water"


def test_a_follow_up_goes_on_with_the_tool_used_before():
    before = ({"person": "I had a latte"}, {"call": {"tool": "coffee-log/add-cup"}}, {"assistant": "Saved."})
    keyword = Keyword(CARDS)
    assert first(keyword, "and another one", before) is None
    assert (
        first(InConversation(keyword, CARDS, again=0.5, same_app=0.25), "and another one", before)
        == "coffee-log/add-cup"
    )
    assert first(InConversation(keyword, CARDS, turns=1), "and another one", before) == "coffee-log/add-cup"


def test_words_of_this_turn_beat_the_head_start():
    before = ({"person": "I had a latte"}, {"call": {"tool": "coffee-log/add-cup"}})
    search = InConversation(Keyword(CARDS), CARDS, again=0.5, same_app=0.25)
    assert first(search, "I watered the plant", before) == "plants/water"


def test_letter_pieces_survive_a_typing_slip():
    assert first(Meaning(CARDS, LetterPieces()), "shoping list") == "groceries/add-item"


def test_combined_prefers_what_both_searches_rank_high():
    both = Combined({"words": Keyword(CARDS), "pieces": Meaning(CARDS, LetterPieces())})
    hits = both(Asked("watered my plant"), ALL)
    assert hits[0].tool == "plants/water"
    assert any(reason.startswith("words: place 1") for reason in hits[0].why)


def test_centring_takes_away_what_all_vectors_share():
    try:
        import numpy as np
    except ImportError:
        return  # the real models need numpy too, so without it there is nothing to centre

    class Shared:
        """Like LFM2.5: every vector is mostly the same, and the meaning is a small part. Requests lean another way."""

        topics = {"coffee": 0, "latte": 0, "shopping": 1, "list": 1, "plant": 2, "watered": 2}

        def embed(self, phrases, kind="document"):
            out = []
            for phrase in phrases:
                v = np.zeros(5)
                v[3 if kind == "document" else 4] = 3.0  # the common part
                if kind == "document" and "Finds" in phrase:
                    v[4] = 1.5  # a card that happens to lean the way all requests do
                for word, topic in self.topics.items():
                    if word in phrase.lower():
                        v[topic] += 1.0
                out.append(v / np.linalg.norm(v))
            return out

    cards = {
        name: Card(c.tool, c.app, {"summary": c.parts["description"], "asks": c.parts["asks"]})
        for name, c in CARDS.items()
    }
    assert first(Meaning(cards, Shared()), "watered it") == "coffee-log/find-cup"  # the common part decides
    assert first(Meaning(cards, Shared(), centred=True), "watered it") == "plants/water"


def test_a_named_app_narrows_the_search():
    from named import named_apps

    names = {"bean": "Bean Notes", "plus": "Bean Notes Plus", "pulse": "Pulse", "sip": "Sip Count"}
    assert named_apps("add a bag to bean notes", names) == {"bean"}  # capitals don't matter for two words
    assert named_apps("add a bag to Bean Notes Plus", names) == {"plus"}  # only the longest name
    assert named_apps("Bean Notes and Bean Notes Plus", names) == {"bean", "plus"}
    assert named_apps("check my pulse", names) == set()  # a one-word name needs its capital
    assert named_apps("open Pulse, then Sip  Count", names) == {"pulse", "sip"}
    assert named_apps("the Pulses app", names) == set()  # whole words only
    assert named_apps("I had two glasses of juice", names) == set()
    greedy = {"add": "Add a", "went": "I went", "i": "I", "day": "My Day"}
    assert named_apps("Add a tea. I went out on my day off", greedy) == set()  # everyday words
    assert named_apps("Put a tea in My Day", greedy) == {"day"}


def test_the_file_that_kotlin_is_compared_with_is_what_the_search_answers_now():
    try:
        import numpy as np
    except ImportError:
        return  # the made-up vectors need it
    import json
    import tempfile
    from pathlib import Path

    from make_golden import TEST, export_made_up

    def read(out):
        whole = json.loads(Path(f"{out}.json").read_text())
        return whole.pop("average"), np.fromfile(f"{out}.f32", "<f4"), whole

    with tempfile.TemporaryDirectory() as folder:
        export_made_up(Path(folder) / "now")
        average, vectors, whole = read(Path(folder) / "now")
    saved_average, saved_vectors, saved = read(TEST)
    again = "Run make_golden.py again."
    moved = [now["said"] for now, then in zip(whole.pop("requests"), saved.pop("requests"), strict=True) if now != then]
    assert not moved, f"Other tools, or another order, for {moved}. {again}"
    assert whole == saved, again
    # Processors round the last digit differently.
    assert vectors.shape == saved_vectors.shape and np.allclose(vectors, saved_vectors, rtol=0, atol=1e-6), again
    assert np.allclose(average, saved_average, rtol=0, atol=1e-6), again


if __name__ == "__main__":
    tests = [value for name, value in sorted(globals().items()) if name.startswith("test_")]
    for test in tests:
        test()
    print(f"{len(tests)} tests passed")
