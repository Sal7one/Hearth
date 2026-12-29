"""Run with python -B -m unittest discover -s scripts/speech/alternatives -p test_score.py."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import wave


spec = importlib.util.spec_from_file_location("paired_score", Path(__file__).with_name("score.py"))
paired = importlib.util.module_from_spec(spec)
spec.loader.exec_module(paired)


class PairedSpeechTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.manifest = root / "manifest.tsv"
        self.results = root / "test.jsonl"
        self.rows = []
        (root / "wavs").mkdir()
        with self.manifest.open("w", encoding="utf-8") as manifest:
            manifest.write("id\tlanguage\tduration_ms\treference\tsha256\n")
            for key, lang, phrase in (("a", "en", "Can't stop!"), ("b", "en", "Now"),
                                      ("c", "zh-Hans", "你好，世界！")):
                path = root / "wavs" / (key + ".wav")
                with wave.open(str(path), "wb") as wav:
                    wav.setparams((1, 2, 16000, 0, "NONE", ""))
                    wav.writeframes(bytes(3200))
                digest = hashlib.sha256(path.read_bytes()).hexdigest()
                manifest.write(f"{key}\t{lang}\t100\t{phrase}\t{digest}\n")
                for engine, factor in (("hearth", 2), ("other", 1)):
                    for run, ms in enumerate([800, 10, 14, 11]):
                        self.rows.append(dict(platform="S22", engine=engine, id=key, run=run,
                                              text=phrase.lower() if run else "warmup only", ms=ms * factor,
                                              model_sha256="a" * 64, protocol="cpu4-whole",
                                              load_ms=1000, rss_kib=2048))

    def result(self, rows=None, **kwargs):
        data = self.rows if rows is None else rows
        self.results.write_text("".join(json.dumps(row) + "\n" for row in data), encoding="utf-8")
        return paired.score(self.manifest, [self.results], "hearth", **kwargs)["results"]

    def test_paired_median_and_language_metrics(self):
        en, other, zh, candidate = self.result(verify=True, expected_runs=3)
        self.assertEqual((3, 44, [40, 56, 44]), (en["reference_units"], en["total_ms"], en["round_ms"]))
        self.assertEqual((2, 1000, 0), (en["peak_rss_mib"], en["median_load_ms"], en["edits"]))
        self.assertEqual((2, "WER"), (other["speedup"], other["error_metric"]))
        self.assertEqual((4, "CER", 2), (zh["reference_units"], candidate["error_metric"], candidate["speedup"]))

    def test_punctuation_and_spaces_ignored_in_mandarin(self):
        for row in self.rows:
            if row["id"] == "c" and row["engine"] == "other":
                row["text"] = "你 好。世！"
        last = self.result()[-1]
        self.assertEqual(25, last["error_percent"])
        self.assertEqual("matched, more errors", last["comparison"])
        self.assertIsNone(last["speedup"])

    def test_exclude_unmatched_or_unidentified_weights_and_settings(self):
        for field, value in (("model_sha256", "b" * 64), ("protocol", "cpu2"), ("model_sha256", None),
                             ("protocol", None)):
            with self.subTest(field=field, value=value):
                rows = [dict(row, **{field: value}) if row["engine"] == "other" else row for row in self.rows]
                other = self.result(rows)[1]
                self.assertIsNone(other["speedup"])
                self.assertTrue(other["comparison"].startswith("system only"))

    def test_skip_unstable_or_unrepeatable_speedup(self):
        self.assertIsNone(self.result([row for row in self.rows if row["run"] == 1])[1]["speedup"])
        self.rows[-1]["ms"] = 30
        self.assertIsNone(self.result()[-1]["speedup"])
        self.rows[-1].update(ms=10, text="你好！世界")
        self.assertEqual("matched, unstable text", self.result()[-1]["comparison"])

    def test_invalid_or_inconsistent_data(self):
        for change in (dict(ms=float("nan")), dict(error="load"), dict(status="failed"), dict(fallback=True),
                       dict(language="ru"), dict(model_sha256="no"), dict(protocol="cpu6"), dict(run=5)):
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.result(self.rows[:-1] + [dict(self.rows[-1], **change)])

    def test_missing_duplicate_unpaired_and_incomplete_data(self):
        for rows in (self.rows[:-1], self.rows + [self.rows[-1]],
                     [row for row in self.rows if row["run"] != 3 or row["engine"] == "other"],
                     [dict(row, platform=row["engine"]) for row in self.rows]):
            with self.assertRaises(ValueError):
                self.result(rows)
        with self.assertRaises(ValueError):
            self.result(expected_runs=6)

    def test_verify_wav_hash(self):
        (self.manifest.parent / "wavs/a.wav").write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "WAV hash mismatch"):
            self.result(verify=True)


if __name__ == "__main__":
    unittest.main()
