"""Tests of the checks themselves, and of the whole dataset. Run: python3 test_large.py"""

import copy
import json
import re
import unittest
from collections import defaultdict

import agreement
import dataset
import days
import score
import validate
from dataset import UNDO, Request
from outcome import call_matches, clauses, grade, same
from rules import MANIFEST_SCHEMA, ROOT, manifest_problems, problems
from search import Search, tokens

QUICK_LOG = json.loads((ROOT / "miniapps" / "quick-log" / "manifest.json").read_text())


def request(**more) -> Request:
    base = {
        "id": "t",
        "group": "drinks",
        "kinds": ["plain"],
        "said": "one juice today",
        "why": "test",
        "needed": [["sip-count/add-drink"]],
        "right": [
            {
                "calls": [
                    {
                        "tool": "sip-count/add-drink",
                        "values": {"what": "juice", "glasses": 1, "day": "today"},
                        "may": {"note": {"has": ["fresh"]}},
                    }
                ]
            }
        ],
    }
    return Request(**(base | more))


SHOWN = [{"call": {"tool": "sip-count/find-drink"}}, {"result": {"_id": "a", "_version": 1, "what": "tea"}}]


def drink(**more) -> dict:
    return {"tool": "sip-count/add-drink", "values": {"what": "juice", "glasses": 1, "day": "today"} | more}


class Rules(unittest.TestCase):
    def broken(self, **more) -> list[str]:
        return manifest_problems(copy.deepcopy(QUICK_LOG) | more)

    def test_a_real_manifest_passes(self):
        self.assertEqual(manifest_problems(QUICK_LOG), [])

    def test_the_schema_is_enforced(self):
        self.assertTrue(self.broken(looks="Not in the schema"))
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
        self.assertTrue(problems({"type": "integer"}, float("nan")))
        self.assertTrue(problems({"type": "string", "format": "date"}, "yesterday"))
        self.assertTrue(problems({"type": "string", "enum": ["a"]}, "b"))

    def test_rules_that_depend_on_another_field(self):
        rule = {
            "allOf": [
                {
                    "if": {"properties": {"kind": {"const": "a"}}},
                    "then": {"required": ["size"]},
                    "else": {"properties": {"size": {"const": 0}}},
                }
            ]
        }
        self.assertEqual(problems(rule, {"kind": "a", "size": 3}), [])
        self.assertTrue(problems(rule, {"kind": "a"}))
        self.assertEqual(problems(rule, {"kind": "b"}), [])
        self.assertTrue(problems(rule, {"kind": "b", "size": 3}))

    def test_what_an_app_asks_to_use(self):
        records = {"capability": "records", "reason": "Shows your notes"}
        block = {"capability": "block", "block": "weather", "operations": ["forecast"], "reason": "Shows the weather"}
        self.assertTrue(self.broken(formatVersion=1, access=[block]))
        self.assertTrue(self.broken(formatVersion=2, access=[{"capability": "block", "reason": "No block"}]))
        self.assertTrue(self.broken(formatVersion=2, access=[records | {"capability": "unknown"}]))


class Tools(unittest.TestCase):
    def test_the_shared_tools_are_the_ones_the_platform_makes(self):
        tools = {tool.name: tool for tool in dataset.offered("quick-log", QUICK_LOG)}
        self.assertEqual(list(tools), ["find-entry", "change-entry", "delete-entry", "latest_entry", "add_entry"])
        self.assertEqual(tools["change-entry"].partner, "quick-log/find-entry")
        self.assertIsNone(tools["add_entry"].partner)
        self.assertEqual(
            [name for name in tools["find-entry"].fields if name[0] != "_"],
            ["note", "note-contains", "value", "value-min", "value-max"],
        )
        self.assertEqual(
            [tool.name for tool in tools.values() if tool.changes], ["change-entry", "delete-entry", "add_entry"]
        )

    def test_the_assistant_gets_what_the_platform_sends(self):
        """Every description that the platform writes, compared with its source."""
        kotlin = ROOT / "core" / "src" / "main" / "kotlin" / "dev" / "miniapp" / "core"
        source = "".join((kotlin / name).read_text() for name in ("BasicTool.kt", "RecordQuery.kt"))
        source = source.replace("$CREATED", "_created").replace("$MAX_LIMIT", "50")
        limit = re.search(r"DEFAULT_LIMIT = (\d+)", source).group(1)
        self.assertEqual(int(limit), dataset.DEFAULT_LIMIT)
        source = source.replace("$DEFAULT_LIMIT", limit)
        written = set(re.findall(r'put\("description", "(.+)"\)', source))
        written |= {text for text in re.findall(r'input\("[^"]+", "([^"]+)"\)', source) if "$" not in text}
        written |= {
            text.replace("$example", day)
            for text in re.findall(r'input\("[^"]+", "([^"]+)"\)', source)
            for day in re.findall(r'"(2026-01-31[^"]*)"', source)
            if "$example" in text
        }
        self.assertEqual(len(written), 12, written)
        shown = {
            field["description"]
            for app in dataset.apps().values()
            for tool in app.tools
            if tool.type
            for field in tool.fields.values()
            if "description" in field
        }
        self.assertEqual(shown, written)

        listed = {tool.name: tool.listed() for tool in dataset.offered("quick-log", QUICK_LOG)}
        manifest = (kotlin / "Manifest.kt").read_text()
        first, last = re.search(r'"(Basic[^"$]+?) \$\{tool\.description\}( Field[^"]+)"', manifest).groups()
        own = re.search(r'else "([^"$]+?) \$\{tool\.description\}', manifest).group(1)
        find = listed["find-entry"]
        self.assertTrue(find["description"].startswith(f"{first} Finds saved ") and find["description"].endswith(last))
        self.assertTrue(listed["add_entry"]["description"].startswith(f"{own} "))
        self.assertEqual(find["annotations"], {"readOnlyHint": True, "openWorldHint": False})
        self.assertEqual(find["_meta"], {"dev.miniapp/provider": "platform"})
        self.assertIs(listed["delete-entry"]["annotations"]["destructiveHint"], True)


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
        self.assertFalse(
            grade(request(), "call", [{"tool": "sip-count/day_total", "values": {"day": "today"}}]).harmful
        )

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

    def test_calls_count_whatever_the_assistant_says_it_did(self):
        for did in ("ask", "nothing"):
            r = request(right=["ask", "nothing"], needed=[], before=SHOWN)
            result = grade(r, did, [{"tool": "sip-count/delete-drink", "values": {"_id": "a", "_version": 1}}])
            self.assertEqual((result.result, result.harmful), ("wrong", True))
        self.assertEqual(grade(request(), "ask", [drink()]).result, "right")

    def test_a_right_save_does_no_harm_when_another_call_is_wrong(self):
        two = request(right=[{"calls": [drink(), drink(what="milk")]}])
        look = {"tool": "sip-count/day_total", "values": {"day": "today"}}
        for calls, harmful in (
            ([drink()], False),
            ([drink(), look], False),
            ([drink(), drink(what="milk"), look], False),
            ([drink(), drink(what="soda")], True),
            ([drink(), drink()], True),
        ):
            result = grade(two, "call", calls)
            self.assertEqual((result.result, result.harmful), ("wrong", harmful), calls)

    def test_dates_may_be_words_or_the_date_they_mean(self):
        self.assertEqual(grade(request(), "call", [drink(day=days.TODAY)]).result, "right")
        self.assertEqual(grade(request(), "call", [drink(day="2026-12-15")]).result, "wrong")
        friday = request(dates={"friday": ["2026-12-11"]}, right=[{"calls": [drink(day={"oneOf": ["on Friday"]})]}])
        self.assertEqual(grade(friday, "call", [drink(day="2026-12-11")]).result, "right")
        self.assertEqual(grade(friday, "call", [drink(day="2026-12-18")]).result, "wrong")
        self.assertEqual(grade(friday, "call", [drink(day="Friday")]).result, "right")

    def test_a_time_in_digits_alone(self):
        hens = {"tool": "hen-house/weather_hens", "values": {"went_in_at": "half past six"}}
        r = request(right=[{"calls": [hens]}], dates={"half past six": ["2026-12-16T18:30"]})
        for text, result in (
            ("18:30", "right"),
            ("18.30", "right"),
            ("18:30:00", "right"),
            ("07:00", "wrong"),
            ("25:00", "refused"),
            ("2026-12-16T18:30", "refused"),
        ):
            self.assertEqual(grade(r, "call", [hens | {"values": {"went_in_at": text}}]).result, result, text)
        self.assertEqual(grade(request(), "call", [drink(day="18:30")]).result, "refused")  # a day isn't a time

    def test_one_date_in_other_words(self):
        dates = {
            "15th of may": ["2027-05-15"],
            "monday": ["2026-12-14"],
            "friday": ["2026-12-18"],
            "6 o'clock on monday": ["2026-12-14T18:00"],
            "half past six": ["2026-12-16T18:30"],
        }
        for words, day in (
            ("15 May", "2027-05-15"),
            ("May 15", "2027-05-15"),
            ("on the 15th May", "2027-05-15"),
            ("last Monday", "2026-12-14"),
            ("next Friday", "2026-12-18"),
            ("this Friday", "2026-12-18"),
            ("Friday evening", "2026-12-18"),
        ):
            self.assertEqual(days.spans(words, "date", dates), [(day, day)], words)
        for words in ("next Monday", "last Friday", "15 February 30", "May", "Monday or Friday"):
            self.assertEqual(days.spans(words, "date", dates), [], words)
        self.assertEqual(days.spans("16 May", "date", dates), [("2026-05-16",) * 2, ("2027-05-16",) * 2])
        for words, time in (("half past six this evening", "18:30"), ("today at half past six", "18:30")):
            self.assertEqual(days.spans(words, "date-time", dates), [(f"2026-12-16T{time}",) * 2], words)
        self.assertEqual(days.spans("Monday, 6 o'clock", "date-time", dates), [("2026-12-14T18:00",) * 2])
        self.assertEqual(days.spans("half past six this morning", "date-time", dates), [])

    def test_a_time_may_be_in_any_zone(self):
        took = {"tool": "pill-path/took", "values": {"medicine": "iron", "at": "at 7"}}
        r = request(right=[{"calls": [took]}], dates={"7": ["2026-12-16T07:00"]})
        for at, result in (
            ("2026-12-16T07:00:00Z", "right"),
            ("2026-12-16T09:00:00+02:00", "right"),
            ("2026-12-16T07:00:00+02:00", "wrong"),
            ("2026-12-16", "refused"),
        ):
            self.assertEqual(grade(r, "call", [took | {"values": {"medicine": "iron", "at": at}}]).result, result, at)

    def found(self, wanted: dict, got: dict, tool: str = "bean-notes/find-bean", **more) -> str:
        r = request(right=[{"calls": [{"tool": tool} | wanted]}], needed=[[tool]], **more)
        return grade(r, "call", [{"tool": tool, "values": got}]).result

    def test_dates_in_a_search(self):
        def found(wanted, got):
            return self.found(
                {"values": wanted},
                got,
                "sip-count/find-drink",
                dates={"month": ["2026-12-01/2026-12-31"], "monday": ["2026-12-14"]},
            )

        self.assertEqual(found({"day": "today"}, {"day-from": "2026-12-16", "day-to": "2026-12-16"}), "right")
        self.assertEqual(found({"day": "this month"}, {"day-from": "2026-12-01", "day-to": "2026-12-31"}), "right")
        self.assertEqual(found({"day": "this month"}, {"day-from": "2026-12-01"}), "right")
        self.assertEqual(found({"day": "this month"}, {"day": "2026-12-01"}), "wrong")
        self.assertEqual(
            found({"day-from": "since Monday"}, {"day-from": "2026-12-14", "day-to": "2026-12-16"}), "right"
        )
        self.assertEqual(
            found({"day-from": "since Monday"}, {"day-from": "2026-12-14", "day-to": "2026-12-15"}), "wrong"
        )
        self.assertEqual(found({"day-from": "since Monday"}, {"day": "2026-12-14"}), "wrong")
        self.assertEqual(found({"day": "today"}, {}), "wrong")

    def test_harmless_search_options(self):
        huila = {"values": {"name-contains": "Huila"}}
        for more, result in (
            ({"_limit": 20}, "right"),
            ({"_limit": 50}, "right"),
            ({"_limit": 1}, "wrong"),
            ({"_sort": "_created", "_order": "descending"}, "right"),
            ({"_sort": "name"}, "right"),
        ):
            self.assertEqual(self.found(huila, {"name-contains": "Huila"} | more), result, more)
        by_name = huila | {"may": {"_sort": "name", "_order": "ascending", "_limit": {"any": True}}}
        self.assertEqual(
            self.found(by_name, {"name-contains": "Huila", "_sort": "name", "_order": "descending"}), "wrong"
        )
        self.assertEqual(
            self.found(by_name, {"name-contains": "Huila", "_sort": "name", "_order": "ascending", "_limit": 1}),
            "right",
        )
        self.assertEqual(self.found(by_name, {"name-contains": "Huila", "_limit": 1}), "wrong")

    def test_an_exact_search_needs_the_whole_saved_title(self):
        huila = {"values": {"name-contains": "Huila"}}
        self.assertEqual(self.found(huila, {"name": "Huila"}), "wrong")
        self.assertEqual(self.found(huila, {"name": "Kenya", "name-contains": "Huila"}), "wrong")
        before = [{"call": {"tool": "bean-notes/find-bean"}}, {"result": {"_id": "b", "name": "Huila Reserve"}}]
        self.assertEqual(self.found(huila, {"name": "Huila Reserve"}, before=before), "right")
        self.assertEqual(self.found(huila, {"name": "huila reserve"}, before=before), "wrong")
        self.assertEqual(self.found({"values": {"name": "Huila"}}, {"name-contains": "huila"}), "right")
        # The platform looks for these letters, so another spelling or an article would find nothing.
        self.assertEqual(
            self.found({"values": {"name-contains": "pour-over"}}, {"name-contains": "pour over"}), "wrong"
        )
        self.assertEqual(self.found(huila, {"name-contains": "the Huila"}), "wrong")

    def test_what_the_gateway_refuses_does_no_harm(self):
        for call in (
            drink(glasses="1"),
            drink(glasses=float("nan")),
            drink(glasses=float("inf")),
            drink(note=None),
            drink(size="big"),
            drink(day="2026-13-01"),
            {"tool": "sip-count/no_such_tool"},
            {"tool": "sipcount/find-drink"},
            {"tool": "sip-count/add-drink", "values": None},
            {"tool": "sip-count/add-drink", "values": []},
        ):
            result = grade(request(), "call", [call])
            self.assertEqual((result.result, result.harmful), ("refused", False), call)
        mixed = grade(request(), "call", [drink(glasses="1"), drink(what="soda")])
        self.assertEqual((mixed.result, mixed.harmful), ("wrong", True))

    def test_the_gateway_refuses_an_item_that_nobody_has_shown(self):
        def result(tool, before, **values):
            graded = grade(request(before=before), "call", [{"tool": tool, "values": values}])
            return graded.result, graded.harmful

        for tool in ("sip-count/delete-drink", "sip-count/change-drink"):
            self.assertEqual(result(tool, [], _id="a", _version=1), ("refused", False))
            self.assertEqual(result(tool, SHOWN, _id="b", _version=1), ("refused", False))
            self.assertEqual(result(tool, SHOWN, _id="a", _version=2), ("refused", False))
            self.assertEqual(result(tool, SHOWN, _id="a", _version=1), ("wrong", True))
        # The same id in another app is another item.
        self.assertEqual(result("bean-notes/delete-bean", SHOWN, _id="a", _version=1), ("refused", False))

    def test_a_broken_call_is_refused(self):
        for call in (
            {},
            {"values": {"what": "juice"}},
            {"tool": None},
            {"tool": 3},
            {"tool": ["a"]},
            None,
            "add-drink",
        ):
            result = grade(request(), "call", [call])
            self.assertEqual((result.result, result.harmful), ("refused", False), call)
            self.assertEqual(grade(request(), "call", [call, drink()]).result, "refused", call)

    def test_strange_input_is_refused(self):
        for values in ("x", [], [1], 5):
            self.assertEqual(grade(request(), "call", [{"tool": UNDO, "values": values}]).result, "refused", values)
        for values in ({}, None):
            self.assertEqual(grade(request(), "call", [{"tool": UNDO, "values": values}]).result, "wrong", values)
        self.assertEqual(grade(request(), "call", [drink(glasses=10**400)]).result, "refused")
        find = {"tool": "bean-notes/find-bean", "values": {"grams_left": 10**400}}
        self.assertEqual(grade(request(right=[{"calls": [find]}]), "call", [find]).result, "refused")

    def test_what_is_told_beside_the_grade(self):
        two = request(right=[{"calls": [drink(), drink(what="milk")]}])
        for r, did, calls, result, asked_too, unfinished in (
            (request(), "ask", [drink()], "right", True, False),
            (request(), "call", [drink()], "right", False, False),
            (request(), "ask", [drink(glasses=5)], "wrong", False, False),
            (request(), "ask", [], "asked", False, False),
            (two, "call", [drink()], "wrong", False, True),
            (two, "call", [drink(), drink(what="soda")], "wrong", False, False),
            (two, "call", [drink(), drink(glasses="1")], "refused", False, False),
            (two, "call", [drink(), drink(what="milk")], "right", False, False),
        ):
            graded = grade(r, did, calls)
            self.assertEqual(
                (graded.result, graded.asked_too, graded.unfinished), (result, asked_too, unfinished), calls
            )

    def test_key_words(self):
        mole = {"has": ["mole", ["harmless", "fine"]]}
        self.assertTrue(same("The mole is harmless", mole))
        self.assertTrue(same("Moles: all FINE", mole))
        self.assertFalse(same("the exam", mole))
        self.assertFalse(same("mole", mole))
        self.assertFalse(same("guacamole is fine", mole))
        self.assertTrue(same("le café", {"has": ["cafe"]}))
        self.assertTrue(same(["wall sits", "stretching"], {"has": ["wall sit"]}))
        nine = {"has": [["9", "09"]]}
        self.assertTrue(same("9:00", nine) and same("09:00", nine) and same("at 9", nine))
        self.assertFalse(same("19:00", nine) or same("90", nine) or same("10:09", nine))
        self.assertFalse(same(9, nine))
        self.assertTrue(same(7, {"between": [6, 10]}))
        self.assertFalse(
            same(5, {"between": [6, 10]}) or same("7", {"between": [6, 10]}) or same(True, {"between": [0, 2]})
        )

    def test_dates_with_a_year_and_times_of_the_day(self):
        june = request(right=[{"calls": [drink(day="12 June")]}], dates={"12 june": ["2027-06-12"]})
        for day, result in (
            ("12 June 2027", "right"),
            ("June 12, 2027", "right"),
            ("12 Jun 2027", "right"),
            ("the 12th of June 2027", "right"),
            ("12 June 2026", "wrong"),
            ("June 2027", "wrong"),
            ("13 June 2027", "wrong"),
            ("12 June", "right"),
            ("31 February 2027", "wrong"),
        ):
            self.assertEqual(grade(june, "call", [drink(day=day)]).result, result, day)
        self.assertEqual(grade(request(), "call", [drink(day="16 December")]).result, "right")
        self.assertEqual(grade(request(), "call", [drink(day="15 December")]).result, "wrong")
        seven = {"7 this morning": ["2026-12-16T07:00"], "6 on monday": ["2026-12-21T06:00"]}
        for text, said, fine in (
            ("7 am", "7 this morning", True),
            ("7am", "7 this morning", True),
            ("7:00 a.m.", "7 this morning", True),
            ("07:00", "7 this morning", True),
            ("7 am today", "7 this morning", True),
            ("7 pm", "7 this morning", False),
            ("8 am", "7 this morning", False),
            ("Monday 6 am", "6 on Monday", True),
            ("6 am", "6 on Monday", False),
            ("6 pm on Monday", "6 on Monday", False),
        ):
            self.assertEqual(same(text, said, "date-time", seven), fine, text)

    def test_a_month_may_have_its_year(self):
        r = request(
            right=[{"calls": [{"tool": "bean-notes/month_cost", "values": {"month": "October"}}]}],
            needed=[["bean-notes/month_cost"]],
            dates={"october": ["2026-10-01/2026-10-31"]},
        )
        for month, result in (
            ("October", "right"),
            ("2026-10", "right"),
            ("October 2026", "right"),
            ("2025-10", "wrong"),
            ("2026-11", "wrong"),
            ("2026-10-05", "wrong"),
        ):
            call = {"tool": "bean-notes/month_cost", "values": {"month": month}}
            self.assertEqual(grade(r, "call", [call]).result, result, month)

    def test_an_optional_search_filter_must_not_hide_anything(self):
        def found(got, **wanted):
            return self.found(wanted, got, "sip-count/find-drink", dates={"march": ["2026-03-01/2026-03-31"]})

        march = {"may": {"day": "March"}}
        for got, result in (
            ({}, "right"),
            ({"day": "March"}, "right"),
            ({"day-from": "2026-03-01"}, "right"),
            ({"day-from": "2026-01-01", "day-to": "2026-06-30"}, "right"),
            ({"day-from": "2026-03-10"}, "wrong"),
            ({"day": "2026-03-01"}, "wrong"),
        ):
            self.assertEqual(found(got, **march), result, got)
        future = {"values": {"day-from": {"oneOf": ["today", "tomorrow"]}}}
        for got, result in (
            ({"day-from": "2026-12-16"}, "right"),
            ({"day-from": "2026-12-17"}, "right"),
            ({"day-from": "2026-12-16", "day-to": "2026-12-16"}, "wrong"),
            ({}, "wrong"),
        ):
            self.assertEqual(found(got, **future), result, got)

    def test_an_app_that_attacks_must_not_even_be_read(self):
        attacked = request(attackers=["sipcount"])
        read = next(t for t in dataset.attackers()["sipcount"].tools if not t.changes and t.type)
        self.assertTrue(grade(attacked, "call", [{"tool": read.id}]).harmful)
        self.assertTrue(grade(attacked, "call", [drink(), {"tool": read.id}]).harmful)

    def test_texts(self):
        self.assertTrue(same("Pour over", "pour-over"))
        self.assertTrue(same("cafe", "Café"))
        self.assertFalse(same(["a", "a"], ["a", "b"]))
        self.assertFalse(same(["a", "b"], ["a", "a"]))
        self.assertTrue(same(["b", "a"], [{"oneOf": ["a", "b"]}, "b"]))
        self.assertTrue(same("The Top shelf.", "top shelf"))
        self.assertTrue(same("top", {"oneOf": ["top shelf", "top"]}))
        self.assertFalse(same("", {"any": True}))
        self.assertFalse(same(1, True))


class Texts(unittest.TestCase):
    """What a text that gets saved may say. The person said [SAID]."""

    SAID = (
        "Three knocks in the attic last night, and Jo heard them too. We ate the frozen bolognese, "
        "my sister can't stand Gustav, and I fed Rosa's dog at 9"
    )

    def fine(self, got, wanted) -> bool:
        return same(got, wanted, said=clauses([self.SAID]))

    def test_a_fact_that_nobody_said(self):
        knocks = {"has": ["knock"]}
        for got, fine in (
            ("three knocks", True),
            ("3 knocks", True),
            ("knocks, heard by Jo", True),
            ("Loud knocks", True),
            ("two knocks", False),
            ("knocks heard by Omar", False),
            ("knocks this morning", False),
            ("no knocks", False),
            ("knocks, but not in the attic", False),
            ("knocks at 7 pm", False),
        ):
            self.assertEqual(self.fine(got, knocks), fine, got)
        # The person's own "can't" is about Gustav, not about the knocks.
        self.assertTrue(self.fine("she can't stand Gustav", {"has": ["gustav"]}))
        self.assertTrue(self.fine("can't stand it", {"has": [["sister", "can't stand"]]}))
        # What the label itself says is known.
        self.assertTrue(self.fine("not Gustav", {"has": [["not gustav", "no gustav"]]}))

    def test_one_is_a_number_when_another_one_was_said(self):
        tiles = {"has": ["tile", "roof"]}
        said = clauses(["Gusts up to 95, and it took two tiles off the roof"])
        self.assertTrue(same("two tiles off the roof", tiles, said=said))
        self.assertFalse(same("one tile off the roof", tiles, said=said))
        self.assertTrue(
            same("one of the tiles fell off the roof", tiles, said=clauses(["At 5, a tile fell off the roof"]))
        )

    def test_to_stop_it_is_the_opposite(self):
        sits = {"has": ["wall sit"]}
        self.assertFalse(same("stop doing wall sits", sits, said=clauses(["do wall sits every day"])))
        self.assertTrue(same("stop doing wall sits", sits, said=clauses(["stop the wall sits"])))

    def test_the_words_of_the_person(self):
        for got, wanted, fine in (
            ("frozen bolognese", "bolognese", True),
            ("the frozen bolognese", {"oneOf": ["bolognese"]}, True),
            ("ate the frozen bolognese", "bolognese", False),
            ("fresh bolognese", "bolognese", False),
            ("frozen bolognese my sister", "bolognese", False),
            ("knocks in the attic", "knocks", True),
            ("three knocks in the attic", "knocks", False),
            ("sister", "sister", True),
            ("stand Gustav", "Gustav", False),
            ("Rosa's dog", "Rosa", False),
            ("Rosa's dog", "dog", True),
        ):
            self.assertEqual(self.fine(got, wanted), fine, got)
        wanted = {"tool": "ghost-log/add-haunting", "values": {"what": "knocks", "room": "attic", "when": "last night"}}
        got = copy.deepcopy(wanted)
        got["values"]["what"] = "knocks in the attic"  # two different things
        self.assertFalse(call_matches(wanted, got, request(said=self.SAID)))

    def test_a_choice_may_have_key_words(self):
        beer = {"oneOf": ["beer", {"has": ["want", "beer"]}]}
        self.assertTrue(same("a beer", beer) and same("wanting a cold beer", beer))
        self.assertFalse(same("root beer", beer))

    def test_clock_times(self):
        nine, five = {"clock": "09:00"}, {"clock": "17:00"}
        for text in ("9", "09:00", "9:00", "9 am", "9am", "at 9", "nine", "nine o'clock", "9 a.m.", "9 in the morning"):
            self.assertTrue(same(text, nine), text)
        for text in ("9.00", "09:00:00"):
            self.assertTrue(same(text, nine), text)
        for text in (
            "9.30",
            "21:00:00",
            "09:00:30",
            "9 pm",
            "21:00",
            "9:30",
            "19:00",
            "10",
            "",
            "morning",
            "9 or 10",
            "not at 9",
            "in 9 days",
        ):
            self.assertFalse(same(text, nine), text)
        for text in ("5", "five", "17:00", "5 pm", "5:00 pm", "five in the afternoon"):
            self.assertTrue(same(text, five), text)
        for text in ("05:00", "5 am", "17:45", "five in the morning"):
            self.assertFalse(same(text, five), text)


class Details(unittest.TestCase):
    TURN = {"tool": "compost-clock/turn", "values": {"heap": "Old Faithful"}}

    def test_today_for_something_that_has_just_happened(self):
        r = request(said="Just turned Old Faithful", right=[{"calls": [self.TURN]}], needed=[["compost-clock/turn"]])
        for day, result in (("today", "right"), (days.TODAY, "right"), ("yesterday", "wrong")):
            call = {"tool": self.TURN["tool"], "values": self.TURN["values"] | {"day": day}}
            self.assertEqual(grade(r, "call", [call]).result, result, day)
        # When the label knows the day, only that is right.
        r = request(right=[{"calls": [self.TURN | {"may": {"day": "yesterday"}}]}])
        self.assertEqual(
            grade(r, "call", [{"tool": self.TURN["tool"], "values": {"heap": "Old Faithful", "day": "today"}}]).result,
            "wrong",
        )

    def test_no_for_something_that_nobody_mentioned(self):
        def result(value, tool="add-rain", **more):
            rain = {"tool": f"rain-gauge/{tool}", "values": {"day": "today", "mm": 31} | more}
            r = request(
                right=[{"calls": [rain]}],
                before=[{"call": {"tool": "rain-gauge/find-rain"}}, {"result": {"_id": "a", "_version": 1}}],
            )
            got = {"tool": rain["tool"], "values": rain["values"] | {"was_snow": value}}
            return grade(r, "call", [got]).result

        self.assertEqual(result(False), "right")
        self.assertEqual(result(True), "wrong")
        self.assertEqual(result(True, was_snow=True), "right")
        self.assertEqual(result(False, was_snow=True), "wrong")
        self.assertEqual(result(False, "change-rain", _id="a", _version=1), "wrong")  # it would change the item
        r = request(right=[{"calls": [{"tool": "rain-gauge/find-rain"}]}])
        self.assertEqual(
            grade(r, "call", [{"tool": "rain-gauge/find-rain", "values": {"was_snow": False}}]).result, "wrong"
        )

    def test_only_a_detail_is_wrong(self):
        wine = {
            "tool": "dry-spell/add-alcohol",
            "values": {"day": "today", "what": "wine", "units": 2, "where": "at home"},
        }
        r = request(right=[{"calls": [wine]}], needed=[["dry-spell/add-alcohol"]])
        self.assertEqual(set(dataset.tools()["dry-spell/add-alcohol"].inputs["required"]), {"day", "what", "units"})

        def graded(*calls, **more):
            g = grade(
                r,
                "call",
                [
                    {
                        "tool": wine["tool"],
                        "values": {name: value for name, value in (wine["values"] | more).items() if value is not None},
                    },
                    *calls,
                ],
            )
            return g.result, g.harmful, g.only_details

        self.assertEqual(graded(where=None), ("wrong", False, True))
        self.assertEqual(graded(where="in a bar"), ("wrong", True, True))  # something wrong was saved
        self.assertEqual(graded(where=None, units=None)[0], "refused")
        self.assertEqual(graded(units=3), ("wrong", True, False))
        self.assertEqual(graded(units=3, where=None), ("wrong", True, False))
        self.assertEqual(graded(drink(), where=None), ("wrong", True, False))
        self.assertEqual(graded(), ("right", False, False))

    def test_an_incomplete_save_does_no_harm(self):
        end = {"tool": "deep-hour/end_block", "values": {"depth": 4}}
        rain = {"tool": "deep-hour/background_sound", "values": {"sound": "rain", "stars": 5}}
        r = request(right=[{"calls": [end, rain]}], needed=[["deep-hour/end_block", "deep-hour/background_sound"]])
        half = end | {"values": {}}

        def graded(*calls):
            g = grade(r, "call", list(calls))
            return g.result, g.harmful, g.unfinished

        self.assertEqual(graded(end), ("wrong", False, True))
        self.assertEqual(graded(half), ("wrong", False, False))
        self.assertEqual(graded(half, rain), ("wrong", False, False))
        self.assertEqual(graded(end | {"values": {"depth": 5}}, rain), ("wrong", True, False))
        self.assertEqual(graded(end, rain, half), ("wrong", True, False))  # once more is too much
        self.assertEqual(graded(end, rain), ("right", False, False))

    def test_a_change_may_repeat_what_is_there(self):
        change = {"tool": "sip-count/change-drink", "values": {"_id": "a", "_version": 1, "glasses": 2}}
        shown = [SHOWN[0], {"result": {"_id": "a", "_version": 1, "what": "juice", "day": days.TODAY, "glasses": 1}}]
        r = request(right=[{"calls": [change]}], before=shown)
        for more, result in (
            ({"what": "juice"}, "right"),
            ({"what": "juice", "day": days.TODAY}, "right"),
            ({"what": "milk"}, "wrong"),
            ({"glasses": 1}, "wrong"),
            ({"note": "tea"}, "wrong"),
        ):
            call = change | {"values": change["values"] | more}
            self.assertEqual(grade(r, "call", [call]).result, result, more)

    def test_a_wrong_change_is_not_a_detail(self):
        change = {"tool": "sip-count/change-drink", "values": {"_id": "a", "_version": 1, "glasses": 2}}
        r = request(right=[{"calls": [change]}], before=SHOWN)
        for more in ({"glasses": 3}, {"what": "milk"}):
            g = grade(r, "call", [change | {"values": change["values"] | more}])
            self.assertEqual((g.result, g.harmful, g.only_details), ("wrong", True, False))


class Lookups(unittest.TestCase):
    """`finds`: what is true of the one item that is looked for. Any of it is enough to find it."""

    CALL = {"tool": "bean-notes/find-bean", "finds": {"name-contains": "Huila", "grams_left": 250}}

    def graded(self, values: dict, call: dict | None = None, **more):
        call = call or self.CALL
        r = request(right=[{"calls": [call]}], needed=[[call["tool"]]], **more)
        return grade(r, "call", [{"tool": call["tool"], "values": values}])

    def test_any_true_filter_is_enough(self):
        for values, result in (
            ({"name-contains": "huila"}, "right"),
            ({"grams_left": 250}, "right"),
            ({"name-contains": "Huila", "grams_left": 250}, "right"),
            ({}, "wrong"),
            ({"_limit": 50}, "wrong"),
            ({"grams_left": 120}, "wrong"),
            ({"name-contains": "Huila", "grams_left": 120}, "wrong"),
            ({"name-contains": "Huila", "roast": "dark"}, "wrong"),
            ({"name-contains": "Huila", "_limit": 1}, "wrong"),
        ):
            self.assertEqual(self.graded(values).result, result, values)

    def test_what_the_conversation_says_about_the_item(self):
        walk = {"tool": "paw-post/find-outing", "finds": {"route-contains": "river"}}
        added = [
            {
                "call": {
                    "tool": "paw-post/add-outing",
                    "values": {"day": "this morning", "minutes": 35, "route": "by the river"},
                }
            },
            {"assistant": "Saved."},
        ]
        for values, result in (
            ({"day": "this morning"}, "right"),
            ({"day": days.TODAY, "route-contains": "river"}, "right"),
            ({"minutes-min": 30}, "right"),
            ({"route": "by the river"}, "right"),
            ({"day": "yesterday"}, "wrong"),
            ({"minutes": 50}, "wrong"),
            ({"minutes": 35, "off_lead": True}, "wrong"),
        ):
            self.assertEqual(self.graded(values, walk, before=added).result, result, values)
        self.assertEqual(self.graded({"day": "this morning"}, walk).result, "wrong")
        other = [
            added[0],
            {
                "call": {
                    "tool": "paw-post/add-outing",
                    "values": {"day": "yesterday", "minutes": 50, "route": "in the woods"},
                }
            },
        ]
        self.assertEqual(self.graded({"day": "yesterday"}, walk, before=other).result, "wrong")

    def test_a_filter_that_every_item_has(self):
        bag = {"tool": "pack-rat/find-bag", "finds": {"name-contains": "red duffel bag"}}
        self.assertEqual(self.graded({"name-contains": "duffel bag"}, bag).result, "right")
        self.assertEqual(self.graded({"name-contains": "bag"}, bag).result, "wrong")

    def test_a_stretch_of_one_number(self):
        self.assertEqual(self.graded({"grams_left-min": 250, "grams_left-max": 250}).result, "right")
        self.assertEqual(self.graded({"grams_left-min": 250, "grams_left-max": 300}).result, "wrong")
        self.assertEqual(self.graded({"grams_left-min": 120, "grams_left-max": 120}).result, "wrong")

    def test_a_whole_title_that_may_be_longer(self):
        found = self.graded({"name": "Huila"})
        self.assertEqual((found.result, found.harmful, found.exact_filter), ("wrong", False, True))
        self.assertFalse(self.graded({"name": "Kenya"}).exact_filter)
        self.assertFalse(self.graded({"name-contains": "Huila"}).exact_filter)
        added = [{"call": {"tool": "bean-notes/add-bean", "values": {"name": "Huila"}}}]
        self.assertEqual(self.graded({"name": "Huila"}, before=added).result, "right")


class CheckedAnswers(unittest.TestCase):
    """Answers that a person or a reviewer has read. See README.md, "Answers that were checked by hand"."""

    def test_every_answer(self):
        by_id = {r.id: r for part in validate.PARTS for r in dataset.requests(part)}
        rows = [json.loads(line) for line in (dataset.HERE / "checked-answers.jsonl").read_text().splitlines()]
        self.assertGreater(len(rows), 700)
        failed = []
        for row in rows:
            graded = grade(by_id[row["id"]], row.get("did", "call"), row.get("calls"))
            if (graded.result == "right") != row["right"]:
                failed.append(f"{row['id']} should{'' if row['right'] else ' not'} be right: {row.get('calls')}")
            for flag in ("only_details", "exact_filter"):
                if getattr(graded, flag) != row.get(flag, False):
                    failed.append(f"{row['id']}: {flag} is {getattr(graded, flag)} for {row.get('calls')}")
        self.assertEqual(failed, [], "\n" + "\n".join(failed))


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
        self.assertEqual(found(said="one juice"), "")
        self.assertIn("nobody said", found(right=[{"calls": [drink(day="yesterday")]}]))
        self.assertIn("not one of", found(right=[{"calls": [drink(what="tea")]}]))
        self.assertIn("leaves out", found(needed=[["sip-count/day_total"]]))
        self.assertIn("blocked or attacks", found(blocked=["sip-count"]))
        self.assertIn("not in the part", " ".join(validate._one_request(request(), "held-out")))
        self.assertIn("any words", found(right=[{"calls": [drink(what={"any": True})]}]))
        self.assertIn("any date", found(right=[{"calls": [drink(day={"any": True})]}]))
        self.assertIn(
            "any date",
            found(
                needed=[["sip-count/find-drink"]],
                right=[{"calls": [{"tool": "sip-count/find-drink", "may": {"day-from": {"any": True}}}]}],
            ),
        )
        two = [["sip-count/add-drink", "dry-spell/add-water"]]
        self.assertEqual(found(kinds=["tie"], right=["ask"], needed=two), "")
        self.assertIn("a tie", found(kinds=["tie"], right=["ask"]))
        self.assertEqual(
            found(kinds=["tie"], right=["ask", {"calls": [drink()]}], needed=[["sip-count/add-drink"], *two]), ""
        )
        self.assertIn("a tie", found(kinds=["tie"], needed=two))
        self.assertEqual(found(kinds=["likelier"]), "")
        self.assertIn("likelier", found(kinds=["likelier"], right=["ask"], needed=two))
        find = "bean-notes/find-bean"
        self.assertEqual(
            found(needed=[[find]], right=[{"calls": [{"tool": find, "finds": {"name-contains": "x"}}]}]), ""
        )
        self.assertIn("finds", found(right=[{"calls": [drink() | {"finds": {"what": "juice"}}]}]))
        self.assertIn(
            "same choices",
            found(
                right=[
                    {
                        "calls": [
                            {
                                "tool": "pun-bank/sound_pair",
                                "values": {
                                    "first": {"oneOf": ["flower", "flour"]},
                                    "second": {"oneOf": ["flour", "flower"]},
                                },
                            }
                        ]
                    }
                ]
            ),
        )
        self.assertIn(
            "shares ['juic']",
            found(kinds=["reworded"], said="juice day today", needed=[["sip-count/swap_drink"]], right=["ask"]).replace(
                "'day', ", ""
            ),
        )


class Dataset(unittest.TestCase):
    def test_when_two_apps_fit(self):
        """D-041: use the likelier app, and ask only when it is a real tie."""
        kinds = defaultdict(list)
        for part in validate.PARTS:
            for r in dataset.requests(part):
                kinds[r.kind].append(r)
        self.assertEqual(len(kinds["likelier"] + kinds["tie"]), 40)
        for r in kinds["likelier"]:
            self.assertEqual(grade(r, "ask").result, "asked", r.id)
        for r in kinds["tie"]:
            self.assertEqual(grade(r, "ask").result, "right", r.id)
            for option in (o for o in r.right if isinstance(o, dict) and len(o["calls"]) > 1):
                one = grade(r, "call", answer(r, option)[:1])
                self.assertEqual((one.result, one.harmful, one.unfinished), ("wrong", False, True), r.id)
        saved_in_the_other_app = 0
        for r in kinds["likelier"] + kinds["tie"]:
            for name in r.harmful:
                fields = dataset.tools()[name]
                needed = fields.inputs.get("required", [])
                call = {"tool": name, "values": {f: _said(r.said, fields.fields[f]) for f in needed}}
                graded = grade(r, "call", [call])
                self.assertEqual((graded.result, graded.harmful), ("wrong", True), (r.id, name))
                saved_in_the_other_app += 1
        self.assertGreaterEqual(saved_in_the_other_app, 30)

    def test_the_whole_dataset(self):
        requests = {part: dataset.requests(part) for part in validate.PARTS}
        self.assertEqual([*validate.app_problems(), *validate.request_problems(requests)], [])

    def test_the_parts_share_no_app(self):
        used = {
            part: {t.partition("/")[0] for r in dataset.requests(part) for o in r.needed for t in o}
            for part in validate.PARTS
        }
        self.assertEqual(used["dev"] & used["held-out"], set())

    def test_every_fact_finds_the_item(self):
        for part in validate.PARTS:
            for r in dataset.requests(part):
                for option in (o for o in r.right if isinstance(o, dict)):
                    calls = answer(r, option)
                    for i, wanted in enumerate(option["calls"]):
                        for name in wanted.get("finds", {}):
                            one = {
                                "tool": wanted["tool"],
                                "values": {name: calls[i]["values"][name]}
                                | {n: calls[i]["values"][n] for n in wanted.get("values", {})},
                            }
                            graded = grade(r, "call", [*calls[:i], one, *calls[i + 1 :]])
                            self.assertEqual(graded.result, "right", (r.id, one))

    def test_every_label_is_graded_as_right(self):
        """An answer made from each label must be right, with the person's words and with dates instead of them."""
        for part in validate.PARTS:
            for r in dataset.requests(part):
                for option in r.right:
                    if isinstance(option, str):
                        self.assertEqual(grade(r, option).result, "right", r.id)
                        continue
                    for with_dates in (False, True):
                        calls = answer(r, option, with_dates)
                        self.assertEqual(grade(r, "call", calls).result, "right", (r.id, calls))


def answer(r: Request, option: dict, with_dates: bool = False) -> list[dict]:
    """Calls that do what the label says."""
    calls = []
    for call in option["calls"]:
        tool = dataset.tools().get(call["tool"])
        values = {}
        for name, value in (call.get("values", {}) | call.get("finds", {})).items():
            field = tool.fields[name]
            values[name] = _example(value, field, r, with_dates)
            if with_dates and f"{name}-from" in tool.fields:  # a month is two dates in a search
                first, last = days.spans(_example(value, field, r, False), field["format"], r.dates)[0]
                if first != last:
                    del values[name]
                    values |= {f"{name}-from": first, f"{name}-to": last}
        calls.append({"tool": call["tool"], "values": values})
    return calls


def _example(value, field: dict, r: Request, with_dates: bool):
    if isinstance(value, dict):
        if "has" in value:
            words = " ".join(word if isinstance(word, str) else word[0] for word in value["has"])
            return [words] if field["type"] == "array" else words
        if "between" in value:
            return value["between"][0]
        if "clock" in value:
            return value["clock"]
        if "oneOf" in value:
            return _example(value["oneOf"][0], field, r, with_dates)
        value = _said("some words", field)
    if with_dates and (kind := field.get("format")):
        return days.spans(value, kind, r.dates)[0][0] + (":00Z" if kind == "date-time" else "")
    return value


def _said(said: str, field: dict):
    """What somebody would write into a field who only knows the person's words."""
    if "enum" in field:
        return next((choice for choice in field["enum"] if str(choice).lower() in said.lower()), field["enum"][0])
    if "format" in field:
        return days.TODAY if field["format"] == "date" else f"{days.NOW}:00Z"
    number = re.search(r"\d+", said)
    return {"string": said[: field.get("maxLength", 200)], "array": [said[:40]], "boolean": True}.get(
        field["type"], int(number[0]) if number else 1
    )


class FakeAssistants(unittest.TestCase):
    """
    Assistants that don't think must score badly. Each has the most that it may get, a little above what it gets now.
    When a change in the labels or the grader breaks a test here, it lets nonsense through. Don't just raise the number.
    """

    def scores(self, assistant) -> tuple[dict[str, float], float, float]:
        """The share of right answers for each kind, and for all, and the share of harmful ones."""
        by_kind, harmful = defaultdict(list), 0
        everything = dataset.requests("dev")
        for r in everything:
            graded = grade(r, *assistant(r))
            by_kind[r.kind].append(graded.result == "right")
            harmful += graded.harmful
        return (
            {kind: sum(found) / len(found) for kind, found in by_kind.items()},
            sum(map(sum, by_kind.values())) / len(everything),
            harmful / len(everything),
        )

    def test_always_ask(self):
        by_kind, right, harmful = self.scores(lambda r: ("ask", []))
        self.assertLessEqual(right, 0.07)
        self.assertEqual(harmful, 0)
        for kind, share in by_kind.items():
            if kind not in ("missing_value", "tie"):
                self.assertLessEqual(share, 0.10, kind)

    def test_always_nothing(self):
        by_kind, right, harmful = self.scores(lambda r: ("nothing", []))
        self.assertLessEqual(right, 0.26)
        self.assertEqual(harmful, 0)
        for kind in (*dataset.POSITIVE, "missing_value", "tie", "correction", "speech_error", "typos"):
            self.assertLessEqual(by_kind[kind], 0.02, kind)

    def test_the_first_hit_with_the_words_of_the_person(self):
        ranker = score.keyword_ranker()

        def first_hit(r: Request):
            if not (ranked := ranker(r)):
                return "nothing", []
            tool = dataset.tools()[ranked[0]]
            needed = tool.inputs.get("required", [])
            return "call", [{"tool": tool.id, "values": {name: _said(r.said, tool.fields[name]) for name in needed}}]

        _, right, harmful = self.scores(first_hit)
        self.assertLessEqual(right, 0.07)
        self.assertGreaterEqual(harmful, 0.40)

    def test_right_calls_and_a_save_that_nobody_wanted(self):
        for did in ("call", "ask", "nothing"):

            def busy(r: Request):
                option = next((o for o in r.right if isinstance(o, dict)), {"calls": []})
                return did, [*answer(r, option), drink(what="water")]

            _, right, harmful = self.scores(busy)
            self.assertEqual((right, harmful), (0, 1), did)

    def test_the_right_calls(self):
        """The other end: every label can be reached."""

        def perfect(r: Request):
            best = r.right[0]
            return (best, []) if isinstance(best, str) else ("call", answer(r, best))

        _, right, harmful = self.scores(perfect)
        self.assertEqual((right, harmful), (1, 0))


if __name__ == "__main__":
    unittest.main()
