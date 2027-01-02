import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from apk_delivery import (ApkIdentity, configured_identity, delivery_apk_path, parse_identity,
                          select_subset, signature_verdict, stray_delivery_apks, verify_delivery)
from native_abis import ABIS


CERTIFICATE = "7a9256582e2627e5b715ef2648373e52d62c512127f40b2aff3ccbcc787d5792"
SIGNED = "Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nSigner #1 certificate SHA-256 digest: " + CERTIFICATE + "\n"
UNSIGNED = "DOES NOT VERIFY\nERROR: Missing META-INF/MANIFEST.MF\n"
BUILD = 'applicationId = "com.sal7one.transiber"\nversionCode = 85\nversionName = "0.25.1"\n'
BADGING = "package: name='com.sal7one.transiber.qa' versionCode='85' versionName='0.25.1' platformBuildVersionCode='36'\napplication-label:'Hearth'\n"


class ApkDeliveryTest(unittest.TestCase):
    def test_build_types_use_distinct_package_identities(self):
        self.assertEqual(configured_identity(BUILD, "qa"), ApkIdentity("com.sal7one.transiber.qa", 85, "0.25.1"))
        self.assertEqual(configured_identity(BUILD, "release"), ApkIdentity("com.sal7one.transiber", 85, "0.25.1"))

    def test_ambiguous_or_unreadable_build_version_is_rejected(self):
        for script in (BUILD + 'versionCode = 84\n', BUILD.replace('versionCode = 85', 'versionCode = versionFromFile')):
            with self.subTest(script=script), self.assertRaises(ValueError):
                configured_identity(script, "qa")

    def test_manifest_requires_complete_unambiguous_identity(self):
        for badging in ("", BADGING + BADGING, BADGING.replace("versionCode='85'", "versionCode='unknown'"),
                        BADGING.replace("versionName='0.25.1'", ""), BADGING.replace("versionCode='85'", "versionCode='0'")):
            with self.subTest(badging=badging), self.assertRaises(ValueError):
                parse_identity(badging)

    def test_unsigned_release_cannot_pass_delivery(self):
        with self.assertRaisesRegex(ValueError, "cannot be delivered"):
            signature_verdict(1, UNSIGNED)

    def test_only_explicit_pre_sign_mode_accepts_unsigned_input(self):
        self.assertIsNone(signature_verdict(1, UNSIGNED, allow_unsigned_for_signing=True))

    def test_pre_sign_mode_still_rejects_corrupt_signatures_and_tool_failure(self):
        failures = ("DOES NOT VERIFY\nERROR: APK Signature Scheme v2 signer #1: APK integrity check failed\n",
                    UNSIGNED + "ERROR: signature block is malformed\n", "Unable to access jarfile apksigner.jar")
        for output in failures:
            with self.subTest(output=output), self.assertRaises(ValueError):
                signature_verdict(1, output, allow_unsigned_for_signing=True)

    def test_verification_success_requires_certificate_evidence(self):
        self.assertEqual(signature_verdict(0, SIGNED), frozenset({CERTIFICATE}))
        with self.assertRaisesRegex(ValueError, "certificate"):
            signature_verdict(0, "Verifies\n")

    def test_build_tools_37_scheme_named_signers(self):
        for scheme in ("V1", "V2", "V3.0"):
            for label in (f"{scheme} Signer:", f"{scheme} Signer #1:"):
                output = SIGNED.replace("Signer #1", label)
                with self.subTest(label=label):
                    self.assertEqual(signature_verdict(0, output), frozenset({CERTIFICATE}))
                    with self.assertRaisesRegex(ValueError, "cannot be delivered"):
                        signature_verdict(1, output)

    def test_unrelated_or_malformed_digests_are_not_signer_evidence(self):
        labels = ("Source Stamp Signer:", "Unknown Signer:", "Signer #0", "V2 Signer #0:")
        for label in labels:
            output = SIGNED.replace("Signer #1", label)
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, "certificate"):
                signature_verdict(0, output)
        for label in ("Signer #1", "V2 Signer:"):
            output = SIGNED.replace("Signer #1", label).replace("certificate SHA-256", "public key SHA-256")
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, "certificate"):
                signature_verdict(0, output)
        for digest in (CERTIFICATE[:-1], CERTIFICATE + "0", "g" * 64):
            with self.subTest(digest=digest), self.assertRaisesRegex(ValueError, "certificate"):
                signature_verdict(0, SIGNED.replace(CERTIFICATE, digest))

    def test_build_tools_37_multiple_signers_preserve_every_certificate(self):
        second = "a" * 64
        output = ("Verifies\nV2 Signer #1: certificate SHA-256 digest: " + CERTIFICATE
                  + "\nV2 Signer #2: certificate SHA-256 digest: " + second + "\n")
        self.assertEqual(signature_verdict(0, output), frozenset({CERTIFICATE, second}))

    def test_missing_certificate_error_includes_bounded_tool_diagnostics(self):
        with self.assertRaises(ValueError) as failure:
            signature_verdict(0, "unexpected format\n" + "x" * 5000)
        self.assertIn("unexpected format", str(failure.exception))
        self.assertLess(len(str(failure.exception)), 2200)

    def test_stale_version_or_wrong_build_type_cannot_pass_even_when_signed(self):
        expected = configured_identity(BUILD, "qa")
        for badging in (BADGING.replace(".qa'", "'"), BADGING.replace("versionCode='85'", "versionCode='84'"),
                        BADGING.replace("versionName='0.25.1'", "versionName='0.25.0'")):
            runner = Mock(return_value=subprocess.CompletedProcess([], 0, badging, ""))
            with self.subTest(badging=badging), self.assertRaisesRegex(ValueError, "rebuild"):
                verify_delivery(Path("test.apk"), Path("aapt2"), Path("apksigner"), expected, run=runner)
            self.assertEqual(runner.call_count, 1)

    def test_delivery_runs_platform_verifier_on_actual_apk_and_returns_signer(self):
        runner = Mock(side_effect=[subprocess.CompletedProcess([], 0, BADGING, ""),
                                   subprocess.CompletedProcess([], 0, SIGNED, "a Java warning")])
        signers = verify_delivery(Path("test.apk"), Path("aapt2"), Path("apksigner"),
                                  configured_identity(BUILD, "qa"), run=runner)
        self.assertEqual(signers, frozenset({CERTIFICATE}))
        self.assertEqual(runner.call_args_list[1].args[0], ["apksigner", "verify", "--verbose", "--print-certs", "test.apk"])

    def test_unreadable_manifest_stops_before_signature_check(self):
        runner = Mock(return_value=subprocess.CompletedProcess([], 1, "", "invalid AndroidManifest.xml"))
        with self.assertRaisesRegex(ValueError, "Cannot read APK identity"):
            verify_delivery(Path("test.apk"), Path("aapt2"), Path("apksigner"), configured_identity(BUILD, "qa"), run=runner)
        self.assertEqual(runner.call_count, 1)


class DeliverySelectionTest(unittest.TestCase):
    def test_unset_selection_keeps_every_known_value(self):
        self.assertEqual(select_subset(None, ("a", "b"), "abis"), ("a", "b"))

    def test_subset_is_trimmed_and_deduplicated(self):
        self.assertEqual(select_subset(" a, b ,a", ("a", "b", "c"), "abis"), ("a", "b"))

    def test_reordered_full_abi_selection_uses_canonical_order(self):
        # verify-release uses tuple equality to require exact manifest coverage.
        self.assertEqual(select_subset(",".join(reversed(ABIS)), ABIS, "abis"), ABIS)

    def test_empty_or_unknown_selection_names_the_option(self):
        for value in ("", " ", "a,mips", "mips"):
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, r"--abis must list a subset of a,b"):
                select_subset(value, ("a", "b"), "abis")

    def test_delivery_paths_cover_flavors_abis_and_universal(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(delivery_apk_path(root, "play", "x86_64", "qa"),
                             root / "play/qa/app-play-x86_64-qa.apk")
            self.assertEqual(delivery_apk_path(root, "play", "universal", "qa"),
                             root / "play/qa/app-play-universal-qa.apk")
            unsigned = self._apk(root, "foss", "app-foss-x86_64-release-unsigned.apk", "release")
            self.assertEqual(delivery_apk_path(root, "foss", "x86_64", "release"), unsigned)
            signed = self._apk(root, "foss", "app-foss-x86_64-release.apk", "release")
            self.assertEqual(delivery_apk_path(root, "foss", "x86_64", "release"), signed)

    def _apk(self, root, flavor, name, build_type="qa"):
        directory = root / flavor / build_type
        directory.mkdir(parents=True, exist_ok=True)
        path = directory / name
        path.write_bytes(b"apk")
        return path

    def test_selected_delivery_has_no_strays(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._apk(root, "play", "app-play-arm64-v8a-qa.apk")
            self.assertEqual(stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a",)), [])

    def test_apks_outside_selected_abis_and_flavors_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._apk(root, "play", "app-play-arm64-v8a-qa.apk")
            self._apk(root, "play", "app-play-x86_64-qa.apk")
            self._apk(root, "foss", "app-foss-arm64-v8a-qa.apk")
            strays = stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a",))
            self.assertEqual({path.name for path in strays},
                             {"app-play-x86_64-qa.apk", "app-foss-arm64-v8a-qa.apk"})

    def test_selected_release_basename_in_another_flavor_directory_is_a_stray(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            name = "app-play-x86_64-release.apk"
            self._apk(root, "play", name, "release")
            misplaced = self._apk(root, "foss", name, "release")
            self.assertEqual(stray_delivery_apks(root, "release", ("play",), ("x86_64",)), [misplaced])

    def test_unsigned_release_split_beside_signed_split_is_a_stray(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            unsigned = self._apk(root, "play", "app-play-x86_64-release-unsigned.apk", "release")
            self.assertEqual(stray_delivery_apks(root, "release", ("play",), ("x86_64",)), [])
            self._apk(root, "play", "app-play-x86_64-release.apk", "release")
            self.assertEqual(stray_delivery_apks(root, "release", ("play",), ("x86_64",)), [unsigned])

    def test_release_universal_duplicate_must_match_the_selected_split(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            signed = self._apk(root, "play", "app-play-x86_64-release.apk", "release")
            unsigned = self._apk(root, "play", "app-play-x86_64-release-unsigned.apk", "release")
            unsigned.write_bytes(b"pre-sign input")
            universal = self._apk(root, "play", "app-play-universal-release-unsigned.apk", "release")
            universal.write_bytes(unsigned.read_bytes())
            self.assertEqual(stray_delivery_apks(root, "release", ("play",), ("x86_64",)), [universal, unsigned])
            universal.write_bytes(signed.read_bytes())
            self.assertEqual(stray_delivery_apks(root, "release", ("play",), ("x86_64",)), [unsigned])

    def test_single_abi_universal_duplicate_is_not_a_stray_only_when_identical(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            selected = self._apk(root, "play", "app-play-arm64-v8a-qa.apk")
            universal = self._apk(root, "play", "app-play-universal-qa.apk")
            universal.write_bytes(selected.read_bytes())
            self.assertEqual(stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a",)), [])
            universal.write_bytes(b"different")
            self.assertEqual([path.name for path in stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a",))],
                             ["app-play-universal-qa.apk"])

    def test_multi_abi_delivery_keeps_its_universal_apk(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for abi in ("arm64-v8a", "x86_64"):
                self._apk(root, "play", f"app-play-{abi}-qa.apk")
            self._apk(root, "play", "app-play-universal-qa.apk").write_bytes(b"universal")
            self.assertEqual(stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a", "x86_64")), [])
            self.assertEqual([path.name for path in stray_delivery_apks(root, "qa", ("play",), ("arm64-v8a",))],
                             ["app-play-universal-qa.apk", "app-play-x86_64-qa.apk"])


if __name__ == "__main__":
    unittest.main()
