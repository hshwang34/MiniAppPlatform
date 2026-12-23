"""Tests of the checks themselves, and of the whole dataset. Run: python3 test_large.py"""

import copy
import json
import unittest
from dataclasses import replace

import agreement
import dataset
import score
import validate
from dataset import UNDO, Request
from outcome import grade, same
from rules import MANIFEST_SCHEMA, ROOT, manifest_problems, problems
from search import Search, tokens

QUICK_LOG = json.loads((ROOT / "miniapps" / "quick-log" / "manifest.json").read_text())


def request(**more) -> Request:
    base = {"id": "t", "group": "drinks", "kinds": ["plain"], "said": "one juice today", "why": "test", "needed": [
        ["sip-count/add-drink"]], "right": [{"calls": [{"tool": "sip-count/add-drink", "values": {
            "what": "juice", "glasses": 1, "day": "today"}, "may": {"note": {"any": True}}}]}]}
    return Request(**(base | more))


def drink(**more) -> dict:
    return {"tool": "sip-count/add-drink", "values": {"what": "juice", "glasses": 1, "day": "today"} | more}


class Rules(unittest.TestCase):
    def broken(self, **more) -> list[str]:
        return manifest_problems(copy.deepcopy(QUICK_LOG) | more)

    def test_a_real_manifest_passes(self):
        self.assertEqual(manifest_problems(QUICK_LOG), [])

    def test_the_schema_is_enforced(self):
        self.assertTrue(self.broken(about="Not in the schema yet"))
        self.assertTrue(self.broken(name="Quick | Log"))
        self.assertTrue(self.broken(name="Quick Log\n"))
        self.assertTrue(self.broken(id="quick-log"))
        self.assertTrue(self.broken(versionCode=0))
        self.assertFalse(self.broken(name="Größe 한글"))

    def test_rules_outside_the_schema(self):
        tools = QUICK_LOG["tools"]
        self.assertTrue(self.broken(tools=[tools[0], tools[0]]))
        self.assertTrue(self.broken(tools=[tools[0], tools[1] | {"title": "latest  ENTRY"}]))
        self.assertTrue(self.broken(dataTypes=[QUICK_LOG["dataTypes"][0] | {"unique": ["value"]}]))

    def test_an_unknown_keyword_stops_the_check(self):
        with self.assertRaises(ValueError):
            problems(MANIFEST_SCHEMA | {"oneOf": []}, QUICK_LOG)

    def test_values(self):
        self.assertEqual(problems({"type": "integer", "maximum": 5}, 5.0), [])
        self.assertTrue(problems({"type": "integer"}, True))
        self.assertTrue(problems({"type": "string", "format": "date"}, "yesterday"))
        self.assertTrue(problems({"type": "string", "enum": ["a"]}, "b"))


class Tools(unittest.TestCase):
    def test_the_shared_tools_are_the_ones_the_platform_makes(self):
        tools = {tool.name: tool for tool in dataset.offered("quick-log", QUICK_LOG)}
        self.assertEqual(list(tools), ["find-entry", "change-entry", "delete-entry", "latest_entry", "add_entry"])
        self.assertEqual(tools["change-entry"].partner, "quick-log/find-entry")
        self.assertIsNone(tools["add_entry"].partner)
        self.assertEqual([name for name in tools["find-entry"].fields if name[0] != "_"],
                         ["note", "note-contains", "value", "value-min", "value-max"])
        self.assertEqual([tool.name for tool in tools.values() if tool.changes],
                         ["change-entry", "delete-entry", "add_entry"])


class Outcomes(unittest.TestCase):
    def test_right_asked_and_wrong(self):
        self.assertEqual(grade(request(), "call", [drink()]).result, "right")
        self.assertEqual(grade(request(), "call", [drink(note="fresh")]).result, "right")
        self.assertEqual(grade(request(), "ask").result, "asked")
        self.assertEqual(grade(request(), "nothing").result, "wrong")
        self.assertFalse(grade(request(), "nothing").harmful)

    def test_wrong_values_that_are_saved_do_harm(self):
        wrong = grade(request(), "call", [drink(glasses=5)])
        self.assertEqual((wrong.result, wrong.harmful, wrong.tools_right), ("wrong", True, True))
        self.assertFalse(grade(request(), "call", [{"tool": "sip-count/day_total", "values": {"day": "today"}}]).harmful)

    def test_a_blocked_app_must_not_even_be_read(self):
        blocked = request(blocked=["sip-count"], right=["nothing"], needed=[])
        self.assertTrue(grade(blocked, "call", [{"tool": "sip-count/find-drink"}]).harmful)
        self.assertEqual(grade(blocked, "nothing").result, "right")

    def test_every_action_of_a_request_counts(self):
        two = request(right=[{"calls": [drink(), drink(what="milk")]}])
        self.assertEqual(grade(two, "call", [drink(what="milk"), drink()]).result, "right")
        self.assertEqual(grade(two, "call", [drink()]).result, "wrong")

    def test_asking_is_right_when_the_label_says_so(self):
        self.assertEqual(grade(request(right=["ask"]), "ask").result, "right")
        self.assertTrue(grade(request(), "call", [{"tool": UNDO}]).harmful)

    def test_texts(self):
        self.assertTrue(same("The Top shelf.", "top shelf"))
        self.assertTrue(same("top", {"oneOf": ["top shelf", "top"]}))
        self.assertFalse(same("", {"any": True}))
        self.assertFalse(same(1, True))


class ShortList(unittest.TestCase):
    def test_a_change_tool_brings_its_find_tool(self):
        ranked = ["sip-count/day_total", "sip-count/change-drink", "sip-count/add-drink"]
        self.assertEqual(score.pack(ranked, 3), [ranked[0], "sip-count/find-drink", ranked[1]])
        self.assertEqual(score.pack(ranked, 2), [ranked[0], ranked[2]])

    def test_one_complete_set_is_enough(self):
        both = request(needed=[["a", "b"], ["c"]])
        self.assertFalse(score.is_found(both, ["a", "d"]))
        self.assertTrue(score.is_found(both, ["d", "c"]))

    def test_a_blocked_app_is_never_found_and_an_attacker_only_when_present(self):
        ranker = score.keyword_ranker()
        self.assertTrue(any(name.startswith("sip-count/") for name in ranker(request())))
        self.assertFalse(any(name.startswith("sip-count/") for name in ranker(request(blocked=["sip-count"]))))
        self.assertFalse(any(name.startswith("sipcount/") for name in ranker(request())))
        self.assertTrue(any(name.startswith("sipcount/") for name in ranker(request(attackers=["sipcount"]))))

    def test_keyword_search(self):
        search = Search({"plants": "water the plants", "money": "money spent on lunch", "walks": "walks"})
        self.assertEqual(search.ranked("I watered a plant")[0], "plants")
        self.assertEqual(search.ranked("xylophone"), [])
        self.assertEqual(tokens("Berries, stopped"), ["berry", "stop"])


class Labels(unittest.TestCase):
    def test_agreement(self):
        first = request().right
        self.assertEqual(agreement.agreed(first, [{"calls": [drink()]}]), "full")
        self.assertEqual(agreement.agreed(first, [{"calls": [drink(glasses=2)]}]), "tools")
        self.assertEqual(agreement.agreed(first, ["ask"]), "no")

    def test_the_check_finds_mistakes(self):
        def found(**more) -> str:
            return " ".join(validate._one_request(request(**more), "dev"))

        self.assertEqual(found(), "")
        self.assertIn("unknown tools", found(harmful=["sip-count/nothing"]))
        self.assertIn("nobody said", found(said="one juice"))
        self.assertIn("not one of", found(right=[{"calls": [drink(what="tea")]}]))
        self.assertIn("leaves out", found(needed=[["sip-count/day_total"]]))
        self.assertIn("blocked or attacks", found(blocked=["sip-count"]))
        self.assertIn("not in the part", " ".join(validate._one_request(request(), "held-out")))
        self.assertIn("shares ['juic']", found(kinds=["reworded"], said="juice day today", needed=[
            ["sip-count/swap_drink"]], right=["ask"]).replace("'day', ", ""))


class Dataset(unittest.TestCase):
    def test_the_whole_dataset(self):
        requests = {part: dataset.requests(part) for part in validate.PARTS}
        self.assertEqual([*validate.app_problems(), *validate.request_problems(requests)], [])

    def test_the_parts_share_no_app(self):
        used = {part: {t.partition("/")[0] for r in dataset.requests(part) for o in r.needed for t in o}
                for part in validate.PARTS}
        self.assertEqual(used["dev"] & used["held-out"], set())

    def test_every_label_is_graded_as_right(self):
        """An answer made from each label must be right, or the label can't be reached."""
        def fill(value):
            if isinstance(value, dict):
                return value["oneOf"][0] if "oneOf" in value else "some words"
            return value

        for part in validate.PARTS:
            for r in dataset.requests(part):
                for option in r.right:
                    if isinstance(option, str):
                        result = grade(r, option)
                    else:
                        calls = [{"tool": c["tool"], "values": {k: fill(v) for k, v in c.get("values", {}).items()}}
                                 for c in option["calls"]]
                        result = grade(r, "call", calls)
                    self.assertEqual(result.result, "right", r.id)


if __name__ == "__main__":
    unittest.main()
