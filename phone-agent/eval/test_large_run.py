import unittest
from collections import Counter
from types import SimpleNamespace

from grade_large import read_calls, weighted, what_it_did
from run_large import compact, sample, turns

FIELDS = {
    "sip-count/add-drink": {"glasses": {"type": "number"}, "cold": {"type": "boolean"}, "with": {"type": "array"}}
}


class Reading(unittest.TestCase):
    def test_values_get_the_type_of_their_field(self):
        reply = (
            "<tool_call><function=sip-count__add-drink><parameter=glasses>2</parameter><parameter=cold>True"
            '</parameter><parameter=with>["ice"]</parameter><parameter=note>7</parameter></function></tool_call>'
        )
        self.assertEqual(
            [{"tool": "sip-count/add-drink", "values": {"glasses": 2, "cold": True, "with": ["ice"], "note": "7"}}],
            read_calls(reply, FIELDS),
        )

    def test_a_value_of_the_wrong_type_stays_as_it_is(self):
        reply = '<function name="sip-count__add-drink"><param name="glasses">two</param></function>'
        self.assertEqual("two", read_calls(reply, FIELDS)[0]["values"]["glasses"])

    def test_half_a_call_is_a_mistake_and_not_silence(self):
        self.assertEqual([{}], read_calls("<tool_call><function=sip-count__add-dr", FIELDS))

    def test_a_reply_in_words_is_a_question_or_not(self):
        self.assertEqual("ask", what_it_did("Which bean?", []))
        self.assertEqual("nothing", what_it_did("I can't send messages.", []))
        self.assertEqual("call", what_it_did("Which bean?", [{}]))
        self.assertEqual("ask", what_it_did("Please provide the name of the build.", []))

    def test_an_offer_after_a_no_is_not_a_question(self):
        self.assertEqual("nothing", what_it_did("I don't have a tool for that. Shall I look for a book?", []))

    def test_thinking_before_the_reply_does_not_count(self):
        self.assertEqual("nothing", what_it_did("Which tool? None fits.</think>No app keeps that.", []))

    def test_a_common_kind_weighs_more_than_a_rare_one(self):
        kinds = {"plain": Counter({"of": 4, "right": 4}), "quoted": Counter({"of": 4, "right": 0})}
        self.assertEqual(0.9, weighted(kinds, Counter({"plain": 90, "quoted": 10, "typos": 5}), "right"))


class Preparing(unittest.TestCase):
    def tool(self, name, fields, kind="bean"):
        return SimpleNamespace(
            id=f"beans/{name}",
            name=name,
            type=kind,
            partner=None,
            description="Finds beans.",
            inputs={"type": "object", "properties": fields, "additionalProperties": False},
        )

    def test_a_find_tool_keeps_only_the_loose_text_filter(self):
        text = {"type": "string"}
        tool = self.tool("find-bean", {"name": text, "name-contains": text, "kind": text, "_cursor": text})
        self.assertEqual(["name-contains", "kind"], list(compact(tool, "Beans")["parameters"]["properties"]))
        self.assertIn("name", tool.inputs["properties"])  # the original is untouched

    def test_other_tools_keep_all_fields_and_name_their_app(self):
        shown = compact(self.tool("roast", {"name": {"type": "string", "title": "Name"}}, None), "Beans")
        self.assertEqual("beans__roast", shown["name"])
        self.assertTrue(shown["description"].startswith("Beans: "))
        self.assertEqual({"name": {"type": "string", "title": "Name"}}, shown["parameters"]["properties"])

    def test_a_result_belongs_to_the_call_before_it(self):
        messages = turns(
            [
                {"person": "Find it"},
                {"call": {"tool": "beans/find-bean", "values": {"kind": "a"}}},
                {"result": {"_id": "b1"}},
                {"assistant": "Here"},
            ]
        )
        self.assertEqual(["user", "assistant", "tool", "assistant"], [m["role"] for m in messages])
        self.assertEqual("beans__find-bean", messages[2]["content"][0]["name"])

    def test_the_sample_is_the_same_every_time(self):
        some = [SimpleNamespace(id=f"{kind}-{i}", kind=kind) for kind in ("a", "b") for i in range(9)]
        chosen = sample(some, 3, set())
        self.assertEqual(chosen, sample(some[::-1], 3, set()))
        self.assertEqual(["a", "a", "a", "b", "b", "b"], [request.kind for request in chosen])


if __name__ == "__main__":
    unittest.main()
