"""Small synthetic records exercise scoring only, with no ADB interaction."""
import unittest

import android_replay as runner


class OverlayReplayTest(unittest.TestCase):
    def setUp(self):
        self.clips = {"sample": (3000, ["final", "words"])}
        self.row = dict(id="sample", engine="auto", run=1, platform="test", window_ms=6000, silence_ms=600,
                        model_sha256=runner.DIGEST, drafts=True, execution="live drafts + utterance finals",
                        paced=True, inference_ms=75, load_ms=8, elapsed_ms=3100, text="final words", events=[
                            dict(utterance=1, audio_ms=1200, at_ms=1250, final=False, text="guess"),
                            dict(utterance=1, audio_ms=2000, at_ms=2060, final=True, text="final"),
                            dict(utterance=2, audio_ms=3000, at_ms=3100, final=True, text="words")])

    def score(self):
        return runner.summarize(self.clips, [self.row], "auto", 1, self.row["paced"])

    def test_time_to_first_text_and_final_accuracy_are_independent(self):
        result = self.score()
        self.assertEqual(1250, result["median_first_text_ms"])
        self.assertEqual(2060, result["median_first_final_ms"])
        self.assertEqual(0, result["errors"])
        self.assertEqual(100, result["median_last_final_minus_clip_end_ms"])
        self.assertEqual(1, result["initial_draft_words"])
        self.assertEqual(0, result["initial_prefix_words_kept"])
        self.row["events"][0]["text"] = "FINAL!"
        self.assertEqual(1, self.score()["initial_prefix_words_kept"])
        self.row["paced"] = False
        self.assertNotIn("median_first_text_ms", self.score())

    def test_duplicate_or_late_events_fail(self):
        self.row["events"][-1]["utterance"] = 1
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.score()

    def test_reject_invisible_or_incorrect_preview(self):
        self.row["execution"] = "utterance finals"
        with self.assertRaisesRegex(ValueError, "native preview"):
            self.score()
        self.row["execution"] = "live drafts"
        self.row["events"].pop(0)
        with self.assertRaisesRegex(ValueError, "No early preview"):
            self.score()


if __name__ == "__main__":
    unittest.main()
