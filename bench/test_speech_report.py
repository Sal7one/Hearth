"""Run with python -B -m unittest discover -s bench -p test_speech_report.py."""
import io
import unittest

import speech_report as report

MODEL = "whisper-tiny-q5_1"
REFS = ["A word.", "Two more words!"]


def run(variant="baseline", threads=8, ms=100, texts=REFS, **extra):
    return dict(variant=variant, threads=threads, config=variant + (f"-t{threads}" if threads else ""),
                milliseconds=[[ms, ms]], texts=texts, peakMemoryKb=1024, **extra)


def export(runs, model=MODEL):
    return {"schema": 1, "device": {"name": "private", "chip": "chip", "android": "15", "emulator": False},
            "models": {model: runs}}


class SpeechReportTests(unittest.TestCase):
    def test_tstt_exports_compare_threads_within_their_own_model(self):
        base = run(threads=4, implementation="tstt", sha256={"accurate.q8.tstt": "a" * 64})
        other = dict(base, threads=2, config="baseline-t2", milliseconds=[[50, 50]])
        data = export([base, other, other, base], "tstt-parakeet-110m")
        data["models"]["parakeet-tdt-ctc-110m"] = [run(threads=4)] * 2
        result = report.comparison([data], REFS)
        self.assertEqual(2, len(result))
        self.assertEqual(2, result["tstt-parakeet-110m"][1].speedup)
        self.assertTrue(result["tstt-parakeet-110m"][1].recommended)
        self.assertFalse(result["parakeet-tdt-ctc-110m"][0].recommended)
        for mismatch in [run(threads=4), dict(base, implementation="parakeet"),
                         dict(base, sha256={"accurate.q8.tstt": "b" * 64}),
                         dict(base, sha256={}), dict(base, sha256={"x": "short"})]:
            with self.assertRaisesRegex(ValueError, "identities"):
                report.settings("tstt-parakeet-110m", [base, other, other, mismatch], REFS)
        with self.assertRaisesRegex(ValueError, "identities"):
            report.settings("tstt-parakeet-110m", [run(threads=4, implementation="tstt")] * 2, REFS)

    def test_automatic_engines_compare_threads_and_fixed_vosk_reports_only_a_time(self):
        baseline = run(threads=4, loadMs=200, thermalAfter=2)
        candidate = run(threads=2, ms=50)
        data = export([baseline, candidate, candidate, baseline], "phonon-2.5")
        data["models"]["vosk-small-en-us-0.15"] = [run(threads=None)] * 2
        results = report.comparison([data], REFS)
        base, winner = results["phonon-2.5"]
        self.assertEqual((2, .2, .2, .2), (base.max_thermal, base.first_pass_s, base.second_pass_s, base.median_load_s))
        self.assertTrue(winner.recommended)
        self.assertIn("Baseline only | 0.20 s | — | 0.0%", report.markdown(results))

    def test_official_reference_selection_and_scoring(self):
        self.assertEqual(7, len(report.references()))
        self.assertAlmostEqual(0.4, report.wer(REFS, ["A!", "two more extra words"]))
        self.assertEqual(0, report.wer(["IT'S naïve_3"], ["it's NAÏVE 3."]))

    def test_different_second_pass_retains_both_scores_without_recommending(self):
        data = export([run(threads=None), run(threads=None, texts=["word", REFS[1]])], "vosk-small-en-us-0.15")
        row, = report.comparison([data], REFS)["vosk-small-en-us-0.15"]
        self.assertEqual((0, 20, 1), (row.wer_pct, row.second_wer_pct, row.unchanged_on_repeat))
        self.assertFalse(row.stable)
        self.assertFalse(row.recommended)
        self.assertIsNone(row.speedup)

    def test_sums_item_medians_and_compares_exact_text(self):
        candidate = run("dotprod", 4, 50, ["A word", REFS[1]])
        candidate["milliseconds"] = [[10, 1000], [1000, 20], [100, 100]]
        baseline = run()
        baseline["milliseconds"] *= 3
        rows = report.settings(MODEL, [candidate, baseline, baseline, run("dotprod", 4, 50, candidate["texts"])], REFS)
        self.assertIsNone(rows[0].speedup)  # same pass count but one pass has fewer rounds
        rows = report.settings(MODEL, [candidate, baseline, baseline, candidate], REFS)
        self.assertAlmostEqual(.2, rows[0].seconds)
        self.assertTrue(rows[1].recommended)  # tied times favor standard
        rows = report.settings(MODEL, [run(), run(), run("dotprod", 4, 50, candidate["texts"]),
                                       run("dotprod", 4, 50, candidate["texts"])], REFS)
        self.assertEqual((2, 1, 0, True), (rows[1].speedup, rows[1].exact, rows[1].wer_pct, rows[1].recommended))

    def test_timing_needs_original_threads_stability_and_matching_passes(self):
        for base, candidate in [
            ([run()], [run("dotprod")]),
            ([run()] * 2, [run("dotprod")]),
            ([run(threads=2)] * 2, [run("dotprod")] * 2),
            ([run(), run(stable=False)], [run("dotprod")] * 2),
            ([run()] * 2, [run("dotprod", ms=float("nan"))] * 2),
            ([run()] * 2, [run("dotprod", texts=["only one"])] * 2),
            ([run()] * 2, [run("dotprod", ms=0)] * 2),
        ]:
            rows = report.settings(MODEL, base + candidate, REFS)
            self.assertIsNone(rows[1].speedup)
            self.assertFalse(any(row.recommended for row in rows))

    def test_wrong_or_unstable_output_cannot_win(self):
        rows = report.settings(MODEL, [run()] * 2 + [run("dotprod", 4, 10, ["oops", "bad"])] * 2 +
                               [run("i8mm", 4, 5), run("i8mm", 4, 5, ["A word", REFS[1]])], REFS)
        self.assertEqual([True, False, False], [row.recommended for row in rows])
        self.assertFalse(rows[2].stable)

    def test_shipped_i8mm_q8_variant_is_accepted_and_recommended(self):
        base = run(threads=4, ms=120)
        packed = run("i8mm_q8", threads=4, ms=60)
        results = report.comparison([export([base, packed, packed, base], "cohere-transcribe-2.0-nano-q8")], REFS)
        rows = results["cohere-transcribe-2.0-nano-q8"]
        self.assertEqual("i8mm_q8-t4", rows[1].config)
        self.assertAlmostEqual(2.0, rows[1].speedup)
        self.assertTrue(rows[1].recommended)

    def test_published_outputs_have_no_device_details_text_or_raw_errors(self):
        data = export([run()] * 2 + [run("i8mm", 4, 50)] * 2 + [run("vulkan", error="crash /private/key")])
        data["models"]["=private"] = [run()]
        results = report.comparison([data, data], REFS)
        output = io.StringIO()
        report.write_csv(results, output)
        text = output.getvalue() + report.markdown(results)
        self.assertIn("GPU,1,2,crash,", text)
        self.assertIn("2.00×", text)
        self.assertNotIn("private", text)
        self.assertNotIn(REFS[0], text)
        self.assertEqual(3, len(results[MODEL]))

    def test_rejects_conflicts_emulators_and_unknown_configurations(self):
        a = export([run()])
        b = export([run("dotprod", threads=None)], "nemotron-3.5-asr-0.6b")
        self.assertEqual(2, len(report.comparison([a, b], REFS)))
        with self.assertRaises(ValueError):
            report.comparison([a, export([run(ms=1)])], REFS)
        b["device"]["android"] = "14"
        with self.assertRaises(ValueError):
            report.comparison([a, b], REFS)
        a["device"]["emulator"] = True
        with self.assertRaises(ValueError):
            report.comparison([a], REFS)
        with self.assertRaises(ValueError):
            report.comparison([export([run("=private")])], REFS)


if __name__ == "__main__":
    unittest.main()
