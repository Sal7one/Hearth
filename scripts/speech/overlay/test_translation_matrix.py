"""Offline unit tests for scripts/speech/overlay/translation_matrix.py."""
import copy
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE))

import translation_matrix as tm


DATA_DIR = ROOT / "docs/benchmarks/2026-12-29-android-overlay/data"


def load_saved(name):
    return json.loads((DATA_DIR / name).read_text(encoding="utf8"))


def make_specialist_report(model_id, directions, *, references, ids=tm.IDS, quick=False):
    spec = tm.MODELS[model_id]
    active_ids = ("1957",) if quick else tuple(ids)
    warmup = tm.select_warmup(directions)
    warmup["ms"] = 45.2
    rows = []
    for sentence_id in active_ids:
        for src, dst in directions:
            rows.append({
                "id": sentence_id,
                "source": src,
                "target": dst,
                "text": references[sentence_id][src],
                "translation": references[sentence_id][dst],
                "ms": 38.5,
            })
    return {
        "model": model_id,
        "model_sha256": spec["model_sha256"],
        "quick": quick,
        "open_ms": 182.4,
        "cold_open_ms": 182.4,
        "warmup": warmup,
        "directions": [{"source": s, "target": d} for s, d in directions],
        "references": references,
        "rows": rows,
    }


class TranslationMatrixOfflineTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.small100 = load_saved("small100.json")
        cls.hymt2 = load_saved("hy-mt2.json")
        cls.refs = cls.small100["references"]

    def test_existing_20_direction_reports_rescore_unchanged(self):
        for saved in (self.small100, self.hymt2):
            scores = tm.summarize(saved)
            self.assertEqual(len(scores), 20)
            self.assertEqual(scores, saved["scores"])
            quick_scores = tm.summarize(saved, quick_subset=True)
            self.assertEqual(len(quick_scores), 20)
            evaluated = tm.evaluate(saved)
            self.assertEqual(evaluated["scores"], saved["scores"])
            self.assertEqual(evaluated["objective_timing"]["warm_steady_state"]["direction_count"], 20)
            self.assertEqual(evaluated["human_meaning_review"]["status"], "pending_human_review")
            self.assertEqual(evaluated["human_meaning_review"]["reviewed_items"], 0)
            self.assertIn("meaning", evaluated["human_meaning_review"]["note"].lower())

    def test_non_spanish_specialist_warmup_and_scoring(self):
        # QuickMT en->ar is a non-Spanish specialist: warmup must pick en->ar, never en->es.
        dirs = tm.validate_directions("ct2-quickmt-en-ar", references=self.refs)
        self.assertEqual(dirs, [("en", "ar")])
        warmup = tm.select_warmup(dirs)
        self.assertEqual((warmup["source"], warmup["target"]), ("en", "ar"))
        self.assertEqual(warmup["text"], tm.WARMUP_TEXTS["en"])

        # Reverse Arabic specialist picks Arabic warmup text.
        rev_dirs = tm.validate_directions("ct2-quickmt-ar-en", references=self.refs)
        self.assertEqual(rev_dirs, [("ar", "en")])
        rev_warmup = tm.select_warmup(rev_dirs)
        self.assertEqual((rev_warmup["source"], rev_warmup["target"]), ("ar", "en"))
        self.assertEqual(rev_warmup["text"], tm.WARMUP_TEXTS["ar"])

        report = make_specialist_report("ct2-quickmt-en-ar", dirs, references=self.refs)
        scores = tm.summarize(report)
        self.assertEqual(len(scores), 1)
        self.assertEqual(scores[0]["source"], "en")
        self.assertEqual(scores[0]["target"], "ar")
        self.assertEqual(scores[0]["chrf2"], 100.0)
        evaluated = tm.evaluate(report)
        self.assertEqual(evaluated["objective_timing"]["cold_open_ms"], 182.4)
        self.assertEqual(evaluated["objective_timing"]["warmup_ms"], 45.2)
        self.assertEqual(evaluated["objective_timing"]["warm_steady_state"]["row_count"], 3)

    def test_partial_pair_specialist_melser_and_subset_multilingual(self):
        melser_dirs = tm.validate_directions("ct2-melser-v67-en-es", references=self.refs)
        self.assertEqual(melser_dirs, [("en", "es")])
        melser_report = make_specialist_report("ct2-melser-v67-en-es", melser_dirs, references=self.refs)
        self.assertEqual(len(tm.summarize(melser_report)), 1)

        subset_dirs = tm.validate_directions("ct2-small100-int8", ["en->es", "ar->en"], references=self.refs)
        self.assertEqual(subset_dirs, [("en", "es"), ("ar", "en")])
        subset_report = make_specialist_report("ct2-small100-int8", subset_dirs, references=self.refs)
        scores = tm.summarize(subset_report)
        self.assertEqual([(s["source"], s["target"]) for s in scores], [("en", "es"), ("ar", "en")])
        subset_report["warmup"] = tm.select_warmup([("en", "ar")])
        with self.assertRaises(ValueError):
            tm.summarize(subset_report)

    def test_requested_pairs_reach_remote_shell_safely_and_must_match_device_report(self):
        report = make_specialist_report(tm.MODEL, [("en", "es"), ("ar", "en")], references=self.refs)
        report["token"] = "probe"
        success = "OK (1 test)\nINSTRUMENTATION_STATUS_CODE: 0"
        with patch.object(tm.replay, "thermal", return_value={"thermal": 0, "battery_C": 30}), \
                patch.object(tm.secrets, "token_hex", return_value="probe"), \
                patch.object(tm, "command", side_effect=[success, json.dumps(report)] * 2) as fake:
            tm.run(["offline"], tm.MODEL, False, ["en->es", "ar:en"])
            args = fake.call_args_list[0].args
            self.assertEqual(args[args.index("matrixDirections") + 1], "en:es,ar:en")
            with self.assertRaisesRegex(ValueError, "requested directions"):
                tm.run(["offline"], tm.MODEL, False, ["en:es"])

    def test_rejects_invalid_or_unsupported_advertised_directions(self):
        for bad in (
            [],
            ["en->en"],
            ["auto->es"],
            ["en->es", "en->es"],
            ["badformat"],
            ["xx->yy"],
        ):
            with self.assertRaises(ValueError):
                tm.validate_directions("ct2-small100-int8", bad)

        # Unsupported direction for specialist models must fail loudly.
        with self.assertRaises(ValueError):
            tm.validate_directions("ct2-quickmt-en-ar", ["en->es"])
        with self.assertRaises(ValueError):
            tm.validate_directions("ct2-melser-v67-en-es", ["es->en"])

        # Unsupported warmup direction inside a report must also fail.
        report = make_specialist_report("ct2-quickmt-en-ar", [("en", "ar")], references=self.refs)
        report["warmup"]["target"] = "es"
        with self.assertRaises(ValueError):
            tm.summarize(report)

    def test_rejects_missing_fixture_and_corrupted_reference_checksum(self):
        incomplete = copy.deepcopy(self.refs)
        del incomplete["1871"]["ar"]
        with self.assertRaises(ValueError):
            tm.validate_directions("ct2-quickmt-en-ar", [("en", "ar")], references=incomplete)

        blank = copy.deepcopy(self.refs)
        blank["1957"]["es"] = "   "
        with self.assertRaises(ValueError):
            tm.validate_directions("ct2-melser-v67-en-es", [("en", "es")], references=blank)

        tampered = copy.deepcopy(self.small100)
        tampered["references"]["1871"]["en"] += " tampered"
        with self.assertRaises(ValueError):
            tm.summarize(tampered)

    def test_rejects_missing_duplicate_rows_invalid_timing_and_mixed_model_identity(self):
        base = make_specialist_report("ct2-melser-v67-en-es", [("en", "es")], references=self.refs)

        missing_row = copy.deepcopy(base)
        missing_row["rows"].pop()
        with self.assertRaises(ValueError):
            tm.summarize(missing_row)

        duplicate_row = copy.deepcopy(base)
        duplicate_row["rows"].append(copy.deepcopy(duplicate_row["rows"][0]))
        with self.assertRaises(ValueError):
            tm.summarize(duplicate_row)

        for bad_ms in (0, -5.0, float("nan"), float("inf"), True, "12.0", None):
            bad_timing = copy.deepcopy(base)
            bad_timing["rows"][0]["ms"] = bad_ms
            with self.assertRaises(ValueError):
                tm.summarize(bad_timing)

        empty_output = copy.deepcopy(base)
        empty_output["rows"][0]["translation"] = "   "
        with self.assertRaises(ValueError):
            tm.summarize(empty_output)

        wrong_sha = copy.deepcopy(base)
        wrong_sha["model_sha256"] = "0" * 64
        with self.assertRaises(ValueError):
            tm.summarize(wrong_sha)

        mixed_row_model = copy.deepcopy(base)
        mixed_row_model["rows"][0]["model"] = "ct2-small100-int8"
        with self.assertRaises(ValueError):
            tm.summarize(mixed_row_model)

        mixed_row_sha = copy.deepcopy(base)
        mixed_row_sha["rows"][0]["model_sha256"] = tm.MODELS["ct2-small100-int8"]["model_sha256"]
        with self.assertRaises(ValueError):
            tm.summarize(mixed_row_sha)

        mixed_warmup_model = copy.deepcopy(base)
        mixed_warmup_model["warmup"]["model"] = "hy-mt2-q4"
        with self.assertRaises(ValueError):
            tm.summarize(mixed_warmup_model)


if __name__ == "__main__":
    unittest.main()
