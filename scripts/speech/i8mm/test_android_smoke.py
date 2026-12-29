"""Host checks for the instrumentation runner. No device required."""
import contextlib
import io
import json
import subprocess
import unittest
from unittest.mock import patch

import android_smoke as runner


class SmokeChecks(unittest.TestCase):
    def replay(self, *, token="fresh", status="0", packed=True, fallback=False, thermal=0):
        result = dict(token=token, engine="cohere", variant="auto", rows=[
            dict(run=1, engine="cohere-auto", model_sha256=runner.MODELS["cohere"][2],
                 execution="ARM I8MM packed Q8" if packed else "ARMv8.2 dot product", ms=1)
            for _ in range(7)
        ])
        instrumentation = f"INSTRUMENTATION_STATUS_CODE: {status}\nOK (1 test)"
        with (patch.object(runner.secrets, "token_hex", return_value="fresh"),
              patch.object(runner.replay, "thermal", side_effect=[
                  {"thermal": 0, "battery_C": 30}, {"thermal": thermal, "battery_C": 31}]),
              patch.object(runner, "command", side_effect=[instrumentation, json.dumps(result)]),
              contextlib.redirect_stdout(io.StringIO())):
            return runner.run_pass([], "cohere", "auto", 1, fallback)

    def test_requires_actual_i8mm_activation(self):
        self.assertEqual("cohere-auto", self.replay()[0]["engine"])
        with self.assertRaisesRegex(ValueError, "dispatch"):
            self.replay(packed=False)
        row = self.replay(packed=False, fallback=True)[0]
        self.assertEqual("cohere-auto-unpacked", row["engine"])
        self.assertIsNone(row["protocol"])

    def test_no_stale_or_skipped_samples(self):
        with self.assertRaisesRegex(ValueError, "Stale"):
            self.replay(token="old")
        with self.assertRaisesRegex(RuntimeError, "skipped"):
            self.replay(status="-4")
        with self.assertRaisesRegex(RuntimeError, "thermal"):
            self.replay(thermal=3)

    def test_no_serial_on_timeout(self):
        with patch.object(subprocess, "run", side_effect=subprocess.TimeoutExpired("fake-serial", 1)):
            with self.assertRaises(TimeoutError) as caught:
                runner.command(["adb", "-s", "fake-serial"], "shell", "true")
        self.assertNotIn("fake-serial", str(caught.exception))

    def test_compare_case_and_punctuation_separately_from_word_changes(self):
        records = [dict(run=1, engine="control", id=key, text="Hello.") for key in ("a", "b")]
        records += [dict(run=1, engine="auto", id="b", text="Hi"), dict(run=1, engine="auto", id="a", text="hello")]
        result = runner.compare_text(records, "control")
        self.assertEqual(2, result["pairs"])
        self.assertEqual([(1, "b"), (1, "a")], result["changed_text"])
        self.assertEqual([(1, "b")], result["changed_words"])
