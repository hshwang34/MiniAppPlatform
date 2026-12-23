import re
import unittest

from cases import CASES, TOOLS, Call
from grade import grade, report, run


def case(request):
    return next(c for c in CASES if c.request == request)


class Cases(unittest.TestCase):
    def test_there_are_thirty_with_five_known_tools_each(self):
        self.assertEqual(30, len(CASES))
        self.assertEqual(30, len({c.request for c in CASES}))
        for c in CASES:
            self.assertEqual(5, len(set(c.shown)), c.request)
            self.assertLessEqual({*c.shown, *(r.tool for r in c.right)}, TOOLS.keys(), c.request)
            self.assertLessEqual({r.tool for r in c.right}, set(c.shown), c.request)

    def test_every_right_answer_is_graded_as_right(self):
        for c in CASES:
            for right in c.right:
                call = Call(right.tool, {k: "a long walk" if v is ... else v for k, v in right.values.items()})
                self.assertTrue(grade(c, [call]).right, (c.request, call))

    def test_lazy_answers_score_badly(self):
        never = run(lambda request, tools: [])
        first = run(lambda request, tools: [Call(tools[0]["name"])])
        self.assertEqual(8, sum(g.right for _, _, g in never))
        self.assertEqual(0, sum(g.right for _, _, g in first))
        self.assertIn("should not have: 8 of 8", report(first))


class Grading(unittest.TestCase):
    def test_a_wrong_value_is_the_right_tool_filled_in_wrongly(self):
        g = grade(case("Coffee was 4.50"), [Call("spend_add", {"amount": 45, "what": "coffee"})])
        self.assertEqual((True, True, False), (g.chosen, g.valid, g.filled))

    def test_a_field_or_choice_the_tool_does_not_have_is_not_valid(self):
        c = case("Set my mood today to good")
        self.assertFalse(grade(c, [Call("mood_add_day", {"mood": "happy"})]).valid)
        self.assertFalse(grade(c, [Call("mood_add_day", {"mood": "good", "stars": 5})]).valid)
        self.assertFalse(grade(c, [Call("mood_add_day", {})]).valid)

    def test_an_invented_value_is_wrong(self):
        call = Call("books_add", {"title": "Dune", "author": "Frank Herbert"})
        self.assertFalse(grade(case("Add Dune to my book shelf"), [call]).right)

    def test_a_second_call_or_a_tool_that_was_not_shown_is_wrong(self):
        c = case("Undo that")
        self.assertFalse(grade(c, [Call("undo_last"), Call("undo_last")]).chosen)
        self.assertFalse(grade(c, [Call("books_add", {"title": "x"})]).chosen)

    def test_small_words_and_capitals_do_not_matter(self):
        self.assertTrue(grade(case("Who has my tent?"), [Call("loans_find", {"thing": "My tent"})]).right)

    def test_a_call_when_nothing_fits_is_wrong(self):
        self.assertFalse(grade(case("Call my mother"), [Call("loans_find", {"person": "mother"})]).chosen)


def by_words(request, tools):
    """Takes the tool that shares most words with the request. It can't fill anything in or decline."""
    words = set(re.findall(r"\w+", request.lower()))
    return [Call(max(tools, key=lambda t: len(words & set(re.findall(r"\w+", t["description"].lower()))))["name"])]


if __name__ == "__main__":
    unittest.main(exit=False)
    print("\nWord matching only, no model:\n" + report(run(by_words)))
