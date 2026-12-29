#!/usr/bin/env python3
"""Verify future ARM64 QA updates against the published v0.33.0 fresh-install baseline."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import tempfile

from apk_delivery import ApkIdentity, configured_identity, verify_delivery

ROOT = Path(__file__).resolve().parents[1]
BASELINE = ApkIdentity("com.sal7one.transiber.qa", 129, "0.33.0")
SIGNER = "c05b62733c0efb7bc0d30808b571674f7f9d964be712a1350256f70e7621c91c"
# v0.33.0 changed signing certificates. No upgrade from v0.30.6 is implied.
# Public ARM64 QA assets from https://github.com/Sal7one/Hearth/releases/tag/v0.33.0
BASELINE_SHA256 = {
    "play": "eba017b1a7b1e791c9bba7573fa5ed8e55b8fddd1edc72fb502e7b2aa61dcfec",
    "foss": "ba91d0bfc08485a11ac12757e51503e016856f3d33c43d65664b4d1c4a1ee367",
}


def android_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    props = ROOT / "local.properties"
    if not sdk and props.is_file():
        sdk = next((line.split("=", 1)[1] for line in props.read_text().splitlines()
                    if line.startswith("sdk.dir=")), None)
    if not sdk:
        raise ValueError("Set ANDROID_HOME or sdk.dir in local.properties")
    tools = Path(sdk) / "build-tools"
    for aapt in sorted(tools.glob("*/aapt2.exe" if os.name == "nt" else "*/aapt2"), reverse=True):
        signer = aapt.with_name("apksigner.bat" if os.name == "nt" else "apksigner")
        if signer.is_file():
            return aapt, signer
    raise ValueError(f"Missing aapt2 and apksigner in {tools}")


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def verify_upgrades(previous, evidence, aapt, apksigner):
    evidence = evidence.resolve()
    if ROOT / "build" not in evidence.parents:
        raise ValueError("Choose a dedicated evidence directory under build/")
    current = configured_identity((ROOT / "app/build.gradle.kts").read_text(), "qa")
    if current.package != BASELINE.package or current.version_code <= BASELINE.version_code:
        raise ValueError(f"Expected {BASELINE.package} with versionCode above {BASELINE.version_code}")

    receipt = {}
    for flavor, pin in BASELINE_SHA256.items():
        old = previous / f"hearth-{BASELINE.version_name}-{flavor}-arm64-v8a-qa.apk"
        new = ROOT / f"app/build/outputs/apk/{flavor}/qa/app-{flavor}-arm64-v8a-qa.apk"
        if sha256(old) != pin:
            raise ValueError(f"{old.name} differs from the published SHA-256")
        for apk, expected in ((old, BASELINE), (new, current)):
            signers = verify_delivery(apk, aapt, apksigner, expected)
            if signers != {SIGNER}:
                raise ValueError(f"{apk.name} requires the published QA signer {SIGNER}, got {sorted(signers)}")
        receipt[flavor] = {
            "package": current.package, "versionCode": current.version_code,
            "versionName": current.version_name, "signerSha256": [SIGNER],
            "currentApkSha256": sha256(new), "previousTag": f"v{BASELINE.version_name}",
            "previousVersionCode": BASELINE.version_code, "previousVersionName": BASELINE.version_name,
            "previousApkSha256": pin, "upgradeIdentityVerified": True,
        }
    if receipt["play"]["currentApkSha256"] == receipt["foss"]["currentApkSha256"]:
        raise ValueError("Play and FOSS QA APKs must be distinct")
    # No partial receipt if either flavor fails. Packaging separately verifies all requested ABIs.
    evidence.mkdir(parents=True, exist_ok=True)
    output = evidence / "qa-upgrade-identity.json"
    with tempfile.TemporaryDirectory(dir=evidence) as temp:
        staged = Path(temp) / output.name
        staged.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        staged.replace(output)
    return output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--previous-dir", type=Path, required=True,
                        help=f"Folder with both original v{BASELINE.version_name} ARM64 QA APKs")
    parser.add_argument("--evidence-dir", type=Path, required=True, help="Same build/ subdirectory as package-android-qa.py")
    args = parser.parse_args()
    try:
        print(verify_upgrades(args.previous_dir, args.evidence_dir, *android_tools()))
    except (OSError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
