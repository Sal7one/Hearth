"""QA continuity checks with tiny fixture files and simulated Android build-tool output."""
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from apk_delivery import verify_delivery

SPEC = importlib.util.spec_from_file_location("qa_upgrade", Path(__file__).with_name("verify-qa-upgrade.py"))
upgrade = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(upgrade)
LEGACY_SIGNER = "7a9256582e2627e5b715ef2648373e52d62c512127f40b2aff3ccbcc787d5792"


class QaUpgradeTest(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name).resolve()
        self.previous = self.root / "previous"
        self.previous.mkdir()
        self.evidence = self.root / "build/evidence"
        self.new = {}
        self.old = {}
        for flavor in ("play", "foss"):
            self.old[flavor] = self.previous / f"hearth-0.33.0-{flavor}-arm64-v8a-qa.apk"
            self.new[flavor] = self.root / f"app/build/outputs/apk/{flavor}/qa/app-{flavor}-arm64-v8a-qa.apk"
            self.new[flavor].parent.mkdir(parents=True)
            self.old[flavor].write_bytes(f"v129 {flavor}".encode())
            self.new[flavor].write_bytes(f"v130 {flavor}".encode())
        self.build = self.root / "app/build.gradle.kts"
        self.build.write_text('applicationId = "com.sal7one.transiber"\nversionCode = 130\nversionName = "0.33.1"\n')
        self.pins = {flavor: hashlib.sha256(apk.read_bytes()).hexdigest() for flavor, apk in self.old.items()}
        self.signers = {}
        self.verified = []

    def tool(self, command, **kwargs):
        apk = Path(command[-1])
        if command[1] == "dump":
            code, name = (129, "0.33.0") if apk in self.old.values() else (130, "0.33.1")
            output = f"package: name='com.sal7one.transiber.qa' versionCode='{code}' versionName='{name}'\n"
        else:
            self.assertEqual("verify", command[1])
            self.verified.append(apk)
            signer = self.signers.get(apk, upgrade.SIGNER)
            output = f"V2 Signer: certificate SHA-256 digest: {signer}\n"
        return subprocess.CompletedProcess(command, 0, output, "")

    def check(self):
        with patch.multiple(upgrade, ROOT=self.root, BASELINE_SHA256=self.pins,
                            verify_delivery=lambda *args: verify_delivery(*args, run=self.tool)):
            return upgrade.verify_upgrades(self.previous, self.evidence, Path("aapt2"), Path("apksigner"))

    def test_receipt_covers_all_four_verified_apks(self):
        output = self.check()
        self.assertEqual(self.evidence / "qa-upgrade-identity.json", output)
        self.assertCountEqual(self.verified, [*self.old.values(), *self.new.values()])
        receipt = json.loads(output.read_text())
        for flavor in ("play", "foss"):
            item = receipt[flavor]
            self.assertEqual(("com.sal7one.transiber.qa", "0.33.1", 130, 129),
                             (item["package"], item["versionName"], item["versionCode"], item["previousVersionCode"]))
            self.assertEqual("v0.33.0", item["previousTag"])
            self.assertEqual([upgrade.SIGNER], item["signerSha256"])
            self.assertEqual(self.pins[flavor], item["previousApkSha256"])
            self.assertIs(item["upgradeIdentityVerified"], True)

    def test_legacy_0306_signer_on_any_apk_rejects_entire_receipt(self):
        for apk in [*self.old.values(), *self.new.values()]:
            self.signers = {apk: LEGACY_SIGNER}
            with self.subTest(apk=apk.name), self.assertRaisesRegex(ValueError, "published QA signer"):
                self.check()
            self.assertFalse(self.evidence.exists())

    def test_different_published_bytes_rejected_even_with_matching_signer(self):
        self.old["foss"].write_bytes(self.old["play"].read_bytes())
        with self.assertRaisesRegex(ValueError, "published SHA-256"):
            self.check()
        self.assertFalse(self.evidence.exists())

    def test_no_downgrades_package_changes_or_writes_outside_build(self):
        build = self.build.read_text()
        for replacement in (build.replace("130", "129"), build.replace("130", "126"), build.replace("transiber", "other")):
            self.build.write_text(replacement)
            with self.assertRaisesRegex(ValueError, "versionCode"):
                self.check()
        self.evidence = self.root / "src"
        with self.assertRaisesRegex(ValueError, "under build"):
            self.check()


if __name__ == "__main__":
    unittest.main()
