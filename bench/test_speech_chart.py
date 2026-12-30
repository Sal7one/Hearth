"""Offline checks for the SVG published with the speech measurements."""
import unittest
import xml.etree.ElementTree as ET

import speech_chart as chart


def setting(model, seconds, **changes):
    row = dict(model=model, config=chart.BASELINES[model], seconds=str(seconds), status="ok",
               clips="7", attempts="2", recommended="False", stable="True", wer_pct="10", second_wer_pct="10")
    return {**row, **changes}


class SpeechChartTests(unittest.TestCase):
    def test_all_speech_exports_have_unique_chart_names_and_matching_baselines(self):
        self.assertEqual(31, len(chart.BASELINES))
        self.assertEqual("baseline-t8", chart.BASELINES["whisper-small-q5_1"])
        for key in ("tstt-parakeet-110m", "tstt-conformer-small", "tstt-cohere-nano-q8",
                    "tinyasr-en-es-it-pt", "tinyasr-en-ru-uk", "tinyasr-en-fa", "tinyasr-en-km", "tinyasr-uz",
                    "parakeet-tdt-ctc-110m", "parakeet-unified-en-0.6b",
                    "cohere-transcribe-2.0-nano-q8", "cohere-transcribe-2.0",
                    "cohere-nano-nemotron-3-speakers", "moonshine-base-en-v2"):
            self.assertEqual("baseline-t4", chart.BASELINES[key])
        rows = chart.select([setting(model, 7) for model in chart.BASELINES])
        labels = {node.text for node in ET.fromstring(chart.chart(rows)).findall("{*}text")}
        expected = {**chart.NAMES, "cohere-transcribe-2.0-nano": "Cohere Nano Q4 GGUF"}
        self.assertEqual(31, len(set(expected.values()) & labels))

    def test_matches_report_choice_and_shows_both_unstable_errors(self):
        model = "cohere-transcribe-2.0-nano"
        chosen = setting(model, 9, config="dotprod-t4", recommended="True")
        baseline = setting(model, 14)
        failed = setting(model, 1, config="vulkan-t4", status="crash")
        vosk = setting("vosk-small-en-us-0.15", 6, stable="False", wer_pct="28.57", second_wer_pct="26.43")
        rows = chart.select([chosen, baseline, failed, vosk])
        self.assertEqual([6, 9], [x.seconds for x in rows])
        svg = chart.chart(rows, "A & B")
        root = ET.fromstring(svg)
        for label in ("A & B", "28.6%", "26.4%", "Text changed", "55.96 s"):
            self.assertIn(label, "".join(root.itertext()))

    def test_outlier_keeps_a_linear_scale_and_stays_in_bounds(self):
        rows = chart.select([setting("phonon-2", 5), setting("audar-asr-v1-flash", 500)])
        root = ET.fromstring(chart.chart(rows))
        bars = [float(r.get("width")) for r in root.findall("{*}rect") if r.get("fill") == chart.MINT and r.get("height") == "14"]
        self.assertAlmostEqual(bars[1] / bars[0], 100)
        for rect in root.findall("{*}rect"):
            self.assertLessEqual(float(rect.get("x", 0)) + float(rect.get("width")), float(root.get("width")))

    def test_fixed_suite_labels_require_both_passes_and_all_clips(self):
        for changes in ({"attempts": "1"}, {"clips": "6"}, {"seconds": "nan"}):
            with self.assertRaises(ValueError):
                chart.select([{**setting("phonon-2", 5), **changes}])
