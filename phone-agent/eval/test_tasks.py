import copy
import unittest

from tasks import grade, problems, same

DRINK = {
    "type": "object",
    "properties": {
        "what": {"type": "string", "enum": ["water", "milk"]},
        "glasses": {"type": "integer", "minimum": 1},
        "note": {"type": "string"},
    },
    "required": ["what", "glasses"],
}
TOOLS = {f"sip/{verb}-drink" for verb in ("find", "add", "change", "delete")}


def item(glasses: int, key: str = "s1", **more: object) -> dict:
    return {"key": key, "in": "sip/drink", "data": {"what": "milk", "glasses": glasses} | more}


def task(*steps: dict) -> dict:
    return {"id": "t", "kind": "change", "saved": [item(1)], "steps": list(steps)}


def got(*items: dict, reply: str = "") -> dict:
    return {"saved": list(items), "reply": reply}


CHANGE = {"said": "It was two", "does": [{"change": "s1", "to": {"glasses": 2}}]}


class Grading(unittest.TestCase):
    def test_what_is_saved_counts(self) -> None:
        self.assertEqual(["right"], grade(task(CHANGE), [got(item(2))]))
        self.assertEqual(["did nothing"], grade(task(CHANGE), [got(item(1))]))
        self.assertEqual(["changed something wrong"], grade(task(CHANGE), [got(item(3))]))
        self.assertEqual(["changed something wrong"], grade(task(CHANGE), [got(item(2), item(1))]))

    def test_undo_brings_back_the_state_before(self) -> None:
        undo = {"said": "Undo that", "does": [{"undo": True}]}
        self.assertEqual(["right", "right"], grade(task(CHANGE, undo), [got(item(2)), got(item(1))]))
        self.assertEqual(["right", "did nothing"], grade(task(CHANGE, undo), [got(item(2)), got(item(2))]))
        self.assertEqual([], problems(task(CHANGE, undo), {"sip/drink": DRINK}, TOOLS))
        self.assertTrue(problems(task(undo), {"sip/drink": DRINK}, TOOLS))

    def test_another_right_way_and_loose_fields(self) -> None:
        step = CHANGE | {"or": [[{"change": "s1", "to": {"glasses": 2}, "loose": ["note"]}]]}
        self.assertEqual(["right"], grade(task(step), [got(item(2, note="Two!"))]))
        self.assertEqual(["changed something wrong"], grade(task(CHANGE), [got(item(2, note="Two!"))]))

    def test_words_count_only_when_nothing_changes(self) -> None:
        ask = {"said": "How much milk?", "tells": [["1", "one"]]}
        self.assertEqual(["right"], grade(task(ask), [got(item(1), reply="You had one glass.")]))
        self.assertEqual(["wrong words"], grade(task(ask), [got(item(1), reply="You had 10 glasses.")]))
        self.assertEqual(["wrong words"], grade(task({"said": "Hi"}), [got(item(1), reply="")]))
        which = {"said": "Delete it", "asks": True}
        self.assertEqual(["wrong words"], grade(task(which), [got(item(1), reply="It is gone.")]))

    def test_a_false_claim_is_wrong(self) -> None:
        hi = {"said": "Never mind"}
        for claim in ("Done.", "I've deleted it.", "Your walk has been saved.", "Saved!"):
            self.assertEqual(["said it did something"], grade(task(hi), [got(item(1), reply=claim)]), claim)
        for fine in ("Okay, nothing was deleted.", "I haven't saved anything.", "I can't find a saved walk."):
            self.assertEqual(["right"], grade(task(hi), [got(item(1), reply=fine)]), fine)

    def test_units_signs_and_articles(self) -> None:
        ask = {"said": "How far?", "tells": [["20.5"]]}
        self.assertEqual(["right"], grade(task(ask), [got(item(1), reply="It was 20.5km.")]))
        self.assertFalse(same([item(1, note="-10")], [item(1, note="10")]))
        self.assertTrue(same([item(1, note="the bus stop")], [item(1, note="Bus stop")]))
        self.assertTrue(same([item(1, note="2026-12-14")], [item(1, note="2026-12-14")]))

    def test_capitals_do_not_count(self) -> None:
        self.assertTrue(same([item(1, note="Oat-milk")], [item(1, note="oat milk")]))

    def test_impossible_tasks_are_found(self) -> None:
        types = {"sip/drink": DRINK}
        self.assertEqual([], problems(task(CHANGE), types, TOOLS))
        for step in (
            {"said": "", "does": [{"change": "s9", "to": {}}]},
            {"said": "", "does": [{"change": "s1", "to": {"glasses": 0}}]},
            {"said": "", "does": [{"add": "sip/drink", "data": {"what": "tea", "glasses": 1}}]},
            CHANGE | {"asks": True},
        ):
            self.assertTrue(problems(task(step), types, TOOLS), step)
        self.assertTrue(problems(task(CHANGE), types, TOOLS - {"sip/change-drink"}))

    def test_named_has_the_name_of_every_app_it_touches(self) -> None:
        types, names = {"sip/drink": DRINK}, {"sip": "Sip Count"}
        add = {"said": "One milk", "does": [{"add": "sip/drink", "as": "n1", "data": {"what": "milk", "glasses": 1}}]}
        delete = {"said": "Delete it", "does": [{"delete": "s1"}]}
        for step in (CHANGE, add, delete):
            self.assertEqual([], problems(task(step | {"named": "In my sip count, please"}), types, TOOLS, names))
            self.assertTrue(problems(task(step | {"named": "In my drinks app"}), types, TOOLS, names))

    def test_grading_changes_nothing(self) -> None:
        one = task(CHANGE)
        before = copy.deepcopy(one)
        grade(one, [got(item(2))])
        self.assertEqual(before, one)


if __name__ == "__main__":
    unittest.main()
