"""Phone runner tests. No Android device or network required."""
import contextlib
import hashlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import run_on_phone as bench


class RunnerTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.tiny = self.folder / "ggml-tiny-q5_1.bin"
        self.tiny.write_bytes(b"tiny")
        self.other = self.folder / "other.gguf"
        self.other.write_bytes(b"other")
        self.pins = {"whisper-tiny-q5_1": {self.tiny.name: hashlib.sha256(b"tiny").hexdigest()},
                     "other": {self.other.name: hashlib.sha256(b"other").hexdigest()}}
        self.phone = Mock()
        self.phone.shell.return_value = ""
        self.output = io.StringIO()
        redirect = contextlib.redirect_stdout(self.output)
        redirect.__enter__()
        self.addCleanup(redirect.__exit__, None, None, None)

    def test_folder_only_transfers_requested_models_and_uses_whisper_filename(self):
        required = bench.selected_files(self.pins, ["whisper-tiny-q5_1"])
        bench.copy_models(self.phone, [self.folder, self.tiny], required)
        self.phone.run.assert_called_once_with("push", self.tiny, f"{bench.FILES}/models/{self.tiny.name}")

    def test_multi_file_model_and_already_present_file(self):
        parts = {**self.pins["other"], **self.pins["whisper-tiny-q5_1"]}
        self.phone.shell.side_effect = [parts[self.other.name] + "  other.gguf", ""]
        bench.copy_models(self.phone, [self.folder], bench.selected_files({"pair": parts}, ["all"]))
        self.phone.run.assert_called_once_with("push", self.tiny, f"{bench.FILES}/models/{self.tiny.name}")

    def test_pinned_model_archives_are_copied_as_files_without_host_extraction(self):
        archives = {"phonon-2.5-hearth-int8.tar.bz2": "a" * 64, "vosk-model-small-en-us-0.15.zip": "b" * 64}
        self.assertEqual(archives, bench.selected_files({"model": archives}, ["model"]))
        for name in ["../other.zip", "-z.zip", "unsafe.tar", "dir/model.zip"]:
            with self.assertRaises(SystemExit):
                bench.selected_files({"model": {name: "a" * 64}}, ["model"])

    def test_rejects_unknown_id_and_bad_paths_before_shell(self):
        with self.assertRaises(SystemExit):
            bench.selected_files(self.pins, ["other;echo"])
        with self.assertRaises(SystemExit):
            bench.selected_files({"other": {"../bad.gguf": "a" * 64}}, ["all"])
        with self.assertRaises(SystemExit):
            bench.copy_models(self.phone, [self.tiny], self.pins["other"])
        self.phone.shell.assert_not_called()

    def test_tstt_and_tinyasr_transfer_original_files_and_deduplicate_silero(self):
        names = ["accurate.q8.tstt", "tiny.q8.tstt", "cohere_nano.q8.tstt",
                 "en-es-it-pt.tzf.gz", "en-ru-uk.tzf.gz", "silero_vad.onnx.gz"]
        hashes = {name: hashlib.sha256(name.encode()).hexdigest() for name in names}
        for name in names:
            (self.folder / name).write_bytes(name.encode())
        catalog = {name: {name: hashes[name]} for name in names[:3]}
        for name in names[3:5]:
            catalog[name] = {name: hashes[name], names[-1]: hashes[names[-1]]}
        required = bench.selected_files(catalog, ["all"])
        self.assertEqual(hashes, required)
        bench.copy_models(self.phone, [self.folder], required)
        self.assertEqual(6, self.phone.run.call_count)
        self.assertEqual(set(names), {call.args[1].name for call in self.phone.run.call_args_list})
        catalog["conflict"] = {names[-1]: "a" * 64}
        with self.assertRaisesRegex(SystemExit, "Conflicting"):
            bench.selected_files(catalog, ["all"])
        for name in ["../tiny.q8.tstt", "bad.gz", "bad.tstt;echo", "path/silero_vad.onnx.gz"]:
            with self.assertRaises(SystemExit):
                bench.selected_files({"model": {name: "a" * 64}}, ["all"])

    def test_ct2_and_marian_component_files_and_shared_diarization_weights_validate(self):
        ct2_files = {
            "ct2-melser-v67-en-es-model.bin": "1" * 64,
            "ct2-melser-v67-en-es-config.json": "2" * 64,
            "ct2-melser-v67-en-es-shared_vocabulary.json": "3" * 64,
            "ct2-melser-v67-en-es-src.spm.model": "4" * 64,
            "ct2-melser-v67-en-es-tgt.spm.model": "5" * 64,
        }
        marian_files = {
            "source.spm": "6" * 64,
            "tokenizer.json": "7" * 64,
            "encoder_model_quantized.onnx": "8" * 64,
            "decoder_model_merged_quantized.onnx": "9" * 64,
        }
        catalog = {"ct2-melser-v67-en-es": ct2_files, "marian-en-ar": marian_files}
        self.assertEqual({**ct2_files, **marian_files}, bench.selected_files(catalog, ["all"]))

    def test_rejects_bad_hash_before_copy(self):
        self.tiny.write_bytes(b"fake")
        with self.assertRaisesRegex(SystemExit, "Checksum"):
            bench.copy_models(self.phone, [self.tiny], self.pins["whisper-tiny-q5_1"])
        self.phone.run.assert_not_called()

    def test_stale_done_ignored_and_cancelled_run_fails(self):
        old = "1.100 I HearthBench: DONE Finished"
        self.phone.lines.return_value = [old, "2.200 I HearthBench: DONE Stopped"]
        with self.assertRaisesRegex(SystemExit, "Stopped"):
            bench.wait_for_completion(self.phone, "42", {old})

    def test_stale_results_never_count(self):
        report = {"models": {"a": [1], "b": [2]}, "modes": {"a": "QUICK", "b": "QUICK"},
                  "completedAt": {"a": 11, "b": 5}}
        old = {"completedAt": {"a": 10, "b": 5}}
        self.assertEqual(bench.fresh_results(old, report, ["all"], "quick")["models"], {"a": [1]})
        for ids, mode in [(["b"], "quick"), (["a"], "cpu")]:
            with self.assertRaisesRegex(SystemExit, "No new"):
                bench.fresh_results(old, report, ids, mode)

    def test_cli_run_filters_existing_results_and_passes_mode(self):
        self.phone.shell.side_effect = ["", json.dumps(self.pins), "42", ""]
        self.phone.lines.side_effect = [[], ["1.1 I HearthBench: DONE Finished"]]
        report = {"models": {"whisper-tiny-q5_1": [1]}, "completedAt": {"whisper-tiny-q5_1": 2},
                  "modes": {"whisper-tiny-q5_1": "CPU"}}
        self.phone.report.side_effect = [{}, report]
        with patch.object(bench, "Phone", return_value=self.phone), patch.object(bench, "APK", self.tiny), \
                patch.object(bench, "REPO", self.folder), patch.object(bench, "table") as table, \
                patch("sys.argv", ["bench", "--mode", "cpu", "whisper-tiny-q5_1"]):
            bench.main()
        self.assertIn("--es mode cpu --ei passes 2", self.phone.shell.call_args.args[0])
        self.phone.run.assert_called_once_with("install", "-r", self.tiny)
        table.assert_called_once_with(report, ["whisper-tiny-q5_1"])

    def test_each_keeps_going_after_engine_error_and_reports_failure(self):
        self.phone.shell.side_effect = ["", json.dumps(self.pins)]
        with patch.object(bench, "Phone", return_value=self.phone), patch.object(bench, "APK", self.tiny), \
                patch.object(bench, "measure", side_effect=[bench.ModelFailed("no text"), None]) as measure, \
                patch("sys.argv", ["bench", "--each", "other", "whisper-tiny-q5_1", "other"]), \
                contextlib.redirect_stderr(self.output), self.assertRaisesRegex(SystemExit, "Failed models: other"):
            bench.main()
        self.assertEqual([call.args[1] for call in measure.call_args_list], [["other"], ["whisper-tiny-q5_1"]])

    def test_each_stops_after_user_cancel_or_hot_phone(self):
        for reason in ["Stopped", "The phone is still too warm. Let it cool before trying again."]:
            self.phone.shell.side_effect = ["", json.dumps(self.pins), "42", ""]
            self.phone.lines.side_effect = [[], [f"1.1 I HearthBench: DONE {reason}"]]
            with patch.object(bench, "Phone", return_value=self.phone), patch.object(bench, "APK", self.tiny), \
                    patch("sys.argv", ["bench", "--each", "other", "whisper-tiny-q5_1"]), \
                    self.assertRaisesRegex(SystemExit, "Bench did not complete"):
                bench.main()

    def test_speed_needs_two_passes_and_stable_reference(self):
        device = {"name": "phone", "chip": "chip", "android": 15, "coresMHz": [1500], "emulator": False}
        base = {"config": "baseline-t4", "milliseconds": [[200]], "texts": ["a"]}
        variant = {"config": "dotprod-t4", "milliseconds": [[100]], "texts": ["a"]}
        for rows in [[base, variant], [base, variant, variant, dict(base, texts=["b"])]]:
            bench.table({"device": device, "models": {"speech": rows}})
        self.assertNotIn("2.00x", self.output.getvalue())
        bench.table({"device": device, "models": {"speech": [base, variant, variant, base]}})
        self.assertIn("2.00x", self.output.getvalue())

    def test_show_reads_legacy_json_without_device_or_zero_speed(self):
        sample = self.folder / "old.json"
        sample.write_text(json.dumps({"models": {"speech": [{"config": "baseline-t4", "milliseconds": [[0]]}]},
                                      "device": {"name": "phone", "chip": "chip", "android": 15,
                                                 "coresMHz": [1500], "emulator": False}}))
        with patch.object(bench, "Phone") as phone, patch("sys.argv", ["bench", "--show", str(sample)]):
            bench.main()
        phone.assert_not_called()
        self.assertIn("incomplete timings", self.output.getvalue())

    def test_thread_comparison_uses_reference_even_when_reordered_and_never_mixes_exports(self):
        device = {"name": "phone", "chip": "chip", "android": 16, "coresMHz": [1500], "emulator": False}
        base = dict(config="baseline-t4", milliseconds=[[200]], texts=["a"],
                    implementation="tstt", sha256={"tiny.q8.tstt": "a" * 64})
        other = dict(base, config="baseline-t2", milliseconds=[[100]])
        models = {"tstt-conformer-small": [other, base, base, other]}
        bench.table({"device": device, "models": models})
        self.assertIn("2.00x", self.output.getvalue())
        self.output.seek(0)
        self.output.truncate()
        models["tstt-conformer-small"][0] = dict(other, implementation="another-engine")
        bench.table({"device": device, "models": models})
        self.assertIn("mixed or incomplete", self.output.getvalue())
        self.assertNotIn("2.00x", self.output.getvalue())


if __name__ == "__main__":
    unittest.main()
