"""Exercise the host side of the Android runner without a connected device."""
import unittest

import android


class AndroidRunnerTest(unittest.TestCase):
    def test_comparison_only_changes_cpu_library(self):
        for key, name in (("nano", "transcribe_cpp"), ("nemo", "nemotron")):
            with self.subTest(model=key):
                config = android.RUNNERS[f"hearth-{key}"]
                self.assertIsNone(android.paired_library(f"hearth-{key}"))
                for variant, suffix in (("control", "dotprod"), ("auto", "i8mm_q8")):
                    engine = f"{variant}-{key}"
                    self.assertEqual(config, android.RUNNERS[engine])
                    self.assertEqual(f"libhearth_{name}_{suffix}.so", android.paired_library(engine))
        self.assertIsNone(android.paired_library("speechcpp-i8mm-nemo"))

    def test_preserve_empty_text_and_tabs(self):
        rows = list(android.parse_tsv(
            "a\t12.2\t11\t100\t3264\t\nb\t9\t0\t0\t2100\tuno\tdos\n", ["a", "b"]))
        self.assertEqual(["", "uno\tdos"], [row["text"] for row in rows])
        self.assertEqual(12.2, rows[0]["ms"])

    def test_reject_invalid_timing_order_and_count(self):
        valid = "a\t12.2\t11\t100\t3264\thello\n"
        for data in ("", valid * 2, valid.replace("a", "b"), valid.replace("3264", "0"),
                     valid.replace("12.2", "0"), valid.replace("100", "inf"),
                     valid.replace("11", "nan"), valid.replace("11", "-1")):
            with self.subTest(data=data), self.assertRaises(ValueError):
                list(android.parse_tsv(data, ["a"]))

    def test_require_both_thermal_readings(self):
        self.assertEqual({"thermal": 1, "battery_C": 34.6},
                         android.thermal(lambda _: "Thermal Status: 1\n  temperature: 346"))
        for data in ("", "Thermal Status: 0", "temperature: 333"):
            with self.subTest(data=data), self.assertRaises(RuntimeError):
                android.thermal(lambda _: data)


if __name__ == "__main__":
    unittest.main()
