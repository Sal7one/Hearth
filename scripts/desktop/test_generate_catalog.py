"""Check the generated desktop GGUF speech cards without downloading any weights."""
import importlib.util
import json
import unittest
from pathlib import Path
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location("desktop_catalog", Path(__file__).with_name("generate-catalog.py"))
catalog = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(catalog)


class GgufSpeechCatalogTest(unittest.TestCase):
    def setUp(self):
        self.cards = []
        catalog.cohere_models(self.cards)

    def test_full_cohere_keeps_desktop_q4_pin(self):
        full, = (card for card in self.cards if card["id"] == "cohere-transcribe-2.0")
        artifact, = full["artifacts"]
        self.assertEqual("cohere-transcribe-2.0-Q4_K_M.gguf", artifact["filename"])
        self.assertEqual(1_404_711_296, artifact["bytes"])
        self.assertEqual("27ce7f9d9a69bf00353e8d69a17a4a79f070fad993a3e836ab76514589da8890", artifact["sha256"])
        self.assertFalse(any(card["id"] == "cohere-transcribe-2.0-q5_k_m" for card in self.cards))

    def test_q8_cards_keep_their_own_identity_and_platforms(self):
        catalog.gguf_speech_models(self.cards)
        by_id = {card["id"]: card for card in self.cards}
        evidence = catalog.ROOT / "docs/benchmarks/2026-12-28-hex/data/hex-weights.json"
        measured = {row["file"]: row for row in json.loads(evidence.read_text(encoding="utf-8"))["models"]}
        expected = {
            "parakeet-tdt-ctc-110m": ("parakeet-local", "parakeet-tdt_ctc-110m-Q8_0.gguf"),
            "parakeet-unified-en-0.6b": ("parakeet-local", "parakeet-unified-en-0.6b-Q8_0.gguf"),
            "cohere-transcribe-2.0-nano-q8": ("cohere-v2-local", "cohere-transcribe-2.0-nano-Q8_0.gguf"),
        }
        for model_id, (engine, filename) in expected.items():
            with self.subTest(model=model_id):
                card = by_id[model_id]
                self.assertEqual(("STT", engine), (card["stage"], card["engineId"]))
                self.assertEqual({"macos-arm64", "windows-x64"}, set(card["platforms"]))
                artifact, = card["artifacts"]
                self.assertEqual(filename, artifact["filename"])
                for field in ("url", "sha256", "bytes"):
                    self.assertEqual(measured[filename][field], artifact[field])
        for card in self.cards:
            if card["id"] not in expected:
                self.assertEqual(["macos-arm64"], card["platforms"])

    def test_rejects_unpinned_downloads(self):
        path = catalog.ROOT / "hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core/models/GgufSpeechCatalog.kt"
        altered = path.read_text(encoding="utf-8").replace("/resolve/", "/resolve/main/")
        with patch.object(Path, "read_text", return_value=altered), self.assertRaisesRegex(ValueError, "Invalid GGUF"):
            catalog.gguf_speech_models(self.cards)


if __name__ == "__main__":
    unittest.main()
