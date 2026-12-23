import unittest

from compare_runs import by_chance, compare
from replay_checks import one_value


class CompareTest(unittest.TestCase):
    def test_counts_only_what_changed(self):
        row = compare([(True, True), (True, False), (False, True), (False, True), (False, False)])
        self.assertEqual((5, 2, 3, 2, 1), tuple(row[k] for k in ("of", "before", "after", "gained", "lost")))

    def test_chance(self):
        self.assertEqual(1.0, by_chance(0, 0))
        self.assertEqual(1.0, by_chance(3, 3))
        self.assertAlmostEqual(0.0625, by_chance(5, 0))
        self.assertAlmostEqual(by_chance(2, 9), by_chance(9, 2))

    def test_a_label_with_no_exact_value(self):
        self.assertEqual("b", one_value({"oneOf": [{"has": [["a"]]}, "b"]}, ""))
        self.assertIsNone(one_value({"has": [["a"]]}, ""))


if __name__ == "__main__":
    unittest.main()
