import unittest

from cases import Call
from run_model import UNREADABLE, read_calls


class Reading(unittest.TestCase):
    def test_lfm3_writes_names_after_an_equals_sign(self):
        reply = "<tool_call>\n<function=water_add>\n<parameter=glasses>\n2\n</parameter>\n</function>\n</tool_call>"
        self.assertEqual([Call("water_add", {"glasses": 2})], read_calls(reply))

    def test_minicpm_writes_names_in_quotes(self):
        reply = '<function name="spend_add"><param name="amount">4.50</param><param name="what"><![CDATA[a & b]]></param></function>'
        self.assertEqual([Call("spend_add", {"amount": 4.5, "what": "a & b"})], read_calls(reply))

    def test_words_are_not_a_call(self):
        self.assertEqual([], read_calls("Which book?"))

    def test_a_call_without_values(self):
        self.assertEqual([Call("undo_last")], read_calls('<function name="undo_last"></function>'))

    def test_half_a_call_is_a_mistake_and_not_silence(self):
        self.assertEqual([Call(UNREADABLE)], read_calls("<tool_call>\n<function=water_add>\n<parameter=gl"))


if __name__ == "__main__":
    unittest.main()
