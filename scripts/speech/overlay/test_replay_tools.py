"""Offline unit tests for replay parsers, stage events, cold/warm separation, and missing-final checks."""
import copy
import json
from pathlib import Path
import sys
import unittest

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE))

import android_replay as ar
import multilingual_replay as mr
import translation_replay as tr


DATA_DIR = ROOT / "docs/benchmarks/2026-12-29-android-overlay/data"


def sample_stage_events():
    return [
        {"stage": "source_event", "at_ms": 120.0, "audio_ms": 100.0, "text": "Hello world", "final": False},
        {"stage": "eligibility", "at_ms": 121.0, "eligible": True, "reason": "explicit_supported_direction"},
        {"stage": "admission", "at_ms": 122.0, "admitted": True, "reason": "admitted_idle_bridge", "queue_wait_ms": 4.0},
        {"stage": "visible_preview", "at_ms": 210.0, "preview_text": "Hola mundo", "inference_ms": 84.0},
        {
            "stage": "settlement",
            "at_ms": 500.0,
            "settled_at_ms": 500.0,
            "final_source": "Hello world.",
            "final_translation": "Hola mundo.",
            "queue_wait_ms": 2.0,
            "inference_ms": 91.0,
        },
    ]


class ReplayToolsOfflineTest(unittest.TestCase):
    def test_existing_saved_events_jsonl_and_combined_context_reports_rescore(self):
        rescored = list(ar.rescore(DATA_DIR / "events.jsonl"))
        self.assertTrue(rescored)
        for item in rescored:
            self.assertIn("objective_timing", item)
            self.assertEqual(item["human_meaning_review"]["status"], "pending_human_review")

        combined = json.loads((DATA_DIR / "combined.json").read_text(encoding="utf8"))
        combined_summary = tr.validate_combined_report(combined)
        self.assertEqual(combined_summary["translator"], "ct2-small100-int8")
        self.assertEqual(combined_summary["injection_mode"], "injected_pcm_historical")
        self.assertEqual(combined_summary["objective_timing"]["clips"], 7)
        self.assertEqual(combined_summary["human_meaning_review"]["status"], "pending_human_review")

        ctx1 = json.loads((DATA_DIR / "context-1.json").read_text(encoding="utf8"))
        ctx1_summary = tr.validate_context_report(ctx1, expected_pass=1)
        self.assertEqual(ctx1_summary["model"], "ct2-small100-int8")
        self.assertEqual(ctx1_summary["injection_mode"], "simulated_finals")
        self.assertIsNone(ctx1_summary["objective_timing"]["runs"][0]["cold_open_ms"])
        ctx1["injection_mode"] = "controller_start_production"
        with self.assertRaises(ValueError):
            tr.validate_context_report(ctx1)
        self.assertEqual(len(ctx1_summary["objective_timing"]["runs"]), 2)

        nemo_fixed = json.loads((DATA_DIR / "nemotron-fixed.json").read_text(encoding="utf8"))
        fixed_summary = mr.validate_multilingual_report(nemo_fixed, expected_mode="fixed")
        self.assertEqual(fixed_summary["mode"], "fixed")
        self.assertEqual(fixed_summary["human_meaning_review"]["status"], "pending_human_review")

    def test_stage_events_validation_and_rejection_cases(self):
        summary = ar.validate_stage_events(sample_stage_events(), max_at_ms=600.0)
        self.assertEqual(summary["count"], 5)
        self.assertEqual(summary["eligible_count"], 1)
        self.assertEqual(summary["admitted_count"], 1)
        self.assertEqual(summary["rejected_count"], 0)
        self.assertEqual(summary["median_queue_wait_ms"], 3.0)
        self.assertEqual(summary["median_inference_ms"], 87.5)

        # Non-monotonic timestamps fail.
        non_mono = sample_stage_events()
        non_mono[2]["at_ms"] = 50.0
        with self.assertRaises(ValueError):
            ar.validate_stage_events(non_mono)

        # Unknown stage fails.
        bad_stage = sample_stage_events()
        bad_stage[0]["stage"] = "made_up_stage"
        with self.assertRaises(ValueError):
            ar.validate_stage_events(bad_stage)

        # NaN / negative queue_wait_ms or inference_ms fails.
        bad_queue = sample_stage_events()
        bad_queue[2]["queue_wait_ms"] = -1.0
        with self.assertRaises(ValueError):
            ar.validate_stage_events(bad_queue)

        bad_infer = sample_stage_events()
        bad_infer[3]["inference_ms"] = float("nan")
        with self.assertRaises(ValueError):
            ar.validate_stage_events(bad_infer)

        # Missing reason on admission/eligibility fails.
        missing_reason = sample_stage_events()
        missing_reason[1]["reason"] = ""
        with self.assertRaises(ValueError):
            ar.validate_stage_events(missing_reason)

    def test_cold_vs_warm_and_controller_start_production_mode(self):
        combined = json.loads((DATA_DIR / "combined.json").read_text(encoding="utf8"))
        combined["injection_mode"] = "controller_start_production"
        combined["cold_open_ms"] = 412.5
        combined["warm_steady_state"] = True
        for idx, row in enumerate(combined["rows"]):
            row["injection_mode"] = "controller_start_production"
            row["cold_open_ms"] = 412.5 if idx == 0 else 0.0
            row["warm_steady_state"] = idx > 0
            row["stage_events"] = sample_stage_events()
        summary = tr.validate_combined_report(combined)
        self.assertEqual(summary["injection_mode"], "controller_start_production")
        self.assertEqual(summary["cold_open_ms"], 412.5)
        self.assertTrue(summary["warm_steady_state"])
        self.assertEqual(summary["objective_timing"]["stage_events"]["count"], 35)
        sessions = summary["objective_timing"]["by_session"]
        self.assertEqual(sessions["fresh_session"]["clips"], 1)
        self.assertEqual(sessions["reused_session"]["paired_clips"], 6)

        mislabeled = copy.deepcopy(combined)
        mislabeled["rows"][1]["warm_steady_state"] = False
        with self.assertRaises(ValueError):
            tr.validate_combined_report(mislabeled)

        # Mixing injection modes across rows must fail.
        mixed = copy.deepcopy(combined)
        mixed["rows"][1]["injection_mode"] = "injected_pcm_historical"
        with self.assertRaises(ValueError):
            tr.validate_combined_report(mixed)

        # Unknown injection mode must fail.
        bad_mode = copy.deepcopy(combined)
        bad_mode["injection_mode"] = "bypass_everything"
        with self.assertRaises(ValueError):
            tr.validate_combined_report(bad_mode)

    def test_auto_reuses_only_matching_controller_and_does_not_hide_missing_clips(self):
        data = json.loads((DATA_DIR / "nemotron-auto.json").read_text(encoding="utf8"))
        data.update(warm_steady_state=True, injection_mode="controller_start_production")
        for i, row in enumerate(data["rows"]):
            row.update(warm_steady_state=i >= 2, cold_open_ms=357.2 if i < 2 else 0.0)
        summary = mr.validate_multilingual_report(data)
        sessions = summary["objective_timing"]["by_session"]
        self.assertEqual(sessions["fresh_session"]["clips"], 2)
        self.assertEqual(sessions["reused_session"]["clips"], 3)
        data["rows"][1].update(warm_steady_state=True, cold_open_ms=0.0)
        with self.assertRaises(ValueError):
            mr.validate_multilingual_report(data)
        fixed = json.loads((DATA_DIR / "nemotron-fixed.json").read_text(encoding="utf8"))
        fixed["rows"][0]["history"] = []
        with self.assertRaises(ValueError):
            mr.validate_multilingual_report(fixed)

    def test_missing_supported_final_translation_is_reported_as_failure(self):
        combined = json.loads((DATA_DIR / "combined.json").read_text(encoding="utf8"))
        broken = copy.deepcopy(combined)
        broken["rows"][0]["translation"] = ""
        with self.assertRaises(ValueError) as ctx:
            tr.validate_combined_report(broken)
        self.assertIn("Missing translation", str(ctx.exception))

        broken_history = copy.deepcopy(combined)
        broken_history["rows"][0]["history"] = [{"id": 1, "language": "en", "source": "Hello.", "translation": ""}]
        with self.assertRaises(ValueError) as ctx_h:
            tr.validate_combined_report(broken_history)
        self.assertIn("Missing translation", str(ctx_h.exception))

        # Multilingual fixed run missing a supported translation must also fail.
        fixed = json.loads((DATA_DIR / "nemotron-fixed.json").read_text(encoding="utf8"))
        broken_fixed = copy.deepcopy(fixed)
        broken_fixed["rows"][0]["history"][0]["translation"] = None
        with self.assertRaises(ValueError) as ctx2:
            mr.validate_multilingual_report(broken_fixed, expected_mode="fixed")
        self.assertIn("Missing translation", str(ctx2.exception))

        # Same-language pass-through or unsupported direction does NOT trigger missing-translation failure.
        ar.check_missing_supported_finals(
            [{"id": 1, "language": "es", "translation": ""}],
            source_setting="auto",
            target="es",
            supported_directions=[("en", "es")],
        )
        ar.check_missing_supported_finals(
            [{"id": 2, "language": "fr", "translation": None}],
            source_setting="auto",
            target="es",
            supported_directions=[("en", "es")],
        )

    def test_rejects_duplicate_ids_invalid_timing_and_mixed_models_in_replays(self):
        combined = json.loads((DATA_DIR / "combined.json").read_text(encoding="utf8"))

        dup_clip = copy.deepcopy(combined)
        dup_clip["rows"][1]["id"] = dup_clip["rows"][0]["id"]
        with self.assertRaises(ValueError):
            tr.validate_combined_report(dup_clip)

        wrong_clip = copy.deepcopy(combined)
        wrong_clip["rows"][1]["id"] = "fleurs-en-0000"
        with self.assertRaises(ValueError):
            tr.validate_combined_report(wrong_clip)

        wrong_pair = copy.deepcopy(combined)
        wrong_pair["rows"][0].update(source_setting="en", target="en", translation="")
        with self.assertRaises(ValueError):
            tr.validate_combined_report(wrong_pair)

        target_before_source = copy.deepcopy(combined)
        target_before_source["rows"][0]["first_source_ms"] = 500.0
        target_before_source["rows"][0]["first_target_ms"] = 400.0
        with self.assertRaises(ValueError):
            tr.validate_combined_report(target_before_source)

        mixed_translator = copy.deepcopy(combined)
        mixed_translator["rows"][0]["translator"] = "ct2-melser-v67-en-es"
        with self.assertRaises(ValueError):
            tr.validate_combined_report(mixed_translator)

        mixed_sha = copy.deepcopy(combined)
        mixed_sha["rows"][0]["translator_sha256"] = "f" * 64
        with self.assertRaises(ValueError):
            tr.validate_combined_report(mixed_sha)

        dup_history = copy.deepcopy(combined)
        dup_history["rows"][0]["history"] = [
            {"id": 7, "language": "en", "source": "One.", "translation": "Uno."},
            {"id": 7, "language": "en", "source": "Two.", "translation": "Dos."},
        ]
        with self.assertRaises(ValueError):
            tr.validate_combined_report(dup_history)

        # Context replay mixed model identity and invalid timing.
        ctx = json.loads((DATA_DIR / "context-1.json").read_text(encoding="utf8"))
        ctx_mixed = copy.deepcopy(ctx)
        ctx_mixed["runs"][0]["model"] = "ct2-melser-v67-en-es"
        with self.assertRaises(ValueError):
            tr.validate_context_report(ctx_mixed, expected_pass=1)

        ctx_bad_time = copy.deepcopy(ctx)
        ctx_bad_time["runs"][0]["open_and_warmup_ms"] = float("inf")
        with self.assertRaises(ValueError):
            tr.validate_context_report(ctx_bad_time, expected_pass=1)


if __name__ == "__main__":
    unittest.main()
